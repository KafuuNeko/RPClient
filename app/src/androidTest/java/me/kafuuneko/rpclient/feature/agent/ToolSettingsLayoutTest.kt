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
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolConnectionListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsContentState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiState
import me.kafuuneko.rpclient.feature.toolsettings.ui.ToolSettingsLayout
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

    /** 私网许可与系统授权独立，回环地址和已授权的设备不显示额外引导。 */
    @Test
    fun lanAccessFollowsDestinationAndSystemGrant() {
        val connection = ToolConnectionListItem(
            id = "lan", name = "Local", url = "http://127.0.0.1/", allowPrivateAddresses = true,
        )
        // 显式放行的公网域名，停用或未放行的内网连接均不应触发列表提示。
        val lan = connection.copy(url = "http://192.168.1.8/")
        val state = mutableStateOf(
            ToolSettingsUiState.Normal(
                content = ToolSettingsContentState(
                    connections = listOf(
                        connection,
                        connection.copy(id = "public", url = "https://search.example.org/"),
                        lan.copy(id = "disabled", enabled = false),
                        lan.copy(id = "blocked", allowPrivateAddresses = false),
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

    /** 分流域名只在编辑当前连接时提供授权操作，拒绝后可以从原表单进入设置。 */
    @Test
    fun customDomainKeepsManualNetworkAccessInConnectionEditor() {
        val connection = ToolConnectionListItem(
            id = "split",
            name = "Search",
            url = "https://search.example.com/",
            allowPrivateAddresses = true,
        )
        val state = mutableStateOf(
            ToolSettingsUiState.Normal(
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

        // 同一域名可通过私网 DNS 解析，编辑表单允许用户主动申请系统权限。
        val editor = ToolSettingsDialogState.ConnectionEditor(
            id = connection.id, mode = ToolSettingsEditorMode.Edit, url = connection.url,
            allowPrivateAddresses = connection.allowPrivateAddresses,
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
            state.value = state.value.copy(dialog = editor.copy(allowPrivateAddresses = false))
        }
        rule.onNodeWithText(settings).assertDoesNotExist()
    }

    @Test
    fun narrowLargeFontLayoutsKeepActionsReachableInBothThemes() {
        val dark = mutableStateOf(false)
        val state = mutableStateOf(
            ToolSettingsUiState.Normal(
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
                            allowPrivateAddresses = false,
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

    @Test
    fun testDialogShowsDestinationRequiresExplicitSendAndSupportsCancel() {
        val actions = mutableListOf<ToolSettingsUiIntent>()
        val state = mutableStateOf(
            ToolSettingsUiState.Normal(
                dialog = ToolSettingsDialogState.Test(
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
