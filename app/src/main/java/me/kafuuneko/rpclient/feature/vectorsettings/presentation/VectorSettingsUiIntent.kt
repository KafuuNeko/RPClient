package me.kafuuneko.rpclient.feature.vectorsettings.presentation

import me.kafuuneko.rpclient.feature.vectorsettings.model.VectorProviderPreset

/** 认证草稿只在编辑器和一次性提交动作中短暂存在。 */
sealed class VectorSettingsUiIntent {
    data class Init(val manage: Boolean) : VectorSettingsUiIntent()

    data object SwitchPage : VectorSettingsUiIntent()

    data class OpenEditor(val id: String? = null, val duplicate: Boolean = false) :
        VectorSettingsUiIntent()

    data class ApplyPreset(
        val preset: VectorProviderPreset,
        val defaultName: String,
    ) : VectorSettingsUiIntent()

    data object QueryModels : VectorSettingsUiIntent()

    data object CancelModelQuery : VectorSettingsUiIntent()

    data object ShowModelPicker : VectorSettingsUiIntent()

    data class ChangeModelSearch(val value: String) : VectorSettingsUiIntent()

    data class SelectAvailableModel(val modelId: String) : VectorSettingsUiIntent()

    data class SelectDefault(val id: String) : VectorSettingsUiIntent()

    data class Delete(val id: String) : VectorSettingsUiIntent()

    data object Back : VectorSettingsUiIntent()

    data class Edit(val field: VectorField, val value: String) : VectorSettingsUiIntent()

    data object EditCredentials : VectorSettingsUiIntent()

    class Bind(val key: String, val headers: String) : VectorSettingsUiIntent()

    data object Save : VectorSettingsUiIntent()

    data object ToggleAutoIndex : VectorSettingsUiIntent()

    data object Toggle : VectorSettingsUiIntent()

    data class ChangeBudgetPercent(val value: Int) : VectorSettingsUiIntent()

    data class ToggleBudgetOverflowAlert(val enabled: Boolean) : VectorSettingsUiIntent()

    data object ShowHelpDialog : VectorSettingsUiIntent()

    data class ShowNumericDialog(val parameter: VectorRecallParameter) : VectorSettingsUiIntent()

    data class ChangeNumericDraft(val value: String) : VectorSettingsUiIntent()

    data object ConfirmNumericDialog : VectorSettingsUiIntent()

    data object Reset : VectorSettingsUiIntent()

    data object Confirm : VectorSettingsUiIntent()

    data object Dismiss : VectorSettingsUiIntent()
}
