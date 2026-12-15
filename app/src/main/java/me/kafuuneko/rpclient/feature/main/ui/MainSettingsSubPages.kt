package me.kafuuneko.rpclient.feature.main.ui

import androidx.annotation.StringRes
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image as ImageIcon
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.main.model.MainGenerationParameter
import me.kafuuneko.rpclient.feature.main.model.MainProviderItem
import me.kafuuneko.rpclient.feature.main.presentation.MainGenerationParametersState
import me.kafuuneko.rpclient.feature.main.presentation.MainImageSendState
import me.kafuuneko.rpclient.feature.main.presentation.MainPromptBehaviorState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderPostProcessingState
import me.kafuuneko.rpclient.feature.main.presentation.MainProviderSettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummaryInjectionState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummarySettingsState
import me.kafuuneko.rpclient.feature.main.presentation.MainSummarySettingsTab
import me.kafuuneko.rpclient.feature.main.presentation.MainUiIntent
import me.kafuuneko.rpclient.feature.main.presentation.MainUserAvatarState
import me.kafuuneko.rpclient.feature.main.presentation.MainUserIdentityState
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.summary.SUMMARY_CONTEXT_PERCENT_RANGE
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentBlueColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentPinkColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.theme.getMacaronColor
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.ProviderBrandBadge
import me.kafuuneko.rpclient.ui.widgets.RpAvatar
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMacroActionBar
import me.kafuuneko.rpclient.ui.widgets.RpPercentageSlider
import me.kafuuneko.rpclient.ui.widgets.RpScrollableOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile
import me.kafuuneko.rpclient.ui.widgets.UserPersonaPicker
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.rememberBoundTextFieldState
import me.kafuuneko.rpclient.utils.rememberPromptMacroOutputTransformation

/** 二级设置子页公共脚手架，统一顶栏返回、输入法避让和列表边距。 */
@Composable
private fun SettingsSubPageScaffold(
    title: String,
    emit: MainUiIntent.() -> Unit,
    content: LazyListScope.() -> Unit,
) {
    val focusManager = LocalFocusManager.current
    // 离开二级页前主动清除焦点，确保失焦自动保存的数值或名称立即落库。
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor())
            .imePadding(),
    ) {
        AppTopBar(
            title = title,
            onBack = {
                focusManager.clearFocus()
                MainUiIntent.Back.emit()
            },
        )
        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 12.dp,
                end = 18.dp,
                bottom = 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

/** 用户身份详情编辑子页，集中管理头像、人设切换、名称和人设描述。 */
@Composable
internal fun UserIdentitySubPage(
    state: MainUserIdentityState,
    emit: MainUiIntent.() -> Unit,
) {
    SettingsSubPageScaffold(
        title = stringResource(R.string.user_identity),
        emit = emit,
    ) {
        item {
            UserIdentityEditorCard(state = state, emit = emit)
        }
    }
}

/** 当前模型生成参数与模型级 Prompt 后处理二级子页。 */
@Composable
internal fun GenerationSubPage(
    providerState: MainProviderSettingsState.Available,
    postProcessingState: MainProviderPostProcessingState,
    emit: MainUiIntent.() -> Unit,
) {
    val selectedProvider = providerState.providers.firstOrNull { provider ->
        provider.id == providerState.selectedProviderId
    }
    SettingsSubPageScaffold(
        title = stringResource(R.string.settings_generation_params_title),
        emit = emit,
    ) {
        if (selectedProvider != null) {
            item {
                ActiveModelHeaderCard(
                    provider = selectedProvider,
                    emit = emit,
                )
            }
        }
        item {
            GenerationParameterCard(
                state = providerState.generationParametersState,
                emit = emit,
            )
        }
        item {
            RpSettingsGroup {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    PromptPostProcessingModeDropdown(
                        state = postProcessingState,
                        onSelect = { mode -> MainUiIntent.SelectPostProcessingMode(mode).emit() },
                    )
                }
            }
        }
    }
}

