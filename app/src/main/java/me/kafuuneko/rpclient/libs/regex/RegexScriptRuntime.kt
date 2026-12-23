package me.kafuuneko.rpclient.libs.regex

/**
 * Regex 引擎的业务运行入口。
 *
 * - 将 `<think>` 内外文本分别交给推理和正文规则。
 * - 聊天与链路调试共用原文分区，只有展示阶段可隐藏被清空的推理块。
 */
class RegexScriptRuntime(
    private val mEngine: RegexScriptEngine
) {
    /** 在明确 placement 和阶段下执行脚本链。 */
    fun execute(
        input: String,
        scripts: List<ScopedRegexScript>,
        placement: RegexPlacement,
        mode: RegexExecutionMode,
        macros: Map<String, String>,
        depth: Int? = null,
        isEdit: Boolean = false,
    ): RegexExecutionResult {
        // 已明确作用位置的片段不再解析标签，避免改写世界书等普通文本。
        return mEngine.execute(
            input = input,
            scripts = scripts,
            context = RegexExecutionContext(
                placement = placement,
                mode = mode,
                isEdit = isEdit,
                depth = depth,
                macros = macros,
            ),
        )
    }

    /** 对 AI 消息执行正文与 Reasoning 分区处理。 */
    fun executeAiMessage(
        input: String,
        scripts: List<ScopedRegexScript>,
        mode: RegexExecutionMode,
        macros: Map<String, String>,
        depth: Int? = null,
        isEdit: Boolean = false,
    ): RegexExecutionResult {
        return executeMessage(
            input = input,
            scripts = scripts,
            // 只有标签外的文本交给 AI 回复规则。
            bodyPlacement = RegexPlacement.AiResponse,
            mode = mode,
            macros = macros,
            depth = depth,
            isEdit = isEdit,
        )
    }

    /** 对聊天显示文本执行 markdownOnly 脚本，结果不会写回数据库。 */
    fun executeDisplayMessage(
        input: String,
        scripts: List<ScopedRegexScript>,
        macros: Map<String, String>,
        depth: Int? = null,
        bodyPlacement: RegexPlacement = RegexPlacement.AiResponse,
    ): RegexExecutionResult {
        return executeMessage(
            input = input,
            scripts = scripts,
            bodyPlacement = bodyPlacement,
            // 流式预览和历史回显共用展示阶段，不运行持久化规则。
            mode = RegexExecutionMode.Markdown,
            macros = macros,
            depth = depth,
            isEdit = false,
        )
    }

    /** 按原消息分区执行整条规则链，后续规则不会重新解释替换文本产生的标签。 */
    private fun executeMessage(
        input: String,
        scripts: List<ScopedRegexScript>,
        bodyPlacement: RegexPlacement,
        mode: RegexExecutionMode,
        macros: Map<String, String>,
        depth: Int?,
        isEdit: Boolean,
    ): RegexExecutionResult {
        val context = RegexExecutionContext(
            placement = bodyPlacement, mode = mode, macros = macros, depth = depth, isEdit = isEdit,
        )
        // 普通消息和大部分流式片段无需创建分区列表。
        if (!input.contains(THINK_OPEN, ignoreCase = true)) {
            return mEngine.execute(input, scripts, context)
        }
        val hits = mutableListOf<RegexExecutionHit>()
        val errors = mutableListOf<RegexExecutionError>()
        val output = buildString {
            // 诊断按原消息分区顺序收集，保持检查器中的命中顺序。
            for (part in messageParts(input, context)) {
                val result = mEngine.execute(part.input, scripts, part.context)
                append(part.render(result.text))
                hits += result.hits
                errors += result.errors
            }
        }
        return RegexExecutionResult(text = output, hits = hits, errors = errors)
    }

    /**
     * 逐条追踪脚本在原始分区上的效果，按脚本合并所有分区的诊断和中间文本。
     *
     * @param input 调试器输入。
     * @param scripts 按生效顺序排列的规则。
     * @param context 当前阶段、正文位置及宏。
     * @param splitReasoning 是否遵循聊天消息的推理分区规则。
     * @return 与脚本顺序一致的各步输出。
     */
    internal fun trace(
        input: String,
        scripts: List<ScopedRegexScript>,
        context: RegexExecutionContext,
        splitReasoning: Boolean,
    ): List<RegexTraceStep> {
        // 固定原始边界，避免删除思考块后本来分离的两段正文被下一条规则跨段匹配。
        val parts = if (splitReasoning) {
            messageParts(input, context)
        } else {
            listOf(MessagePart(input, context))
        }
        val texts = parts.map { it.input }.toMutableList()
        var output = input
        return scripts.map { scoped ->
            val started = System.nanoTime()
            val hits = mutableListOf<RegexExecutionHit>()
            val errors = mutableListOf<RegexExecutionError>()
            val skips = parts.mapIndexed { index, part ->
                val skip = mEngine.skipped(scoped.script, part.context)
                if (skip == null && part.input.isNotEmpty()) {
                    val result = mEngine.executeChain(texts[index], listOf(scoped), part.context)
                    texts[index] = result.text
                    hits += result.hits
                    errors += result.errors
                }
                skip
            }
            // 任一分区适用就不能标记整条规则为跳过，优先给出位置命中后的限制原因。
            val reason = if (null in skips) {
                null
            } else {
                skips.firstOrNull { it != RegexSkip.Placement } ?: RegexSkip.Placement
            }
            // 跳过或未修改时复用上一步正文，避免长消息为每条规则保留一份完整副本。
            if (hits.any { it.changed }) {
                output = parts.indices.joinToString("") { parts[it].render(texts[it]) }
            }
            RegexTraceStep(
                scoped = scoped,
                skip = reason,
                elapsedMicros = (System.nanoTime() - started) / 1000L,
                result = RegexExecutionResult(text = output, hits = hits, errors = errors),
            )
        }
    }

    /** 按原样保留标签大小写和未闭合的流式分区。 */
    private fun messageParts(input: String, context: RegexExecutionContext): List<MessagePart> =
        buildList {
            var cursor = 0
            while (cursor < input.length) {
                // 正文和推理独立执行，标签本身不参与任何位置的匹配。
                val open = input.indexOf(THINK_OPEN, startIndex = cursor, ignoreCase = true)
                if (open < 0) {
                    add(MessagePart(input.substring(cursor), context))
                    break
                }
                if (open > cursor) add(MessagePart(input.substring(cursor, open), context))
                val start = open + THINK_OPEN.length
                val close = input.indexOf(THINK_CLOSE, startIndex = start, ignoreCase = true)
                val end = if (close < 0) input.length else close
                // 未闭合时一直处理到当前片段末尾，不补写不存在的闭合标签。
                cursor = if (close < 0) input.length else close + THINK_CLOSE.length
                add(
                    MessagePart(
                        input = input.substring(start, end),
                        context = context.copy(placement = RegexPlacement.Reasoning),
                        opening = input.substring(open, start),
                        closing = input.substring(end, cursor),
                    )
                )
            }
            if (input.isEmpty()) add(MessagePart(input, context))
        }

    private data class MessagePart(
        val input: String,
        val context: RegexExecutionContext,
        val opening: String = "",
        val closing: String = "",
    ) {
        /** 仅展示规则主动清空推理内容时一并隐藏外壳，保留原本为空的标签和持久化语义。 */
        fun render(text: String): String {
            if (opening.isEmpty()) return text
            if (context.mode == RegexExecutionMode.Markdown && input.isNotEmpty() && text.isEmpty()) return ""
            return opening + text + closing
        }
    }

    companion object {
        /** 构造 Regex 替换支持的常用角色、用户、场景和群组宏。 */
        fun macros(
            userName: String,
            characterName: String,
            userDescription: String = "",
            scenario: String = "",
            groupNames: String = "",
        ): Map<String, String> = mapOf(
            "user" to userName,
            "char" to characterName,
            "persona" to userDescription,
            "scenario" to scenario,
            "group" to groupNames,
            "charIfNotGroup" to characterName,
        )

        private const val THINK_OPEN = "<think>"
        private const val THINK_CLOSE = "</think>"
    }
}

/** 一条规则跨消息分区的调试结果，保留跳过原因及执行耗时。 */
internal data class RegexTraceStep(
    val scoped: ScopedRegexScript,
    val skip: RegexSkip?,
    val elapsedMicros: Long,
    val result: RegexExecutionResult,
)
