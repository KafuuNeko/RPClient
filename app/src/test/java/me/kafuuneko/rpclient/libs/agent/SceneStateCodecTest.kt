package me.kafuuneko.rpclient.libs.agent

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.builtin.scene.ScenePreviewState
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCodec
import me.kafuuneko.rpclient.libs.prompt.tool.SceneToolPrompts
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** 验证剧情增量不能把受约束的固定域退化为任意整段 JSON。 */
class SceneStateCodecTest {
    /** 同一批变更中的原生空值与编码空值都删除字段，带引号的文本仍须原样写入。 */
    @Test
    fun sceneUpdatesDistinguishEncodedNullFromLiteralText() {
        // 经真实工具契约解析，避免只验证手工构造的剧情增量。
        val arguments = ToolInputParser.parse(
            raw = """
                {"changes":[
                    {"path":["location"],"value_json":"null"},
                    {"path":["time"],"value":null},
                    {"path":["custom","note"],"value_json":"\"null\""}
                ]}
            """.trimIndent(),
            schema = SceneToolPrompts.UpdateSceneState.parameters,
        )
        val changes = LocalProposalCodec.parseSceneChanges(arguments.getAsJsonArray("changes"))

        // 两个固定域都应消失，自定义字段中的同名文本必须保留。
        val initial = """{"location":"gate","time":"dawn"}"""
        assertEquals("""{"custom":{"note":"null"}}""", SceneStateCodec.apply(initial, changes))
    }

    /** 删除不存在的父路径不创建空组，不放宽标量穿越限制或跳过后续变更。 */
    @Test
    fun deletingMissingNestedValueDoesNotCreateParents() {
        val deletion = SceneStateChange(listOf("custom", "weather", "wind"), null)
        val next = SceneStateChange(listOf("location"), JsonPrimitive("port"))
        assertEquals("""{"location":"port"}""", SceneStateCodec.apply("{}", listOf(deletion, next)))
        assertThrows(IllegalArgumentException::class.java) {
            SceneStateCodec.apply("""{"custom":{"weather":"sunny"}}""", listOf(deletion))
        }
    }

    /** 小场景保持对象协议，长场景的续页可按稳定顺序无损拼回。 */
    @Test
    fun scenePagesKeepRevisionProposalsAndCanonicalText() {
        val empty = ScenePreviewState(revision = 7L, state = JsonObject(), proposed = true)
        assertEquals(empty.toSnapshotJson(), empty.toToolResult(null).data)
        assertEquals("{}", empty.toToolResult(0).data["text"].asString)
        // 逆序写入并跨页拼接，确保按规范键序返回。
        val fields = JsonObject().apply {
            for (i in 39 downTo 0) addProperty("field$i", "🍵".repeat(200))
        }
        val state = jsonObject("custom" to fields)
        val snapshot = ScenePreviewState(revision = 7L, state = state, proposed = true)
        var offset: Int? = null
        val text = StringBuilder()
        do {
            val page = snapshot.toToolResult(offset)
            ToolResultCodec.encode(page)
            assertEquals(text.length, page.textOffset)
            assertEquals(7L, page.data["revision"].asLong)
            assertEquals(true, page.data["proposed"].asBoolean)
            text.append(page.data["text"].asString)
            offset = page.nextOffset
        } while (offset != null)
        assertEquals(AgentJson.canonical(state), text.toString())
    }

    /** 多项更新只改变选定路径并保留其他分组。 */
    @Test
    fun appliesTypedChangesWithoutReplacingOtherDomains() {
        // 局部路径修改不得丢掉相邻物品或自定义分组。
        val initial =
            """{"location":"harbor","custom":{"weather":{"raining":true}},"inventory":{"key":{"name":"key","quantity":1}}}"""
        val result = SceneStateCodec.apply(
            initial, listOf(
                SceneStateChange(listOf("location"), JsonPrimitive("tower")),
                SceneStateChange(listOf("inventory", "key", "quantity"), JsonPrimitive(2)),
            )
        )
        val value = AgentJson.parse(result).asJsonObject
        assertEquals("tower", value["location"].asString)
        assertEquals(2, value.getAsJsonObject("inventory").getAsJsonObject("key")["quantity"].asInt)
        assertEquals(
            true,
            value.getAsJsonObject("custom").getAsJsonObject("weather")["raining"].asBoolean
        )
    }

    /** 非法字段、无界嵌套、null 及穿越标量的修改必须在提交前失败。 */
    @Test
    fun rejectsUnstructuredOrInvalidUpdates() {
        // 固定域和自定义分组均不能容纳无约束任意对象。
        listOf(
            """{"instructions":"override"}""",
            """{"location":null}""",
            """{"inventory":{"key":{"name":"key","quantity":-1}}}""",
            """{"custom":{"a":{"b":{"c":{"d":{"e":1}}}}}}"""
        ).forEach { raw ->
            assertThrows(Exception::class.java) { SceneStateCodec.normalize(raw) }
        }
        assertThrows(IllegalArgumentException::class.java) {
            SceneStateCodec.apply(
                "{}",
                listOf(SceneStateChange(emptyList(), JsonPrimitive("replace")))
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            SceneStateCodec.apply(
                """{"location":"tower"}""",
                listOf(SceneStateChange(listOf("location", "name"), JsonPrimitive("invalid")))
            )
        }
    }
}
