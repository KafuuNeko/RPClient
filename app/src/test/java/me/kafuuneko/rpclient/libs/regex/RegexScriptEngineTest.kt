package me.kafuuneko.rpclient.libs.regex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegexScriptEngineTest {
    private val engine = RegexScriptEngine()

    /** 快照含坏规则时，预设仍在全局与角色之间稳定执行。 */
    @Test
    fun scriptsRunInSnapshotOrder() {
        val scripts = listOf(
            scoped(script("global", "/a/g", "b"), RegexScriptScope.Global),
            scoped(script("preset", "/b/g", "c"), RegexScriptScope.Preset),
            scoped(script("broken", "/[/g", "bad"), RegexScriptScope.Preset, 1),
            scoped(script("later", "/c/g", "d"), RegexScriptScope.Preset, 2),
            scoped(script("character", "/d/g", "e"), RegexScriptScope.Character),
        )
        val result = engine.execute("a", scripts, context())
        assertEquals("e", result.text)
        assertEquals(
            listOf("global", "preset", "later", "character"),
            result.hits.map { it.scriptId })
        assertEquals("broken", result.errors.single().scriptId)
    }

    @Test
    fun supportsFlagsCapturesMatchMacroAndTrimOut() {
        val script = script(
            id = "capture",
            find = "/(?<word>foo)-(BAR)/gi",
            replacement = "{{match}}:$<word>:$2",
        ).copy(trimStrings = listOf("o"))

        val result = engine.execute("Foo-BAR foo-bar", listOf(scoped(script)), context())

        assertEquals("F-BAR:F:BAR f-bar:f:bar", result.text)
    }

    @Test
    fun supportsMultilineDotAllAndUnicodeFlags() {
        val scripts = listOf(
            scoped(script = script("multiline", "/^foo$/gm", "line"), order = 0),
            scoped(script = script("dotall", "/a.b/gs", "joined"), order = 1),
            scoped(script = script("unicode", "/\\u{1F60A}/gu", "face"), order = 2),
        )

        val result = engine.execute(
            input = "foo\na\nb 😊",
            scripts = scripts,
            context = context(),
        )

        assertEquals("line\njoined face", result.text)
    }

    @Test
    fun rejectsUnicodeCodePointEscapeOutsideValidRange() {
        val invalid = script("invalid-unicode", "/\\u{110000}/u", "replacement")

        val validationError = engine.validate(invalid)

        assertTrue(validationError?.contains("Unicode code point escape") == true)
    }

    @Test
    fun findMacrosSupportRawEscapedAndDisabledModes() {
        val raw =
            script("raw", "/{{char}}/g", "x").copy(substituteRegex = RegexFindMacroMode.Raw.value)
        val escaped = script(
            "escaped",
            "/{{ CHAR }}/g",
            "y"
        ).copy(substituteRegex = RegexFindMacroMode.Escaped.value)
        val disabled = script("disabled", "/\\{\\{char\\}\\}/g", "z")
        val macros = mapOf("char" to "A+B")

        assertEquals("x", engine.execute("AAAB", listOf(scoped(raw)), context(macros)).text)
        assertEquals("y", engine.execute("A+B", listOf(scoped(escaped)), context(macros)).text)
        assertEquals("A+B", engine.execute("A+B", listOf(scoped(disabled)), context(macros)).text)
        assertEquals(
            "z",
            engine.execute("{{char}}", listOf(scoped(disabled)), context(macros)).text
        )
    }

    @Test
    fun replacementMacrosIgnoreCaseAndPreserveUnknownMacros() {
        val script = script(
            id = "replacement-macros",
            find = "/input/g",
            replacement = "{{ UsEr }}/{{ missing }}",
        )

        val result = engine.execute(
            input = "input",
            scripts = listOf(scoped(script)),
            context = context(macros = mapOf("user" to "Alice")),
        )

        assertEquals("Alice/{{ missing }}", result.text)
    }

    @Test
    fun modeDepthAndRunOnEditAreRespected() {
        val script = script("mode", "/x/g", "y").copy(
            promptOnly = true,
            runOnEdit = false,
            minDepth = 1,
            maxDepth = 2,
        )
        val scoped = listOf(scoped(script))

        assertEquals("x", engine.execute("x", scoped, context()).text)
        assertEquals(
            "x",
            engine.execute(
                input = "x",
                scripts = scoped,
                context = context(mode = RegexExecutionMode.Prompt, depth = 0),
            ).text,
        )
        assertEquals(
            "y",
            engine.execute(
                input = "x",
                scripts = scoped,
                context = context(mode = RegexExecutionMode.Prompt, depth = 1),
            ).text,
        )
        assertEquals(
            "x",
            engine.execute(
                input = "x",
                scripts = scoped,
                context = context(mode = RegexExecutionMode.Prompt, depth = 1, isEdit = true),
            ).text,
        )
    }

    @Test
    fun temporaryModesAreIndependentAndNeverWriteBack() {
        for (markdown in listOf(true, false)) for (prompt in listOf(true, false)) {
            val scripts = listOf(
                scoped(
                    script("dual", "/a/g", "X").copy(
                        markdownOnly = markdown,
                        promptOnly = prompt
                    )
                )
            )

            fun result(mode: RegexExecutionMode) =
                engine.execute("aa", scripts, context(mode = mode)).text
            assertEquals(if (markdown || prompt) "aa" else "XX", result(RegexExecutionMode.Source))
            assertEquals(if (markdown) "XX" else "aa", result(RegexExecutionMode.Markdown))
            assertEquals(if (prompt) "XX" else "aa", result(RegexExecutionMode.Prompt))
        }
    }

    @Test
    fun speakerFilteringPrecedesDeduplication() {
        fun actor(id: Long, group: Long, allowed: Boolean) = RegexBinding(id, "A", group, allowed)
        val snapshot = RegexSnapshot(
            preset = actor(4, 8, true),
            characters = listOf(
                actor(1, 3, true),
                actor(2, 7, true),
                actor(3, 9, false)
            ).associateBy { it.id },
            manual = listOf(9, 3, 9),
            names = listOf(8L, 3L, 7L, 9L).associateWith { "same" },
            entries = listOf(0L, 8L, 3L, 7L, 9L).associateWith {
                listOf(
                    script(
                        "dup",
                        "/(.*)/",
                        "$1-$it"
                    )
                )
            }
        )

        // 未授权、离群和用户消息只执行公共链。相同外部 ID 仍会分别执行。
        fun render(id: Long?) = engine.execute("x", snapshot.forSpeaker(id), context()).text
        assertEquals("x-0-8-3-9", render(1))
        assertEquals("x-0-8-7-9-3", render(2))
        assertEquals("x-0-8-9-3", render(null))
        assertEquals(render(null), render(3))
        assertEquals(render(null), render(99))
        assertEquals(
            listOf(0L, 8L, 7L, 3L, 9L),
            snapshot.resolve(listOf(2, 1, 2)).map { it.groupId })
    }

    @Test
    fun malformedSelectionsAreNeverCoercedToGlobal() {
        listOf(
            "[0]",
            "[-1]",
            "[1.0]",
            "[1e2]",
            "[\"1\"]",
            "[9223372036854775808]",
            "[1,]"
        ).forEach {
            assertEquals(null, RegexGroupIds.parse(it))
        }
        assertEquals(listOf(10L, 1L), RegexGroupIds.parse("[10,1,10]"))
    }

    @Test
    fun invalidScriptDoesNotBlockFollowingScripts() {
        val scripts = listOf(
            scoped(script = script("bad", "/[/g", "x"), order = 0),
            scoped(script = script("good", "/a/g", "b"), order = 1),
        )

        val result = engine.execute("a", scripts, context())

        assertEquals("b", result.text)
        assertEquals(1, result.errors.size)
        assertTrue(result.hits.any { it.scriptId == "good" })
    }

    @Test
    fun unmatchedScriptsAreNotReportedAsHits() {
        val result = engine.execute(
            input = "a",
            scripts = listOf(scoped(script("unmatched", "/z/g", "x"))),
            context = context(),
        )

        assertEquals("a", result.text)
        assertTrue(result.hits.isEmpty())
    }

    @Test
    fun stickyGlobalReplacementStopsAtFirstGap() {
        val result = engine.execute(
            input = "aa-aa",
            scripts = listOf(scoped(script("sticky", "/a/gy", "b"))),
            context = context(),
        )

        assertEquals("bb-aa", result.text)
    }

    @Test
    fun runtimeSeparatesReasoningFromAiResponsePlacement() {
        val runtime = RegexScriptRuntime(engine)
        val reasoning = script("reasoning", "/secret/g", "hidden").copy(
            placement = listOf(RegexPlacement.Reasoning.value),
        )
        val answer = script(
            "answer",
            "/answer/g",
            "reply"
        ).copy(placement = listOf(RegexPlacement.AiResponse.value))

        val result = runtime.executeAiMessage(
            input = "<think>secret</think>answer",
            scripts = listOf(scoped(reasoning), scoped(script = answer, order = 1)),
            mode = RegexExecutionMode.Source,
            macros = emptyMap(),
        )

        assertEquals("<think>hidden</think>reply", result.text)
    }

    private fun script(
        id: String,
        find: String,
        replacement: String,
    ) = RegexScript(
        id = id,
        scriptName = id,
        findRegex = find,
        replaceString = replacement,
        placement = listOf(RegexPlacement.UserInput.value),
    )

    private fun scoped(
        script: RegexScript,
        scope: RegexScriptScope = RegexScriptScope.Global,
        order: Int = 0,
    ) = ScopedRegexScript(script = script, scope = scope, order = order)

    private fun context(
        macros: Map<String, String> = emptyMap(),
        mode: RegexExecutionMode = RegexExecutionMode.Source,
        depth: Int? = null,
        isEdit: Boolean = false,
    ) = RegexExecutionContext(
        placement = RegexPlacement.UserInput,
        mode = mode,
        depth = depth,
        isEdit = isEdit,
        macros = macros,
    )
}
