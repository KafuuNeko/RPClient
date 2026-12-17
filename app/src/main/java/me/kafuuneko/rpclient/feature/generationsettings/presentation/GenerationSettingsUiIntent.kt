package me.kafuuneko.rpclient.feature.generationsettings.presentation

import me.kafuuneko.rpclient.feature.generationsettings.model.GenerationParameter
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode

/** 生成参数设置页可接收的全部用户意图。 */
sealed class GenerationSettingsUiIntent {
    data object Init : GenerationSettingsUiIntent()

    data object Resume : GenerationSettingsUiIntent()

    data object Back : GenerationSettingsUiIntent()

    data object OpenProviderEdit : GenerationSettingsUiIntent()

    data class ShowParameterDialog(val parameter: GenerationParameter) :
        GenerationSettingsUiIntent()

    data class ChangeParameterDraft(val value: String) : GenerationSettingsUiIntent()

    data object ConfirmParameter : GenerationSettingsUiIntent()

    data class SelectPostProcessingMode(
        val mode: PromptPostProcessingMode,
    ) : GenerationSettingsUiIntent()

    data object DismissDialog : GenerationSettingsUiIntent()
}
