package me.kafuuneko.rpclient.feature.llmprovideredit.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.llmprovideredit.model.CredentialEditMode
import me.kafuuneko.rpclient.feature.llmprovideredit.model.LLMProviderEditForm
import me.kafuuneko.rpclient.feature.llmprovideredit.model.ProviderPreset
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditDialogState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditLoadState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditMode
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditContextLimitState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditModelCatalogState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditRequestExtensionsState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditTestState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiIntent
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiState
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.ImageTokenEstimatorType
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.llm.model.LocalTokenEstimatorType
import me.kafuuneko.rpclient.libs.llm.model.ToolCallingSetting
import me.kafuuneko.rpclient.libs.llm.model.supportsSampling
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.room.entity.MAX_TOKEN_ESTIMATE_RESERVE_PERCENT
import me.kafuuneko.rpclient.libs.room.entity.MIN_TOKEN_ESTIMATE_RESERVE_PERCENT
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.model.TokenPreset
import me.kafuuneko.rpclient.ui.dialog.AppCodeEditorDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.AppInputDialog
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.LocalNetworkAccessBanner
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMetaRow
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip as FilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton as OutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField as OutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.PageSwitch as Switch
import me.kafuuneko.rpclient.ui.widgets.RpPanel as Panel
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor
import me.kafuuneko.rpclient.ui.widgets.pageFilterChipColors
import me.kafuuneko.rpclient.ui.widgets.pageSliderColors
import me.kafuuneko.rpclient.utils.JsonSyntaxTokenType
import me.kafuuneko.rpclient.utils.rememberDefaultJsonSyntaxColors
import me.kafuuneko.rpclient.utils.tokenizeJsonSyntax

/** 模型配置创建与编辑页 Compose 入口。 */
@Composable
fun LLMProviderEditLayout(
    uiState: LLMProviderEditUiState,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    BackHandler(
        enabled = uiState is LLMProviderEditUiState.Normal,
        onBack = { LLMProviderEditUiIntent.Back.emit() })
    when (uiState) {
        LLMProviderEditUiState.None -> Unit
        is LLMProviderEditUiState.Finished -> LLMProviderEditLayout(
            uiState = uiState.previous,
            emit = {})

        is LLMProviderEditUiState.Normal -> {
            LLMProviderEditNormal(uiState, emit)
            DialogSwitch(uiState.dialogState, emit)
        }
    }
}

@Composable
private fun LLMProviderEditNormal(
    state: LLMProviderEditUiState.Normal,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(pageCanvasColor()),
    ) {
        AppTopBar(
            title = if (state.mode == LLMProviderEditMode.Create) {
                stringResource(R.string.create_model_title)
            } else {
                stringResource(R.string.edit_model_title)
            },
            onBack = { LLMProviderEditUiIntent.Back.emit() },
            actions = {
                TopBarSaveButton(state, emit)
            },
        )
        RpLazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 14.dp,
                end = 18.dp,
                bottom = 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 预设只在新建时展示，编辑已有配置直接进入字段表单。
            if (state.mode == LLMProviderEditMode.Create) {
                item {
                    ProviderPresetsSection(
                        selectedType = state.form.providerType,
                        selectedBaseUrl = state.form.baseUrl,
                        selectedProtocol = state.form.protocol,
                        onSelectPreset = { preset ->
                            LLMProviderEditUiIntent.ApplyPresetTemplate(preset).emit()
                        },
                    )
                }
            }
            item {
                BasicPanel(
                    form = state.form,
                    localNetworkBannerState = state.localNetworkBannerState,
                    modelCatalogState = state.modelCatalogState,
                    emit = emit,
                )
            }
            item {
                ParameterPanel(
                    form = state.form,
                    contextLimitState = state.contextLimitState,
                    localNetworkBannerState = state.localNetworkBannerState,
                    emit = emit,
                )
            }
            item {
                CollapsibleAdvancedPanel(
                    form = state.form,
                    requestExtensionsState = state.requestExtensionsState,
                    showImageTokenEstimator = state.showImageTokenEstimator,
                    emit = emit,
                )
            }
            item {
                TestPanel(
                    testState = state.testState,
                    localNetworkBannerState = state.localNetworkBannerState,
                    emit = emit,
                )
            }
        }
    }
}

@Composable
private fun ProviderPresetsSection(
    selectedType: LLMProviderType,
    selectedBaseUrl: String,
    selectedProtocol: LLMProviderProtocol,
    onSelectPreset: (ProviderPreset) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.quick_presets),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
        ) {
            items(ProviderPreset.entries) { preset ->
                // Gemini 的两个预设共享服务商类型，需要用协议区分当前模板。
                val isSelected = preset.providerType == selectedType
                    && (preset == ProviderPreset.Custom || (preset.protocol == selectedProtocol && preset.baseUrl == selectedBaseUrl))
                FilterChip(
                    selected = isSelected,
                    onClick = { onSelectPreset(preset) },
                    label = {
                        Text(
                            text = if (preset == ProviderPreset.Custom) {
                                stringResource(R.string.preset_custom)
                            } else if (preset == ProviderPreset.Gemini) {
                                stringResource(R.string.protocol_gemini_generate_content)
                            } else {
                                preset.displayName
                            },
                        )
                    },
                    leadingIcon = {
                        val icon = when (preset) {
                            ProviderPreset.DeepSeek -> Icons.Rounded.Memory
                            ProviderPreset.GeminiInteractions, ProviderPreset.Gemini -> Icons.Rounded.AutoAwesome
                            ProviderPreset.Claude -> Icons.Rounded.Psychology
                            ProviderPreset.ChatGPT -> Icons.Rounded.SmartToy
                            ProviderPreset.OpenRouter -> Icons.Rounded.Hub
                            ProviderPreset.Grok -> Icons.Rounded.Bolt
                            ProviderPreset.Custom -> Icons.Rounded.Dns
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = pageFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                            alpha = 0.7f
                        ),
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
    }
}

@Composable
private fun BasicPanel(
    form: LLMProviderEditForm,
    localNetworkBannerState: LocalNetworkBannerState,
    modelCatalogState: LLMProviderEditModelCatalogState,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    Panel {
        RpSectionHeader(title = stringResource(R.string.basic_info))
        FormTextField(
            label = stringResource(R.string.name),
            value = form.name,
            onChange = { text -> LLMProviderEditUiIntent.ChangeName(text).emit() },
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FormTextField(
                label = stringResource(R.string.base_url),
                value = form.baseUrl,
                onChange = { text -> LLMProviderEditUiIntent.ChangeBaseUrl(text).emit() },
            )
            if (localNetworkBannerState is LocalNetworkBannerState.Visible) {
                LocalNetworkAccessBanner(
                    bannerState = localNetworkBannerState,
                    onClick = { LLMProviderEditUiIntent.AllowLocalNetwork().emit() },
                    onOpenSettings = {
                        LLMProviderEditUiIntent.AllowLocalNetwork(openSettings = true).emit()
                    },
                )
            }
        }
        ModernCredentialControl(
            title = stringResource(R.string.api_key),
            icon = Icons.Rounded.Key,
            hasExistingValue = form.hasExistingApiKey,
            editMode = form.apiKeyEditMode,
            onEdit = { LLMProviderEditUiIntent.ShowApiKeyEditor.emit() },
            onClear = { LLMProviderEditUiIntent.ClearApiKey.emit() },
            onKeepExisting = { LLMProviderEditUiIntent.KeepExistingApiKey.emit() },
        )
        ModelField(
            value = form.model,
            catalogState = modelCatalogState,
            showLocalNetworkHint = localNetworkBannerState is LocalNetworkBannerState.Visible,
            emit = emit,
        )
        ToolCallingCapabilityField(form.toolCallingSetting) {
            LLMProviderEditUiIntent.ChangeToolCalling(
                it
            ).emit()
        }
        ImageInputCapabilityField(
            selected = form.imageInputSetting,
            onSelect = { imageInputSetting ->
                LLMProviderEditUiIntent.ChangeImageInput(
                    imageInputSetting
                ).emit()
            },
        )
        PanelSectionDivider()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.enabled),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(R.string.enabled_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                )
            }
            Switch(
                checked = form.isEnabled,
                onCheckedChange = { enabled ->
                    LLMProviderEditUiIntent.ToggleEnabled(enabled).emit()
                },
            )
        }
    }
}

