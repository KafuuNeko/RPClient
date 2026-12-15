package me.kafuuneko.rpclient.feature.main.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Hub
import me.kafuuneko.rpclient.ui.widgets.SettingsActionRow
import androidx.compose.material.icons.rounded.Image as ImageIcon
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Stream
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.main.model.MainGenerationParameter
import me.kafuuneko.rpclient.feature.main.model.MainProviderItem
import me.kafuuneko.rpclient.feature.main.presentation.MainAppearanceSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainDebugSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainGenerationParametersState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeRecentState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeResourceState
import me.kafuuneko.rpclient.feature.main.presentation.MainHomeState
import me.kafuuneko.rpclient.feature.main.presentation.MainPage
import me.kafuuneko.rpclient.feature.main.presentation.MainPromptBehaviorState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderPostProcessingState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryInjectionState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummarySettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummarySettingsTab
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUiState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserAvatarState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserIdentityState
import me.kafuuneko.rpclient.feature.main.presentation.MainWorldInfoBudgetState
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.summary.SUMMARY_CONTEXT_PERCENT_RANGE
import me.kafuuneko.rpclient.libs.search.SearchIndexState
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
import me.kafuuneko.rpclient.ui.theme.LocalAppDarkTheme
import me.kafuuneko.rpclient.ui.theme.ProviderAvailableColor
import me.kafuuneko.rpclient.ui.theme.ProviderDisabledColor
import me.kafuuneko.rpclient.ui.theme.ProviderPendingColor
import me.kafuuneko.rpclient.ui.theme.getMacaronColor
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpAvatar
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMacroActionBar
import me.kafuuneko.rpclient.ui.widgets.RpPercentageSlider
import me.kafuuneko.rpclient.ui.widgets.RpScrollableOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile
import me.kafuuneko.rpclient.ui.widgets.UserPersonaPicker
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.rememberBoundTextFieldState
import me.kafuuneko.rpclient.utils.rememberPromptMacroOutputTransformation

/** 设置输入区与全屏人设编辑弹窗共用的宏入口。 */
internal val USER_PERSONA_MACROS = listOf("{{char}}", "{{user}}")

/** 摘要面板之前的固定条目数量，模型列表的条目另计。 */
private const val SUMMARY_PANEL_INDEX_WITHOUT_PROVIDER_ROWS = 15

