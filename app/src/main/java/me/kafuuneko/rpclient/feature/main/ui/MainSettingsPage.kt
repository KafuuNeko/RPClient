package me.kafuuneko.rpclient.feature.main.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.AutoDelete
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image as ImageIcon
import androidx.compose.material.icons.rounded.Http
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.ScatterPlot
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Stream
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.main.model.MainProviderItem
import me.kafuuneko.rpclient.feature.main.presentation.MainAgentSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainAppearanceSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainChatDataManagementState
import me.kafuuneko.rpclient.feature.main.presentation.MainContextBehaviorSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainDebugSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainExperienceSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainGenerationSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeRecentState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeResourceState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeState
import me.kafuuneko.rpclient.feature.main.presentation.MainMemoryLimitField
import me.kafuuneko.rpclient.feature.main.presentation.MainMemorySettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainPage
import me.kafuuneko.rpclient.feature.main.presentation.MainPromptMemorySummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryOverviewState
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUiState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserAvatarState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserIdentitySummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainVectorSummaryState
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.model.AppThemeMode
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentBlueColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentPinkColor
import me.kafuuneko.rpclient.ui.theme.AccentRedColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.ProviderBrandBadge
import me.kafuuneko.rpclient.ui.widgets.ProviderStatusBadge
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile
import me.kafuuneko.rpclient.ui.widgets.UserAvatarView
import me.kafuuneko.rpclient.ui.widgets.UserPersonaPicker
import me.kafuuneko.rpclient.ui.widgets.titleRes

/**
 * 全局设置概览页入口，保留高频快切控件，将全部全屏详情配置统一交由独立 Activity 承载。
 *
 * @param state 设置概览页状态树。
 * @param emit 将交互意图回传主页 ViewModel。
 */
@Composable
internal fun MainSettingsPage(
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    val listState = rememberLazyListState()
    RpLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding(),
        state = listState,
        contentPadding = PaddingValues(
            start = 18.dp,
            top = 8.dp,
            end = 18.dp,
            bottom = 110.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "status_bar_spacer") {
            Spacer(modifier = Modifier.statusBarsPadding())
        }

        // 用户身份紧凑卡，支持快速切换当前人设并进入独立身份编辑页。
        item(key = "header_identity") {
            RpSectionHeader(title = stringResource(R.string.user_identity))
        }
        item(key = "panel_identity") {
            UserIdentityCompactPanel(state = state.identityState, emit = emit)
        }

        // 外观主题与明暗快切
        item(key = "header_appearance") {
            RpSectionHeader(title = stringResource(R.string.appearance_title))
        }
        item(key = "panel_appearance") {
            AppearancePanel(state = state.appearanceState, emit = emit)
        }

        // 模型与服务：当前对话模型快切 + 对话模型 / 生成参数 / 向量化 API 统一分组
        item(key = "header_models") {
            RpSectionHeader(title = stringResource(R.string.settings_models_section))
        }
        item(key = "panel_active_model") {
            ActiveProviderQuickCard(state = state.providerState, emit = emit)
        }
        item(key = "panel_model_services") {
            ModelServicesGroup(state = state, emit = emit)
        }

        // 提示词与上下文：预设、摘要、世界书、上下文行为
        item(key = "header_prompt_memory") {
            RpSectionHeader(title = stringResource(R.string.prompt_and_memory_section))
        }
        item(key = "panel_prompt_memory") {
            PromptAndMemoryGroup(state = state.promptMemoryState, emit = emit)
        }

        // Agent 与工具：独立分区，将默认开关与策略、工具、MCP 收拢在同一卡片内
        item(key = "header_agent") {
            RpSectionHeader(title = stringResource(R.string.settings_agent_section))
        }
        item(key = "panel_agent") {
            AgentAndToolsGroup(state = state.agentSummaryState, emit = emit)
        }

        // 记忆：独立分区，将新建默认自动召回开关、全局召回额度与记忆中心收拢在同一卡片内
        item(key = "header_memory") {
            RpSectionHeader(title = stringResource(R.string.memory_section_title))
        }
        item(key = "panel_memory") {
            MemorySettingsGroup(state = state.memorySettingsState, emit = emit)
        }

        // 对话与写作体验：收编流式输出、扮演位置、思考分离、故事预览与图片发送
        item(key = "header_experience") {
            RpSectionHeader(title = stringResource(R.string.settings_experience_section))
        }
        item(key = "panel_experience") {
            ConversationExperienceGroup(state = state.experienceState, emit = emit)
        }

        // 数据与系统：数据管理与调试日志按各自卡片分组展示
        item(key = "header_system") {
            RpSectionHeader(title = stringResource(R.string.system_and_data_section))
        }
        item(key = "panel_data_management") {
            DataManagementGroup(state = state, emit = emit)
        }
        item(key = "panel_debug") {
            DebugGroup(
                debugState = state.debugState,
                emit = emit,
            )
        }

        // 应用信息：将关于入口独立成区，与开发者调试选项明确隔离
        item(key = "header_about") {
            RpSectionHeader(title = stringResource(R.string.about_app_information))
        }
        item(key = "panel_about") {
            AboutGroup(
                appVersionName = state.appVersionName,
                emit = emit,
            )
        }
    }
}