/** 原生工具能力与图片能力独立，开关只控制 Agent 请求准入。 */
@Composable
private fun ToolCallingCapabilityField(
    selected: ToolCallingSetting,
    onSelect: (ToolCallingSetting) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.agent_tool_capability),
            style = MaterialTheme.typography.titleSmall,
        )
        // 与相邻模型能力控件保持统一圆角与选中配色，保留窄屏和长译文的可点击区域。
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToolCallingSetting.entries.forEach { setting ->
                FilterChip(
                    selected = selected == setting,
                    onClick = { onSelect(setting) },
                    label = {
                        val labelResId = when (setting) {
                            ToolCallingSetting.Auto -> R.string.image_capability_auto
                            ToolCallingSetting.Enabled -> R.string.enabled
                            ToolCallingSetting.Disabled -> R.string.disabled
                        }
                        Text(
                            text = stringResource(id = labelResId),
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = pageFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                            alpha = 0.7f,
                        ),
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
        Text(
            text = stringResource(R.string.agent_model_capability_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
    }
}

@Composable
private fun ImageInputCapabilityField(
    selected: ImageInputSetting,
    onSelect: (ImageInputSetting) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.image_input_capability),
            style = MaterialTheme.typography.titleSmall,
        )
        // 选项整体换行，避免窄屏或长译文将单个词拆开。
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ImageInputSetting.entries.forEach { setting ->
                FilterChip(
                    selected = selected == setting,
                    onClick = { onSelect(setting) },
                    label = {
                        val capabilityLabelResId = when (setting) {
                            ImageInputSetting.Auto -> R.string.image_capability_auto
                            ImageInputSetting.Supported -> R.string.image_capability_supported
                            ImageInputSetting.Unsupported -> R.string.image_capability_unsupported
                        }
                        Text(
                            text = stringResource(id = capabilityLabelResId),
                            maxLines = 1,
                            softWrap = false,
                        )
                    },
                    shape = RoundedCornerShape(10.dp),
                    colors = pageFilterChipColors(
                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(
                            alpha = 0.7f
                        ),
                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    ),
                )
            }
        }
        Text(
            text = stringResource(R.string.image_capability_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
        )
    }
}

@Composable
private fun ModelField(
    value: String,
    catalogState: LLMProviderEditModelCatalogState,
    showLocalNetworkHint: Boolean,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
            value = value,
            onValueChange = { text ->
                LLMProviderEditUiIntent.ChangeModel(text).emit()
            },
            label = { Text(stringResource(R.string.model_name)) },
            trailingIcon = {
                val loading = catalogState is LLMProviderEditModelCatalogState.Loading
                IconButton(
                    onClick = {
                        if (loading) {
                            LLMProviderEditUiIntent.CancelModelQuery.emit()
                        } else {
                            LLMProviderEditUiIntent.QueryModels.emit()
                        }
                    },
                ) {
                    Icon(
                        imageVector = if (loading) {
                            Icons.Rounded.Close
                        } else {
                            Icons.Rounded.Refresh
                        },
                        contentDescription = stringResource(
                            id = if (loading) {
                                R.string.cancel_model_query
                            } else {
                                R.string.query_models
                            },
                        ),
                    )
                }
            },
            shape = RoundedCornerShape(12.dp),
        )
        ModelCatalogSupportingView(
            state = catalogState,
            showLocalNetworkHint = showLocalNetworkHint,
            emit = emit,
        )
    }
}