/** 设置主体，按身份、外观、模型、上下文及系统配置分组展示。 */
@Composable
internal fun MainSettingsPage(
    state: MainSettingsState,
    emit: MainUiIntent.() -> Unit,
    startAtSummary: Boolean = false,
) {
    // 预留状态栏空间，确保快捷入口直接显示摘要面板标题与通用设置。
    val providerCount = (state.providerState as? MainProviderSettingsState.Available)
        ?.providers.orEmpty().size
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = if (startAtSummary) {
            SUMMARY_PANEL_INDEX_WITHOUT_PROVIDER_ROWS + providerCount
        } else {
            0
        },
    )
    val statusBarsModifier = if (startAtSummary) Modifier.statusBarsPadding() else Modifier
    RpLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .then(statusBarsModifier),
        state = listState,
        contentPadding = PaddingValues(
            start = 18.dp,
            top = 8.dp,
            end = 18.dp,
            bottom = 110.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Spacer(modifier = Modifier.statusBarsPadding())
        }

        // 用户身份与人设
        item {
            RpSectionHeader(title = stringResource(R.string.user_identity))
        }
        item { UserIdentityPanel(state.identityState, emit) }

        // 外观
        item {
            RpSectionHeader(title = stringResource(R.string.appearance_title))
        }
        item { AppearancePanel(state.appearanceState, emit) }

        // 模型与推理服务
        item {
            val openProviderManager = { MainUiIntent.OpenProviderManager.emit() }
            RpSectionHeader(
                title = stringResource(R.string.model_provider),
                action = stringResource(R.string.manage),
                onAction = openProviderManager,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = openProviderManager),
            )
        }
        when (val providerState = state.providerState) {
            MainProviderSettingsState.Empty -> {
                item { EmptyProviderCard(onClick = { MainUiIntent.OpenProviderManager.emit() }) }
            }

            is MainProviderSettingsState.Available -> {
                items(providerState.providers) { provider ->
                    ProviderCard(
                        provider = provider,
                        selected = provider.id == providerState.selectedProviderId,
                        onClick = { MainUiIntent.SelectProvider(provider.id).emit() },
                    )
                }
                item { ParameterPanel(providerState.generationParametersState, emit) }
            }
        }

        item {
            SettingsActionRow(
                icon = Icons.Rounded.Hub,
                title = stringResource(R.string.vector_manager),
                onClick = { MainUiIntent.OpenVectorManager.emit() },
            )
        }

        // 提示词与上下文记忆
        item {
            RpSectionHeader(title = stringResource(R.string.prompt_and_memory_section))
        }
        item {
            PromptPresetEntryCard(
                activePresetName = state.activePromptPresetName,
                onClick = { MainUiIntent.OpenPromptPreset.emit() },
            )
        }
        item { MemoryCenterEntryCard(onClick = { MainUiIntent.OpenMemoryCenter.emit() }) }
        item {
            ToolSettingsEntryCard(
                onClick = { MainUiIntent.OpenToolSettings.emit() },
                onPolicy = { MainUiIntent.OpenAgentPolicies.emit() },
                onMcp = { MainUiIntent.OpenMcpSettings.emit() },
            )
        }
        item { PromptBehaviorPanel(state.promptBehaviorState, emit) }
        item { MainUserWritingSettings(state.impersonationOutput, emit) }
        item { WorldInfoBudgetPanel(state.worldInfoBudgetState, emit) }
        item(key = "summary") { SummaryPanel(state.summaryState, emit) }
        item { ImageSendPanel(state.imageSendState, emit) }

        // 数据与系统
        item {
            RpSectionHeader(title = stringResource(R.string.system_and_data_section))
        }
        item { MessageEditingPanel(state.separateThinkWhenEditing, emit) }
        item { StoryMarkdownRenderingPanel(state.appearanceState, emit) }
        item { ChatDataManagementPanel(state.chatDataManagementState, emit) }
        item { BackupRestoreEntryCard(onClick = { MainUiIntent.OpenBackupRestore.emit() }) }
        item { SearchAccelerationPanel(state.searchIndexState, emit) }
        item { TokenUsageEntryCard(onClick = { emit(MainUiIntent.OpenTokenUsage) }) }
        item { DebugPanel(state.debugState, emit) }
        item { AboutEntryCard(onClick = { emit(MainUiIntent.OpenAbout) }) }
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
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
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

@Composable
private fun MessageEditingPanel(
    separateThinkWhenEditing: Boolean,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Psychology,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.message_edit_separate_think),
            checked = separateThinkWhenEditing,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleSeparateThinkWhenEditing(enabled).emit()
            },
        )
    }
}

@Composable
private fun StoryMarkdownRenderingPanel(
    state: MainAppearanceSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Edit,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.story_markdown_rendering),
            checked = state.storyMarkdownRenderingEnabled,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleStoryMarkdownRendering(enabled).emit()
            },
        )
    }
}

/** 从数据设置进入完整备份与恢复页面。 */
@Composable
private fun BackupRestoreEntryCard(onClick: () -> Unit) {
    // 跳转箭头由入口提供，与相邻的数据管理入口保持一致。
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Storage,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.backup_restore_title),
            onClick = onClick,
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

/** 全局搜索加速开关使用共享索引状态，确认与维护进度由主页弹窗宿主承载。 */
@Composable
private fun SearchAccelerationPanel(index: SearchIndexState, emit: MainUiIntent.() -> Unit) {
    // 索引维护期间禁用开关，避免重复提交构建或清理操作。
    RpSettingsGroup {
        RpSettingsSwitchTile(
            title = stringResource(R.string.content_search_index_title),
            icon = Icons.Rounded.Search,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            checked = index.enabled,
            enabled = !index.busy,
            onCheckedChange = { enabled -> MainUiIntent.ToggleSearchAcceleration(enabled).emit() },
        )
    }
}

