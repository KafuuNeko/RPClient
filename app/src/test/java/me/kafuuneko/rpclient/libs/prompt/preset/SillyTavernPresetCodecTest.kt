package me.kafuuneko.rpclient.libs.prompt.preset

import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 固定编排优先级、转换策略及不可信扩展的边界。 */
class SillyTavernPresetCodecTest {
    private val mCodec = SillyTavernPresetCodec(RegexScriptCodec(Gson()))
    private val mDocument = """
        {"prompts":[
          {"identifier":"hidden","content":"draft"},
          {"identifier":"before","content":"B","role":"user"},
          {"identifier":"charDescription","marker":true,"content":"skip"},
          {"identifier":"after","content":"A","name":"Module","role":"assistant"},
          {"identifier":"chatHistory","marker":true},
          {"identifier":"end","content":"E"},
          {"identifier":"near","content":"N","injection_position":1,"injection_depth":2,"injection_order":5},
          {"identifier":"far","content":"F","injection_position":1,"injection_depth":4},
          {"identifier":"early","content":"C","injection_position":1,"injection_depth":2,"injection_order":3},
          {"identifier":"main","content":"M"},{"identifier":"jailbreak","content":"J"},
          {"identifier":"nsfw","content":"disabled","enabled":true}
        ],"prompt_order":[
          {"character_id":100000,"order":[{"identifier":"before","enabled":true}]},
          {"character_id":"100001","order":[
            {"identifier":"main","enabled":true},{"identifier":"before","enabled":true},
            {"identifier":"charDescription"},{"identifier":"after","enabled":true},
            {"identifier":"chatHistory"},{"identifier":"end","enabled":true},
            {"identifier":"near","enabled":true},{"identifier":"far","enabled":true},
            {"identifier":"early","enabled":true},{"identifier":"jailbreak","enabled":true},
            {"identifier":"nsfw","enabled":false}]},
          {"character_id":1,"order":[]}],
          "wi_format":"custom","scenario_format":false,
          "extensions":{"regex_scripts":[{},{"findRegex":"abc"}]}}
    """.trimIndent()

    /** 固定槽位优先，历史后的固定深度按远近及权重排序。 */
    @Test
    fun mergeUsesGlobalOrderAndSkipsUnscheduledDrafts() {
        assertEquals(ImportedPresetFormat.SillyTavern, mCodec.detectFormat(mDocument))
        val parsed = mCodec.parse(mDocument, " Custom.JSON ")
        assertEquals("Custom", parsed.name)
        assertEquals("abc", parsed.regexScripts.single().findRegex)
        assertEquals(
            mapOf(
                PromptType.Main to "M\n\nB\n\nA",
                PromptType.PostHistory to "J\n\nF\n\nC\n\nN\n\nE",
                PromptType.WorldInfoFormat to "custom",
            ), parsed.overrides(SillyTavernImportStrategy.MergeIntoPreset)
        )
    }

    /** 配套世界书保留禁用模块和角色，不能重复合入主提示。 */
    @Test
    fun extractPreservesModuleMeaning() {
        val parsed = mCodec.parse(mDocument, "")
        assertEquals(
            "M",
            parsed.overrides(SillyTavernImportStrategy.ExtractToWorldBook)[PromptType.Main]
        )
        // 标记和标准槽位都不产生世界书条目。
        val rows = parsed.worldBookEntries(9)
        assertEquals(listOf("B", "A", "E", "N", "F", "C", "draft"), rows.map { it.content })
        assertTrue(rows.all { it.constant && it.ignoreBudget && it.lorebookId == 9L })
        assertTrue(rows.last().disabled)
        assertEquals("Module", rows[1].name)
        // 历史后模块固定在深度零，显式深度保留原权重。
        assertEquals(LorebookEntry.ROLE_USER, rows[0].role)
        assertEquals(LorebookEntry.ROLE_ASSISTANT, rows[1].role)
        assertEquals(LorebookEntry.POSITION_BEFORE, rows[0].position)
        assertEquals(LorebookEntry.POSITION_AFTER, rows[1].position)
        assertTrue(rows.slice(2..5).all { it.position == LorebookEntry.POSITION_AT_DEPTH })
        assertEquals(0, rows[2].depth)
        assertEquals(2, rows[3].depth)
        assertEquals(5, rows[3].order)
    }

    /** 候选表缺失时逐级回退，只有无编排文件默认启用。 */
    @Test
    fun orderFallbackAndDetection() {
        val prompts = """[{"identifier":"x","content":"X"},{"identifier":"y","content":"Y"}]"""
        val first = """{"character_id":100000,"order":[{"identifier":"y","enabled":true}]}"""
        val last = """{"order":[{"identifier":"x","enabled":true}]}"""
        fun selected(orders: String): String? = mCodec.parse(
            """{"prompts":$prompts$orders}""", ""
        ).overrides(SillyTavernImportStrategy.MergeIntoPreset)[PromptType.Main]
        assertEquals("Y", selected(""","prompt_order":[$first,$last]"""))
        assertEquals("X", selected(""","prompt_order":[$last]"""))
        assertEquals("X\n\nY", selected(""))
        assertEquals(
            ImportedPresetFormat.RegexScript,
            mCodec.detectFormat("""[{"findRegex":"x"}]""")
        )
        assertEquals(ImportedPresetFormat.Unknown, mCodec.detectFormat("{"))
        assertEquals(
            ImportedPresetFormat.RpClient,
            mCodec.detectFormat("""{"format":"rpclient.prompt-preset"}""")
        )
    }

    /** 深度模块省略深度时默认回落为 4，并兼容整数浮点写法且拒绝非整数小数。 */
    @Test
    fun depthDefaultAndIntegralFloatNumbersAreHandledSafely() {
        val json = """
            {"prompts":[
              {"identifier":"defaultDepth","content":"D","injection_position":1},
              {"identifier":"floatDepth","content":"F","injection_position":1.0,"injection_depth":3.0},
              {"identifier":"fracDepth","content":"X","injection_position":1,"injection_depth":2.5}
            ],"prompt_order":[
              {"character_id":100001.0,"order":[
                {"identifier":"defaultDepth","enabled":true},
                {"identifier":"floatDepth","enabled":true},
                {"identifier":"fracDepth","enabled":true}
              ]}
            ]}
        """.trimIndent()
        val entries = mCodec.parse(json, "Test").worldBookEntries(1L)
        assertEquals(listOf(4, 3, 4), entries.map { it.depth })
        assertTrue(entries.all { it.position == LorebookEntry.POSITION_AT_DEPTH && !it.disabled })
    }
}
