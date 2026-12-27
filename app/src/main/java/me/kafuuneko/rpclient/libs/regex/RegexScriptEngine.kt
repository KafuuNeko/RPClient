package me.kafuuneko.rpclient.libs.regex

import me.kafuuneko.rpclient.libs.macro.MacroExpander
import me.kafuuneko.rpclient.libs.macro.MacroReference
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue

/**
 * 纯 Regex 执行引擎。
 *
 * 引擎不访问数据库或全局配置，只根据输入、脚本和上下文稳定地产生结果；
 * 单条脚本失败会被记录并隔离，后续脚本仍继续执行。
 */
class RegexScriptEngine {
    /** 按快照顺序执行所有适用脚本。 */
    fun execute(
        input: String,
        scripts: List<ScopedRegexScript>,
        context: RegexExecutionContext,
    ): RegexExecutionResult {
        if (input.isEmpty()) return RegexExecutionResult(input)
        return executeChain(input, scripts, context)
    }

    /**
     * 在已进入脚本链的分区上继续执行。中途变为空串时仍允许后续规则匹配空串。
     *
     * @param input 上一步的输出。
     * @param scripts 当前需要执行的有序规则。
     * @param context 分区在原消息中的执行条件。
     * @return 本段执行结果与诊断。
     */
    internal fun executeChain(
        input: String,
        scripts: List<ScopedRegexScript>,
        context: RegexExecutionContext,
    ): RegexExecutionResult {
        val macros = macroScope(context.macros)
        var output = input
        val hits = mutableListOf<RegexExecutionHit>()
        val errors = mutableListOf<RegexExecutionError>()

        // 来源已经按请求解析，再按作用域排序会打乱共享组的顺序。
        scripts.forEach { scoped ->
            val script = scoped.script
            // 校验当前脚本是否满足启停状态、Placement、编辑标记及深度限制
            if (skipped(script, context) != null) return@forEach
            val before = output
            // 执行单条脚本的正则替换操作
            val result = runCatching {
                applyScript(before, script, macros)
            }
            result.onSuccess { application ->
                output = application.text
                // 记录命中成功的脚本元数据
                if (application.matched) {
                    hits += RegexExecutionHit(
                        scriptId = script.id,
                        groupId = scoped.groupId,
                        scriptName = script.scriptName,
                        scope = scoped.scope,
                        ownerName = scoped.ownerName,
                        placement = context.placement,
                        mode = context.mode,
                        changed = application.text != before,
                    )
                }
            }.onFailure { throwable ->
                // 捕获语法或替换异常，隔离错误以确保后续脚本继续执行
                errors += RegexExecutionError(
                    scriptId = script.id,
                    groupId = scoped.groupId,
                    scriptName = script.scriptName,
                )
            }
        }

        return RegexExecutionResult(text = output, hits = hits, errors = errors)
    }

    /** 仅编译 Find Regex，用于编辑器即时校验而不修改任何文本。 */
    fun validate(script: RegexScript, macros: Map<String, String> = emptyMap()): String? {
        if (script.findRegex.isBlank()) return "Find Regex cannot be empty"
        return runCatching {
            compile(script, macroScope(macros))
        }.exceptionOrNull()?.message
    }

    /**
     * 返回首个阻止运行的条件，测试器与真实执行共用规则。
     *
     * @param script 待判断的脚本。
     * @param context 本次执行的作用位置、阶段和深度等条件。
     * @return 首个跳过原因，全部满足时返回 null。
     */
    fun skipped(script: RegexScript, context: RegexExecutionContext): RegexSkip? = with(script) {
        if (disabled) return RegexSkip.Disabled
        if (findRegex.isBlank()) return RegexSkip.Pattern
        if (context.placement == RegexPlacement.MarkdownDisplay || !supports(context.placement)) return RegexSkip.Placement
        if (context.isEdit && !runOnEdit) return RegexSkip.Edit
        context.depth?.let { depth ->
            if (minDepth != null && minDepth >= -1 && depth < minDepth) return RegexSkip.Depth
            if (maxDepth != null && maxDepth >= 0 && depth > maxDepth) return RegexSkip.Depth
        }
        val allowed = when (context.mode) {
            RegexExecutionMode.Source -> !markdownOnly && !promptOnly
            RegexExecutionMode.Markdown -> markdownOnly
            RegexExecutionMode.Prompt -> promptOnly
        }
        if (allowed) null else RegexSkip.Stage
    }