@Composable
private fun TokenUsageEntryCard(onClick: () -> Unit) {
    // 消耗统计不依赖调试模式，因此入口始终显示在数据与系统分组
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Numbers,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
            title = stringResource(R.string.token_usage),
            onClick = onClick,
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

@Composable
private fun WorldInfoBudgetPanel(
    state: MainWorldInfoBudgetState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.world_info_budget_section),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.world_info_budget_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
            )
            RpPercentageSlider(
                title = stringResource(R.string.world_info_context_percent),
                value = state.budgetPercent,
                helper = stringResource(R.string.world_info_context_percent_helper),
                onValueChange = { value ->
                    MainUiIntent.ChangeWorldInfoBudgetPercent(value).emit()
                },
            )
            NumberSettingRow(
                title = stringResource(R.string.world_info_budget_cap),
                value = state.budgetCap.toString(),
                helper = stringResource(R.string.world_info_budget_cap_helper),
                onValueChange = { text -> MainUiIntent.ChangeWorldInfoBudgetCap(text).emit() },
            )
        }
        RpSettingsDivider(startIndent = false)
        RpSettingsSwitchTile(
            icon = Icons.Rounded.Book,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.world_info_overflow_alert),
            checked = state.overflowAlert,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleWorldInfoOverflowAlert(enabled).emit()
            },
        )
    }
}

@Composable
private fun UserIdentityPanel(
    state: MainUserIdentityState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                UserAvatarPicker(
                    state = state,
                    emit = emit,
                )
                UserPersonaPicker(
                    state = state.persona, modifier = Modifier.weight(1f),
                    onSelect = { MainUiIntent.SelectPersona(it).emit() },
                    onCreate = { MainUiIntent.ShowCreatePersona.emit() })
            }

            key(state.persona.selectedId) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    AutoSaveSettingField(
                        value = state.userName,
                        onCommit = { text ->
                            MainUiIntent.ChangeUserName(
                                personaId = state.persona.selectedId,
                                value = text,
                            ).emit()
                        },
                        label = { Text(stringResource(R.string.user_display_name)) },
                        trailingIcon = {
                            IconButton(onClick = { MainUiIntent.ShowDeletePersona.emit() }) {
                                Icon(
                                    imageVector = Icons.Rounded.Delete,
                                    contentDescription = stringResource(R.string.persona_delete),
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                                modifier = Modifier.size(20.dp),
                            )
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .generalContentBackground(
                                shape = RoundedCornerShape(14.dp),
                                hasLabel = true
                            ),
                    )
                    UserPersonaDescriptionField(
                        value = state.userDescription,
                        onValueChange = { text ->
                            MainUiIntent.ChangeUserDescription(
                                personaId = state.persona.selectedId,
                                value = text,
                            ).emit()
                        },
                        onExpandFullscreen = {
                            MainUiIntent.ShowUserDescriptionEditor.emit()
                        },
                    )
                    if (state.avatarState is MainUserAvatarState.Configured) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = { MainUiIntent.ClearUserAvatar.emit() },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.clear_user_avatar),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 带宏高亮、光标插入快捷栏和全屏编辑入口的用户人设描述输入框。 */
@Composable
private fun UserPersonaDescriptionField(
    value: String,
    onValueChange: (String) -> Unit,
    onExpandFullscreen: () -> Unit,
) {
    val textFieldState = rememberBoundTextFieldState(value, onValueChange)

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        RpScrollableOutlinedTextField(
            state = textFieldState,
            label = { Text(stringResource(R.string.user_persona_description)) },
            minLines = 2,
            maxLines = 4,
            shape = RoundedCornerShape(14.dp),
            outputTransformation = rememberPromptMacroOutputTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        RpMacroActionBar(
            onInsertMacro = { macro ->
                val start = minOf(
                    a = textFieldState.selection.start,
                    b = textFieldState.selection.end,
                )
                val end = maxOf(
                    a = textFieldState.selection.start,
                    b = textFieldState.selection.end,
                )
                textFieldState.edit {
                    replace(start, end, macro)
                    selection = TextRange(start + macro.length)
                }
            },
            onFullscreenClick = onExpandFullscreen,
            macros = USER_PERSONA_MACROS,
        )
    }
}

@Composable
private fun UserAvatarPicker(
    state: MainUserIdentityState,
    emit: MainUiIntent.() -> Unit,
) {
    val avatarText = state.userName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val avatarColor = remember(state.userName) {
        getMacaronColor(state.userName.ifBlank { "user" })
    }

    Box(
        modifier = Modifier
            .size(78.dp)
            .clickable(onClick = { MainUiIntent.PickUserAvatarClick.emit() }),
        contentAlignment = Alignment.Center,
    ) {
        val avatarState = state.avatarState
        val avatarImage = (avatarState as? MainUserAvatarState.Configured)?.image
        AppSurface(
            modifier = Modifier.size(70.dp),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
            ),
            shadowElevation = 2.dp,
        ) {
            if (avatarImage == null) {
                RpAvatar(
                    text = avatarText,
                    color = avatarColor,
                    modifier = Modifier.fillMaxSize(),
                    shape = RoundedCornerShape(20.dp),
                )
            } else {
                Image(
                    bitmap = avatarImage,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp)),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        AppSurface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(26.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            border = BorderStroke(width = 2.dp, color = MaterialTheme.colorScheme.surface),
            shadowElevation = 3.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.ImageIcon,
                    contentDescription = stringResource(R.string.choose_user_avatar),
                    modifier = Modifier.size(13.dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
    }
}

@Composable
private fun PromptBehaviorPanel(
    state: MainPromptBehaviorState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 后处理模式绑定当前模型，其他上下文选项继续使用全局配置。
            PromptPostProcessingModeDropdown(
                state = state.providerPostProcessingState,
                onSelect = { mode -> MainUiIntent.SelectPostProcessingMode(mode).emit() },
            )

            Spacer(modifier = Modifier.height(4.dp))
            SettingsDropdown(
                label = stringResource(R.string.prompt_example_behavior_title),
                selected = state.exampleDialogueBehavior,
                options = ExampleDialogueBehavior.entries,
                optionTitleRes = { it.titleRes() },
                onSelect = { behavior ->
                    MainUiIntent.SelectExampleDialogueBehavior(behavior).emit()
                },
            )
            NumberSettingRow(
                title = stringResource(R.string.prompt_max_history_messages),
                value = state.maxHistoryMessages.toString(),
                helper = stringResource(R.string.prompt_max_history_messages_helper),
                onValueChange = { text ->
                    MainUiIntent.ChangeMaxPromptHistoryMessages(text).emit()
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
                MainUiIntent.ToggleIncludeThinkInContext(enabled).emit()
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
                MainUiIntent.ToggleContextTrimmingAlert(enabled).emit()
            },
        )
        RpSettingsDivider()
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
            icon = Icons.Rounded.AutoAwesome,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_default_enabled_title),
            subtitle = stringResource(R.string.agent_default_enabled_desc),
            checked = state.defaultAgentEnabled,
            onCheckedChange = { enabled ->
                MainUiIntent.ToggleDefaultAgentEnabled(enabled).emit()
            },
        )
    }
}

