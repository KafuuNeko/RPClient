package me.kafuuneko.rpclient.feature.summarysettings.presentation

import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode

/** 摘要设置页可接收的全部用户意图。 */
sealed class SummarySettingsUiIntent {
    data object Init : SummarySettingsUiIntent()

    data object Resume : SummarySettingsUiIntent()

    data object Back : SummarySettingsUiIntent()

    data class SelectTab(val tab: SummarySettingsTab) : SummarySettingsUiIntent()

    data class SelectProvider(val providerId: Long) : SummarySettingsUiIntent()

    data class ChangeWordsLimit(val value: String) : SummarySettingsUiIntent()

    data class ChangeResponseTokens(val value: String) : SummarySettingsUiIntent()

    data class ToggleAutoSummary(val enabled: Boolean) : SummarySettingsUiIntent()

    data class ToggleSummaryByContext(val enabled: Boolean) : SummarySettingsUiIntent()

    data class ChangeTriggerContextPercent(val value: Int) : SummarySettingsUiIntent()

    data class ChangeTriggerMessageCount(val value: String) : SummarySettingsUiIntent()

    data class SelectMode(val mode: SummaryMode) : SummarySettingsUiIntent()

    data class ChangeMaxMessagesPerRequest(val value: String) : SummarySettingsUiIntent()

    data class SelectInjectionPosition(
        val position: SummaryInjectionPosition,
    ) : SummarySettingsUiIntent()

    data class ChangeInjectionDepth(val value: String) : SummarySettingsUiIntent()

    data class SelectInjectionRole(val role: SummaryInjectionRole) : SummarySettingsUiIntent()
}
