package me.kafuuneko.rpclient.feature.summarysettings.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.summarysettings.model.SummaryProviderItem
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummaryConversationState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummaryGeneralState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummaryInjectionState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsTab
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsUiIntent
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsUiState
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.summary.SUMMARY_CONTEXT_PERCENT_RANGE
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.NumberSettingRow
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpPercentageSlider
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.SettingsDetailScaffold
import me.kafuuneko.rpclient.ui.widgets.SettingsDropdown
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground

/**
 * 摘要记忆设置页 Compose 主入口。
 *
 * @param uiState 当前页面状态树。
 * @param emit 将交互意图发送至 ViewModel。
 */
@Composable
fun SummarySettingsLayout(
    uiState: SummarySettingsUiState,
    emit: SummarySettingsUiIntent.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    // 离开页面前主动清除焦点，确保失焦自动保存的数字输入框先提交再退出。
    BackHandler(enabled = uiState is SummarySettingsUiState.Normal) {
        focusManager.clearFocus()
        SummarySettingsUiIntent.Back.emit()
    }
    when (uiState) {
        SummarySettingsUiState.None -> Unit
        is SummarySettingsUiState.Finished -> SummarySettingsLayout(
            uiState = uiState.previous,
            emit = {},
        )

        is SummarySettingsUiState.Normal -> {
            SettingsDetailScaffold(
                title = stringResource(R.string.summary_memory),
                onBack = { SummarySettingsUiIntent.Back.emit() },
                clearFocusOnBack = true,
            ) {
                item(key = "summary_panel") {
                    SummaryPanel(
                        state = uiState,
                        emit = emit,
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryPanel(
    state: SummarySettingsUiState.Normal,
    emit: SummarySettingsUiIntent.() -> Unit,
) {
    // 分段标签与表单共用设置分组卡片，切换时仅替换内部对应表单。
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            RpSegmentedTabs(
                tabs = SummarySettingsTab.entries,
                selectedTab = state.selectedTab,
                onTabSelected = { tab -> SummarySettingsUiIntent.SelectTab(tab).emit() },
                tabLabel = { tab -> stringResource(tab.titleRes()) },
            )
            when (state.selectedTab) {
                SummarySettingsTab.General -> GeneralSummarySettings(
                    state = state.generalState,
                    emit = emit,
                )

                SummarySettingsTab.Conversation -> ConversationSummarySettings(
                    state = state.conversationState,
                    emit = emit,
                )
            }
        }
    }
}

@Composable
private fun GeneralSummarySettings(
    state: SummaryGeneralState,
    emit: SummarySettingsUiIntent.() -> Unit,
) {
    // 模型选择和输出限制由单聊与群聊共享，切换摘要模式不会清空。
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SummaryProviderSelector(
            selectedProviderId = state.selectedProviderId,
            providers = state.providers,
            onSelect = { id -> SummarySettingsUiIntent.SelectProvider(id).emit() },
        )
        NumberSettingRow(
            title = stringResource(R.string.summary_target_words),
            value = state.wordsLimit.toString(),
            onValueChange = { text -> SummarySettingsUiIntent.ChangeWordsLimit(text).emit() },
        )
        NumberSettingRow(
            title = stringResource(R.string.summary_response_tokens),
            value = state.responseTokens.toString(),
            onValueChange = { text -> SummarySettingsUiIntent.ChangeResponseTokens(text).emit() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SummaryProviderSelector(
    selectedProviderId: Long,
    providers: List<SummaryProviderItem>,
    onSelect: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedProvider = providers.firstOrNull { provider -> provider.id == selectedProviderId }
    val selectedName = selectedProvider?.displayName()
        ?: stringResource(R.string.follow_global_model)

    // 首位提供跟随全局模型选项，下方依次列出可用摘要模型配置。
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.summary_model_config)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .generalContentBackground(
                    shape = RoundedCornerShape(12.dp),
                    hasLabel = true,
                ),
            shape = RoundedCornerShape(12.dp),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.follow_global_model)) },
                onClick = {
                    onSelect(0L)
                    expanded = false
                },
            )
            providers.forEach { provider ->
                DropdownMenuItem(
                    text = { Text(provider.displayName()) },
                    onClick = {
                        onSelect(provider.id)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun SummaryProviderItem.displayName(): String {
    val displayName = name.ifBlank { stringResource(R.string.unnamed_model_config) }
    return if (isEnabled) {
        displayName
    } else {
        stringResource(R.string.disabled_model_config_format, displayName)
    }
}

@Composable
private fun ConversationSummarySettings(
    state: SummaryConversationState,
    emit: SummarySettingsUiIntent.() -> Unit,
) {
    // 自动触发开关与触发依据置顶，下方按所选策略动态展示对应阈值和注入配置。
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        RpSettingsSwitchTile(
            icon = Icons.Rounded.AutoAwesome,
            title = stringResource(R.string.auto_summarize),
            checked = state.autoSummaryEnabled,
            onCheckedChange = { enabled ->
                SummarySettingsUiIntent.ToggleAutoSummary(enabled).emit()
            },
        )
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Tune,
            title = stringResource(R.string.summary_by_context),
            checked = state.summaryByContextEnabled,
            onCheckedChange = { enabled ->
                SummarySettingsUiIntent.ToggleSummaryByContext(enabled).emit()
            },
        )
        // 两种触发阈值各自持久化，切换依据时仅展示当前生效控件。
        if (state.summaryByContextEnabled) {
            RpPercentageSlider(
                title = stringResource(R.string.summary_context_percent),
                value = state.triggerContextPercent,
                valueRange = SUMMARY_CONTEXT_PERCENT_RANGE,
                onValueChange = { value ->
                    SummarySettingsUiIntent.ChangeTriggerContextPercent(value).emit()
                },
            )
        } else {
            NumberSettingRow(
                title = stringResource(R.string.summary_update_every_messages),
                value = state.triggerMessageCount.toString(),
                onValueChange = { text ->
                    SummarySettingsUiIntent.ChangeTriggerMessageCount(text).emit()
                },
            )
        }
        SettingsDropdown(
            label = stringResource(R.string.summary_mode),
            selected = state.mode,
            options = SummaryMode.entries,
            optionTitleRes = { mode -> mode.titleRes() },
            onSelect = { mode -> SummarySettingsUiIntent.SelectMode(mode).emit() },
        )
        if (state.mode == SummaryMode.Raw) {
            NumberSettingRow(
                title = stringResource(R.string.summary_max_messages_per_request),
                value = state.maxMessagesPerRequest.toString(),
                helper = stringResource(R.string.summary_max_messages_helper),
                onValueChange = { text ->
                    SummarySettingsUiIntent.ChangeMaxMessagesPerRequest(text).emit()
                },
            )
        }
        SettingsDropdown(
            label = stringResource(R.string.summary_injection_position),
            selected = state.injectionState.position,
            options = SummaryInjectionPosition.entries,
            optionTitleRes = { position -> position.titleRes() },
            onSelect = { position ->
                SummarySettingsUiIntent.SelectInjectionPosition(position).emit()
            },
        )
        val injectionState = state.injectionState
        if (injectionState is SummaryInjectionState.InChat) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                        shape = RoundedCornerShape(14.dp),
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                NumberSettingRow(
                    title = stringResource(R.string.summary_injection_depth),
                    value = injectionState.depth.toString(),
                    onValueChange = { text ->
                        SummarySettingsUiIntent.ChangeInjectionDepth(text).emit()
                    },
                )
                Text(
                    text = stringResource(R.string.summary_injection_role),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SummaryInjectionRole.entries.forEach { role ->
                        PageFilterChip(
                            selected = role == injectionState.role,
                            onClick = {
                                SummarySettingsUiIntent.SelectInjectionRole(role).emit()
                            },
                            label = { Text(stringResource(role.titleRes())) },
                            shape = RoundedCornerShape(10.dp),
                        )
                    }
                }
            }
        }
    }
}

@StringRes
private fun SummarySettingsTab.titleRes(): Int = when (this) {
    SummarySettingsTab.General -> R.string.general_summary_memory
    SummarySettingsTab.Conversation -> R.string.conversation_summary_memory
}

@StringRes
private fun SummaryMode.titleRes(): Int = when (this) {
    SummaryMode.Raw -> R.string.summary_mode_raw
    SummaryMode.Classic -> R.string.summary_mode_classic
}

@StringRes
private fun SummaryInjectionPosition.titleRes(): Int = when (this) {
    SummaryInjectionPosition.None -> R.string.summary_position_none
    SummaryInjectionPosition.BeforeMain -> R.string.summary_position_before_main
    SummaryInjectionPosition.AfterMain -> R.string.summary_position_after_main
    SummaryInjectionPosition.InChat -> R.string.summary_position_in_chat
}

@StringRes
private fun SummaryInjectionRole.titleRes(): Int = when (this) {
    SummaryInjectionRole.System -> R.string.summary_role_system
    SummaryInjectionRole.User -> R.string.summary_role_user
    SummaryInjectionRole.Assistant -> R.string.summary_role_assistant
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun SummarySettingsLayoutPreview() {
    // 展示自动摘要开启后的附加设置，检查长列表中的触发条件。
    AppTheme(dynamicColor = false) {
        SummarySettingsLayout(
            uiState = SummarySettingsUiState.Normal(
                selectedTab = SummarySettingsTab.Conversation,
                generalState = SummaryGeneralState(
                    selectedProviderId = 0L,
                    providers = listOf(
                        SummaryProviderItem(id = 1L, name = "Gemini Flash", isEnabled = true),
                    ),
                    wordsLimit = 500,
                    responseTokens = 800,
                ),
                conversationState = SummaryConversationState(
                    autoSummaryEnabled = true,
                    summaryByContextEnabled = false,
                    triggerMessageCount = 20,
                    mode = SummaryMode.Raw,
                    maxMessagesPerRequest = 0,
                    injectionState = SummaryInjectionState.InChat(
                        depth = 4,
                        role = SummaryInjectionRole.System,
                    ),
                ),
            ),
            emit = {},
        )
    }
}
