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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Image as ImageIcon
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Layers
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
import androidx.compose.material3.IconButton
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
import me.kafuuneko.rpclient.feature.main.presentation.MainDebugSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainGenerationParametersState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeRecentState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeResourceState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeState
import me.kafuuneko.rpclient.feature.main.presentation.MainImageSendState
import me.kafuuneko.rpclient.feature.main.presentation.MainMemorySummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainPage
import me.kafuuneko.rpclient.feature.main.presentation.MainPromptBehaviorState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderPostProcessingState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsDestination
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryInjectionState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummarySettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUiState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserAvatarState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserIdentityState
import me.kafuuneko.rpclient.feature.main.presentation.MainVectorSummaryState
import me.kafuuneko.rpclient.feature.main.presentation.MainWorldInfoBudgetState
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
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
import me.kafuuneko.rpclient.ui.widgets.UserPersonaPicker

/** 设置输入区与全屏人设编辑弹窗共用的宏入口。 */
internal val USER_PERSONA_MACROS = listOf("{{char}}", "{{user}}")

/**
 * 全局设置入口，按当前层级路由分发概览目录页或对应二级编辑视图。
 *
 * @param state 设置页全量状态树。
 * @param emit 将交互意图回传主页 ViewModel。
 */
@Composable
internal fun MainSettingsPage(
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    when (state.destination) {
        MainSettingsDestination.Overview -> MainSettingsOverview(state = state, emit = emit)
        MainSettingsDestination.UserIdentity -> UserIdentitySubPage(
            state = state.identityState,
            emit = emit,
        )

        MainSettingsDestination.Generation -> {
            val providerState = state.providerState as? MainProviderSettingsState.Available
            if (providerState != null) {
                GenerationSubPage(
                    providerState = providerState,
                    postProcessingState = state.promptBehaviorState.providerPostProcessingState,
                    emit = emit,
                )
            } else {
                MainSettingsOverview(state = state, emit = emit)
            }
        }

        MainSettingsDestination.Summary -> SummarySubPage(
            state = state.summaryState,
            emit = emit,
        )

        MainSettingsDestination.ContextBehavior -> ContextBehaviorSubPage(
            state = state.promptBehaviorState,
            emit = emit,
        )

        MainSettingsDestination.ImageSend -> ImageSendSubPage(
            state = state.imageSendState,
            emit = emit,
        )
    }
}

/** 分层设置概览目录，保留高频快切入口并将重型表单下沉到独立子页。 */
@Composable
private fun MainSettingsOverview(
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

        // 用户身份紧凑卡，支持直接切换/新建/删除人设并跳转详细资料编辑。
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

        // 提示词与上下文记忆：预设、记忆中心、摘要、世界书、上下文行为
        item(key = "header_prompt_memory") {
            RpSectionHeader(title = stringResource(R.string.prompt_and_memory_section))
        }
        item(key = "panel_prompt_memory") {
            PromptAndMemoryGroup(state = state, emit = emit)
        }

        // Agent 与工具：独立分区，将默认开关与策略、工具、MCP 收拢在同一卡片内
        item(key = "header_agent") {
            RpSectionHeader(title = stringResource(R.string.settings_agent_section))
        }
        item(key = "panel_agent") {
            AgentAndToolsGroup(state = state.agentSummaryState, emit = emit)
        }

        // 对话与写作体验：收编流式输出、扮演位置、思考分离、故事预览与图片发送
        item(key = "header_experience") {
            RpSectionHeader(title = stringResource(R.string.settings_experience_section))
        }
        item(key = "panel_experience") {
            ConversationExperienceGroup(state = state, emit = emit)
        }

        // 数据与系统：按数据管理与调试/关于收敛为两张标准分组卡片
        item(key = "header_system") {
            RpSectionHeader(title = stringResource(R.string.system_and_data_section))
        }
        item(key = "panel_data_management") {
            DataManagementGroup(state = state, emit = emit)
        }
        item(key = "panel_debug_about") {
            DebugAndAboutGroup(
                debugState = state.debugState,
                appVersionName = state.appVersionName,
                emit = emit,
            )
        }
    }
}

/** 首页紧凑人设卡片，避免多行表单常驻首屏同时保留快捷切换与增删能力。 */
@Composable
private fun UserIdentityCompactPanel(
    state: MainUserIdentityState,
    emit: MainUiIntent.() -> Unit,
) {
    val descriptionPreview = state.userDescription
        .lineSequence()
        .map(String::trim)
        .firstOrNull(String::isNotEmpty)
        ?: stringResource(R.string.settings_edit_user_identity_desc)

    RpSettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 14.dp, end = 8.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            UserAvatarPicker(
                state = state,
                emit = emit,
                size = 58.dp,
            )
            UserPersonaPicker(
                state = state.persona,
                modifier = Modifier.weight(1f),
                onSelect = { id -> MainUiIntent.SelectPersona(id).emit() },
                onCreate = { MainUiIntent.ShowCreatePersona.emit() },
            )
            IconButton(onClick = { MainUiIntent.ShowDeletePersona.emit() }) {
                Icon(
                    imageVector = Icons.Rounded.Delete,
                    contentDescription = stringResource(R.string.persona_delete),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                )
            }
        }
        RpSettingsDivider(startIndent = false)
        RpSettingsTile(
            icon = Icons.Rounded.Person,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.settings_edit_user_identity),
            subtitle = descriptionPreview,
            onClick = {
                MainUiIntent.OpenSettingsSubPage(MainSettingsDestination.UserIdentity).emit()
            },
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
            onClick = {
                MainUiIntent.OpenSettingsSubPage(MainSettingsDestination.Generation).emit()
            },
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

