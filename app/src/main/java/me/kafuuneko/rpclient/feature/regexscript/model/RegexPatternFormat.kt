package me.kafuuneko.rpclient.feature.regexscript.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.regex.RegexPlacement

/** 替换文本框快捷宏插入列表。 */
val REGEX_REPLACE_MACROS = listOf("{{match}}", "\$1", "\$2", "\$<name>")

/**
 * 常用正则助手模板定义，降低移动端手写复杂正则表达式的门槛。
 *
 * @param id 模板稳定标识
 * @param titleRes 模板标题资源 ID
 * @param descriptionRes 模板用途说明资源 ID
 * @param scriptNameRes 建议脚本名称资源 ID
 * @param findRegex 默认查找正则
 * @param replaceString 默认替换文本
 * @param summaryRes 折叠模板在应用时解析的本地化标题。
 * @param placements 默认作用位置
 * @param markdownOnly 默认是否仅展示生效
 * @param promptOnly 默认是否仅出站 Prompt 生效
 */
data class RegexPatternTemplate(
    val id: String,
    @param:StringRes val titleRes: Int,
    @param:StringRes val descriptionRes: Int,
    @param:StringRes val scriptNameRes: Int,
    val findRegex: String,
    val replaceString: String,
    @param:StringRes val summaryRes: Int? = null,
    val placements: Set<Int> = setOf(RegexPlacement.AiResponse.value),
    val markdownOnly: Boolean = true,
    val promptOnly: Boolean = false,
)

/**
 * JavaScript 风格 `/pattern/flags` 修饰符解析、切换与内置模板集合。
 *
 * 核心职责：
 * - 解析字面量形式正则末尾的修饰标志供界面胶囊回显；
 * - 切换常用修饰符时自动兼容纯文本正则与已包含转义斜杠的字面量；
 * - 提供面向移动端高频场景的内置正则模板。
 */
object RegexPatternFormat {
    /** 编辑器中以独立开关呈现的常用正则标志。 */
    val QUICK_FLAGS: List<Char> = listOf('g', 'i', 'm', 's')

    private val CANONICAL_FLAG_ORDER = listOf('g', 'i', 'm', 's', 'u', 'y')
    private val SUPPORTED_FLAGS = CANONICAL_FLAG_ORDER.toSet()

    /** 面向角色扮演常见场景的内置正则助手模板列表。 */
    val TEMPLATES: List<RegexPatternTemplate> = listOf(
        RegexPatternTemplate(
            id = "hide_think",
            titleRes = R.string.regex_template_hide_think_title,
            descriptionRes = R.string.regex_template_hide_think_desc,
            scriptNameRes = R.string.regex_template_hide_think_title,
            findRegex = "/[\\s\\S]+/g",
            replaceString = "",
            placements = setOf(RegexPlacement.Reasoning.value),
        ),
        RegexPatternTemplate(
            id = "fold_thought",
            titleRes = R.string.regex_template_fold_thought_title,
            descriptionRes = R.string.regex_template_fold_thought_desc,
            scriptNameRes = R.string.regex_template_fold_thought_title,
            findRegex = "/<thought>([\\s\\S]*?)<\\/thought>/gi",
            replaceString = "<details><summary>%s</summary>\n\$1\n</details>",
            summaryRes = R.string.thought_process,
        ),
        RegexPatternTemplate(
            id = "collapse_blank_lines",
            titleRes = R.string.regex_template_blank_lines_title,
            descriptionRes = R.string.regex_template_blank_lines_desc,
            scriptNameRes = R.string.regex_template_blank_lines_title,
            findRegex = "/\\n{3,}/g",
            replaceString = "\n\n",
        ),
        RegexPatternTemplate(
            id = "strip_prefix",
            titleRes = R.string.regex_template_strip_prefix_title,
            descriptionRes = R.string.regex_template_strip_prefix_desc,
            scriptNameRes = R.string.regex_template_strip_prefix_title,
            findRegex = "/^\\[[^\\]]+\\]\\s*/gm",
            replaceString = "",
        ),
        RegexPatternTemplate(
            id = "unwrap_fence",
            titleRes = R.string.regex_template_unwrap_fence_title,
            descriptionRes = R.string.regex_template_unwrap_fence_desc,
            scriptNameRes = R.string.regex_template_unwrap_fence_title,
            findRegex = "/^```(?:markdown|md|txt)?\\s*\\n([\\s\\S]*?)\\n```\\s*\$/i",
            replaceString = "\$1",
        ),
    )

    /**
     * 解析查找正则当前已启用的修饰标志集合。
     *
     * @param findRegex 当前输入框中的正则文本
     * @return 解析出的合法修饰标志集合；非 `/pattern/flags` 写法或语法未闭合时返回空集合
     */
    fun parseFlags(findRegex: String): Set<Char> {
        val trimmed = findRegex.trim()
        if (!trimmed.startsWith('/')) return emptySet()
        val delimiter = trimmed.lastUnescapedSlash()
        if (delimiter <= 0) return emptySet()
        val suffix = trimmed.substring(delimiter + 1)
        if (suffix.any { it !in SUPPORTED_FLAGS }) return emptySet()
        return suffix.toSet()
    }

    /**
     * 切换指定修饰标志并返回更新后的查找正则文本。
     *
     * - 已有 `/pattern/flags` 外壳时保留原主体并按标准顺序增删标志；
     * - 普通未包裹字符串在开启标志时自动转义未转义的 `/` 并包裹为字面量；
     * - 空文本不做无意义包裹，避免立刻产生非法正则报错。
     *
     * @param findRegex 当前查找正则文本
     * @param flag 待切换的标志字符
     * @return 切换后的查找正则文本
     */
    fun toggleFlag(findRegex: String, flag: Char): String {
        if (flag !in SUPPORTED_FLAGS) return findRegex
        val trimmed = findRegex.trim()
        if (trimmed.isEmpty()) return findRegex
        val delimiter = if (trimmed.startsWith('/')) trimmed.lastUnescapedSlash() else -1
        if (delimiter > 0) {
            val body = trimmed.substring(startIndex = 1, endIndex = delimiter)
            val suffix = trimmed.substring(delimiter + 1)
            if (suffix.all { it in SUPPORTED_FLAGS }) {
                val updated = suffix.toSet().toMutableSet()
                if (!updated.add(flag)) updated.remove(flag)
                val ordered = CANONICAL_FLAG_ORDER.filter { it in updated }.joinToString("")
                return "/$body/$ordered"
            }
        }
        // 非字面量写法转义内部未转义斜杠后包裹为 /pattern/flag。
        val escaped = escapeUnescapedSlashes(trimmed)
        return "/$escaped/$flag"
    }

    private fun escapeUnescapedSlashes(pattern: String): String = buildString(pattern.length) {
        var index = 0
        while (index < pattern.length) {
            val char = pattern[index]
            if (char == '/' && !pattern.isEscapedAt(index)) {
                append("\\/")
            } else {
                append(char)
            }
            index += 1
        }
    }

    private fun String.lastUnescapedSlash(): Int {
        for (index in lastIndex downTo 1) {
            if (this[index] == '/' && !isEscapedAt(index)) return index
        }
        return -1
    }

    private fun String.isEscapedAt(index: Int): Boolean {
        var backslashes = 0
        var cursor = index - 1
        while (cursor >= 0 && this[cursor] == '\\') {
            backslashes += 1
            cursor -= 1
        }
        return backslashes % 2 == 1
    }
}
