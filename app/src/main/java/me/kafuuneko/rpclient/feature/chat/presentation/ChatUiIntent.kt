package me.kafuuneko.rpclient.feature.chat.presentation

import android.net.Uri
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.libs.media.MessageImageAction

/** 单聊页面可接收的全部用户意图和生命周期事件。 */
sealed class ChatUiIntent {
    data object OpenRegexGroups : ChatUiIntent()
    data class AgentAction(val action: AgentUiAction) : ChatUiIntent()

    data object OpenMemory : ChatUiIntent()

    data class ToggleInheritCharacterMemory(val enabled: Boolean) : ChatUiIntent()

    data class ToggleAutoRecallMemory(val enabled: Boolean) : ChatUiIntent()

    data class SelectPersona(val id: Long) : ChatUiIntent()

    /** 从摘要额度提示前往全局设置。 */
    data object OpenSummarySettings : ChatUiIntent()

    /** 关闭会话中回复前摘要的预算提示。 */
    data object DismissSummaryBudgetNotice : ChatUiIntent()

    /** 从生成失败弹窗重试当前生成任务。 */
    data object RetryGeneration : ChatUiIntent()

    data class ImageAction(val action: MessageImageAction) : ChatUiIntent()

    data class Init(val sessionId: String?, val searchMessageId: Long? = null) : ChatUiIntent()

    data object Resume : ChatUiIntent()

    data object LoadOlderMessages : ChatUiIntent()

    data object LoadNewerMessages : ChatUiIntent()

    data object ReturnToLatest : ChatUiIntent()

    /** 列表已经到达真实末尾，携带尾消息 ID 防止过期滚动事件误清除定位。 */
    data class ReachLatestMessage(val messageId: String) : ChatUiIntent()

    data object Back : ChatUiIntent()

    data object SendMessage : ChatUiIntent()

    data object StopGeneration : ChatUiIntent()

    data object RegenerateLast : ChatUiIntent()

    data object ContinueLast : ChatUiIntent()

    data object ImpersonateUser : ChatUiIntent()

    data object ToggleWritingReasoning : ChatUiIntent()

    data class RegenerateFromMessage(val messageId: String) : ChatUiIntent()

    data class BranchFromMessage(val messageId: String) : ChatUiIntent()

    data object ShowSessionLoreDialog : ChatUiIntent()

    data object OpenWorldBookManager : ChatUiIntent()

    data class ChangeSessionLorebookDialogQuery(val value: String) : ChatUiIntent()

    data class ToggleSessionLorebookDialogSelectedOnly(val selectedOnly: Boolean) : ChatUiIntent()

    data class ToggleSessionLorebookDialogEntry(val entryId: Long) : ChatUiIntent()

    data class ToggleSessionLorebookDialogGroup(val lorebookId: Long) : ChatUiIntent()

    data object ConfirmSessionLorebookSelection : ChatUiIntent()

    data object ShowAddLorebooksDialog : ChatUiIntent()

    data class ChangeAddLorebooksQuery(val value: String) : ChatUiIntent()

    data class ToggleAddLorebooksSelectedOnly(val selectedOnly: Boolean) : ChatUiIntent()

    data class ToggleAddLorebooksGroup(val lorebookId: Long) : ChatUiIntent()

    data class ToggleAddLorebooksEntry(val entryId: Long) : ChatUiIntent()

    data object ConfirmAddLorebooks : ChatUiIntent()

    data object OpenCharacterEditor : ChatUiIntent()

    data class ChangeInputDraft(val value: String) : ChatUiIntent()

    data class ToggleSessionLoreEntry(val entryId: Long) : ChatUiIntent()

    data class ToggleSessionLorebook(val lorebookId: Long) : ChatUiIntent()

    data object OpenChatSettings : ChatUiIntent()

    data object OpenPromptInspector : ChatUiIntent()

    data class CopyPromptItem(val text: String) : ChatUiIntent()

    data object CloseChatSettings : ChatUiIntent()

    data object ExportChatClick : ChatUiIntent()

    data class ExportChatResult(val uri: Uri) : ChatUiIntent()

    data object SummarizeNow : ChatUiIntent()

    data object RestorePreviousSummary : ChatUiIntent()

    data class ToggleAutoSummaryPaused(val paused: Boolean) : ChatUiIntent()

    data class ToggleIncludeCharacterExamples(val enabled: Boolean) : ChatUiIntent()

    /** 接受或拒绝本次摘要的输出预算翻倍建议。 */
    data class ResolveSummaryBudgetIncrease(val accepted: Boolean) : ChatUiIntent()

    data object CancelSummary : ChatUiIntent()

    data object DeleteSessionClick : ChatUiIntent()

    data object ConfirmDeleteSession : ChatUiIntent()

    data object DismissDialog : ChatUiIntent()

    data class ChangeTitle(val value: String) : ChatUiIntent()

    data class ChangeSummary(val value: String) : ChatUiIntent()

    data class ChangeUserNote(val value: String) : ChatUiIntent()

    data class ChangeUserName(val value: String) : ChatUiIntent()

    data class ChangeUserDescription(val value: String) : ChatUiIntent()

    data class ChangeCreatorNotes(val value: String) : ChatUiIntent()

    data object SaveSettings : ChatUiIntent()

    data object DiscardSettingsChanges : ChatUiIntent()

    data class CopyMessage(val messageId: String) : ChatUiIntent()

    /** 复制消息中单个 Markdown 代码块的纯文本内容。 */
    data class CopyCodeBlock(val content: String) : ChatUiIntent()

    /** 点击 Markdown 正文中的网页链接。 */
    data class OpenMarkdownLink(val url: String) : ChatUiIntent()

    data class StartEditMessage(val messageId: String) : ChatUiIntent()

    data class ChangeEditingMessageDraft(val value: String) : ChatUiIntent()

    data object SaveEditingMessage : ChatUiIntent()

    data object CancelEditingMessage : ChatUiIntent()

    data class ToggleThinkBlock(val blockId: String) : ChatUiIntent()

    data class DeleteMessageClick(val messageId: String) : ChatUiIntent()

    data class ConfirmDeleteMessage(val messageId: String) : ChatUiIntent()

    data object OpenProviderSettings : ChatUiIntent()

    /** 同步 Android 17 局域网访问权限的实时状态与说明弹窗标记。 */
    data class LocalNetworkPermissionChanged(
        val showRationale: Boolean,
    ) : ChatUiIntent()

    /** 用户点击单聊顶部局域网授权横幅。 */
    data class AllowLocalNetwork(val openSettings: Boolean = false) : ChatUiIntent()
}
