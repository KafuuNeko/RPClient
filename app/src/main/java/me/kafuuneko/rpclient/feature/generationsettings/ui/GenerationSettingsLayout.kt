package me.kafuuneko.rpclient.feature.generationsettings.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Numbers
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.generationsettings.model.GenerationParameter
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationParametersState
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationProviderSummary
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsDialogState
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsUiIntent
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsUiState
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.model.TokenPreset
import me.kafuuneko.rpclient.ui.dialog.NumericEditDialog
import me.kafuuneko.rpclient.ui.dialog.NumericEditQuickOption
import me.kafuuneko.rpclient.ui.dialog.SliderConfig
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentBlueColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.ProviderBrandBadge
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile
import me.kafuuneko.rpclient.ui.widgets.SettingsDetailScaffold
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground

/**
 * 生成参数设置页 Compose 主入口。
 *
 * @param uiState 当前页面状态树。
 * @param emit 将交互意图发送至 ViewModel。
 */
@Composable
fun GenerationSettingsLayout(
    uiState: GenerationSettingsUiState,
    emit: GenerationSettingsUiIntent.() -> Unit,
) {
    // 退出过渡保留最后一帧，避免再次响应系统返回。
    BackHandler(enabled = uiState is GenerationSettingsUiState.Normal) {
        GenerationSettingsUiIntent.Back.emit()
    }
    when (uiState) {
        GenerationSettingsUiState.None -> Unit
        is GenerationSettingsUiState.Finished -> GenerationSettingsLayout(
            uiState = uiState.previous,
            emit = {},
        )

        is GenerationSettingsUiState.Normal -> {
            SettingsDetailScaffold(
                title = stringResource(R.string.settings_generation_params_title),
                onBack = { GenerationSettingsUiIntent.Back.emit() },
            ) {
                item(key = "active_model_header") {
                    ActiveModelHeaderCard(
                        provider = uiState.provider,
                        emit = emit,
                    )
                }
                item(key = "generation_parameters") {
                    GenerationParameterCard(
                        state = uiState.parameters,
                        emit = emit,
                    )
                }
                item(key = "prompt_post_processing") {
                    RpSettingsGroup {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            PromptPostProcessingModeDropdown(
                                selectedMode = uiState.postProcessingMode,
                                onSelect = { mode ->
                                    GenerationSettingsUiIntent.SelectPostProcessingMode(mode).emit()
                                },
                            )
                        }
                    }
                }
            }
            DialogSwitch(
                dialogState = uiState.dialogState,
                emit = emit,
            )
        }
    }
}

/** 顶部当前模型摘要卡，明确提示页面内参数与后处理均绑定于该模型。 */
@Composable
private fun ActiveModelHeaderCard(
    provider: GenerationProviderSummary,
    emit: GenerationSettingsUiIntent.() -> Unit,
) {
    // 展示品牌徽章、配置名与模型标识，并提供直达完整模型编辑页入口。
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
                onClick = { GenerationSettingsUiIntent.OpenProviderEdit.emit() },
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
    state: GenerationParametersState,
    emit: GenerationSettingsUiIntent.() -> Unit,
) {
    // 采样参数按协议能力动态展示，最大输出与上下文预算对所有协议可见。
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
                onClick = { GenerationSettingsUiIntent.OpenProviderEdit.emit() },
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
        if (state.supportsSampling) {
            RpSettingsValueTile(
                icon = Icons.Rounded.Thermostat,
                iconColor = AccentAmberColor,
                iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
                title = stringResource(R.string.temperature),
                value = state.temperature.toString(),
                onClick = {
                    GenerationSettingsUiIntent.ShowParameterDialog(GenerationParameter.Temperature)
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
                    GenerationSettingsUiIntent.ShowParameterDialog(GenerationParameter.TopP).emit()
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
                GenerationSettingsUiIntent.ShowParameterDialog(GenerationParameter.MaxTokens).emit()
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
                GenerationSettingsUiIntent.ShowParameterDialog(GenerationParameter.ContextTokens)
                    .emit()
            },
        )
    }
}

