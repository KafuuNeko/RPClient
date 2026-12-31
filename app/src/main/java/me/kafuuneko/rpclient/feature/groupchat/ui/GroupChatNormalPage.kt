package me.kafuuneko.rpclient.feature.groupchat.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Book
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ForkRight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentTaskItem
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.agent.ui.AgentMessageTasks
import me.kafuuneko.rpclient.feature.agent.ui.AgentPendingTasks
import me.kafuuneko.rpclient.feature.agent.ui.AgentTaskCard
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.model.MessageContentPart
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatGenerationState
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMemberItem
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMessageItem
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatDialogState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiIntent
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiState
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatActivationStrategy
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatMessageSource
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageState
import me.kafuuneko.rpclient.model.ChatWritingState
import me.kafuuneko.rpclient.ui.dialog.MessageImageViewerDialog
import me.kafuuneko.rpclient.ui.message.ChatWritingPanel
import me.kafuuneko.rpclient.ui.message.ConversationComposer
import me.kafuuneko.rpclient.ui.message.ConversationMessageActionButton
import me.kafuuneko.rpclient.ui.message.ConversationMessageAvatar
import me.kafuuneko.rpclient.ui.message.ConversationMessageBubble
import me.kafuuneko.rpclient.ui.message.ConversationMessageItem
import me.kafuuneko.rpclient.ui.message.ConversationMessageList
import me.kafuuneko.rpclient.ui.message.ConversationMessageRole
import me.kafuuneko.rpclient.ui.message.ConversationQuickAction
import me.kafuuneko.rpclient.ui.message.messageScrollFollowKey
import me.kafuuneko.rpclient.ui.theme.NarratorAvatarColor
import me.kafuuneko.rpclient.ui.theme.getMacaronColor
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.LocalPageBubbleOpacity
import me.kafuuneko.rpclient.ui.widgets.LocalPageTopBarOpacity
import me.kafuuneko.rpclient.ui.widgets.ProviderStatusBanner
import me.kafuuneko.rpclient.ui.widgets.SummaryBudgetNotice
import me.kafuuneko.rpclient.ui.widgets.PageSurface
import me.kafuuneko.rpclient.ui.widgets.RpAvatar
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpMarqueeText
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillBorder
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillColor
import me.kafuuneko.rpclient.ui.widgets.pageSurfaceBlur

private const val AGENT_LIVE_GROUP_MESSAGE_ID = -100L

/**
 * 渲染群聊会话主页，保留成员、消息列表与输入区的状态归属。
 *
 * @param state 当前群聊页面状态
 * @param emitIntent 原有群聊意图发送入口
 */