/** 摘要记忆独立二级子页，承载通用与对话两栏摘要参数，同时服务聊天页快捷跳转。 */
@Composable
internal fun SummarySubPage(
    state: MainSummarySettingsState,
    emit: MainUiIntent.() -> Unit,
) {
    SettingsSubPageScaffold(
        title = stringResource(R.string.summary_memory),
        emit = emit,
    ) {
        item {
            SummaryPanel(state = state, emit = emit)
        }
    }
}

/** 上下文与提示词行为二级子页，收拢示例对话、历史条数上限、思考块与裁剪提示。 */
@Composable
internal fun ContextBehaviorSubPage(
    state: MainPromptBehaviorState,
    emit: MainUiIntent.() -> Unit,
) {
    SettingsSubPageScaffold(
        title = stringResource(R.string.settings_context_behavior_title),
        emit = emit,
    ) {
        item {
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
            }
        }
    }
}

/** 图片发送高级设置二级子页。 */
@Composable
internal fun ImageSendSubPage(
    state: MainImageSendState,
    emit: MainUiIntent.() -> Unit,
) {
    SettingsSubPageScaffold(
        title = stringResource(R.string.image_send_title),
        emit = emit,
    ) {
        item {
            ImageSendPanel(state = state, emit = emit)
        }
    }
}

