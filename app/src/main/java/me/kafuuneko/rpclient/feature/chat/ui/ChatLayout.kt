package me.kafuuneko.rpclient.feature.chat.ui

import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Save
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.chat.model.ChatCharacterItem
import me.kafuuneko.rpclient.feature.chat.model.ChatLorebookEntryItem
import me.kafuuneko.rpclient.feature.chat.model.ChatLorebookGroupItem
import me.kafuuneko.rpclient.feature.chat.model.ChatMessageUiModel
import me.kafuuneko.rpclient.feature.chat.model.ChatSessionItem
import me.kafuuneko.rpclient.feature.chat.model.MessageRole
import me.kafuuneko.rpclient.feature.chat.presentation.ChatConversationState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatDialogState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatLorebookState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatPage
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiIntent
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiState
import me.kafuuneko.rpclient.libs.appearance.RenderedPageBackground
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.model.MessageContentPart
import me.kafuuneko.rpclient.model.WorldBookStrategy
import me.kafuuneko.rpclient.ui.dialog.AddSessionLorebooksDialog
import me.kafuuneko.rpclient.ui.dialog.AppActionItem
import me.kafuuneko.rpclient.ui.dialog.AppActionListDialog
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.dialog.LoadingDialog
import me.kafuuneko.rpclient.ui.dialog.PromptInspectorDialog
import me.kafuuneko.rpclient.ui.dialog.SessionLorebookDialog
import me.kafuuneko.rpclient.ui.dialog.SessionLorebookDialogEntry
import me.kafuuneko.rpclient.ui.dialog.SessionLorebookDialogGroup
import me.kafuuneko.rpclient.ui.dialog.SummaryBudgetIncreaseDialog
import me.kafuuneko.rpclient.ui.dialog.SummaryOutputBudgetDialog
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.theme.DefaultCharacterAccentColor
import me.kafuuneko.rpclient.ui.widgets.AppLoadingPage
import me.kafuuneko.rpclient.ui.widgets.PageBackdrop

/**
 * 单角色聊天页 Compose 入口，根据状态渲染加载、会话和设置页面。
 *
 * @param uiState 当前页面状态。
 * @param background 当前会话的页面背景。
 * @param emit 页面交互意图的接收入口。
 */
@Composable
fun ChatLayout(
    uiState: ChatUiState,
    background: RenderedPageBackground? = null,
    emit: ChatUiIntent.() -> Unit,
) {
    BackHandler(
        enabled = uiState is ChatUiState.Loading || uiState is ChatUiState.Normal,
        onBack = { ChatUiIntent.Back.emit() },
    )
    // 首次加载使用独立页面，业务弹窗仅在会话就绪后分发。
    when (uiState) {
        ChatUiState.None, ChatUiState.Loading -> AppLoadingPage(
            title = stringResource(R.string.session),
            background = background,
            onBack = { ChatUiIntent.Back.emit() },
        )

        is ChatUiState.Finished -> ChatLayout(
            uiState = uiState.previous,
            background = background,
            emit = {})

        is ChatUiState.Normal -> {
            // 页面切换只卸载视图，保留会话和设置各自的列表位置。
            val pageStateHolder = rememberSaveableStateHolder()
            // 设置子页沿用会话背景，公共表面按该页内容区参数装饰。
            PageBackdrop(
                background = background,
                useContainerAppearance = uiState.page == ChatPage.Settings
            ) {
                pageStateHolder.SaveableStateProvider("${uiState.session.id}:${uiState.page.name}") {
                    when (uiState.page) {
                        ChatPage.Conversation -> ChatNormalPage(uiState, emit)
                        ChatPage.Settings -> ChatSettingsPage(
                            agentState = uiState.agentState,
                            state = uiState.settingsState,
                            lorebookState = uiState.lorebookState,
                            loadState = uiState.loadState,
                            showCharacterExamplesSwitch = uiState.showCharacterExamplesSwitch,
                            emit = emit,
                        )
                    }
                }
            }
            DialogSwitch(uiState, emit)
        }
    }
}

