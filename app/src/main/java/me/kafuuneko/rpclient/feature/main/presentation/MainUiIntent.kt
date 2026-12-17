package me.kafuuneko.rpclient.feature.main.presentation

import android.net.Uri
import me.kafuuneko.rpclient.feature.main.model.ImageSendField
import me.kafuuneko.rpclient.feature.main.model.MainGenerationParameter
import me.kafuuneko.rpclient.feature.main.model.MainHomeContentTab
import me.kafuuneko.rpclient.feature.main.model.MainHomeItemSelection
import me.kafuuneko.rpclient.feature.main.model.Route
import me.kafuuneko.rpclient.model.HomeRecentMode
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.model.AppThemeMode

/** 首页及全局设置页可接收的全部用户意图。 */
sealed class MainUiIntent {
    data object ShowDeletePersona : MainUiIntent()
    data object ConfirmDeletePersona : MainUiIntent()
    data object ShowCreatePersona : MainUiIntent()
    data class ChangePersonaDraft(val value: String) : MainUiIntent()
    data object ConfirmCreatePersona : MainUiIntent()
    data class SelectImportPersona(val id: Long) : MainUiIntent()
    data class SelectPersona(val id: Long) : MainUiIntent()

    data class SelectImpersonationOutput(val output: ImpersonationOutput) : MainUiIntent()

    data class Init(val route: Route = Route.Main) : MainUiIntent()

    data object Resume : MainUiIntent()

    data object Back : MainUiIntent()

    data class SelectImageSendMode(val mode: ImageSendMode) : MainUiIntent()

    data class ChangeImageSendLimit(val field: ImageSendField, val value: String) : MainUiIntent()

    data object SaveImageSendLimits : MainUiIntent()

    data class SelectPage(val page: MainPage) : MainUiIntent()

    data class OpenSettingsSubPage(val destination: MainSettingsDestination) : MainUiIntent()

    data object ShowProviderPickerDialog : MainUiIntent()

    data object ShowImpersonationOutputDialog : MainUiIntent()

    data class SelectThemeMode(val themeMode: AppThemeMode) : MainUiIntent()

    data class SelectHomeContentTab(val tab: MainHomeContentTab) : MainUiIntent()

    data class SelectRecentMode(val mode: HomeRecentMode) : MainUiIntent()

    data class VisibleRecentAvatarsChanged(val avatarUuids: Set<String>, val sizePx: Int) :
        MainUiIntent()

    data class OpenCharacterContent(val characterId: Long) : MainUiIntent()

    data class OpenChat(val sessionId: String) : MainUiIntent()

    data object OpenContentSearch : MainUiIntent()

    data class ToggleSearchAcceleration(val enabled: Boolean) : MainUiIntent()

    data object ConfirmEnableSearchIndex : MainUiIntent()

    data object ConfirmDisableSearchIndex : MainUiIntent()

    data object CancelSearchIndexBuild : MainUiIntent()

    data object RetrySearchIndexCleanup : MainUiIntent()

    data object OpenCreateChat : MainUiIntent()

    data class OpenGroupChat(val sessionId: String) : MainUiIntent()

    data object OpenCreateGroupChat : MainUiIntent()

    data class OpenStory(val storyId: Long) : MainUiIntent()

    data object OpenCreateStory : MainUiIntent()

    data class ShowRenameItemDialog(val item: MainHomeItemSelection) : MainUiIntent()

    data class ChangeItemTitleDraft(val value: String) : MainUiIntent()

    data object ConfirmItemRename : MainUiIntent()

    data object OpenCharacterManager : MainUiIntent()

    data object OpenWorldBookManager : MainUiIntent()

    data object OpenVectorManager : MainUiIntent()

    data object OpenWorldBookSettings : MainUiIntent()

    data object OpenProviderManager : MainUiIntent()

    data object OpenSelectedProviderEdit : MainUiIntent()

    data class ShowGenerationParameterDialog(
        val parameter: MainGenerationParameter
    ) : MainUiIntent()

    data class ChangeGenerationParameterDraft(val value: String) : MainUiIntent()

    data object ConfirmGenerationParameter : MainUiIntent()

    data object PickUserAvatarClick : MainUiIntent()

    data class UserAvatarCropped(val personaId: Long, val fileUuid: String) : MainUiIntent()

    data object ClearUserAvatar : MainUiIntent()

    data object ImportChatClick : MainUiIntent()

    data class ImportChatResult(val uri: Uri) : MainUiIntent()

