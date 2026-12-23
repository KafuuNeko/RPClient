package me.kafuuneko.rpclient.libs.regex

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RegexScriptCodecTest {
    private val codec = RegexScriptCodec(Gson())

    @Test
    fun sillyTavernScriptRoundTripsKnownAndUnknownFields() {
        val json = """
            [{
              "id":"one",
              "scriptName":"Test",
              "findRegex":"/foo/gi",
              "replaceString":"bar",
              "trimStrings":["x"],
              "placement":[1,2],
              "disabled":false,
              "markdownOnly":true,
              "promptOnly":false,
              "runOnEdit":true,
              "substituteRegex":2,
              "minDepth":1,
              "maxDepth":4,
              "rowId":100,
              "groupId":7,
              "authorized":true,
              "custom":{"kept":true}
            }]
        """.trimIndent()

        val output =
            JsonParser.parseString(codec.toJson(codec.parseList(json))).asJsonArray[0].asJsonObject

        assertEquals("one", output["id"].asString)
        assertTrue(listOf("rowId", "groupId", "authorized").none(output::has))
        assertEquals(2, output["substituteRegex"].asInt)
        assertTrue(output["custom"].asJsonObject["kept"].asBoolean)
    }

    /** 外部导入必须识别包装和单条格式，不丢失扩展字段。 */
    @Test
    fun strictImportFiltersMalformedItemsAndRecognizesPresets() {
        val script = """{"findRegex":"a","vendor":true}"""
        val array = """[{},{"findRegex":"x","placement":false},$script]"""
        // 不同包装路径都应只保留同一条合法脚本。
        for (input in listOf(
            script,
            array,
            """{"regex_scripts":$array}""",
            """{"extensions":{"regex_scripts":$array}}"""
        )) {
            val scripts = (codec.parseImport(input) as RegexImportResult.Success).scripts
            assertEquals("a", scripts.single().findRegex)
            assertTrue(JsonParser.parseString(codec.toJson(scripts)).asJsonArray[0].asJsonObject["vendor"].asBoolean)
        }
        // 非字符串、空查找式和无关对象不能产生空白脚本。
        for (input in listOf(
            "{}", "[]", "no", """{"id":1}""", """{"findRegex":1}""",
            """{"findRegex":null}""", """{"findRegex":" "}""", """{"findRegex":"x","placement":1}"""
        )) {
            assertEquals(RegexImportResult.InvalidFormat, codec.parseImport(input))
        }
        assertTrue(codec.parseList("{}").isEmpty())
        assertEquals(
            RegexImportResult.SillyTavernPresetDetected,
            codec.parseImport("""{"prompts":[],"prompt_order":[]}""")
        )
    }

    @Test
    fun invalidExtensionCannotClearExistingBindingAndFullPresetIsNotImported() {
        val damaged = codec.extractFromCharacterExtensions("""{"regex_scripts":[{}]}""")
        assertTrue(!damaged.hadRegexScripts)
        assertTrue(codec.extractFromCharacterExtensions("""{"regex_scripts":[]}""").hadRegexScripts)
        val preset = """{"prompts":[],"prompt_order":[],"regex_scripts":[{"findRegex":"x"}]}"""
        assertEquals(RegexImportResult.SillyTavernPresetDetected, codec.parseImport(preset))
        val imported =
            codec.parseImport("""[{},{"findRegex":"x","unknown":true}]""") as RegexImportResult.Success
        assertEquals(1, imported.invalid)
        val output = JsonParser.parseString(
            codec.toObject(
                imported.scripts.single().copy(rowId = 42)
            )
        ).asJsonObject
        assertTrue(!output.has("rowId") && output.get("unknown").asBoolean)
    }

    /** 样式警告只影响启用中的展示脚本。 */
    @Test
    fun visualWarningsExcludeSafeDetailsAndPromptScripts() {
        val script = RegexScript("s", "s", "a", "<DIV>", markdownOnly = true)
        listOf("<DIV>", "<style>", "<summary style = 'color:red'>").forEach {
            assertTrue(script.copy(replaceString = it).hasUnsupportedHtmlMarkup())
        }
        assertTrue(
            !script.copy(replaceString = "<details><summary>T</summary></details>")
                .hasUnsupportedHtmlMarkup()
        )
        assertTrue(!script.copy(disabled = true).hasUnsupportedHtmlMarkup())
        assertTrue(!script.copy(markdownOnly = false).hasUnsupportedHtmlMarkup())
        assertTrue(script.copy(promptOnly = true).hasUnsupportedHtmlMarkup())
    }

    /** 严格入口选择首个有效数组，历史角色卡保留其它扩展并逐项容错。 */
    @Test
    fun emptyWrapperAndMalformedCharacterItemDoNotHideValidScripts() {
        val scripts = """[{"findRegex":{}},{"findRegex":"ok","vendor":true}]"""
        val extensions = """{"regex_scripts":$scripts,"other":{"keep":true}}"""
        val wrapper = """{"regex_scripts":[],"extensions":$extensions}"""
        val result = codec.parseImport(wrapper) as RegexImportResult.Success
        assertEquals("ok", result.scripts.single().findRegex)
        val card = codec.extractFromCharacterExtensions(extensions)
        assertEquals("ok", card.scripts.single().findRegex)
        assertTrue(JsonParser.parseString(card.extensionsJson).asJsonObject["other"].asJsonObject["keep"].asBoolean)
    }
}