@Composable
private fun ModelCatalogSupportingView(
    state: LLMProviderEditModelCatalogState,
    showLocalNetworkHint: Boolean,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    when (state) {
        LLMProviderEditModelCatalogState.Idle -> {
            Text(
                text = stringResource(R.string.model_manual_input_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                modifier = Modifier.padding(start = 4.dp),
            )
        }

        LLMProviderEditModelCatalogState.Loading -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(start = 4.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
                Text(
                    text = stringResource(R.string.querying_models),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        is LLMProviderEditModelCatalogState.Loaded -> {
            // 空目录仍可手动填写模型，无需打开选择器。
            if (state.models.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_available_models_returned),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp),
                )
            } else {
                ModelCatalogPickerShortcut(
                    modelCount = state.models.size,
                    onClick = { LLMProviderEditUiIntent.ShowModelPicker.emit() },
                )
            }
        }

        is LLMProviderEditModelCatalogState.Failed -> {
            // 目录请求失败时，根据当前授权状态补充局域网提示。
            Text(
                text = modelCatalogFailureText(
                    failure = state.failure,
                    showLocalNetworkHint = showLocalNetworkHint,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    }
}

/** 将非空模型目录呈现为可点击的选模入口。 */
@Composable
private fun ModelCatalogPickerShortcut(modelCount: Int, onClick: () -> Unit) {
    // 点击整张卡片即可进入列表，图标与模型数量共享同一操作。
    AppSurface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(
                    R.string.available_models_found,
                    modelCount,
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun modelCatalogFailureText(
    failure: LLMModelCatalogFailure,
    showLocalNetworkHint: Boolean,
): String {
    // 只展示可操作的错误分类和状态码，避免透出服务端响应正文。
    return when (failure) {
        LLMModelCatalogFailure.Unauthorized -> stringResource(R.string.generation_error_unauthorized)
        LLMModelCatalogFailure.Forbidden -> stringResource(R.string.generation_error_forbidden)
        LLMModelCatalogFailure.RateLimited -> stringResource(R.string.generation_error_rate_limited)
        LLMModelCatalogFailure.UnsupportedEndpoint -> stringResource(R.string.model_query_unsupported)
        LLMModelCatalogFailure.Network -> stringResource(
            id = if (showLocalNetworkHint) {
                R.string.generation_error_network_lan_hint
            } else {
                R.string.generation_error_network
            },
        )

        LLMModelCatalogFailure.InvalidResponse -> stringResource(R.string.model_query_invalid_response)
        is LLMModelCatalogFailure.HttpFailure -> stringResource(
            R.string.generation_error_http,
            failure.statusCode,
        )

        LLMModelCatalogFailure.Unknown -> stringResource(R.string.model_query_failed)
    }
}

@Composable
private fun ModernCredentialControl(
    title: String,
    icon: ImageVector? = null,
    hasExistingValue: Boolean,
    editMode: CredentialEditMode,
    onEdit: () -> Unit,
    onClear: () -> Unit,
    onKeepExisting: () -> Unit,
) {
    AppSurface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            }
            val credentialSummary = when (editMode) {
                CredentialEditMode.KeepExisting -> stringResource(
                    id = if (hasExistingValue) {
                        R.string.credential_keep_existing
                    } else {
                        R.string.credential_not_set
                    },
                )

                CredentialEditMode.Replace -> stringResource(R.string.credential_replace_on_save)
                CredentialEditMode.Clear -> stringResource(R.string.credential_clear_on_save)
            }
            Text(
                text = credentialSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onEdit,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(
                        text = stringResource(
                            id = if (hasExistingValue || editMode == CredentialEditMode.Replace) {
                                R.string.credential_replace
                            } else {
                                R.string.credential_set
                            },
                        ),
                    )
                }
                if (hasExistingValue && editMode != CredentialEditMode.Clear) {
                    TextButton(onClick = onClear) {
                        Text(
                            text = stringResource(R.string.credential_clear),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                if (editMode != CredentialEditMode.KeepExisting) {
                    TextButton(onClick = onKeepExisting) {
                        Text(stringResource(R.string.credential_undo_change))
                    }
                }
            }
        }
    }
}

/** 展示参数与发送开关，并说明原生 Responses 推理对采样和输出额度的约束。 */
@Composable
private fun ParameterPanel(
    form: LLMProviderEditForm,
    contextLimitState: LLMProviderEditContextLimitState,
    localNetworkBannerState: LocalNetworkBannerState = LocalNetworkBannerState.Hidden,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    Panel {
        RpSectionHeader(title = stringResource(R.string.generation_parameters))

        // 稳定版 Interactions 没有采样字段，表单仅展示可发送的生成参数。
        if (form.protocol.supportsSampling) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FormTextField(
                        label = stringResource(R.string.temperature),
                        value = form.temperature,
                        modifier = Modifier.weight(1f),
                        enabled = form.sendTemperature,
                        keyboardType = KeyboardType.Decimal,
                        onChange = { text ->
                            LLMProviderEditUiIntent.ChangeTemperature(text).emit()
                        },
                    )
                    FormTextField(
                        label = stringResource(R.string.top_p),
                        value = form.topP,
                        modifier = Modifier.weight(1f),
                        enabled = form.sendTopP,
                        keyboardType = KeyboardType.Decimal,
                        onChange = { text -> LLMProviderEditUiIntent.ChangeTopP(text).emit() },
                    )
                }

                // 两个发送开关收纳在同一轻量底板中，避免在输入框之间松散漂浮。
                SamplingToggleGroup(
                    sendTemperature = form.sendTemperature,
                    sendTopP = form.sendTopP,
                    onToggleTemperature = { enabled ->
                        LLMProviderEditUiIntent.ToggleSendTemperature(enabled).emit()
                    },
                    onToggleTopP = { enabled ->
                        LLMProviderEditUiIntent.ToggleSendTopP(enabled).emit()
                    },
                )

                // 推理模型可能忽略已勾选的采样开关，需要在参数旁说明实际发送行为。
                if (form.protocol == LLMProviderProtocol.OpenAIResponses) {
                    Text(
                        text = stringResource(R.string.provider_responses_parameters_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
            }
            PanelSectionDivider()
        }

        // Token 预算区紧随采样区之后，上下文检测控件直接归属在上下文输入框内部。
        TokenPresetField(
            label = stringResource(R.string.max_tokens),
            value = form.maxTokens,
            onChange = { text -> LLMProviderEditUiIntent.ChangeMaxTokens(text).emit() },
        )
        TokenPresetField(
            label = stringResource(R.string.context) + " " + stringResource(R.string.tokens),
            value = form.contextTokens,
            onChange = { text -> LLMProviderEditUiIntent.ChangeContextTokens(text).emit() },
            leadingPresetItem = {
                ContextDetectChip(
                    state = contextLimitState,
                    onClick = { LLMProviderEditUiIntent.DetectContextLimit.emit() },
                )
            },
            supportingContent = {
                ContextLimitFeedback(
                    state = contextLimitState,
                    currentContextTokens = form.contextTokens,
                    localNetworkBannerState = localNetworkBannerState,
                    emit = emit,
                )
            },
        )
    }
}

/** 将温度与 Top P 的显式发送开关收纳在统一的轻量容器中，减少参数面板纵向噪音。 */
@Composable
private fun SamplingToggleGroup(
    sendTemperature: Boolean,
    sendTopP: Boolean,
    onToggleTemperature: (Boolean) -> Unit,
    onToggleTopP: (Boolean) -> Unit,
) {
    // 复用浅色嵌套底板与细分割线，使两项发送开关在亮暗及透明壁纸下形成独立分组。
    AppSurface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ParameterSwitchRow(
                title = stringResource(R.string.provider_send_temperature),
                checked = sendTemperature,
                onCheckedChange = onToggleTemperature,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 12.dp),
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
            )
            ParameterSwitchRow(
                title = stringResource(R.string.provider_send_top_p),
                checked = sendTopP,
                onCheckedChange = onToggleTopP,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
            )
        }
    }
}

/** 放在上下文预设行首位的在线检测芯片，等待期间禁用重复触发并展示进度指示。 */
@Composable
private fun ContextDetectChip(
    state: LLMProviderEditContextLimitState,
    onClick: () -> Unit,
) {
    val isLoading = state == LLMProviderEditContextLimitState.Loading
    val hasDetectedOnce = state is LLMProviderEditContextLimitState.Available ||
        state == LLMProviderEditContextLimitState.Unavailable ||
        state is LLMProviderEditContextLimitState.Failed
    // 无障碍描述保留完整动作语义，视觉标签保持短促以适配多语言窄屏。
    val detectDescription = stringResource(
        id = if (isLoading) R.string.model_context_detecting else R.string.model_context_detect,
    )
    FilterChip(
        selected = false,
        enabled = !isLoading,
        onClick = onClick,
        modifier = Modifier.semantics { contentDescription = detectDescription },
        leadingIcon = {
            if (isLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector = if (hasDetectedOnce) Icons.Rounded.Refresh else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        },
        label = {
            Text(
                text = stringResource(
                    id = if (isLoading) {
                        R.string.model_context_detecting
                    } else {
                        R.string.model_context_detect_action
                    },
                ),
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        },
        shape = RoundedCornerShape(8.dp),
        colors = pageFilterChipColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.50f),
            labelColor = MaterialTheme.colorScheme.primary,
            iconColor = MaterialTheme.colorScheme.primary,
            disabledContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.30f),
            disabledLabelColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
            disabledLeadingIconColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
        ),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = if (isLoading) 0.22f else 0.35f),
        ),
    )
}

