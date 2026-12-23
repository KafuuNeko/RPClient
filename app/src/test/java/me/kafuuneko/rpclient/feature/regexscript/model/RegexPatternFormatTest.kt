package me.kafuuneko.rpclient.feature.regexscript.model

import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptEngine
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

    @Test
    fun builtinTemplatesCompileCleanlyWithEngine() {
        val engine = RegexScriptEngine()
        RegexPatternFormat.TEMPLATES.forEach { template ->
            val script = RegexScript(
                id = template.id,
                scriptName = template.id,
                findRegex = template.findRegex,
                replaceString = template.replaceString,
                placement = listOf(RegexPlacement.AiResponse.value),
            )
            assertNull("Template ${template.id} failed to compile", engine.validate(script))
        }
    }
}