@Composable
private fun DialogSwitch(
    state: ChatUiState.Normal,
    emit: ChatUiIntent.() -> Unit,
) {
    // 互斥弹窗共用当前页面状态，世界书管理读取同一份候选分组。
    when (val dialogState = state.dialogState) {
        ChatDialogState.None -> Unit

        is ChatDialogState.WritingFailure -> AppConfirmDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.impersonation_failed),
            message = dialogState.message,
            confirmText = stringResource(R.string.close),
            dismissText = null,
            onConfirm = { ChatUiIntent.DismissDialog.emit() },
            properties = DialogProperties(dismissOnClickOutside = false),
        )

        is ChatDialogState.SessionLorebook -> ChatSessionLorebookDialog(
            groups = state.lorebookState.groups,
            dialogState = dialogState,
            emit = emit,
        )

        is ChatDialogState.AddLorebooks -> ChatAddLorebooksDialog(
            dialogState = dialogState,
            emit = emit,
        )

        is ChatDialogState.ConfirmSummaryBudgetIncrease -> SummaryBudgetIncreaseDialog(
            proposedTokens = dialogState.proposedTokens,
            onDecision = { ChatUiIntent.ResolveSummaryBudgetIncrease(it).emit() },
        )

        is ChatDialogState.SummaryOutputBudgetTooHigh -> SummaryOutputBudgetDialog(
            responseTokens = dialogState.responseTokens,
            contextTokens = dialogState.contextTokens,
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            onOpenSettings = { ChatUiIntent.OpenSummarySettings.emit() },
        )

        ChatDialogState.SummaryTokenLimit -> AppConfirmDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.summary_token_limit_title),
            message = stringResource(
                R.string.summary_token_limit_message,
                stringResource(R.string.summary_memory),
                stringResource(R.string.general_summary_memory),
                stringResource(R.string.summary_response_tokens),
            ),
            confirmText = stringResource(R.string.summary_go_to_settings),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { ChatUiIntent.OpenSummarySettings.emit() },
        )

        is ChatDialogState.GenerationFailure -> AppConfirmDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = dialogState.title,
            message = dialogState.message,
            badgeIcon = Icons.Rounded.ErrorOutline,
            badgeTone = DialogBadgeTone.Danger,
            confirmText = stringResource(if (dialogState.canRetry) R.string.retry else R.string.close),
            dismissText = if (dialogState.canRetry) stringResource(R.string.cancel) else null,
            neutralText = if (dialogState.showModelSettings) {
                stringResource(R.string.go_to_model_settings)
            } else {
                null
            },
            onConfirm = {
                if (dialogState.canRetry) {
                    ChatUiIntent.RetryGeneration.emit()
                } else {
                    ChatUiIntent.DismissDialog.emit()
                }
            },
            onNeutral = if (dialogState.showModelSettings) {
                { ChatUiIntent.OpenProviderSettings.emit() }
            } else {
                null
            },
            properties = DialogProperties(dismissOnClickOutside = false),
        )

        is ChatDialogState.ModelSettingsGuide -> AppConfirmDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = dialogState.title,
            message = dialogState.message,
            badgeIcon = Icons.Rounded.ErrorOutline,
            badgeTone = DialogBadgeTone.Danger,
            confirmText = stringResource(R.string.go_to_model_settings),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { ChatUiIntent.OpenProviderSettings.emit() },
            properties = DialogProperties(dismissOnClickOutside = false),
        )

        ChatDialogState.Exporting -> LoadingDialog(
            title = stringResource(R.string.exporting_chat),
            description = stringResource(R.string.export_chat_desc),
        )

        ChatDialogState.Saving -> LoadingDialog(
            title = stringResource(R.string.saving),
            description = stringResource(R.string.chat_settings),
        )

        ChatDialogState.UnsavedSettingsChanges -> AppActionListDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.chat_save_settings_title),
            subtitle = stringResource(R.string.chat_save_settings_message),
            badgeIcon = Icons.Rounded.Save,
            dismissText = stringResource(R.string.cancel),
            actions = listOf(
                AppActionItem(
                    icon = Icons.Rounded.Save,
                    title = stringResource(R.string.save),
                    onClick = { ChatUiIntent.SaveSettings.emit() },
                ),
                AppActionItem(
                    icon = Icons.Rounded.DeleteOutline,
                    title = stringResource(R.string.discard_changes),
                    isDestructive = true,
                    onClick = { ChatUiIntent.DiscardSettingsChanges.emit() },
                ),
            ),
        )

        ChatDialogState.Summarizing -> LoadingDialog(
            title = stringResource(R.string.updating_summary),
            description = stringResource(R.string.summarize_now_desc),
            onCancel = { ChatUiIntent.CancelSummary.emit() },
        )

        is ChatDialogState.PromptInspector -> PromptInspectorDialog(
            inspection = dialogState.inspection,
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            onCopyRequest = { ChatUiIntent.CopyPromptItem(it).emit() },
            onPreviewImages = { ids, index ->
                ChatUiIntent.ImageAction(MessageImageAction.Preview(ids, index))
                    .emit()
            },
        )

        is ChatDialogState.DeleteSessionConfirm -> AppDangerDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_chat_title),
            message = stringResource(R.string.delete_chat_message, dialogState.sessionTitle),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { ChatUiIntent.ConfirmDeleteSession.emit() },
        )

        is ChatDialogState.DeleteMessageConfirm -> AppDangerDialog(
            onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
            title = stringResource(R.string.delete_message_title),
            message = stringResource(R.string.delete_message_confirm),
            confirmText = stringResource(R.string.delete),
            dismissText = stringResource(R.string.cancel),
            onConfirm = { ChatUiIntent.ConfirmDeleteMessage(dialogState.messageId).emit() },
        )
    }
}