    /** 编译并应用单条脚本，同时区分“未命中”和“命中但文本未改变”。 */
    private fun applyScript(
        input: String,
        script: RegexScript,
        macros: MacroScope,
    ): ScriptApplication {
        val compiled = compile(script, macros)
        val firstMatch =
            compiled.regex.find(input) ?: return ScriptApplication(text = input, matched = false)
        if (compiled.sticky && firstMatch.range.first != 0) {
            return ScriptApplication(text = input, matched = false)
        }
        val transform: (MatchResult) -> CharSequence = { match ->
            buildReplacement(script, match, macros)
        }
        val output = if (compiled.global && compiled.sticky) {
            replaceSticky(input, compiled.regex, transform)
        } else if (compiled.global) {
            compiled.regex.replace(input, transform)
        } else {
            input.replaceRange(firstMatch.range, transform(firstMatch))
        }
        return ScriptApplication(text = output, matched = true)
    }

    /**
     * 模拟 JavaScript 同时启用 `g` 与 `y` 时的连续粘性匹配。
     *
     * 每次匹配必须从上一次结束位置开始，遇到第一个空隙立即停止。
     */
    private fun replaceSticky(
        input: String,
        regex: Regex,
        transform: (MatchResult) -> CharSequence,
    ): String = buildString {
        var cursor = 0
        while (cursor <= input.length) {
            val match = regex.find(input, cursor) ?: break
            if (match.range.first != cursor) break
            append(transform(match))
            val nextCursor = match.range.last + 1
            if (nextCursor > cursor) {
                cursor = nextCursor
            } else if (cursor < input.length) {
                append(input[cursor])
                cursor += 1
            } else {
                break
            }
        }
        append(input.substring(cursor))
    }

    /** 按 Find Regex 宏模式展开表达式并生成 Kotlin Regex。 */
    private fun compile(
        script: RegexScript,
        macros: MacroScope,
    ): CompiledRegex {
        val find = when (RegexFindMacroMode.fromValue(script.substituteRegex)) {
            RegexFindMacroMode.Disabled -> script.findRegex
            RegexFindMacroMode.Raw -> resolveMacros(script.findRegex, macros)
            RegexFindMacroMode.Escaped -> resolveMacros(
                script.findRegex,
                macros,
                ::escapeRegexMacro
            )
        }
        val parsed = parseRegex(find)
        return CompiledRegex(
            regex = JavaScriptRegexCompiler.compile(parsed.pattern, parsed.flags),
            global = 'g' in parsed.flags,
            sticky = 'y' in parsed.flags,
        )
    }

    /** 解析 JavaScript `/pattern/flags` 写法；普通字符串按无 flags 的表达式处理。 */
    private fun parseRegex(value: String): ParsedRegex {
        if (!value.startsWith('/')) {
            return ParsedRegex(value, emptySet())
        }
        val delimiter = value.lastUnescapedSlash()
        require(delimiter > 0) { "Find Regex must use /pattern/flags syntax" }
        val pattern = value.substring(startIndex = 1, endIndex = delimiter).replace("\\/", "/")
        val flags = value.substring(delimiter + 1).toSet()
        require(flags.size == value.substring(delimiter + 1).length) {
            "Regex flags cannot be duplicated"
        }
        require(flags.all { it in SUPPORTED_FLAGS }) {
            val unsupportedFlags =
                flags.filterNot { char -> char in SUPPORTED_FLAGS }.joinToString("")
            "Unsupported regex flags: $unsupportedFlags"
        }
        return ParsedRegex(pattern, flags)
    }