@Composable
internal fun GroupChatNormalPage(
    state: GroupChatUiState.Normal,
    emitIntent: (GroupChatUiIntent) -> Unit,
) {
    val conversation = state.conversationState
    // 生成状态继续决定输入区与续写操作的可用性。
    val generation = conversation.generationState
    val impersonating = generation as? GroupChatGenerationState.Impersonating
    val generating =
        state.agentState.running || generation is GroupChatGenerationState.Generating ||
            impersonating != null
    val canBranch = !generating
        && state.dialogState == GroupChatDialogState.None
        && conversation.editingMessageId == null
        && !state.imageState.loadState.isBusy
    val canContinue = conversation.hasCharacterMessage
    val activeLiveAgentTask = state.agentState.liveTask
    val waitingAgentTask = remember(state.agentState.tasks) {
        state.agentState.tasks.firstOrNull { it.messageId == null && it.waiting }
    }
    val displayMessages = remember(
        conversation.messages,
        impersonating?.preview,
        activeLiveAgentTask,
        state.members,
        generation,
    ) {
        val base = impersonating?.preview?.let { preview -> conversation.messages + preview }
            ?: conversation.messages
        if (activeLiveAgentTask == null) {
            base
        } else {
            val speaker = state.members.firstOrNull { it.id == activeLiveAgentTask.characterId }
            val fallbackName = (generation as? GroupChatGenerationState.Generating)?.speakerName
                ?: speaker?.name
                ?: state.title
            val liveParts = if (activeLiveAgentTask.liveText.isNotBlank()) {
                listOf(MessageContentPart.Text(activeLiveAgentTask.liveText))
            } else {
                emptyList()
            }
            val replacing = activeLiveAgentTask.replacingMessageId
            if (replacing != null && base.any { it.id == replacing }) {
                base.map {
                    if (it.id == replacing) it.copy(
                        content = activeLiveAgentTask.liveText,
                        parts = liveParts,
                        isStreaming = true
                    ) else it
                }
            } else base + GroupChatMessageItem(
                id = AGENT_LIVE_GROUP_MESSAGE_ID,
                source = GroupChatMessageSource.Character,
                speakerName = speaker?.name ?: fallbackName,
                content = activeLiveAgentTask.liveText,
                parts = liveParts,
                time = "",
                isStreaming = true,
                avatarImage = speaker?.avatarImage,
            )
        }
    }

    // 顶栏、成员轨、共享消息列表与输入区各自消费对应安全区，Scaffold 本身不重复追加系统栏留白。
    AppPageScaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            CustomGroupChatTopBar(
                title = state.title,
                strategy = state.activeActivationStrategy,
                generationState = conversation.generationState,
                agentEnabled = state.agentState.enabled,
                activeAgentTask = activeLiveAgentTask ?: waitingAgentTask,
                hasAvailableProvider = state.hasAvailableProvider,
                hasPromptInspection = state.hasPromptInspection,
                sessionLoreDialogVisible = state.dialogState is GroupChatDialogState.SessionLorebook,
                settingsEnabled = !generating && state.dialogState != GroupChatDialogState.Summarizing,
                generating = generating,
                onBack = { emitIntent(GroupChatUiIntent.Back) },
                emitIntent = emitIntent,
            )
        },
        bottomBar = {
            MessageImageViewerDialog(
                state = state.imageState,
                emit = { action ->
                    emitIntent(GroupChatUiIntent.ImageAction(action = action))
                },
            )
            Column(modifier = Modifier.fillMaxWidth()) {
                val suppressFailedAgentCard = generating
                    || state.dialogState is GroupChatDialogState.GenerationFailure
                    || state.dialogState is GroupChatDialogState.ModelSettingsGuide
                AgentPendingTasks(
                    state = state.agentState,
                    suppressFailedCard = suppressFailedAgentCard,
                    emit = { action ->
                        emitIntent(GroupChatUiIntent.AgentAction(action))
                    },
                )
                Composer(
                    draft = conversation.inputDraft,
                    generating = generating,
                    writingState = impersonating?.writing,
                    onToggleReasoning = { emitIntent(GroupChatUiIntent.ToggleWritingReasoning) },
                    onImpersonate = { emitIntent(GroupChatUiIntent.ImpersonateUser) },
                    imageState = state.imageState,
                    onDraftChange = { text ->
                        emitIntent(GroupChatUiIntent.ChangeInputDraft(text))
                    },
                    onSend = { emitIntent(GroupChatUiIntent.SendMessage) },
                    onStop = { emitIntent(GroupChatUiIntent.StopGeneration) },
                    onImageAction = { action -> emitIntent(GroupChatUiIntent.ImageAction(action)) },
                    canContinue = canContinue,
                    onContinue = { emitIntent(GroupChatUiIntent.ContinueLast) },
                    onSummarize = { emitIntent(GroupChatUiIntent.SummarizeNow) },
                )
            }
        },
        content = { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                ProviderStatusBanner(
                    bannerState = state.providerBannerState,
                    onOpenProviderSettings = { emitIntent(GroupChatUiIntent.OpenProviderSettings) },
                    onAllowLocalNetwork = { openSettings ->
                        emitIntent(GroupChatUiIntent.AllowLocalNetwork(openSettings = openSettings))
                    },
                )
                conversation.summaryBudgetNoticeResId?.let { messageResId ->
                    SummaryBudgetNotice(
                        messageResId = messageResId,
                        onOpenSettings = { emitIntent(GroupChatUiIntent.OpenSummarySettings) },
                        onDismiss = { emitIntent(GroupChatUiIntent.DismissSummaryBudgetNotice) },
                    )
                }
                MemberRail(
                    members = state.members,
                    selectedSpeakerId = conversation.selectedSpeakerId,
                    enabled = !generating,
                    onSelect = { id ->
                        emitIntent(GroupChatUiIntent.SelectSpeaker(id))
                    },
                    onToggleMuted = { id ->
                        emitIntent(GroupChatUiIntent.ToggleMemberMuted(id))
                    },
                )
                ConversationMessageList(
                    messages = displayMessages,
                    itemId = { message ->
                        if (message.id == AGENT_LIVE_GROUP_MESSAGE_ID && activeLiveAgentTask != null) {
                            "agent-live-${activeLiveAgentTask.id}"
                        } else {
                            message.id.toString()
                        }
                    },
                    itemContentType = { message -> message.source },
                    itemContentKey = { message ->
                        if (activeLiveAgentTask != null && (message.id == AGENT_LIVE_GROUP_MESSAGE_ID || message.id == activeLiveAgentTask.replacingMessageId)) {
                            val isExpanded =
                                activeLiveAgentTask.id in state.agentState.expandedRunIds
                            // 思考区已固定高度并内部滚动，仅在展开态首次出现思考时跟随一次，避免按字符长度高频跳底。
                            listOf(
                                message.content,
                                activeLiveAgentTask.steps.size,
                                activeLiveAgentTask.toolCalls,
                                isExpanded,
                                isExpanded && activeLiveAgentTask.reasoning.isNotBlank(),
                                activeLiveAgentTask.runState,
                            )
                        } else {
                            messageScrollFollowKey(
                                parts = message.parts,
                                expandedThinkBlockIds = conversation.expandedThinkBlockIds,
                            )
                        }
                    },
                    canLoadOlderMessages = conversation.canLoadOlderMessages,
                    historyLoadState = conversation.historyLoadState,
                    searchAnchorMessageId = conversation.searchAnchorMessageId?.toString(),
                    canLoadNewerMessages = conversation.canLoadNewerMessages,
                    expandedThinkBlockIds = conversation.expandedThinkBlockIds,
                    onLoadOlderMessages = { emitIntent(GroupChatUiIntent.LoadOlderMessages) },
                    onLoadNewerMessages = { emitIntent(GroupChatUiIntent.LoadNewerMessages) },
                    onReturnToLatest = { emitIntent(GroupChatUiIntent.ReturnToLatest) },
                    onReachLatestMessage = { message ->
                        if (message.id > 0L) {
                            emitIntent(GroupChatUiIntent.ReachLatestMessage(message.id))
                        }
                    },
                    modifier = Modifier.weight(1f),
                    followBottomKey = listOf(
                        activeLiveAgentTask?.id,
                        waitingAgentTask?.id,
                        state.agentState.question?.invocationId,
                    ),
                    emptyContent = { emptyModifier ->
                        EmptyConversation(modifier = emptyModifier)
                    },
                    messageContent = { _, message ->
                        val isEditing = conversation.editingMessageId == message.id
                        val liveTask = activeLiveAgentTask?.takeIf {
                            message.id == AGENT_LIVE_GROUP_MESSAGE_ID || message.id == it.replacingMessageId
                        }
                        GroupChatMessageBubble(
                            agentState = state.agentState,
                            liveAgentTask = liveTask,
                            imageState = state.imageState,
                            message = message,
                            canBranch = canBranch,
                            editing = isEditing,
                            editingDraft = conversation.editingMessageDraft
                                .takeIf { isEditing }
                                .orEmpty(),
                            expandedThinkBlockIds = conversation.expandedThinkBlockIds,
                            emitIntent = emitIntent,
                        )
                    },
                )
            }
        },
    )
}