/** 将单聊世界书状态适配到应用级快捷管理对话框。 */
@Composable
private fun ChatSessionLorebookDialog(
    groups: List<ChatLorebookGroupItem>,
    dialogState: ChatDialogState.SessionLorebook,
    emit: ChatUiIntent.() -> Unit,
) {
    // 映射只包含通用 Dialog 所需的展示字段，确认后的持久化仍由单聊状态层负责。
    val dialogGroups = remember(groups) {
        groups.map(ChatLorebookGroupItem::toSessionLorebookDialogGroup)
    }
    val visibleDialogGroups = remember(dialogState.visibleGroups) {
        dialogState.visibleGroups.map(ChatLorebookGroupItem::toSessionLorebookDialogGroup)
    }
    SessionLorebookDialog(
        groups = dialogGroups,
        visibleGroups = visibleDialogGroups,
        query = dialogState.query,
        enabledEntryIds = dialogState.enabledEntryIds,
        showSelectedOnly = dialogState.showSelectedOnly,
        onQueryChange = { ChatUiIntent.ChangeSessionLorebookDialogQuery(it).emit() },
        onShowSelectedOnlyChange = { selectedOnly ->
            ChatUiIntent.ToggleSessionLorebookDialogSelectedOnly(selectedOnly).emit()
        },
        onToggleGroup = { ChatUiIntent.ToggleSessionLorebookDialogGroup(it).emit() },
        onToggleEntry = { ChatUiIntent.ToggleSessionLorebookDialogEntry(it).emit() },
        onConfirmSelection = { ChatUiIntent.ConfirmSessionLorebookSelection.emit() },
        onManageWorldBooks = { ChatUiIntent.OpenWorldBookManager.emit() },
        onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
    )
}