/** 在上下文预算字段下方渲染检测结果或失败原因，填入动作由用户确认。 */
@Composable
private fun ContextLimitFeedback(
    state: LLMProviderEditContextLimitState,
    currentContextTokens: String,
    localNetworkBannerState: LocalNetworkBannerState,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    val hasFeedback = state is LLMProviderEditContextLimitState.Available ||
        state == LLMProviderEditContextLimitState.Unavailable ||
        state is LLMProviderEditContextLimitState.Failed
    // 退场动画期间保留上一条反馈内容，避免卡片收起前内容提前清空闪烁。
    var lastFeedback by remember { mutableStateOf<LLMProviderEditContextLimitState?>(null) }
    val displayedFeedback = if (hasFeedback) state else lastFeedback
    SideEffect {
        if (hasFeedback) lastFeedback = state
    }

    AnimatedVisibility(
        visible = hasFeedback,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) {
        when (val feedback = displayedFeedback) {
            is LLMProviderEditContextLimitState.Available -> ContextLimitAvailableBanner(
                limit = feedback.limit,
                isApplied = currentContextTokens.trim().toIntOrNull() == feedback.limit.tokens,
                onApply = { LLMProviderEditUiIntent.ApplyDetectedContextLimit.emit() },
            )

            LLMProviderEditContextLimitState.Unavailable -> ContextLimitStatusBanner(
                icon = Icons.Rounded.Info,
                text = stringResource(R.string.model_context_unavailable),
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f),
                borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            is LLMProviderEditContextLimitState.Failed -> {
                val lanBanner = localNetworkBannerState as? LocalNetworkBannerState.Visible
                val lanActionBanner = lanBanner.takeIf {
                    feedback.failure == LLMModelCatalogFailure.Network
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ContextLimitStatusBanner(
                        icon = Icons.Rounded.ErrorOutline,
                        text = modelCatalogFailureText(
                            failure = feedback.failure,
                            showLocalNetworkHint = lanBanner != null,
                        ),
                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f),
                        borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.25f),
                        contentColor = MaterialTheme.colorScheme.error,
                    )
                    if (lanActionBanner != null) {
                        LocalNetworkAccessBanner(
                            bannerState = lanActionBanner,
                            onClick = { LLMProviderEditUiIntent.AllowLocalNetwork().emit() },
                            onOpenSettings = {
                                LLMProviderEditUiIntent.AllowLocalNetwork(openSettings = true)
                                    .emit()
                            },
                        )
                    }
                }
            }

            else -> Unit
        }
    }
}

/** 突出展示服务端上报的上下文数值与来源类型，并区分未采用与已采用态。 */
@Composable
private fun ContextLimitAvailableBanner(
    limit: LLMModelContextLimit,
    isApplied: Boolean,
    onApply: () -> Unit,
) {
    // 表单已与建议值一致时切换为柔和确认态，避免重复高亮干扰视线。
    val containerColor = if (isApplied) {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
    }
    val borderColor = if (isApplied) {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
    }
    val accentColor = if (isApplied) AccentEmeraldColor else MaterialTheme.colorScheme.primary

    AppSurface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(width = 0.5.dp, color = borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (isApplied) {
                    Icons.Rounded.CheckCircleOutline
                } else {
                    Icons.Rounded.Memory
                },
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = stringResource(R.string.model_context_token_count, limit.tokens),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isApplied) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    },
                )
                Text(
                    text = contextLimitKindText(limit.kind),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (isApplied) {
                ContextLimitAppliedBadge()
            } else {
                ContextLimitApplyButton(onClick = onApply)
            }
        }
    }
}

/** 建议条右侧的紧凑主色胶囊动作，通过裁剪点击保持视觉高度协调。 */
@Composable
private fun ContextLimitApplyButton(onClick: () -> Unit) {
    // 使用 surface 底板搭配主色边框，避免半透明壁纸下实心主色按钮对比度衰减。
    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
        ),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(role = Role.Button, onClick = onClick),
    ) {
        Text(
            text = stringResource(R.string.model_context_use),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 表单值已匹配检测上限时的静默确认标记。 */
@Composable
private fun ContextLimitAppliedBadge() {
    // 使用不可点击的语义确认标签，明确告知当前输入值已与建议上限同步。
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Check,
            contentDescription = null,
            tint = AccentEmeraldColor,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = stringResource(R.string.model_context_applied),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = AccentEmeraldColor,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 用于呈现上下文不可用或网络失败的轻量状态横幅。 */
@Composable
private fun ContextLimitStatusBanner(
    icon: ImageVector,
    text: String,
    containerColor: Color,
    borderColor: Color,
    contentColor: Color,
) {
    // 统一不可用与错误提示的容器圆角与左缘对齐，避免裸文本在输入框下漂移。
    AppSurface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(width = 0.5.dp, color = borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
            )
        }
    }
}

/** 卡片内部通用的极细分组分割线。 */
@Composable
private fun PanelSectionDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f),
    )
}

@Composable
private fun contextLimitKindText(kind: LLMModelContextLimitKind): String {
    val label = when (kind) {
        LLMModelContextLimitKind.Runtime -> R.string.model_context_kind_runtime
        LLMModelContextLimitKind.Model -> R.string.model_context_kind_model
        LLMModelContextLimitKind.Input -> R.string.model_context_kind_input
    }
    return stringResource(label)
}

@Composable
private fun contextLimitText(limit: LLMModelContextLimit): String {
    val label = when (limit.kind) {
        LLMModelContextLimitKind.Runtime -> R.string.model_context_runtime
        LLMModelContextLimitKind.Model -> R.string.model_context_tokens
        LLMModelContextLimitKind.Input -> R.string.model_context_input
    }
    return stringResource(label, limit.tokens)
}