    data class ChangeImportCharacterQuery(val value: String) : MainUiIntent()

    data class SelectImportCharacter(val characterId: Long) : MainUiIntent()

    data object ChooseChatImageDirectory : MainUiIntent()

    data class ChatImageDirectoryResult(val uri: Uri?) : MainUiIntent()

    data object ConfirmImportChat : MainUiIntent()

    data class ChangeUserName(val personaId: Long, val value: String) : MainUiIntent()

    data class ChangeUserDescription(val personaId: Long, val value: String) : MainUiIntent()

    data object ShowUserDescriptionEditor : MainUiIntent()

    data class ChangeUserDescriptionEditorDraft(val value: String) : MainUiIntent()

    data object ConfirmUserDescriptionEditor : MainUiIntent()

    data class SelectProvider(val providerId: Long) : MainUiIntent()

    data class ToggleStreamEnabled(val enabled: Boolean) : MainUiIntent()

    data class ToggleDefaultAgentEnabled(val enabled: Boolean) : MainUiIntent()

    data class SelectPostProcessingMode(val mode: PromptPostProcessingMode) : MainUiIntent()

    data class SelectExampleDialogueBehavior(
        val behavior: ExampleDialogueBehavior
    ) : MainUiIntent()

    data class ToggleIncludeThinkInContext(val enabled: Boolean) : MainUiIntent()

    data class ChangeMaxPromptHistoryMessages(val value: String) : MainUiIntent()

    data class ToggleContextTrimmingAlert(val enabled: Boolean) : MainUiIntent()

    data class ToggleDebugModeEnabled(val enabled: Boolean) : MainUiIntent()

    data class ToggleDebugLogAutoPruneEnabled(val enabled: Boolean) : MainUiIntent()

    data class ToggleAutoSummaryEnabled(val enabled: Boolean) : MainUiIntent()

    data class SelectSummaryMode(val mode: SummaryMode) : MainUiIntent()

    data class SelectSummaryProvider(val providerId: Long) : MainUiIntent()

    data class ChangeSummaryTriggerMessageCount(val value: String) : MainUiIntent()

    data class ToggleSummaryByContext(val enabled: Boolean) : MainUiIntent()

    data class ChangeSummaryTriggerContextPercent(val value: Int) : MainUiIntent()

    data class ChangeSummaryWordsLimit(val value: String) : MainUiIntent()

    data class ChangeSummaryMaxMessagesPerRequest(val value: String) : MainUiIntent()

    data class ChangeSummaryResponseTokens(val value: String) : MainUiIntent()

    data class SelectSummarySettingsTab(
        val tab: MainSummarySettingsTab
    ) : MainUiIntent()

    data class SelectSummaryInjectionPosition(
        val position: SummaryInjectionPosition
    ) : MainUiIntent()

    data class ChangeSummaryInjectionDepth(val value: String) : MainUiIntent()

    data class SelectSummaryInjectionRole(
        val role: SummaryInjectionRole
    ) : MainUiIntent()

    data object OpenMemoryCenter : MainUiIntent()

    data object OpenPromptPreset : MainUiIntent()
    data object OpenAgentPolicies : MainUiIntent()

    data object OpenToolSettings : MainUiIntent()

    data object OpenMcpSettings : MainUiIntent()

    data object OpenRegexScripts : MainUiIntent()

    data object OpenRequestLogs : MainUiIntent()

    data object OpenTokenUsage : MainUiIntent()

    data object OpenAppearance : MainUiIntent()

    data object OpenBackupRestore : MainUiIntent()

    data class ToggleStoryMarkdownRendering(val enabled: Boolean) : MainUiIntent()

    data class ToggleSeparateThinkWhenEditing(val enabled: Boolean) : MainUiIntent()

    data object OpenAbout : MainUiIntent()

    data class EnterMultiSelect(val item: MainHomeItemSelection) : MainUiIntent()

    data class ToggleItemSelection(val item: MainHomeItemSelection) : MainUiIntent()

    data class ToggleSessionGroup(val characterId: String) : MainUiIntent()

    data object ExitMultiSelect : MainUiIntent()

    data object ShowDeleteSelectedDialog : MainUiIntent()

    data object ConfirmDeleteSelected : MainUiIntent()

    data object OpenPrivacyNoticeDiscord : MainUiIntent()

    data object OpenPrivacyNoticeRepository : MainUiIntent()

    data object DismissDialog : MainUiIntent()
}