/** 使用下拉菜单选择当前模型的请求后处理模式，并仅展示所选模式的说明。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptPostProcessingModeDropdown(
    state: MainProviderPostProcessingState,
    onSelect: (PromptPostProcessingMode) -> Unit,
) {
    val selectedMode = (state as? MainProviderPostProcessingState.Available)?.mode
    val enabled = selectedMode != null
    // 模型不可用时关闭菜单，避免编辑不存在的配置。
    var expanded by remember(enabled) { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it && enabled },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = stringResource(selectedMode?.titleRes() ?: R.string.no_enabled_model),
            onValueChange = {},
            enabled = enabled,
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.prompt_behavior_section)) },
            supportingText = {
                Text(
                    text = stringResource(
                        selectedMode?.descriptionRes() ?: R.string.prompt_post_processing_desc,
                    ),
                )
            },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = enabled)
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            shape = RoundedCornerShape(12.dp),
        )
        // 菜单只维护展开状态，配置仍通过页面 Intent 持久化。
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            PromptPostProcessingMode.entries.forEach { mode ->
                DropdownMenuItem(
                    text = { Text(stringResource(mode.titleRes())) },
                    onClick = {
                        onSelect(mode)
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun EmptyProviderCard(
    onClick: () -> Unit,
) {
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Storage,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.no_enabled_model),
            subtitle = stringResource(R.string.go_to_model_manager),
            onClick = onClick,
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

@Composable
private fun ProviderCard(
    provider: MainProviderItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    AppCard(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .semantics { this.selected = selected; role = Role.RadioButton },
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 0.5.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(
                alpha = 0.22f,
            ),
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                if (LocalAppDarkTheme.current) MaterialTheme.colorScheme.surface
                else MaterialTheme.colorScheme.surfaceContainerHighest
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            },
        ),
    ) {
        // 正文按可用宽度截断，为右侧的配置状态保留空间。
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = selected,
                onClick = null,
                modifier = Modifier.size(38.dp),
            )
            Spacer(modifier = Modifier.width(14.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = provider.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = provider.model,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = provider.baseUrl,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.48f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            val dotColor = when {
                !provider.isEnabled -> ProviderDisabledColor
                !provider.isConfigured -> ProviderPendingColor
                else -> ProviderAvailableColor
            }
            val statusText = when {
                !provider.isEnabled -> stringResource(R.string.not_enabled)
                !provider.isConfigured -> stringResource(R.string.pending_config)
                else -> stringResource(R.string.available)
            }
            AppSurface(
                shape = RoundedCornerShape(8.dp),
                color = dotColor.copy(alpha = 0.12f),
                border = BorderStroke(width = 0.5.dp, color = dotColor.copy(alpha = 0.28f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(dotColor, CircleShape),
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = dotColor,
                    )
                }
            }
        }
    }
}

@Composable
private fun ParameterPanel(
    state: MainGenerationParametersState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.generation_parameters),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { MainUiIntent.OpenSelectedProviderEdit.emit() },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.preset),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        RpSettingsDivider(startIndent = false)
        // 不支持采样参数的协议仍保留共享的输出与上下文设置。
        if (state.supportsSampling) {
            RpSettingsValueTile(
                icon = Icons.Rounded.Thermostat,
                iconColor = AccentAmberColor,
                iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
                title = stringResource(R.string.temperature),
                value = state.temperature.toString(),
                onClick = {
                    MainUiIntent.ShowGenerationParameterDialog(MainGenerationParameter.Temperature)
                        .emit()
                },
            )
            RpSettingsDivider()
            RpSettingsValueTile(
                icon = Icons.Rounded.Tune,
                iconColor = AccentBlueColor,
                iconContainerColor = AccentBlueColor.copy(alpha = 0.14f),
                title = stringResource(R.string.top_p),
                value = state.topP.toString(),
                onClick = {
                    MainUiIntent.ShowGenerationParameterDialog(MainGenerationParameter.TopP).emit()
                },
            )
            RpSettingsDivider()
        }
        RpSettingsValueTile(
            icon = Icons.Rounded.Numbers,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.max_tokens),
            value = state.maxTokens.toString(),
            onClick = {
                MainUiIntent.ShowGenerationParameterDialog(MainGenerationParameter.MaxTokens).emit()
            },
        )
        RpSettingsDivider()
        RpSettingsValueTile(
            icon = Icons.Rounded.Memory,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.context),
            value = "${state.contextTokens} ${stringResource(R.string.tokens)}",
            onClick = {
                MainUiIntent.ShowGenerationParameterDialog(MainGenerationParameter.ContextTokens)
                    .emit()
            },
        )
    }
}

@Composable
private fun PromptPresetEntryCard(
    activePresetName: String?,
    onClick: () -> Unit,
) {
    val activeLabel = activePresetName ?: stringResource(R.string.prompt_template_default)
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.AutoAwesome,
            iconColor = AccentVioletColor,
            iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
            title = stringResource(R.string.prompt_preset_title),
            subtitle = activeLabel,
            onClick = onClick,
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

@Composable
private fun MemoryCenterEntryCard(onClick: () -> Unit) {
    // 记忆中心由独立页面负责范围选择，设置页只保留导航入口。
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Psychology,
            iconColor = AccentEmeraldColor,
            iconContainerColor = AccentEmeraldColor.copy(alpha = 0.14f),
            title = stringResource(R.string.memory_center),
            onClick = onClick,
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

@Composable
private fun ToolSettingsEntryCard(
    onClick: () -> Unit,
    onPolicy: () -> Unit,
    onMcp: () -> Unit,
) {
    // 连接和授权信息由工具页读取，设置入口不持有连接快照。
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Tune,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            title = stringResource(R.string.agent_policy_entry),
            onClick = onPolicy,
            trailing = { ToolSettingsEntryArrow() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Build,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            title = stringResource(R.string.tool_settings_title),
            onClick = onClick,
            trailing = { ToolSettingsEntryArrow() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            icon = Icons.Rounded.Hub,
            iconColor = AccentBlueColor,
            iconContainerColor = AccentBlueColor.copy(alpha = 0.14f),
            title = stringResource(R.string.mcp_servers),
            onClick = onMcp,
            trailing = { ToolSettingsEntryArrow() },
        )
    }
}

@Composable
private fun ToolSettingsEntryArrow() {
    Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
        modifier = Modifier.size(18.dp),
    )
}

@Composable
private fun SummaryPanel(
    state: MainSummarySettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    // 分段栏和设置内容共用区域外观，切换时只替换对应的表单。
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = stringResource(R.string.summary_memory),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            SummarySectionTabs(state.selectedTab, emit)
            when (state.selectedTab) {
                MainSummarySettingsTab.General -> GeneralSummarySettings(state, emit)
                MainSummarySettingsTab.Conversation -> ConversationSummarySettings(state, emit)
            }
        }
    }
}

/** 分段选择与设置卡片使用同一层次，轻量底板和选中标记适应透明背景。 */
@Composable
private fun SummarySectionTabs(selectedTab: MainSummarySettingsTab, emit: MainUiIntent.() -> Unit) {
    RpSegmentedTabs(
        tabs = MainSummarySettingsTab.entries,
        selectedTab = selectedTab,
        onTabSelected = { tab -> MainUiIntent.SelectSummarySettingsTab(tab).emit() },
        tabLabel = { tab -> stringResource(tab.titleRes()) },
    )
}