/**
 * 群聊专用顶部栏。
 * - 整合返回导航、群聊标题、发言顺序策略与生成状态描述。
 * - 生成过程中在副标题旁展示微型进度指示。
 * - 右侧图标尺寸、透明度与入口样式与单聊保持一致。
 */
@Composable
private fun CustomGroupChatTopBar(
    title: String,
    strategy: GroupChatActivationStrategy,
    generationState: GroupChatGenerationState,
    agentEnabled: Boolean,
    activeAgentTask: AgentTaskItem?,
    hasAvailableProvider: Boolean,
    hasPromptInspection: Boolean,
    sessionLoreDialogVisible: Boolean,
    settingsEnabled: Boolean,
    generating: Boolean,
    onBack: () -> Unit,
    emitIntent: (GroupChatUiIntent) -> Unit,
) {
    val strategyText = stringResource(
        R.string.group_chat_turn_order,
        stringResource(strategy.titleRes()),
    )
    val statusText = when {
        activeAgentTask?.waiting == true -> stringResource(R.string.agent_state_waiting)
        activeAgentTask?.runState == AgentRunState.ExecutingTools -> stringResource(R.string.agent_step_tools)
        generating && generationState is GroupChatGenerationState.Idle -> stringResource(R.string.generating)
        generationState is GroupChatGenerationState.Idle ->
            if (!hasAvailableProvider) stringResource(R.string.no_model_configured)
            else stringResource(R.string.group_chat_cast_ready)

        generationState is GroupChatGenerationState.Generating ->
            stringResource(
                R.string.group_chat_speaker_replying,
                generationState.speakerName,
                generationState.current,
                generationState.total,
            )

        generationState is GroupChatGenerationState.Impersonating -> stringResource(R.string.impersonate_user)
        generationState is GroupChatGenerationState.Failed -> stringResource(R.string.generation_failed)
        else -> stringResource(R.string.group_chat_cast_ready)
    }

    // 采用与单聊一致的顶部底板与毛玻璃样式。
    PageSurface(
        kind = PageSurfaceKind.TopBar,
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface.copy(alpha = LocalPageTopBarOpacity.current),
        tonalElevation = 1.dp * LocalPageTopBarOpacity.current,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .windowInsetsPadding(
                    insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 返回上一页入口。
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(38.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_back),
                    contentDescription = stringResource(R.string.back),
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }

            Spacer(modifier = Modifier.width(6.dp))

            // 群聊标题与副状态（发言策略与当前状态合一）。
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    RpMarqueeText(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(weight = 1f, fill = false),
                    )
                    if (agentEnabled) {
                        val topBarOpacity = LocalPageTopBarOpacity.current
                        // 顶栏徽章跟随顶栏透明度并保留最低底色与细轮廓，避免 0% 透明时退化为悬浮裸字。
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = pageInteractivePillColor(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                opacity = topBarOpacity,
                            ),
                            border = if (topBarOpacity < 1f) {
                                pageInteractivePillBorder(
                                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                                    opacity = topBarOpacity,
                                )
                            } else {
                                null
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.agent_title),
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    RpMarqueeText(
                        text = "$strategyText • $statusText",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                        modifier = Modifier.weight(weight = 1f, fill = false),
                    )
                    if (generating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(12.dp),
                            strokeWidth = 1.5.dp,
                        )
                    }
                }
            }

            // 顶部操作区：沿用单聊的按钮尺寸、图标与不透明度层级。
            IconButton(
                onClick = { emitIntent(GroupChatUiIntent.OpenPromptInspector) },
                enabled = hasPromptInspection,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = stringResource(R.string.prompt_inspector_title),
                    modifier = Modifier.size(20.dp),
                    tint = if (hasPromptInspection) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    },
                )
            }
            IconButton(
                onClick = { emitIntent(GroupChatUiIntent.ShowSessionLoreDialog) },
                enabled = settingsEnabled,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Book,
                    contentDescription = stringResource(R.string.session_world_books),
                    modifier = Modifier.size(20.dp),
                    tint = if (!settingsEnabled) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    } else if (sessionLoreDialogVisible) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    },
                )
            }
            IconButton(
                onClick = { emitIntent(GroupChatUiIntent.OpenSettings) },
                enabled = settingsEnabled,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = stringResource(R.string.settings),
                    modifier = Modifier.size(20.dp),
                    tint = if (settingsEnabled) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
                    },
                )
            }
        }
    }
}