/** 首页紧凑人设卡片，提供头像预览、快速人设切换以及完整身份编辑页入口。 */
@Composable
private fun UserIdentityCompactPanel(
    state: MainUserIdentitySummaryState,
    emit: MainUiIntent.() -> Unit,
) {
    val avatarImage = (state.avatarState as? MainUserAvatarState.Configured)?.image
    val subtitle = state.descriptionPreview.ifBlank { null }

    // 概览页只保留高频快切，人设增删、改名、描述编辑与头像裁剪统一收口至独立页。
    RpSettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            UserAvatarView(
                userName = state.userName,
                avatarImage = avatarImage,
                size = 54.dp,
                showEditBadge = false,
                onClick = { MainUiIntent.OpenUserIdentitySettings.emit() },
            )
            UserPersonaPicker(
                state = state.persona,
                modifier = Modifier.weight(1f),
                onSelect = { id -> MainUiIntent.SelectPersona(id).emit() },
            )
        }
        RpSettingsDivider(startIndent = false)
        RpSettingsTile(
            icon = Icons.Rounded.Person,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.settings_edit_user_identity),
            subtitle = subtitle,
            onClick = { MainUiIntent.OpenUserIdentitySettings.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

@Composable
private fun AppearancePanel(
    state: MainAppearanceSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Palette,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.appearance_theme),
            subtitle = stringResource(R.string.appearance_entry_desc),
            onClick = { MainUiIntent.OpenAppearance.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider(startIndent = false)
        // 使用可换行选项，避免较长译文在小屏设备上被截断。
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AppThemeMode.entries.forEach { themeMode ->
                PageFilterChip(
                    selected = themeMode == state.themeMode,
                    onClick = { MainUiIntent.SelectThemeMode(themeMode).emit() },
                    label = { Text(stringResource(themeMode.titleRes())) },
                    shape = RoundedCornerShape(10.dp),
                )
            }
        }
    }
}