@Composable
private fun GeneralSummarySettings(
    state: MainSummarySettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SummaryProviderSelector(
            selectedProviderId = state.selectedProviderId,
            providers = state.providers,
            onSelect = { id -> MainUiIntent.SelectSummaryProvider(id).emit() },
        )
        NumberSettingRow(
            title = stringResource(R.string.summary_target_words),
            value = state.wordsLimit.toString(),
            onValueChange = { text -> MainUiIntent.ChangeSummaryWordsLimit(text).emit() },
        )
        NumberSettingRow(
            title = stringResource(R.string.summary_response_tokens),
            value = state.responseTokens.toString(),
            onValueChange = { text -> MainUiIntent.ChangeSummaryResponseTokens(text).emit() },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SummaryProviderSelector(
    selectedProviderId: Long,
    providers: List<MainProviderItem>,
    onSelect: (Long) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedProvider = providers.firstOrNull { it.id == selectedProviderId }
    val selectedName = selectedProvider?.summaryDisplayName()
        ?: stringResource(R.string.follow_global_model)

    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.summary_model_config)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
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
                    text = { Text(provider.summaryDisplayName()) },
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
private fun MainProviderItem.summaryDisplayName(): String {
    val displayName = name.ifBlank { stringResource(R.string.unnamed_model_config) }
    return if (isEnabled) {
        displayName
    } else {
        stringResource(R.string.disabled_model_config_format, displayName)
    }
}

@Composable
private fun ConversationSummarySettings(
    state: MainSummarySettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingSwitchRow(
            icon = Icons.Rounded.AutoAwesome,
            title = stringResource(R.string.auto_summarize),
            checked = state.autoSummaryEnabled,
            onCheckedChange = { enabled -> MainUiIntent.ToggleAutoSummaryEnabled(enabled).emit() },
        )
        SettingSwitchRow(
            icon = Icons.Rounded.Tune,
            title = stringResource(R.string.summary_by_context),
            checked = state.summaryByContextEnabled,
            onCheckedChange = { enabled -> MainUiIntent.ToggleSummaryByContext(enabled).emit() },
        )
        // 两种阈值各自保存，切换触发依据时仅展示当前生效的设置。
        if (state.summaryByContextEnabled) {
            RpPercentageSlider(
                title = stringResource(R.string.summary_context_percent),
                value = state.triggerContextPercent,
                helper = stringResource(R.string.summary_context_percent_helper),
                valueRange = SUMMARY_CONTEXT_PERCENT_RANGE,
                onValueChange = { value ->
                    MainUiIntent.ChangeSummaryTriggerContextPercent(value).emit()
                },
            )
        } else {
            NumberSettingRow(
                title = stringResource(R.string.summary_update_every_messages),
                value = state.triggerMessageCount.toString(),
                onValueChange = { text ->
                    MainUiIntent.ChangeSummaryTriggerMessageCount(text).emit()
                },
            )
        }
        SettingsDropdown(
            label = stringResource(R.string.summary_mode),
            selected = state.mode,
            options = SummaryMode.entries,
            optionTitleRes = { it.titleRes() },
            onSelect = { mode -> MainUiIntent.SelectSummaryMode(mode).emit() },
        )
        if (state.mode == SummaryMode.Raw) {
            NumberSettingRow(
                title = stringResource(R.string.summary_max_messages_per_request),
                value = state.maxMessagesPerRequest.toString(),
                helper = stringResource(R.string.summary_max_messages_helper),
                onValueChange = { text ->
                    MainUiIntent.ChangeSummaryMaxMessagesPerRequest(text).emit()
                },
            )
        }
        SettingsDropdown(
            label = stringResource(R.string.summary_injection_position),
            selected = state.injectionState.position,
            options = SummaryInjectionPosition.entries,
            optionTitleRes = { it.titleRes() },
            onSelect = { position -> MainUiIntent.SelectSummaryInjectionPosition(position).emit() },
        )
        val injectionState = state.injectionState
        if (injectionState is MainSummaryInjectionState.InChat) {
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
                        MainUiIntent.ChangeSummaryInjectionDepth(text).emit()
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
                                MainUiIntent.SelectSummaryInjectionRole(role).emit()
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

/**
 * 使用统一的带边框下拉组件展示枚举设置。
 * @param label 字段标题。
 * @param selected 当前选中的设置值。
 * @param options 下拉菜单中的可选值。
 * @param optionTitleRes 选项对应的本地化标题资源。
 * @param onSelect 将选择结果交给页面发送 Intent。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SettingsDropdown(
    label: String,
    selected: T,
    options: List<T>,
    optionTitleRes: (T) -> Int,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // 展开状态只控制菜单展示；设置变更仍通过 Intent 交给 ViewModel 持久化。
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = stringResource(optionTitleRes(selected)),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            shape = RoundedCornerShape(12.dp),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(optionTitleRes(option))) },
                    onClick = {
                        onSelect(option)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** 返回摘要模式的本地化标题资源。 */
private fun SummaryMode.titleRes(): Int = when (this) {
    SummaryMode.Raw -> R.string.summary_mode_raw
    SummaryMode.Classic -> R.string.summary_mode_classic
}

private fun MainSummarySettingsTab.titleRes(): Int {
    return when (this) {
        MainSummarySettingsTab.General -> R.string.general_summary_memory
        MainSummarySettingsTab.Conversation -> R.string.conversation_summary_memory
    }
}

@Composable
private fun NumberSettingRow(
    title: String,
    value: String,
    helper: String? = null,
    onValueChange: (String) -> Unit,
) {
    // 数值约束在提交时统一应用，逐位输入时保留原始草稿。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium,
            )
            if (!helper.isNullOrBlank()) {
                Text(
                    text = helper,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.70f),
                )
            }
        }
        AutoSaveSettingField(
            value = value,
            onCommit = onValueChange,
            keyboardType = KeyboardType.Number,
            modifier = Modifier
                .width(100.dp)
                .generalContentBackground(RoundedCornerShape(12.dp)),
            shape = RoundedCornerShape(12.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                textAlign = TextAlign.Center,
                fontWeight = FontWeight.SemiBold,
            ),
        )
    }
}

