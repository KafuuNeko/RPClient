package me.kafuuneko.rpclient.feature.regexscript.model

import me.kafuuneko.rpclient.libs.regex.RegexExecutionContext
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptEngine
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 校验查找正则修饰标志解析、切换与内置模板语法合法性。 */
class RegexPatternFormatTest {
    @Test
    fun parseFlagsHandlesEscapedSlashesAndPlainPatterns() {
        assertEquals(
            setOf('g', 'i'),
            RegexPatternFormat.parseFlags("/<think>[\\s\\S]*?<\\/think>/gi")
        )
        assertEquals(emptySet<Char>(), RegexPatternFormat.parseFlags("plain-pattern"))
        assertEquals(emptySet<Char>(), RegexPatternFormat.parseFlags("/unclosed"))
        assertEquals(emptySet<Char>(), RegexPatternFormat.parseFlags("/abc/xz"))
    }

    @Test
    fun toggleFlagWrapsPlainPatternAndPreservesCanonicalOrder() {
        assertEquals("/a\\/b/g", RegexPatternFormat.toggleFlag("a/b", 'g'))
        assertEquals("/a\\/b/gi", RegexPatternFormat.toggleFlag("/a\\/b/g", 'i'))
        assertEquals("/a\\/b/i", RegexPatternFormat.toggleFlag("/a\\/b/gi", 'g'))
        assertEquals("/foo/giu", RegexPatternFormat.toggleFlag("/foo/gu", 'i'))
        assertEquals("", RegexPatternFormat.toggleFlag("", 'g'))
    }

    /** 隐藏已闭合和流式推理块，链路调试不得跨已移除的分区匹配或修改原文。 */
    @Test
    fun hideThinkingKeepsBodyAndOriginalMessageBoundaries() {
        val runtime = RegexScriptRuntime(RegexScriptEngine())
        val template = RegexPatternFormat.TEMPLATES.single { it.id == "hide_think" }
        val hide = RegexScript(
            id = template.id, scriptName = template.id, findRegex = template.findRegex,
            replaceString = template.replaceString, placement = template.placements.toList(),
            markdownOnly = template.markdownOnly, promptOnly = template.promptOnly,
        )
        val body = hide.copy(
            id = "body", findRegex = "/ab/g", replaceString = "crossed",
            placement = listOf(RegexPlacement.AiResponse.value),
        )
        val scripts = listOf(hide, body).map { ScopedRegexScript(it, RegexScriptScope.Global) }
        // 标签大小写、跨行和未闭合片段都使用聊天运行时的真实拆分方式。
        val input = "a<THINK>one\ntwo</THINK>b<think>streaming"
        val display = runtime.executeDisplayMessage(input, scripts, emptyMap())
        assertEquals("ab", display.text)
        assertEquals(listOf("hide_think", "hide_think"), display.hits.map { it.scriptId })
        val trace = runtime.trace(
            input = input, scripts = scripts,
            context = RegexExecutionContext(
                placement = RegexPlacement.AiResponse,
                mode = RegexExecutionMode.Markdown
            ),
            splitReasoning = true,
        )
        assertNull(trace.first().skip)
        assertEquals(display.hits, trace.first().result.hits)
        assertEquals(display.text, trace.last().result.text)
        // 临时显示不改变保存和出站内容。
        for (mode in listOf(RegexExecutionMode.Source, RegexExecutionMode.Prompt)) {
            assertEquals(input, runtime.executeAiMessage(input, scripts, mode, emptyMap()).text)
        }
    }

    /** 校验内置规则兼容实际正则引擎。 */
    @Test
    fun builtinTemplatesCompileCleanlyWithEngine() {
        val engine = RegexScriptEngine()
        RegexPatternFormat.TEMPLATES.forEach { template ->
            val script = RegexScript(
                id = template.id,
                scriptName = template.id,
                findRegex = template.findRegex,
                replaceString = template.replaceString,
                placement = template.placements.toList(),
            )
            assertNull("Template ${template.id} failed to compile", engine.validate(script))
        }
    }
}
