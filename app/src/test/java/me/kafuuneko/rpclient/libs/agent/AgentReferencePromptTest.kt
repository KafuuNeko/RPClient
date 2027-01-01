package me.kafuuneko.rpclient.libs.agent

import me.kafuuneko.rpclient.libs.agent.runtime.AgentToolHistory
import me.kafuuneko.rpclient.libs.agent.runtime.renderAgentSceneState
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.macro.MacroValue
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.room.entity.SceneState
import me.kafuuneko.rpclient.libs.room.entity.ToolInvocation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 覆盖 Agent 参考块的读取权限、字面值边界和工具历史预算。 */
class AgentReferencePromptTest {
    private val mScope = MacroScope(
        mapOf(
            "user" to MacroValue.Literal("Alex"),
            "char" to MacroValue.Literal("Lyra"),
            "group" to MacroValue.Literal("Party"),
        )
    )

    /** 已有状态始终可读，空状态提示仅在允许初始化时发送。 */
    @Test
    fun sceneTemplatesRespectAccessAndNeverExpandJson() {
        val empty = SceneState("test", revision = 7)
        val scene = empty.copy(stateJson = """{"location":"{{user}} <CHAR> {{revision}}"}""")
        val defaults = PromptTemplateSnapshot.defaults()
        assertEquals(
            "[Scene state (revision=7)]\n" + scene.stateJson,
            defaults.renderAgentSceneState(scene, canUpdate = false, scope = mScope)
        )
        assertEquals(
            "[Scene state (revision=7, empty)]",
            defaults.renderAgentSceneState(empty, canUpdate = true, scope = mScope)
        )

        // 专用宏只在模板中解析，剧情字段与模板同名时仍保留 JSON 原文。
        val custom = PromptTemplateSnapshot.resolve(
            1, 1, mapOf(
                "agent_scene_state" to "{{group}} {{char}} #{{revision}} {{ SCENESTATE }}",
                "agent_empty_scene_state" to "{{user}} #{{revision}}",
            )
        )
        assertEquals(
            "Party Lyra #7 " + scene.stateJson,
            custom.renderAgentSceneState(scene, canUpdate = false, scope = mScope)
        )
        assertNull(custom.renderAgentSceneState(empty, canUpdate = false, scope = mScope))
        assertEquals(
            "Alex #7",
            custom.renderAgentSceneState(empty, canUpdate = true, scope = mScope)
        )

        // 两种模板都允许显式清空，防止回退到默认文案或另一种状态。
        val hidden = PromptTemplateSnapshot.resolve(
            1, 2, mapOf("agent_scene_state" to "", "agent_empty_scene_state" to "  ")
        )
        assertNull(hidden.renderAgentSceneState(scene, canUpdate = true, scope = mScope))
        assertNull(hidden.renderAgentSceneState(empty, canUpdate = true, scope = mScope))
    }

    /** 用字符数代替分词成本，验证模板开销恰好达到上限与超过上限时的取舍。 */
    @Test
    fun toolHistoryChargesTheRenderedTemplateAndRetainsNewestOutcomes() {
        val latest = ToolInvocation(
            id = "a", runId = "run", stepId = 2, ordinal = 0, remoteCallId = null,
            toolId = "roll_dice", contractVersion = 1, definitionDigest = "", argumentsDigest = "",
            displaySummary = "private reason = 5", createdAt = 0,
        )
        val older =
            latest.copy(id = "b", stepId = 1, toolId = "calculate", displaySummary = "x = 2")
        val history = listOf(latest, older)
        val defaults = PromptTemplateSnapshot.defaults()
        val result = AgentToolHistory.draft(history, defaults, mScope) { it.length }
        assertEquals("[Recent tool outcomes]\n- calculate: 2\n- roll_dice: 5", result?.content)

        // 模板两次引用正文时必须同时计量，并保留最新一条的完整结果。
        fun render(template: String): String? {
            val preset =
                PromptTemplateSnapshot.resolve(1, 1, mapOf("agent_tool_outcomes" to template))
            return AgentToolHistory.draft(history, preset, mScope) { it.length }?.content
        }

        val body = "Lyra - roll_dice: 5 / - roll_dice: 5"
        val prefix = "X".repeat(384 - body.length)
        val template = prefix + "{{char}} {{toolOutcomes}} / {{toolOutcomes}}"
        assertEquals(prefix + body, render(template))
        assertNull(render("!$template"))
        assertNull(render(" "))
        assertNull(AgentToolHistory.draft(emptyList(), defaults, mScope) { it.length })
    }
}
