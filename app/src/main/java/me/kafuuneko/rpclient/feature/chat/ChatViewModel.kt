package me.kafuuneko.rpclient.feature.chat

import me.kafuuneko.rpclient.feature.regexscript.RegexScriptActivity
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Bundle
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.AgentUiCoordinator
import me.kafuuneko.rpclient.feature.agent.model.AgentDialogState
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.characteredit.CharacterEditActivity
import me.kafuuneko.rpclient.feature.chat.model.ActiveStreamingGeneration
import me.kafuuneko.rpclient.feature.chat.model.ChatGenerationState
import me.kafuuneko.rpclient.feature.chat.model.ChatLorebookEntryData
import me.kafuuneko.rpclient.feature.chat.model.ChatMessageCursor
import me.kafuuneko.rpclient.feature.chat.model.ChatMessageDisplayContext
import me.kafuuneko.rpclient.feature.chat.model.ChatMessageUiModel
import me.kafuuneko.rpclient.feature.chat.model.ChatReplyRetryTarget
import me.kafuuneko.rpclient.feature.chat.model.GenerationOutput
import me.kafuuneko.rpclient.feature.chat.model.LoadedChatMessagePage
import me.kafuuneko.rpclient.feature.chat.model.filterForQuery
import me.kafuuneko.rpclient.feature.chat.model.hasCreatorNotesChange
import me.kafuuneko.rpclient.feature.chat.model.hasUnsavedChanges
import me.kafuuneko.rpclient.feature.chat.model.source
import me.kafuuneko.rpclient.feature.chat.model.toChatMessageCursor
import me.kafuuneko.rpclient.feature.chat.model.toRegexMessageSource
import me.kafuuneko.rpclient.feature.chat.presentation.ChatConversationState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatDialogState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatLoadState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatLorebookState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatPage
import me.kafuuneko.rpclient.feature.chat.presentation.ChatSettingsState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiIntent
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatViewEvent
import me.kafuuneko.rpclient.feature.chat.presentation.resolveExportDialogState
import me.kafuuneko.rpclient.feature.chat.presentation.toChatDialogState
import me.kafuuneko.rpclient.feature.chat.utils.replaceStreamingMessage
import me.kafuuneko.rpclient.feature.chat.utils.toChatCharacterItem
import me.kafuuneko.rpclient.feature.chat.utils.toChatLorebookGroupItems
import me.kafuuneko.rpclient.feature.chat.utils.toChatMessageItems
import me.kafuuneko.rpclient.feature.chat.utils.toChatSessionItem
import me.kafuuneko.rpclient.feature.chat.utils.toChatSettingsState
import me.kafuuneko.rpclient.feature.llmproviderlist.LLMProviderListActivity
import me.kafuuneko.rpclient.feature.memoryedit.MemoryEditActivity
import me.kafuuneko.rpclient.feature.summarysettings.SummarySettingsActivity
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsActivity
import me.kafuuneko.rpclient.feature.worldbooklist.WorldBookListActivity
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.agent.runtime.AgentPartialFailure
import me.kafuuneko.rpclient.libs.agent.runtime.AgentReplyFailure
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.runtime.AgentTurnInput
import me.kafuuneko.rpclient.libs.agent.runtime.AgentWaitingForUser
import me.kafuuneko.rpclient.libs.agent.runtime.ChatAgentRuntime
import me.kafuuneko.rpclient.libs.agent.runtime.ConversationGenerationActivityRegistry
import me.kafuuneko.rpclient.libs.appearance.PageBackgroundProvider
import me.kafuuneko.rpclient.libs.chat.BuiltGenerationRequest
import me.kafuuneko.rpclient.libs.chat.ChatArchiveRepository
import me.kafuuneko.rpclient.libs.chat.ChatReplyPreparer
import me.kafuuneko.rpclient.libs.chat.ChatSummaryGenerator
import me.kafuuneko.rpclient.libs.chat.GeneratedSummaryCandidate
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.chat.PreparedSummaryRequest
import me.kafuuneko.rpclient.libs.chat.UserWritingProgress
import me.kafuuneko.rpclient.libs.chat.UserWritingRuntime
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.libs.llm.ToolCallingCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.isExplicitLocalNetworkHost
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.UnsupportedToolCalling
import me.kafuuneko.rpclient.libs.media.CaptionAction
import me.kafuuneko.rpclient.libs.media.ImageCaptionEditor
import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.libs.media.ImageExportMetadata
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageCoordinator
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehaviorProvider
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetNotice
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetRetry
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryOutputBudgetTooHighException
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryOutputTruncatedException
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPreparationIssue
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPromptBuilder
import me.kafuuneko.rpclient.libs.prompt.summary.summarySafeContent
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexMessageSource
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftConflictException
import me.kafuuneko.rpclient.libs.room.repository.CaptionEditSummary
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.vector.VectorRecallTurn
import me.kafuuneko.rpclient.model.ChatWritingState
import me.kafuuneko.rpclient.model.GenerationFailureAction
import me.kafuuneko.rpclient.model.MessageHistoryLoadState
import me.kafuuneko.rpclient.model.ProviderBannerState
import me.kafuuneko.rpclient.model.SummaryEditorState
import me.kafuuneko.rpclient.model.noProviderModelSettingsGuide
import me.kafuuneko.rpclient.model.resolveProviderBannerState
import me.kafuuneko.rpclient.model.toGenerationFailurePresentation
import me.kafuuneko.rpclient.model.toUiState
import me.kafuuneko.rpclient.utils.MessageEditPolicy
import me.kafuuneko.rpclient.utils.formatTimestamp
import me.kafuuneko.rpclient.utils.stripThinkBlocks
import me.kafuuneko.rpclient.utils.takeIfNotBlank
import me.kafuuneko.rpclient.utils.toDefaultChatTitle
import me.kafuuneko.rpclient.utils.toMessageCopyText
import me.kafuuneko.rpclient.utils.toggle
import me.kafuuneko.rpclient.utils.toggleAll
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 单角色聊天页面的 ViewModel（状态持有者与业务控制器）。
 *
 * 核心职责：
 * - 会话生命周期管理：初始化加载、页面恢复（Resume）、返回拦截（导出保护/取消生成）。
 * - 消息流转与持久化：发送、重生成、续写、模仿用户、单条编辑、消息与会话删除、会话分叉（Branch）。
 * - 大模型调用与流式控制：Prompt 构建、Token 预算裁剪监测、流式增量接收与 UI 实时渲染、NonCancellable 安全落库。
 * - 正则脚本双阶段处理：持久化前的 Source 正则与渲染时的 Display 正则分离。
 * - 世界书（Lorebook）激活与管理：条目开关、搜索过滤、递归扫描世界书计算。
 * - 会话摘要（Summary）管理：手动触发、后台自动分段总结、摘要回滚。
 * - 对话归档导出：导出为 JSONL 文件。
 */