/** 提示词、记忆、摘要、世界书与上下文行为统一分组卡片。 */
@Composable
private fun PromptAndMemoryGroup(
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    val activePresetLabel = state.activePromptPresetName
        ?: stringResource(R.string.prompt_template_default)
    val memorySubtitle = if (state.memorySummaryState.maxItems > 0) {
        stringResource(
            R.string.settings_memory_summary,
            state.memorySummaryState.maxItems,
            state.memorySummaryState.maxTokens,
        )
    } else {
        stringResource(R.string.settings_memory_summary_disabled)
    }
    val summarySubtitle = formatSummaryOverview(state.summaryState)
    val worldBookSubtitle = stringResource(
        if (state.worldBookVectorRecallEnabled) {
            R.string.settings_world_book_summary_recall_on
        } else {
            R.string.settings_world_book_summary_recall_off
        },
        state.worldInfoBudgetState.budgetPercent,
    )
    val exampleBehaviorLabel =
        stringResource(state.promptBehaviorState.exampleDialogueBehavior.titleRes())
    val contextSubtitle = if (state.promptBehaviorState.maxHistoryMessages > 0) {
        stringResource(
            R.string.settings_context_behavior_limited,
            state.promptBehaviorState.maxHistoryMessages,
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
            icon = Icons.Rounded.Psychology,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.memory_center),
            subtitle = memorySubtitle,
            onClick = { MainUiIntent.OpenMemoryCenter.emit() },
            trailing = { SettingsChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.AutoStories,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.summary_memory),
            subtitle = summarySubtitle,
            onClick = {
                MainUiIntent.OpenSettingsSubPage(MainSettingsDestination.Summary).emit()
            },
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
            onClick = {
                MainUiIntent.OpenSettingsSubPage(MainSettingsDestination.ContextBehavior).emit()
            },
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
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    val imageSendSubtitle = formatImageSendSummary(state.imageSendState)

    RpSettingsGroup {
        // 将布尔开关集中排列在顶部，减少右侧控件类型交替带来的视觉割裂。
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Stream,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.streaming_response),
            checked = state.promptBehaviorState.streamEnabled,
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
            checked = state.appearanceState.storyMarkdownRenderingEnabled,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleStoryMarkdownRendering(enabled).emit()
            },
        )
        RpSettingsDivider()
        // 带当前值摘要的弹窗与二级页入口统一排列在开关之后。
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
            onClick = {
                MainUiIntent.OpenSettingsSubPage(MainSettingsDestination.ImageSend).emit()
            },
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

/** 调试模式、日志自动淘汰、请求日志与关于入口合并分组卡片。 */
@Composable
private fun DebugAndAboutGroup(
    debugState: MainDebugSettingsState,
    appVersionName: String,
    emit: MainUiIntent.() -> Unit,
) {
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
        }
        RpSettingsDivider()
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
    val available = state as? MainProviderSettingsState.Available
        ?: return stringResource(R.string.no_enabled_model)
    val params = available.generationParametersState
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
private fun formatSummaryOverview(state: MainSummarySettingsState): String {
    val providerLabel = state.providers
        .firstOrNull { provider -> provider.id == state.selectedProviderId }
        ?.summaryDisplayName()
        ?: stringResource(R.string.follow_global_model)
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

@Composable
private fun formatImageSendSummary(state: MainImageSendState): String = when (state.mode) {
    ImageSendMode.Auto -> stringResource(R.string.image_send_auto)
    ImageSendMode.Original -> stringResource(R.string.image_send_original)
    ImageSendMode.Custom -> stringResource(
        R.string.settings_image_send_custom_summary,
        state.maxFileKiB,
        state.maxWidth,
        state.maxHeight,
    )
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
                    appearanceState = MainAppearanceSettingsState(themeMode = AppThemeMode.FollowSystem),
                    identityState = MainUserIdentityState(
                        userName = "KafuuNeko",
                        userDescription = "A traveler exploring AI worlds.",
                        avatarState = MainUserAvatarState.None,
                    ),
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
                        generationParametersState = MainGenerationParametersState(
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
                    worldBookVectorRecallEnabled = true,
                    memorySummaryState = MainMemorySummaryState(maxItems = 6, maxTokens = 512),
                    agentSummaryState = MainAgentSummaryState(
                        defaultEnabled = true,
                        activePolicyBuiltin = true,
                        enabledHttpToolCount = 2,
                        enabledMcpServerCount = 1,
                        totalMcpServerCount = 2,
                    ),
                    promptBehaviorState = MainPromptBehaviorState(
                        providerPostProcessingState = MainProviderPostProcessingState.Available(
                            mode = PromptPostProcessingMode.Strict,
                        ),
                        exampleDialogueBehavior = ExampleDialogueBehavior.Normal,
                        includeThinkInContext = true,
                        maxHistoryMessages = 500,
                        contextTrimmingAlert = true,
                        streamEnabled = true,
                    ),
                    worldInfoBudgetState = MainWorldInfoBudgetState(
                        budgetPercent = 25,
                        budgetCap = 2048,
                        overflowAlert = true,
                    ),
                    summaryState = MainSummarySettingsState(
                        autoSummaryEnabled = true,
                        triggerMessageCount = 20,
                        wordsLimit = 500,
                        maxMessagesPerRequest = 0,
                        responseTokens = 800,
                        injectionState = MainSummaryInjectionState.InChat(
                            depth = 4,
                            role = SummaryInjectionRole.System,
                        ),
                    ),
                    debugState = MainDebugSettingsState(enabled = true),
                    appVersionName = "2026.4.6",
                ),
            ),
            emit = {},
        )
    }
}