@Composable
private fun CollapsibleAdvancedPanel(
    form: LLMProviderEditForm,
    requestExtensionsState: LLMProviderEditRequestExtensionsState,
    showImageTokenEstimator: Boolean,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    var isExpanded by rememberSaveable { mutableStateOf(false) }

    AppCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(onClick = { isExpanded = !isExpanded })
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RpIconBubble(
                    icon = Icons.Rounded.Tune,
                    contentColor = MaterialTheme.colorScheme.primary,
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                )
                Spacer(modifier = Modifier.width(14.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.advanced_settings),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.advanced_settings_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
                Icon(
                    imageVector = if (isExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // 高级字段折叠时仍由表单保留草稿，重新展开使用当前值。
            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    PanelSectionDivider()

                    ProviderSystemPromptField(
                        value = form.systemPrompt,
                        onChange = { text ->
                            LLMProviderEditUiIntent.ChangeSystemPrompt(text).emit()
                        },
                    )

                    PanelSectionDivider()

                    Text(
                        text = stringResource(R.string.provider_type),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    EnumChipRow(
                        values = LLMProviderType.entries,
                        selected = form.providerType,
                        label = { llmProviderType -> llmProviderType.name },
                        onSelect = { llmProviderType ->
                            LLMProviderEditUiIntent.ChangeProviderType(
                                llmProviderType
                            ).emit()
                        },
                    )

                    Text(
                        text = stringResource(R.string.protocol),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    EnumChipRow(
                        values = LLMProviderProtocol.entries,
                        selected = form.protocol,
                        label = { llmProviderProtocol ->
                            when (llmProviderProtocol) {
                                LLMProviderProtocol.OpenAIResponses -> stringResource(R.string.protocol_openai_responses)
                                LLMProviderProtocol.Gemini -> stringResource(R.string.protocol_gemini_generate_content)
                                LLMProviderProtocol.GeminiInteractions -> stringResource(R.string.protocol_gemini_interactions)
                                else -> llmProviderProtocol.name
                            }
                        },
                        onSelect = { llmProviderProtocol ->
                            LLMProviderEditUiIntent.ChangeProtocol(
                                llmProviderProtocol
                            ).emit()
                        },
                    )

                    PanelSectionDivider()

                    ParameterSwitchRow(
                        title = stringResource(R.string.provider_use_server_reported_usage),
                        checked = form.useServerReportedUsage,
                        onCheckedChange = { enabled ->
                            LLMProviderEditUiIntent.ToggleUseServerReportedUsage(enabled).emit()
                        },
                    )
                    Text(
                        text = stringResource(R.string.provider_use_server_reported_usage_description),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    ModernCredentialControl(
                        title = stringResource(R.string.custom_headers_json),
                        hasExistingValue = form.hasExistingCustomHeaders,
                        editMode = form.customHeadersEditMode,
                        onEdit = { LLMProviderEditUiIntent.ShowCustomHeadersEditor.emit() },
                        onClear = { LLMProviderEditUiIntent.ClearCustomHeaders.emit() },
                        onKeepExisting = { LLMProviderEditUiIntent.KeepExistingCustomHeaders.emit() },
                    )

                    if (form.customHeadersJson.isNotBlank() && form.customHeadersJson.trim() != "{}" && form.customHeadersEditMode != CredentialEditMode.Clear) {
                        JsonSyntaxHighlightPreview(
                            title = stringResource(R.string.custom_headers_preview),
                            jsonString = form.customHeadersJson,
                            onEditClick = { LLMProviderEditUiIntent.ShowCustomHeadersEditor.emit() },
                        )
                    }

                    if (requestExtensionsState.isOpenRouter) {
                        ParameterSwitchRow(
                            title = stringResource(R.string.openrouter_preferred_provider),
                            checked = requestExtensionsState.usesPreferredProvider,
                            onCheckedChange = { enabled ->
                                LLMProviderEditUiIntent.ToggleOpenRouterPreferredProvider(enabled)
                                    .emit()
                            },
                        )
                        if (requestExtensionsState.usesPreferredProvider) {
                            FormTextField(
                                label = stringResource(R.string.openrouter_provider_slug),
                                value = requestExtensionsState.preferredProvider,
                                onChange = { text ->
                                    LLMProviderEditUiIntent.ChangeOpenRouterPreferredProvider(text)
                                        .emit()
                                },
                            )
                            ParameterSwitchRow(
                                title = stringResource(R.string.openrouter_allow_fallbacks),
                                checked = requestExtensionsState.allowFallbacks,
                                onCheckedChange = { enabled ->
                                    LLMProviderEditUiIntent.ToggleOpenRouterFallbacks(enabled)
                                        .emit()
                                },
                            )
                        }
                        Text(
                            text = stringResource(R.string.openrouter_session_affinity_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    ModernRequestBodyPatchControl(
                        requestBodyPatchJson = form.requestBodyPatchJson,
                        onEdit = { LLMProviderEditUiIntent.ShowRequestBodyPatchDialog.emit() },
                        onResetToDefault = {
                            LLMProviderEditUiIntent.ConfirmRequestBodyPatch("{}").emit()
                        },
                    )

                    if (form.requestBodyPatchJson.isNotBlank() && form.requestBodyPatchJson.trim() != "{}") {
                        JsonSyntaxHighlightPreview(
                            title = stringResource(R.string.request_body_patch_preview),
                            jsonString = form.requestBodyPatchJson,
                            onEditClick = { LLMProviderEditUiIntent.ShowRequestBodyPatchDialog.emit() },
                        )
                    }

                    PanelSectionDivider()

                    LocalTokenEstimatorSelector(
                        selected = form.localTokenEstimatorType,
                        onSelect = { localTokenEstimatorType ->
                            LLMProviderEditUiIntent.SelectLocalTokenEstimator(
                                localTokenEstimatorType
                            ).emit()
                        },
                    )

                    if (showImageTokenEstimator) {
                        ImageQualityControl(
                            state = requestExtensionsState.imageQuality,
                            emit = emit
                        )
                        ImageTokenEstimatorSelector(
                            selected = form.imageTokenEstimatorType,
                            onSelect = { imageTokenEstimatorType ->
                                LLMProviderEditUiIntent.SelectImageTokenEstimator(
                                    imageTokenEstimatorType
                                ).emit()
                            },
                        )
                    }

                    TokenEstimateReserveSlider(
                        value = form.tokenEstimateReservePercent,
                        onChange = { value ->
                            LLMProviderEditUiIntent.ChangeTokenEstimateReservePercent(value).emit()
                        },
                    )

                    Text(
                        text = stringResource(R.string.prompt_post_processing_provider_title),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    EnumChipRow(
                        values = PromptPostProcessingMode.entries,
                        selected = form.promptPostProcessingMode,
                        label = { promptPostProcessingMode -> promptPostProcessingMode.name },
                        onSelect = { promptPostProcessingMode ->
                            LLMProviderEditUiIntent.SelectPostProcessingMode(
                                promptPostProcessingMode
                            ).emit()
                        },
                    )
                }
            }
        }
    }
}

/** 渲染模型配置独立的图片 Token 预估器选择项。 */
@Composable
private fun ImageTokenEstimatorSelector(
    selected: ImageTokenEstimatorType,
    onSelect: (ImageTokenEstimatorType) -> Unit,
) {
    val labels = mapOf(
        ImageTokenEstimatorType.Automatic to stringResource(R.string.local_token_estimator_automatic),
        ImageTokenEstimatorType.Generic to stringResource(R.string.image_estimator_generic),
        ImageTokenEstimatorType.OpenAiTile4o to stringResource(R.string.image_estimator_tile_4o),
        ImageTokenEstimatorType.OpenAiTile4oMini to stringResource(R.string.image_estimator_tile_mini),
        ImageTokenEstimatorType.OpenAiPatch41Mini to stringResource(R.string.image_estimator_patch_41),
        ImageTokenEstimatorType.OpenAiPatch54 to stringResource(R.string.image_estimator_patch_54),
        ImageTokenEstimatorType.ClaudeStandard to stringResource(R.string.image_estimator_claude_standard),
        ImageTokenEstimatorType.ClaudeHighResolution to stringResource(R.string.image_estimator_claude_high),
        ImageTokenEstimatorType.Gemini3 to stringResource(R.string.image_estimator_gemini),
        ImageTokenEstimatorType.OpenAiTile51 to stringResource(R.string.image_estimator_tile_51),
        ImageTokenEstimatorType.OpenAiTileReasoning to stringResource(R.string.image_estimator_tile_reasoning),
        ImageTokenEstimatorType.OpenAiPatch52 to stringResource(R.string.image_estimator_patch_52),
        ImageTokenEstimatorType.OpenAiPatch55 to stringResource(R.string.image_estimator_patch_55),
        ImageTokenEstimatorType.OpenAiPatch56 to stringResource(R.string.image_estimator_patch_56),
        ImageTokenEstimatorType.OpenAiPatch6 to stringResource(R.string.image_estimator_patch_6),
        ImageTokenEstimatorType.Gemini25 to stringResource(R.string.image_estimator_gemini_25),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.image_token_estimator),
            style = MaterialTheme.typography.titleSmall,
        )
        var expanded by remember { mutableStateOf(false) }
        Box {
            AppCard(
                onClick = { expanded = true },
                colors = CardDefaults.outlinedCardColors(),
                elevation = CardDefaults.outlinedCardElevation(),
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = labels[selected] ?: selected.name,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ArrowDropDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.heightIn(max = 280.dp),
            ) {
                ImageTokenEstimatorType.entries.forEach { type ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = labels[type] ?: type.name,
                                fontWeight = if (type == selected) FontWeight.Bold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = if (type == selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        } else null,
                        onClick = {
                            expanded = false
                            onSelect(type)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LocalTokenEstimatorSelector(
    selected: LocalTokenEstimatorType,
    onSelect: (LocalTokenEstimatorType) -> Unit,
) {
    // 文案在可组合上下文预先解析，通用 Chip 组件只接收普通字符串映射。
    val labels = mapOf(
        LocalTokenEstimatorType.Automatic to
            stringResource(R.string.local_token_estimator_automatic),
        LocalTokenEstimatorType.Cl100kBase to
            stringResource(R.string.local_token_estimator_cl100k),
        LocalTokenEstimatorType.O200kBase to
            stringResource(R.string.local_token_estimator_o200k),
    )
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.local_token_estimator),
            style = MaterialTheme.typography.titleSmall,
        )
        EnumChipRow(
            values = LocalTokenEstimatorType.entries,
            selected = selected,
            label = { localTokenEstimatorType -> labels.getValue(localTokenEstimatorType) },
            onSelect = onSelect,
        )
        Text(
            text = stringResource(R.string.local_token_estimator_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TokenEstimateReserveSlider(
    value: Int,
    onChange: (Int) -> Unit,
) {
    val percent = value.coerceIn(
        minimumValue = MIN_TOKEN_ESTIMATE_RESERVE_PERCENT,
        maximumValue = MAX_TOKEN_ESTIMATE_RESERVE_PERCENT,
    )
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.token_estimate_reserve),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                text = "$percent%",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        // 轨道跟随内容区底板，手柄保持清晰可拖动。
        Slider(
            colors = pageSliderColors(),
            value = percent.toFloat(),
            onValueChange = { float -> onChange(float.roundToInt()) },
            valueRange = MIN_TOKEN_ESTIMATE_RESERVE_PERCENT.toFloat()..
                MAX_TOKEN_ESTIMATE_RESERVE_PERCENT.toFloat(),
        )
        Text(
            text = stringResource(R.string.token_estimate_reserve_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TokenPresetField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    leadingPresetItem: (@Composable () -> Unit)? = null,
    supportingContent: (@Composable () -> Unit)? = null,
) {
    // 数值输入框、快捷预设与辅助反馈收纳在同一紧凑列中，确保字段归属清晰。
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FormTextField(
            label = label,
            value = value,
            modifier = Modifier.fillMaxWidth(),
            keyboardType = KeyboardType.Number,
            onChange = onChange,
        )
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leadingPresetItem != null) {
                item(key = "leading_preset_action") {
                    leadingPresetItem()
                }
            }
            items(items = TokenPreset.entries, key = { preset -> preset.name }) { preset ->
                FilterChip(
                    selected = value.toIntOrNull() == preset.value,
                    onClick = { onChange(preset.value.toString()) },
                    label = { Text(preset.displayName) },
                    shape = RoundedCornerShape(8.dp),
                )
            }
        }
        supportingContent?.invoke()
    }
}

@Composable
private fun ParameterSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun TestPanel(
    testState: LLMProviderEditTestState,
    localNetworkBannerState: LocalNetworkBannerState,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    // 只有可能由权限导致的网络失败需要并列展示局域网授权入口。
    val lanActionBanner = (localNetworkBannerState as? LocalNetworkBannerState.Visible).takeIf {
        testState is LLMProviderEditTestState.Failed && testState.isNetworkFailure
    }
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ModelTestStatus(
                testState = testState,
                showLocalNetworkHint = lanActionBanner != null,
                modifier = Modifier.weight(1f),
            )
            val isTesting = testState is LLMProviderEditTestState.Testing
            OutlinedButton(
                shape = RoundedCornerShape(10.dp),
                onClick = {
                    if (isTesting) {
                        LLMProviderEditUiIntent.CancelTest.emit()
                    } else {
                        LLMProviderEditUiIntent.TestClick.emit()
                    }
                },
            ) {
                Icon(
                    imageVector = if (isTesting) Icons.Rounded.Close else Icons.Rounded.PlayArrow,
                    contentDescription = stringResource(if (isTesting) R.string.cancel else R.string.test),
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(stringResource(if (isTesting) R.string.cancel else R.string.test))
            }
        }
        if (lanActionBanner != null) {
            LocalNetworkAccessBanner(
                bannerState = lanActionBanner,
                onClick = { LLMProviderEditUiIntent.AllowLocalNetwork().emit() },
                onOpenSettings = {
                    LLMProviderEditUiIntent.AllowLocalNetwork(openSettings = true).emit()
                },
            )
        }
    }
}

/** 依据模型试跑结果渲染图标与反馈文案。 */
@Composable
private fun ModelTestStatus(
    testState: LLMProviderEditTestState,
    showLocalNetworkHint: Boolean,
    modifier: Modifier = Modifier,
) {
    // 图标与底色共同区分成功和失败，测试进行中沿用默认主题。
    val testStatusIcon = when (testState) {
        is LLMProviderEditTestState.Failed -> Icons.Rounded.ErrorOutline
        is LLMProviderEditTestState.Success -> Icons.Rounded.CloudDone
        else -> Icons.Rounded.PlayArrow
    }
    val testStatusColor = when (testState) {
        is LLMProviderEditTestState.Failed -> MaterialTheme.colorScheme.error
        is LLMProviderEditTestState.Success -> AccentEmeraldColor
        else -> MaterialTheme.colorScheme.primary
    }
    val testStatusContainerColor = when (testState) {
        is LLMProviderEditTestState.Failed -> MaterialTheme.colorScheme.errorContainer.copy(
            alpha = 0.45f
        )

        is LLMProviderEditTestState.Success -> AccentEmeraldColor.copy(alpha = 0.15f)
        else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    }
    RpIconBubble(
        icon = testStatusIcon,
        contentColor = testStatusColor,
        containerColor = testStatusContainerColor,
    )
    Column(
        modifier = modifier.padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = stringResource(R.string.model_test),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        // 成功时显示模型返回的测试信息，失败提示保留本地化文案。
        val testStatusText = when (testState) {
            LLMProviderEditTestState.None -> stringResource(R.string.send_short_message)
            LLMProviderEditTestState.Testing -> stringResource(R.string.testing)
            is LLMProviderEditTestState.Success -> testState.message
                ?: stringResource(R.string.test_success)

            is LLMProviderEditTestState.Failed -> stringResource(
                id = if (showLocalNetworkHint) {
                    R.string.generation_error_network_lan_hint
                } else {
                    R.string.test_failed
                },
            )
        }
        val testStatusTextColor = when (testState) {
            is LLMProviderEditTestState.Failed -> MaterialTheme.colorScheme.error
            is LLMProviderEditTestState.Success -> AccentEmeraldColor
            else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f)
        }
        Text(
            text = testStatusText,
            style = MaterialTheme.typography.bodySmall,
            color = testStatusTextColor,
        )
    }
}

@Composable
private fun TopBarSaveButton(
    state: LLMProviderEditUiState.Normal,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    TextButton(
        enabled = state.loadState !is LLMProviderEditLoadState.Saving,
        onClick = { LLMProviderEditUiIntent.SaveClick.emit() },
    ) {
        if (state.loadState is LLMProviderEditLoadState.Saving) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
            )
            Spacer(modifier = Modifier.width(6.dp))
        } else {
            Icon(
                imageVector = Icons.Rounded.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        val saveButtonText = when {
            state.loadState is LLMProviderEditLoadState.Saving -> stringResource(R.string.saving)
            state.mode == LLMProviderEditMode.Create -> stringResource(R.string.create)
            else -> stringResource(R.string.save)
        }
        Text(text = saveButtonText)
    }
}

@Composable
private fun DialogSwitch(
    dialogState: LLMProviderEditDialogState,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    when (dialogState) {
        LLMProviderEditDialogState.None -> Unit
        LLMProviderEditDialogState.UnsavedChangesConfirm -> AppDangerDialog(
            onDismissRequest = { LLMProviderEditUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.unsaved_changes_title),
            message = stringResource(R.string.unsaved_changes_message),
            confirmText = stringResource(R.string.discard_changes),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { LLMProviderEditUiIntent.ConfirmDiscardChanges.emit() },
        )

        LLMProviderEditDialogState.ApiKeyEditor -> {
            var value by remember { mutableStateOf("") }
            AppInputDialog(
                onDismissRequest = { LLMProviderEditUiIntent.DismissDialog.emit() },
                title = stringResource(R.string.api_key_editor_title),
                subtitle = stringResource(R.string.credential_editor_privacy_note),
                value = value,
                onValueChange = { value = it },
                label = stringResource(R.string.api_key),
                password = true,
                confirmEnabled = value.isNotBlank(),
                onConfirm = { LLMProviderEditUiIntent.ConfirmApiKeyReplacement(value).emit() },
            )
        }

        is LLMProviderEditDialogState.CustomHeadersEditor -> {
            val editor = remember(dialogState.initialValue) {
                TextFieldState(
                    initialText = dialogState.initialValue,
                    initialSelection = TextRange.Zero
                )
            }
            AppCodeEditorDialog(
                onDismissRequest = { LLMProviderEditUiIntent.DismissDialog.emit() },
                title = stringResource(R.string.custom_headers_editor_title),
                subtitle = stringResource(R.string.credential_editor_privacy_note),
                state = editor,
                confirmEnabled = editor.text.isNotBlank(),
                onConfirm = {
                    LLMProviderEditUiIntent.ConfirmCustomHeadersReplacement(editor.text.toString())
                        .emit()
                },
            )
        }

        is LLMProviderEditDialogState.RequestBodyPatchEditor -> {
            val editor = remember(dialogState.initialValue) {
                TextFieldState(
                    initialText = dialogState.initialValue,
                    initialSelection = TextRange.Zero
                )
            }
            AppCodeEditorDialog(
                onDismissRequest = { LLMProviderEditUiIntent.DismissDialog.emit() },
                title = stringResource(R.string.request_body_patch_editor_title),
                state = editor,
                onConfirm = {
                    LLMProviderEditUiIntent.ConfirmRequestBodyPatch(editor.text.toString()).emit()
                },
            )
        }

        is LLMProviderEditDialogState.ModelPicker -> ModelPickerDialog(
            state = dialogState,
            emit = emit,
        )
    }
}

@Composable
private fun ModelPickerDialog(
    state: LLMProviderEditDialogState.ModelPicker,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    AppDialogScaffold(
        onDismissRequest = { LLMProviderEditUiIntent.DismissDialog.emit() },
        title = stringResource(R.string.choose_model),
        badgeIcon = Icons.Rounded.Search,
        badgeTone = DialogBadgeTone.Primary,
        confirmText = "",
        onConfirm = null,
        dismissText = stringResource(R.string.cancel),
        onDismiss = { LLMProviderEditUiIntent.DismissDialog.emit() },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = { text ->
                    LLMProviderEditUiIntent.ChangeModelSearch(text).emit()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = true),
                label = { Text(stringResource(R.string.search_models)) },
                leadingIcon = {
                    Icon(imageVector = Icons.Rounded.Search, contentDescription = null)
                },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
            )
            if (state.items.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_matching_models),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
            } else {
                RpLazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(
                        items = state.items,
                        key = { llmAvailableModel -> llmAvailableModel.id }) { model ->
                        ModelPickerItem(model, emit)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelPickerItem(
    model: LLMAvailableModel,
    emit: LLMProviderEditUiIntent.() -> Unit,
) {
    AppSurface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                onClick = {
                    LLMProviderEditUiIntent.SelectAvailableModel(model.id).emit()
                },
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = model.displayName,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (model.displayName != model.id) {
                Text(
                    text = model.id,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f),
                )
            }
            ModelMetadataPills(model)
        }
    }
}

/** 在模型选择列表项中以紧凑元信息胶囊展示上下文上限与最大输出额度。 */
@Composable
private fun ModelMetadataPills(model: LLMAvailableModel) {
    val metadata = listOfNotNull(
        model.contextLimit?.let { contextLimitText(it) },
        model.maxOutputTokens?.let { stringResource(R.string.model_max_output_tokens, it) },
    )
    if (metadata.isEmpty()) return
    Spacer(modifier = Modifier.height(4.dp))
    RpMetaRow(items = metadata)
}

@Composable
private fun FormTextField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    enabled: Boolean = true,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        modifier = modifier.generalContentBackground(
            shape = RoundedCornerShape(12.dp),
            hasLabel = true
        ),
        value = value,
        enabled = enabled,
        onValueChange = onChange,
        label = { Text(label) },
        minLines = minLines,
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        visualTransformation = visualTransformation,
        shape = RoundedCornerShape(12.dp),
    )
}

/** 在高级配置中提供有界高度的多行指令编辑区，长文本在输入框内部滚动。 */
@Composable
private fun ProviderSystemPromptField(value: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 标题与说明沿用页面的主题色和信息层级，强调该指令始终置顶。
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RpIconBubble(icon = Icons.Rounded.Psychology)
            Text(
                text = stringResource(R.string.provider_system_prompt),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            text = stringResource(R.string.provider_system_prompt_description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier
                .fillMaxWidth()
                .generalContentBackground(shape = RoundedCornerShape(12.dp), hasLabel = false),
            placeholder = { Text(stringResource(R.string.provider_system_prompt_placeholder)) },
            minLines = 4,
            maxLines = 8,
            shape = RoundedCornerShape(12.dp),
            textStyle = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Preview(name = "Model system prompt", showBackground = true, widthDp = 360)
@Composable
private fun ProviderSystemPromptFieldPreview() {
    AppTheme(dynamicColor = false) {
        AppSurface {
            Column(modifier = Modifier.padding(18.dp)) {
                ProviderSystemPromptField(
                    value = "Keep replies concise.\nUse plain language.",
                    onChange = {})
            }
        }
    }
}

/** 渲染可横向滚动的枚举选项，仅发布选择事件。 */
@Composable
internal fun <T> EnumChipRow(
    values: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(values) { value ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(label(value)) },
                shape = RoundedCornerShape(8.dp),
            )
        }
    }
}

@Composable
private fun JsonSyntaxHighlightPreview(
    title: String,
    jsonString: String,
    modifier: Modifier = Modifier,
    maxHeight: Dp = 180.dp,
    onEditClick: (() -> Unit)? = null,
) {
    if (jsonString.isBlank()) return

    val colors = rememberDefaultJsonSyntaxColors()
    val verticalScrollState = rememberScrollState()
    val annotatedText = remember(jsonString, colors) {
        buildAnnotatedString {
            append(jsonString)
            tokenizeJsonSyntax(jsonString).forEach { token ->
                val style = when (token.type) {
                    JsonSyntaxTokenType.Key -> SpanStyle(
                        color = colors.key,
                        fontWeight = FontWeight.SemiBold,
                    )

                    JsonSyntaxTokenType.String -> SpanStyle(color = colors.string)
                    JsonSyntaxTokenType.Number -> SpanStyle(color = colors.number)
                    JsonSyntaxTokenType.Literal -> SpanStyle(
                        color = colors.literal,
                        fontWeight = FontWeight.SemiBold,
                    )

                    JsonSyntaxTokenType.Punctuation -> SpanStyle(color = colors.punctuation)
                }
                addStyle(style = style, start = token.start, end = token.end)
            }
        }
    }

    AppSurface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onEditClick != null) {
                    Text(
                        text = stringResource(R.string.edit),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onEditClick)
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = maxHeight)
                    .draggableScrollIndicator(verticalScrollState)
                    .horizontalScroll(rememberScrollState())
                    .verticalScroll(verticalScrollState)
                    .padding(12.dp),
            ) {
                Text(
                    text = annotatedText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 18.sp,
                    ),
                )
            }
        }
    }
}