/** 生成参数页顶部的当前模型卡片，明确提示以下参数与后处理均绑定于该模型。 */
@Composable
private fun ActiveModelHeaderCard(
    provider: MainProviderItem,
    emit: MainUiIntent.() -> Unit,
) {
    RpSettingsGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProviderBrandBadge(
                providerType = provider.providerType,
                isEnabled = provider.isEnabled,
                size = 42.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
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
                    text = provider.model.ifBlank { stringResource(R.string.pending_config) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(
                onClick = { MainUiIntent.OpenSelectedProviderEdit.emit() },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_edit_active_model),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun GenerationParameterCard(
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
private fun UserIdentityEditorCard(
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
                    size = 78.dp,
                )
                UserPersonaPicker(
                    state = state.persona,
                    modifier = Modifier.weight(1f),
                    onSelect = { id -> MainUiIntent.SelectPersona(id).emit() },
                    onCreate = { MainUiIntent.ShowCreatePersona.emit() },
                )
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
                                hasLabel = true,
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
            minLines = 3,
            maxLines = 6,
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

/** 头像选择控件，概览页与身份编辑子页共用同一交互入口。 */
@Composable
internal fun UserAvatarPicker(
    state: MainUserIdentityState,
    emit: MainUiIntent.() -> Unit,
    size: Dp = 62.dp,
) {
    val avatarText = state.userName.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
    val avatarColor = remember(state.userName) {
        getMacaronColor(state.userName.ifBlank { "user" })
    }
    val innerSize = size - 8.dp
    val cornerRadius = (innerSize.value * 20f / 70f).dp
    val badgeSize = (size.value * 24f / 78f).dp.coerceAtLeast(22.dp)

    Box(
        modifier = Modifier
            .size(size)
            .clickable(onClick = { MainUiIntent.PickUserAvatarClick.emit() }),
        contentAlignment = Alignment.Center,
    ) {
        val avatarImage = (state.avatarState as? MainUserAvatarState.Configured)?.image
        AppSurface(
            modifier = Modifier.size(innerSize),
            shape = RoundedCornerShape(cornerRadius),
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
                    shape = RoundedCornerShape(cornerRadius),
                )
            } else {
                Image(
                    bitmap = avatarImage,
                    contentDescription = null,
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(cornerRadius)),
                    contentScale = ContentScale.Crop,
                )
            }
        }
        AppSurface(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .size(badgeSize),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primary,
            border = BorderStroke(width = 2.dp, color = MaterialTheme.colorScheme.surface),
            shadowElevation = 3.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = Icons.Rounded.ImageIcon,
                    contentDescription = stringResource(R.string.choose_user_avatar),
                    modifier = Modifier.size((badgeSize.value * 0.52f).dp),
                    tint = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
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
            RpSegmentedTabs(
                tabs = MainSummarySettingsTab.entries,
                selectedTab = state.selectedTab,
                onTabSelected = { tab -> MainUiIntent.SelectSummarySettingsTab(tab).emit() },
                tabLabel = { tab -> stringResource(tab.titleRes()) },
            )
            when (state.selectedTab) {
                MainSummarySettingsTab.General -> GeneralSummarySettings(state = state, emit = emit)
                MainSummarySettingsTab.Conversation -> ConversationSummarySettings(
                    state = state,
                    emit = emit,
                )
            }
        }
    }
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
    val selectedProvider = providers.firstOrNull { provider -> provider.id == selectedProviderId }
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
internal fun MainProviderItem.summaryDisplayName(): String {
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
        RpSettingsSwitchTile(
            icon = Icons.Rounded.AutoAwesome,
            title = stringResource(R.string.auto_summarize),
            checked = state.autoSummaryEnabled,
            onCheckedChange = { enabled -> MainUiIntent.ToggleAutoSummaryEnabled(enabled).emit() },
        )
        RpSettingsSwitchTile(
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
            optionTitleRes = { mode -> mode.titleRes() },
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
            optionTitleRes = { position -> position.titleRes() },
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
 *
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
    // 切换人设或离开子页可能直接移除输入框，此时也要保存最后的输入。
    DisposableEffect(Unit) { onDispose { commit() } }

    PageOutlinedTextField(
        value = draft ?: value,
        onValueChange = { draft = it },
        modifier = modifier.onFocusChanged { focusState -> if (!focusState.isFocused) commit() },
        shape = shape,
        textStyle = textStyle,
        label = label,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = ImeAction.Done,
        ),
        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
    )
}

@StringRes
private fun SummaryMode.titleRes(): Int = when (this) {
    SummaryMode.Raw -> R.string.summary_mode_raw
    SummaryMode.Classic -> R.string.summary_mode_classic
}

@StringRes
private fun MainSummarySettingsTab.titleRes(): Int = when (this) {
    MainSummarySettingsTab.General -> R.string.general_summary_memory
    MainSummarySettingsTab.Conversation -> R.string.conversation_summary_memory
}

@StringRes
private fun PromptPostProcessingMode.titleRes(): Int = when (this) {
    PromptPostProcessingMode.None -> R.string.prompt_post_processing_none
    PromptPostProcessingMode.Merge -> R.string.prompt_post_processing_merge
    PromptPostProcessingMode.SemiStrict -> R.string.prompt_post_processing_semi_strict
    PromptPostProcessingMode.Strict -> R.string.prompt_post_processing_strict
    PromptPostProcessingMode.SingleUserMessage -> R.string.prompt_post_processing_single_user
}

@StringRes
private fun PromptPostProcessingMode.descriptionRes(): Int = when (this) {
    PromptPostProcessingMode.None -> R.string.prompt_post_processing_none_desc
    PromptPostProcessingMode.Merge -> R.string.prompt_post_processing_merge_desc
    PromptPostProcessingMode.SemiStrict -> R.string.prompt_post_processing_semi_strict_desc
    PromptPostProcessingMode.Strict -> R.string.prompt_post_processing_strict_desc
    PromptPostProcessingMode.SingleUserMessage -> R.string.prompt_post_processing_single_user_desc
}

@StringRes
internal fun ExampleDialogueBehavior.titleRes(): Int = when (this) {
    ExampleDialogueBehavior.Normal -> R.string.prompt_example_behavior_normal
    ExampleDialogueBehavior.Pinned -> R.string.prompt_example_behavior_pinned
    ExampleDialogueBehavior.Disabled -> R.string.prompt_example_behavior_disabled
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
