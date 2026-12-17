package me.kafuuneko.rpclient.feature.contextbehavior.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.contextbehavior.presentation.ContextBehaviorUiIntent
import me.kafuuneko.rpclient.feature.contextbehavior.presentation.ContextBehaviorUiState
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentPinkColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.NumberSettingRow
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.SettingsDetailScaffold
import me.kafuuneko.rpclient.ui.widgets.SettingsDropdown
import me.kafuuneko.rpclient.ui.widgets.titleRes

/**
 * 上下文与提示词行为设置页 Compose 主入口。
 *
 * @param uiState 当前页面状态树。
 * @param emit 将交互意图发送至 ViewModel。
 */
@Composable
fun ContextBehaviorLayout(
    uiState: ContextBehaviorUiState,
    emit: ContextBehaviorUiIntent.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    // 离开页面前主动清除焦点，确保失焦自动保存的历史条数上限先提交再退出。
    BackHandler(enabled = uiState is ContextBehaviorUiState.Normal) {
        focusManager.clearFocus()
        ContextBehaviorUiIntent.Back.emit()
    }
    when (uiState) {
        ContextBehaviorUiState.None -> Unit
        is ContextBehaviorUiState.Finished -> ContextBehaviorLayout(
            uiState = uiState.previous,
            emit = {},
        )

        is ContextBehaviorUiState.Normal -> {
            SettingsDetailScaffold(
                title = stringResource(R.string.settings_context_behavior_title),
                onBack = { ContextBehaviorUiIntent.Back.emit() },
                clearFocusOnBack = true,
            ) {
                item(key = "context_behavior_card") {
                    ContextBehaviorCard(
                        state = uiState,
                        emit = emit,
                    )
                }
            }
        }
    }
}

@Composable
private fun ContextBehaviorCard(
    state: ContextBehaviorUiState.Normal,
    emit: ContextBehaviorUiIntent.() -> Unit,
) {
    // 表单区收敛示例对话策略与历史条数上限，下方排列思考块与裁剪提示开关。
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SettingsDropdown(
                label = stringResource(R.string.prompt_example_behavior_title),
                selected = state.exampleDialogueBehavior,
                options = ExampleDialogueBehavior.entries,
                optionTitleRes = { behavior -> behavior.titleRes() },
                onSelect = { behavior ->
                    ContextBehaviorUiIntent.SelectExampleDialogueBehavior(behavior).emit()
                },
            )
            NumberSettingRow(
                title = stringResource(R.string.prompt_max_history_messages),
                value = state.maxHistoryMessages.toString(),
                helper = stringResource(R.string.prompt_max_history_messages_helper),
                onValueChange = { text ->
                    ContextBehaviorUiIntent.ChangeMaxHistoryMessages(text).emit()
                },
            )
        }
        RpSettingsDivider(startIndent = false)
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Psychology,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.prompt_include_think_context_title),
            checked = state.includeThinkInContext,
            onCheckedChange = { enabled ->
                ContextBehaviorUiIntent.ToggleIncludeThinkInContext(enabled).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            icon = Icons.Rounded.NotificationsActive,
            iconColor = AccentPinkColor,
            iconContainerColor = AccentPinkColor.copy(alpha = 0.14f),
            title = stringResource(R.string.context_trimming_alert),
            checked = state.contextTrimmingAlert,
            onCheckedChange = { enabled ->
                ContextBehaviorUiIntent.ToggleContextTrimmingAlert(enabled).emit()
            },
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ContextBehaviorLayoutPreview() {
    AppTheme(dynamicColor = false) {
        ContextBehaviorLayout(
            uiState = ContextBehaviorUiState.Normal(
                exampleDialogueBehavior = ExampleDialogueBehavior.Normal,
                maxHistoryMessages = 500,
                includeThinkInContext = true,
                contextTrimmingAlert = true,
            ),
            emit = {},
        )
    }
}