/** 单行横向滚动的轻量成员轨，横屏下自然平铺展开并避让水平安全区。 */
@Composable
private fun MemberRail(
    members: List<GroupChatMemberItem>,
    selectedSpeakerId: Long?,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
    onToggleMuted: (Long) -> Unit,
) {
    // 成员选择与静音操作沿用原有回调，横向列表只负责呈现。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            )
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        members.forEach { member ->
            MemberChip(
                member = member,
                selected = selectedSpeakerId == member.id,
                enabled = enabled,
                onSelect = { onSelect(member.id) },
                onToggleMuted = { onToggleMuted(member.id) },
            )
        }
    }
}

/** 紧凑型成员芯片，支持指定发言人高亮与快速静音切换。 */
@Composable
private fun MemberChip(
    member: GroupChatMemberItem,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onToggleMuted: () -> Unit,
) {
    val hapticFeedback = LocalHapticFeedback.current
    val accent = getMacaronColor(member.name)
    val shape = RoundedCornerShape(14.dp)

    // 底板随选定与静音状态切换对比度；采用修饰符点击避免 Material Surface 强制扩展 48dp 最小交互区域引起上下多余模糊。
    AppSurface(
        modifier = Modifier
            .pageSurfaceBlur(PageSurfaceKind.Bubble, shape)
            .alpha(if (member.muted) 0.55f else 1f)
            .clickable(
                enabled = enabled,
                onClick = {
                    hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onSelect()
                },
            ),
        shape = shape,
        border = if (selected) BorderStroke(
            width = 1.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = LocalPageBubbleOpacity.current),
        ) else BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f * LocalPageBubbleOpacity.current),
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f * LocalPageBubbleOpacity.current)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f * LocalPageBubbleOpacity.current)
        },
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 3.dp, bottom = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 成员头像
            RpAvatar(
                text = member.name.firstOrNull()?.uppercase() ?: "?",
                color = accent,
                modifier = Modifier.size(22.dp),
                image = member.avatarImage,
            )
            // 成员名称
            Text(
                text = member.name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 静音状态轻量切换按钮，避免使用默认 48dp 交互区域的 IconButton 撑大芯片上下边距产生空余模糊底板
            Box(
                modifier = Modifier
                    .size(20.dp)
                    .clip(CircleShape)
                    .clickable(
                        enabled = enabled,
                        role = Role.Button,
                        onClick = {
                            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                            onToggleMuted()
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (member.muted) {
                        Icons.AutoMirrored.Rounded.VolumeOff
                    } else {
                        Icons.AutoMirrored.Rounded.VolumeUp
                    },
                    contentDescription = stringResource(if (member.muted) R.string.unmute else R.string.mute),
                    modifier = Modifier.size(13.dp),
                    tint = if (member.muted) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
                    },
                )
            }
        }
    }
}