/** 将单聊设置页的添加新世界书弹窗状态适配到通用添加世界书弹窗。 */
@Composable
private fun ChatAddLorebooksDialog(
    dialogState: ChatDialogState.AddLorebooks,
    emit: ChatUiIntent.() -> Unit,
) {
    // 仅向选择器传入当前未启用的候选世界书，确认后与既有已启用条目合并持久化
    val dialogGroups = remember(dialogState.candidateGroups) {
        dialogState.candidateGroups.map(ChatLorebookGroupItem::toSessionLorebookDialogGroup)
    }
    val visibleDialogGroups = remember(dialogState.visibleGroups) {
        dialogState.visibleGroups.map(ChatLorebookGroupItem::toSessionLorebookDialogGroup)
    }
    AddSessionLorebooksDialog(
        groups = dialogGroups,
        visibleGroups = visibleDialogGroups,
        query = dialogState.query,
        selectedEntryIds = dialogState.selectedEntryIds,
        showSelectedOnly = dialogState.showSelectedOnly,
        onQueryChange = { text -> ChatUiIntent.ChangeAddLorebooksQuery(text).emit() },
        onShowSelectedOnlyChange = { selectedOnly ->
            ChatUiIntent.ToggleAddLorebooksSelectedOnly(selectedOnly).emit()
        },
        onToggleGroup = { id -> ChatUiIntent.ToggleAddLorebooksGroup(id).emit() },
        onToggleEntry = { id -> ChatUiIntent.ToggleAddLorebooksEntry(id).emit() },
        onConfirmSelection = { ChatUiIntent.ConfirmAddLorebooks.emit() },
        onManageWorldBooks = { ChatUiIntent.OpenWorldBookManager.emit() },
        onDismissRequest = { ChatUiIntent.DismissDialog.emit() },
    )
}

/** 转换单聊世界书分组为通用对话框展示模型。 */
private fun ChatLorebookGroupItem.toSessionLorebookDialogGroup(): SessionLorebookDialogGroup {
    return SessionLorebookDialogGroup(
        id = lorebookId,
        name = lorebookName,
        entries = entries.map { entry ->
            SessionLorebookDialogEntry(
                id = entry.id,
                name = entry.name,
                content = entry.content,
                keywords = entry.keywords,
                strategy = entry.strategy,
            )
        },
    )
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ChatLoadingPreview() {
    AppTheme(darkTheme = false, dynamicColor = false) {
        ChatLayout(uiState = ChatUiState.Loading, emit = {})
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ChatLayoutPreview() {
    // 同时展示世界书绑定与消息历史，检查会话页面的可用宽度。
    AppTheme(dynamicColor = false) {
        ChatLayout(
            uiState = ChatUiState.Normal(
                session = ChatSessionItem(
                    id = 1,
                    title = "The Seventh File on a Rainy Night",
                    summarize = "",
                    userNote = "",
                    userName = "You",
                    userDescription = "",
                    creatorNotes = "",
                    autoSummaryPaused = false,
                    messageCount = 1,
                    enabledLorebookEntryIds = setOf(1),
                ),
                character = ChatCharacterItem(
                    id = 1,
                    name = "Lyra",
                    description = "",
                    personality = "",
                    scenario = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                    creatorNotes = "",
                    avatarText = "L",
                    accentColor = DefaultCharacterAccentColor,
                ),
                conversationState = ChatConversationState(
                    messages = listOf(
                        element = ChatMessageUiModel(
                            id = "1",
                            role = MessageRole.Assistant,
                            speaker = "Lyra",
                            content = "## Archive note\nThe rain kept **tapping** on the archive windows.\n\n- Index the file\n- Check `sealed` shelf",
                            parts = listOf(element = MessageContentPart.Text(content = "## Archive note\nThe rain kept **tapping** on the archive windows.\n\n- Index the file\n- Check `sealed` shelf")),
                            time = "02:15",
                            tokenCount = 12,
                        ),
                    ),
                    hasAssistantMessage = true,
                ),
                lorebookState = ChatLorebookState(
                    groups = listOf(
                        element = ChatLorebookGroupItem(
                            lorebookId = 1,
                            lorebookName = "Fog Harbor",
                            enabledCount = 1,
                            totalCount = 1,
                            entries = listOf(
                                element = ChatLorebookEntryItem(
                                    id = 1,
                                    lorebookId = 1,
                                    lorebookName = "Fog Harbor",
                                    name = "Old District",
                                    keywords = listOf("rain"),
                                    secondaryKeywords = emptyList(),
                                    strategy = WorldBookStrategy.Keyword,
                                    order = 0,
                                    depth = 0,
                                    content = "",
                                    enabled = true,
                                ),
                            ),
                        ),
                    ),
                ),
                streamEnabled = true,
                dialogState = ChatDialogState.SessionLorebook(
                    query = "",
                    visibleGroups = emptyList(),
                    enabledEntryIds = setOf(1),
                ),
            ),
            emit = {},
        )
    }
}