/** 固定高度的当前对话模型快切卡，避免模型数量增多时撑长整个设置页。 */
@Composable
private fun ActiveProviderQuickCard(
    state: MainProviderSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    // 未配置模型时直接提供配置入口，避免出现空的切换按钮。
    when (state) {
        MainProviderSettingsState.Empty -> RpSettingsGroup {
            RpSettingsTile(
                icon = Icons.Rounded.Storage,
                iconColor = AccentAmberColor,
                iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
                title = stringResource(R.string.no_enabled_model),
                subtitle = stringResource(R.string.go_to_model_manager),
                onClick = { MainUiIntent.OpenProviderManager.emit() },
                trailing = { SettingsChevron() },
            )
        }

        is MainProviderSettingsState.Available -> {
            val selected = state.providers.firstOrNull { provider ->
                provider.id == state.selectedProviderId
            } ?: state.providers.firstOrNull() ?: return
            RpSettingsGroup {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = { MainUiIntent.ShowProviderPickerDialog.emit() })
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProviderBrandBadge(
                        providerType = selected.providerType,
                        isEnabled = selected.isEnabled,
                        size = 42.dp,
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = selected.name,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            ProviderStatusBadge(
                                isEnabled = selected.isEnabled,
                                isConfigured = selected.isConfigured,
                            )
                        }
                        Text(
                            text = selected.model.ifBlank { stringResource(R.string.pending_config) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    AppSurface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                        border = BorderStroke(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SwapHoriz,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = stringResource(R.string.settings_switch_model),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 统一收敛对话模型管理、生成参数与向量化 API 管理三大模型服务入口。 */
@Composable
private fun ModelServicesGroup(
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    // 分别显示可用对话模型和向量服务，未选择默认项时仍可进入管理页。
    val chatModelsSubtitle = if (state.totalProviderCount == 0) {
        stringResource(R.string.settings_chat_models_empty)
    } else {
        stringResource(
            R.string.settings_chat_models_summary,
            state.enabledProviderCount,
            state.totalProviderCount,
        )
    }
    val generationSubtitle = formatGenerationSummary(state.providerState)
    val vectorSubtitle = formatVectorSummary(state.vectorSummaryState)

    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Dns,
            iconColor = AccentBlueColor,
            iconContainerColor = AccentBlueColor.copy(alpha = 0.14f),
            title = stringResource(R.string.settings_chat_models_title),
            subtitle = chatModelsSubtitle,
            onClick = { MainUiIntent.OpenProviderManager.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Tune,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.settings_generation_params_title),
            subtitle = generationSubtitle,
            enabled = state.providerState is MainProviderSettingsState.Available,
            onClick = { MainUiIntent.OpenGenerationSettings.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.ScatterPlot,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.vector_manager),
            subtitle = vectorSubtitle,
            onClick = { MainUiIntent.OpenVectorManager.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

/** 提示词、摘要、世界书与上下文行为统一分组卡片。 */
@Composable
private fun PromptAndMemoryGroup(
    state: MainPromptMemorySummaryState,
    emit: MainUiIntent.() -> Unit,
) {
    // 汇总各独立设置页的当前配置摘要，供设置概览行直接展示。
    val activePresetLabel = state.activePromptPresetName
        ?: stringResource(R.string.prompt_template_default)
    val summarySubtitle = formatSummaryOverview(state.summaryOverviewState)
    val worldBookSubtitle = stringResource(
        if (state.worldBookVectorRecallEnabled) {
            R.string.settings_world_book_summary_recall_on
        } else {
            R.string.settings_world_book_summary_recall_off
        },
        state.worldBookBudgetPercent,
    )
    val exampleBehaviorLabel =
        stringResource(state.contextBehaviorSummary.exampleDialogueBehavior.titleRes())
    val contextSubtitle = if (state.contextBehaviorSummary.maxHistoryMessages > 0) {
        stringResource(
            R.string.settings_context_behavior_limited,
            state.contextBehaviorSummary.maxHistoryMessages,
            exampleBehaviorLabel,
        )
    } else {
        stringResource(R.string.settings_context_behavior_unlimited, exampleBehaviorLabel)
    }

    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.AutoAwesome,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.prompt_preset_title),
            subtitle = activePresetLabel,
            onClick = { MainUiIntent.OpenPromptPreset.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.AutoStories,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.summary_memory),
            subtitle = summarySubtitle,
            onClick = { MainUiIntent.OpenSummarySettings.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Book,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.settings_world_book_title),
            subtitle = worldBookSubtitle,
            onClick = { MainUiIntent.OpenWorldBookSettings.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Layers,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.settings_context_behavior_title),
            subtitle = contextSubtitle,
            onClick = { MainUiIntent.OpenContextBehaviorSettings.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

/** 独立的记忆分组卡片，聚合新建会话默认自动召回开关、全局召回额度与记忆目录入口。 */
@Composable
private fun MemorySettingsGroup(
    state: MainMemorySettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    // 当全局任一上限归零时明确提示自动召回处于全局关闭状态，避免开关造成误解。
    val defaultRecallSubtitle = if (state.recallEnabled) {
        stringResource(R.string.memory_default_auto_recall_desc)
    } else {
        stringResource(R.string.settings_memory_summary_disabled)
    }
    val directorySubtitle = if (state.recallEnabled) {
        stringResource(
            R.string.settings_memory_summary,
            state.maxItems,
            state.maxTokens,
        )
    } else {
        stringResource(R.string.settings_memory_summary_disabled)
    }
    RpSettingsGroup {
        // 默认开关置于顶部，与“Agent 与工具”分区保持一致的视觉层级。
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Psychology,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.memory_default_auto_recall_title),
            subtitle = defaultRecallSubtitle,
            checked = state.defaultAutoRecall,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleDefaultAutoRecallMemory(enabled).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsValueTile(
            icon = Icons.Rounded.Numbers,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.memory_max_items),
            subtitle = stringResource(R.string.memory_max_items_helper),
            value = stringResource(R.string.memory_count, state.maxItems),
            onClick = {
                MainUiIntent.EditMemoryRecallLimitClick(MainMemoryLimitField.MaxItems).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsValueTile(
            icon = Icons.Rounded.Memory,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.memory_max_tokens),
            subtitle = stringResource(R.string.memory_max_tokens_helper),
            value = stringResource(R.string.prompt_inspector_item_tokens, state.maxTokens),
            onClick = {
                MainUiIntent.EditMemoryRecallLimitClick(MainMemoryLimitField.MaxTokens).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Storage,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.memory_center),
            subtitle = directorySubtitle,
            onClick = { MainUiIntent.OpenMemoryCenter.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

/** 独立的 Agent 与工具分组卡片，聚合默认开关、策略、工具和 MCP 服务。 */
@Composable
private fun AgentAndToolsGroup(
    state: MainAgentSummaryState,
    emit: MainUiIntent.() -> Unit,
) {
    // 汇总各 Agent 子页的当前状态摘要，供主列表行直接展示。
    val policySubtitle = if (state.activePolicyBuiltin || state.activePolicyName.isBlank()) {
        stringResource(R.string.agent_policy_default)
    } else {
        state.activePolicyName
    }
    val toolsSubtitle = stringResource(
        R.string.settings_agent_tools_summary,
        state.enabledHttpToolCount,
    )
    val mcpSubtitle = when {
        state.totalMcpServerCount == 0 -> stringResource(R.string.credential_not_set)
        state.pendingReviewMcpToolCount > 0 -> stringResource(
            R.string.settings_mcp_summary_pending,
            state.enabledMcpServerCount,
            state.pendingReviewMcpToolCount,
        )

        else -> stringResource(
            R.string.settings_mcp_summary,
            state.enabledMcpServerCount,
            state.totalMcpServerCount,
        )
    }

    RpSettingsGroup {
        // 默认开关置于顶部，与下方子页面入口保持一致的视觉层级。
        RpSettingsSwitchTile(
            icon = Icons.Rounded.SmartToy,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_default_enabled_title),
            checked = state.defaultEnabled,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleDefaultAgentEnabled(enabled).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Tune,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_policy_entry),
            subtitle = policySubtitle,
            onClick = { MainUiIntent.OpenAgentPolicies.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Build,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.tool_settings_title),
            subtitle = toolsSubtitle,
            onClick = { MainUiIntent.OpenToolSettings.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Hub,
            iconColor = AccentBlueColor,
            iconContainerColor = AccentBlueColor.copy(alpha = 0.14f),
            title = stringResource(R.string.mcp_servers),
            subtitle = mcpSubtitle,
            onClick = { MainUiIntent.OpenMcpSettings.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

/** 对话与写作交互体验分组卡片。 */
@Composable
private fun ConversationExperienceGroup(
    state: MainExperienceSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    val imageSendSubtitle = formatImageSendSummary(
        settings = state.imageSendSettings,
        imageCaptionEnabled = state.imageCaptionEnabled,
    )

    RpSettingsGroup {
        // 将布尔开关集中排列在顶部，减少右侧控件类型交替带来的视觉割裂。
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Stream,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.streaming_response),
            checked = state.streamEnabled,
            onCheckedChange = { enabled -> MainUiIntent.ToggleStreamEnabled(enabled).emit() },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Psychology,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.message_edit_separate_think),
            checked = state.separateThinkWhenEditing,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleSeparateThinkWhenEditing(enabled).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            icon = Icons.Rounded.AutoStories,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.story_markdown_rendering),
            checked = state.storyMarkdownRenderingEnabled,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleStoryMarkdownRendering(enabled).emit()
            },
        )
        RpSettingsDivider()
        // 带当前值摘要的弹窗与独立详情页入口统一排列在开关之后。
        RpSettingsTile(
            icon = Icons.Rounded.Edit,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.user_writing_output_title),
            subtitle = stringResource(state.impersonationOutput.titleRes()),
            onClick = { MainUiIntent.ShowImpersonationOutputDialog.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.ImageIcon,
            iconColor = AccentPinkColor,
            iconContainerColor = AccentPinkColor.copy(alpha = 0.14f),
            title = stringResource(R.string.image_send_title),
            subtitle = imageSendSubtitle,
            onClick = { MainUiIntent.OpenImageSendSettings.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

/** 搜索加速、数据导入、完整备份与用量统计合并分组卡片。 */
@Composable
private fun DataManagementGroup(
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    val isReading = state.chatDataManagementState == MainChatDataManagementState.Reading
    RpSettingsGroup {
        // 搜索加速开关置顶，索引维护期间禁用，避免重复提交构建或清理操作。
        RpSettingsSwitchTile(
            title = stringResource(R.string.content_search_index_title),
            icon = Icons.Rounded.Search,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            checked = state.searchIndexState.enabled,
            enabled = !state.searchIndexState.busy,
            onCheckedChange = { enabled -> MainUiIntent.ToggleSearchAcceleration(enabled).emit() },
        )
        RpSettingsDivider()
        // 下方依次排列数据导入、完整备份与用量统计入口。
        RpSettingsTile(
            icon = Icons.Rounded.FileDownload,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.import_chat),
            enabled = !isReading,
            onClick = { MainUiIntent.ImportChatClick.emit() },
            trailing = {
                if (isReading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    SettingsChevron()
                }
            },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Storage,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.backup_restore_title),
            onClick = { MainUiIntent.OpenBackupRestore.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Numbers,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.token_usage),
            onClick = { MainUiIntent.OpenTokenUsage.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

/** 调试模式、日志自动淘汰与请求日志分组卡片。 */
@Composable
private fun DebugGroup(
    debugState: MainDebugSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    // 关闭调试时隐藏依赖调试开关的日志选项。
    RpSettingsGroup {
        RpSettingsSwitchTile(
            icon = Icons.Rounded.BugReport,
            iconColor = AccentRedColor,
            iconContainerColor = AccentRedColor.copy(alpha = 0.14f),
            title = stringResource(R.string.debug_mode),
            checked = debugState.enabled,
            onCheckedChange = { enabled -> MainUiIntent.ToggleDebugModeEnabled(enabled).emit() },
        )
        if (debugState.enabled) {
            RpSettingsDivider()
            RpSettingsSwitchTile(
                icon = Icons.Rounded.AutoDelete,
                iconColor = AccentAmberColor,
                iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
                title = stringResource(R.string.debug_log_auto_prune_title),
                checked = debugState.autoPruneEnabled,
                onCheckedChange = { enabled ->
                    MainUiIntent.ToggleDebugLogAutoPruneEnabled(enabled).emit()
                },
            )
            RpSettingsDivider()
            RpSettingsTile(
                icon = Icons.Rounded.DataObject,
                iconColor = AccentVioletColor,
                iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
                title = stringResource(R.string.request_logs),
                onClick = { MainUiIntent.OpenRequestLogs.emit() },
                trailing = { SettingsChevron() },
            )
            RpSettingsDivider()
            RpSettingsTile(
                icon = Icons.Rounded.Http,
                iconColor = AccentBlueColor,
                iconContainerColor = AccentBlueColor.copy(alpha = 0.14f),
                title = stringResource(R.string.http_logs),
                onClick = { MainUiIntent.OpenHttpLogs.emit() },
                trailing = { SettingsChevron() },
            )
        }
    }
}

/** 独立的应用关于入口分组卡片，展示版本号并跳转关于页。 */
@Composable
private fun AboutGroup(
    appVersionName: String,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Info,
            iconColor = MaterialTheme.colorScheme.primary,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            title = stringResource(R.string.about),
            subtitle = appVersionName.takeIf(String::isNotBlank),
            onClick = { MainUiIntent.OpenAbout.emit() },
            trailing = { SettingsChevron() },
        )
    }
}

@Composable
private fun SettingsChevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
        modifier = Modifier.size(18.dp),
    )
}

@Composable
private fun formatGenerationSummary(state: MainProviderSettingsState): String {
    // 当前模型不可用时不展示上次模型遗留的参数。
    val available = state as? MainProviderSettingsState.Available
        ?: return stringResource(R.string.no_enabled_model)
    val params = available.generationSummary
    val contextLabel = formatCompactTokens(params.contextTokens)
    return if (params.supportsSampling) {
        stringResource(
            R.string.settings_generation_params_sampling_summary,
            params.temperature.toString(),
            params.topP.toString(),
            contextLabel,
        )
    } else {
        stringResource(
            R.string.settings_generation_params_basic_summary,
            params.maxTokens,
            contextLabel,
        )
    }
}

@Composable
private fun formatVectorSummary(state: MainVectorSummaryState): String = when (state) {
    // 已保存连接但尚未选定默认项时，保留用户的选择状态。
    MainVectorSummaryState.Empty -> stringResource(R.string.credential_not_set)
    is MainVectorSummaryState.ConfiguredWithoutDefault -> stringResource(
        R.string.settings_vector_summary_no_default,
        state.profileCount,
    )

    is MainVectorSummaryState.DefaultReady -> stringResource(
        R.string.settings_vector_summary_verified,
        state.profileName,
        state.model,
        state.dimension,
    )

    is MainVectorSummaryState.DefaultNeedsRetest -> stringResource(
        R.string.settings_vector_summary_retest,
        state.profileName,
    )
}

@Composable
private fun formatSummaryOverview(state: MainSummaryOverviewState): String {
    // 跟随全局与指定模型停用是两种不同的摘要状态。
    val selected = state.selectedProvider
    val providerLabel = if (selected == null) {
        stringResource(R.string.follow_global_model)
    } else {
        val baseName = selected.name.ifBlank { stringResource(R.string.unnamed_model_config) }
        if (selected.isEnabled) {
            baseName
        } else {
            stringResource(R.string.disabled_model_config_format, baseName)
        }
    }
    return when {
        !state.autoSummaryEnabled -> stringResource(
            R.string.settings_summary_manual,
            providerLabel,
        )

        state.summaryByContextEnabled -> stringResource(
            R.string.settings_summary_auto_context,
            state.triggerContextPercent,
            providerLabel,
        )

        else -> stringResource(
            R.string.settings_summary_auto_messages,
            state.triggerMessageCount,
            providerLabel,
        )
    }
}

/** 将图片发送模式和描述开关组合为设置页的单行摘要。 */
@Composable
private fun formatImageSendSummary(
    settings: ImageSendSettings,
    imageCaptionEnabled: Boolean,
): String {
    // 只有自定义模式需要把用户设置的大小和尺寸上限带入摘要。
    val modeLabel = when (settings.mode) {
        ImageSendMode.Auto -> stringResource(R.string.image_send_auto)
        ImageSendMode.Original -> stringResource(R.string.image_send_original)
        ImageSendMode.Custom -> stringResource(
            R.string.settings_image_send_custom_summary,
            settings.maxFileKiB.toString(),
            settings.maxWidth.toString(),
            settings.maxHeight.toString(),
        )
    }
    // 图片描述可与任意发送模式组合，独立决定是否追加说明。
    return if (imageCaptionEnabled) {
        stringResource(R.string.settings_image_send_with_captions, modeLabel)
    } else {
        modeLabel
    }
}

/** 将整千的上下文预算格式化为紧凑缩写（如 64K），非整千则保留原数值。 */
private fun formatCompactTokens(tokens: Int): String = when {
    tokens >= 1000 && tokens % 1000 == 0 -> "${tokens / 1000}K"
    tokens >= 1024 && tokens % 1024 == 0 -> "${tokens / 1024}K"
    else -> tokens.toString()
}

@StringRes
internal fun ImpersonationOutput.titleRes(): Int = when (this) {
    ImpersonationOutput.Draft -> R.string.user_writing_output_draft
    ImpersonationOutput.Message -> R.string.user_writing_output_message
}

@StringRes
private fun AppThemeMode.titleRes(): Int = when (this) {
    AppThemeMode.FollowSystem -> R.string.theme_follow_system
    AppThemeMode.Light -> R.string.theme_light
    AppThemeMode.Dark -> R.string.theme_dark
}

@Preview(widthDp = 390, heightDp = 1600, showBackground = true)
@Composable
private fun MainSettingsLayoutPreview() {
    AppTheme(dynamicColor = false) {
        MainLayout(
            uiState = MainUiState.Normal(
                selectedPage = MainPage.Settings,
                homeState = MainHomeState(
                    resourceState = MainHomeResourceState(
                        totalCharacters = 24,
                        totalWorldBooks = 7,
                    ),
                    recentState = MainHomeRecentState.RecentContent(),
                ),
                settingsState = MainSettingsState(
                    identityState = MainUserIdentitySummaryState(
                        userName = "KafuuNeko",
                        descriptionPreview = "A traveler exploring AI worlds.",
                        avatarState = MainUserAvatarState.None,
                    ),
                    appearanceState = MainAppearanceSettingsState(themeMode = AppThemeMode.FollowSystem),
                    providerState = MainProviderSettingsState.Available(
                        selectedProviderId = 1L,
                        providers = listOf(
                            MainProviderItem(
                                id = 1L,
                                name = "Gemini Neon",
                                providerType = LLMProviderType.Gemini,
                                model = "gemini-4-neon",
                                baseUrl = "https://generativelanguage.googleapis.com",
                                isEnabled = true,
                            ),
                        ),
                        generationSummary = MainGenerationSummaryState(
                            temperature = 0.8f,
                            topP = 1.0f,
                            maxTokens = 8000,
                            contextTokens = 64000,
                        ),
                    ),
                    enabledProviderCount = 3,
                    totalProviderCount = 5,
                    vectorSummaryState = MainVectorSummaryState.DefaultReady(
                        profileName = "OpenAI",
                        model = "text-embedding-3-small",
                        dimension = 1536,
                    ),
                    promptMemoryState = MainPromptMemorySummaryState(
                        summaryOverviewState = MainSummaryOverviewState(
                            autoSummaryEnabled = true,
                            triggerMessageCount = 20,
                        ),
                        worldBookBudgetPercent = 25,
                        worldBookVectorRecallEnabled = true,
                        contextBehaviorSummary = MainContextBehaviorSummaryState(
                            exampleDialogueBehavior = ExampleDialogueBehavior.Normal,
                            maxHistoryMessages = 500,
                        ),
                    ),
                    agentSummaryState = MainAgentSummaryState(
                        defaultEnabled = true,
                        activePolicyBuiltin = true,
                        enabledHttpToolCount = 2,
                        enabledMcpServerCount = 1,
                        totalMcpServerCount = 2,
                    ),
                    memorySettingsState = MainMemorySettingsState(
                        defaultAutoRecall = true,
                        maxItems = 6,
                        maxTokens = 512,
                    ),
                    experienceState = MainExperienceSettingsState(
                        streamEnabled = true,
                        separateThinkWhenEditing = true,
                        storyMarkdownRenderingEnabled = false,
                        impersonationOutput = ImpersonationOutput.Message,
                        imageSendSettings = ImageSendSettings(),
                        imageCaptionEnabled = true,
                    ),
                    debugState = MainDebugSettingsState(enabled = true),
                    appVersionName = "2026.4.6",
                ),
            ),
            emit = {},
        )
    }
}