/** 保留正在编辑的原文，失焦、点击完成或离开设置项时提交一次。 */
@Composable
private fun AutoSaveSettingField(
    value: String,
    onCommit: (String) -> Unit,
    modifier: Modifier,
    shape: Shape,
    textStyle: TextStyle = LocalTextStyle.current,
    keyboardType: KeyboardType = KeyboardType.Text,
    label: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    var draft by remember { mutableStateOf<String?>(null) }
    val focusManager = LocalFocusManager.current
    val commit by rememberUpdatedState {
        val edited = draft
        draft = null
        if (edited != null && edited != value) onCommit(edited)
    }
    // 切换人设或设置分组可能直接移除输入框，此时也要保存最后的输入。
    DisposableEffect(Unit) { onDispose { commit() } }

    PageOutlinedTextField(
        value = draft ?: value,
        onValueChange = { draft = it },
        modifier = modifier.onFocusChanged { if (!it.isFocused) commit() },
        shape = shape,
        textStyle = textStyle,
        label = label,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
    )
}

@Composable
private fun DebugPanel(
    state: MainDebugSettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        RpSettingsSwitchTile(
            icon = Icons.Rounded.BugReport,
            iconColor = AccentRedColor,
            iconContainerColor = AccentRedColor.copy(alpha = 0.14f),
            title = stringResource(R.string.debug_mode),
            checked = state.enabled,
            onCheckedChange = { enabled -> MainUiIntent.ToggleDebugModeEnabled(enabled).emit() },
        )
        if (state.enabled) {
            RpSettingsDivider()
            RpSettingsTile(
                icon = Icons.Rounded.DataObject,
                iconColor = AccentVioletColor,
                iconContainerColor = AccentVioletColor.copy(alpha = 0.14f),
                title = stringResource(R.string.request_logs),
                onClick = { MainUiIntent.OpenRequestLogs.emit() },
                trailing = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                        modifier = Modifier.size(18.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun AboutEntryCard(
    onClick: () -> Unit,
) {
    RpSettingsGroup {
        RpSettingsTile(
            icon = Icons.Rounded.Info,
            iconColor = MaterialTheme.colorScheme.primary,
            iconContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
            title = stringResource(R.string.about),
            onClick = onClick,
            trailing = {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            },
        )
    }
}

@Composable
private fun SettingSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    RpSettingsSwitchTile(
        icon = icon,
        title = title,
        subtitle = subtitle,
        checked = checked,
        onCheckedChange = onCheckedChange,
    )
}

private fun PromptPostProcessingMode.titleRes(): Int {
    return when (this) {
        PromptPostProcessingMode.None -> R.string.prompt_post_processing_none
        PromptPostProcessingMode.Merge -> R.string.prompt_post_processing_merge
        PromptPostProcessingMode.SemiStrict -> R.string.prompt_post_processing_semi_strict
        PromptPostProcessingMode.Strict -> R.string.prompt_post_processing_strict
        PromptPostProcessingMode.SingleUserMessage -> R.string.prompt_post_processing_single_user
    }
}

private fun PromptPostProcessingMode.descriptionRes(): Int {
    return when (this) {
        PromptPostProcessingMode.None -> R.string.prompt_post_processing_none_desc
        PromptPostProcessingMode.Merge -> R.string.prompt_post_processing_merge_desc
        PromptPostProcessingMode.SemiStrict -> R.string.prompt_post_processing_semi_strict_desc
        PromptPostProcessingMode.Strict -> R.string.prompt_post_processing_strict_desc
        PromptPostProcessingMode.SingleUserMessage -> R.string.prompt_post_processing_single_user_desc
    }
}

private fun ExampleDialogueBehavior.titleRes(): Int {
    return when (this) {
        ExampleDialogueBehavior.Normal -> R.string.prompt_example_behavior_normal
        ExampleDialogueBehavior.Pinned -> R.string.prompt_example_behavior_pinned
        ExampleDialogueBehavior.Disabled -> R.string.prompt_example_behavior_disabled
    }
}

private fun SummaryInjectionPosition.titleRes(): Int {
    return when (this) {
        SummaryInjectionPosition.None -> R.string.summary_position_none
        SummaryInjectionPosition.BeforeMain -> R.string.summary_position_before_main
        SummaryInjectionPosition.AfterMain -> R.string.summary_position_after_main
        SummaryInjectionPosition.InChat -> R.string.summary_position_in_chat
    }
}

private fun SummaryInjectionRole.titleRes(): Int {
    return when (this) {
        SummaryInjectionRole.System -> R.string.summary_role_system
        SummaryInjectionRole.User -> R.string.summary_role_user
        SummaryInjectionRole.Assistant -> R.string.summary_role_assistant
    }
}

private fun AppThemeMode.titleRes(): Int {
    return when (this) {
        AppThemeMode.FollowSystem -> R.string.theme_follow_system
        AppThemeMode.Light -> R.string.theme_light
        AppThemeMode.Dark -> R.string.theme_dark
    }
}

@Preview(widthDp = 390, heightDp = 2000, showBackground = true)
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
                            element = MainProviderItem(
                                id = 1L,
                                name = "DeepSeek V3",
                                model = "deepseek-chat",
                                baseUrl = "https://api.deepseek.com/v1",
                                isEnabled = true,
                            ),
                        ),
                        generationParametersState = MainGenerationParametersState(
                            temperature = 0.8f,
                            topP = 0.95f,
                            maxTokens = 4096,
                            contextTokens = 32768,
                        ),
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
                ),
            ),
            emit = {},
        )
    }
}
