package me.kafuuneko.rpclient.feature.agent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolUsage
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolConnectionListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsContentState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsTab
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiState
import me.kafuuneko.rpclient.feature.toolsettings.ui.ToolSettingsLayout
import me.kafuuneko.rpclient.libs.agent.connection.ResponseFormat
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.ui.theme.AppTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 小屏大字号验收工具列表与编辑弹窗，测试派发必须经过显式确认按钮且可取消。 */
class ToolSettingsLayoutTest {
    @get:Rule
    val rule = createComposeRule()
    private val mContext = InstrumentationRegistry.getInstrumentation().targetContext

    /** 常驻统计随状态展示，批量按钮和单项开关分别派发设置与草稿意图。 */
    @Test
    fun builtinUsageAndResidencyControls() {
        val item = BuiltinToolListItem("wait", R.string.agent_tool_wait, resident = false)
        val content = ToolSettingsContentState(
            tab = ToolSettingsTab.Builtins,
            builtins = listOf(item),
            builtinUsage = BuiltinToolUsage(0, 1, 120, true)
        )
        val state = mutableStateOf(ToolSettingsUiState.Normal(content = content))
        val actions = mutableListOf<ToolSettingsUiIntent>()
        rule.setContent {
            AppTheme(dynamicColor = false) {
                ToolSettingsLayout(uiState = state.value, emit = { actions.add(this) })
            }
        }
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_resident_tokens, 120))
            .assertIsDisplayed()
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_resident_all)).performClick()
        assertEquals(ToolSettingsUiIntent.SetAllBuiltinResidency(true), actions.single())

        // 策略关闭按需加载时隐藏批量操作按钮，仅展示直接加载状态徽章。
        rule.runOnIdle {
            state.value = state.value.copy(
                content = content.copy(
                    builtinUsage = BuiltinToolUsage(
                        residentCount = 1,
                        onDemandCount = 0,
                        tokens = 120,
                        discoveryEnabled = false,
                    ),
                ),
            )
        }
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_discovery_disabled, 1))
            .assertIsDisplayed()
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_resident_all))
            .assertDoesNotExist()

        // 整行可以切换，但只有点击保存才会真正写入。
        rule.runOnIdle {
            state.value = state.value.copy(
                dialog = ToolSettingsDialogState.BuiltinEditor(
                    toolId = item.id, defaultLabelRes = item.defaultLabelRes,
                    originalDescription = "Pause", resident = false
                )
            )
        }
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_resident)).performClick()
        assertEquals(ToolSettingsUiIntent.ChangeBuiltinResident(true), actions.last())
    }

    /** 回环地址和已授权的设备不显示额外引导。 */
    @Test
    fun lanAccessFollowsDestinationAndSystemGrant() {
        val connection = ToolConnectionListItem(
            id = "lan", name = "Local", url = "http://127.0.0.1/",
        )
        // 公网域名和停用的内网连接均不应触发列表提示。
        val lan = connection.copy(url = "http://192.168.1.8/")
        val state = mutableStateOf(
            value = ToolSettingsUiState.Normal(
                content = ToolSettingsContentState(
                    connections = listOf(
                        connection,
                        connection.copy(id = "public", url = "https://search.example.org/"),
                        lan.copy(id = "disabled", enabled = false),
                    ),
                ),
                localNetworkAccess = LocalNetworkAccess.Requestable,
            )
        )
        val actions = mutableListOf<ToolSettingsUiIntent>()
        rule.setContent {
            AppTheme(dynamicColor = false) {
                ToolSettingsLayout(uiState = state.value, emit = { actions.add(this) })
            }
        }
        val label = mContext.getString(R.string.tool_settings_lan_allow)
        rule.onNodeWithText(label).assertDoesNotExist()

        // 访问局域网其他主机时提供独立入口，点击不会直接发送测试请求。
        rule.runOnIdle {
            state.value = state.value.copy(
                content = ToolSettingsContentState(connections = listOf(lan)),
            )
        }
        rule.onNodeWithText(label).assertIsDisplayed().performClick()
        assertEquals(ToolSettingsUiIntent.AllowLocalNetwork(), actions.single())
        rule.runOnIdle {
            state.value = state.value.copy(localNetworkAccess = LocalNetworkAccess.SettingsRequired)
        }
        rule.onNodeWithText(mContext.getString(R.string.provider_lan_open_settings))
            .assertIsDisplayed()
        rule.runOnIdle {
            state.value = state.value.copy(localNetworkAccess = LocalNetworkAccess.Available)
        }
        rule.onNodeWithText(label).assertDoesNotExist()
        rule.onNodeWithText(mContext.getString(R.string.provider_lan_open_settings))
            .assertDoesNotExist()
    }

    /** 编辑局域网地址时提供系统授权操作，拒绝后可以从原表单进入设置。 */
    @Test
    fun localEditorOffersSystemPermissionOnlyForLanHost() {
        val connection = ToolConnectionListItem(
            id = "split",
            name = "Search",
            url = "https://search.example.com/",
        )
        val state = mutableStateOf(
            value = ToolSettingsUiState.Normal(
                content = ToolSettingsContentState(connections = listOf(connection)),
                localNetworkAccess = LocalNetworkAccess.Requestable,
            )
        )
        val actions = mutableListOf<ToolSettingsUiIntent>()
        rule.setContent {
            AppTheme(dynamicColor = false) {
                ToolSettingsLayout(uiState = state.value, emit = { actions.add(this) })
            }
        }
        val label = mContext.getString(R.string.tool_settings_lan_allow)
        rule.onNodeWithText(label).assertDoesNotExist()

        // 在编辑器切换为局域网地址后，保存之前即可申请系统权限。
        val editor = ToolSettingsDialogState.ConnectionEditor(
            id = connection.id, mode = ToolSettingsEditorMode.Edit, url = "http://nas.local/",
        )
        rule.runOnIdle { state.value = state.value.copy(dialog = editor) }
        rule.onNodeWithText(label).performScrollTo().assertIsDisplayed().performClick()
        assertEquals(ToolSettingsUiIntent.AllowLocalNetwork(), actions.single())
        rule.runOnIdle {
            state.value = state.value.copy(localNetworkAccess = LocalNetworkAccess.SettingsRequired)
        }
        val settings = mContext.getString(R.string.provider_lan_open_settings)
        rule.onNodeWithText(settings).performScrollTo().assertIsDisplayed()
        rule.runOnIdle {
            state.value =
                state.value.copy(dialog = editor.copy(url = "https://search.example.org/"))
        }
        rule.onNodeWithText(settings).assertDoesNotExist()
    }

    @Test
    fun narrowLargeFontLayoutsKeepActionsReachableInBothThemes() {
        val dark = mutableStateOf(value = false)
        val state = mutableStateOf(
            value = ToolSettingsUiState.Normal(
                content = ToolSettingsContentState(
                    tools = listOf(
                        HttpToolListItem(
                            id = "fixture",
                            name = "custom_search_with_a_long_model_function_name",
                            description = "Search remote documents",
                            kind = "Http",
                            enabled = true,
                            needsConfiguration = true,
                        )
                    ),
                    connections = listOf(
                        ToolConnectionListItem(
                            id = "connection",
                            name = "Fixture connection",
                            url = "https://tool.fixture/search",
                            method = "POST",
                            authMode = "Bearer",
                            hasCredential = true,
                            boundToolCount = 1,
                        )
                    ),
                )
            )
        )
        val actions = mutableListOf<ToolSettingsUiIntent>()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
                AppTheme(darkTheme = dark.value, dynamicColor = false) {
                    Box(modifier = Modifier.width(320.dp).fillMaxSize()) {
                        ToolSettingsLayout(uiState = state.value, emit = { actions.add(this) })
                    }
                }
            }
        }
        // 列表在窄屏和大字号下仍保留多行操作，不依赖横向滚动触达编辑入口。
        rule.onNodeWithText(mContext.getString(R.string.edit)).assertIsDisplayed().performClick()
        assertEquals(ToolSettingsUiIntent.EditTool("fixture"), actions.single())
        rule.runOnIdle { dark.value = true }
        rule.waitForIdle()
        rule.runOnIdle {
            state.value = state.value.copy(
                dialog = ToolSettingsDialogState.ToolEditor(
                    id = "fixture",
                    mode = ToolSettingsEditorMode.Edit,
                    name = "web_search",
                    description = "Search public web",
                )
            )
        }
        rule.onNodeWithText(mContext.getString(R.string.save)).assertIsDisplayed()
    }

    /** 预览由响应页显式触发，取消预览后保留原有页签和选择器草稿。 */
    @Test
    fun previewKeepsHtmlEditorOpenUntilExplicitSend() {
        val draft = ToolSettingsDialogState.ToolEditor(
            id = "fixture", mode = ToolSettingsEditorMode.Create, format = ResponseFormat.Html
        )
        val state = mutableStateOf(ToolSettingsUiState.Normal(dialog = draft))
        val actions = mutableListOf<ToolSettingsUiIntent>()
        rule.setContent {
            AppTheme(dynamicColor = false) {
                ToolSettingsLayout(uiState = state.value, emit = { actions.add(this) })
            }
        }
        // 预览打开时不能直接派发外部请求。
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_tab_response)).performClick()
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_preview)).performScrollTo()
            .performClick()
        assertEquals(ToolSettingsUiIntent.PreviewTool, actions.single())
        rule.runOnIdle {
            state.value = state.value.copy(
                dialog = ToolSettingsDialogState.Test(
                    confirmedDigest = "fixture",
                    toolId = draft.id,
                    toolName = "search",
                    draft = draft,
                    search = true,
                    destination = "GET example.org"
                )
            )
        }
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_search_query))
            .assertIsDisplayed()
        rule.runOnIdle { state.value = state.value.copy(dialog = draft) }
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_css_item)).performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun testDialogShowsDestinationRequiresExplicitSendAndSupportsCancel() {
        val actions = mutableListOf<ToolSettingsUiIntent>()
        val state = mutableStateOf(
            value = ToolSettingsUiState.Normal(
                dialog = ToolSettingsDialogState.Test(
                    confirmedDigest = "fixture",
                    toolId = "fixture",
                    toolName = "web_search",
                    destination = "POST tool.fixture",
                    arguments = "{\"query\":\"public reference\"}",
                )
            )
        )
        rule.setContent {
            AppTheme(dynamicColor = false) {
                ToolSettingsLayout(
                    uiState = state.value,
                    emit = { actions.add(this) },
                )
            }
        }
        // 展示目标与参数后仍不派发，只有用户点击测试按钮才产生运行意图。
        rule.onNodeWithText("POST tool.fixture").assertIsDisplayed()
        assertTrue(actions.isEmpty())
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_run_test)).performClick()
        assertEquals(ToolSettingsUiIntent.RunTest, actions.single())

        // 请求进行中时允许用户显式取消，避免长超时锁死弹窗。
        rule.runOnIdle {
            val dialog = state.value.dialog as ToolSettingsDialogState.Test
            state.value = state.value.copy(dialog = dialog.copy(running = true))
        }
        rule.onNodeWithText(mContext.getString(R.string.tool_settings_test_cancel))
            .assertIsDisplayed()
            .performClick()
        assertEquals(ToolSettingsUiIntent.CancelTest, actions.last())
    }

}
