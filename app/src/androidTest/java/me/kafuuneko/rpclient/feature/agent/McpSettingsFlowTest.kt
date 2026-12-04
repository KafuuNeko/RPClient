package me.kafuuneko.rpclient.feature.agent

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.McpSettingsActivity
import me.kafuuneko.rpclient.libs.agent.ToolFixtureServer
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** 从真实管理页新建、测试、查看详情并删除连接；刷新行为只允许协议探测和目录查询。 */
class McpSettingsFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<McpSettingsActivity>()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun manageRealEndpointWithoutInvokingTools() {
        ToolFixtureServer { request ->
            val msg = AgentJson.parse(request.body, maxDepth = 24).asJsonObject
            val result = when (msg["method"].asString) {
                "server/discover" -> jsonObject(
                    "supportedVersions" to JsonArray().apply { add("2026-07-28") },
                    "capabilities" to jsonObject("tools" to JsonObject()),
                    "instructions" to "Fixture server ready",
                )

                "tools/list" -> jsonObject(
                    "tools" to jsonArray(listOf(toolWithParameterConstraints())),
                    "ttlMs" to 0
                )

                else -> error("Unexpected method")
            }
            ToolFixtureServer.Reply(
                jsonObject(
                    "jsonrpc" to "2.0",
                    "id" to msg["id"],
                    "result" to result,
                ).toString()
            )
        }.use { endpoint ->
            val name = "MCP fixture ${System.nanoTime()}"
            rule.onNodeWithContentDescription(context.getString(R.string.mcp_add_server))
                .performClick()
            rule.waitUntil(5000) {
                rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= 3
            }
            val fields = rule.onAllNodes(hasSetTextAction())
            fields[0].performTextInput(name)
            fields[1].performTextInput(endpoint.url.replace("tool.fixture", "127.0.0.1"))
            val allowLocalText = context.getString(R.string.tool_settings_allow_private)
            rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText(allowLocalText))
            rule.onNodeWithText(allowLocalText).performClick()
            rule.onNodeWithText(context.getString(R.string.save)).performClick()

            // 保存不会隐式联网，只有用户点击刷新后才会出现协商版本与工具统计。
            waitFor(name)
            assertEquals(0, endpoint.requests.size)
            rule.onNodeWithText(context.getString(R.string.content_search_refresh)).performClick()
            waitFor("2026-07-28")
            waitFor(context.getString(R.string.mcp_tools_count, 1))
            assertEquals(2, endpoint.requests.size)
            rule.onNode(isToggleable()).performClick()
            rule.onNodeWithContentDescription(context.getString(R.string.delete)).performClick()
            rule.onAllNodesWithText(context.getString(R.string.delete)).onLast().performClick()
            rule.waitUntil(5000) {
                rule.onAllNodesWithText(name).fetchSemanticsNodes().isEmpty()
            }
        }
    }

    private fun toolWithParameterConstraints(): JsonObject = jsonObject(
        "name" to "lookup",
        "inputSchema" to jsonObject(
            "type" to "object",
            "properties" to jsonObject(
                "language" to jsonObject("type" to "string", "pattern" to "^[A-Za-z]{2}$"),
                "storyId" to jsonObject("type" to "integer", "exclusiveMinimum" to 0),
            ),
        ),
    )

    private fun waitFor(text: String) = rule.waitUntil(8000) {
        rule.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    }
}