/** 使用下拉菜单选择当前模型的请求后处理模式，并展示所选模式的说明。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptPostProcessingModeDropdown(
    selectedMode: PromptPostProcessingMode,
    onSelect: (PromptPostProcessingMode) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    // 菜单仅维护展开瞬态，配置更新仍通过 Intent 交由 ViewModel 落库。
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = it },
        modifier = Modifier.fillMaxWidth(),
    ) {
        PageOutlinedTextField(
            value = stringResource(selectedMode.titleRes()),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(stringResource(R.string.prompt_behavior_section)) },
            supportingText = {
                Text(text = stringResource(selectedMode.descriptionRes()))
            },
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
private fun DialogSwitch(
    dialogState: GenerationSettingsDialogState,
    emit: GenerationSettingsUiIntent.() -> Unit,
) {
    // 滑块范围和快捷选项都由正在编辑的参数决定。
    when (dialogState) {
        GenerationSettingsDialogState.None -> Unit
        is GenerationSettingsDialogState.EditParameter -> NumericEditDialog(
            title = stringResource(dialogState.parameter.titleRes()),
            subtitle = stringResource(dialogState.parameter.subtitleRes()),
            value = dialogState.draftValue,
            decimalInput = dialogState.parameter.isDecimalInput(),
            sliderConfig = dialogState.parameter.sliderConfig(),
            quickOptions = dialogState.parameter.quickOptions(),
            onValueChange = { GenerationSettingsUiIntent.ChangeParameterDraft(it).emit() },
            onConfirm = { GenerationSettingsUiIntent.ConfirmParameter.emit() },
            onDismiss = { GenerationSettingsUiIntent.DismissDialog.emit() },
        )
    }
}

@StringRes
private fun GenerationParameter.titleRes(): Int = when (this) {
    GenerationParameter.Temperature -> R.string.temperature
    GenerationParameter.TopP -> R.string.top_p
    GenerationParameter.MaxTokens -> R.string.max_tokens
    GenerationParameter.ContextTokens -> R.string.context
}

@StringRes
private fun GenerationParameter.subtitleRes(): Int = when (this) {
    GenerationParameter.Temperature -> R.string.parameter_temperature_desc
    GenerationParameter.TopP -> R.string.parameter_top_p_desc
    GenerationParameter.MaxTokens -> R.string.parameter_max_tokens_desc
    GenerationParameter.ContextTokens -> R.string.parameter_context_tokens_desc
}

private fun GenerationParameter.isDecimalInput(): Boolean = when (this) {
    GenerationParameter.Temperature, GenerationParameter.TopP -> true
    GenerationParameter.MaxTokens, GenerationParameter.ContextTokens -> false
}

@Composable
private fun GenerationParameter.sliderConfig(): SliderConfig? = when (this) {
    // 只有取值区间适合连续调整的参数才提供滑块。
    GenerationParameter.Temperature -> SliderConfig(
        range = 0.00f..2.00f,
        step = 0.05f,
        minLabel = stringResource(R.string.parameter_temp_min_label),
        maxLabel = stringResource(R.string.parameter_temp_max_label),
    )

    GenerationParameter.TopP -> SliderConfig(
        range = 0.00f..1.00f,
        step = 0.05f,
        minLabel = stringResource(R.string.parameter_topp_min_label),
        maxLabel = stringResource(R.string.parameter_topp_max_label),
    )

    GenerationParameter.MaxTokens, GenerationParameter.ContextTokens -> null
}

@Composable
private fun GenerationParameter.quickOptions(): List<NumericEditQuickOption> = when (this) {
    // 快捷值只填入编辑草稿，是否提交仍由用户确认。
    GenerationParameter.Temperature -> listOf(
        NumericEditQuickOption(stringResource(R.string.parameter_preset_precise), "0.20"),
        NumericEditQuickOption(stringResource(R.string.parameter_preset_balanced), "0.70"),
        NumericEditQuickOption(stringResource(R.string.parameter_preset_creative), "1.20"),
    )

    GenerationParameter.TopP -> listOf(
        NumericEditQuickOption(stringResource(R.string.parameter_preset_topp_focused), "0.50"),
        NumericEditQuickOption(stringResource(R.string.parameter_preset_topp_balanced), "0.80"),
        NumericEditQuickOption(stringResource(R.string.parameter_preset_topp_rich), "0.95"),
        NumericEditQuickOption(stringResource(R.string.parameter_preset_topp_full), "1.00"),
    )

    GenerationParameter.MaxTokens, GenerationParameter.ContextTokens -> {
        TokenPreset.entries.map { preset ->
            NumericEditQuickOption(
                label = preset.displayName,
                value = preset.value.toString(),
            )
        }
    }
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

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun GenerationSettingsLayoutPreview() {
    // 用同一模型的完整参数检查长文案与数值能否同时显示。
    AppTheme(dynamicColor = false) {
        GenerationSettingsLayout(
            uiState = GenerationSettingsUiState.Normal(
                provider = GenerationProviderSummary(
                    id = 1L,
                    name = "Gemini Neon",
                    providerType = LLMProviderType.Gemini,
                    model = "gemini-4-neon",
                    isEnabled = true,
                ),
                parameters = GenerationParametersState(
                    temperature = 0.8f,
                    topP = 1.0f,
                    maxTokens = 8000,
                    contextTokens = 64000,
                ),
                postProcessingMode = PromptPostProcessingMode.Strict,
            ),
            emit = {},
        )
    }
}