/** 群聊空会话居中毛玻璃引导卡片，复用气泡模糊与透明层级以适配自定义壁纸。 */
@Composable
private fun EmptyConversation(modifier: Modifier) {
    val bubbleOpacity = LocalPageBubbleOpacity.current
    // 保留外层剩余视口高度以确保常规场景垂直居中，软键盘压缩视口时允许纵向滚动避免裁切。
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(
                insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            // 与单聊介绍卡共用气泡毛玻璃表面，半透明壁纸下移除外框避免生硬描边。
            PageSurface(
                kind = PageSurfaceKind.Bubble,
                modifier = Modifier
                    .widthIn(max = 360.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(
                    alpha = 0.35f * bubbleOpacity,
                ),
                border = if (bubbleOpacity < 1f) {
                    null
                } else {
                    BorderStroke(
                        width = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                    )
                },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RpIconBubble(
                        icon = Icons.Rounded.Groups,
                        size = 56.dp,
                        iconSize = 28.dp,
                        shape = RoundedCornerShape(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.group_chat_room_ready),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.group_chat_room_ready_desc),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** 将群聊消息模型与意图回调接入公共消息气泡。 */
@Composable
private fun GroupChatMessageBubble(
    imageState: MessageImageState,
    message: GroupChatMessageItem,
    canBranch: Boolean,
    editing: Boolean,
    editingDraft: String,
    expandedThinkBlockIds: Set<String>,
    emitIntent: (GroupChatUiIntent) -> Unit,
    agentState: AgentUiState = AgentUiState(),
    liveAgentTask: AgentTaskItem? = null,
) {
    val item = remember(message) { message.toConversationMessageItem() }
    val hasAgentContent = liveAgentTask != null
        || (message.id > 0L && agentState.tasks.any { task -> task.messageId == message.id })
    // 群聊消息完全复用单聊标准的气泡与外置悬浮操作栏，只注入群聊支持的业务操作。
    ConversationMessageBubble(
        message = item,
        agentContent = {
            if (liveAgentTask != null) {
                AgentTaskCard(
                    task = liveAgentTask,
                    state = agentState,
                    emit = { action -> emitIntent(GroupChatUiIntent.AgentAction(action)) },
                    embeddedInBubble = true,
                )
            } else if (message.id > 0L) {
                AgentMessageTasks(
                    messageId = message.id,
                    state = agentState,
                    emit = { action -> emitIntent(GroupChatUiIntent.AgentAction(action)) },
                )
            }
        },
        hasAgentContent = hasAgentContent,
        showEmptyStreamingPlaceholder = liveAgentTask == null,
        imageState = imageState,
        expandedThinkBlockIds = expandedThinkBlockIds,
        editing = editing,
        editingDraft = editingDraft,
        onToggleThinkBlock = { blockId ->
            emitIntent(GroupChatUiIntent.ToggleThinkBlock(blockId))
        },
        onCopyCodeBlock = { code ->
            emitIntent(GroupChatUiIntent.CopyCodeBlock(code))
        },
        onEditingDraftChange = { text ->
            emitIntent(GroupChatUiIntent.ChangeEditingMessageDraft(text))
        },
        onSaveEdit = { emitIntent(GroupChatUiIntent.SaveEditingMessage) },
        onCancelEdit = { emitIntent(GroupChatUiIntent.CancelEditingMessage) },
        onImageAction = { action -> emitIntent(GroupChatUiIntent.ImageAction(action)) },
        actions = {
            GroupChatMessageActions(
                message = message,
                canBranch = canBranch,
                emitIntent = emitIntent,
            )
        },
    )
}

/** 将群聊消息展示模型映射为公共消息气泡展示模型。 */
private fun GroupChatMessageItem.toConversationMessageItem(): ConversationMessageItem {
    val visualRole = when (source) {
        GroupChatMessageSource.User -> ConversationMessageRole.User
        GroupChatMessageSource.Character -> ConversationMessageRole.Assistant
        GroupChatMessageSource.System -> ConversationMessageRole.Narrator
    }
    // 角色消息使用各自头像与稳定马卡龙强调色，系统消息与单聊旁白视觉保持一致。
    val avatar = when (source) {
        GroupChatMessageSource.User -> null
        GroupChatMessageSource.Character -> ConversationMessageAvatar(
            text = speakerName.firstOrNull()?.uppercase() ?: "?",
            accentColor = getMacaronColor(speakerName),
            image = avatarImage,
        )

        GroupChatMessageSource.System -> ConversationMessageAvatar(
            text = speakerName.firstOrNull()?.uppercase() ?: "?",
            accentColor = NarratorAvatarColor,
            image = null,
        )
    }
    return ConversationMessageItem(
        id = id.toString(),
        role = visualRole,
        speaker = speakerName,
        content = content,
        parts = parts,
        time = time,
        imageUuids = imageUuids,
        imageHashes = imageHashes,
        isStreaming = isStreaming,
        avatar = avatar,
    )
}

/** 提供群聊消息悬浮操作栏中的业务按钮。 */
@Composable
private fun RowScope.GroupChatMessageActions(
    message: GroupChatMessageItem,
    canBranch: Boolean,
    emitIntent: (GroupChatUiIntent) -> Unit,
) {
    // 全部消息支持复制、编辑与删除，角色回复额外开放单条重生成。
    ConversationMessageActionButton(
        icon = Icons.Rounded.ContentCopy,
        contentDescription = stringResource(R.string.copy),
        onClick = { emitIntent(GroupChatUiIntent.CopyMessage(message.id)) },
    )
    ConversationMessageActionButton(
        icon = Icons.Rounded.Edit,
        contentDescription = stringResource(R.string.edit),
        onClick = { emitIntent(GroupChatUiIntent.StartEditMessage(message.id)) },
    )
    // 首条开场白也可分支，流式占位和未落库的代写预览不作为复制入口。
    if (canBranch && message.id > 0L && !message.isStreaming) {
        ConversationMessageActionButton(
            icon = Icons.Rounded.ForkRight,
            contentDescription = stringResource(R.string.branch_from_message),
            onClick = { emitIntent(GroupChatUiIntent.BranchFromMessage(message.id)) },
        )
    }
    if (message.source == GroupChatMessageSource.Character) {
        ConversationMessageActionButton(
            icon = Icons.Rounded.Refresh,
            contentDescription = stringResource(R.string.regenerate),
            onClick = { emitIntent(GroupChatUiIntent.RegenerateMessage(message.id)) },
        )
    }
    ConversationMessageActionButton(
        icon = Icons.Rounded.Delete,
        contentDescription = stringResource(R.string.delete),
        onClick = { emitIntent(GroupChatUiIntent.DeleteMessageClick(message.id)) },
    )
}

/** 群聊输入意图与快捷操作接入公共输入区。 */
@Composable
private fun Composer(
    draft: String,
    generating: Boolean,
    writingState: ChatWritingState?,
    onToggleReasoning: () -> Unit,
    onImpersonate: () -> Unit,
    imageState: MessageImageState,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onImageAction: (MessageImageAction) -> Unit,
    canContinue: Boolean,
    onContinue: () -> Unit,
    onSummarize: () -> Unit,
) {
    // 两类会话共享全部布局和配色，群聊仅提供自身支持的操作。
    ConversationComposer(
        draft = draft,
        placeholder = stringResource(R.string.group_chat_message_hint),
        imageState = imageState,
        isGenerating = generating,
        inputEnabled = !generating || writingState != null,
        readOnly = writingState != null,
        beforeActions = {
            writingState?.let { ChatWritingPanel(it, onToggleReasoning) }
        },
        onDraftChange = onDraftChange,
        onSend = onSend,
        onStop = onStop,
        onImageAction = onImageAction,
        actions = {
            ConversationQuickAction(
                icon = Icons.Rounded.AutoAwesome,
                label = stringResource(R.string.continue_latest_reply),
                enabled = canContinue && !generating,
                onClick = onContinue,
            )
            ConversationQuickAction(
                icon = Icons.Rounded.Edit,
                label = stringResource(R.string.impersonate_user),
                enabled = !generating && !imageState.loadState.isBusy,
                onClick = onImpersonate,
            )
            ConversationQuickAction(
                icon = Icons.Rounded.AutoAwesome,
                label = stringResource(R.string.summarize_now),
                enabled = !generating && !imageState.loadState.isSubmitting,
                onClick = onSummarize,
            )
        },
    )
}