class ChatViewModel : CoreViewModelWithEvent<ChatUiIntent, ChatUiState>(
    ChatUiState.None
), KoinComponent {
    // 数据仓库与领域服务注入
    private val mDeletion by inject<AgentDataLifecycle>()
    private val mGenerationActivities by inject<ConversationGenerationActivityRegistry>()
    private val mAgentCoordinator by inject<AgentUiCoordinator>()
    private val mAgentManager by inject<AgentRunManager>()
    private val mAgentRuntime by inject<ChatAgentRuntime>()
    private val mToolCapabilities by inject<ToolCallingCapabilityResolver>()
    private var mLastGenerationUsedAgent = false
    private var mHasForegroundAgentFailureDialog = false
    private var mAgentPanelState = AgentUiState()
    private var mAgentObservation: Job? = null

    /** 订阅低频运行摘要，页面刷新不会丢失按运行 ID 保存的展开态。 */
    private fun observeAgent(sessionId: Long) {
        // 旧会话的订阅必须先结束，防止过期运行事件覆盖当前页面。
        mAgentObservation?.cancel()
        val conversation = ConversationRef.Single(sessionId)
        mAgentObservation = viewModelScope.launch {
            // 后台任务只发布会话级错误类别，页面退出时取消收集，不把 ViewModel 交给应用协程。
            launch {
                mSummaryGenerator.budgetNotices.observe(sessionId).collect { notice ->
                    val message = when (notice) {
                        SummaryBudgetNotice.BudgetTooHigh -> R.string.summary_output_budget_too_high_title
                        SummaryBudgetNotice.Truncated -> R.string.summary_token_limit_title
                        null -> null
                    }
                    setSummaryBudgetNotice(message)
                }
            }
            launch {
                mAgentCoordinator.progress(conversation).collect {
                    updateAgentPanel(mAgentPanelState)
                }
            }
            launch {
                mAgentCoordinator.running(conversation).collect {
                    updateAgentPanel(mAgentPanelState)
                }
            }
            var attachedReplies = emptySet<Pair<String, Long>>()
            mAgentCoordinator.observe(conversation).collect { runs ->
                val previous = mAgentPanelState
                val next = withContext(Dispatchers.IO) {
                    mAgentCoordinator.load(conversation, previous, runs = runs)
                }
                // 后台发言的气泡随 Room 中新绑定的正文刷新，流式预览仍只更新 Agent 节点。
                val attached =
                    runs.mapNotNull { run -> run.messageId?.let { run.id to it } }.toSet()
                val current = getOrNull<ChatUiState.Normal>()
                // 正文和任务绑定一起发布，避免新消息与上一帧的预览同时出现。
                val refreshed = if (current != null && (attached - attachedReplies).isNotEmpty()) {
                    loadAgentReplies(sessionId, current.conversationState)
                } else null
                attachedReplies = attached
                updateAgentPanel(state = next, preserveLocalUi = true, refreshed = refreshed)
            }
        }
    }

    /**
     * 后台提交只刷新当前消息窗口，读取期间的导航、设置草稿和编辑状态由页面继续持有。
     * @param sessionId 当前会话。
     * @param before 发起读取时的阅读窗口。
     * @return 合入新正文的页面。窗口已切换时返回空，由调用方只更新任务状态。
     */
    private suspend fun loadAgentReplies(
        sessionId: Long,
        before: ChatConversationState,
    ): ChatUiState.Normal? {
        val display = mMessageDisplayContext ?: return null
        val anchor = mSearchAnchorId
        val limit = before.messages.size.coerceAtLeast(MESSAGE_PAGE_SIZE)
        val older = anchor?.let { id ->
            before.messages.indexOfFirst { it.id == id.toString() }.takeIf { it >= 0 }
        }
        val (data, messages) = withContext(Dispatchers.IO) {
            val data = mChatRepository.getChatPageData(sessionId, limit, anchor, older)
            val page = data.page
            val items = page.messages.toDisplayMessageItems(
                context = display,
                messageImages = page.messageImages,
                newerMessageCount = page.newerMessageCount,
            ) ?: return@withContext null
            data to items
        } ?: return null
        val latest = getOrNull<ChatUiState.Normal>() ?: return null
        val current = latest.conversationState
        // 用户已切换阅读窗口时，让新的分页结果决定游标。
        if (anchor != mSearchAnchorId || current.messages !== before.messages) return null
        mUnloadedNewerMessageCount = data.page.newerMessageCount
        mOldestLoadedMessageCursor = data.page.messages.firstOrNull()?.toChatMessageCursor()
        if (latest.page != ChatPage.Settings) {
            mSummaryEditor = SummaryEditorState(
                saved = data.summaryVersion,
                latestMessageId = data.latestMessageId
            )
        }
        return latest.copy(
            session = latest.session.copy(messageCount = data.page.totalMessageCount),
            settingsState = latest.settingsState.copy(summary = mSummaryEditor.toUiState()),
            conversationState = current.copy(
                messages = messages,
                hasAssistantMessage = data.hasCharacterMessage,
                canRegenerateLatestReply = data.canRegenerateLatestReply,
                canLoadNewerMessages = data.page.canLoadNewerMessages,
                canLoadOlderMessages = data.page.canLoadOlderMessages,
            ),
        )
    }

    /** 同步根状态及页面私有快照，后台刷新时保留本地展开态、输入草稿和已打开的配置弹窗。 */
    private fun updateAgentPanel(
        state: AgentUiState,
        preserveLocalUi: Boolean = false,
        refreshed: ChatUiState.Normal? = null,
    ) {
        // 后台读取期间用户可能正在切换展开态、输入回答或编辑设置弹窗，发布时必须保留最新本地状态。
        val localState = if (preserveLocalUi) {
            state.copy(
                expandedRunIds = mAgentPanelState.expandedRunIds,
                dismissedRunIds = mAgentPanelState.dismissedRunIds,
                dialog = mAgentPanelState.dialog,
                answerDraft = mAgentPanelState.answerDraft.takeIf { mAgentPanelState.question == state.question }
                    .orEmpty(),
                publishAnswer = mAgentPanelState.publishAnswer && mAgentPanelState.question == state.question,
            )
        } else {
            state
        }
        val next = mSessionId?.let {
            mAgentCoordinator.withProgress(ConversationRef.Single(it), localState, mRegexProcessor)
        } ?: localState
        mAgentPanelState = next
        (refreshed ?: getOrNull<ChatUiState.Normal>())?.let { current ->
            val inspection = mSessionId?.takeIf { next.tasks.isNotEmpty() }
                ?.let { mAgentManager.inspection(ConversationRef.Single(it)) }
            current.copy(
                agentState = next,
                hasPromptInspection = current.hasPromptInspection || inspection != null,
            ).setup()
        }
    }

    /** 独立编辑正则绑定，保留父页面尚未提交的表单。 */
    @UiIntentObserver(ChatUiIntent.OpenRegexGroups::class)
    private fun onOpenRegexGroups() {
        val state = getOrNull<ChatUiState.Normal>() ?: return
        if (mIsGenerating) return
        AppViewEvent.StartActivity(
            RegexScriptActivity::class.java,
            RegexScriptActivity.extras(RegexOwnerType.Chat, state.session.id)
        ).tryEmit()
    }

    /**
     * Agent 控件经同一个宿主意图入口分发，长运行使用独立的生成 Job。
     *
     * @param intent 任务卡片或会话设置发出的操作。
     */
    @UiIntentObserver(ChatUiIntent.AgentAction::class)
    private suspend fun onAgentAction(intent: ChatUiIntent.AgentAction) {
        val ui = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val action = intent.action
        if (action == AgentUiAction.ManagePolicy) {
            AppViewEvent.StartActivity(
                ToolSettingsActivity::class.java,
                Bundle().apply { putBoolean(ToolSettingsActivity.OPEN_POLICY, true) }).tryEmit()
            return
        }
        // 回答草稿留在面板，只有提交和重试才启动会话任务。
        mAgentCoordinator.local(ui.agentState, action)?.let { updateAgentPanel(it); return }
        if (action is AgentUiAction.SubmitAnswer) {
            if (mIsGenerating || ui.agentState.question?.invocationId != action.invocationId) return
            val draft = mAgentPanelState.answerDraft
            launchAgentAnswer(sessionId) {
                mAgentRuntime.startResume(
                    chatId = sessionId,
                    answer = draft,
                    confirmed = action.confirmed,
                    invocationId = action.invocationId,
                )
            }
            return
        }
        try {
            val next = withContext(Dispatchers.IO) {
                mAgentCoordinator.update(
                    ConversationRef.Single(sessionId), ui.agentState, action
                )
            }
            updateAgentPanel(next)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            updateAgentPanel(mAgentPanelState.copy(errorRes = R.string.agent_invalid_settings))
        }
    }

    /**
     * 在当前页面等待应用作用域接管的续答，首次提交和人工重试共用收尾逻辑。
     * @param sessionId 当前单聊。
     * @param start 提交回答或直接重试已结算的模型请求。
     */
    private suspend fun launchAgentAnswer(
        sessionId: Long,
        start: suspend () -> Deferred<AgentTurnInput>,
    ) {
        // 已交给运行时的快照不能再次提交，下一次失败只接受新的恢复版本。
        mRetryTarget = null
        val task = runCatching { start() }
        currentCoroutineContext().ensureActive()
        clearEditingForGeneration()
        val ui = getOrNull<ChatUiState.Normal>() ?: return
        mLastGenerationUsedAgent = true
        mHasForegroundAgentFailureDialog = false
        val submittedRunId = ui.agentState.question?.runId
        mAgentPanelState = mAgentPanelState.copy(
            question = null,
            answerDraft = "",
            publishAnswer = false,
            errorRes = null,
            tasks = mAgentPanelState.tasks.map { item ->
                if (item.id == submittedRunId) item.copy(waiting = false) else item
            },
        )
        ui.copy(
            agentState = mAgentPanelState,
            dialogState = ChatDialogState.None,
            conversationState = ui.conversationState.copy(generationState = ChatGenerationState.Requesting),
        ).setup()

        // 离页只取消等待。主动停止的页面刷新由停止入口负责。
        mGenerationJob = viewModelScope.launch {
            var failure: Exception? = null
            try {
                val resumed = task.getOrThrow().await()
                mPersonas.resolveChat(sessionId)?.let { persona ->
                    maybeAutoSummarize(sessionId, resumed.templates, persona)
                }
            } catch (_: AgentWaitingForUser) {
                // 新提问继续挂起，不将正常等待显示成生成失败。
            } catch (_: CancellationException) {
                // 后台运行单独被取消时，仍在前台的页面需要恢复空闲。
            } catch (error: Exception) {
                failure = error
            }
            currentCoroutineContext().ensureActive()
            val panel = mAgentCoordinator.load(ConversationRef.Single(sessionId), mAgentPanelState)
            updateAgentPanel(state = panel, preserveLocalUi = true)
            if (failure == null) {
                refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
            } else {
                presentGenerationFailure(
                    sessionId = sessionId,
                    throwable = failure,
                    fallbackMessageResId = R.string.generation_failed,
                )
            }
        }
    }

    private var mRetryTarget: ChatReplyRetryTarget? = null

    /** 重试当前失败弹窗对应的生成任务；流式中断产生残缺回复时原位覆盖，不另起新气泡。 */
    @UiIntentObserver(ChatUiIntent.RetryGeneration::class)
    private suspend fun onRetryGeneration() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if ((uiState.conversationState.generationState as? ChatGenerationState.Failed)?.canRetryReply != true) return
        val sessionId = mSessionId ?: return
        val target = mRetryTarget?.takeIf { item -> item.sessionId == sessionId } ?: return
        if (mIsGenerating) return
        // 已回答的提问有独立的历史指纹，不能退回普通生成或替换其他等待任务。
        target.agentReply?.let { retry ->
            launchAgentAnswer(sessionId) { mAgentRuntime.retryAnswer(sessionId, retry) }
            return
        }
        // 按当前会话再次校验持久化触发消息，防止目标被删除后仍沿用旧快照。
        if (target.triggerUserMessageId != null) {
            val trigger = withContext(Dispatchers.IO) {
                mChatRepository.getMessageById(target.triggerUserMessageId)
            }
            if (trigger?.sessionId != sessionId || trigger.source != ChatMessage.Source.User) {
                clearReplyRetry()
                refreshUiState(
                    sessionId = sessionId,
                    generationState = ChatGenerationState.Idle,
                    dialogState = ChatDialogState.GenerationFailure(
                        title = mContext.getString(R.string.generation_failed),
                        message = mContext.getString(R.string.message_deleted),
                        canRetry = false,
                    ),
                )
                return
            }
        }
        val expectedSource = if (target.isUserImpersonation) {
            ChatMessage.Source.User
        } else {
            ChatMessage.Source.Char
        }
        val resolvedTargetId = target.targetMessageId?.let { id ->
            val existing = withContext(Dispatchers.IO) { mChatRepository.getMessageById(id) }
            if (existing?.sessionId == sessionId && existing.source == expectedSource) id else null
        }
        // 显式重生成目标已丢失时不再退化为新建消息，直接提示无法重生成。
        if (target.generationMode == PromptGenerationMode.Regenerate && resolvedTargetId == null) {
            clearReplyRetry()
            refreshUiState(
                sessionId = sessionId,
                generationState = ChatGenerationState.Idle,
                dialogState = ChatDialogState.GenerationFailure(
                    title = mContext.getString(R.string.regenerate_failed),
                    message = mContext.getString(R.string.no_latest_assistant_reply_to_regenerate),
                    canRetry = false,
                ),
            )
            return
        }
        val activeTarget = target.copy(targetMessageId = resolvedTargetId)
        mRetryTarget = activeTarget
        launchReply(activeTarget, page = uiState.page)
    }

    /**
     * 接受角色回复或原位重试后才向页面报告请求中，离页不会撤销已接受的 Agent 工作。
     * @param target 触发消息和需要覆盖的目标。
     * @param templates 续写时沿用发送入口选定的模板。
     * @param page 保存表单后返回的页面。
     */
    private suspend fun launchReply(
        target: ChatReplyRetryTarget,
        templates: PromptTemplateSnapshot? = null,
        page: ChatPage = ChatPage.Conversation,
    ) {
        // 只有通过能力校验的新请求才能撤销旧提问，预检失败时不闪现请求中。
        val agent = try {
            // 续写仍使用专属任务提示，但和其他角色发言一样可以调用工具。
            val enabled = if (target.generationMode != PromptGenerationMode.Impersonate) {
                val supported = checkCharacterToolSupportIfEnabled(
                    sessionId = target.sessionId,
                    triggerUserMessageId = target.triggerUserMessageId,
                )
                mAgentCoordinator.replaceWaiting(ConversationRef.Single(target.sessionId))
                supported
            } else false
            startAgentReply(target, templates, enabled = enabled)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            presentGenerationFailure(target.sessionId, error, target.fallbackFailureResId())
            return
        }
        clearEditingForGeneration()
        val current = getOrNull<ChatUiState.Normal>() ?: return
        mHasForegroundAgentFailureDialog = false
        current.copy(
            page = page, dialogState = ChatDialogState.None,
            conversationState = current.conversationState.copy(generationState = ChatGenerationState.Requesting),
        ).setup()
        mGenerationJob = viewModelScope.launch {
            try {
                val built = executeReply(target, agent, templates)
                clearReplyRetry()
                maybeAutoSummarize(target.sessionId, built.templates, built.persona)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                presentGenerationFailure(target.sessionId, error, target.fallbackFailureResId())
            }
        }
    }

    /**
     * 发送和接话在提交前按会话实际模型检查工具与原图能力。
     * @param sessionId 当前会话。
     * @param triggerUserMessageId 历史中受保护的触发消息。
     * @param hasDraftImages 新发送的草稿是否含图。
     * @return 本次是否启用 Agent。
     */
    private suspend fun checkCharacterToolSupportIfEnabled(
        sessionId: Long,
        triggerUserMessageId: Long? = null,
        hasDraftImages: Boolean = false,
    ): Boolean = withContext(Dispatchers.IO) {
        val session = requireNotNull(mChatRepository.getSessionById(sessionId))
        // 原图只检查本轮触发消息，历史附件继续由请求构建器按预算处理。
        val needsImages =
            !AppModel.imageCaptionEnabled && (hasDraftImages || triggerUserMessageId?.let { id ->
                if (mChatRepository.getMessageById(id)?.sessionId != sessionId) {
                    throw ImageRequestException(ImageRequestFailure.Missing)
                }
                mChatRepository.getMessagesWithImages(listOf(id)).any { it.images.isNotEmpty() }
            } == true)
        if (session.agentEnabled || needsImages) {
            val character =
                requireNotNull(mCharacterRepository.getCharacterById(session.characterId))
            val config = mProviderSelectionResolver.requireCharacterProvider(character).toConfig()
            if (session.agentEnabled) mToolCapabilities.requireSupported(config)
            if (needsImages) mImageCapabilities.requireImages(config)
        }
        session.agentEnabled
    }

    /** 将符合条件的回复交给应用作用域，普通回复继续由页面处理。 */
    private suspend fun startAgentReply(
        target: ChatReplyRetryTarget,
        templates: PromptTemplateSnapshot? = null,
        persona: UserPersona? = null,
        enabled: Boolean,
    ): Deferred<BuiltGenerationRequest>? {
        mLastGenerationUsedAgent = enabled
        if (!mLastGenerationUsedAgent) return null
        return mAgentRuntime.start(
            sessionId = target.sessionId,
            mode = target.generationMode,
            replacingMessageId = target.targetMessageId,
            templates = templates,
            persona = persona,
            newUserMessageId = target.triggerUserMessageId,
        )
    }

    /** 按重试快照重建请求并分发输出目标；存在原位覆盖目标时排除残缺正文并更新原气泡。 */
    private suspend fun executeReply(
        target: ChatReplyRetryTarget,
        agent: Deferred<BuiltGenerationRequest>?,
        templates: PromptTemplateSnapshot? = null,
        persona: UserPersona? = null,
    ): BuiltGenerationRequest {
        if (agent != null) {
            val built = try {
                agent.await()
            } catch (error: CancellationException) {
                releaseCancelledAgentWait(target.sessionId)
                throw error
            }
            recordPromptInspection(built.inspection)
            refreshUiState(sessionId = target.sessionId, generationState = ChatGenerationState.Idle)
            return built
        }
        // 普通生成仍由页面管理流式气泡，重试时沿用同一覆盖目标。
        val outputSource = if (target.isUserImpersonation) {
            ChatMessage.Source.User
        } else {
            ChatMessage.Source.Char
        }
        val keepLatest = target.generationMode == PromptGenerationMode.Normal ||
            target.generationMode == PromptGenerationMode.Continue
        val maySummarize = keepLatest && target.targetMessageId == null &&
            AppModel.autoSummaryEnabled && AppModel.summaryByContextEnabled && mSummaryJob?.isActive != true
        val built = if (maySummarize) {
            val conversation = ConversationRef.Single(target.sessionId)
            // 先取得普通生成租约，再试算摘要。等待中的 Agent 仍持有原历史边界。
            mGenerationActivities.withActivity(conversation) {
                mSummaryGenerator.prepareReply(
                    sessionId = target.sessionId,
                    generationMode = target.generationMode,
                    newUserMessageId = target.triggerUserMessageId,
                    templates = templates,
                    persona = persona,
                    maySummarize = !mAgentCoordinator.hasActiveRun(conversation),
                    redisplayDismissedNotice = true,
                    onCommitted = { refreshSummaryState(target.sessionId) },
                    onFailure = { error ->
                        presentSummaryFailure(
                            target.sessionId,
                            error,
                            manual = false,
                            beforeReply = true
                        )
                    },
                )
            }
        } else {
            withContext(Dispatchers.IO) {
                mReplyPreparer.prepare(
                    sessionId = target.sessionId,
                    generationMode = target.generationMode,
                    newUserMessageId = target.triggerUserMessageId,
                    excludedMessageId = target.targetMessageId,
                    templates = templates,
                    personaOverride = persona,
                    keepLatestMessage = keepLatest,
                    vectorTurn = if (target.isUserImpersonation) null else VectorRecallTurn(),
                )
            }
        }
        recordPromptInspection(built.inspection)
        val output = if (target.targetMessageId != null) {
            GenerationOutput.Update(
                messageId = target.targetMessageId,
                source = outputSource,
                regenerating = target.generationMode == PromptGenerationMode.Regenerate,
            )
        } else {
            GenerationOutput.Create(source = outputSource)
        }
        // 流式与非流式共用同一输出目标，避免残缺回复下方另起新消息。
        if (AppModel.streamEnabled) {
            generateStreaming(sessionId = target.sessionId, built = built, output = output)
        } else {
            generateOnce(sessionId = target.sessionId, built = built, output = output)
        }
        return built
    }

    /**
     * 从运行时异常中取出重试目标，交给原有失败分类决定是否开放重试。
     * @param sessionId 本次生成所属的会话。
     * @param throwable 运行时或模型抛出的异常。
     * @return 用于决定失败提示及可用操作的原始异常。
     */
    private fun resolveReplyFailure(sessionId: Long, throwable: Throwable): Throwable =
        when (throwable) {
            is AgentReplyFailure -> {
                // 快照包含私密工具结果，只在当前会话的失败弹窗中开放一次人工重试。
                val input = throwable.input
                mRetryTarget = ChatReplyRetryTarget(
                    sessionId = sessionId,
                    generationMode = when {
                        input.isContinuation -> PromptGenerationMode.Continue
                        input.replacingMessageId != null -> PromptGenerationMode.Regenerate
                        else -> PromptGenerationMode.Normal
                    },
                    targetMessageId = input.replacingMessageId,
                    agentReply = throwable.retry,
                )
                throwable.failure
            }

            is AgentPartialFailure -> {
                // 已保存的角色片段本身即可作为原位目标。
                val original = mRetryTarget?.takeIf { it.sessionId == sessionId }
                    ?: ChatReplyRetryTarget(
                        sessionId = sessionId,
                        generationMode = if (throwable.input.isContinuation) PromptGenerationMode.Continue
                        else PromptGenerationMode.Normal,
                    )
                mRetryTarget = original.copy(targetMessageId = throwable.messageId)
                throwable.failure
            }

            else -> throwable
        }

    /**
     * 将生成异常映射为统一的失败对话框状态并按根因决定是否保留本次重试上下文。
     *
     * - 模型配置类错误引导前往模型设置，同时清理旧重试上下文；
     * - 瞬时/运行错误在存在有效恢复目标时开放弹窗内「重试」按钮；
     * - 附件或历史内容约束仅展示说明并提供关闭按钮。
     *
     * @param sessionId 当前会话 ID
     * @param throwable 捕获到的生成异常
     * @param fallbackMessageResId 兜底失败标题及默认提示资源 ID
     * @param inputDraft 失败后应保留在输入框中的草稿，为空时沿用当前页面草稿
     */
    private suspend fun presentGenerationFailure(
        sessionId: Long,
        throwable: Throwable,
        fallbackMessageResId: Int,
        inputDraft: String? = null,
    ) {
        val cause = resolveReplyFailure(sessionId, throwable)
        if (cause is AgentWaitingForUser) {
            clearReplyRetry()
            refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
            return
        }
        if (cause is UnsupportedToolCalling) {
            clearReplyRetry()
            if (cause.models.isEmpty()) AppViewEvent.PopupToastMessageByResId(R.string.agent_unsupported)
                .tryEmit()
            else AppViewEvent.PopupToastMessage(
                mContext.getString(
                    R.string.agent_unsupported_models,
                    cause.models.joinToString(", ")
                )
            ).tryEmit()
            refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
            return
        }
        val failure = cause.toGenerationFailurePresentation(
            context = mContext,
            fallbackMessageResId = fallbackMessageResId,
        ) ?: return
        // 仅瞬时/运行失败且当前存在同会话重试快照时开放弹窗重试，其余失败立即清理。
        val canRetry =
            failure.action == GenerationFailureAction.Retry && mRetryTarget?.sessionId == sessionId
        if (!canRetry) {
            mRetryTarget = null
        }
        val guide = failure.modelSettingsGuide
        // 无法原地重试但存在模型配置引导时，直接复用配置引导弹窗状态，避免主次动作倒挂。
        val shouldGuideModelSettingsOnly =
            guide != null && (failure.action == GenerationFailureAction.ConfigureModel || !canRetry)
        val dialogState = if (shouldGuideModelSettingsOnly) {
            guide.toChatDialogState()
        } else {
            ChatDialogState.GenerationFailure(
                title = mContext.getString(fallbackMessageResId),
                message = failure.message,
                canRetry = canRetry,
                showModelSettings = guide != null,
            )
        }
        val currentDraft =
            inputDraft ?: getOrNull<ChatUiState.Normal>()?.conversationState?.inputDraft.orEmpty()
        mHasForegroundAgentFailureDialog = mLastGenerationUsedAgent
        refreshUiState(
            sessionId = sessionId,
            inputDraft = currentDraft,
            generationState = ChatGenerationState.Failed(
                message = failure.message,
                canRetryReply = canRetry,
            ),
            dialogState = dialogState,
        )
    }

    /** 将单聊重试目标映射为对应的失败标题资源。 */
    private fun ChatReplyRetryTarget.fallbackFailureResId(): Int = when {
        isUserImpersonation -> R.string.impersonation_failed
        generationMode == PromptGenerationMode.Regenerate -> R.string.regenerate_failed
        generationMode == PromptGenerationMode.Continue -> R.string.continue_generation_failed
        else -> R.string.generation_failed
    }

    /**
     * 外部停止只取消应用任务，仍在等待它的页面需要释放本地生成标记。
     * @param sessionId 被取消任务所属的会话。
     */
    private suspend fun releaseCancelledAgentWait(sessionId: Long) {
        // 让立即取消的任务也完成 Job 登记。离页或本页主动取消时由原入口收尾。
        yield()
        if (mSessionId != sessionId || mGenerationJob !== currentCoroutineContext()[Job]) return
        val ui = getOrNull<ChatUiState.Normal>() ?: return
        if (ui.conversationState.generationState !is ChatGenerationState.Requesting) return
        // 只撤下本轮等待，保留最新消息、草稿和其他页面新开的运行面板。
        clearReplyRetry()
        ui.copy(
            conversationState = ui.conversationState.copy(generationState = ChatGenerationState.Idle),
        ).setup()
    }

    /** 丢弃旧恢复目标，同时撤下仍显示在失败状态中的重试标记。 */
    private fun clearReplyRetry() {
        mRetryTarget = null
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val failed =
            uiState.conversationState.generationState as? ChatGenerationState.Failed ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                generationState = failed.copy(
                    canRetryReply = false,
                ),
            ),
        ).setup()
    }

    /** 结束页面时释放本 ViewModel 拥有的未提交图片。 */
    override fun onCleared() {
        clearReplyRetry()
        super.onCleared()
        CoroutineScope(Dispatchers.IO).launch { mImageCoordinator.releaseDrafts() }
    }

    private val mPersonas by inject<UserPersonaRepository>()
    private val mReplyPreparer by inject<ChatReplyPreparer>()
    private val mSummaryGenerator by inject<ChatSummaryGenerator>()
    private val mPromptPresets by inject<PromptPresetRepository>()
    private val mImageCapabilities by inject<ImageInputCapabilityResolver>()
    private val mImageRuntime by inject<MessageImageRuntime>()
    private val mImageCaptions by inject<ImageCaptionEditor>()
    private val mImageCoordinator by lazy {
        MessageImageCoordinator(
            mRuntime = mImageRuntime,
            mFiles = mFileRepository,
            mCaptions = mImageCaptions,
            mOnCaptionSaved = ::onCaptionSaved,
            mChanged = { state ->
                getOrNull<ChatUiState.Normal>()?.copy(imageState = state)?.setup()
            },
        )
    }

    /**
     * 只同步当前会话的持久化摘要，避免覆盖未提交的设置草稿。
     *
     * @param summary 修改历史图片说明后仍然有效的摘要和消息边界。
     */
    private fun onCaptionSaved(summary: CaptionEditSummary) {
        val current = getOrNull<ChatUiState.Normal>() ?: return
        if (current.page != ChatPage.Conversation) return
        if (summary.conversation != ConversationRef.Single(current.session.id)) return
        val editor =
            SummaryEditorState(saved = summary.saved, latestMessageId = summary.latestMessageId)
        publishSummaryEditor(
            state = current.copy(
                session = current.session.copy(
                    summarize = summary.saved.content,
                    canResummarize = editor.canResummarize,
                ),
            ),
            editor = editor,
        )
    }

    /** 打开独立范围编辑器，父页面未保存的表单继续由当前 ViewModel 持有。 */
    @UiIntentObserver(ChatUiIntent.OpenMemory::class)
    private fun onOpenMemory() {
        val state = getOrNull<ChatUiState.Normal>() ?: return
        AppViewEvent.StartActivity(
            MemoryEditActivity::class.java,
            MemoryEditActivity.extras(MemoryTarget.Chat(state.session.id)),
        ).tryEmit()
    }

    /**
     * 立即切换当前单聊是否继承角色通用记忆，不依赖设置页保存按钮提交。
     *
     * @param intent 包含目标继承状态的开关意图。
     */
    @UiIntentObserver(ChatUiIntent.ToggleInheritCharacterMemory::class)
    private suspend fun onToggleInheritCharacterMemory(
        intent: ChatUiIntent.ToggleInheritCharacterMemory,
    ) {
        updateSessionMemorySettings(inherit = intent.enabled, autoRecall = null)
    }

    /**
     * 立即切换当前单聊是否在回复前自动召回记忆，关闭后 Agent 仍可通过工具主动读取。
     *
     * @param intent 包含目标自动召回状态的开关意图。
     */
    @UiIntentObserver(ChatUiIntent.ToggleAutoRecallMemory::class)
    private suspend fun onToggleAutoRecallMemory(
        intent: ChatUiIntent.ToggleAutoRecallMemory,
    ) {
        updateSessionMemorySettings(inherit = null, autoRecall = intent.enabled)
    }

    /** 将单聊记忆策略即时写入数据库并同步刷新设置状态，不影响未保存表单草稿基线。 */
    private suspend fun updateSessionMemorySettings(
        inherit: Boolean?,
        autoRecall: Boolean?,
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.loadState != ChatLoadState.None || mIsGenerating) return
        val sessionId = mSessionId ?: return
        val nextInherit = inherit ?: uiState.settingsState.inheritCharacterMemory
        val nextRecall = autoRecall ?: uiState.settingsState.autoRecallMemory
        // 仅更新会话表中的两个记忆开关列，避免回写未提交的设置草稿。
        try {
            withContext(Dispatchers.IO) {
                mMemoryRepository.updateSettings(
                    target = MemoryTarget.Chat(sessionId),
                    inherit = nextInherit,
                    recall = nextRecall,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            AppViewEvent.PopupToastMessageByResId(R.string.memory_failed).tryEmit()
            return
        }
        val latest = getOrNull<ChatUiState.Normal>() ?: return
        latest.copy(
            session = latest.session.copy(
                inheritCharacterMemory = nextInherit,
                autoRecallMemory = nextRecall,
            ),
            settingsState = latest.settingsState.copy(
                inheritCharacterMemory = nextInherit,
                autoRecallMemory = nextRecall,
            ),
        ).setup()
    }

    /**
     * 核对宿主要打开的保存器是否仍属于当前图片。
     * @param metadata 图片准备完成时产生的元数据。
     * @return 当前宿主是否可以启动此请求。
     */
    internal fun claimImageSave(metadata: ImageExportMetadata): Boolean =
        mImageCoordinator.claimSave(metadata)

    /**
     * 图片选择、编辑与查看共用一套状态；生成过程中禁止修改待发送附件。
     *
     * @param intent 包含用户图片操作的页面意图。
     */
    @UiIntentObserver(ChatUiIntent.ImageAction::class)
    private suspend fun onImageAction(intent: ChatUiIntent.ImageAction) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val action = intent.action
        val shouldBlockImageMutation = mImageCoordinator.state.loadState.isBusy
            && (action is MessageImageAction.Choose
            || action is MessageImageAction.Remove
            || action is MessageImageAction.Move)
        if (shouldBlockImageMutation) return
        val shouldBlockImageActionDuringGeneration =
            (mIsGenerating || mSummaryJob?.isActive == true)
                && action !is MessageImageAction.Load
                && action !is MessageImageAction.RegisterDisplay
                && action !is MessageImageAction.ReleaseDisplay
                && action !is MessageImageAction.Preview
                && action !is MessageImageAction.PreviewMarkdown
                && action != MessageImageAction.ClosePreview
                && action != MessageImageAction.CopyMarkdownRef
                && action != MessageImageAction.Save
                && action !is MessageImageAction.SaveResult
        if (shouldBlockImageActionDuringGeneration) return
        // 复制任务独立于串行 Intent 收集，取消按钮才能及时结束云端读取。
        when (action) {
            is MessageImageAction.Picked -> {
                if (mImageCoordinator.state.loadState.isBusy) return
                viewModelScope.launch { mImageCoordinator.handle(action) }
            }

            // 识图等待不占用意图队列，用户仍可关闭面板取消请求。
            CaptionAction.Recognize -> viewModelScope.launch { mImageCoordinator.handle(action) }

            MessageImageAction.CancelProcessing -> mImageCoordinator.cancelProcessing()

            is MessageImageAction.Choose -> {
                mImageCoordinator.choose(action.editing)
                ChatViewEvent.PickImages.tryEmit()
            }

            MessageImageAction.CopyMarkdownRef -> mImageCoordinator.copyMarkdownReference()
                ?.let { reference ->
                    ChatViewEvent.CopyText(reference).tryEmit()
                }

            // 在线图先下载再唤起保存器，等待期间不能阻塞停止生成和关闭预览。
            MessageImageAction.Save -> viewModelScope.launch {
                val metadata = mImageCoordinator.beginSave() ?: return@launch
                ChatViewEvent.SaveImage(metadata).emit()
            }

            else -> mImageCoordinator.handle(action)
        }
    }

    private val mChatRepository by inject<ChatRepository>()
    private val mWritingRuntime by inject<UserWritingRuntime>()
    private var mWritingReasoning = ""
    private var mActiveWritingToken: Any? = null
    private val mCharacterRepository by inject<CharacterRepository>()
    private val mLorebookRepository by inject<LorebookRepository>()
    private val mMemoryRepository by inject<MemoryRepository>()
    private val mLLMRepository by inject<LLMRepository>()
    private val mProviderSelectionResolver by inject<LLMProviderSelectionResolver>()
    private val mFileRepository by inject<FileRepository>()
    private val mExampleDialogueBehaviorProvider by inject<ExampleDialogueBehaviorProvider>()
    private val mRegexRepository by inject<RegexScriptRepository>()
    private val mRegexProcessor by inject<RegexMessageProcessor>()
    private val mChatArchiveRepository by inject<ChatArchiveRepository>()
    private val mContext by inject<Context>()
    private val mBackgrounds by inject<PageBackgroundProvider>()

    /** 加载页与会话页共享角色背景标识，不等待消息和世界书读取完成。 */
    private val mBackgroundCharacterId = MutableStateFlow<Long?>(null)

    /** 确认角色后订阅最终所属背景，不等待消息和世界书，也不先展示其他来源的图片。 */
    val backgroundFlow by lazy {
        mBackgrounds.observeChat(mBackgroundCharacterId.filterNotNull())
    }

    /** 当前页面绑定的会话 ID，初始化成功后在页面生命周期内保持不变。 */
    private var mUnloadedNewerMessageCount = 0
    private var mSearchAnchorId: Long? = null
    private var mSessionId: Long? = null
    private var mMessageEditPolicy = MessageEditPolicy()

    /** 当前大模型生成任务协程 Job，用于防止并发重复请求及响应用户的停止生成操作。 */
    private var mGenerationJob: Job? = null
    private val mIsGenerating: Boolean
        get() = mGenerationJob?.isCompleted == false || mAgentPanelState.running


    /** 首次页面读取任务，加载期间返回时取消。 */
    private var mInitialLoadJob: Job? = null

    /** 后台自动总结任务协程 Job，与主正文生成分开调度、取消与收尾。 */
    private var mSummaryJob: Job? = null

    private val mSummaryBudgetRetry = SummaryBudgetRetry()

    /** 用户主动触发的对话归档导出任务 Job；运行期间阻止页面退出以防写入不完整文件。 */
    private var mChatExportJob: Job? = null

    /** 用于互斥串行化摘要任务的启动、替换与取消，防止并发总结导致 UI 状态混乱。 */
    private val mSummaryJobMutex = Mutex()

    /** 仅暴露当前流式生成的快照供 UI 刷新读取；生成协程本身是唯一的写入者和最终收尾提交者。 */
    private var mActiveStreamingGeneration: ActiveStreamingGeneration? = null

    /** 最近一次实际发送给模型请求的 Prompt 检查报告，供调试及 Prompt 检查器对话框读取。 */
    private var mLastPromptInspection: PromptInspection? = null

    /** 当前消息窗口最早记录的稳定分页游标。 */
    private var mOldestLoadedMessageCursor: ChatMessageCursor? = null

    /** 分页消息执行 Display Regex 与 UI 映射所需的会话快照。 */
    private var mMessageDisplayContext: ChatMessageDisplayContext? = null

    /** 摘要输入快照及版本栈只在 ViewModel 内持有。 */
    private var mSummaryEditor = SummaryEditorState()
    private val mLocalNetworkPermissionStore by inject<LocalNetworkPermissionStore>()
    private var mLocalNetworkAccess = LocalNetworkAccess.Available
    private var mHasExplicitLocalNetworkProvider = false

    /** 页面和编辑基线在加载后一起发布。 */
    private data class LoadedChat(
        val state: ChatUiState.Normal,
        val summaryEditor: SummaryEditorState,
        val hasExplicitLocalNetworkProvider: Boolean,
    )

    /**
     * 校验会话参数并进入独立加载态，首次读取完成后发布正常页面。
     *
     * 处理流程：
     * - 校验传入的会话 ID 有效性，无效时弹出 Toast 并结束页面。
     * - 从数据库加载会话基础信息、角色人设、历史消息及世界书列表。
     * - 首次读取成功后记录最近打开的单聊角色，供新建单聊页默认预选。
     * - 首次读取独立运行，加载期间返回可以取消读取并结束页面。
     *
     * @param intent 包含 sessionId 的初始化意图
     */
    @UiIntentObserver(ChatUiIntent.Init::class)
    private fun onInit(intent: ChatUiIntent.Init) {
        if (!isStateOf<ChatUiState.None>()) return
        // 参数有效后才进入加载态，避免无效会话短暂展示进度。
        val sessionId = intent.sessionId?.toLongOrNull()
        if (sessionId == null) {
            finishWithToast(R.string.invalid_session_id)
            return
        }
        mSessionId = sessionId
        mSearchAnchorId = intent.searchMessageId
        // 释放串行 Intent 处理流程，让加载页面可以响应返回。
        ChatUiState.Loading.setup()
        mInitialLoadJob = viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                loadNormalState(sessionId = sessionId, inputDraft = "")
            }
            if (loaded == null) {
                finishWithToast(R.string.session_not_found)
                return@launch
            }
            // 完整会话状态准备好后再记录最近打开的单聊角色并开放交互。
            AppModel.lastChatCharacterId = loaded.state.character.id
            mSummaryEditor = loaded.summaryEditor
            mHasExplicitLocalNetworkProvider = loaded.hasExplicitLocalNetworkProvider
            loaded.state.withCurrentLocalNetworkState().setup()
            observeAgent(sessionId)
        }
    }

    /**
     * 同步系统局域网权限状态并刷新单聊顶部授权横幅。
     * @param intent 页面宿主上报的系统权限说明标记。
     */
    @UiIntentObserver(ChatUiIntent.LocalNetworkPermissionChanged::class)
    private suspend fun onLocalNetworkPermissionChanged(
        intent: ChatUiIntent.LocalNetworkPermissionChanged,
    ) {
        // 权限回调可能先于页面初始化，加载完成后也使用这份快照。
        val access = mLocalNetworkPermissionStore.sync(showRationale = intent.showRationale)
        mLocalNetworkAccess = access
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        uiState.withCurrentLocalNetworkState().setup()
    }

    /**
     * 处理横幅上的局域网授权操作，交由宿主申请权限或打开系统设置。
     * @param intent 用户选择的授权入口。
     */
    @UiIntentObserver(ChatUiIntent.AllowLocalNetwork::class)
    private fun onAllowLocalNetwork(intent: ChatUiIntent.AllowLocalNetwork) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val banner = uiState.providerBannerState as? ProviderBannerState.LocalNetworkPermission
            ?: return
        ChatViewEvent.RequestLocalNetworkAccess(
            openSettings = intent.openSettings || banner.openSettings,
        ).tryEmit()
    }

    /**
     * 页面从后台恢复或重新可见时的刷新处理。
     *
     * 保持当前的输入草稿、当前子页面（对话/设置）、对话框、生成中状态、
     * 正在编辑的消息草稿及已展开的思考块状态，重新从数据库载入最新数据并刷新。
     */
    @UiIntentObserver(ChatUiIntent.Resume::class)
    private suspend fun onResume() {
        // 下载可能恰好在 Activity 重建期间完成，只补发尚未被系统选择器接手的事件。
        mImageCoordinator.pendingSaveLaunch?.let { ChatViewEvent.SaveImage(it).emit() }
        val panelSessionId = mSessionId
        if (panelSessionId != null && mAgentPanelState.settingsLoaded && mAgentPanelState.enabled) {
            val refreshedPanel = withContext(Dispatchers.IO) {
                mAgentCoordinator.load(
                    ConversationRef.Single(panelSessionId),
                    mAgentPanelState,
                    settings = true
                )
            }
            updateAgentPanel(refreshedPanel, preserveLocalUi = true)
        }
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (mSummaryJob?.isActive == true || uiState.dialogState == ChatDialogState.Saving) return
        val sessionId = mSessionId ?: return
        // 异步从数据库重新加载最新的正常页面状态（保留当前页面的草稿与展开状态）
        val loaded = withContext(Dispatchers.IO) {
            loadNormalState(
                sessionId = sessionId,
                inputDraft = uiState.conversationState.inputDraft,
                page = uiState.page,
                loadState = uiState.loadState,
                generationState = uiState.conversationState.generationState,
                expandedThinkBlockIds = uiState.conversationState.expandedThinkBlockIds,
                editingMessageId = uiState.conversationState.editingMessageId,
                editingMessageDraft = uiState.conversationState.editingMessageDraft,
                dialogState = uiState.dialogState,
                messageLimit = uiState.conversationState.messages.size.coerceAtLeast(
                    MESSAGE_PAGE_SIZE
                ),
            )
        }
        // 若会话已被删除，则取消任务并结束页面
        if (loaded == null) {
            mGenerationJob?.cancel()
            ChatUiState.finished(uiStateFlow.value).setup()
            return
        }
        val refreshed = loaded.state
        val current = getOrNull<ChatUiState.Normal>() ?: return
        if (current.page != ChatPage.Settings) mSummaryEditor = loaded.summaryEditor
        mHasExplicitLocalNetworkProvider = loaded.hasExplicitLocalNetworkProvider
        val settingsState = if (current.page == ChatPage.Settings) {
            val regexSummary = withContext(Dispatchers.IO) {
                mRegexRepository.summary(RegexDestination(RegexOwnerType.Chat, sessionId))
            }
            current.settingsState
                .withRefreshedPersona(refreshed.settingsState)
                .copy(regexSummary = regexSummary)
        } else refreshed.settingsState
        // 人设刷新可能挂起，发布前保留用户最新的草稿、提示及弹窗状态。
        val latest = getOrNull<ChatUiState.Normal>() ?: return
        refreshed.copy(
            agentState = mAgentPanelState,
            imageState = mImageCoordinator.state,
            settingsState = settingsState,
            conversationState = refreshed.conversationState.copy(
                summaryBudgetNoticeResId = latest.conversationState.summaryBudgetNoticeResId,
                inputDraft = latest.conversationState.inputDraft,
                writingState = latest.conversationState.writingState,
                generationState = latest.conversationState.generationState,
            ),
            dialogState = latest.dialogState.resolveExportDialogState(
                isExportActive = mChatExportJob?.isActive == true,
            ),
        ).withCurrentLocalNetworkState().setup()
    }

    /** 历史定位后继续向较新消息分页，保留现有历史窗口与阅读位置。 */
    @UiIntentObserver(ChatUiIntent.LoadNewerMessages::class)
    private suspend fun onLoadNewerMessages() {
        val state = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val displayContext = mMessageDisplayContext ?: return
        val lastId = state.conversationState.messages.lastOrNull()?.id?.toLongOrNull() ?: return
        if (!state.conversationState.canLoadNewerMessages || state.conversationState.historyLoadState.isBusy) return
        state.copy(conversationState = state.conversationState.copy(historyLoadState = MessageHistoryLoadState.LoadingNewer))
            .setup()
        // 分页只转换新窗口，避免重新执行全部已展示正文的 Display 处理。
        try {
            val loaded = withContext(Dispatchers.IO) {
                val page = mChatRepository.getMessagePageAfter(sessionId, lastId, MESSAGE_PAGE_SIZE)
                    ?: return@withContext null
                val items = page.messages.toDisplayMessageItems(
                    context = displayContext,
                    messageImages = page.messageImages,
                    newerMessageCount = page.newerMessageCount,
                ) ?: return@withContext null
                items to page
            }
            val current = getOrNull<ChatUiState.Normal>() ?: return
            mUnloadedNewerMessageCount = loaded?.second?.newerMessageCount ?: 0
            val ids = current.conversationState.messages.mapTo(HashSet()) { it.id }
            current.copy(
                conversationState = current.conversationState.copy(
                    messages = current.conversationState.messages + loaded?.first.orEmpty()
                        .filterNot { it.id in ids },
                    canLoadNewerMessages = loaded?.second?.canLoadNewerMessages ?: false,
                    historyLoadState = MessageHistoryLoadState.None,
                ),
            ).setup()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AppViewEvent.PopupToastMessageByResId(R.string.content_search_error).tryEmit()
        } finally {
            val current = getOrNull<ChatUiState.Normal>()
            current?.copy(conversationState = current.conversationState.copy(historyLoadState = MessageHistoryLoadState.None))
                ?.setup()
        }
    }

    /**
     * 用户到达已加载的最新消息后退出搜索定位，保留现有窗口与草稿。
     *
     * @param intent 产生滚动事件时的尾消息 ID，用于排除分页或刷新前的过期事件。
     */
    @UiIntentObserver(ChatUiIntent.ReachLatestMessage::class)
    private fun onReachLatestMessage(intent: ChatUiIntent.ReachLatestMessage) {
        val state = getOrNull<ChatUiState.Normal>() ?: return
        val conversation = state.conversationState
        val shouldKeepSearchAnchor = conversation.searchAnchorMessageId == null
            || conversation.canLoadNewerMessages
            || conversation.historyLoadState.isLoadingNewer
            || conversation.messages.lastOrNull()?.id != intent.messageId
        if (shouldKeepSearchAnchor) return
        mSearchAnchorId = null
        state.copy(conversationState = conversation.copy(searchAnchorMessageId = null)).setup()
    }

    /** 点击返回按钮时重新加载最新窗口并恢复自动跟随。 */
    @UiIntentObserver(ChatUiIntent.ReturnToLatest::class)
    private suspend fun onReturnToLatest() {
        if (!isStateOf<ChatUiState.Normal>()) return
        mSearchAnchorId = null
        refreshUiState(sessionId = mSessionId ?: return)
    }

    /**
     * 用户滚动到当前消息窗口顶部时向前加载一页历史消息。
     *
     * - 使用创建时间和消息 ID 组成的稳定游标，避免同时间消息跨页重复。
     * - 新页面只执行自身消息的 Display Regex 与展示模型转换。
     * - 合并时以最新 UiState 为准，避免覆盖流式内容等并发内存更新。
     */
    @UiIntentObserver(ChatUiIntent.LoadOlderMessages::class)
    private suspend fun onLoadOlderMessages() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val cursor = mOldestLoadedMessageCursor ?: return
        val displayContext = mMessageDisplayContext ?: return
        if (!uiState.conversationState.canLoadOlderMessages
            || uiState.conversationState.historyLoadState.isBusy
        ) return

        // 先发布加载标记，拦截顶部滚动在同一页内重复触发
        uiState.copy(conversationState = uiState.conversationState.copy(historyLoadState = MessageHistoryLoadState.LoadingOlder))
            .setup()
        val loadedPage = try {
            withContext(Dispatchers.IO) {
                val page = mChatRepository.getMessagePageBefore(
                    sessionId = sessionId,
                    beforeCreateTime = cursor.createTime,
                    beforeMessageId = cursor.messageId,
                    pageSize = MESSAGE_PAGE_SIZE,
                )
                LoadedChatMessagePage(
                    items = page.messages.toDisplayMessageItems(
                        context = displayContext,
                        newerMessageCount = mUnloadedNewerMessageCount + uiState.conversationState.messages.size,
                        messageImages = page.messageImages,
                    ) ?: return@withContext null,
                    cursor = page.messages.firstOrNull()?.toChatMessageCursor(),
                    canLoadOlderMessages = page.canLoadOlderMessages,
                    totalMessageCount = page.totalMessageCount,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (loadedPage == null) {
            val currentState = getOrNull<ChatUiState.Normal>() ?: return
            currentState.copy(
                conversationState = currentState.conversationState.copy(historyLoadState = MessageHistoryLoadState.None),
            ).setup()
            return
        }

        // 保留加载期间可能更新的尾部消息，并按 ID 防御性去重
        val currentState = getOrNull<ChatUiState.Normal>() ?: return
        val existingIds = currentState.conversationState.messages.mapTo(mutableSetOf()) { it.id }
        val olderItems = loadedPage.items.filterNot { it.id in existingIds }
        mOldestLoadedMessageCursor = loadedPage.cursor ?: cursor
        currentState.copy(
            session = currentState.session.copy(messageCount = loadedPage.totalMessageCount),
            conversationState = currentState.conversationState.copy(
                messages = olderItems + currentState.conversationState.messages,
                canLoadOlderMessages = loadedPage.canLoadOlderMessages,
                historyLoadState = MessageHistoryLoadState.None,
            ),
        ).setup()
    }

    /**
     * 处理返回键事件。
     *
     * 拦截与响应逻辑：
     * - 加载期间取消首次读取，保留加载画面并结束页面。
     * - 若当前正在导出聊天记录，拦截退出并提示正在导出。
     * - 设置页先关闭非阻塞弹窗，再检查未保存修改；进度弹窗期间禁止离开。
     * - 离开对话页时收尾普通流式任务，Agent 留在应用作用域继续执行。
     */
    @UiIntentObserver(ChatUiIntent.Back::class)
    private suspend fun onBack() {
        val uiState = uiStateFlow.value
        if (uiState !is ChatUiState.Normal && uiState !is ChatUiState.Loading) return
        if (mChatExportJob?.isActive == true) {
            AppViewEvent.PopupToastMessageByResId(R.string.chat_export_in_progress).tryEmit()
            return
        }
        if (uiState is ChatUiState.Normal && uiState.dialogState is ChatDialogState.ConfirmSummaryBudgetIncrease) {
            onDismissDialog()
            return
        }
        if (uiState is ChatUiState.Normal && uiState.dialogState.isBlocking()) return
        if (uiState is ChatUiState.Normal && uiState.page == ChatPage.Settings) {
            requestCloseSettings(uiState = uiState, dismissOpenDialog = true)
            return
        }
        // 等待读取和生成任务退出，防止结束态被迟到的结果覆盖。
        mInitialLoadJob?.cancelAndJoin()
        cancelActiveGeneration(stopAgent = false)
        ChatUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 更新对话输入框中的草稿文本。
     *
     * @param intent 包含最新输入文本的意图
     */
    @UiIntentObserver(ChatUiIntent.ChangeInputDraft::class)
    private suspend fun onChangeInputDraft(intent: ChatUiIntent.ChangeInputDraft) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (mIsGenerating) return
        if (intent.value == uiState.conversationState.inputDraft) return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                inputDraft = intent.value,
            )
        ).setup()
    }

    /**
     * 发送用户消息并触发角色回复生成。
     *
     * 核心业务流程：
     * - 检查输入框：若为空则尝试使用全局配置的空消息替换词；若仍为空则视为“继续/续写上一轮”。
     * - 防止并发：若已有生成任务在运行则拒绝请求并 Toast 提示。
     * - 正则处理：对用户原始输入执行 UserInput 阶段的 Source 正则替换。
     * - 消息入库：以 User 来源将消息持久化至数据库。
     * - 构建 Prompt：收集人设、世界书、摘要、最新上下文等组装模型请求，并记录调试检查报告。
     * - 调用模型：根据全局开关决定采用流式（[generateStreaming]）或非流式（[generateOnce]）生成。
     * - 自动总结：生成完成后检测未总结消息量，达到阈值时自动触发增量总结。
     */
    @UiIntentObserver(ChatUiIntent.SendMessage::class)
    private suspend fun onSendMessage() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        if (!ensureProviderConfigured(sessionId, uiState.character.id)) return
        if (mImageCoordinator.state.loadState.isBusy) return
        val images = mImageCoordinator.draftInputs()
        val templates = try {
            mPromptPresets.getActiveSnapshot()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            AppViewEvent.PopupToastMessageByResId(R.string.prompt_template_failed).tryEmit()
            return
        }
        val rawInput = uiState.conversationState.inputDraft.trim()
            .ifBlank { if (images.isEmpty()) templates.replaceEmptyMessagePrompt.trim() else "" }
        // 若最终输入为空，退化为续写角色消息
        if (rawInput.isBlank() && images.isEmpty()) {
            continueLastAssistantMessage(sessionId, templates)
            return
        }
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
            return
        }

        // 发送流程不使用 CoreViewModel 的状态回滚式任务队列，因为流式停止时需要保留 partial 内容。
        mHasForegroundAgentFailureDialog = false
        clearReplyRetry()
        mGenerationJob = viewModelScope.launch {
            var committed = false
            runCatching {
                val agentEnabled = checkCharacterToolSupportIfEnabled(
                    sessionId = sessionId,
                    hasDraftImages = images.isNotEmpty(),
                )
                // 在任何输入转换之前固定身份，读取失败也走发送流程的错误处理。
                val persona = mPersonas.resolveChat(sessionId) ?: return@runCatching
                // 执行用户输入端 Source 正则
                val input = withContext(Dispatchers.IO) {
                    applyUserRegex(sessionId, rawInput, personaOverride = persona)
                }
                if (rawInput.isNotBlank() && input.isBlank() && images.isEmpty()) {
                    AppViewEvent.PopupToastMessageByResId(R.string.group_chat_input_filtered)
                        .tryEmit()
                    return@launch
                }
                clearEditingForGeneration()
                // 将用户消息写入数据库，压缩引起的新增图片哈希变化同步改写到正文引用中
                val (target, agent) = mImageCoordinator.submitWithRewrites { finalInputs, hashRewrites ->
                    val finalContent = MarkdownImageUri.rewriteLocalHashes(input, hashRewrites)
                    // 提交期间独占会话，阻止另一页面同时恢复即将被替换的旧提问。
                    val messageWithImages =
                        mGenerationActivities.withActivity(ConversationRef.Single(sessionId)) {
                            mChatRepository.createUserMessageWithImages(
                                sessionId = sessionId,
                                content = finalContent,
                                images = finalInputs.filterIsInstance<MessageImageInput.Prepared>(),
                            )
                        }
                    val target = ChatReplyRetryTarget(
                        sessionId = sessionId,
                        generationMode = PromptGenerationMode.Normal,
                        triggerUserMessageId = messageWithImages.key.messageId,
                    )
                    mRetryTarget = target
                    committed = true
                    clearSentDraft()
                    // 用户消息和附件已经落库，在提交区间内登记回复，再让页面进入可取消的等待。
                    target to runCatching {
                        startAgentReply(
                            target,
                            templates,
                            persona,
                            enabled = agentEnabled
                        )
                    }
                }
                // 清空草稿并将 UI 切换至“请求中”状态
                refreshUiState(
                    sessionId = sessionId,
                    inputDraft = "",
                    generationState = ChatGenerationState.Requesting,
                )
                executeReply(target, agent.getOrThrow(), templates, persona)
                clearReplyRetry()
                // 回复和它触发的摘要复用同一模板及身份，期间切换只影响后续操作。
                maybeAutoSummarize(sessionId, templates, persona)
            }.onFailure { throwable ->
                // 异常处理：通过统一失败对话框展示原因与对应动作
                presentGenerationFailure(
                    sessionId = sessionId,
                    throwable = throwable,
                    fallbackMessageResId = R.string.generation_failed,
                    inputDraft = if (committed) "" else uiState.conversationState.inputDraft,
                )
            }
        }
    }

    /**
     * 响应用户点击“停止生成”按钮。
     *
     * 取消当前的生成协程，等待其 NonCancellable 收尾块完成部分内容落库，并将 UI 恢复至 Idle 状态。
     */
    @UiIntentObserver(ChatUiIntent.StopGeneration::class)
    private suspend fun onStopGeneration() {
        if (!isStateOf<ChatUiState.Normal>()) return
        val sessionId = mSessionId ?: return
        mHasForegroundAgentFailureDialog = false
        if (!cancelActiveGeneration()) {
            val current = getOrNull<ChatUiState.Normal>() ?: return
            if (current.conversationState.generationState == ChatGenerationState.Idle) return
        }
        refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
    }

    /**
     * 取消当前模型生成任务并等待其安全收尾。
     *
     * 使用 [Job.cancelAndJoin] 确保生成协程在其 finally 块（包含 NonCancellable）
     * 中完成唯一一次原子持久化提交后，本方法才返回。
     *
     * @return 若有活跃任务被取消返回 true，否则返回 false
     */
    private suspend fun cancelActiveGeneration(stopAgent: Boolean = true): Boolean {
        val agentStopped = stopAgent && mSessionId?.let {
            mAgentCoordinator.stopActive(ConversationRef.Single(it))
        } == true
        clearReplyRetry()
        val job = mGenerationJob ?: return agentStopped
        if (job.isCompleted) return agentStopped
        job.cancelAndJoin()
        return true
    }

    /**
     * 重新生成最后一条角色回复。
     */
    @UiIntentObserver(ChatUiIntent.RegenerateLast::class)
    private suspend fun onRegenerateLast() {
        if (!isStateOf<ChatUiState.Normal>()) return
        val sessionId = mSessionId ?: return
        regenerateLastAssistantMessage(sessionId)
    }

    /**
     * 继续生成（续写）最后一轮对话。
     */
    @UiIntentObserver(ChatUiIntent.ContinueLast::class)
    private suspend fun onContinueLast() {
        if (!isStateOf<ChatUiState.Normal>()) return
        val sessionId = mSessionId ?: return
        continueLastAssistantMessage(sessionId)
    }

    /**
     * 触发“模仿用户发言（Impersonate）”。
     *
     * 按输出偏好生成聊天消息或直接续写输入框中的文字。
     */
    @UiIntentObserver(ChatUiIntent.ImpersonateUser::class)
    private suspend fun onImpersonateUser() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        if (mIsGenerating || mSummaryJob?.isActive == true) return
        if (uiState.dialogState.isBlocking() || mImageCoordinator.state.loadState.isBusy) return
        if (ImpersonationOutput.fromKey(AppModel.impersonationOutput) == ImpersonationOutput.Message) {
            generateUserImpersonation(sessionId)
            return
        }
        // 每次点击都以当前输入为续写起点，空输入则从头生成用户消息。
        startUserWriting(originalDraft = uiState.conversationState.inputDraft)
    }

    /** 仅在展开时将思考详情投影到页面状态，流式刷新保留用户的展开选择。 */
    @UiIntentObserver(ChatUiIntent.ToggleWritingReasoning::class)
    private fun onToggleWritingReasoning() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val writing = uiState.conversationState.writingState ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                writingState = writing.toggleReasoning(mWritingReasoning),
            )
        ).setup()
    }

    /**
     * 固定续写起点和生成令牌，启动不创建消息的代写任务。
     * @param originalDraft 本次点击时输入框中的文字快照。
     */
    private suspend fun startUserWriting(originalDraft: String) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        if (mIsGenerating || mSummaryJob?.isActive == true) return
        if (mImageCoordinator.state.loadState.isBusy) return
        if (!ensureProviderConfigured(sessionId, uiState.character.id)) return
        if (!saveSettingsBeforeGeneration(uiState)) return
        // 仅固定当前输入快照，生成期间以它为起点拼接累计增量。
        clearReplyRetry()
        mWritingReasoning = ""
        val token = Any()
        mActiveWritingToken = token
        clearEditingForGeneration()
        val current = getOrNull<ChatUiState.Normal>() ?: return
        mHasForegroundAgentFailureDialog = false
        current.copy(
            page = ChatPage.Conversation,
            dialogState = ChatDialogState.None,
            conversationState = current.conversationState.copy(
                generationState = ChatGenerationState.Requesting,
                writingState = ChatWritingState(),
            ),
        ).setup()
        // 与普通回复共用任务入口，停止后已返回的正文继续留在输入框中。
        val streaming = AppModel.streamEnabled
        mGenerationJob = viewModelScope.launch {
            runUserWriting(sessionId, originalDraft, token, streaming)
        }
    }

    /** 执行输入框代写，异常和取消均保留最后可用正文，世界书快照不在此提交。 */
    private suspend fun runUserWriting(
        sessionId: Long,
        originalDraft: String,
        token: Any,
        streaming: Boolean,
    ) {
        var failureDialog: ChatDialogState? = null
        var hasBody = false
        try {
            // 构建独立推理通道的 Prompt，未发送文字不创建任何数据库记录。
            val built = withContext(Dispatchers.IO) {
                mReplyPreparer.prepare(
                    sessionId,
                    PromptGenerationMode.Impersonate,
                    userWritingDraft = originalDraft
                )
            }
            mLastGenerationUsedAgent = false
            recordPromptInspection(built.inspection)
            mGenerationActivities.withActivity(ConversationRef.Single(sessionId)) {
                mWritingRuntime.generate(
                    provider = built.provider,
                    request = built.request,
                    routingSessionKey = "chat:$sessionId",
                    streaming = streaming,
                ).collect { progress ->
                    currentCoroutineContext().ensureActive()
                    if (mActiveWritingToken !== token) return@collect
                    hasBody = progress.body.isNotBlank()
                    updateUserWriting(originalDraft, progress)
                }
            }
            if (!hasBody) {
                failureDialog =
                    ChatDialogState.WritingFailure(mContext.getString(R.string.user_writing_no_body))
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            val failure = error.toGenerationFailurePresentation(
                context = mContext,
                fallbackMessageResId = R.string.impersonation_failed,
            )
            failureDialog = failure?.modelSettingsGuide?.toChatDialogState()
                ?: ChatDialogState.WritingFailure(
                    failure?.message ?: mContext.getString(R.string.impersonation_failed)
                )
        } finally {
            // 收尾只同步更新页面状态，取消任务时也保留已显示的正文。
            if (mActiveWritingToken === token) {
                finishUserWriting(failureDialog)
                mActiveWritingToken = null
            }
        }
    }

    /** 将模型累计正文映射成草稿，空正文阶段保持当前输入，推理只进入独立面板。 */
    private fun updateUserWriting(originalDraft: String, progress: UserWritingProgress) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val previous = uiState.conversationState.writingState ?: return
        mWritingReasoning = progress.reasoning
        val hasBody = progress.body.isNotBlank()
        val draft = if (hasBody) originalDraft + progress.body
        else uiState.conversationState.inputDraft
        // 原有文字不变，只追加模型正文；思考和显示阶段正则不进入待发送内容。
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                inputDraft = draft,
                generationState = ChatGenerationState.Streaming(messageId = null, content = ""),
                writingState = previous.withProgress(progress),
            )
        ).setup()
    }

    /** 统一隐藏状态栏并恢复编辑；失败原因通过对话框展示，等待用户关闭。 */
    private fun finishUserWriting(failureDialog: ChatDialogState?) {
        mWritingReasoning = ""
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        uiState.copy(
            dialogState = failureDialog ?: uiState.dialogState,
            conversationState = uiState.conversationState.copy(
                generationState = ChatGenerationState.Idle,
                writingState = null,
            )
        ).setup()
    }

    /** 发送提交后立即清空输入，避免停止操作重新展示已发送草稿。 */
    private fun clearSentDraft() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                inputDraft = "",
            )
        ).setup()
    }

    /**
     * 从指定消息处触发重生成。
     *
     * 目前仅支持重新生成最新的一条角色回复；若点击的不是最后一条角色消息，将提示用户。
     *
     * @param intent 包含目标消息 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.RegenerateFromMessage::class)
    private suspend fun onRegenerateFromMessage(intent: ChatUiIntent.RegenerateFromMessage) {
        if (!isStateOf<ChatUiState.Normal>()) return
        val sessionId = mSessionId ?: return
        val messageId = intent.messageId.toLongOrNull() ?: return
        val latestAssistantMessage = withContext(Dispatchers.IO) {
            mChatRepository.getLatestCharacterMessageBySessionId(sessionId)
        }
        if (latestAssistantMessage?.id != messageId) {
            AppViewEvent.PopupToastMessageByResId(R.string.only_latest_assistant_reply_regenerate)
                .tryEmit()
            return
        }
        regenerateLastAssistantMessage(sessionId)
    }

    /**
     * 从指定历史消息处创建独立的分支会话（Branching）。
     *
     * 业务流程：
     * - 拦截并发：生成中禁止分叉。
     * - 在数据库事务中截取截至该消息的历史记录，复制到全新会话中，并保留该边界处有效的摘要。
     * - 当前会话状态保持不变，通过 [ChatViewEvent.OpenSession] 一次性事件导航打开新会话。
     *
     * @param intent 包含分叉截断消息 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.BranchFromMessage::class)
    private suspend fun onBranchFromMessage(intent: ChatUiIntent.BranchFromMessage) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val messageId = intent.messageId.toLongOrNull() ?: return
        // 拦截并发生成
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
            return
        }
        uiState.copy(loadState = ChatLoadState.Saving).setup()
        val branchCreateTime = System.currentTimeMillis()
        // 异步在数据库中创建分支会话
        val branchId = try {
            withContext(Dispatchers.IO) {
                mChatRepository.createBranchSession(
                    sourceSessionId = sessionId,
                    throughMessageId = messageId,
                    title = branchCreateTime.toDefaultChatTitle(),
                    createTime = branchCreateTime,
                )
            }
        } catch (error: Exception) {
            // 文件或数据库失败统一回到可操作状态，协程取消仍向上传播。
            currentCoroutineContext().ensureActive()
            0L
        }
        // 处理分叉创建失败
        if (branchId == 0L) {
            AppViewEvent.PopupToastMessageByResId(R.string.branch_create_failed).tryEmit()
            refreshUiState(sessionId = sessionId)
            return
        }
        // 导航打开新分支会话
        ChatViewEvent.OpenSession(branchId.toString()).emit()
    }

    /** 打开当前会话的世界书快捷管理对话框。 */
    @UiIntentObserver(ChatUiIntent.ShowSessionLoreDialog::class)
    private fun onShowSessionLoreDialog() {
        if (mIsGenerating) return
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        val groups = uiState.lorebookState.groups
        uiState.copy(
            dialogState = ChatDialogState.SessionLorebook(
                query = "",
                visibleGroups = groups,
                enabledEntryIds = uiState.session.enabledLorebookEntryIds,
                showSelectedOnly = false,
            ),
        ).setup()
    }

    /**
     * 更新单聊快捷管理对话框中的世界书搜索词与过滤结果。
     * @param intent 用于过滤会话世界书名称、关键词或正文的搜索词。
     */
    @UiIntentObserver(ChatUiIntent.ChangeSessionLorebookDialogQuery::class)
    private fun onChangeSessionLorebookDialogQuery(
        intent: ChatUiIntent.ChangeSessionLorebookDialogQuery,
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.SessionLorebook ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                query = intent.value,
                visibleGroups = uiState.lorebookState.groups.filterForQuery(
                    query = intent.value,
                    selectedEntryIds = dialogState.enabledEntryIds.takeIf { dialogState.showSelectedOnly },
                ),
            ),
        ).setup()
    }

    /**
     * 切换单聊快捷管理对话框中的“仅看已启用”筛选状态。
     * @param intent 是否只显示当前会话已勾选的条目。
     */
    @UiIntentObserver(ChatUiIntent.ToggleSessionLorebookDialogSelectedOnly::class)
    private fun onToggleSessionLorebookDialogSelectedOnly(
        intent: ChatUiIntent.ToggleSessionLorebookDialogSelectedOnly,
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.SessionLorebook ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                showSelectedOnly = intent.selectedOnly,
                visibleGroups = uiState.lorebookState.groups.filterForQuery(
                    query = dialogState.query,
                    selectedEntryIds = dialogState.enabledEntryIds.takeIf { intent.selectedOnly },
                ),
            ),
        ).setup()
    }

    /**
     * 切换单聊快捷管理对话框草稿中的单个条目。
     * @param intent 待切换的会话世界书条目 ID。
     */
    @UiIntentObserver(ChatUiIntent.ToggleSessionLorebookDialogEntry::class)
    private fun onToggleSessionLorebookDialogEntry(
        intent: ChatUiIntent.ToggleSessionLorebookDialogEntry,
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.SessionLorebook ?: return
        // 校验条目归属有效世界书分组后再更新草稿，并按筛选态同步可见结果
        val entryExists = uiState.lorebookState.groups.any { group ->
            group.entries.any { entry -> entry.id == intent.entryId }
        }
        if (!entryExists) return
        val nextEnabledIds = dialogState.enabledEntryIds.toggle(intent.entryId)
        uiState.copy(
            dialogState = dialogState.copy(
                enabledEntryIds = nextEnabledIds,
                visibleGroups = if (dialogState.showSelectedOnly) {
                    uiState.lorebookState.groups.filterForQuery(
                        query = dialogState.query,
                        selectedEntryIds = nextEnabledIds,
                    )
                } else {
                    dialogState.visibleGroups
                },
            ),
        ).setup()
    }

    /**
     * 切换单聊快捷管理对话框草稿中的整个世界书分组。
     * @param intent 待整本切换的会话世界书 ID。
     */
    @UiIntentObserver(ChatUiIntent.ToggleSessionLorebookDialogGroup::class)
    private fun onToggleSessionLorebookDialogGroup(
        intent: ChatUiIntent.ToggleSessionLorebookDialogGroup,
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.SessionLorebook ?: return
        // 分组开关始终作用于完整分组，不受当前搜索结果裁剪影响
        val entryIds = uiState.lorebookState.groups
            .firstOrNull { it.lorebookId == intent.lorebookId }
            ?.entries
            ?.mapTo(mutableSetOf()) { it.id }
            .orEmpty()
        if (entryIds.isEmpty()) return
        val nextEnabledIds = dialogState.enabledEntryIds.toggleAll(entryIds)
        uiState.copy(
            dialogState = dialogState.copy(
                enabledEntryIds = nextEnabledIds,
                visibleGroups = if (dialogState.showSelectedOnly) {
                    uiState.lorebookState.groups.filterForQuery(
                        query = dialogState.query,
                        selectedEntryIds = nextEnabledIds,
                    )
                } else {
                    dialogState.visibleGroups
                },
            ),
        ).setup()
    }

    /** 打开单聊设置页的添加世界书弹窗，仅列出尚未启用的候选世界书。 */
    @UiIntentObserver(ChatUiIntent.ShowAddLorebooksDialog::class)
    private fun onShowAddLorebooksDialog() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        if (uiState.page != ChatPage.Settings) return
        val candidateGroups = uiState.lorebookState.groups.filter { it.enabledCount == 0 }
        if (candidateGroups.isEmpty()) return
        uiState.copy(
            dialogState = ChatDialogState.AddLorebooks(
                candidateGroups = candidateGroups,
                query = "",
                showSelectedOnly = false,
                visibleGroups = candidateGroups,
                selectedEntryIds = emptySet(),
            ),
        ).setup()
    }

    /**
     * 更新添加世界书弹窗中的搜索词并按未启用候选池过滤分组与条目。
     * @param intent 用于过滤未启用世界书候选项的搜索词。
     */
    @UiIntentObserver(ChatUiIntent.ChangeAddLorebooksQuery::class)
    private fun onChangeAddLorebooksQuery(intent: ChatUiIntent.ChangeAddLorebooksQuery) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.AddLorebooks ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                query = intent.value,
                visibleGroups = dialogState.candidateGroups.filterForQuery(
                    query = intent.value,
                    selectedEntryIds = dialogState.selectedEntryIds.takeIf { dialogState.showSelectedOnly },
                ),
            ),
        ).setup()
    }

    /**
     * 切换添加世界书弹窗中的“仅看已选”筛选状态。
     * @param intent 是否只显示弹窗内待添加的条目。
     */
    @UiIntentObserver(ChatUiIntent.ToggleAddLorebooksSelectedOnly::class)
    private fun onToggleAddLorebooksSelectedOnly(
        intent: ChatUiIntent.ToggleAddLorebooksSelectedOnly,
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.AddLorebooks ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                showSelectedOnly = intent.selectedOnly,
                visibleGroups = dialogState.candidateGroups.filterForQuery(
                    query = dialogState.query,
                    selectedEntryIds = dialogState.selectedEntryIds.takeIf { intent.selectedOnly },
                ),
            ),
        ).setup()
    }

    /**
     * 批量切换添加世界书弹窗中某本候选世界书下全部条目的待添加状态。
     * @param intent 待批量选中或取消选择的世界书 ID。
     */
    @UiIntentObserver(ChatUiIntent.ToggleAddLorebooksGroup::class)
    private fun onToggleAddLorebooksGroup(intent: ChatUiIntent.ToggleAddLorebooksGroup) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.AddLorebooks ?: return
        // 仅允许切换未启用候选池中的整本世界书
        val entryIds = dialogState.candidateGroups
            .firstOrNull { group -> group.lorebookId == intent.lorebookId }
            ?.entries
            ?.mapTo(mutableSetOf()) { entry -> entry.id }
            .orEmpty()
        if (entryIds.isEmpty()) return
        val nextSelectedIds = dialogState.selectedEntryIds.toggleAll(entryIds)
        uiState.copy(
            dialogState = dialogState.copy(
                selectedEntryIds = nextSelectedIds,
                visibleGroups = if (dialogState.showSelectedOnly) {
                    dialogState.candidateGroups.filterForQuery(
                        query = dialogState.query,
                        selectedEntryIds = nextSelectedIds,
                    )
                } else {
                    dialogState.visibleGroups
                },
            ),
        ).setup()
    }

    /**
     * 切换添加世界书弹窗中单个候选条目的待添加状态。
     * @param intent 待添加或从弹窗草稿移除的条目 ID。
     */
    @UiIntentObserver(ChatUiIntent.ToggleAddLorebooksEntry::class)
    private fun onToggleAddLorebooksEntry(intent: ChatUiIntent.ToggleAddLorebooksEntry) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.AddLorebooks ?: return
        // 校验目标条目属于未启用候选池后再更新草稿
        val entryExists = dialogState.candidateGroups.any { group ->
            group.entries.any { entry -> entry.id == intent.entryId }
        }
        if (!entryExists) return
        val nextSelectedIds = dialogState.selectedEntryIds.toggle(intent.entryId)
        uiState.copy(
            dialogState = dialogState.copy(
                selectedEntryIds = nextSelectedIds,
                visibleGroups = if (dialogState.showSelectedOnly) {
                    dialogState.candidateGroups.filterForQuery(
                        query = dialogState.query,
                        selectedEntryIds = nextSelectedIds,
                    )
                } else {
                    dialogState.visibleGroups
                },
            ),
        ).setup()
    }

    /** 确认将新勾选的世界书条目合并至当前单聊会话的启用集合。 */
    @UiIntentObserver(ChatUiIntent.ConfirmAddLorebooks::class)
    private suspend fun onConfirmAddLorebooks() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.AddLorebooks ?: return
        val sessionId = mSessionId ?: return
        if (dialogState.selectedEntryIds.isEmpty()) {
            uiState.copy(dialogState = ChatDialogState.None).setup()
            return
        }
        // 将本次新增条目与当前已启用条目合并后持久化，避免覆盖原有启用配置
        val validEntryIds = uiState.lorebookState.groups
            .flatMap { group -> group.entries }
            .mapTo(mutableSetOf()) { entry -> entry.id }
        val mergedIds = (uiState.session.enabledLorebookEntryIds + dialogState.selectedEntryIds)
            .intersect(validEntryIds)
        if (!saveSessionLorebookEntryIds(sessionId, mergedIds)) return
        refreshUiState(
            sessionId = sessionId,
            inputDraft = uiState.conversationState.inputDraft,
            generationState = uiState.conversationState.generationState,
            dialogState = ChatDialogState.None,
        )
    }

    /**
     * 切换当前会话中单个世界书条目的启用/禁用状态。
     *
     * @param intent 包含条目 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.ToggleSessionLoreEntry::class)
    private suspend fun onToggleSessionLoreEntry(intent: ChatUiIntent.ToggleSessionLoreEntry) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        val sessionId = mSessionId ?: return
        if (uiState.lorebookState.groups.none { group ->
                group.entries.any { chatLorebookEntryItem -> chatLorebookEntryItem.id == intent.entryId }
            }
        ) return
        val enabledIds = uiState.session.enabledLorebookEntryIds.toggle(intent.entryId)
        if (!saveSessionLorebookEntryIds(sessionId, enabledIds)) return
        refreshUiState(
            sessionId = sessionId,
            inputDraft = uiState.conversationState.inputDraft,
            generationState = uiState.conversationState.generationState,
        )
    }

    /**
     * 批量切换指定世界书分组下所有条目的启用/禁用状态。
     *
     * @param intent 包含世界书 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.ToggleSessionLorebook::class)
    private suspend fun onToggleSessionLorebook(intent: ChatUiIntent.ToggleSessionLorebook) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        val sessionId = mSessionId ?: return
        val group = uiState.lorebookState.groups
            .firstOrNull { it.lorebookId == intent.lorebookId } ?: return
        val entryIds = group.entries.map { it.id }.toSet()
        if (entryIds.isEmpty()) return
        val enabledIds = uiState.session.enabledLorebookEntryIds.toggleAll(entryIds)
        if (!saveSessionLorebookEntryIds(sessionId, enabledIds)) return
        refreshUiState(
            sessionId = sessionId,
            inputDraft = uiState.conversationState.inputDraft,
            generationState = uiState.conversationState.generationState,
        )
    }

    /**
     * 确认并保存快捷管理对话框中的世界书条目选择。
     */
    @UiIntentObserver(ChatUiIntent.ConfirmSessionLorebookSelection::class)
    private suspend fun onConfirmSessionLorebookSelection() {
        if (mIsGenerating) return
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? ChatDialogState.SessionLorebook ?: return
        val sessionId = mSessionId ?: return
        // 提交前剔除已经被删除的条目 ID，再一次性覆盖会话配置。
        val validEntryIds = uiState.lorebookState.groups
            .flatMap { it.entries }
            .mapTo(mutableSetOf()) { it.id }
        val enabledEntryIds = dialogState.enabledEntryIds.intersect(validEntryIds)
        if (!saveSessionLorebookEntryIds(sessionId, enabledEntryIds)) return
        refreshUiState(
            sessionId = sessionId,
            inputDraft = uiState.conversationState.inputDraft,
            generationState = uiState.conversationState.generationState,
            dialogState = ChatDialogState.None,
        )
    }

    /**
     * 切换至单聊设置页面（[ChatPage.Settings]）。
     */
    @UiIntentObserver(ChatUiIntent.OpenChatSettings::class)
    private suspend fun onOpenChatSettings() {
        // 生成或摘要占用会话时保留对话页，避免设置切换与正文提交并行。
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.page != ChatPage.Conversation) return
        if (mIsGenerating || mSummaryJob?.isActive == true) return
        if (uiState.dialogState.isBlocking()) return
        val sessionId = requireNotNull(mSessionId)
        val (agentPanel, regexSummary, freshSession) = withContext(Dispatchers.IO) {
            Triple(
                first = mAgentCoordinator.load(
                    ConversationRef.Single(sessionId),
                    mAgentPanelState,
                    settings = true,
                ),
                second = mRegexRepository.summary(RegexDestination(RegexOwnerType.Chat, sessionId)),
                third = mChatRepository.getSessionById(sessionId),
            )
        }
        val syncedSession = if (freshSession != null) {
            uiState.session.copy(
                inheritCharacterMemory = freshSession.inheritCharacterMemory,
                autoRecallMemory = freshSession.autoRecallMemory,
            )
        } else {
            uiState.session
        }
        updateAgentPanel(agentPanel)
        uiState.copy(
            agentState = mAgentPanelState,
            page = ChatPage.Settings,
            session = syncedSession,
            settingsState = syncedSession.toChatSettingsState(
                inheritedCreatorNotes = uiState.character.creatorNotes,
                summary = uiState.settingsState.summary,
            ).copy(regexSummary = regexSummary),
        ).setup()
    }

    /**
     * 打开 Prompt 检查器对话框，展示最近一次发送给大模型的完整 Prompt 结构与被裁剪项。
     */
    @UiIntentObserver(ChatUiIntent.OpenPromptInspector::class)
    private fun onOpenPromptInspector() {
        if (mLastGenerationUsedAgent || mLastPromptInspection == null) mSessionId?.let {
            mAgentManager.inspection(
                ConversationRef.Single(
                    it
                )
            )?.let(::recordPromptInspection)
        }
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        val inspection = mLastPromptInspection
        if (inspection == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.prompt_inspector_unavailable).tryEmit()
            return
        }
        uiState.copy(dialogState = ChatDialogState.PromptInspector(inspection)).setup()
    }

    /**
     * 请求关闭设置页面，有未保存修改时先询问保存、放弃或取消。
     */
    @UiIntentObserver(ChatUiIntent.CloseChatSettings::class)
    private suspend fun onCloseChatSettings() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.page != ChatPage.Settings) return
        requestCloseSettings(uiState = uiState, dismissOpenDialog = false)
    }

    /** 放弃表单及摘要草稿，保留已即时持久化的世界书操作。 */
    @UiIntentObserver(ChatUiIntent.DiscardSettingsChanges::class)
    private suspend fun onDiscardSettingsChanges() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.page != ChatPage.Settings) return
        if (uiState.dialogState != ChatDialogState.UnsavedSettingsChanges) return
        closeSettingsWithoutSaving(uiState)
    }

    /**
     * 统一处理设置页离开请求，先保护阻塞操作，再关闭弹窗或提示未保存修改。
     * @param uiState 当前单聊页面状态。
     * @param dismissOpenDialog 是否先关闭可取消的弹窗。
     */
    private suspend fun requestCloseSettings(
        uiState: ChatUiState.Normal,
        dismissOpenDialog: Boolean,
    ) {
        if (uiState.dialogState.isBlocking()) return
        if (uiState.dialogState != ChatDialogState.None) {
            if (dismissOpenDialog) onDismissDialog()
            return
        }
        if (uiState.settingsState.hasUnsavedChanges()) {
            uiState.copy(dialogState = ChatDialogState.UnsavedSettingsChanges).setup()
            return
        }
        closeSettingsWithoutSaving(uiState)
    }

    /** 重新加载已保存设置后切回对话，保留聊天输入草稿。 */
    private suspend fun closeSettingsWithoutSaving(uiState: ChatUiState.Normal) {
        mAgentPanelState = mAgentPanelState.copy(dialog = AgentDialogState.None)
        refreshUiState(
            sessionId = uiState.session.id,
            page = ChatPage.Conversation,
            dialogState = ChatDialogState.None,
            preserveSettingsDraft = false,
        )
    }

    /** 保存、导出与摘要进度只能由任务本身收尾或专用取消操作关闭。 */
    private fun ChatDialogState.isBlocking(): Boolean = when (this) {
        is ChatDialogState.ConfirmSummaryBudgetIncrease,
        ChatDialogState.Saving, ChatDialogState.Exporting, ChatDialogState.Summarizing -> true

        else -> false
    }

    /**
     * 点击“导出聊天记录”按钮。
     *
     * 校验前置条件（非生成中、非总结中），生成默认文件名并触发系统的 SAF 文件保存选择器。
     */
    @UiIntentObserver(ChatUiIntent.ExportChatClick::class)
    private suspend fun onExportChatClick() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        // 校验是否正处于忙碌或已在导出中
        if (uiState.loadState != ChatLoadState.None || mChatExportJob?.isActive == true) return
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_exporting)
                .tryEmit()
            return
        }
        if (mSummaryJob?.isActive == true) {
            AppViewEvent.PopupToastMessageByResId(R.string.wait_for_summary_before_exporting)
                .tryEmit()
            return
        }
        if (uiState.dialogState.isBlocking()) return
        if (uiState.page == ChatPage.Settings && !saveSettingsDraft(uiState)) return
        // 格式化默认文件名并调起系统导出器
        val timestamp = System.currentTimeMillis().formatTimestamp("yyyyMMdd_HHmmss")
        ChatViewEvent.OpenChatExporter(fileName = "chat_$timestamp.jsonl").tryEmit()
    }

    /**
     * 处理系统文件选择器返回的导出目标 URI，异步执行聊天记录的归档导出。
     *
     * @param intent 包含用户选择的文件目标 URI 的意图
     */
    @UiIntentObserver(ChatUiIntent.ExportChatResult::class)
    private fun onExportChatResult(intent: ChatUiIntent.ExportChatResult) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        // 校验前置互斥状态
        if (uiState.loadState != ChatLoadState.None || mChatExportJob?.isActive == true) return
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_exporting)
                .tryEmit()
            return
        }
        if (mSummaryJob?.isActive == true) {
            AppViewEvent.PopupToastMessageByResId(R.string.wait_for_summary_before_exporting)
                .tryEmit()
            return
        }
        // 切换为导出中弹窗状态
        uiState.copy(dialogState = ChatDialogState.Exporting).setup()
        mChatExportJob = viewModelScope.launch {
            try {
                // 异步向目标 URI 写入导出的 JSONL 聊天归档
                val skipped = mChatArchiveRepository.exportToUri(sessionId, intent.uri)
                if (skipped > 0) AppViewEvent.PopupToastMessage(
                    message = mContext.getString(R.string.chat_archive_images_skipped, skipped),
                ).tryEmit()
                else AppViewEvent.PopupToastMessageByResId(R.string.export_chat_success).tryEmit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                AppViewEvent.PopupToastMessageByResId(R.string.export_chat_failed).tryEmit()
            } finally {
                mChatExportJob = null
                // 恢复弹窗状态
                getOrNull<ChatUiState.Normal>()?.let { current ->
                    current.copy(
                        dialogState = current.dialogState.resolveExportDialogState(isExportActive = false),
                    ).setup()
                }
            }
        }
    }

    /**
     * 手动生成或重做当前会话摘要。
     */
    @UiIntentObserver(ChatUiIntent.SummarizeNow::class)
    private suspend fun onSummarizeNow() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking()) return
        val sessionId = mSessionId ?: return
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_summarizing)
                .tryEmit()
            return
        }
        if (mSummaryJob?.isActive == true) return
        // 快捷入口复用设置草稿，生成后由用户显式保存或放弃。
        if (uiState.page == ChatPage.Conversation) onOpenChatSettings()
        launchSummaryJob(sessionId = sessionId, manual = true)
    }

    /**
     * 先撤销本次摘要编辑与生成版本，再只读恢复更早的已保存摘要。
     */
    @UiIntentObserver(ChatUiIntent.RestorePreviousSummary::class)
    private suspend fun onRestorePreviousSummary() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        if (uiState.page != ChatPage.Settings) return
        if (mIsGenerating || mSummaryJob?.isActive == true) return
        if (uiState.dialogState.isBlocking()) return
        val editor = mSummaryEditor
        // 连续输入只撤销到本轮编辑前的正文，不按每次击键回退。
        val restored = editor.restoreLocal() ?: editor.current.historyCursor?.let { cursor ->
            withContext(Dispatchers.IO) {
                mChatRepository.getPreviousSummary(sessionId, cursor)
            }?.let(editor::restorePersisted)
        }
        if (restored != null) {
            val current = getOrNull<ChatUiState.Normal>() ?: return
            if (current.page != ChatPage.Settings || current.dialogState.isBlocking()) return
            publishSummaryEditor(current, restored)
        }
        AppViewEvent.PopupToastMessageByResId(
            message = if (restored != null) R.string.summary_restored else R.string.no_previous_summary,
        ).tryEmit()
    }

    /**
     * 切换当前会话是否暂停自动总结功能。
     *
     * @param intent 包含是否暂停标志的意图
     */
    @UiIntentObserver(ChatUiIntent.ToggleAutoSummaryPaused::class)
    private fun onToggleAutoSummaryPaused(
        intent: ChatUiIntent.ToggleAutoSummaryPaused,
    ) {
        updateSettingsState { copy(autoSummaryPaused = intent.paused) }
    }

    /**
     * 暂存当前会话的角色卡示例对话开关。
     *
     * @param intent 包含开关目标值的用户意图。
     */
    @UiIntentObserver(ChatUiIntent.ToggleIncludeCharacterExamples::class)
    private fun onToggleIncludeCharacterExamples(
        intent: ChatUiIntent.ToggleIncludeCharacterExamples,
    ) {
        updateSettingsState { copy(includeCharacterExamples = intent.enabled) }
    }

    /**
     * 取消当前正在执行的总结任务。
     */
    @UiIntentObserver(ChatUiIntent.CancelSummary::class)
    private suspend fun onCancelSummary() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState != ChatDialogState.Summarizing) return
        mSummaryJobMutex.withLock {
            mSummaryJob?.cancelAndJoin()
            val current = getOrNull<ChatUiState.Normal>() ?: return@withLock
            if (current.dialogState == ChatDialogState.Summarizing && mSummaryJob?.isCompleted != false) {
                current.copy(dialogState = ChatDialogState.None).setup()
            }
        }
    }

    /**
     * 点击“删除会话”，展示确认删除对话框。
     */
    @UiIntentObserver(ChatUiIntent.DeleteSessionClick::class)
    private fun onDeleteSessionClick() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_deleting)
                .tryEmit()
            return
        }
        uiState.copy(dialogState = ChatDialogState.DeleteSessionConfirm(uiState.session.title))
            .setup()
    }

    /**
     * 复制 Prompt 检查器中的指定文本内容至系统剪贴板。
     *
     * @param intent 包含待复制文本的意图
     */
    @UiIntentObserver(ChatUiIntent.CopyPromptItem::class)
    private fun onCopyPromptItem(intent: ChatUiIntent.CopyPromptItem) {
        if (!isStateOf<ChatUiState.Normal>()) return
        ChatViewEvent.CopyText(intent.text).tryEmit()
    }

    /**
     * 确认删除当前会话。
     *
     * 从数据库物理删除该会话及其全部消息、总结等关联数据，并关闭页面。
     */
    @UiIntentObserver(ChatUiIntent.ConfirmDeleteSession::class)
    private suspend fun onConfirmDeleteSession() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        // 生成中禁止删除
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_deleting)
                .tryEmit()
            uiState.copy(dialogState = ChatDialogState.None).setup()
            return
        }
        // 切换为删除中状态
        uiState.copy(
            loadState = ChatLoadState.Deleting,
            dialogState = ChatDialogState.None,
        ).setup()
        // 异步物理删除会话及关联数据
        withContext(Dispatchers.IO) {
            mDeletion.deleteConversation(ConversationRef.Single(sessionId))
        }
        AppViewEvent.PopupToastMessageByResId(R.string.chat_deleted).tryEmit()
        // 关闭退出聊天页面
        clearReplyRetry()
        ChatUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 点击删除单条消息，展示确认删除对话框。
     *
     * @param intent 包含待删除消息 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.DeleteMessageClick::class)
    private fun onDeleteMessageClick(intent: ChatUiIntent.DeleteMessageClick) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_deleting_message)
                .tryEmit()
            return
        }
        uiState.copy(dialogState = ChatDialogState.DeleteMessageConfirm(intent.messageId)).setup()
    }

    /**
     * 确认删除单条消息。
     *
     * @param intent 包含目标消息 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.ConfirmDeleteMessage::class)
    private suspend fun onConfirmDeleteMessage(intent: ChatUiIntent.ConfirmDeleteMessage) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_deleting_message)
                .tryEmit()
            uiState.copy(dialogState = ChatDialogState.None).setup()
            return
        }
        uiState.copy(dialogState = ChatDialogState.None).setup()
        val messageId = intent.messageId.toLongOrNull() ?: return
        withContext(Dispatchers.IO) {
            mChatRepository.deleteMessage(messageId)
        }
        if (mRetryTarget?.triggerUserMessageId == messageId || mRetryTarget?.targetMessageId == messageId) {
            clearReplyRetry()
        }
        AppViewEvent.PopupToastMessageByResId(R.string.message_deleted).tryEmit()
        refreshUiState(sessionId = sessionId)
    }

    /**
     * 将弹窗决定交还给发起本次摘要的协程。
     * @param intent 用户是否确认试用新预算。
     */
    @UiIntentObserver(ChatUiIntent.ResolveSummaryBudgetIncrease::class)
    private fun onResolveSummaryBudgetIncrease(intent: ChatUiIntent.ResolveSummaryBudgetIncrease) {
        if (getOrNull<ChatUiState.Normal>()?.dialogState is ChatDialogState.ConfirmSummaryBudgetIncrease) {
            mSummaryBudgetRetry.resolve(intent.accepted)
        }
    }

    /**
     * 在预算确认与摘要生成状态之间切换，保留用户当前的编辑内容。
     * @param proposed 建议预算，值为空时结束当前确认。
     */
    private fun showSummaryBudgetPrompt(proposed: Int?) {
        val current = getOrNull<ChatUiState.Normal>() ?: run {
            mSummaryBudgetRetry.resolve(false)
            return
        }
        val dialog = if (proposed != null) {
            ChatDialogState.ConfirmSummaryBudgetIncrease(proposed)
        } else {
            if (current.dialogState !is ChatDialogState.ConfirmSummaryBudgetIncrease) return
            ChatDialogState.Summarizing
        }
        current.copy(dialogState = dialog).setup()
    }

    /**
     * 关闭当前显示的任何弹窗/对话框；关闭失败或模型配置弹窗时一并放弃本次重试上下文并回到空闲状态。
     */
    @UiIntentObserver(ChatUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        // 预算确认由挂起的摘要任务收尾，关闭弹窗相当于拒绝增加预算。
        if (uiState.dialogState is ChatDialogState.ConfirmSummaryBudgetIncrease) {
            mSummaryBudgetRetry.resolve(false)
            return
        }
        if (uiState.dialogState.isBlocking()) return
        // 用户退出失败引导时才放弃重试目标，普通设置弹窗不改变生成状态。
        val shouldResetFailure = uiState.dialogState is ChatDialogState.GenerationFailure
            || uiState.dialogState is ChatDialogState.ModelSettingsGuide
        val nextAgentState = if (shouldResetFailure) {
            mRetryTarget = null
            consumeForegroundAgentFailure(sessionId = mSessionId)
        } else {
            uiState.agentState
        }
        val nextGenerationState = if (shouldResetFailure
            && uiState.conversationState.generationState is ChatGenerationState.Failed
        ) {
            ChatGenerationState.Idle
        } else {
            uiState.conversationState.generationState
        }
        uiState.copy(
            agentState = nextAgentState,
            dialogState = ChatDialogState.None,
            conversationState = uiState.conversationState.copy(
                generationState = nextGenerationState,
            ),
        ).setup()
    }

    /**
     * 在用户关闭或放弃前台 Agent 失败弹窗时，收起并异步清理无工具调用的孤儿失败运行。
     * - 弹窗打开期间不删除记录，仅在用户确认放弃重试后清理；含工具调用的失败记录保留供回溯。
     *
     * @param sessionId 当前单聊会话 ID。
     * @return 同步更新内存关闭标记后的 Agent 状态。
     */
    private fun consumeForegroundAgentFailure(sessionId: Long?): AgentUiState {
        if (!mHasForegroundAgentFailureDialog) return mAgentPanelState
        mHasForegroundAgentFailureDialog = false
        val updated = mAgentCoordinator.markZeroToolFailureDismissedLocally(mAgentPanelState)
        mAgentPanelState = updated
        if (sessionId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                mAgentCoordinator.dismissHandledZeroToolFailure(ConversationRef.Single(sessionId))
            }
        }
        return updated
    }

    /**
     * 暂存会话标题。
     * @param intent 用户输入的原始标题。
     */
    @UiIntentObserver(ChatUiIntent.ChangeTitle::class)
    private fun onChangeTitle(intent: ChatUiIntent.ChangeTitle) {
        updateSettingsState { copy(titleDraft = intent.value) }
    }

    /**
     * 暂存本轮摘要编辑，保留编辑前版本以支持整轮撤销。
     * @param intent 用户输入的摘要正文。
     */
    @UiIntentObserver(ChatUiIntent.ChangeSummary::class)
    private fun onChangeSummary(intent: ChatUiIntent.ChangeSummary) {
        val state = getOrNull<ChatUiState.Normal>() ?: return
        if (state.page != ChatPage.Settings || state.dialogState.isBlocking()) return
        publishSummaryEditor(state, mSummaryEditor.copy(text = intent.value))
    }

    /**
     * 暂存会话用户备注。
     * @param intent 用户输入的备注原文。
     */
    @UiIntentObserver(ChatUiIntent.ChangeUserNote::class)
    private fun onChangeUserNote(intent: ChatUiIntent.ChangeUserNote) {
        updateSettingsState { copy(userNoteDraft = intent.value) }
    }

    /**
     * 暂存名称覆盖，空字符串在保存时恢复继承。
     * @param intent 用户输入的名称原文。
     */
    @UiIntentObserver(ChatUiIntent.ChangeUserName::class)
    private fun onChangeUserName(intent: ChatUiIntent.ChangeUserName) {
        updateSettingsState { copy(userNameDraft = intent.value) }
    }

    /**
     * 暂存人设描述覆盖，保留用户输入的空白。
     * @param intent 用户输入的描述原文。
     */
    @UiIntentObserver(ChatUiIntent.ChangeUserDescription::class)
    private fun onChangeUserDescription(intent: ChatUiIntent.ChangeUserDescription) {
        updateSettingsState { copy(userDescriptionDraft = intent.value) }
    }

    /**
     * 暂存作者备注正文，保存时按加载基线决定是否改写覆盖值。
     * @param intent 用户输入的作者备注原文。
     */
    @UiIntentObserver(ChatUiIntent.ChangeCreatorNotes::class)
    private fun onChangeCreatorNotes(intent: ChatUiIntent.ChangeCreatorNotes) {
        updateSettingsState { copy(creatorNotesDraft = intent.value) }
    }

    /** 显式保存全部表单字段，成功后返回对话页，失败时保留草稿。 */
    @UiIntentObserver(ChatUiIntent.SaveSettings::class)
    private suspend fun onSaveSettings() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.page != ChatPage.Settings || uiState.dialogState.isBlocking()) return
        if (mIsGenerating || mSummaryJob?.isActive == true) return
        saveSettingsDraft(uiState, page = ChatPage.Conversation)
    }

    /**
     * 原子提交设置与选中的摘要草稿，刷新已保存基线后才继续后续操作。
     * @param state 发起保存时的页面与草稿。
     * @param page 保存成功后展示的页面；导出时继续停留在设置页。
     * @return 保存与刷新均成功时返回 true。
     */
    private suspend fun saveSettingsDraft(
        state: ChatUiState.Normal,
        page: ChatPage = state.page,
    ): Boolean {
        val settings = state.settingsState
        val summary = mSummaryEditor.toCommit()
        state.copy(dialogState = ChatDialogState.Saving).setup()
        return try {
            // 只将表单字段应用到最新会话，未编辑的摘要与作者备注保留数据库现值。
            withContext(Dispatchers.IO) {
                mChatRepository.saveSettings(
                    sessionId = state.session.id,
                    summary = summary,
                ) { session ->
                    settings.applyToSession(session)
                }
            }
            // 导出不离开设置页，也必须重建已保存基线，避免返回时再次询问保存。
            if (page == ChatPage.Conversation) {
                mAgentPanelState = mAgentPanelState.copy(dialog = AgentDialogState.None)
            }
            refreshUiState(
                sessionId = state.session.id,
                page = page,
                dialogState = ChatDialogState.Saving,
                preserveSettingsDraft = false,
            )
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: SummaryDraftConflictException) {
            AppViewEvent.PopupToastMessageByResId(R.string.summary_draft_conflict).tryEmit()
            false
        } catch (_: Exception) {
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            false
        } finally {
            getOrNull<ChatUiState.Normal>()?.let { current ->
                if (current.dialogState == ChatDialogState.Saving) {
                    current.copy(dialogState = ChatDialogState.None).setup()
                }
            }
        }
    }

    /** 从设置页发起生成前先提交表单，校验失败的快捷动作不会调用此入口。 */
    private suspend fun saveSettingsBeforeGeneration(state: ChatUiState.Normal): Boolean =
        state.page != ChatPage.Settings || saveSettingsDraft(state, page = ChatPage.Conversation)

    /** 将同一份表单用于保存和手动摘要预览，保留未编辑作者备注的继承语义。 */
    private fun ChatSettingsState.applyToSession(session: ChatSession): ChatSession = session.copy(
        title = titleDraft.trim().ifBlank { session.title },
        userNote = userNoteDraft.trim(),
        userPersonaId = persona.selectedId,
        userName = userNameDraft.ifEmpty { null },
        userDescription = userDescriptionDraft.ifEmpty { null },
        creatorNotes = if (hasCreatorNotesChange()) creatorNotesDraft.takeIfNotBlank() else session.creatorNotes,
        includeCharacterExamples = includeCharacterExamples,
        autoSummaryPaused = autoSummaryPaused,
    )

    /** 仅在设置页且没有阻塞操作时更新草稿，不触发数据库访问。 */
    private fun updateSettingsState(transform: ChatSettingsState.() -> ChatSettingsState) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.page != ChatPage.Settings || uiState.dialogState.isBlocking()) return
        uiState.copy(settingsState = uiState.settingsState.transform()).setup()
    }

    /**
     * 跳转至全局世界书管理界面。
     */
    @UiIntentObserver(ChatUiIntent.OpenWorldBookManager::class)
    private fun onOpenWorldBookManager() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        uiState.copy(dialogState = ChatDialogState.None).setup()
        AppViewEvent.StartActivity(WorldBookListActivity::class.java).tryEmit()
    }

    /**
     * 跳转至当前角色的编辑界面。
     */
    @UiIntentObserver(ChatUiIntent.OpenCharacterEditor::class)
    private fun onOpenCharacterEditor() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        AppViewEvent.StartActivity(
            activity = CharacterEditActivity::class.java,
            extras = Bundle().apply {
                putLong(CharacterEditActivity.EXTRA_CHARACTER_ID, uiState.character.id)
            },
        ).tryEmit()
    }

    /** 关闭摘要预算提示并打开通用摘要设置，返回后可重新发起摘要。 */
    @UiIntentObserver(ChatUiIntent.OpenSummarySettings::class)
    private fun onOpenSummarySettings() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val hasSettingsEntry = when (uiState.dialogState) {
            ChatDialogState.SummaryTokenLimit,
            is ChatDialogState.SummaryOutputBudgetTooHigh -> true

            ChatDialogState.None -> uiState.page == ChatPage.Conversation &&
                uiState.conversationState.summaryBudgetNoticeResId != null

            else -> false
        }
        if (!hasSettingsEntry) return
        // 打开设置只关闭提示，摘要成功后才清除该问题。
        mSummaryGenerator.budgetNotices.dismiss(uiState.session.id)
        uiState.copy(
            dialogState = ChatDialogState.None,
            conversationState = uiState.conversationState.copy(summaryBudgetNoticeResId = null),
        ).setup()
        AppViewEvent.StartActivity(
            activity = SummarySettingsActivity::class.java,
        ).tryEmit()
    }

    /** 关闭回复前摘要的预算提示。 */
    @UiIntentObserver(ChatUiIntent.DismissSummaryBudgetNotice::class)
    private fun onDismissSummaryBudgetNotice() {
        mSessionId?.let(mSummaryGenerator.budgetNotices::dismiss)
    }

    /** 独立更新会话提示，避免与正在进行的回复或弹窗争用状态。 */
    private fun setSummaryBudgetNotice(@StringRes messageResId: Int?) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val conversation = uiState.conversationState
        if (conversation.summaryBudgetNoticeResId == messageResId) return
        uiState.copy(
            conversationState = conversation.copy(summaryBudgetNoticeResId = messageResId),
        ).setup()
    }

    /**
     * 跳转至全局模型配置管理界面。
     */
    @UiIntentObserver(ChatUiIntent.OpenProviderSettings::class)
    private fun onOpenProviderSettings() {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        // 从网络故障弹窗前往授权时，保留原弹窗和重试目标，返回后可继续本轮。
        val failureDialog = uiState.dialogState as? ChatDialogState.GenerationFailure
        if (failureDialog?.showModelSettings != true) {
            val dismissingFailureDialog = failureDialog != null
                || uiState.dialogState is ChatDialogState.ModelSettingsGuide
            mRetryTarget = null
            val nextAgentState = if (dismissingFailureDialog) {
                consumeForegroundAgentFailure(sessionId = mSessionId)
            } else {
                uiState.agentState
            }
            val conversation = uiState.conversationState
            val nextGenerationState =
                if (conversation.generationState is ChatGenerationState.Failed) {
                    ChatGenerationState.Idle
                } else {
                    conversation.generationState
                }
            uiState.copy(
                agentState = nextAgentState,
                dialogState = ChatDialogState.None,
                conversationState = conversation.copy(generationState = nextGenerationState),
            ).setup()
        }
        AppViewEvent.StartActivity(LLMProviderListActivity::class.java).tryEmit()
    }

    /**
     * 切换人设，独立的名称及描述覆盖继续有效。
     * @param intent 用户选择的目标人设。
     */
    @UiIntentObserver(ChatUiIntent.SelectPersona::class)
    private suspend fun onSelectPersona(intent: ChatUiIntent.SelectPersona) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.page != ChatPage.Settings || uiState.dialogState.isBlocking()) return
        val inherited = withContext(Dispatchers.IO) { mPersonas.chatPersonaOrNull(intent.id) }
        if (inherited == null) {
            refreshUiState(sessionId = uiState.session.id)
            return
        }
        updateSettingsState {
            copy(
                persona = persona.copy(selectedId = intent.id),
                inheritedDescription = inherited.description,
            )
        }
    }

    /**
     * 复制指定消息的展示内容到剪贴板。
     *
     * 全局设置不允许思考块进入上下文时，复制同样排除已保存的思考内容。
     *
     * @param intent 包含消息 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.CopyMessage::class)
    private suspend fun onCopyMessage(intent: ChatUiIntent.CopyMessage) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val message = uiState.conversationState.messages
            .firstOrNull { it.id == intent.messageId } ?: return
        val copyText =
            message.content.toMessageCopyText(includeThinkBlocks = AppModel.includeThinkInContext)
        if (copyText.isBlank()) return
        ChatViewEvent.CopyText(copyText).emit()
    }

    /**
     * 复制消息中单个 Markdown 代码块的纯文本内容到剪贴板。
     *
     * @param intent 包含代码块纯文本内容的意图
     */
    @UiIntentObserver(ChatUiIntent.CopyCodeBlock::class)
    private suspend fun onCopyCodeBlock(intent: ChatUiIntent.CopyCodeBlock) {
        if (!isStateOf<ChatUiState.Normal>()) return
        if (intent.content.isBlank()) return
        ChatViewEvent.CopyText(intent.content).emit()
    }

    /**
     * 请求宿主打开正文中点击的网页。
     * @param intent 包含已校验的链接地址。
     */
    @UiIntentObserver(ChatUiIntent.OpenMarkdownLink::class)
    private suspend fun onOpenMarkdownLink(intent: ChatUiIntent.OpenMarkdownLink) {
        if (!isStateOf<ChatUiState.Normal>()) return
        ChatViewEvent.OpenExternalUrl(intent.url).emit()
    }

    /**
     * 进入单条消息的编辑模式。
     *
     * 会从数据库拉取该消息未经 Display Regex 替换的原始正文，填入编辑草稿框中。
     *
     * @param intent 包含目标消息 ID 的意图
     */
    @UiIntentObserver(ChatUiIntent.StartEditMessage::class)
    private suspend fun onStartEditMessage(intent: ChatUiIntent.StartEditMessage) {
        if (mIsGenerating) return
        if (mImageCoordinator.state.loadState.isSubmitting) return
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val message = uiState.conversationState.messages
            .firstOrNull { it.id == intent.messageId } ?: return
        val messageId = intent.messageId.toLongOrNull() ?: return
        // 流式生成中的消息禁止编辑
        if (message.isStreaming) return
        // 异步从数据库拉取未经 Display 正则修改的原始文本
        val rawContent = withContext(Dispatchers.IO) {
            val sessionId = mSessionId ?: return@withContext null
            mChatRepository.getMessageById(messageId)
                ?.takeIf { message -> message.sessionId == sessionId }
                ?.content
        } ?: return
        mImageCoordinator.startEditing(
            ids = message.imageUuids,
            initialHashes = message.imageHashes,
        )
        mMessageEditPolicy = MessageEditPolicy(AppModel.separateThinkWhenEditing)
        // 将 UI 切换至消息编辑状态并填入原始草稿
        uiState.copy(
            imageState = mImageCoordinator.state,
            conversationState = uiState.conversationState.copy(
                editingMessageId = message.id,
                editingMessageDraft = mMessageEditPolicy.createDraft(rawContent),
            ),
        ).setup()
    }

    /**
     * 更新正在编辑的消息草稿内容。
     *
     * @param intent 包含草稿文本的意图
     */
    @UiIntentObserver(ChatUiIntent.ChangeEditingMessageDraft::class)
    private fun onChangeEditingMessageDraft(intent: ChatUiIntent.ChangeEditingMessageDraft) {
        if (mImageCoordinator.state.loadState.isSubmitting) return
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.conversationState.editingMessageId == null) return
        uiState.copy(conversationState = uiState.conversationState.copy(editingMessageDraft = intent.value))
            .setup()
    }

    /**
     * 保存对单条消息的编辑。
     *
     * 根据消息来源（User/Char）重新应用对应的 Source 正则规则（设置 isEdit = true 以触发 runOnEdit 约束），
     * 并将结果写回数据库，退出编辑状态。
     */
    @UiIntentObserver(ChatUiIntent.SaveEditingMessage::class)
    private suspend fun onSaveEditingMessage() {
        if (mIsGenerating) return
        if (mImageCoordinator.state.loadState.isBusy) return
        try {
            val uiState = getOrNull<ChatUiState.Normal>() ?: return
            val sessionId = mSessionId ?: return
            val messageId = uiState.conversationState.editingMessageId?.toLongOrNull() ?: return
            val message = mChatRepository.getMessageById(messageId)
                ?.takeIf { it.sessionId == sessionId } ?: return
            mImageCoordinator.submitWithRewrites(editing = true) { finalInputs, hashRewrites ->
                val rewrittenDraft = MarkdownImageUri.rewriteLocalHashes(
                    content = uiState.conversationState.editingMessageDraft,
                    hashReplacements = hashRewrites,
                )
                // 只处理新增附件；文字与附件在同一事务保存，已有文件不会重复压缩。
                val content = withContext(Dispatchers.IO) {
                    when (message.source) {
                        ChatMessage.Source.User -> applyUserRegex(
                            sessionId = sessionId,
                            input = rewrittenDraft,
                            isEdit = true,
                        )

                        ChatMessage.Source.Char -> applyAiRegex(
                            sessionId = sessionId,
                            input = rewrittenDraft,
                            isEdit = true,
                        )

                        ChatMessage.Source.System,
                        ChatMessage.Source.Summary -> rewrittenDraft
                    }
                        .let { edited ->
                            mMessageEditPolicy.applyEditedContent(
                                message.content,
                                edited
                            )
                        }
                }
                // 恢复分离的思考块后再判断，保留纯图与仅含思考块的消息。
                if (content.isBlank() && finalInputs.isEmpty()) {
                    throw MessageEditPolicy.EmptyMessage(filtered = rewrittenDraft.isNotBlank())
                }
                if (message.source != ChatMessage.Source.Summary) {
                    mChatRepository.editMessageWithImages(
                        sessionId,
                        messageId,
                        content,
                        finalInputs
                    )
                } else mChatRepository.updateMessageContent(messageId, content)
            }
            // 刷新 UI 状态并重置编辑态草稿
            refreshUiState(
                sessionId = sessionId,
                inputDraft = uiState.conversationState.inputDraft,
                generationState = uiState.conversationState.generationState,
                expandedThinkBlockIds = uiState.conversationState.expandedThinkBlockIds,
                editingMessageId = null,
                editingMessageDraft = "",
            )
        } catch (error: MessageEditPolicy.EmptyMessage) {
            val prompt =
                if (error.filtered) R.string.group_chat_input_filtered else R.string.chat_message_empty
            AppViewEvent.PopupToastMessageByResId(prompt).tryEmit()
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val failure = error.toGenerationFailurePresentation(
                context = mContext, fallbackMessageResId = R.string.image_error_invalid,
            )
            failure?.let { AppViewEvent.PopupToastMessage(it.message).tryEmit() }
        }
    }

    /** 生成接管会话时同步释放编辑附件，保留新消息输入框的独立草稿。 */
    private suspend fun clearEditingForGeneration() {
        val current = getOrNull<ChatUiState.Normal>() ?: return
        if (current.conversationState.editingMessageId != null) onCancelEditingMessage()
    }

    /**
     * 取消消息编辑，重置编辑状态与草稿。
     */
    @UiIntentObserver(ChatUiIntent.CancelEditingMessage::class)
    private suspend fun onCancelEditingMessage() {
        if (mImageCoordinator.state.loadState.isSubmitting) return
        mImageCoordinator.cancelProcessing()
        mImageCoordinator.cancelEditing()
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                editingMessageId = null,
                editingMessageDraft = "",
            ),
        ).setup()
    }

    /**
     * 切换消息中思考过程块（Thinking/Reasoning Block）的展开与折叠状态。
     *
     * @param intent 包含思考块唯一标识的意图
     */
    @UiIntentObserver(ChatUiIntent.ToggleThinkBlock::class)
    private fun onToggleThinkBlock(intent: ChatUiIntent.ToggleThinkBlock) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        val ids = uiState.conversationState.expandedThinkBlockIds.toMutableSet()
        if (!ids.add(intent.blockId)) {
            ids.remove(intent.blockId)
        }
        uiState.copy(conversationState = uiState.conversationState.copy(expandedThinkBlockIds = ids.toSet()))
            .setup()
    }

    /**
     * 检查当前会话关联角色或全局是否存在已启用的模型服务配置；若未配置则唤起引导弹窗。
     *
     * @param sessionId 会话 ID
     * @param characterId 角色 ID
     * @return true 表示已就绪可调用，false 表示已拦截并弹窗引导
     */
    private suspend fun ensureProviderConfigured(sessionId: Long, characterId: Long): Boolean {
        // 加载角色实体以解析角色绑定或全局默认配置
        val character = withContext(Dispatchers.IO) {
            mCharacterRepository.getCharacterById(characterId)
        }
        if (character == null) {
            val guide = noProviderModelSettingsGuide(mContext)
            refreshUiState(
                sessionId = sessionId,
                dialogState = guide.toChatDialogState(),
            )
            return false
        }
        // 通过严格选择保留已停用角色绑定的配置名称，供错误对话框准确定位
        val providerError = runCatching {
            withContext(Dispatchers.IO) {
                mProviderSelectionResolver.requireCharacterProvider(character)
            }
        }.exceptionOrNull() ?: return true
        val failure = providerError.toGenerationFailurePresentation(
            context = mContext, fallbackMessageResId = R.string.generation_failed,
        ) ?: throw providerError
        // 只拦截具有模型配置修复入口的已知选择错误
        val guide = failure.modelSettingsGuide ?: throw providerError
        refreshUiState(
            sessionId = sessionId,
            dialogState = guide.toChatDialogState(),
        )
        return false
    }

    /**
     * 重新生成最后一条角色回复的核心业务逻辑。
     *
     * 规则限制与处理流程：
     * - 限制校验：当前仅允许重生成最后一条角色回复，防止破坏中间对话历史；若仅有开场白则不允许重生成。
     * - 构建 Prompt：以 [PromptGenerationMode.Regenerate] 模式构建，并显式传入待排除的消息 ID。
     * - 结果写回：将生成结果更新覆盖到该消息记录（[GenerationOutput.Update]），而不是创建新消息。
     *
     * @param sessionId 会话 ID
     */
    private suspend fun regenerateLastAssistantMessage(sessionId: Long) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        // 并发拦截：若已有生成任务在运行则拒绝
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
            return
        }
        if (!ensureProviderConfigured(sessionId, uiState.character.id)) return
        // 校验历史记录：只允许重生成最后一条角色回复，避免破坏中间历史
        val (latestAssistantMessage, messageCount) = withContext(Dispatchers.IO) {
            mChatRepository.getLatestMessageBySessionId(sessionId) to
                mChatRepository.getMessageCountBySessionId(sessionId)
        }
        if (latestAssistantMessage?.source != ChatMessage.Source.Char) {
            AppViewEvent.PopupToastMessageByResId(R.string.no_latest_assistant_reply_to_regenerate)
                .tryEmit()
            return
        }
        if (messageCount == 1) {
            AppViewEvent.PopupToastMessageByResId(R.string.cannot_regenerate_only_first_message)
                .tryEmit()
            return
        }
        // 前置条件全部满足后才保存设置并离开表单。
        if (!saveSettingsBeforeGeneration(uiState)) return
        // 启动重生成协程任务并记录原位重试快照
        clearReplyRetry()
        val target = ChatReplyRetryTarget(
            sessionId = sessionId,
            generationMode = PromptGenerationMode.Regenerate,
            targetMessageId = latestAssistantMessage.id,
        )
        mRetryTarget = target
        launchReply(target)
    }

    /**
     * 继续最后一轮对话（续写回复）。
     *
     * 智能分发逻辑：
     * - 若最后一条是用户消息：退化为普通的回复生成（[PromptGenerationMode.Normal]）。
     * - 若最后一条是角色消息：采用 [PromptGenerationMode.Continue] 任务提示词，并**新建消息**保存续写结果，避免直接覆盖已有历史。
     *
     * @param sessionId 会话 ID
     */
    private suspend fun continueLastAssistantMessage(
        sessionId: Long,
        templates: PromptTemplateSnapshot? = null
    ) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        // 并发拦截
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
            return
        }
        if (!ensureProviderConfigured(sessionId, uiState.character.id)) return
        // 检查最后一条消息及其来源
        val latestMessage = withContext(Dispatchers.IO) {
            mChatRepository.getLatestMessageBySessionId(sessionId)
        }
        if (latestMessage == null || (latestMessage.source != ChatMessage.Source.User && latestMessage.source != ChatMessage.Source.Char)) {
            AppViewEvent.PopupToastMessageByResId(R.string.no_latest_assistant_reply_to_continue)
                .tryEmit()
            return
        }
        val isLastUser = latestMessage.source == ChatMessage.Source.User
        val generationMode =
            if (isLastUser) PromptGenerationMode.Normal else PromptGenerationMode.Continue
        if (!saveSettingsBeforeGeneration(uiState)) return
        // 启动续写任务并记录重试快照
        clearReplyRetry()
        val target = ChatReplyRetryTarget(
            sessionId = sessionId,
            generationMode = generationMode,
            triggerUserMessageId = latestMessage.id.takeIf { isLastUser },
        )
        mRetryTarget = target
        // 设置已保存，和正常发送一样回到对话页，避免生成中继续编辑本轮正则绑定。
        launchReply(target = target, templates = templates)
    }

    /**
     * 让模型模仿用户的口吻生成下一条消息。
     *
     * 使用 [PromptGenerationMode.Impersonate] 模式构建 Prompt，生成结果以 [ChatMessage.Source.User] 保存落库。
     *
     * @param sessionId 会话 ID
     */
    private suspend fun generateUserImpersonation(sessionId: Long) {
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mSummaryJob?.isActive == true) return
        // 并发拦截
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
            return
        }
        if (!ensureProviderConfigured(sessionId, uiState.character.id)) return
        if (!saveSettingsBeforeGeneration(uiState)) return
        // 启动模仿用户生成任务并记录重试快照
        clearReplyRetry()
        mRetryTarget = ChatReplyRetryTarget(
            sessionId = sessionId,
            generationMode = PromptGenerationMode.Impersonate,
            isUserImpersonation = true,
        )
        clearEditingForGeneration()
        mGenerationJob = viewModelScope.launch {
            runCatching {
                refreshUiState(
                    sessionId = sessionId,
                    inputDraft = uiState.conversationState.inputDraft,
                    page = ChatPage.Conversation,
                    generationState = ChatGenerationState.Requesting,
                    expandedThinkBlockIds = uiState.conversationState.expandedThinkBlockIds,
                )
                mLastGenerationUsedAgent = false
                // 构建 Impersonate 模式 Prompt 请求
                val built = withContext(Dispatchers.IO) {
                    mReplyPreparer.prepare(sessionId, PromptGenerationMode.Impersonate)
                }
                recordPromptInspection(built.inspection)
                // 调用模型生成，结果作为新建用户消息保存
                if (AppModel.streamEnabled) {
                    generateStreaming(
                        sessionId = sessionId,
                        built = built,
                        output = GenerationOutput.Create(ChatMessage.Source.User),
                    )
                } else {
                    generateOnce(
                        sessionId = sessionId,
                        built = built,
                        output = GenerationOutput.Create(ChatMessage.Source.User),
                    )
                }
                clearReplyRetry()
                // 检查自动总结
                maybeAutoSummarize(sessionId, built.templates, built.persona)
            }.onFailure { throwable ->
                presentGenerationFailure(
                    sessionId = sessionId,
                    throwable = throwable,
                    fallbackMessageResId = R.string.impersonation_failed,
                )
            }
        }
    }

    /**
     * 非流式单次生成调用及结果提交。
     *
     * 处理流程：
     * - 调用 LLM 服务生成完整文本。
     * - 执行持久化前的 Source 正则替换。
     * - 将生成结果与本次世界书时序状态（worldInfoStateJson）原子提交入库。
     *
     * @param sessionId 会话 ID
     * @param built Prompt、模型与本次生成共用的正则宏快照
     * @param output 生成输出目标描述（创建新消息或更新已有消息）
     */
    private suspend fun generateOnce(
        sessionId: Long,
        built: BuiltGenerationRequest,
        output: GenerationOutput
    ) {
        mLastGenerationUsedAgent = false
        mGenerationActivities.withActivity(ConversationRef.Single(sessionId)) {
            generateOnceOrdinary(
                sessionId,
                built,
                output
            )
        }
    }

    /**
     * 接收普通非流式回复，校验经过 Source 处理的正文后再提交。
     * @param sessionId 生成目标会话。
     * @param built 本轮冻结的请求与正则快照。
     * @param output 新建消息或原位替换的目标。
     * @throws LLMEmptyResponseException 替换结果只剩推理或空白时保留原回复。
     */
    private suspend fun generateOnceOrdinary(
        sessionId: Long,
        built: BuiltGenerationRequest,
        output: GenerationOutput,
    ) {

        // 异步调用模型生成完整响应
        val response = withContext(Dispatchers.IO) {
            mLLMRepository.generateWithProvider(
                provider = built.provider,
                request = built.request,
                routingSessionKey = "chat:$sessionId",
            )
        }
        // 执行持久化前的 Source 阶段正则替换
        val processedContent = withContext(Dispatchers.Default) {
            mRegexProcessor.applyGenerated(
                input = response.content,
                source = output.source().toRegexMessageSource(),
                scripts = built.regex.scripts,
                macros = built.regex.macros,
            )
        }
        // 原位重试和重生成会撤回旧楼层的派生数据，必须先取得可用正文。
        if (output is GenerationOutput.Update && processedContent.stripThinkBlocks().isBlank()) {
            throw LLMEmptyResponseException()
        }
        if (processedContent.isBlank()) {
            refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
            return
        }
        // 原子提交生成结果至数据库（并更新世界书时序状态）
        withContext(Dispatchers.IO) {
            val committed = mChatRepository.commitGenerationResult(
                scripts = built.regex.scripts,
                sessionId = sessionId,
                messageId = (output as? GenerationOutput.Update)?.messageId,
                source = output.source(),
                content = processedContent,
                deleteEmptyPlaceholder = false,
                worldInfoStateJson = built.worldInfoStateJson,
            )
            check(committed != null) { "Regex authorization changed" }
        }
        // 刷新 UI 回到空闲状态
        refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
    }

    /**
     * 流式生成响应收集与原子性持久化保障。
     *
     * 关键架构设计：
     * - 占位消息管理：如果是创建新消息，先在数据库创建占位记录，便于 UI 实时展示与流式标记。
     * - 正则时序隔离：
     *   - 流式接收 Delta 期间：仅执行临时 Display 正则供 UI 高频渲染，不写数据库。
     *   - 收尾阶段：在 finally 块中，对完整的原始累计文本执行一次 Source 正则后再落库。
     * - 异常与取消保障：
     *   - 收尾运行在 [NonCancellable] 上下文中，确保用户点击“停止”或退出页面时，已收到的部分内容（partial）绝不丢失，能够被安全持久化。
     *   - 若在首个 Delta 到达前就被取消，占位消息将被干净清理（deleteEmptyPlaceholder = true）。
     *
     * @param sessionId 会话 ID
     * @param built Prompt、模型与本次生成共用的正则宏快照
     * @param output 生成输出目标描述
     */
    private suspend fun generateStreaming(
        sessionId: Long,
        built: BuiltGenerationRequest,
        output: GenerationOutput
    ) {
        mLastGenerationUsedAgent = false
        mGenerationActivities.withActivity(ConversationRef.Single(sessionId)) {
            generateStreamingOrdinary(
                sessionId,
                built,
                output
            )
        }
    }

    /**
     * 收集普通流式回复，区分新占位和原位更新，退出时按同一份快照收尾。
     * @param sessionId 生成目标会话。
     * @param built 本轮冻结的请求与正则快照。
     * @param output 新建消息或原位替换的目标。
     */
    private suspend fun generateStreamingOrdinary(
        sessionId: Long,
        built: BuiltGenerationRequest,
        output: GenerationOutput,
    ) {

        // 构建活跃流式生成状态跟踪对象
        val token = Any()
        var active = ActiveStreamingGeneration(
            token = token,
            sessionId = sessionId,
            output = output,
            messageId = (output as? GenerationOutput.Update)?.messageId,
            createdPlaceholder = false,
            content = "",
            regexScripts = built.regex.scripts,
            regexMacros = built.regex.macros,
            worldInfoStateJson = built.worldInfoStateJson,
        )
        mActiveStreamingGeneration = active
        var streamCompleted = false
        try {
            // 若为创建新消息，在数据库创建占位记录（支持取消时无痕删除）
            if (output is GenerationOutput.Create) {
                val placeholderId = withContext(NonCancellable + Dispatchers.IO) {
                    mChatRepository.createGenerationPlaceholder(sessionId, output.source)
                }
                active = active.copy(
                    messageId = placeholderId,
                    createdPlaceholder = true,
                )
                mActiveStreamingGeneration = active
            }
            // 刷新 UI 为流式接收中状态
            refreshUiState(
                sessionId = sessionId,
                generationState = ChatGenerationState.Streaming(active.messageId, active.content),
            )
            // 收集大模型流式增量事件
            mLLMRepository.streamGenerateWithProvider(
                provider = built.provider,
                request = built.request,
                routingSessionKey = "chat:$sessionId",
            ).collect { event ->
                currentCoroutineContext().ensureActive()
                when (event) {
                    is LLMStreamEvent.Delta -> {
                        active = active.copy(content = active.content + event.content)
                        mActiveStreamingGeneration = active
                        // 计算用于 UI 实时展示的正则替换文本（Display 阶段正则）
                        val displayContent = applyStreamingDisplayRegex(active)
                        val uiState = getOrNull<ChatUiState.Normal>() ?: return@collect
                        // 仅在内存中替换当前流式消息内容，避免高频写库
                        uiState.copy(
                            conversationState = uiState.conversationState.copy(
                                generationState = ChatGenerationState.Streaming(
                                    messageId = active.messageId,
                                    content = active.content,
                                ),
                                messages = uiState.conversationState.messages.replaceStreamingMessage(
                                    messageId = active.messageId,
                                    content = displayContent,
                                ),
                            ),
                        ).setup()
                    }

                    LLMStreamEvent.Connected,
                    is LLMStreamEvent.ReasoningDelta,
                    is LLMStreamEvent.Finished -> Unit
                }
            }
            streamCompleted = true
        } finally {
            finishOrdinaryStream(active, streamCompleted)
        }
        refreshUiState(sessionId = sessionId, generationState = ChatGenerationState.Idle)
    }

    /**
     * 在不可取消的收尾阶段提交已接收的正文，并在中断时保留重试目标。
     *
     * - 重生成过程中遇到服务端或网络异常（协程未取消）时直接返回，保留原回复及关联楼层状态。
     * - 主动停止或普通生成的非空残片继续沿用原位落库规则。
     *
     * @param snapshot 停止收集时的原始增量和消息归属。
     * @param completed 是否正常收到了流的终态。
     */
    private suspend fun finishOrdinaryStream(
        snapshot: ActiveStreamingGeneration,
        completed: Boolean,
    ) {
        var committedMessageId: Long? = null
        try {
            // 重生成遇到服务或网络异常（非主动停止取消）时保留原回复，避免残片覆盖旧正文并回滚楼层记忆与剧情。
            val update = snapshot.output as? GenerationOutput.Update
            if (!completed && update?.regenerating == true && currentCoroutineContext().isActive) {
                return
            }
            committedMessageId = withContext(NonCancellable + Dispatchers.IO) {
                // Source 处理可能清空正文，校验必须在替换后执行。
                val content =
                    if (snapshot.content.isBlank()) "" else applyStreamingGeneratedRegex(snapshot)
                if (snapshot.output is GenerationOutput.Update && content.stripThinkBlocks()
                        .isBlank()
                ) {
                    // 中断时保留取消或网络异常，避免空回复错误掩盖原始原因。
                    if (completed) throw LLMEmptyResponseException()
                    return@withContext null
                }
                // 新建消息即使为空也必须进入仓库，以便清理占位。
                val committed = mChatRepository.commitGenerationResult(
                    scripts = snapshot.regexScripts,
                    sessionId = snapshot.sessionId,
                    messageId = snapshot.messageId,
                    source = snapshot.output.source(),
                    content = content,
                    deleteEmptyPlaceholder = snapshot.createdPlaceholder,
                    worldInfoStateJson = snapshot.worldInfoStateJson,
                )
                check(committed != null || content.isBlank()) { "Regex authorization changed" }
                committed
            }
        } finally {
            // 中断后复用已落库的部分回复，避免重试另起气泡。
            if (!completed && committedMessageId != null) {
                mRetryTarget = mRetryTarget?.takeIf { it.sessionId == snapshot.sessionId }
                    ?.copy(targetMessageId = committedMessageId)
            }
            if (mActiveStreamingGeneration?.token === snapshot.token) {
                mActiveStreamingGeneration = null
            }
        }
    }

    /**
     * 启动一个摘要任务，并通过 Mutex 保证串行化执行。
     *
     * 互斥锁确保上一任务完成取消和 NonCancellable UI 收尾后，新任务才启动，
     * 避免旧任务的 finally 块意外关闭新任务刚展示的“总结中”弹窗。
     *
     * @param sessionId 会话 ID
     * @param manual 是否由用户主动触发。
     * @param templates 自动摘要复用的模板；手动摘要在任务内读取。
     * @param persona 自动摘要复用的回复身份；手动摘要在任务内读取。
     * @return 启动的任务 Job
     */
    private suspend fun launchSummaryJob(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot? = null,
        persona: UserPersona? = null,
    ): Job {
        return mSummaryJobMutex.withLock {
            // 取消并等待上一个可能正在执行的总结任务
            mSummaryJob?.cancelAndJoin()
            // 准备摘要的数据库读取也属于阻塞操作，避免此时离开设置或启动其他动作。
            getOrNull<ChatUiState.Normal>()?.let { current ->
                current.copy(dialogState = ChatDialogState.Summarizing).setup()
            }
            // 启动新的总结协程任务
            viewModelScope.launch {
                try {
                    mGenerationActivities.withActivity(
                        conversation = ConversationRef.Single(sessionId),
                        onBusy = {
                            if (manual) {
                                AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_summarizing)
                                    .tryEmit()
                            }
                            false
                        },
                    ) {
                        summarizeSession(
                            sessionId = sessionId,
                            manual = manual,
                            templates = templates,
                            persona = persona,
                        )
                    }
                } finally {
                    // 收尾处理：若弹窗仍处于“总结中”状态，则安全关闭弹窗
                    withContext(NonCancellable) {
                        val currentState = getOrNull<ChatUiState.Normal>()
                        if (currentState != null && currentState.dialogState is ChatDialogState.Summarizing) {
                            currentState.copy(dialogState = ChatDialogState.None).setup()
                        }
                    }
                }
            }.also { job -> mSummaryJob = job }
        }
    }

    /**
     * 检查是否满足自动总结触发条件，并在满足时执行自动总结。
     *
     * 条件包括：
     * - 全局自动总结开关开启。
     * - 会话未暂停自动总结。
     * - 上次总结之后的新增消息数达到全局设定阈值（[AppModel.summaryTriggerMessageCount]）。
     *
     * @param sessionId 会话 ID
     * @param templates 本轮回复使用的模板快照。
     * @param persona 本轮回复使用的有效身份。
     */
    private suspend fun maybeAutoSummarize(
        sessionId: Long,
        templates: PromptTemplateSnapshot,
        persona: UserPersona,
    ) {
        // 只重新检查摘要触发条件，人设沿用已完成回复的快照。
        if (!AppModel.autoSummaryEnabled || AppModel.summaryByContextEnabled) return
        val shouldSummarize = withContext(Dispatchers.IO) {
            // 等待回答的运行仍持有历史版本，此时写入摘要会使恢复失效。
            if (mAgentCoordinator.hasActiveRun(ConversationRef.Single(sessionId))) return@withContext false
            val session = mChatRepository.getSessionById(sessionId)
            if (session?.autoSummaryPaused != false) return@withContext false
            val messageCount = mChatRepository.getUnsummarizedMessageCount(sessionId)
            messageCount > 0 && messageCount >= AppModel.summaryTriggerMessageCount
        }
        if (shouldSummarize) {
            val job =
                launchSummaryJob(
                    sessionId = sessionId,
                    manual = false,
                    templates = templates,
                    persona = persona
                )
            job.join()
        }
    }

    /**
     * 根据全局模式生成 Raw 增量摘要或 Classic 当前上下文摘要，并完成发布或落库。
     *
     * 处理流程：
     * - 读取待总结的消息切片（手动触发时允许重新覆盖最新摘要）。
     * - Raw 使用 [SummaryPromptBuilder] 选择连续前缀，Classic 复用普通聊天上下文。
     * - 调用模型生成摘要正文并进行安全字符清洗（[summarySafeContent]）。
     * - 手动结果连同覆盖边界进入草稿历史；自动结果直接保存至数据库。
     *
     * @param sessionId 会话 ID
     * @param manual 是否由用户主动触发。
     * @param templates 调用方固定的预设快照，为空时读取当前预设。
     * @param persona 自动摘要复用的回复身份；为空时捕获当次身份。
     * @return 成功保存摘要或发布手动草稿时为 true。
     */
    private suspend fun summarizeSession(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot?,
        persona: UserPersona? = null,
    ): Boolean {
        try {
            // 仅手动触发时复用设置页草稿状态，先在内存中生成候选摘要。
            val summaryEditor = mSummaryEditor.takeIf { manual }
            val candidate = generateSummaryCandidate(
                sessionId = sessionId,
                manual = manual,
                templates = templates,
                persona = persona,
                summaryEditor = summaryEditor,
            ) ?: return false

            currentCoroutineContext().ensureActive()

            // 手动摘要发布到草稿历史，自动摘要直接持久化并同步基线。
            if (summaryEditor != null) {
                if (!publishGeneratedSummaryDraft(
                        sessionId = sessionId,
                        summaryEditor = summaryEditor,
                        prepared = candidate.prepared,
                        summaryContent = candidate.content,
                    )
                ) return false
                mSummaryGenerator.budgetNotices.clear(sessionId)
            } else {
                saveAutoSummary(sessionId = sessionId, candidate = candidate)
            }
            if (manual) AppViewEvent.PopupToastMessageByResId(R.string.summary_updated).tryEmit()
            return true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            presentSummaryFailure(
                sessionId = sessionId,
                error = error,
                manual = manual,
                beforeReply = false,
            )
            return false
        }
    }

    /**
     * 在内存中生成一条摘要候选，保留覆盖边界与乐观校验快照。
     *
     * @param sessionId 当前会话 ID。
     * @param manual 是否由用户手动触发。
     * @param templates 固定的预设快照；为空时读取当前激活预设。
     * @param persona 自动摘要复用的有效身份；为空时从会话解析。
     * @param summaryEditor 手动摘要对应的草稿编辑状态；自动摘要为空。
     * @return 成功生成的候选摘要；前置条件不满足或无候选消息时返回 null。
     */
    private suspend fun generateSummaryCandidate(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot?,
        persona: UserPersona?,
        summaryEditor: SummaryEditorState?,
    ): GeneratedSummaryCandidate? {
        // 预算确认可能跨越多次请求，先核对页面仍绑定本次摘要的会话。
        val settings = if (manual) {
            val current = getOrNull<ChatUiState.Normal>() ?: return null
            if (current.page != ChatPage.Settings) return null
            current.settingsState
        } else null
        return mSummaryGenerator.generate(
            sessionId = sessionId,
            manual = manual,
            templates = templates ?: mPromptPresets.getActiveSnapshot(),
            persona = persona,
            draft = summaryEditor?.toGenerationContext(),
            editSession = { settings?.applyToSession(it) ?: it },
            budgetRetry = mSummaryBudgetRetry,
            onBudgetIncrease = ::showSummaryBudgetPrompt,
            onUnavailable = { issue ->
                val message = when (issue) {
                    SummaryPreparationIssue.NoMessages -> R.string.no_unsummarized_messages
                    SummaryPreparationIssue.MissingContext -> R.string.summary_failed
                }
                AppViewEvent.PopupToastMessageByResId(message).tryEmit()
            },
        )
    }

    /**
     * 在 NonCancellable 保护下提交自动摘要并同步会话摘要状态，避免取消留下过期回显。
     *
     * @param sessionId 当前会话 ID。
     * @param candidate 待提交的候选摘要及其乐观校验快照。
     */
    private suspend fun saveAutoSummary(
        sessionId: Long,
        candidate: GeneratedSummaryCandidate,
    ) {
        withContext(NonCancellable) {
            // 自动摘要仍直接提交；提交与基线同步统一收尾，避免取消留下过期回显。
            mSummaryGenerator.commit(sessionId, candidate)
            // 其他未保存的设置草稿和基线保持原样。
            refreshSummaryState(sessionId)
        }
    }

    /**
     * 验证摘要覆盖快照后发布手动草稿，留待用户保存。
     * @param sessionId 当前会话 ID。
     * @param summaryEditor 发起摘要时的编辑状态。
     * @param prepared 实际发送批次的覆盖边界。
     * @param summaryContent 已验证完整的摘要。
     * @return 当前页面仍可显示生成草稿时为 true。
     */
    private suspend fun publishGeneratedSummaryDraft(
        sessionId: Long,
        summaryEditor: SummaryEditorState,
        prepared: PreparedSummaryRequest,
        summaryContent: String,
    ): Boolean {
        val editor = summaryEditor.generated(
            content = summaryContent,
            coveredMessageId = prepared.coveredMessageId,
            inputSnapshot = prepared.inputSnapshot,
            sources = prepared.sourceSummaries,
            intermediateVersions = prepared.intermediateVersions,
        )
        // 本次生成期间可能有其他页面推进覆盖边界，发布前复核草稿基线。
        editor.toCommit()?.let { commit ->
            withContext(Dispatchers.IO) {
                mChatRepository.validateSummaryDraft(sessionId = sessionId, draft = commit)
            }
        }
        currentCoroutineContext().ensureActive()
        val current = getOrNull<ChatUiState.Normal>() ?: return false
        publishSummaryEditor(current, editor)
        return true
    }

    /**
     * 根据摘要的触发位置展示失败，回复前的预算提示保留独立设置入口。
     * @param sessionId 当前会话 ID。
     * @param error 摘要请求或提交失败的原始异常。
     * @param manual 是否由用户主动发起。
     * @param beforeReply 是否在发送普通回复前触发。
     */
    private suspend fun presentSummaryFailure(
        sessionId: Long,
        error: Exception,
        manual: Boolean,
        beforeReply: Boolean,
    ) {
        val imageFailure = classifyGenerationFailure(error) is GenerationFailure.Image
        if (!manual && imageFailure) {
            mChatRepository.updateAutoSummaryPaused(id = sessionId, paused = true)
            getOrNull<ChatUiState.Normal>()?.let { current ->
                current.copy(session = current.session.copy(autoSummaryPaused = true)).setup()
            }
            AppViewEvent.PopupToastMessageByResId(R.string.image_summary_paused).tryEmit()
        }
        // 回复前失败时仍要发送已构建的请求，提示条可与回复同时显示。
        if (beforeReply) {
            // 预算问题由会话订阅统一呈现，避免页面回调和后台任务各自覆盖提示。
            if (!imageFailure && error !is SummaryOutputBudgetTooHighException && error !is SummaryOutputTruncatedException) {
                AppViewEvent.PopupToastMessageByResId(R.string.summary_failed).tryEmit()
            }
            return
        }
        if (error is SummaryDraftConflictException) {
            AppViewEvent.PopupToastMessageByResId(R.string.summary_draft_conflict).tryEmit()
            return
        }
        // 其他入口沿用可包含具体上下文额度的设置引导弹窗。
        val budgetDialog = when (error) {
            is SummaryOutputBudgetTooHighException -> ChatDialogState.SummaryOutputBudgetTooHigh(
                responseTokens = error.responseTokens,
                contextTokens = error.contextTokens,
            )

            is SummaryOutputTruncatedException -> ChatDialogState.SummaryTokenLimit
            else -> null
        }
        if (budgetDialog != null) {
            val uiState = getOrNull<ChatUiState.Normal>() ?: return
            uiState.copy(dialogState = budgetDialog).setup()
            return
        }
        val failure = error.toGenerationFailurePresentation(
            context = mContext, fallbackMessageResId = R.string.summary_failed,
        ) ?: throw error
        val guideDialog = failure.modelSettingsGuide?.toChatDialogState()
        if (guideDialog != null) {
            val uiState = getOrNull<ChatUiState.Normal>() ?: return
            uiState.copy(dialogState = guideDialog).setup()
        } else {
            AppViewEvent.PopupToastMessage(failure.message).tryEmit()
        }
    }

    /**
     * 同步自动摘要的最新持久化结果，设置入口在自动任务期间不可用。
     * @param sessionId 当前单聊会话 ID。
     */
    private suspend fun refreshSummaryState(sessionId: Long) {
        val data = withContext(Dispatchers.IO) {
            mChatRepository.getChatPageData(sessionId = sessionId, pageSize = 1)
        }
        val current = getOrNull<ChatUiState.Normal>() ?: return
        // 摘要操作不能将标题、人设或其他开关草稿视为已保存。
        publishSummaryEditor(
            state = current.copy(
                session = current.session.copy(
                    summarize = data.summary,
                    canResummarize = data.canResummarize,
                ),
            ),
            editor = SummaryEditorState(
                saved = data.summaryVersion,
                latestMessageId = data.latestMessageId,
            ),
        )
    }

    /** 同步私有版本栈与设置页摘要投影。 */
    private fun publishSummaryEditor(state: ChatUiState.Normal, editor: SummaryEditorState) {
        mSummaryEditor = editor
        state.copy(settingsState = state.settingsState.copy(summary = editor.toUiState())).setup()
    }

    /**
     * 记录 Prompt 检查详情，并在发生世界书预算超限或上下文裁剪时弹出 Toast 告警。
     *
     * @param inspection Prompt 结构与裁剪详情报告
     */
    private fun recordPromptInspection(inspection: PromptInspection) {
        mLastPromptInspection = inspection
        val uiState = getOrNull<ChatUiState.Normal>() ?: return
        uiState.copy(hasPromptInspection = true).setup()
        // 检查是否存在世界书超限或上下文被裁剪项
        val hasWorldInfoOverflow =
            inspection.omittedItems.any { it.reason == PromptOmissionReason.WorldInfoBudget }
        val hasContextTrimming =
            inspection.omittedItems.any { it.reason == PromptOmissionReason.ContextBudget }
        // 根据全局配置按需弹出告警 Toast
        when {
            AppModel.worldInfoOverflowAlert && hasWorldInfoOverflow -> {
                AppViewEvent.PopupToastMessageByResId(R.string.world_info_budget_overflow_warning)
                    .tryEmit()
            }

            AppModel.contextTrimmingAlert && hasContextTrimming -> {
                AppViewEvent.PopupToastMessageByResId(R.string.prompt_trimmed_warning).tryEmit()
            }
        }
    }

    /**
     * 从持久化数据层加载并重建单聊页面 UI 状态。
     *
     * 展示特性：
     * - Display 正则：历史消息在内存中执行 Display 阶段正则，以便支持 Markdown 替换，而数据库中的原始 Source 正文保持纯净。
     * - 头像解析：将角色头像本地文件路径解码为 [ImageBitmap]。
     * - 世界书分组：将条目按所属世界书组织并拆分出已启用分组。
     *
     * @param sessionId 会话 ID
     * @param inputDraft 输入框草稿
     * @param page 当前子页面（对话/设置）
     * @param loadState 页面整体加载/保存状态
     * @param generationState 大模型生成状态
     * @param expandedThinkBlockIds 已展开的思考块 ID 集合
     * @param editingMessageId 正在编辑的消息 ID
     * @param editingMessageDraft 正在编辑的消息草稿
     * @param dialogState 当前展示的对话框状态
     * @param messageLimit 从会话末尾保留的消息窗口大小
     * @return 页面及摘要编辑基线，若会话或角色不存在返回 null。
     */
    private suspend fun loadNormalState(
        sessionId: Long,
        inputDraft: String = "",
        page: ChatPage = ChatPage.Conversation,
        loadState: ChatLoadState = ChatLoadState.None,
        generationState: ChatGenerationState = ChatGenerationState.Idle,
        expandedThinkBlockIds: Set<String> = emptySet(),
        editingMessageId: String? = null,
        editingMessageDraft: String = "",
        dialogState: ChatDialogState = ChatDialogState.None,
        messageLimit: Int = MESSAGE_PAGE_SIZE,
    ): LoadedChat? {
        // 查询会话基础数据、角色人设及最近消息窗口
        val session = mChatRepository.getSessionById(sessionId) ?: return null
        // 先确认背景所属角色，让加载页沿用会话背景而不等待完整消息窗口。
        mBackgroundCharacterId.value = session.characterId
        val character = mCharacterRepository.getCharacterById(session.characterId) ?: return null
        // 刷新时保留锚点两侧已经加载的数量，避免恢复页面丢失一侧的阅读窗口。
        val olderWindowSize = mSearchAnchorId?.let { anchor ->
            getOrNull<ChatUiState.Normal>()?.conversationState?.messages
                ?.indexOfFirst { chatMessageUiModel -> chatMessageUiModel.id == anchor.toString() }
                ?.takeIf { value -> value >= 0 }
        }
        val pageData = mChatRepository.getChatPageData(
            sessionId,
            messageLimit,
            mSearchAnchorId,
            olderWindowSize
        )
        val messagePage = pageData.page
        if (mSearchAnchorId != null && messagePage.messages.none { it.id == mSearchAnchorId }) {
            mSearchAnchorId = null
            AppViewEvent.PopupToastMessageByResId(R.string.content_search_missing).tryEmit()
        }
        mUnloadedNewerMessageCount = messagePage.newerMessageCount
        val persona = mPersonas.resolve(session)
        val displayContext = ChatMessageDisplayContext(session.id, persona, character)
        val displayMessages = messagePage.messages.toDisplayMessageItems(
            context = displayContext,
            messageImages = messagePage.messageImages,
            newerMessageCount = messagePage.newerMessageCount,
        ) ?: return null
        mMessageDisplayContext = displayContext
        mOldestLoadedMessageCursor = messagePage.messages.firstOrNull()?.toChatMessageCursor()
        // 获取摘要、世界书及角色头像资源
        val lorebookData = getAllLorebookEntries()
        val enabledIds = mChatRepository.getSessionLorebookEntryIds(session).toSet()
        val avatarImage = character.avatar.takeIf { it.isNotBlank() }?.let { text ->
            mFileRepository.loadAvatarBitmap(text)?.asImageBitmap()
        }
        val characterProvider = mProviderSelectionResolver.getCharacterProviderOrNull(character)
        val summaryProvider = mProviderSelectionResolver.getSummaryProviderOrNull()
        val hasAvailableProvider = characterProvider != null
        val hasExplicitLocalNetworkProvider = listOfNotNull(characterProvider, summaryProvider)
            .any { provider -> isExplicitLocalNetworkHost(provider.baseUrl) }
        val sessionItem = session.toChatSessionItem(
            summary = pageData.summary,
            canResummarize = pageData.canResummarize,
            selection = mPersonas.chatSelection(session.userPersonaId),
            inheritedDescription = mPersonas.chatPersona(session.userPersonaId).description,
            messageCount = messagePage.totalMessageCount,
            enabledIds = enabledIds,
        )
        val summaryEditor = SummaryEditorState(
            saved = pageData.summaryVersion,
            latestMessageId = pageData.latestMessageId,
        )
        // 状态与编辑基线一起返回，由主线程决定是否替换当前草稿。
        val state = ChatUiState.Normal(
            imageState = mImageCoordinator.state,
            page = page,
            loadState = loadState,
            session = sessionItem,
            settingsState = sessionItem.toChatSettingsState(
                inheritedCreatorNotes = character.creatorNotes,
                summary = summaryEditor.toUiState(),
            ),
            character = character.toChatCharacterItem(
                userName = persona.name,
                avatarImage = avatarImage,
            ),
            conversationState = ChatConversationState(
                searchAnchorMessageId = mSearchAnchorId?.toString(),
                canLoadNewerMessages = messagePage.canLoadNewerMessages,
                messages = displayMessages,
                hasAssistantMessage = pageData.hasCharacterMessage,
                canRegenerateLatestReply = pageData.canRegenerateLatestReply,
                canLoadOlderMessages = messagePage.canLoadOlderMessages,
                inputDraft = inputDraft,
                generationState = if (generationState is ChatGenerationState.Failed) {
                    val target = mRetryTarget?.takeIf { item -> item.sessionId == sessionId }
                    val canRetry = target != null && (
                        target.triggerUserMessageId == null ||
                            mChatRepository.getMessageById(target.triggerUserMessageId)?.sessionId == sessionId
                        )
                    generationState.copy(canRetryReply = canRetry)
                } else generationState,
                expandedThinkBlockIds = expandedThinkBlockIds,
                editingMessageId = editingMessageId,
                editingMessageDraft = editingMessageDraft,
            ),
            lorebookState = lorebookData.toChatLorebookGroupItems(
                enabledIds = enabledIds,
                unknownLorebookName = mContext.getString(R.string.unknown_lorebook),
            ).let { groups ->
                ChatLorebookState(
                    groups = groups,
                    enabledGroups = groups.filter { group -> group.enabledCount > 0 },
                )
            },
            streamEnabled = AppModel.streamEnabled,
            showCharacterExamplesSwitch =
                mExampleDialogueBehaviorProvider.current() != ExampleDialogueBehavior.Disabled,
            hasPromptInspection = mLastPromptInspection != null,
            providerBannerState = if (hasAvailableProvider) {
                ProviderBannerState.None
            } else {
                ProviderBannerState.NoProvider
            },
            dialogState = dialogState,
        )
        return LoadedChat(
            state = state,
            summaryEditor = summaryEditor,
            hasExplicitLocalNetworkProvider = hasExplicitLocalNetworkProvider,
        )
    }

    /** 按主线程最新权限快照与明确局域网配置标记收敛顶部互斥提示条状态。 */
    private fun ChatUiState.Normal.withCurrentLocalNetworkState(): ChatUiState.Normal = copy(
        providerBannerState = resolveProviderBannerState(
            hasAvailableProvider = hasAvailableProvider,
            hasExplicitLocalNetworkProvider = mHasExplicitLocalNetworkProvider,
            localNetworkAccess = mLocalNetworkAccess,
        ),
    )

    /**
     * 将一段连续的数据库消息转换为单聊页面展示模型。
     *
     * [newerMessageCount] 保证分批转换时的 Regex depth 仍以会话最新消息为零点，
     * 与一次性转换完整历史的行为保持一致。
     *
     * @receiver 按创建时间正序排列的连续消息。
     * @param context 当前会话和角色的 Display Regex 上下文。
     * @param newerMessageCount 当前片段之后已经加载的消息数量。
     * @param messageImages 当前片段的图片关联。
     * @return 已应用展示正则并拆分思考块的消息。会话已删除时返回空。
     */
    private suspend fun List<ChatMessage>.toDisplayMessageItems(
        context: ChatMessageDisplayContext,
        messageImages: List<MessageWithImages>,
        newerMessageCount: Int = 0,
    ): List<ChatMessageUiModel>? {
        val snapshot =
            mRegexRepository.displaySnapshotOrNull(RegexOwnerType.Chat, context.sessionId)
                ?: return null
        val regexScripts = snapshot.forSpeaker(context.character.id)
        val regexMacros = RegexScriptRuntime.macros(
            userName = context.persona.name,
            characterName = context.character.name,
            userDescription = context.persona.description,
            scenario = context.character.scenario,
        )
        // 每一页只处理自身消息，深度偏移仍覆盖已经加载的较新窗口
        val displayMessages = mapIndexed { index, message ->
            val depth = newerMessageCount + lastIndex - index
            val result = when (message.source) {
                ChatMessage.Source.User -> mRegexProcessor.applyDisplay(
                    input = message.content,
                    source = RegexMessageSource.User,
                    scripts = regexScripts,
                    macros = regexMacros,
                    depth = depth,
                )

                ChatMessage.Source.Char -> mRegexProcessor.applyDisplay(
                    input = message.content,
                    source = RegexMessageSource.Character,
                    scripts = regexScripts,
                    macros = regexMacros,
                    depth = depth,
                )

                ChatMessage.Source.System,
                ChatMessage.Source.Summary -> null
            }
            if (result == null) message else message.copy(content = result)
        }
        val imageMap = messageImages.associate { snapshot ->
            snapshot.key.messageId.toString() to snapshot.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid }
        }
        val imageHashMap = messageImages.associate { snapshot ->
            snapshot.key.messageId.toString() to snapshot.images.mapNotNull { attachment ->
                attachment.file?.hash?.let { hash -> attachment.image.imageUuid to hash }
            }.toMap()
        }
        return displayMessages.toChatMessageItems(
            characterName = context.character.name,
            userName = context.persona.name,
            systemSpeaker = mContext.getString(R.string.system_speaker),
            streamingMessageId = mActiveStreamingGeneration?.messageId,
        ).map { item ->
            item.copy(
                imageUuids = imageMap[item.id].orEmpty(),
                imageHashes = imageHashMap[item.id].orEmpty(),
            )
        }
    }

    /**
     * 辅助刷新 UI 状态函数，自动从当前状态获取默认值并从数据层重载最新状态。
     */
    private suspend fun refreshUiState(
        sessionId: Long,
        inputDraft: String = getOrNull<ChatUiState.Normal>()
            ?.conversationState?.inputDraft.orEmpty(),
        page: ChatPage = getOrNull<ChatUiState.Normal>()?.page ?: ChatPage.Conversation,
        loadState: ChatLoadState = ChatLoadState.None,
        generationState: ChatGenerationState = getOrNull<ChatUiState.Normal>()
            ?.conversationState?.generationState ?: ChatGenerationState.Idle,
        expandedThinkBlockIds: Set<String> = getOrNull<ChatUiState.Normal>()
            ?.conversationState?.expandedThinkBlockIds ?: emptySet(),
        editingMessageId: String? = getOrNull<ChatUiState.Normal>()
            ?.conversationState?.editingMessageId,
        editingMessageDraft: String = getOrNull<ChatUiState.Normal>()
            ?.conversationState?.editingMessageDraft.orEmpty(),
        dialogState: ChatDialogState = getOrNull<ChatUiState.Normal>()?.dialogState
            ?: ChatDialogState.None,
        messageLimit: Int = getOrNull<ChatUiState.Normal>()
            ?.conversationState?.messages?.size
            ?.coerceAtLeast(MESSAGE_PAGE_SIZE)
            ?: MESSAGE_PAGE_SIZE,
        preserveSettingsDraft: Boolean = page == ChatPage.Settings,
    ) {
        // 主动发送或继续生成后展示最新输出，搜索历史窗口只用于阅读。
        if (generationState is ChatGenerationState.Requesting || generationState is ChatGenerationState.Streaming) mSearchAnchorId =
            null
        val dialogBeforeLoad = getOrNull<ChatUiState.Normal>()?.dialogState
        val loaded = withContext(Dispatchers.IO) {
            loadNormalState(
                sessionId = sessionId,
                inputDraft = inputDraft,
                page = page,
                loadState = loadState,
                generationState = generationState,
                expandedThinkBlockIds = expandedThinkBlockIds,
                editingMessageId = editingMessageId,
                editingMessageDraft = editingMessageDraft,
                dialogState = dialogState,
                messageLimit = messageLimit,
            )
        } ?: return
        val currentState = getOrNull<ChatUiState.Normal>() ?: return
        val currentConversation = currentState.conversationState
        val nextState = loaded.state
        if (!preserveSettingsDraft) mSummaryEditor = loaded.summaryEditor
        mHasExplicitLocalNetworkProvider = loaded.hasExplicitLocalNetworkProvider
        // 即时世界书操作或后台恢复只刷新持久化数据，保留原表单草稿及其脏检测基线。
        val settingsState = if (preserveSettingsDraft) {
            currentState.settingsState.withRefreshedPersona(nextState.settingsState)
        } else nextState.settingsState
        // 摘要可能在读取或人设查询期间完成，旧快照不能重新打开进度弹窗。
        val latest = getOrNull<ChatUiState.Normal>() ?: return
        val nextDialog =
            if (dialogState == dialogBeforeLoad) latest.dialogState else nextState.dialogState
        // 消息读取期间任务可能已经完成，发布时沿用主线程最新的绑定，避免旧预览重新出现。
        nextState.copy(
            agentState = mAgentPanelState,
            imageState = mImageCoordinator.state,
            settingsState = settingsState,
            dialogState = nextDialog.resolveExportDialogState(
                isExportActive = mChatExportJob?.isActive == true,
            ),
            conversationState = nextState.conversationState.copy(
                summaryBudgetNoticeResId = latest.conversationState.summaryBudgetNoticeResId,
                writingState = currentConversation.writingState,
                inputDraft = if (mActiveWritingToken != null) currentConversation.inputDraft
                else nextState.conversationState.inputDraft,
                generationState = if (mActiveWritingToken != null) currentConversation.generationState
                else nextState.conversationState.generationState,
            ),
        ).withCurrentLocalNetworkState().setup()
    }

    /**
     * 刷新人设及解绑结果，同时保留用户仍然有效的选择和独立覆盖草稿。
     * @param loaded 最新持久化表单，包含删除人设时固定的原发言者姓名。
     * @return 已更新人设候选、继承预览和相关保存基线的草稿。
     */
    private suspend fun ChatSettingsState.withRefreshedPersona(loaded: ChatSettingsState): ChatSettingsState {
        val baseline = savedSnapshot
        val selectionExists = persona.selectedId == UserPersona.FOLLOW_DEFAULT ||
            loaded.persona.options.any { it.id == persona.selectedId }
        val keepSelection = baseline != null &&
            persona.selectedId != baseline.userPersonaId && selectionExists
        // 仅重新解析用户实际改选的有效身份，避免使用删除前的继承描述。
        val selected = if (keepSelection) withContext(Dispatchers.IO) {
            mPersonas.chatPersonaOrNull(persona.selectedId)
        } else null
        return copy(
            persona = loaded.persona.copy(
                selectedId = if (selected != null) persona.selectedId else loaded.persona.selectedId,
            ),
            inheritedDescription = selected?.description ?: loaded.inheritedDescription,
            userNameDraft = if (baseline != null && userNameDraft != baseline.userName) {
                userNameDraft
            } else loaded.userNameDraft,
            userDescriptionDraft = if (baseline != null && userDescriptionDraft != baseline.userDescription) {
                userDescriptionDraft
            } else loaded.userDescriptionDraft,
            // 只同步外部人设操作影响的字段，标题、摘要等草稿仍使用原来的脏检测基线。
            savedSnapshot = baseline?.copy(
                userPersonaId = loaded.persona.selectedId,
                userName = loaded.userNameDraft,
                userDescription = loaded.userDescriptionDraft,
            ),
        )
    }

    /**
     * 持久化当前会话启用的世界书条目 ID 列表。
     *
     * @param sessionId 会话 ID
     * @param enabledIds 启用的条目 ID 集合
     * @return 是否成功保存；失败时保留弹窗选择并发布本地化提示。
     */
    private suspend fun saveSessionLorebookEntryIds(
        sessionId: Long,
        enabledIds: Set<Long>,
    ): Boolean = try {
        withContext(Dispatchers.IO) {
            mChatRepository.updateSessionLorebookEntryIds(sessionId, enabledIds.toList())
        }
        true
    } catch (_: SQLiteException) {
        AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
        false
    }

    /**
     * 获取数据库中全部世界书及其所有条目的聚合数据。
     */
    private suspend fun getAllLorebookEntries(): ChatLorebookEntryData {
        val lorebooksWithEntries = mLorebookRepository.getRuntimeLorebooks()
        return ChatLorebookEntryData(
            lorebooks = lorebooksWithEntries.associate { it.lorebook.id to it.lorebook },
            entries = lorebooksWithEntries.flatMap { it.entries },
        )
    }

    /**
     * 弹出错误 Toast 并结束当前页面。
     *
     * @param messageResId 字符串资源 ID
     */
    private fun finishWithToast(messageResId: Int) {
        AppViewEvent.PopupToastMessageByResId(messageResId).tryEmit()
        ChatUiState.finished(uiStateFlow.value).setup()
    }

    private companion object {
        /** 聊天页面首次和后续向前加载的单页消息数量。 */
        const val MESSAGE_PAGE_SIZE = 50
    }

    /**
     * 在用户输入文本持久化前执行 Source 正则替换。
     *
     * 处理时序：
     * - 若输入以 `/` 开头，先进入 SlashCommand placement 进行指令宏转换。
     * - 随后进入 UserInput placement 执行用户输入正则。
     * - 编辑已有消息时通过 [isEdit] 激活 runOnEdit 约束。
     *
     * @param sessionId 会话 ID
     * @param input 原始用户文本
     * @param isEdit 是否为编辑已有消息
     * @return 经过正则替换后的文本
     * @param personaOverride 发送开始时固定的身份；编辑消息时读取当前身份。
     */
    private suspend fun applyUserRegex(
        sessionId: Long,
        input: String,
        isEdit: Boolean = false,
        personaOverride: UserPersona? = null,
    ): String {
        val session = mChatRepository.getSessionById(sessionId) ?: return input
        val persona = personaOverride ?: mPersonas.resolve(session)
        val character = mCharacterRepository.getCharacterById(session.characterId) ?: return input
        val scripts = mRegexRepository.chat(sessionId)
        val macros = RegexScriptRuntime.macros(
            userName = persona.name,
            characterName = character.name,
            userDescription = persona.description,
            scenario = character.scenario,
        )
        return mRegexProcessor.applyUserInput(input, scripts, macros, isEdit)
    }

    /**
     * 在 AI 生成文本持久化前执行 Source 正则替换。
     *
     * @param sessionId 会话 ID
     * @param input 原始 AI 生成文本
     * @param isEdit 是否为编辑已有消息
     * @return 经过正则替换后的文本
     */
    private suspend fun applyAiRegex(
        sessionId: Long,
        input: String,
        isEdit: Boolean = false,
    ): String {
        // 编辑和非流式处理从当前会话解析身份，保留两个字段各自的覆盖语义。
        val session = mChatRepository.getSessionById(sessionId) ?: return input
        val persona = mPersonas.resolve(session)
        val character = mCharacterRepository.getCharacterById(session.characterId) ?: return input
        return mRegexProcessor.applyAiResponse(
            input = input,
            scripts = mRegexRepository.chat(sessionId),
            macros = RegexScriptRuntime.macros(
                userName = persona.name,
                characterName = character.name,
                userDescription = persona.description,
                scenario = character.scenario,
            ),
            isEdit = isEdit,
        )
    }

    /**
     * 使用生成启动时冻结的脚本与宏快照，对流式生成的最终文本执行 Source 正则替换。
     *
     * 关键设计：
     * 收尾可能运行在协程取消后的 NonCancellable 区域，因此直接使用快照中的脚本和宏而不再查询数据库，
     * 避免生成途中用户修改脚本导致持久化规则前后不一致。
     *
     * @param snapshot 活跃流式生成的只读快照
     * @return 最终持久化文本
     */
    private fun applyStreamingGeneratedRegex(snapshot: ActiveStreamingGeneration): String {
        return mRegexProcessor.applyGenerated(
            input = snapshot.content,
            source = snapshot.output.source().toRegexMessageSource(),
            scripts = snapshot.regexScripts,
            macros = snapshot.regexMacros,
        )
    }

    /**
     * 对流式生成的增量文本应用 Display 正则替换，仅供 UI 界面实时渲染 Markdown。
     *
     * @param snapshot 活跃流式生成的只读快照
     * @return 用于 UI 展示的替换文本
     */
    private fun applyStreamingDisplayRegex(snapshot: ActiveStreamingGeneration): String {
        if (!AppModel.streamRegexEnabled) return snapshot.content
        return mRegexProcessor.applyDisplay(
            input = snapshot.content,
            source = snapshot.output.source().toRegexMessageSource(),
            scripts = snapshot.regexScripts,
            macros = snapshot.regexMacros,
        )
    }

}