@Composable
private fun ModernRequestBodyPatchControl(
    requestBodyPatchJson: String,
    onEdit: () -> Unit,
    onResetToDefault: () -> Unit,
) {
    val hasCustomPatch = remember(requestBodyPatchJson) {
        val trimmed = requestBodyPatchJson.trim()
        trimmed.isNotBlank() && trimmed != "{}"
    }

    AppSurface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Code,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.request_body_patch_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = if (hasCustomPatch) {
                    stringResource(R.string.request_body_patch_status_custom)
                } else {
                    stringResource(R.string.request_body_patch_status_default)
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
            )
            Text(
                text = stringResource(R.string.request_body_patch_description),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onEdit,
                    shape = RoundedCornerShape(10.dp),
                ) {
                    Text(stringResource(R.string.edit))
                }
                if (hasCustomPatch) {
                    TextButton(onClick = onResetToDefault) {
                        Text(
                            text = stringResource(R.string.reset),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}

@Preview(name = "Parameter panel context states", widthDp = 390, showBackground = true)
@Composable
private fun ParameterPanelContextStatesPreview() {
    AppTheme(dynamicColor = false) {
        Column(
            modifier = Modifier
                .background(pageCanvasColor())
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ParameterPanel(
                form = LLMProviderEditForm(contextTokens = "32768"),
                contextLimitState = LLMProviderEditContextLimitState.Available(
                    LLMModelContextLimit(
                        tokens = 131072,
                        kind = LLMModelContextLimitKind.Runtime,
                    ),
                ),
                emit = {},
            )
            ParameterPanel(
                form = LLMProviderEditForm(contextTokens = "131072"),
                contextLimitState = LLMProviderEditContextLimitState.Available(
                    LLMModelContextLimit(
                        tokens = 131072,
                        kind = LLMModelContextLimitKind.Runtime,
                    ),
                ),
                emit = {},
            )
        }
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun LLMProviderEditLayoutPreview() {
    AppTheme(dynamicColor = false) {
        LLMProviderEditLayout(
            uiState = LLMProviderEditUiState.Normal(
                mode = LLMProviderEditMode.Create,
                form = LLMProviderEditForm(
                    name = "OpenRouter",
                    providerType = LLMProviderType.OpenRouter,
                    baseUrl = "https://openrouter.ai/api/v1",
                    model = "~anthropic/claude-sonnet-latest",
                    requestBodyPatchJson = "{\n  \"session_id\": \"\$rpclient.routing_session_id\",\n  \"reasoning\": {\n    \"effort\": \"low\"\n  }\n}",
                ),
                contextLimitState = LLMProviderEditContextLimitState.Available(
                    LLMModelContextLimit(
                        tokens = 200000,
                        kind = LLMModelContextLimitKind.Input,
                    ),
                ),
                requestExtensionsState = LLMProviderEditRequestExtensionsState(isOpenRouter = true),
            ),
            emit = {},
        )
    }
}
