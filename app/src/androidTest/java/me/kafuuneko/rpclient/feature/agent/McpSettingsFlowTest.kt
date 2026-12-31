package me.kafuuneko.rpclient.feature.agent

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.McpSettingsActivity
import me.kafuuneko.rpclient.feature.mcpsettings.McpSettingsViewModel
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsPageState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiState
import me.kafuuneko.rpclient.libs.agent.ToolFixtureServer
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpSecretEditMode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSaveInput
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpTransportType
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 从真实管理页新建、测试、查看详情、复核变更并删除连接；刷新行为只允许协议探测和目录查询。 */
class McpSettingsFlowTest {
    @get:Rule
    val rule = createAndroidComposeRule<McpSettingsActivity>()
    private val mContext = InstrumentationRegistry.getInstrumentation().targetContext

    /** 地址栏的临时查询串在重建后丢失，仍可选择保留或明确清除已保存的参数。 */
    @Test
    fun recreatedEditorCanKeepOrClearSavedQuery() {
        val repo = GlobalContext.get().get<McpRepository>()
        val url = "https://example.org/mcp"
        val input = McpServerSaveInput(
            existingId = null, name = "Query fixture", url = "$url?tools=lookup",
            transport = McpTransportType.StreamableHttp,
            bearerMode = McpSecretEditMode.Replace, bearerValue = "",
            headersMode = McpSecretEditMode.Replace, customHeaders = emptyList(),
        )
        val id = runBlocking { repo.saveServer(input) }
        try {
            val vm =
                rule.runOnIdle { ViewModelProvider(rule.activity)[McpSettingsViewModel::class.java] }

            fun state() = vm.uiStateFlow.value as? McpSettingsUiState.Normal
            fun editor() = state()?.page as? McpSettingsPageState.Editor

            // 先保留原值，再次编辑时切换到清除，两条路径都不能要求重填。
            for (clear in listOf(false, true)) {
                rule.waitUntil(8000) { state()?.busy == false }
                vm.emit(McpSettingsUiIntent.EditServer(id))
                rule.waitUntil(8000) { editor()?.hasExistingQuery == true && state()?.busy == false }
                rule.onAllNodes(hasSetTextAction())[1].performTextReplacement("$url?tools=draft")
                rule.waitUntil(8000) { editor()?.hasDraftQuery == true }
                rule.activityRule.scenario.recreate()
                waitFor(mContext.getString(R.string.mcp_query_keep))
                if (clear) {
                    rule.onNodeWithText(mContext.getString(R.string.credential_clear))
                        .performClick()
                    rule.waitUntil(8000) { editor()?.queryMode == McpSecretEditMode.Clear }
                    assertEquals(false, editor()?.hasDraftQuery)
                }
                rule.onNodeWithText(mContext.getString(R.string.save)).performClick()
                rule.waitUntil(8000) { state()?.page == McpSettingsPageState.ServerList && state()?.busy == false }
                assertEquals(!clear, runBlocking { repo.editorMeta(id)?.hasExistingQuery })
            }
        } finally {
            runBlocking { repo.deleteById(id) }
        }
    }

    /** 目录里的筛选词可用作工具名，回显凭据的定义只进入跳过计数。 */
    @Test
    fun manageRealEndpointWithoutInvokingTools() {
        var toolDescription = "Initial lookup contract"
        ToolFixtureServer { request ->
            val msg = AgentJson.parse(raw = request.body, maxDepth = 24).asJsonObject
            val result = when (msg["method"].asString) {
                "server/discover" -> jsonObject(
                    "supportedVersions" to JsonArray().apply { add("2026-07-28") },
                    "capabilities" to JsonObject(),
                    "instructions" to "Fixture server ready",
                )

                "tools/list" -> jsonObject(
                    "tools" to jsonArray(
                        listOf(
                            toolWithParameterConstraints(toolDescription),
                            jsonObject("name" to "first", "description" to "fixture-token"),
                            jsonObject("name" to "second", "description" to "fixture-token"),
                        )
                    ),
                    "ttlMs" to 0
                )

                else -> error("Unexpected method")
            }
            ToolFixtureServer.Reply(
                body = jsonObject(
                    "jsonrpc" to "2.0",
                    "id" to msg["id"],
                    "result" to result,
                ).toString()
            )
        }.use { endpoint ->
            val name = "MCP fixture ${System.nanoTime()}"
            rule.onNodeWithContentDescription(mContext.getString(R.string.mcp_add_server))
                .performClick()
            rule.waitUntil(5000) {
                rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().size >= 3
            }
            val fields = rule.onAllNodes(hasSetTextAction())
            fields[0].performTextInput(name)
            val url = endpoint.url.replace("tool.fixture", "127.0.0.1")
            fields[1].performTextInput("${url}?tools=lookup&token=fixture-token")
            rule.onNodeWithText(mContext.getString(R.string.save)).performClick()

            // 保存不会隐式联网，只有用户点击刷新后才会出现协商版本与工具统计。
            waitFor(name)
            assertEquals(0, endpoint.requests.size)
            rule.onNodeWithText(mContext.getString(R.string.content_search_refresh)).performClick()
            waitFor("2026-07-28")
            waitFor(mContext.getString(R.string.mcp_tools_count, 1))
            waitFor(mContext.getString(R.string.mcp_incompatible_count, 2))
            assertEquals(2, endpoint.requests.size)
            rule.onNode(isToggleable()).performClick()
            rule.waitUntil(5000) {
                rule.onAllNodes(isOn()).fetchSemanticsNodes().isNotEmpty()
            }

            // 已启用服务刷新后工具定义变更时，列表与详情应提示待核准并支持原地核准。
            toolDescription = "Updated lookup contract"
            rule.onNodeWithText(mContext.getString(R.string.content_search_refresh)).performClick()
            waitFor(mContext.getString(R.string.mcp_pending_review_count, 1))
            rule.onNodeWithText(name).performClick()
            waitFor(mContext.getString(R.string.mcp_approve_current_definitions))
            // 握手未声明工具能力时仍可获取目录，概览不能同时把已连接的服务标成未连接。
            val detailList = rule.onNode(hasScrollToIndexAction())
            detailList.performScrollToNode(hasText(mContext.getString(R.string.mcp_capabilities)))
            rule.onNodeWithText(mContext.getString(R.string.mcp_status_not_connected))
                .assertDoesNotExist()
            detailList.performScrollToIndex(0)
            rule.onNodeWithText(mContext.getString(R.string.mcp_view_tools)).performClick()
            waitFor(mContext.getString(R.string.mcp_tool_pending_review))
            rule.onNodeWithText(mContext.getString(R.string.mcp_approve_current_definitions))
                .performClick()
            waitFor(mContext.getString(R.string.mcp_tool_compatible))
            rule.onNodeWithContentDescription(mContext.getString(R.string.back)).performClick()
            waitFor(name)

            rule.onNodeWithContentDescription(mContext.getString(R.string.delete)).performClick()
            rule.onAllNodesWithText(mContext.getString(R.string.delete)).onLast().performClick()
            rule.waitUntil(5000) {
                rule.onAllNodesWithText(name).fetchSemanticsNodes().isEmpty()
            }
        }
    }

    private fun toolWithParameterConstraints(description: String): JsonObject = jsonObject(
        "name" to "lookup",
        "description" to description,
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