    /** 展开 `{{match}}`、编号/命名捕获组、Trim Out 和替换文本宏。 */
    private fun buildReplacement(
        script: RegexScript,
        match: MatchResult,
        macros: MacroScope,
    ): String {
        val normalized = MATCH_MACRO.replace(script.replaceString) { "\$0" }
        val withGroups = GROUP_REFERENCE.replace(normalized) { reference ->
            val value = when {
                reference.groupValues[1].isNotEmpty() -> {
                    val index = reference.groupValues[1].toInt()
                    if (index in 0 until match.groups.size) {
                        match.groups[index]?.value
                    } else {
                        null
                    }
                }

                else -> runCatching {
                    match.groups[reference.groupValues[2]]?.value
                }.getOrNull()
            }.orEmpty()
            script.trimStrings.fold(value) { current, trim ->
                current.replace(resolveMacros(trim, macros), "")
            }
        }
        return resolveMacros(withGroups, macros)
    }

    /** 以不区分大小写的键查找并替换 SillyTavern 风格宏。 */
    private fun resolveMacros(
        text: String,
        macros: MacroScope,
        transform: (String) -> String = { it },
    ): String {
        val scope = MacroScope { reference ->
            val value = macros.localValue(reference) ?: return@MacroScope null
            val resolved = when (value) {
                is MacroValue.Literal -> value.text
                is MacroValue.Template -> mMacroExpander.expand(
                    value.text,
                    value.scope ?: macros
                ).text
            }
            // Find Regex 的转义只作用于完整宏值，避免嵌套值被多次转义。
            MacroValue.Literal(transform(resolved))
        }
        return mMacroExpander.expand(text, scope).text
    }

    /** 脚本中的人设和场景来自模板字段，姓名与群组名单是字面值。 */
    private fun macroScope(values: Map<String, String>): MacroScope = MacroScope(
        values.mapValues { (name, value) ->
            when (MacroReference.parse(name).name) {
                "persona", "scenario" -> MacroValue.Template(value)
                else -> MacroValue.Literal(value)
            }
        }
    )

    /** 将宏值转义为可安全嵌入 Find Regex 的字面量。 */
    private fun escapeRegexMacro(value: String): String {
        return buildString {
            value.forEach { character ->
                append(
                    when (character) {
                        '\n' -> "\\n"
                        '\r' -> "\\r"
                        '\t' -> "\\t"
                        '\u000B' -> "\\v"
                        '\u000C' -> "\\f"
                        '\u0000' -> "\\0"
                        '.', '^', '$', '*', '+', '?', '{', '}', '[', ']', '\\', '/', '|', '(', ')' ->
                            "\\$character"

                        else -> character
                    },
                )
            }
        }
    }

    /** 从末尾查找未被反斜杠转义的 `/`，用于分隔 pattern 与 flags。 */
    private fun String.lastUnescapedSlash(): Int {
        for (index in lastIndex downTo 1) {
            if (this[index] != '/') continue
            var backslashes = 0
            var cursor = index - 1
            while (cursor >= 0 && this[cursor] == '\\') {
                backslashes += 1
                cursor -= 1
            }
            if (backslashes % 2 == 0) return index
        }
        return -1
    }

    private data class ParsedRegex(
        /** 从兼容格式中解析出的正则表达式主体。 */
        val pattern: String,
        /** 从兼容格式中解析出的正则修饰标志。 */
        val flags: Set<Char>
    )

    private data class CompiledRegex(
        /** 当前规则编译后的正则表达式。 */
        val regex: Regex,
        /** g 标志控制是否继续查找后续匹配。 */
        val global: Boolean,
        /** y 标志要求从当前游标位置开始匹配，不跳过未匹配的字符。 */
        val sticky: Boolean
    )

    private data class ScriptApplication(
        /** 当前对象承载的文本内容。 */
        val text: String,
        /** 正则脚本是否在本次输入中成功命中。 */
        val matched: Boolean
    )

    private companion object {
        val SUPPORTED_FLAGS = setOf('g', 'i', 'm', 's', 'u', 'y')
        val MATCH_MACRO = Regex("""\{\{match\}\}""", RegexOption.IGNORE_CASE)
        val GROUP_REFERENCE = Regex("""\$(\d+)|\$<([^>]+)>""")
        val mMacroExpander = MacroExpander()
    }
}

/** 试跑诊断不包含输入或宏值。 */
enum class RegexSkip { Disabled, Pattern, Placement, Edit, Depth, Stage }
