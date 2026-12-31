package me.kafuuneko.rpclient.feature.groupchat

import me.kafuuneko.rpclient.feature.regexscript.RegexScriptActivity
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.AgentUiCoordinator
import me.kafuuneko.rpclient.feature.agent.model.AgentDialogState
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatAvailableCharacterItem
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatGenerationState
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMemberItem
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMessageCursor
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMessageItem
import me.kafuuneko.rpclient.feature.groupchat.model.LoadedGroupChatMessagePage
import me.kafuuneko.rpclient.feature.groupchat.model.PendingMemberOrder
import me.kafuuneko.rpclient.feature.groupchat.model.filterForQuery
import me.kafuuneko.rpclient.feature.groupchat.model.hasUnsavedChanges
import me.kafuuneko.rpclient.feature.groupchat.model.toGroupChatMessageCursor
import me.kafuuneko.rpclient.feature.groupchat.model.withCurrentAsSavedSnapshot
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatConversationState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatDialogState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatPage
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatSettingsState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiIntent
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatViewEvent
import me.kafuuneko.rpclient.feature.groupchat.presentation.toGroupChatDialogState
import me.kafuuneko.rpclient.feature.groupchat.presentation.withSettingsDraft
import me.kafuuneko.rpclient.feature.llmproviderlist.LLMProviderListActivity
import me.kafuuneko.rpclient.feature.memoryedit.MemoryEditActivity
import me.kafuuneko.rpclient.feature.summarysettings.SummarySettingsActivity
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsActivity
import me.kafuuneko.rpclient.feature.worldbooklist.WorldBookListActivity
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.runtime.AgentWaitingForUser
import me.kafuuneko.rpclient.libs.agent.runtime.ConversationGenerationActivityRegistry
import me.kafuuneko.rpclient.libs.agent.runtime.GroupChatAgentBatchFailure
import me.kafuuneko.rpclient.libs.agent.runtime.GroupChatBatchRetry
import me.kafuuneko.rpclient.libs.agent.runtime.InvalidPublicAnswer
import me.kafuuneko.rpclient.libs.agent.runtime.GroupChatAgentRuntime
import me.kafuuneko.rpclient.libs.appearance.BackgroundPage
import me.kafuuneko.rpclient.libs.appearance.PageBackgroundProvider
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.chat.UserWritingRuntime
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.core.ViewEventWrapper
import me.kafuuneko.rpclient.libs.groupchat.GeneratedGroupSummaryCandidate
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatOutputSanitizer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatPromptBuilder
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyBatch
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyCompletion
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyPreparer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyScheduler
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSpeakerSelector
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSummaryGenerator
import me.kafuuneko.rpclient.libs.groupchat.PreparedGroupRequest
import me.kafuuneko.rpclient.libs.groupchat.PreparedGroupSummaryRequest
import me.kafuuneko.rpclient.libs.groupchat.macroContext
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatActivationStrategy
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatLorebookEntryItem
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatLorebookGroupItem
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatMessageSource
import me.kafuuneko.rpclient.libs.groupchat.model.toEntity
import me.kafuuneko.rpclient.libs.groupchat.model.toGroupChatActivationStrategy
import me.kafuuneko.rpclient.libs.groupchat.model.toGroupChatCharacterCardMode
import me.kafuuneko.rpclient.libs.groupchat.model.toGroupChatMessageSource
import me.kafuuneko.rpclient.libs.groupchat.toSpeakerHistory
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.isExplicitLocalNetworkHost
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.UnsupportedToolCalling
import me.kafuuneko.rpclient.libs.macro.MacroExpansionException
import me.kafuuneko.rpclient.libs.media.CaptionAction
import me.kafuuneko.rpclient.libs.media.CharacterAvatarLoader
import me.kafuuneko.rpclient.libs.media.ImageCaptionEditor
import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.libs.media.ImageExportMetadata
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageCoordinator
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.macro.resolveCharacterUserMacros
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehaviorProvider
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.summary.PreReplySummaryCoordinator
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetNotice
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetRetry
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryOutputBudgetTooHighException
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryOutputTruncatedException
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPreparationIssue
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexMessageSource
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftConflictException
import me.kafuuneko.rpclient.libs.room.model.toSummaryVersion
import me.kafuuneko.rpclient.libs.room.repository.CaptionEditSummary
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.model.ChatWritingState
import me.kafuuneko.rpclient.model.GenerationFailureAction
import me.kafuuneko.rpclient.model.MessageHistoryLoadState
import me.kafuuneko.rpclient.model.ProviderBannerState
import me.kafuuneko.rpclient.model.SummaryEditorState
import me.kafuuneko.rpclient.model.noProviderModelSettingsGuide
import me.kafuuneko.rpclient.model.resolveProviderBannerState
import me.kafuuneko.rpclient.model.strategy
import me.kafuuneko.rpclient.model.toGenerationFailurePresentation
import me.kafuuneko.rpclient.model.toMessageContentParts
import me.kafuuneko.rpclient.model.toUiState
import me.kafuuneko.rpclient.utils.MessageEditPolicy
import me.kafuuneko.rpclient.utils.formatTimestamp
import me.kafuuneko.rpclient.utils.matchesCharacterQuery
import me.kafuuneko.rpclient.utils.stripThinkBlocks
import me.kafuuneko.rpclient.utils.toDefaultChatTitle
import me.kafuuneko.rpclient.utils.toMessageCopyText
import me.kafuuneko.rpclient.utils.toggle
import me.kafuuneko.rpclient.utils.toggleAll
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 多角色群聊页面的 ViewModel（状态持有者与业务控制器）。
 *
 * 核心职责：
 * - 群聊会话管理：初始化加载、多角色成员（Member）管理（增删、静音、排序微调）、群聊设置（设定/提示词覆盖/卡片模式/激活策略）。
 * - 调度与激活策略（Activation Strategy）：
 *   - 手动选择（Manual）：用户点选指定角色发言。
 *   - 自然选择/轮询等自动策略：基于上一轮对话激活文本（Activation Text）与角色匹配规则，自动挑选本轮一位或多位角色顺序发言。
 * - 自动模式（AutoMode）：支持角色自主交谈，单轮生成结束后在延时后继续触发下一位发言者。
 * - 群聊 Prompt 构建与清洗：
 *   - 聚合所有成员角色卡（Join 合并模式或单独模式）、群聊世界书、多成员正则脚本。
 *   - 使用 [GroupChatOutputSanitizer] 清洗大模型可能冒充其他成员发言的多余文本，支持 `trimOtherSpeakers` 截断。
 * - 群聊流式控制与原子持久化：内存更新 UI 状态，收尾时原子写入消息并更新世界书时序快照。
 * - 分段总结（Summary）：自动/手动多角色群聊增量摘要生成与回滚。
 * - 独立分支：复制选定位置的历史与当前配置，原群聊数据保持不变。
 */
class GroupChatViewModel :
    CoreViewModelWithEvent<GroupChatUiIntent, GroupChatUiState>(
        GroupChatUiState.None
    ), KoinComponent {
    // 数据仓库与服务依赖注入
    private val mDeletion by inject<AgentDataLifecycle>()
    private val mGenerationActivities by inject<ConversationGenerationActivityRegistry>()
    private val mAgentCoordinator by inject<AgentUiCoordinator>()
    private val mAgentManager by inject<AgentRunManager>()
    private val mAgentRuntime by inject<GroupChatAgentRuntime>()
    private var mAgentBatchEnabled = false
    private var mHasForegroundAgentFailureDialog = false
    private var mAgentPanelState = AgentUiState()
    private var mAgentObservation: Job? = null

    /** 订阅低频运行摘要，页面刷新不会丢失按运行 ID 保存的展开态。 */
    private fun observeAgent(sessionId: Long) {
        // 群聊切换后只消费新会话的流式预览和持久化运行状态。
        mAgentObservation?.cancel()
        val conversation = ConversationRef.Group(sessionId)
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
                val current = getOrNull<GroupChatUiState.Normal>()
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
        before: GroupChatConversationState,
    ): GroupChatUiState.Normal? {
        val anchor = mSearchAnchorId
        val limit = before.messages.size.coerceAtLeast(MESSAGE_PAGE_SIZE)
        val older =
            anchor?.let { id -> before.messages.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
        val (data, messages) = withContext(Dispatchers.IO) {
            val data = mGroupChatRepository.getGroupChatPageData(sessionId, limit, anchor, older)
                ?: return@withContext null
            val items = data.data.toMessageItems(data.messageImages, data.newerMessageCount)
                ?: return@withContext null
            data to items
        } ?: return null
        val latest = getOrNull<GroupChatUiState.Normal>() ?: return null
        val current = latest.conversationState
        // 用户已切换阅读窗口时，让新的分页结果决定游标。
        if (anchor != mSearchAnchorId || current.messages !== before.messages) return null
        mUnloadedNewerMessageCount = data.newerMessageCount
        mOldestLoadedMessageCursor = data.data.messages.firstOrNull()?.toGroupChatMessageCursor()
        if (latest.page != GroupChatPage.Settings) {
            mSummaryEditor = SummaryEditorState(
                saved = data.data.summary.toSummaryVersion(),
                latestMessageId = data.latestMessageId
            )
        }
        return latest.copy(
            settingsState = latest.settingsState.copy(
                summary = mSummaryEditor.toUiState(),
                canContinueLatestReply = data.hasCharacterMessage,
                canRegenerateLatestReply = latest.members.any { it.id == data.latestReplySpeakerId },
            ),
            conversationState = current.copy(
                messages = messages,
                hasCharacterMessage = data.hasCharacterMessage,
                canLoadNewerMessages = data.canLoadNewerMessages,
                canLoadOlderMessages = data.canLoadOlderMessages,
            ),
        )
    }

    /** 同步根状态及页面私有快照，后台刷新时保留本地展开态、输入草稿和已打开的配置弹窗。 */
    private fun updateAgentPanel(
        state: AgentUiState,
        preserveLocalUi: Boolean = false,
        refreshed: GroupChatUiState.Normal? = null,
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
            mAgentCoordinator.withProgress(ConversationRef.Group(it), localState, mRegexProcessor)
        } ?: localState
        mAgentPanelState = next
        (refreshed ?: getOrNull<GroupChatUiState.Normal>())?.let { current ->
            val inspection = mSessionId?.takeIf { next.tasks.isNotEmpty() }
                ?.let { mAgentManager.inspection(ConversationRef.Group(it)) }
            current.copy(
                agentState = next,
                hasPromptInspection = current.hasPromptInspection || inspection != null,
            ).setup()
        }
    }

    /** 独立编辑正则绑定，保留父页面尚未提交的表单。 */
    @UiIntentObserver(GroupChatUiIntent.OpenRegexGroups::class)
    private fun onOpenRegexGroups() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return

        AppViewEvent.StartActivity(
            RegexScriptActivity::class.java,
            RegexScriptActivity.extras(RegexOwnerType.Group, state.sessionId)
        ).tryEmit()
    }

    /**
     * Agent 控件经同一个宿主意图入口分发，长运行使用独立的生成 Job。
     *
     * @param intent 任务卡片或会话设置发出的操作。
     */
    @UiIntentObserver(GroupChatUiIntent.AgentAction::class)
    private suspend fun onAgentAction(intent: GroupChatUiIntent.AgentAction) {
        val ui = getOrNull<GroupChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val action = intent.action
        if (action == AgentUiAction.ManagePolicy) {
            AppViewEvent.StartActivity(
                ToolSettingsActivity::class.java,
                Bundle().apply { putBoolean(ToolSettingsActivity.OPEN_POLICY, true) }).tryEmit()
            return
        }
        // 草稿和展开状态只影响当前页面，提交回答才会恢复应用作用域内的任务。
        mAgentCoordinator.local(ui.agentState, action)?.let { updateAgentPanel(it); return }
        if (action is AgentUiAction.SubmitAnswer) {
            submitAgentAnswer(ui, sessionId, action)
            return
        }
        try {
            val next = withContext(Dispatchers.IO) {
                mAgentCoordinator.update(
                    ConversationRef.Group(sessionId), ui.agentState, action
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
     * 恢复当前发言者，公开回答未通过校验时允许玩家继续修改。
     * @param ui 提交时的页面快照。
     * @param sessionId 原提问所属群聊。
     * @param action 玩家看到的调用身份与公开选项。
     */
    private suspend fun submitAgentAnswer(
        ui: GroupChatUiState.Normal,
        sessionId: Long,
        action: AgentUiAction.SubmitAnswer,
    ) {
        val question = ui.agentState.question ?: return
        if (mIsGenerating || question.invocationId != action.invocationId) return
        val draft = mAgentPanelState.answerDraft
        val task = runCatching {
            mAgentRuntime.startResume(
                groupId = sessionId,
                answer = draft,
                confirmed = action.confirmed,
                publishToGroup = action.publishToGroup,
                invocationId = action.invocationId,
            )
        }
        currentCoroutineContext().ensureActive()
        clearEditingForGeneration()
        val waitingSpeakerId = ui.agentState.tasks.firstOrNull { it.waiting }?.characterId
        val speakerName = ui.members.firstOrNull { it.id == waitingSpeakerId }?.name ?: ui.title
        mAgentBatchEnabled = true
        mHasForegroundAgentFailureDialog = false
        // 提交确认或回答后立即收起等待卡并进入生成态，避免短暂闪现清除等待按钮并同步跟底。
        mAgentPanelState = mAgentPanelState.copy(
            question = null,
            answerDraft = "",
            publishAnswer = false,
            errorRes = null,
            tasks = mAgentPanelState.tasks.map { item ->
                if (item.id == question.runId) item.copy(waiting = false) else item
            },
        )
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        current.copy(
            agentState = mAgentPanelState,
            conversationState = current.conversationState.copy(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = speakerName,
                    current = 1,
                    total = 1,
                ),
            ),
        ).setup()
        mGenerationJob = viewModelScope.launch {
            var failure: Exception? = null
            var rejected = false
            try {
                val completed = task.getOrThrow().await()
                finishReplyBatches(sessionId, GroupChatGenerationMode.Normal, completed)
            } catch (_: InvalidPublicAnswer) {
                // 校验失败时原问题仍在等待，不能进入生成失败的重试流程。
                rejected = true
            } catch (_: AgentWaitingForUser) {
                // 新提问继续挂起，不将正常等待显示成生成失败。
            } catch (_: CancellationException) {
                // 外部取消后台运行时仍需收起预览，页面本身取消时立即退出。
            } catch (error: Exception) {
                failure = error
            }
            currentCoroutineContext().ensureActive()
            finishAgentAnswer(
                sessionId = sessionId,
                idle = failure == null,
                action = action,
                rejectedDraft = draft.takeIf { rejected },
            )
            // 面板收尾完成后再开放重试，避免用户操作被生成任务的并发守卫拦下。
            failure?.let { error ->
                presentGenerationFailure(
                    sessionId = sessionId,
                    throwable = error,
                    fallbackMessageResId = R.string.generation_failed,
                )
            }
        }
    }

    /**
     * 重新读取等待卡，仅向原调用恢复未提交的草稿，避免覆盖下一次提问。
     * @param sessionId 同一群聊的主键。
     * @param idle 生成失败时由失败弹窗接管终态。
     * @param action 原问题的身份和公开选项。
     * @param rejectedDraft 仅输入校验未通过时保留的原文。
     */
    private suspend fun finishAgentAnswer(
        sessionId: Long,
        idle: Boolean,
        action: AgentUiAction.SubmitAnswer,
        rejectedDraft: String?,
    ) {
        // 仅活跃页面刷新。会话已删除时放弃等待卡和草稿，避免继续读取旧宿主。
        if (idle && !refreshState(generationState = GroupChatGenerationState.Idle)) return
        val panel = mAgentCoordinator.load(ConversationRef.Group(sessionId), mAgentPanelState)
        updateAgentPanel(state = panel, preserveLocalUi = true)

        // 等待期间问题可能被取消或替换，不能把私密草稿带给其他调用。
        if (rejectedDraft == null || panel.question?.invocationId != action.invocationId) {
            return
        }
        updateAgentPanel(
            mAgentPanelState.copy(
                answerDraft = rejectedDraft,
                publishAnswer = action.publishToGroup && panel.question.allowPublishToGroup,
            ),
        )
        AppViewEvent.PopupToastMessageByResId(R.string.agent_public_answer_invalid).tryEmit()
    }

    private val mPersonas by inject<UserPersonaRepository>()
    private val mReplyPreparer by inject<GroupChatReplyPreparer>()
    private val mSummaryGenerator by inject<GroupChatSummaryGenerator>()
    private val mReplyScheduler by inject<GroupChatReplyScheduler>()
    private val mPromptPresets by inject<PromptPresetRepository>()
    private val mFileRepository by inject<FileRepository>()

    /** 分支已经落库后保留导航通知，Activity 重建也能继续消费同一个包装器。 */
    private val mBranchNavigation = MutableSharedFlow<ViewEventWrapper>(replay = 1)

    /** 分支导航专用事件流，普通 Toast 等瞬时事件仍使用通用通道。 */
    val branchNavigationFlow = mBranchNavigation.asSharedFlow()

    private var mReturningFromMemory = false

    /** 以文件 UUID 共享头像，按像素内存限制缓存，避免每条消息重复解码。 */
    private val mAvatarCache = object : LruCache<String, ImageBitmap>(AVATAR_CACHE_SIZE_BYTES) {
        /** 文件仓库使用 ARGB_8888 解码，按每个像素四字节计算缓存占用。 */
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    private var mReplyRetryContext: GroupChatReplyBatch? = null
    private var mAgentBatchRetry: GroupChatBatchRetry? = null

    /** 打开独立范围编辑器，父页面未保存的表单继续由当前 ViewModel 持有。 */
    @UiIntentObserver(GroupChatUiIntent.OpenMemory::class)
    private fun onOpenMemory() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        mReturningFromMemory = true
        AppViewEvent.StartActivity(
            MemoryEditActivity::class.java,
            MemoryEditActivity.extras(MemoryTarget.Group(state.sessionId)),
        ).tryEmit()
    }

    /**
     * 立即切换当前群聊是否继承成员角色通用记忆，不依赖设置页保存按钮提交。
     *
     * @param intent 包含目标继承状态的开关意图。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleInheritCharacterMemory::class)
    private suspend fun onToggleInheritCharacterMemory(
        intent: GroupChatUiIntent.ToggleInheritCharacterMemory,
    ) {
        updateSessionMemorySettings(inherit = intent.enabled, autoRecall = null)
    }

    /**
     * 立即切换当前群聊是否在回复前自动召回记忆，关闭后 Agent 仍可通过工具主动读取。
     *
     * @param intent 包含目标自动召回状态的开关意图。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleAutoRecallMemory::class)
    private suspend fun onToggleAutoRecallMemory(
        intent: GroupChatUiIntent.ToggleAutoRecallMemory,
    ) {
        updateSessionMemorySettings(inherit = null, autoRecall = intent.enabled)
    }

    /** 将群聊记忆策略即时写入数据库并同步刷新设置状态，不影响未保存表单草稿基线。 */
    private suspend fun updateSessionMemorySettings(
        inherit: Boolean?,
        autoRecall: Boolean?,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        val sessionId = mSessionId ?: return
        val nextInherit = inherit ?: uiState.settingsState.inheritCharacterMemory
        val nextRecall = autoRecall ?: uiState.settingsState.autoRecallMemory
        // 仅更新群聊表中的两个记忆开关列，避免回写未提交的设置草稿。
        try {
            withContext(Dispatchers.IO) {
                mMemoryRepository.updateSettings(
                    target = MemoryTarget.Group(sessionId),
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
        val latest = getOrNull<GroupChatUiState.Normal>() ?: return
        latest.copy(
            settingsState = latest.settingsState.copy(
                inheritCharacterMemory = nextInherit,
                autoRecallMemory = nextRecall,
            ),
        ).setup()
    }

    /** 从失败角色恢复剩余轮次；若流式中断留下残缺回复则原位覆盖首位角色，已完成回复及用户图片继续保留。 */
    @UiIntentObserver(GroupChatUiIntent.RetryGeneration::class)
    private suspend fun onRetryGeneration() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if ((uiState.conversationState.generationState as? GroupChatGenerationState.Failed)?.canRetryReply != true) return
        if (mIsGenerating) return
        val retry = mReplyRetryContext?.takeIf { context ->
            context.sessionId == uiState.sessionId && context.speakers.isNotEmpty()
        } ?: return
        // 目标在弹窗展示期间被删除时，移除上下文并给出受控提示。
        val trigger = retry.triggerUserMessageId?.let { id ->
            withContext(Dispatchers.IO) { mGroupChatRepository.getMessageById(id) }
        }
        if (retry.triggerUserMessageId != null && trigger?.sessionId != uiState.sessionId) {
            clearReplyRetry()
            refreshState(
                generationState = GroupChatGenerationState.Idle,
                dialogState = GroupChatDialogState.GenerationFailure(
                    title = mContext.getString(R.string.generation_failed),
                    message = mContext.getString(R.string.message_deleted),
                    canRetry = false,
                ),
            )
            return
        }
        // 用户编辑目标或追加新消息后，旧的原位替换请求不再适用。
        val original = retry.replacingReply
        val changed = when {
            original == null -> false
            retry.truncateFingerprint != null ->
                mGroupChatRepository.regenerationVersion(original) != retry.truncateFingerprint

            else -> mGroupChatRepository.getLatestMessage(retry.sessionId) != original
        }
        if (changed) {
            clearReplyRetry()
            refreshState(
                generationState = GroupChatGenerationState.Idle,
                dialogState = GroupChatDialogState.GenerationFailure(
                    title = mContext.getString(R.string.generation_failed),
                    message = mContext.getString(R.string.no_latest_assistant_reply_to_regenerate),
                    canRetry = false,
                ),
            )
            return
        }
        // 立即关闭失败弹窗并切入生成态，避免点击重试后弹窗停留一帧。
        mHasForegroundAgentFailureDialog = false
        uiState.copy(
            dialogState = GroupChatDialogState.None,
            conversationState = uiState.conversationState.copy(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = retry.speakers.first().character.name,
                    current = 1,
                    total = retry.speakers.size,
                ),
            ),
        ).setup()
        launchGeneration(
            sessionId = retry.sessionId,
            speakers = retry.speakers,
            generationMode = retry.generationMode,
            triggerUserMessageId = retry.triggerUserMessageId,
            initialPersona = retry.persona,
            replacingReply = retry.replacingReply,
            isPartialReplacement = retry.isPartialReplacement,
            truncateFingerprint = retry.truncateFingerprint,
            batchRetry = mAgentBatchRetry,
        )
    }

    /**
     * 将群聊生成异常映射为统一的失败对话框状态，并按失败类型决定是否保留断点重试上下文。
     *
     * - 模型配置类错误引导前往模型设置并清理重试快照；
     * - 瞬时/运行错误在仍有待发言角色时开放弹窗内「重试」按钮，标题注明中断角色与剩余人数；
     * - 内容/附件约束仅展示说明并提供关闭按钮。
     *
     * @param sessionId 当前群聊 ID
     * @param throwable 捕获到的生成异常
     * @param fallbackMessageResId 兜底失败标题及默认提示资源 ID
     */
    private suspend fun presentGenerationFailure(
        sessionId: Long,
        throwable: Throwable,
        fallbackMessageResId: Int,
    ) {
        val cause = if (throwable is GroupChatAgentBatchFailure) {
            mReplyRetryContext = throwable.remaining
            mAgentBatchRetry = throwable.retry
            throwable.failure
        } else throwable
        if (cause is AgentWaitingForUser) {
            clearReplyRetry()
            refreshState(generationState = GroupChatGenerationState.Idle)
            return
        }
        if (cause is UnsupportedToolCalling) {
            clearReplyRetry()
            showUnsupportedModels(cause)
            refreshState(generationState = GroupChatGenerationState.Idle)
            return
        }
        val failure = cause.toGenerationFailurePresentation(
            context = mContext,
            fallbackMessageResId = fallbackMessageResId,
        ) ?: return
        // 仅瞬时/运行失败且当前批次仍有未完成角色时开放弹窗重试，其余失败立即清理。
        val retry = mReplyRetryContext?.takeIf { context ->
            failure.action == GenerationFailureAction.Retry
                && context.sessionId == sessionId
                && context.speakers.isNotEmpty()
        }
        val canRetry = retry != null
        if (!canRetry) {
            mReplyRetryContext = null
            mAgentBatchRetry = null
        }
        val dialogTitle = if (retry != null) {
            val speakerName = retry.speakers.first().character.name
            if (retry.speakers.size > 1) {
                mContext.getString(
                    R.string.group_chat_reply_failed_speakers,
                    speakerName,
                    retry.speakers.size,
                )
            } else {
                mContext.getString(R.string.group_chat_reply_failed_speaker, speakerName)
            }
        } else {
            mContext.getString(fallbackMessageResId)
        }
        val guide = failure.modelSettingsGuide
        // 无法原地重试但存在模型配置引导时，直接复用配置引导弹窗状态，避免主次动作倒挂。
        val shouldGuideModelSettingsOnly =
            guide != null && (failure.action == GenerationFailureAction.ConfigureModel || !canRetry)
        val dialogState = if (shouldGuideModelSettingsOnly) {
            guide.toGroupChatDialogState()
        } else {
            GroupChatDialogState.GenerationFailure(
                title = dialogTitle,
                message = failure.message,
                canRetry = canRetry,
                showModelSettings = guide != null,
            )
        }
        mHasForegroundAgentFailureDialog = mAgentBatchEnabled
        refreshState(
            generationState = GroupChatGenerationState.Failed(
                message = failure.message,
                canRetryReply = canRetry,
            ),
            dialogState = dialogState,
        )
    }

    /**
     * 外部停止只取消应用任务，仍在等待它的页面需要释放本地生成标记。
     * @param sessionId 被取消任务所属的会话。
     */
    private suspend fun releaseCancelledAgentWait(sessionId: Long) {
        // 让立即取消的任务也完成 Job 登记。离页或本页主动取消时由原入口收尾。
        yield()
        if (mSessionId != sessionId || mGenerationJob !== currentCoroutineContext()[Job]) return
        val ui = getOrNull<GroupChatUiState.Normal>() ?: return
        if (ui.conversationState.generationState !is GroupChatGenerationState.Generating) return
        // 只撤下本轮等待，保留最新消息、草稿和其他页面新开的运行面板。
        clearReplyRetry()
        ui.copy(
            conversationState = ui.conversationState.copy(generationState = GroupChatGenerationState.Idle),
        ).setup()
    }

    /** 丢弃旧恢复目标，同时撤下仍显示在失败状态中的重试标记。 */
    private fun clearReplyRetry() {
        mReplyRetryContext = null
        mAgentBatchRetry = null
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val failed =
            uiState.conversationState.generationState as? GroupChatGenerationState.Failed ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                generationState = failed.copy(
                    canRetryReply = false,
                ),
            ),
        ).setup()
    }

    /** 结束页面时释放头像缓存和本 ViewModel 拥有的未提交图片。 */
    override fun onCleared() {
        clearReplyRetry()
        mAvatarCache.evictAll()
        mAddMembersAvatarLoader.clear()
        super.onCleared()
        CoroutineScope(Dispatchers.IO).launch { mImageCoordinator.releaseDrafts() }
    }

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
                getOrNull<GroupChatUiState.Normal>()?.copy(imageState = state)?.setup()
            },
        )
    }

    /**
     * 只同步当前会话的持久化摘要，避免覆盖未提交的设置草稿。
     *
     * @param summary 修改历史图片说明后仍然有效的摘要和消息边界。
     */
    private fun onCaptionSaved(summary: CaptionEditSummary) {
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        if (current.page != GroupChatPage.Conversation) return
        if (summary.conversation != ConversationRef.Group(current.sessionId)) return
        val editor =
            SummaryEditorState(saved = summary.saved, latestMessageId = summary.latestMessageId)
        publishSummaryEditor(state = current, editor = editor)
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
    @UiIntentObserver(GroupChatUiIntent.ImageAction::class)
    private suspend fun onImageAction(intent: GroupChatUiIntent.ImageAction) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val action = intent.action
        val shouldBlockImageMutation = mImageCoordinator.state.loadState.isBusy
            && (action is MessageImageAction.Choose
            || action is MessageImageAction.Remove
            || action is MessageImageAction.Move)
        if (shouldBlockImageMutation) return
        val shouldBlockImageActionDuringGeneration = mIsGenerating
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
                GroupChatViewEvent.PickImages.tryEmit()
            }

            MessageImageAction.CopyMarkdownRef -> mImageCoordinator.copyMarkdownReference()
                ?.let { reference ->
                    GroupChatViewEvent.CopyText(reference).tryEmit()
                }

            // 在线图先下载再唤起保存器，等待期间不能阻塞停止生成和关闭预览。
            MessageImageAction.Save -> viewModelScope.launch {
                val metadata = mImageCoordinator.beginSave() ?: return@launch
                GroupChatViewEvent.SaveImage(metadata).emit()
            }

            else -> mImageCoordinator.handle(action)
        }
    }

    private val mGroupChatRepository by inject<GroupChatRepository>()
    private val mCharacterRepository by inject<CharacterRepository>()
    private val mLLMRepository by inject<LLMRepository>()
    private val mProviderSelectionResolver by inject<LLMProviderSelectionResolver>()
    private val mExampleDialogueBehaviorProvider by inject<ExampleDialogueBehaviorProvider>()
    private val mPromptBuilder by inject<GroupChatPromptBuilder>()
    private val mWritingRuntime by inject<UserWritingRuntime>()
    private var mWritingReasoning = ""
    private val mSpeakerSelector by inject<GroupChatSpeakerSelector>()
    private val mOutputSanitizer by inject<GroupChatOutputSanitizer>()
    private val mLorebookRepository by inject<LorebookRepository>()
    private val mMemoryRepository by inject<MemoryRepository>()
    private val mRegexRepository by inject<RegexScriptRepository>()
    private val mRegexProcessor by inject<RegexMessageProcessor>()
    private val mContext by inject<Context>()
    private val mBackgrounds by inject<PageBackgroundProvider>()

    /** 群聊及其设置子页共享同一组背景参数。 */
    val backgroundFlow by lazy {
        mBackgrounds.observe(BackgroundPage.Group)
    }

    /** 当前页面绑定的群聊会话 ID。 */
    private var mUnloadedNewerMessageCount = 0
    private var mSearchAnchorId: Long? = null
    private var mSessionId: Long? = null
    private var mMessageEditPolicy = MessageEditPolicy()

    /** 当前正在运行的模型生成任务协程 Job，用于停止生成并防止并发请求。 */
    private var mGenerationJob: Job? = null
    private val mIsGenerating: Boolean
        get() = mGenerationJob?.isCompleted == false || mAgentPanelState.running


    private val mSummaryBudgetRetry = SummaryBudgetRetry()

    /** 首次页面读取任务，加载期间返回时取消。 */
    private var mInitialLoadJob: Job? = null

    /** 当前流式生成在数据库中创建的占位消息 ID。 */
    private var mStreamingMessageId: Long? = null

    /** 重生成的目标快照，取消或失败时保留原正文及后续历史。 */
    private var mStreamingOriginalReply: GroupChatMessage? = null

    /** 当前流式生成已累计接收到的原始文本内容。 */
    private var mStreamingContent: String = ""

    /** 本次生成固定绑定的正则脚本列表快照。 */
    private var mStreamingRegexScripts: List<ScopedRegexScript> = emptyList()

    /** 本次生成固定绑定的正则宏快照（包含群聊成员名单等宏）。 */
    private var mStreamingRegexMacros: Map<String, String> = emptyMap()

    /** 标记最终持久化的 Source 正则是否已执行，防止在收尾阶段重复执行。 */
    private var mStreamingRegexApplied: Boolean = false

    /** 最近一次实际发送给模型请求的 Prompt 检查报告。 */
    private var mLastPromptInspection: PromptInspection? = null

    /** 一次成员拖动的原始顺序与等待持久化的最终顺序。 */
    private var mPendingMemberOrder: PendingMemberOrder? = null

    /** 添加成员选择器弹窗中的异步检索任务。 */
    private var mAddMembersSearchJob: Job? = null

    /** 添加成员候选角色的头像 UUID 索引，供按需缩略图解码使用。 */
    private var mAvailableCharacterAvatarUuids: Map<Long, String> = emptyMap()

    /** 添加成员弹窗专用的视口驱动头像缩略图加载器。 */
    private val mAddMembersAvatarLoader by lazy {
        CharacterAvatarLoader(
            mFileRepository = mFileRepository,
            mScope = viewModelScope,
            mOnAvatarsUpdated = ::publishLoadedAddMemberAvatars,
        )
    }

    /** 当前消息窗口最早记录的稳定分页游标。 */
    private var mOldestLoadedMessageCursor: GroupChatMessageCursor? = null

    /** 分页消息执行 Display Regex 所需的不含消息正文的群聊聚合快照。 */
    private var mMessageDisplayContext: GroupChatData? = null

    /** 摘要历史、原始输入和保存基线由页面任务持有。 */
    private var mSummaryEditor = SummaryEditorState()

    private val mLocalNetworkPermissionStore by inject<LocalNetworkPermissionStore>()
    private var mLocalNetworkAccess = LocalNetworkAccess.Available
    private var mHasExplicitLocalNetworkProvider = false

    /** 加载结果在主线程统一更新页面和编辑基线。 */
    private data class LoadedGroupChat(
        val state: GroupChatUiState.Normal,
        val summaryEditor: SummaryEditorState,
        val availableCharacterAvatarUuids: Map<Long, String>,
        val unloadedNewerMessageCount: Int,
        val messageDisplayContext: GroupChatData,
        val oldestLoadedMessageCursor: GroupChatMessageCursor?,
        val searchAnchorMissing: Boolean,
        val hasExplicitLocalNetworkProvider: Boolean,
    )

    /**
     * 校验会话参数并进入独立加载态，首次读取完成后发布正常页面。
     *
     * @param intent 包含 sessionId 的初始化意图
     */
    @UiIntentObserver(GroupChatUiIntent.Init::class)
    private fun onInit(intent: GroupChatUiIntent.Init) {
        if (!isStateOf<GroupChatUiState.None>()) return
        // 解析会话 ID
        val sessionId = intent.sessionId?.toLongOrNull()
        if (sessionId == null) {
            finishWithToast(R.string.invalid_session_id)
            return
        }
        mSessionId = sessionId
        mSearchAnchorId = intent.searchMessageId
        // 首次读取独立运行，让加载页面可以响应返回并取消任务。
        GroupChatUiState.Loading.setup()
        mInitialLoadJob = viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                loadState(
                    sessionId = sessionId,
                    inputDraft = "",
                    searchAnchorId = intent.searchMessageId
                )
            }
            if (loaded == null) {
                finishWithToast(R.string.group_chat_not_found)
                return@launch
            }
            // 完整聚合状态准备好后再开放会话交互。
            applyLoadedContext(loaded)
            mSummaryEditor = loaded.summaryEditor
            loaded.state.withCurrentLocalNetworkState().setup()
            observeAgent(sessionId)
        }
    }

    /**
     * 同步系统局域网权限状态并刷新群聊顶部授权横幅。
     * @param intent 页面宿主上报的系统权限说明标记。
     */
    @UiIntentObserver(GroupChatUiIntent.LocalNetworkPermissionChanged::class)
    private suspend fun onLocalNetworkPermissionChanged(
        intent: GroupChatUiIntent.LocalNetworkPermissionChanged,
    ) {
        // 权限回调可能先于页面初始化，加载完成后也使用这份快照。
        val access = mLocalNetworkPermissionStore.sync(showRationale = intent.showRationale)
        mLocalNetworkAccess = access
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        uiState.withCurrentLocalNetworkState().setup()
    }

    /**
     * 处理横幅上的局域网授权操作，交由宿主申请权限或打开系统设置。
     * @param intent 用户选择的授权入口。
     */
    @UiIntentObserver(GroupChatUiIntent.AllowLocalNetwork::class)
    private fun onAllowLocalNetwork(intent: GroupChatUiIntent.AllowLocalNetwork) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val banner = uiState.providerBannerState as? ProviderBannerState.LocalNetworkPermission
            ?: return
        GroupChatViewEvent.RequestLocalNetworkAccess(
            openSettings = intent.openSettings || banner.openSettings,
        ).tryEmit()
    }

    /**
     * 页面从后台恢复时的刷新处理，保持当前草稿、选中发言人、生成状态与对话框。
     */
    @UiIntentObserver(GroupChatUiIntent.Resume::class)
    private suspend fun onResume() {
        // 下载可能恰好在 Activity 重建期间完成，只补发尚未被系统选择器接手的事件。
        mImageCoordinator.pendingSaveLaunch?.let { GroupChatViewEvent.SaveImage(it).emit() }
        val panelSessionId = mSessionId
        if (panelSessionId != null && mAgentPanelState.settingsLoaded && mAgentPanelState.enabled) {
            val refreshedPanel = withContext(Dispatchers.IO) {
                mAgentCoordinator.load(
                    ConversationRef.Group(panelSessionId),
                    mAgentPanelState,
                    settings = true
                )
            }
            updateAgentPanel(refreshedPanel, preserveLocalUi = true)
        }
        // 独立记忆页不会改动群聊表单，返回时保留全部待保存设置及成员顺序。
        if (mReturningFromMemory) {
            mReturningFromMemory = false
            return
        }
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking()) return
        // 返回页面时重新确认文件可读性，避免外部编辑或文件删除后仍展示旧头像。
        mAvatarCache.evictAll()
        val refreshed = refreshState(
            inputDraft = uiState.conversationState.inputDraft,
            selectedSpeakerId = uiState.conversationState.selectedSpeakerId,
            generationState = uiState.conversationState.generationState,
            editingMessageId = uiState.conversationState.editingMessageId,
            editingMessageDraft = uiState.conversationState.editingMessageDraft,
            dialogState = uiState.dialogState,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
            preserveLiveRuntimeState = true,
        )
        if (!refreshed && getOrNull<GroupChatUiState.Normal>() != null) {
            mGenerationJob?.cancel()
            clearReplyRetry()
            GroupChatUiState.finished(uiStateFlow.value).setup()
            return
        }
        val latest = getOrNull<GroupChatUiState.Normal>() ?: return
        if (latest.page == GroupChatPage.Settings) {
            val regexSummary = withContext(Dispatchers.IO) {
                mRegexRepository.summary(RegexDestination(RegexOwnerType.Group, latest.sessionId))
            }
            getOrNull<GroupChatUiState.Normal>()
                ?.takeIf { it.page == GroupChatPage.Settings }
                ?.let { current ->
                    current.copy(
                        settingsState = current.settingsState.copy(regexSummary = regexSummary),
                    )
                }
                ?.setup()
        }
    }

    /** 历史定位后继续向较新消息分页，保留现有历史窗口与阅读位置。 */
    @UiIntentObserver(GroupChatUiIntent.LoadNewerMessages::class)
    private suspend fun onLoadNewerMessages() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val displayContext = mMessageDisplayContext ?: return
        val lastId = state.conversationState.messages.lastOrNull()?.id ?: return
        if (!state.conversationState.canLoadNewerMessages || state.conversationState.historyLoadState.isBusy) return
        state.copy(conversationState = state.conversationState.copy(historyLoadState = MessageHistoryLoadState.LoadingNewer))
            .setup()
        // 分页只转换新窗口，避免重新执行全部已展示正文的 Display 处理。
        try {
            val loaded = withContext(Dispatchers.IO) {
                val page =
                    mGroupChatRepository.getMessagePageAfter(sessionId, lastId, MESSAGE_PAGE_SIZE)
                        ?: return@withContext null
                val items = displayContext.copy(messages = page.messages).toMessageItems(
                    messageImages = page.messageImages,
                    newerMessageCount = page.newerMessageCount,
                ) ?: return@withContext null
                items to page
            }
            val current = getOrNull<GroupChatUiState.Normal>() ?: return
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
            val current = getOrNull<GroupChatUiState.Normal>()
            current?.copy(conversationState = current.conversationState.copy(historyLoadState = MessageHistoryLoadState.None))
                ?.setup()
        }
    }

    /**
     * 用户到达已加载的最新消息后退出搜索定位，保留现有窗口与草稿。
     *
     * @param intent 产生滚动事件时的尾消息 ID，用于排除分页或刷新前的过期事件。
     */
    @UiIntentObserver(GroupChatUiIntent.ReachLatestMessage::class)
    private fun onReachLatestMessage(intent: GroupChatUiIntent.ReachLatestMessage) {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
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
    @UiIntentObserver(GroupChatUiIntent.ReturnToLatest::class)
    private suspend fun onReturnToLatest() {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        mSearchAnchorId = null
        refreshState()
    }

    /**
     * 用户滚动到群聊消息窗口顶部时向前加载一页历史消息。
     *
     * - 使用创建时间和消息 ID 组成的稳定游标处理同时间消息。
     * - 生成与摘要继续读取完整持久化历史，不依赖当前 UI 消息窗口。
     * - 合并时保留加载期间可能发生的尾部状态更新。
     */
    @UiIntentObserver(GroupChatUiIntent.LoadOlderMessages::class)
    private suspend fun onLoadOlderMessages() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val sessionId = mSessionId ?: return
        val cursor = mOldestLoadedMessageCursor ?: return
        val displayContext = mMessageDisplayContext ?: return
        if (!uiState.conversationState.canLoadOlderMessages
            || uiState.conversationState.historyLoadState.isBusy
        ) return

        // 先发布加载标记，阻止列表顶部连续发出相同请求
        uiState.copy(conversationState = uiState.conversationState.copy(historyLoadState = MessageHistoryLoadState.LoadingOlder))
            .setup()
        val loadedPage = try {
            withContext(Dispatchers.IO) {
                val page = mGroupChatRepository.getMessagePageBefore(
                    sessionId = sessionId,
                    beforeCreateTime = cursor.createTime,
                    beforeMessageId = cursor.messageId,
                    pageSize = MESSAGE_PAGE_SIZE,
                )
                LoadedGroupChatMessagePage(
                    items = displayContext.copy(messages = page.messages).toMessageItems(
                        newerMessageCount = mUnloadedNewerMessageCount + uiState.conversationState.messages.size,
                        messageImages = page.messageImages,
                    ) ?: return@withContext null,
                    cursor = page.messages.firstOrNull()?.toGroupChatMessageCursor(),
                    canLoadOlderMessages = page.canLoadOlderMessages,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        if (loadedPage == null) {
            val currentState = getOrNull<GroupChatUiState.Normal>() ?: return
            currentState.copy(
                conversationState = currentState.conversationState.copy(historyLoadState = MessageHistoryLoadState.None),
            ).setup()
            return
        }

        // 使用最新状态合并页面，避免覆盖流式生成的末尾消息内容
        val currentState = getOrNull<GroupChatUiState.Normal>() ?: return
        val existingIds = currentState.conversationState.messages.mapTo(mutableSetOf()) { it.id }
        val olderItems = loadedPage.items.filterNot { it.id in existingIds }
        mOldestLoadedMessageCursor = loadedPage.cursor ?: cursor
        currentState.copy(
            conversationState = currentState.conversationState.copy(
                messages = olderItems + currentState.conversationState.messages,
                canLoadOlderMessages = loadedPage.canLoadOlderMessages,
                historyLoadState = MessageHistoryLoadState.None,
            ),
        ).setup()
    }

    /**
     * 处理返回事件。
     *
     * - 加载期间返回会取消首次读取；
     * - 设置页返回先收起可关闭弹窗，有未保存修改时询问是否保存，无修改则切回对话页；
     * - 离开对话页时收尾普通流式任务，Agent 批次由应用继续执行。
     */
    @UiIntentObserver(GroupChatUiIntent.Back::class)
    private suspend fun onBack() {
        val uiState = uiStateFlow.value
        if (uiState !is GroupChatUiState.Normal && uiState !is GroupChatUiState.Loading) return
        if (uiState is GroupChatUiState.Normal && uiState.dialogState is GroupChatDialogState.ConfirmSummaryBudgetIncrease) {
            onDismissDialog()
            return
        }
        if (uiState is GroupChatUiState.Normal && uiState.dialogState.isBlocking()) return
        if (uiState is GroupChatUiState.Normal && uiState.page == GroupChatPage.Settings) {
            requestCloseSettings(uiState = uiState, dismissOpenDialog = true)
            return
        }
        // 等待首次读取或生成任务退出，再发布保留当前画面的结束态。
        mInitialLoadJob?.cancelAndJoin()
        mGenerationJob?.cancelAndJoin()
        persistOrDeleteStreamingMessage()
        clearReplyRetry()
        GroupChatUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 打开群聊设置页面（[GroupChatPage.Settings]）。
     */
    @UiIntentObserver(GroupChatUiIntent.OpenSettings::class)
    private suspend fun onOpenSettings() {
        // 已有阻塞弹窗或生成任务时不进入设置，避免交错提交草稿。
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Conversation) return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        val sessionId = requireNotNull(mSessionId)
        // 按当前会话读取任务面板、正则摘要与最新记忆开关，准备好后再切换页面。
        val (agentPanel, regexSummary, freshSession) = withContext(Dispatchers.IO) {
            Triple(
                first = mAgentCoordinator.load(
                    ConversationRef.Group(sessionId),
                    mAgentPanelState,
                    settings = true,
                ),
                second = mRegexRepository.summary(
                    RegexDestination(
                        RegexOwnerType.Group,
                        sessionId
                    )
                ),
                third = mGroupChatRepository.getSessionById(sessionId),
            )
        }
        updateAgentPanel(agentPanel)
        uiState.copy(
            agentState = mAgentPanelState,
            page = GroupChatPage.Settings,
            settingsState = uiState.settingsState.copy(
                inheritCharacterMemory = freshSession?.inheritCharacterMemory
                    ?: uiState.settingsState.inheritCharacterMemory,
                autoRecallMemory = freshSession?.autoRecallMemory
                    ?: uiState.settingsState.autoRecallMemory,
                regexSummary = regexSummary,
            ),
        ).setup()
    }

    /** 打开当前群聊会话的世界书快捷管理对话框。 */
    @UiIntentObserver(GroupChatUiIntent.ShowSessionLoreDialog::class)
    private fun onShowSessionLoreDialog() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        val groups = uiState.settingsState.lorebookGroups
        val enabledEntryIds = groups.flatMap { it.entries }
            .filter { it.enabled }
            .mapTo(mutableSetOf()) { it.id }
        uiState.copy(
            dialogState = GroupChatDialogState.SessionLorebook(
                query = "",
                visibleGroups = groups,
                enabledEntryIds = enabledEntryIds,
                showSelectedOnly = false,
            ),
        ).setup()
    }

    /**
     * 更新群聊快捷管理对话框中的世界书搜索词与过滤结果。
     * @param intent 用于过滤会话世界书名称、关键词或正文的搜索词。
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeSessionLorebookDialogQuery::class)
    private fun onChangeSessionLorebookDialogQuery(
        intent: GroupChatUiIntent.ChangeSessionLorebookDialogQuery,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.SessionLorebook ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                query = intent.value,
                visibleGroups = uiState.settingsState.lorebookGroups.filterForQuery(
                    query = intent.value,
                    selectedEntryIds = dialogState.enabledEntryIds.takeIf { dialogState.showSelectedOnly },
                ),
            ),
        ).setup()
    }

    /**
     * 切换群聊世界书选择器弹窗中的“仅看已启用”筛选状态。
     * @param intent 是否只显示当前会话已勾选的条目。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleSessionLorebookDialogSelectedOnly::class)
    private fun onToggleSessionLorebookDialogSelectedOnly(
        intent: GroupChatUiIntent.ToggleSessionLorebookDialogSelectedOnly,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.SessionLorebook ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                showSelectedOnly = intent.selectedOnly,
                visibleGroups = uiState.settingsState.lorebookGroups.filterForQuery(
                    query = dialogState.query,
                    selectedEntryIds = dialogState.enabledEntryIds.takeIf { intent.selectedOnly },
                ),
            ),
        ).setup()
    }

    /**
     * 切换群聊快捷管理对话框草稿中的单个条目。
     * @param intent 待切换的会话世界书条目 ID。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleSessionLorebookDialogEntry::class)
    private fun onToggleSessionLorebookDialogEntry(
        intent: GroupChatUiIntent.ToggleSessionLorebookDialogEntry,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.SessionLorebook ?: return
        // 校验目标条目归属有效分组后再切换草稿，并按筛选态刷新可见结果
        val entryExists = uiState.settingsState.lorebookGroups.any { group ->
            group.entries.any { entry -> entry.id == intent.entryId }
        }
        if (!entryExists) return
        val nextEnabledIds = dialogState.enabledEntryIds.toggle(intent.entryId)
        uiState.copy(
            dialogState = dialogState.copy(
                enabledEntryIds = nextEnabledIds,
                visibleGroups = if (dialogState.showSelectedOnly) {
                    uiState.settingsState.lorebookGroups.filterForQuery(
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
     * 切换群聊快捷管理对话框草稿中的整个世界书分组。
     * @param intent 待整本切换的会话世界书 ID。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleSessionLorebookDialogGroup::class)
    private fun onToggleSessionLorebookDialogGroup(
        intent: GroupChatUiIntent.ToggleSessionLorebookDialogGroup,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.SessionLorebook ?: return
        // 分组开关始终作用于完整分组，不受当前搜索结果裁剪影响
        val entryIds = uiState.settingsState.lorebookGroups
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
                    uiState.settingsState.lorebookGroups.filterForQuery(
                        query = dialogState.query,
                        selectedEntryIds = nextEnabledIds,
                    )
                } else {
                    dialogState.visibleGroups
                },
            ),
        ).setup()
    }

    /** 打开群聊设置页的添加成员多选检索弹窗，仅展示尚未加入当前群聊的角色卡。 */
    @UiIntentObserver(GroupChatUiIntent.ShowAddMembersDialog::class)
    private fun onShowAddMembersDialog() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        if (uiState.page != GroupChatPage.Settings) return
        val candidates = uiState.settingsState.availableCharacters.filterNot { it.alreadyMember }
        if (candidates.isEmpty()) return
        mAddMembersSearchJob?.cancel()
        uiState.copy(
            dialogState = GroupChatDialogState.AddMembers(
                query = "",
                showSelectedOnly = false,
                visibleCharacters = candidates,
                selectedCharacterIds = emptySet(),
            ),
        ).setup()
        mAddMembersAvatarLoader.registerCharacters(mAvailableCharacterAvatarUuids)
    }

    /**
     * 根据添加成员弹窗当前可见窗口按需加载候选角色头像缩略图。
     * @param intent 成员选择器当前可见角色及头像显示尺寸。
     */
    @UiIntentObserver(GroupChatUiIntent.VisibleAddMemberCharactersChanged::class)
    private fun onVisibleAddMemberCharactersChanged(
        intent: GroupChatUiIntent.VisibleAddMemberCharactersChanged,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState !is GroupChatDialogState.AddMembers) return
        mAddMembersAvatarLoader.updateVisibleCharacters(
            characterIds = intent.characterIds,
            targetSizePx = intent.targetSizePx,
        )
    }

    /**
     * 在添加成员选择器弹窗内后台筛选可添加角色。
     * @param intent 用于筛选可添加成员的搜索词。
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeAddMembersQuery::class)
    private fun onChangeAddMembersQuery(intent: GroupChatUiIntent.ChangeAddMembersQuery) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddMembers ?: return
        mAddMembersSearchJob?.cancel()
        uiState.copy(dialogState = dialogState.copy(query = intent.value)).setup()
        val candidates = uiState.settingsState.availableCharacters.filterNot { it.alreadyMember }
        // 后台计算匹配角色 ID，回写时使用最新的候选池和勾选状态。
        mAddMembersSearchJob = viewModelScope.launch {
            val matchedIds = withContext(Dispatchers.Default) {
                val context = currentCoroutineContext()
                candidates.filter { character ->
                    context.ensureActive()
                    matchesCharacterQuery(
                        name = character.name,
                        description = character.description,
                        tags = character.tags,
                        query = intent.value,
                    )
                }.mapTo(HashSet()) { character -> character.id }
            }
            val current = getOrNull<GroupChatUiState.Normal>() ?: return@launch
            val currentDialog = current.dialogState as? GroupChatDialogState.AddMembers
                ?: return@launch
            if (currentDialog.query == intent.value) {
                val latestCandidates = current.settingsState.availableCharacters
                    .filterNot { it.alreadyMember }
                current.copy(
                    dialogState = currentDialog.copy(
                        visibleCharacters = latestCandidates
                            .filter { character ->
                                character.id in matchedIds &&
                                    (!currentDialog.showSelectedOnly || character.id in currentDialog.selectedCharacterIds)
                            },
                    ),
                ).setup()
            }
        }
    }

    /**
     * 切换添加成员选择器弹窗中的“仅看已选”筛选状态。
     * @param intent 是否只显示待添加的成员。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleAddMembersSelectedOnly::class)
    private fun onToggleAddMembersSelectedOnly(
        intent: GroupChatUiIntent.ToggleAddMembersSelectedOnly,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddMembers ?: return
        mAddMembersSearchJob?.cancel()
        // 叠加“仅看已选”与当前搜索词，仅展示尚未入群且满足条件的候选角色
        val candidates = uiState.settingsState.availableCharacters.filterNot { it.alreadyMember }
        val filtered = candidates
            .filter { character ->
                (!intent.selectedOnly || character.id in dialogState.selectedCharacterIds) &&
                    matchesCharacterQuery(
                        name = character.name,
                        description = character.description,
                        tags = character.tags,
                        query = dialogState.query,
                    )
            }
        uiState.copy(
            dialogState = dialogState.copy(
                showSelectedOnly = intent.selectedOnly,
                visibleCharacters = filtered,
            ),
        ).setup()
    }

    /**
     * 切换添加成员选择器草稿中单个角色的待添加状态。
     * @param intent 在添加成员草稿中切换的角色 ID。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleAddMemberSelection::class)
    private fun onToggleAddMemberSelection(intent: GroupChatUiIntent.ToggleAddMemberSelection) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddMembers ?: return
        // 仅允许切换尚未加入群聊的合法候选角色，并按筛选态同步列表
        val candidates = uiState.settingsState.availableCharacters.filterNot { it.alreadyMember }
        if (candidates.none { character -> character.id == intent.characterId }) return
        val nextSelectedIds = dialogState.selectedCharacterIds.toggle(intent.characterId)
        uiState.copy(
            dialogState = dialogState.copy(
                selectedCharacterIds = nextSelectedIds,
                visibleCharacters = if (dialogState.showSelectedOnly) {
                    candidates
                        .filter { character ->
                            character.id in nextSelectedIds &&
                                matchesCharacterQuery(
                                    name = character.name,
                                    description = character.description,
                                    tags = character.tags,
                                    query = dialogState.query,
                                )
                        }
                } else {
                    dialogState.visibleCharacters
                },
            ),
        ).setup()
    }

    /** 批量确认并将已勾选角色加入当前群聊，同时保留设置页其余未保存草稿。 */
    @UiIntentObserver(GroupChatUiIntent.ConfirmAddMembers::class)
    private suspend fun onConfirmAddMembers() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddMembers ?: return
        mAddMembersSearchJob?.cancel()
        // 按候选列表顺序收集待加入角色，保证追加排序号稳定可预期
        val orderedIds = uiState.settingsState.availableCharacters
            .filter { character -> !character.alreadyMember && character.id in dialogState.selectedCharacterIds }
            .map { character -> character.id }
        if (orderedIds.isEmpty()) {
            mAddMembersAvatarLoader.clearVisibleCharacters()
            uiState.copy(dialogState = GroupChatDialogState.None).setup()
            return
        }
        try {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.addMembers(
                    sessionId = uiState.sessionId,
                    characterIds = orderedIds,
                )
            }
        } catch (_: SQLiteException) {
            // 写入失败时继续展示选择和头像，用户可以调整候选或重试。
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            return
        }
        mAddMembersAvatarLoader.clearVisibleCharacters()
        refreshState(
            page = uiState.page,
            dialogState = GroupChatDialogState.None,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /** 打开群聊设置页的添加世界书弹窗，仅列出尚未启用的候选世界书。 */
    @UiIntentObserver(GroupChatUiIntent.ShowAddLorebooksDialog::class)
    private fun onShowAddLorebooksDialog() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        if (uiState.page != GroupChatPage.Settings) return
        val candidateGroups = uiState.settingsState.lorebookGroups.filter { it.enabledCount == 0 }
        if (candidateGroups.isEmpty()) return
        uiState.copy(
            dialogState = GroupChatDialogState.AddLorebooks(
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
    @UiIntentObserver(GroupChatUiIntent.ChangeAddLorebooksQuery::class)
    private fun onChangeAddLorebooksQuery(intent: GroupChatUiIntent.ChangeAddLorebooksQuery) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddLorebooks ?: return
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
    @UiIntentObserver(GroupChatUiIntent.ToggleAddLorebooksSelectedOnly::class)
    private fun onToggleAddLorebooksSelectedOnly(
        intent: GroupChatUiIntent.ToggleAddLorebooksSelectedOnly,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddLorebooks ?: return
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
    @UiIntentObserver(GroupChatUiIntent.ToggleAddLorebooksGroup::class)
    private fun onToggleAddLorebooksGroup(intent: GroupChatUiIntent.ToggleAddLorebooksGroup) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddLorebooks ?: return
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
    @UiIntentObserver(GroupChatUiIntent.ToggleAddLorebooksEntry::class)
    private fun onToggleAddLorebooksEntry(intent: GroupChatUiIntent.ToggleAddLorebooksEntry) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddLorebooks ?: return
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

    /** 确认将新勾选的世界书条目合并至当前群聊启用集合，并保留设置页未保存草稿。 */
    @UiIntentObserver(GroupChatUiIntent.ConfirmAddLorebooks::class)
    private suspend fun onConfirmAddLorebooks() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.AddLorebooks ?: return
        if (dialogState.selectedEntryIds.isEmpty()) {
            uiState.copy(dialogState = GroupChatDialogState.None).setup()
            return
        }
        // 将本次新增条目与当前已启用条目合并后持久化，避免覆盖原有启用配置
        val validEntryIds = uiState.settingsState.lorebookGroups
            .flatMap { group -> group.entries }
            .mapTo(mutableSetOf()) { entry -> entry.id }
        val currentEnabledIds = uiState.settingsState.lorebookGroups
            .flatMap { group -> group.entries }
            .filter { entry -> entry.enabled }
            .mapTo(mutableSetOf()) { entry -> entry.id }
        val mergedIds = (currentEnabledIds + dialogState.selectedEntryIds).intersect(validEntryIds)
        if (!saveSessionLorebookEntryIds(uiState.sessionId, mergedIds)) return
        refreshState(
            page = uiState.page,
            dialogState = GroupChatDialogState.None,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /** 更新添加成员弹窗的视口头像快照。 */
    private fun publishLoadedAddMemberAvatars(avatars: Map<Long, ImageBitmap>) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? GroupChatDialogState.AddMembers ?: return
        uiState.copy(dialogState = dialog.copy(characterAvatars = avatars)).setup()
    }

    /** 跳转至全局世界书管理界面，并关闭当前快捷管理对话框。 */
    @UiIntentObserver(GroupChatUiIntent.OpenWorldBookManager::class)
    private fun onOpenWorldBookManager() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        uiState.copy(dialogState = GroupChatDialogState.None).setup()
        AppViewEvent.StartActivity(WorldBookListActivity::class.java).tryEmit()
    }

    /** 关闭摘要预算提示并打开通用摘要设置，返回后可重新发起摘要。 */
    @UiIntentObserver(GroupChatUiIntent.OpenSummarySettings::class)
    private fun onOpenSummarySettings() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val hasSettingsEntry = when (uiState.dialogState) {
            GroupChatDialogState.SummaryTokenLimit,
            is GroupChatDialogState.SummaryOutputBudgetTooHigh -> true

            GroupChatDialogState.None -> uiState.page == GroupChatPage.Conversation &&
                uiState.conversationState.summaryBudgetNoticeResId != null

            else -> false
        }
        if (!hasSettingsEntry) return
        // 打开设置只关闭提示，摘要成功后才清除该问题。
        mSummaryGenerator.budgetNotices.dismiss(uiState.sessionId)
        uiState.copy(
            dialogState = GroupChatDialogState.None,
            conversationState = uiState.conversationState.copy(summaryBudgetNoticeResId = null),
        ).setup()
        AppViewEvent.StartActivity(
            activity = SummarySettingsActivity::class.java,
        ).tryEmit()
    }

    /** 关闭回复前摘要的预算提示。 */
    @UiIntentObserver(GroupChatUiIntent.DismissSummaryBudgetNotice::class)
    private fun onDismissSummaryBudgetNotice() {
        mSessionId?.let(mSummaryGenerator.budgetNotices::dismiss)
    }

    /** 独立更新会话提示，避免干扰当前成员的生成状态。 */
    private fun setSummaryBudgetNotice(@StringRes messageResId: Int?) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val conversation = uiState.conversationState
        if (conversation.summaryBudgetNoticeResId == messageResId) return
        uiState.copy(
            conversationState = conversation.copy(summaryBudgetNoticeResId = messageResId),
        ).setup()
    }

    /**
     * 打开全局模型服务配置管理界面。
     */
    @UiIntentObserver(GroupChatUiIntent.OpenProviderSettings::class)
    private fun onOpenProviderSettings() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        // 从网络故障弹窗前往授权时，保留原弹窗和重试目标，返回后可继续本轮。
        val failureDialog = uiState.dialogState as? GroupChatDialogState.GenerationFailure
        if (failureDialog?.showModelSettings != true) {
            val dismissingFailureDialog = failureDialog != null
                || uiState.dialogState is GroupChatDialogState.ModelSettingsGuide
            mReplyRetryContext = null
            mAgentBatchRetry = null
            val nextAgentState = if (dismissingFailureDialog) {
                consumeForegroundAgentFailure(sessionId = mSessionId)
            } else {
                uiState.agentState
            }
            val conversation = uiState.conversationState
            val nextGenerationState =
                if (conversation.generationState is GroupChatGenerationState.Failed) {
                    GroupChatGenerationState.Idle
                } else {
                    conversation.generationState
                }
            uiState.copy(
                agentState = nextAgentState,
                dialogState = GroupChatDialogState.None,
                conversationState = conversation.copy(generationState = nextGenerationState),
            ).setup()
        }
        AppViewEvent.StartActivity(LLMProviderListActivity::class.java).tryEmit()
    }

    /**
     * 打开 Prompt 检查器对话框，展示群聊最近一次请求的 Prompt 组成结构。
     */
    @UiIntentObserver(GroupChatUiIntent.OpenPromptInspector::class)
    private fun onOpenPromptInspector() {
        if (mAgentBatchEnabled || mLastPromptInspection == null) mSessionId?.let {
            mAgentManager.inspection(ConversationRef.Group(it))?.let(::recordPromptInspection)
        }
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking()) return
        val inspection = mLastPromptInspection
        if (inspection == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.prompt_inspector_unavailable).tryEmit()
            return
        }
        uiState.copy(dialogState = GroupChatDialogState.PromptInspector(inspection)).setup()
    }

    /**
     * 复制 Prompt 检查器中的指定文本项到剪贴板。
     *
     * @param intent 包含文本内容的意图
     */
    @UiIntentObserver(GroupChatUiIntent.CopyPromptItem::class)
    private fun onCopyPromptItem(intent: GroupChatUiIntent.CopyPromptItem) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        GroupChatViewEvent.CopyText(intent.text).tryEmit()
    }

    /**
     * 关闭群聊设置页面；若存在未保存修改则先弹出保存确认对话框。
     */
    @UiIntentObserver(GroupChatUiIntent.CloseSettings::class)
    private suspend fun onCloseSettings() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Settings) return
        requestCloseSettings(uiState = uiState, dismissOpenDialog = false)
    }

    /**
     * 放弃群聊设置页中尚未保存的草稿，并重新加载持久化配置后切回对话主页面。
     */
    @UiIntentObserver(GroupChatUiIntent.DiscardSettingsChanges::class)
    private suspend fun onDiscardSettingsChanges() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Settings) return
        if (uiState.dialogState != GroupChatDialogState.UnsavedSettingsChanges) return
        closeSettingsWithoutSaving(uiState)
    }

    /**
     * 统一处理从群聊设置页离开的请求。
     *
     * - 阻塞性进度弹窗期间忽略离开请求；
     * - 允许关闭弹窗时，先收起当前非阻塞弹窗；
     * - 若表单存在未保存修改则弹出保存确认对话框，否则直接切回对话页。
     *
     * @param uiState 当前群聊页面状态
     * @param dismissOpenDialog 是否在存在非阻塞弹窗时先关闭弹窗
     */
    private suspend fun requestCloseSettings(
        uiState: GroupChatUiState.Normal,
        dismissOpenDialog: Boolean,
    ) {
        if (uiState.dialogState.isBlocking()) return
        if (uiState.dialogState != GroupChatDialogState.None) {
            if (dismissOpenDialog) onDismissDialog()
            return
        }
        if (uiState.settingsState.hasUnsavedChanges()) {
            uiState.copy(dialogState = GroupChatDialogState.UnsavedSettingsChanges).setup()
            return
        }
        closeSettingsWithoutSaving(uiState)
    }

    /** 丢弃设置草稿并刷新回群聊对话页，保留对话页原有输入草稿与已选发言人。 */
    private suspend fun closeSettingsWithoutSaving(uiState: GroupChatUiState.Normal) {
        mAgentPanelState = mAgentPanelState.copy(dialog = AgentDialogState.None)
        refreshState(
            page = GroupChatPage.Conversation,
            inputDraft = uiState.conversationState.inputDraft,
            selectedSpeakerId = uiState.conversationState.selectedSpeakerId,
            dialogState = GroupChatDialogState.None,
        )
    }

    /** 判断当前对话框是否属于不可随意打断的阻塞进度状态。 */
    private fun GroupChatDialogState.isBlocking(): Boolean = when (this) {
        is GroupChatDialogState.ConfirmSummaryBudgetIncrease,
        GroupChatDialogState.Saving,
        GroupChatDialogState.Branching,
        GroupChatDialogState.Deleting,
        GroupChatDialogState.Summarizing -> true

        else -> false
    }

    /**
     * 修改群聊输入框草稿文本。
     *
     * @param intent 包含草稿文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeInputDraft::class)
    private fun onChangeInputDraft(intent: GroupChatUiIntent.ChangeInputDraft) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.conversationState.generationState is GroupChatGenerationState.Impersonating) return
        uiState.copy(conversationState = uiState.conversationState.copy(inputDraft = intent.value))
            .setup()
    }

    /**
     * 用户点击选择群聊发言者。
     *
     * 行为分发：
     * - 手动模式（Manual）：在 UI 上高亮选中该角色作为下次发送时的发言者。
     * - 自动/其他策略模式：点击头像视为“强制立即触发该成员发言一轮”。
     *
     * @param intent 包含目标角色 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.SelectSpeaker::class)
    private suspend fun onSelectSpeaker(intent: GroupChatUiIntent.SelectSpeaker) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Conversation || uiState.dialogState.isBlocking()) return
        val member = uiState.members
            .firstOrNull { it.id == intent.characterId } ?: return
        // 手动模式下仅切换 UI 选中的发言人
        if (uiState.activeActivationStrategy == GroupChatActivationStrategy.Manual) {
            if (member.muted) return
            uiState.copy(
                conversationState = uiState.conversationState.copy(selectedSpeakerId = intent.characterId),
            ).setup()
            return
        }
        // 自动或其他策略模式下，点击头像视为强制触发该角色立即生成一轮回复
        if (mIsGenerating) return
        val members = withContext(Dispatchers.IO) {
            mGroupChatRepository.getMembers(uiState.sessionId)
        }
        val forcedSpeaker = members.firstOrNull { it.character.id == intent.characterId } ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = forcedSpeaker.character.name,
                    current = 1,
                    total = 1,
                ),
            ),
        ).setup()
        launchGeneration(uiState.sessionId, listOf(forcedSpeaker))
    }

    /**
     * 切换群聊成员的静音（禁言）状态。
     *
     * 保护规则：群聊中必须至少保留一个非静音的活跃成员。
     *
     * @param intent 包含目标角色 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleMemberMuted::class)
    private suspend fun onToggleMemberMuted(intent: GroupChatUiIntent.ToggleMemberMuted) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        val member = uiState.members
            .firstOrNull { it.id == intent.characterId } ?: return
        // 保护规则：群聊中必须至少保留一位活跃（未禁言）成员
        if (!member.muted && uiState.members.count { !it.muted } <= 1) {
            AppViewEvent.PopupToastMessageByResId(R.string.group_chat_keep_one_active_member)
                .tryEmit()
            return
        }
        // 异步写库更新静音状态
        withContext(Dispatchers.IO) {
            mGroupChatRepository.updateMemberMuted(
                sessionId = uiState.sessionId,
                characterId = member.id,
                muted = !member.muted,
            )
        }
        // 刷新状态并清除非法的已选发言人
        refreshState(
            inputDraft = uiState.conversationState.inputDraft,
            selectedSpeakerId = uiState.conversationState.selectedSpeakerId
                ?.takeIf { it != member.id || member.muted },
        )
    }

    /**
     * 校验群聊当前是否存在可用模型服务；若无可用服务则唤起引导弹窗。
     *
     * @return true 表示已就绪，false 表示已拦截并弹出引导
     */
    private suspend fun ensureProviderConfigured(): Boolean {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return false
        if (!uiState.hasAvailableProvider) {
            val guide = noProviderModelSettingsGuide(mContext)
            uiState.copy(dialogState = guide.toGroupChatDialogState()).setup()
            return false
        }
        return true
    }

    /**
     * 发送群聊消息并启动多角色发言流程。
     *
     * 业务流程：
     * - 提取输入并执行用户 Source 正则；
     * - 计算激活文本（若用户有输入则使用用户输入，否则取上一条非系统消息作为激活参考）；
     * - 由 [GroupChatSpeakerSelector] 依激活策略选取本轮发言角色列表（可能为 1 人或多人）；
     * - 若有非空用户输入，持久化用户消息；
     * - 启动 [launchGeneration] 执行多角色发言循环。
     */
    @UiIntentObserver(GroupChatUiIntent.SendMessage::class)
    private suspend fun onSendMessage() {
        try {
            val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
            if (!ensureProviderConfigured()) return
            // 并发拦截
            if (mIsGenerating) {
                AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
                return
            }
            val sessionId = mSessionId ?: return
            if (mImageCoordinator.state.loadState.isBusy) return
            val images = mImageCoordinator.draftInputs()
            val rawInput = uiState.conversationState.inputDraft.trim()
            val selectionData = withContext(Dispatchers.IO) {
                mGroupChatRepository.getSpeakerSelectionData(
                    sessionId = sessionId,
                    includeSpeakerPool = rawInput.isBlank() && images.isEmpty(),
                )
            } ?: return
            val initialData = GroupChatData(
                persona = mPersonas.resolve(selectionData.session),
                session = selectionData.session,
                members = selectionData.members,
                messages = emptyList(),
                summary = null,
            )
            // 执行用户输入端 Source 正则
            val input = applySourceRegex(initialData, rawInput)
            val isUserInput = rawInput.isNotBlank() || images.isNotEmpty()
            // 有原文输入但经 Source 正则清空且无附件时提示用户，避免误走空框接话并丢失草稿或等待提问。
            if (isUserInput && input.isBlank() && images.isEmpty()) {
                AppViewEvent.PopupToastMessageByResId(R.string.group_chat_input_filtered).tryEmit()
                return
            }
            // 确定激活文本（若有用户输入使用用户输入，否则使用上一条消息）
            val activationText = if (isUserInput) {
                input
            } else {
                selectionData.latestNonSystemContent
            }
            // 由调度策略选择器选出本轮发言角色列表
            val speakers = mSpeakerSelector.select(
                session = initialData.session,
                members = initialData.members,
                history = selectionData.toSpeakerHistory(),
                activationText = activationText,
                isUserInput = isUserInput,
                manualCharacterId = uiState.conversationState.selectedSpeakerId,
            )
            if (speakers.isEmpty()) {
                AppViewEvent.PopupToastMessageByResId(R.string.group_chat_select_speaker).tryEmit()
                return
            }
            if (images.isNotEmpty() && !AppModel.imageCaptionEnabled) {
                val unsupported = speakers.any { member ->
                    mImageCapabilities.resolve(
                        mProviderSelectionResolver.requireCharacterProvider(
                            member.character
                        ).toConfig()
                    ) ==
                        ImageInputSetting.Unsupported
                }
                if (unsupported) {
                    AppViewEvent.PopupToastMessageByResId(R.string.image_error_unsupported)
                        .tryEmit()
                    return
                }
            }
            // 验证所有发言角色后才中止上一任务并消费草稿，能力不足时仍可修改输入。
            if (selectionData.session.agentEnabled) {
                try {
                    mAgentRuntime.requireToolSpeakers(speakers)
                } catch (error: UnsupportedToolCalling) {
                    showUnsupportedModels(error)
                    return
                }
                if (!isUserInput) {
                    checkWaitingImage(sessionId, speakers)
                }
            }
            clearReplyRetry()
            clearEditingForGeneration()
            // 若有用户输入则持久化一条 User 消息；保护只属于本次选出的角色。
            suspend fun startReply(triggerId: Long?) = launchGeneration(
                sessionId = sessionId, speakers = speakers, triggerUserMessageId = triggerId,
                initialPersona = initialData.persona, fromSend = true,
            )
            if (isUserInput) {
                mImageCoordinator.submitWithRewrites { finalInputs, hashRewrites ->
                    val finalContent = MarkdownImageUri.rewriteLocalHashes(input, hashRewrites)
                    // 提交期间独占会话，阻止另一页面同时恢复即将被替换的旧提问。
                    val message =
                        mGenerationActivities.withActivity(ConversationRef.Group(sessionId)) {
                            mGroupChatRepository.createUserMessageWithImages(
                                sessionId = sessionId,
                                content = finalContent,
                                images = finalInputs.filterIsInstance<MessageImageInput.Prepared>(),
                                speakerNameSnapshot = initialData.persona.name,
                            )
                        }
                    // 在同一次不可取消的提交收尾中登记批次，页面稍后才读取消息并展示进度。
                    startReply(message.key.messageId)
                }
            } else {
                // 无新用户消息时没有写入事务，继续沿用发言前的显式替换。
                mAgentCoordinator.replaceWaiting(ConversationRef.Group(sessionId))
                startReply(null)
            }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val failure = error.toGenerationFailurePresentation(
                context = mContext, fallbackMessageResId = R.string.image_error_invalid,
            )
            failure?.let { AppViewEvent.PopupToastMessage(it.message).tryEmit() }
        }
    }

    /** 按全局输出设置代写一次用户发言，不进入成员轮询或自动对话。 */
    @UiIntentObserver(GroupChatUiIntent.ImpersonateUser::class)
    private suspend fun onImpersonateUser() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        if (mIsGenerating || mImageCoordinator.state.loadState.isBusy) return
        if (!ensureProviderConfigured()) return
        // 成员只提供模型和角色卡上下文；手动模式未指定成员时仍可代写。
        val selected = state.conversationState.selectedSpeakerId
        val memberId = state.members.firstOrNull { it.id == selected && !it.muted }?.id
            ?: state.members.firstOrNull { !it.muted }?.id
        if (memberId == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.group_chat_select_speaker).tryEmit()
            return
        }
        if (state.page == GroupChatPage.Settings &&
            !saveSettingsDraft(state, page = GroupChatPage.Conversation)
        ) return
        clearReplyRetry()
        clearEditingForGeneration()
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        val output = ImpersonationOutput.fromKey(AppModel.impersonationOutput)
        val draft =
            current.conversationState.inputDraft.takeIf { output == ImpersonationOutput.Draft }
        // 空草稿也走输入框路径，历史输出则保留原输入和待发送附件。
        current.copy(
            page = GroupChatPage.Conversation,
            conversationState = current.conversationState.copy(
                generationState = GroupChatGenerationState.Impersonating(writing = draft?.let { ChatWritingState() }),
            ),
        ).setup()
        mGenerationJob = viewModelScope.launch {
            runUserImpersonation(current.sessionId, memberId, draft)
        }
    }

    /**
     * 固定本轮成员、人设与预设；草稿只更新输入框，历史模式独立提交一条用户消息。
     * @param memberId 为本轮请求提供上下文的成员 ID。
     * @param draft 可空的未发送文字快照，null 表示输出到历史记录。
     */
    private suspend fun runUserImpersonation(sessionId: Long, memberId: Long, draft: String?) {
        mAgentBatchEnabled = false
        try {
            val templates = mPromptPresets.getActiveSnapshot()
            val prepared = mReplyPreparer.prepare(
                sessionId = sessionId, templates = templates,
                generationMode = GroupChatGenerationMode.Impersonate, userWritingDraft = draft,
            ) { members -> members.first { it.character.id == memberId } }
            recordPromptInspection(prepared.result.inspection)
            // 输入框模式不产生持久化轮次，也不推进摘要和世界书时序。
            mGenerationActivities.withActivity(ConversationRef.Group(sessionId)) {
                if (draft != null) generateUserDraft(sessionId, prepared, draft)
                else generateUserMessage(sessionId, prepared)
            }
            if (draft == null && AppModel.autoSummaryEnabled) {
                refreshState(generationState = GroupChatGenerationState.Impersonating())
                maybeAutoSummarize(sessionId, templates)
            }
            refreshState(generationState = GroupChatGenerationState.Idle)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            presentGenerationFailure(
                sessionId = sessionId,
                throwable = error,
                fallbackMessageResId = R.string.impersonation_failed,
            )
        } finally {
            mWritingReasoning = ""
        }
    }

    /** 从点击时的草稿末尾追加累计正文，推理仅在用户展开详情时可见。 */
    private suspend fun generateUserDraft(
        sessionId: Long,
        prepared: PreparedGroupRequest,
        original: String
    ) {
        var hasBody = false
        mWritingRuntime.generate(
            provider = prepared.provider, request = prepared.result.request,
            routingSessionKey = "group-chat:$sessionId", streaming = AppModel.streamEnabled,
        ).collect { progress ->
            currentCoroutineContext().ensureActive()
            val state = getOrNull<GroupChatUiState.Normal>() ?: return@collect
            val active =
                state.conversationState.generationState as? GroupChatGenerationState.Impersonating
                    ?: return@collect
            val writing = active.writing ?: return@collect
            // 各次回调都是累计快照，始终接在同一份原文后面。
            mWritingReasoning = progress.reasoning
            hasBody = progress.body.isNotBlank()
            state.copy(
                conversationState = state.conversationState.copy(
                    inputDraft = if (hasBody) original + progress.body else original,
                    generationState = active.copy(writing = writing.withProgress(progress)),
                )
            ).setup()
        }
        if (!hasBody) AppViewEvent.PopupToastMessageByResId(R.string.user_writing_no_body).tryEmit()
    }

    /** 展开或折叠输入框代写的推理详情。 */
    @UiIntentObserver(GroupChatUiIntent.ToggleWritingReasoning::class)
    private fun onToggleWritingReasoning() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        val active =
            state.conversationState.generationState as? GroupChatGenerationState.Impersonating
                ?: return
        val writing = active.writing ?: return
        state.copy(
            conversationState = state.conversationState.copy(
                generationState = active.copy(writing = writing.toggleReasoning(mWritingReasoning)),
            )
        ).setup()
    }

    /** 用户消息先在内存中预览；成功、停止或断流时只提交已收到的非空正文。 */
    private suspend fun generateUserMessage(sessionId: Long, prepared: PreparedGroupRequest) {
        val data = prepared.data
        val macros = prepared.macros
        val streaming = AppModel.streamEnabled
        var raw = ""
        val saved: Boolean
        try {
            // 阅读历史窗口时切回对话末尾，用户发言预览不占用数据库消息 ID。
            if (mSearchAnchorId != null) {
                mSearchAnchorId = null
                refreshState()
            }
            val time = System.currentTimeMillis().formatTimestamp("HH:mm")
            collectGroupResponse(sessionId, prepared, streaming) { content ->
                raw = content
                if (streaming) {
                    val display =
                        if (!AppModel.streamRegexEnabled) content else mRegexProcessor.applyDisplay(
                            content,
                            RegexMessageSource.User,
                            prepared.scripts,
                            macros
                        )
                    showUserMessagePreview(display, data.persona.name, time)
                }
            }
        } finally {
            // 停止或断流也提交已经返回的正文；尚无正文时不创建记录。
            saved = withContext(NonCancellable + Dispatchers.IO) {
                saveGeneratedUserMessage(sessionId, raw, prepared, macros)
            }
        }
        if (!saved) throw LLMEmptyResponseException()
    }

    /** 使用用户消息样式显示流式预览，待请求结束后由数据库记录替换。 */
    private fun showUserMessagePreview(content: String, userName: String, time: String) {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        val preview = GroupChatMessageItem(
            id = PREVIEW_USER_MESSAGE_ID, source = GroupChatMessageSource.User,
            speakerName = userName, content = content, time = time, isStreaming = true,
        )
        state.copy(
            conversationState = state.conversationState.copy(
                generationState = GroupChatGenerationState.Impersonating(preview = preview),
            )
        ).setup()
    }

    /**
     * 按群聊截断设置清洗用户发言，执行一次用户 Source 正则，并与世界书快照一同保存。
     * @return 清洗后的正文非空且已落库时为 true。
     */
    private suspend fun saveGeneratedUserMessage(
        sessionId: Long, raw: String, prepared: PreparedGroupRequest, macros: Map<String, String>,
    ): Boolean {
        val data = prepared.data
        val userName = data.persona.name
        val otherNames = data.members.map { it.character.name }
            .filterNot { it.equals(userName, ignoreCase = true) }
        val sanitized =
            mOutputSanitizer.sanitize(raw, userName, otherNames, data.session.trimOtherSpeakers)
        if (sanitized.isBlank()) return false
        val content = mRegexProcessor.applyUserInput(sanitized, prepared.scripts, macros)
        if (content.isBlank()) return false
        // 上下文成员只提供模型与角色卡，所有持久化的用户发言都使用本轮人设快照。
        mGroupChatRepository.createMessage(
            sessionId = sessionId, source = GroupChatMessage.Source.User,
            content = content, speakerCharacterId = null, speakerNameSnapshot = userName,
            worldInfoStateJson = prepared.result.worldInfoStateJson,
            replaceWaiting = true,
            scripts = prepared.scripts,
        )
        return true
    }

    /**
     * 停止当前的群聊生成任务。
     *
     * 取消协程、执行 Source 正则、落库已生成部分内容，并恢复 UI 空闲状态。
     */
    @UiIntentObserver(GroupChatUiIntent.StopGeneration::class)
    private suspend fun onStopGeneration() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        mHasForegroundAgentFailureDialog = false
        val stopped =
            mSessionId?.let { mAgentCoordinator.stopActive(ConversationRef.Group(it)) } == true
        val generation = uiState.conversationState.generationState
        if (!stopped && generation !is GroupChatGenerationState.Generating &&
            generation !is GroupChatGenerationState.Impersonating
        ) return
        clearReplyRetry()
        // 即使任务已经结束，也允许清理残留的生成标记并保留已有正文。
        mGenerationJob?.cancelAndJoin()
        clearReplyRetry()
        applyStreamingAiRegex()
        persistOrDeleteStreamingMessage()
        refreshState(generationState = GroupChatGenerationState.Idle)
    }

    /**
     * 手动生成或重做当前群聊摘要。
     */
    @UiIntentObserver(GroupChatUiIntent.SummarizeNow::class)
    private suspend fun onSummarizeNow() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking()) return
        if (mIsGenerating) return
        // 快捷入口先展示编辑器，由摘要流程统一校验独立配置的摘要模型。
        if (uiState.page == GroupChatPage.Conversation) onOpenSettings()
        val settingsUiState = getOrNull<GroupChatUiState.Normal>() ?: return
        // 准备请求也属于阻塞操作，避免读取期间离开设置或继续修改本轮草稿。
        settingsUiState.copy(dialogState = GroupChatDialogState.Summarizing).setup()
        // 手动摘要与回复共用生成任务，释放意图队列以便用户随时取消。
        mGenerationJob = viewModelScope.launch {
            try {
                summarizeSession(sessionId = uiState.sessionId, manual = true)
            } finally {
                // 请求失败时可能已切换到额度提示或模型配置引导。
                val current = getOrNull<GroupChatUiState.Normal>()
                if (current?.dialogState == GroupChatDialogState.Summarizing) {
                    current.copy(dialogState = GroupChatDialogState.None).setup()
                }
            }
        }
    }

    /** 取消当前手动摘要，保留会话已有内容和设置草稿。 */
    @UiIntentObserver(GroupChatUiIntent.CancelSummary::class)
    private suspend fun onCancelSummary() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState != GroupChatDialogState.Summarizing) return
        mGenerationJob?.cancelAndJoin()
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        if (current.dialogState == GroupChatDialogState.Summarizing &&
            mGenerationJob?.isCompleted != false
        ) {
            current.copy(dialogState = GroupChatDialogState.None).setup()
        }
    }

    /**
     * 依次恢复手工编辑基线、生成草稿与更早的已保存摘要，不立即写库。
     */
    @UiIntentObserver(GroupChatUiIntent.RestorePreviousSummary::class)
    private suspend fun onRestorePreviousSummary() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Settings || uiState.dialogState.isBlocking()) return
        if (mIsGenerating) return
        val editor = mSummaryEditor
        // 恢复内存版本时无需查询；更早的已保存历史按需读取。
        val restored = editor.restoreLocal() ?: editor.current.historyCursor?.let { cursor ->
            withContext(Dispatchers.IO) {
                mGroupChatRepository.getPreviousSummary(uiState.sessionId, cursor)
            }?.let(editor::restorePersisted)
        }
        if (restored != null) {
            val current = getOrNull<GroupChatUiState.Normal>() ?: return
            if (current.page != GroupChatPage.Settings || current.dialogState.isBlocking()) return
            publishSummaryEditor(current, restored)
        }
        AppViewEvent.PopupToastMessageByResId(
            message = if (restored != null) R.string.summary_restored else R.string.no_previous_summary,
        ).tryEmit()
    }

    /**
     * 修改群聊标题草稿。
     *
     * @param intent 包含新标题文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeTitle::class)
    private fun onChangeTitle(intent: GroupChatUiIntent.ChangeTitle) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(titleDraft = intent.value) }
    }

    /**
     * 修改群聊场景设定（Scenario）草稿。
     *
     * @param intent 包含场景设定文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeScenario::class)
    private fun onChangeScenario(intent: GroupChatUiIntent.ChangeScenario) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(scenarioDraft = intent.value) }
    }

    /**
     * 在设置草稿中选择仍存在的人设，保存时随会话一起写入。
     * @param intent 用户选择的身份 ID。
     */
    @UiIntentObserver(GroupChatUiIntent.SelectPersona::class)
    private suspend fun onSelectPersona(intent: GroupChatUiIntent.SelectPersona) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Settings || uiState.dialogState.isBlocking()) return
        val inherited = withContext(Dispatchers.IO) { mPersonas.chatPersonaOrNull(intent.id) }
        if (inherited == null) {
            refreshState(preserveSettingsDraft = true)
            return
        }
        updateSettingsState {
            copy(
                persona = persona.copy(selectedId = intent.id),
                inheritedDescription = inherited.description
            )
        }
    }

    /** 暂存当前群聊的名称覆盖。 */
    @UiIntentObserver(GroupChatUiIntent.ChangeUserName::class)
    private fun onChangeUserName(intent: GroupChatUiIntent.ChangeUserName) {
        updateSettingsState { copy(userNameDraft = intent.value) }
    }

    /** 暂存当前群聊的描述覆盖。 */
    @UiIntentObserver(GroupChatUiIntent.ChangeUserDescription::class)
    private fun onChangeUserDescription(intent: GroupChatUiIntent.ChangeUserDescription) {
        updateSettingsState { copy(userDescriptionDraft = intent.value) }
    }

    /**
     * 修改群聊用户备注（User Note）草稿。
     *
     * @param intent 包含用户备注文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeUserNote::class)
    private fun onChangeUserNote(intent: GroupChatUiIntent.ChangeUserNote) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(userNoteDraft = intent.value) }
    }

    /**
     * 修改群聊摘要正文草稿。
     *
     * @param intent 包含摘要文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeSummary::class)
    private fun onChangeSummary(intent: GroupChatUiIntent.ChangeSummary) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        if (state.page != GroupChatPage.Settings || state.dialogState.isBlocking()) return
        publishSummaryEditor(state, mSummaryEditor.copy(text = intent.value))
    }

    /**
     * 切换群聊自动总结是否暂停。
     *
     * @param intent 包含暂停标志的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleAutoSummaryPaused::class)
    private fun onToggleAutoSummaryPaused(
        intent: GroupChatUiIntent.ToggleAutoSummaryPaused,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(autoSummaryPaused = intent.paused) }
    }

    /**
     * 修改群聊系统提示词覆盖（System Prompt Override）草稿。
     *
     * @param intent 包含系统提示词文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeSystemPrompt::class)
    private fun onChangeSystemPrompt(intent: GroupChatUiIntent.ChangeSystemPrompt) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(systemPromptDraft = intent.value) }
    }

    /**
     * 修改群聊推进提示词（Group Nudge Prompt）草稿。
     *
     * @param intent 包含推进提示词文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeGroupNudgePrompt::class)
    private fun onChangeGroupNudgePrompt(
        intent: GroupChatUiIntent.ChangeGroupNudgePrompt,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(groupNudgePromptDraft = intent.value) }
    }

    /**
     * 修改新群聊提示词覆盖（New Group Chat Prompt）草稿。
     *
     * @param intent 包含新群聊提示词文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeNewGroupChatPrompt::class)
    private fun onChangeNewGroupChatPrompt(
        intent: GroupChatUiIntent.ChangeNewGroupChatPrompt,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(newGroupChatPromptDraft = intent.value) }
    }

    /**
     * 选择群聊成员激活/发言策略（如 Manual, Natural, RoundRobin 等）。
     *
     * @param intent 包含所选激活策略的意图
     */
    @UiIntentObserver(GroupChatUiIntent.SelectActivationStrategy::class)
    private fun onSelectActivationStrategy(
        intent: GroupChatUiIntent.SelectActivationStrategy,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(activationStrategy = intent.strategy) }
    }

    /**
     * 选择角色卡注入模式（单独注入当前发言者卡 vs 合并注入所有成员角色卡）。
     *
     * @param intent 包含所选角色卡模式的意图
     */
    @UiIntentObserver(GroupChatUiIntent.SelectCharacterCardMode::class)
    private fun onSelectCharacterCardMode(
        intent: GroupChatUiIntent.SelectCharacterCardMode,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(characterCardMode = intent.mode) }
    }

    /**
     * 切换合并卡模式下是否包含被禁言/静音成员的角色卡。
     *
     * @param intent 包含开关标志的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleIncludeMutedCards::class)
    private fun onToggleIncludeMutedCards(
        intent: GroupChatUiIntent.ToggleIncludeMutedCards,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(includeMutedCards = intent.enabled) }
    }

    /**
     * 修改群聊设置草稿中的角色卡示例对话开关，保存后用于后续生成。
     *
     * @param intent 包含开关目标值的用户意图。
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleIncludeCharacterExamples::class)
    private fun onToggleIncludeCharacterExamples(
        intent: GroupChatUiIntent.ToggleIncludeCharacterExamples,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(includeCharacterExamples = intent.enabled) }
    }

    /**
     * 切换群聊自动模式（AutoMode）。
     *
     * 开启后，在非手动模式下，单轮角色生成完成后将在短暂延时后自动触发下一位角色发言，形成自主群聊。
     *
     * @param intent 包含自动模式开关的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleAutoMode::class)
    private fun onToggleAutoMode(intent: GroupChatUiIntent.ToggleAutoMode) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(autoModeEnabled = intent.enabled) }
    }

    /**
     * 切换是否在生成结果中裁剪其他角色的冒充发言内容。
     *
     * @param intent 包含开关标志的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleTrimOtherSpeakers::class)
    private fun onToggleTrimOtherSpeakers(
        intent: GroupChatUiIntent.ToggleTrimOtherSpeakers,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(trimOtherSpeakers = intent.enabled) }
    }

    /**
     * 切换是否允许同一角色连续多轮发言（Self-Responses）。
     *
     * @param intent 包含开关标志的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleAllowSelfResponses::class)
    private fun onToggleAllowSelfResponses(
        intent: GroupChatUiIntent.ToggleAllowSelfResponses,
    ) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        updateSettingsState { copy(allowSelfResponses = intent.enabled) }
    }

    /**
     * 保存群聊设置到数据库。
     *
     * 只提交相对基线有变化的摘要记忆，保存其他设置时保留数据库中的新版本。
     */
    @UiIntentObserver(GroupChatUiIntent.SaveSettings::class)
    private suspend fun onSaveSettings() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Settings) return
        if (uiState.dialogState.isBlocking()) return
        if (mIsGenerating) return
        saveSettingsDraft(uiState, page = GroupChatPage.Conversation)
    }

    /**
     * 保存设置后才允许离开表单或使用新配置生成回复，写入失败时保留草稿。
     * @param state 发起操作时的群聊页面状态。
     * @param page 保存成功后展示的页面。
     * @return 设置与摘要是否成功保存并刷新基线。
     */
    private suspend fun saveSettingsDraft(
        state: GroupChatUiState.Normal,
        page: GroupChatPage = state.page,
    ): Boolean {
        val settings = state.settingsState
        val summary = mSummaryEditor.toCommit()
        state.copy(dialogState = GroupChatDialogState.Saving).setup()
        return try {
            // 在同一事务中应用表单，避免部分设置已经生效时启动生成。
            withContext(Dispatchers.IO) {
                mGroupChatRepository.saveSettings(
                    sessionId = state.sessionId,
                    summary = summary,
                ) { session ->
                    settings.applyToSession(session)
                }
            }
            // 持续显示保存进度，刷新标题、策略与摘要基线后才切换到后续操作。
            if (page == GroupChatPage.Conversation) {
                mAgentPanelState = mAgentPanelState.copy(dialog = AgentDialogState.None)
            }
            refreshState(
                page = page,
                dialogState = GroupChatDialogState.Saving,
                preserveSettingsDraft = false,
            )
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: SummaryDraftConflictException) {
            AppViewEvent.PopupToastMessageByResId(R.string.summary_draft_conflict).tryEmit()
            false
        } catch (_: Exception) {
            // 保留设置字段，用户可以重试同一操作。
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            false
        } finally {
            val current = getOrNull<GroupChatUiState.Normal>()
            if (current?.dialogState == GroupChatDialogState.Saving) {
                current.copy(dialogState = GroupChatDialogState.None).setup()
            }
        }
    }

    /** 以同一规则应用保存与手动摘要使用的表单配置，不提前写库。 */
    private fun GroupChatSettingsState.applyToSession(session: GroupChatSession): GroupChatSession =
        session.copy(
            // 仅覆盖表单拥有的列，活跃时间与世界书运行时状态沿用最新记录。
            title = titleDraft.trim().ifBlank { session.title },
            scenario = scenarioDraft.trim(),
            userPersonaId = persona.selectedId,
            userName = userNameDraft.ifEmpty { null },
            userDescription = userDescriptionDraft.ifEmpty { null },
            userNote = userNoteDraft.trim(),
            activationStrategy = activationStrategy.toEntity(),
            allowSelfResponses = allowSelfResponses,
            characterCardMode = characterCardMode.toEntity(),
            includeMutedCards = includeMutedCards,
            includeCharacterExamples = includeCharacterExamples,
            autoModeEnabled = autoModeEnabled,
            trimOtherSpeakers = trimOtherSpeakers,
            autoSummaryPaused = autoSummaryPaused,
            systemPromptOverride = systemPromptDraft.trim(),
            groupNudgePromptOverride = groupNudgePromptDraft.trim(),
            newGroupChatPromptOverride = newGroupChatPromptDraft.trim(),
        )

    /**
     * 切换群聊会话中单个世界书条目的启用/禁用状态。
     *
     * @param intent 包含条目 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleLorebookEntry::class)
    private suspend fun onToggleLorebookEntry(
        intent: GroupChatUiIntent.ToggleLorebookEntry,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        // 计算切换后的启用条目集合
        val enabledIds = uiState.settingsState.lorebookGroups
            .flatMap { it.entries }
            .filter { it.enabled }
            .map { it.id }
            .toMutableSet()
        if (!enabledIds.add(intent.entryId)) enabledIds.remove(intent.entryId)
        // 异步保存条目配置至数据库
        if (!saveSessionLorebookEntryIds(uiState.sessionId, enabledIds)) return
        // 刷新当前页面并保留设置页其余未保存草稿
        refreshState(
            page = uiState.page,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /**
     * 批量切换群聊会话中指定世界书的所有条目启用/禁用状态。
     *
     * @param intent 包含世界书 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleLorebook::class)
    private suspend fun onToggleLorebook(intent: GroupChatUiIntent.ToggleLorebook) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        val entryIds = uiState.settingsState.lorebookGroups
            .firstOrNull { it.lorebookId == intent.lorebookId }
            ?.entries
            ?.mapTo(mutableSetOf()) { it.id }
            .orEmpty()
        if (entryIds.isEmpty()) return
        // 批量反转目标世界书下全部条目的勾选状态
        val enabledIds = uiState.settingsState.lorebookGroups
            .flatMap { it.entries }
            .filter { it.enabled }
            .mapTo(mutableSetOf()) { it.id }
            .toggleAll(entryIds)
        // 异步保存至数据库
        if (!saveSessionLorebookEntryIds(uiState.sessionId, enabledIds)) return
        // 刷新页面并保留设置页其余未保存草稿
        refreshState(
            page = uiState.page,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /**
     * 确认并保存快捷管理对话框中的世界书条目选择。
     */
    @UiIntentObserver(GroupChatUiIntent.ConfirmSessionLorebookSelection::class)
    private suspend fun onConfirmSessionLorebookSelection() {
        if (mIsGenerating) return
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialogState = uiState.dialogState as? GroupChatDialogState.SessionLorebook ?: return
        // 提交前剔除已经被删除的条目 ID，再一次性覆盖群聊会话配置。
        val validEntryIds = uiState.settingsState.lorebookGroups
            .flatMap { it.entries }
            .mapTo(mutableSetOf()) { it.id }
        val enabledEntryIds = dialogState.enabledEntryIds.intersect(validEntryIds)
        if (!saveSessionLorebookEntryIds(uiState.sessionId, enabledEntryIds)) return
        refreshState(
            page = uiState.page,
            dialogState = GroupChatDialogState.None,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /**
     * 保存群聊的世界书选择，失败时保留原弹窗和表单供用户重试。
     * @param sessionId 当前群聊 ID。
     * @param enabledIds 需要启用的条目集合。
     * @return 是否成功保存。
     */
    private suspend fun saveSessionLorebookEntryIds(
        sessionId: Long,
        enabledIds: Set<Long>
    ): Boolean = try {
        withContext(Dispatchers.IO) {
            mGroupChatRepository.updateSessionLorebookEntryIds(sessionId, enabledIds.toList())
        }
        true
    } catch (_: SQLiteException) {
        AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
        false
    }

    /**
     * 从群聊中移除成员角色。
     *
     * 约束：群聊至少需要保留 2 位成员。
     *
     * @param intent 包含待移除角色 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.RemoveMember::class)
    private suspend fun onRemoveMember(intent: GroupChatUiIntent.RemoveMember) {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        if (state.dialogState.isBlocking() || mIsGenerating) return
        if (state.members.size <= 2) {
            AppViewEvent.PopupToastMessageByResId(R.string.group_chat_select_two_characters)
                .tryEmit()
            return
        }
        // 与禁言规则保持一致，先检查发言资格，再查询私有记忆或停止等待任务。
        if (state.members.none { it.id != intent.characterId && !it.muted }) {
            AppViewEvent.PopupToastMessageByResId(R.string.group_chat_keep_one_active_member)
                .tryEmit()
            return
        }
        // 读取清理范围失败时保留表单，避免异常终止后续 Intent 消费。
        val count = try {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.privateMemoryCount(state.sessionId, intent.characterId)
            }
        } catch (_: SQLiteException) {
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            return
        }
        // 异步查询期间页面可能刷新，确认弹窗只更新最新状态。
        val latest = getOrNull<GroupChatUiState.Normal>() ?: return
        if (latest.sessionId != state.sessionId || latest.dialogState.isBlocking() ||
            mIsGenerating
        ) return
        if (count == 0) {
            removeMember(latest, intent.characterId, expectedMemoryCount = 0)
        } else {
            latest.copy(dialogState = GroupChatDialogState.RemoveMember(intent.characterId, count))
                .setup()
        }
    }

    /** 确认后在同一事务内复核受影响数量，确认期间新增记忆时要求重新操作。 */
    @UiIntentObserver(GroupChatUiIntent.ConfirmRemoveMember::class)
    private suspend fun onConfirmRemoveMember() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialog = state.dialogState as? GroupChatDialogState.RemoveMember ?: return
        if (mIsGenerating) return
        removeMember(state, dialog.characterId, dialog.memoryCount)
    }

    /** 跳过弹窗和经用户确认的移除都在同一事务中重新核对受影响记录数。 */
    private suspend fun removeMember(
        state: GroupChatUiState.Normal,
        characterId: Long,
        expectedMemoryCount: Int
    ) {
        // 查询之后新增的私有记忆不能在用户不知情时被级联删除。
        try {
            withContext(Dispatchers.IO) {
                mAgentCoordinator.stopActive(ConversationRef.Group(state.sessionId))
                mGroupChatRepository.removeMember(
                    sessionId = state.sessionId,
                    characterId = characterId,
                    expectedMemoryCount = expectedMemoryCount,
                )
            }
            refreshState(
                page = state.page,
                dialogState = GroupChatDialogState.None,
                preserveSettingsDraft = state.page == GroupChatPage.Settings,
            )
        } catch (error: Exception) {
            // 取消异常继续向上传播，业务校验或持久化失败时提示并关闭确认框。
            if (error is CancellationException) throw error
            val message = if (error is SQLiteException) {
                R.string.story_save_failed_short
            } else {
                R.string.memory_failed
            }
            AppViewEvent.PopupToastMessageByResId(message).tryEmit()
            getOrNull<GroupChatUiState.Normal>()?.copy(dialogState = GroupChatDialogState.None)
                ?.setup()
        }
    }

    /**
     * 调整群聊成员在列表中的顺序位置。
     *
     * @param intent 包含角色 ID 和相对位移 offset 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.MoveMember::class)
    private suspend fun onMoveMember(intent: GroupChatUiIntent.MoveMember) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        // 写入故障只结束本次操作，后续 Intent 仍可继续消费。
        try {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.moveMember(
                    sessionId = uiState.sessionId,
                    characterId = intent.characterId,
                    offset = intent.offset,
                )
            }
        } catch (_: SQLiteException) {
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            return
        }
        refreshState(
            page = uiState.page,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /** 在内存中即时重排群聊成员，为长按拖动提供连续反馈。 */
    @UiIntentObserver(GroupChatUiIntent.ReorderMember::class)
    private fun onReorderMember(intent: GroupChatUiIntent.ReorderMember) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        if (uiState.page != GroupChatPage.Settings) return
        val fromIndex = uiState.members.indexOfFirst { it.id == intent.fromCharacterId }
        val toIndex = uiState.members.indexOfFirst { it.id == intent.toCharacterId }
        if (fromIndex < 0 || toIndex < 0 || fromIndex == toIndex) return
        val originalIds = mPendingMemberOrder?.originalCharacterIds
            ?: uiState.members.map { it.id }
        // 拖动期间只更新页面状态，避免每次跨越成员都触发数据库刷新
        val reordered = uiState.members.toMutableList().apply {
            add(toIndex, removeAt(fromIndex))
        }
        mPendingMemberOrder = PendingMemberOrder(
            originalCharacterIds = originalIds,
            orderedCharacterIds = reordered.map { it.id },
        )
        uiState.copy(members = reordered).setup()
    }

    /** 拖动结束后以一次数据库事务提交成员最终顺序。 */
    @UiIntentObserver(GroupChatUiIntent.CommitMemberOrder::class)
    private suspend fun onCommitMemberOrder() {
        val pendingOrder = mPendingMemberOrder ?: return
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        if (uiState.page != GroupChatPage.Settings) return
        mPendingMemberOrder = null
        val committed = try {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.reorderMembers(
                    sessionId = uiState.sessionId,
                    orderedCharacterIds = pendingOrder.orderedCharacterIds,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SQLiteException) {
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            false
        }
        if (committed) return
        // 写入失败时恢复手势开始前的顺序，不影响设置页的其他未保存草稿
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        val memberById = current.members.associateBy { it.id }
        val restored = pendingOrder.originalCharacterIds.mapNotNull(memberById::get)
        if (restored.size == current.members.size) {
            current.copy(members = restored).setup()
        }
    }

    /**
     * 开始编辑指定的群聊历史消息。
     *
     * @param intent 包含待编辑消息 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.StartEditMessage::class)
    private suspend fun onStartEditMessage(intent: GroupChatUiIntent.StartEditMessage) {
        if (mImageCoordinator.state.loadState.isSubmitting) return
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (mIsGenerating) return
        val message = uiState.conversationState.messages
            .firstOrNull { it.id == intent.messageId } ?: return
        // 异步从数据库读取未经 Display 正则修改的原始文本
        val rawContent = withContext(Dispatchers.IO) {
            mGroupChatRepository.getMessageById(intent.messageId)
                ?.takeIf { message -> message.sessionId == uiState.sessionId }
                ?.content
        } ?: return
        mImageCoordinator.startEditing(
            ids = message.imageUuids,
            initialHashes = message.imageHashes,
        )
        mMessageEditPolicy = MessageEditPolicy(AppModel.separateThinkWhenEditing)
        // 将 UI 切换为编辑模式并填入草稿
        uiState.copy(
            imageState = mImageCoordinator.state,
            conversationState = uiState.conversationState.copy(
                editingMessageId = message.id,
                editingMessageDraft = mMessageEditPolicy.createDraft(rawContent),
            ),
        ).setup()
    }

    /**
     * 复制群聊消息的展示内容到剪贴板。
     *
     * 全局设置不允许思考块进入上下文时，复制同样排除已保存的思考内容。
     *
     * @param intent 包含目标消息 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.CopyMessage::class)
    private suspend fun onCopyMessage(intent: GroupChatUiIntent.CopyMessage) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val message = uiState.conversationState.messages
            .firstOrNull { it.id == intent.messageId } ?: return
        val copyText =
            message.content.toMessageCopyText(includeThinkBlocks = AppModel.includeThinkInContext)
        if (copyText.isBlank()) return
        GroupChatViewEvent.CopyText(copyText).emit()
    }

    /**
     * 复制群聊消息中单个 Markdown 代码块的纯文本内容到剪贴板。
     *
     * @param intent 包含代码块纯文本内容的意图
     */
    @UiIntentObserver(GroupChatUiIntent.CopyCodeBlock::class)
    private suspend fun onCopyCodeBlock(intent: GroupChatUiIntent.CopyCodeBlock) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        if (intent.content.isBlank()) return
        GroupChatViewEvent.CopyText(intent.content).emit()
    }

    /**
     * 请求宿主打开正文中点击的网页。
     * @param intent 包含已校验的链接地址。
     */
    @UiIntentObserver(GroupChatUiIntent.OpenMarkdownLink::class)
    private suspend fun onOpenMarkdownLink(intent: GroupChatUiIntent.OpenMarkdownLink) {
        if (!isStateOf<GroupChatUiState.Normal>()) return
        GroupChatViewEvent.OpenExternalUrl(intent.url).emit()
    }

    /**
     * 从已保存消息创建独立群聊，成功后打开分支并结束当前页面。
     *
     * - 回复、摘要和代写共用生成任务，执行期间不允许复制占位内容。
     * - 创建失败恢复原页面快照，保留输入、图片草稿和历史定位。
     * @param intent 包含分支末条消息 ID 的用户意图。
     */
    @UiIntentObserver(GroupChatUiIntent.BranchFromMessage::class)
    private suspend fun onBranchFromMessage(intent: GroupChatUiIntent.BranchFromMessage) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Conversation) return
        if (uiState.dialogState != GroupChatDialogState.None) return
        if (uiState.conversationState.editingMessageId != null) return
        if (mImageCoordinator.state.loadState.isBusy) return
        // 生成任务也包括手动摘要和用户代写，不能只检查气泡的流式状态。
        if (mIsGenerating) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
            return
        }
        if (intent.messageId <= 0L || uiState.conversationState.messages.none { message ->
                message.id == intent.messageId && !message.isStreaming
            }) return
        uiState.copy(dialogState = GroupChatDialogState.Branching).setup()
        val createTime = System.currentTimeMillis()
        val branchId = try {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.createBranchSession(
                    sourceSessionId = uiState.sessionId,
                    throughMessageId = intent.messageId,
                    title = createTime.toDefaultChatTitle(),
                    createTime = createTime,
                )
            }
        } catch (error: Exception) {
            // 已进入文件事务的提交段可能完成；取消继续传播，普通失败由本地化提示承接。
            currentCoroutineContext().ensureActive()
            0L
        }
        if (branchId == 0L) {
            uiState.copy(imageState = mImageCoordinator.state).setup()
            AppViewEvent.PopupToastMessageByResId(R.string.branch_create_failed).tryEmit()
            return
        }
        // 等待宿主处理导航后再结束源页面，忙碌状态阻止重复意图创建多个副本。
        val navigation = ViewEventWrapper(
            AppViewEvent.StartActivity(
                activity = GroupChatActivity::class.java,
                extras = Bundle().apply {
                    putString(GroupChatActivity.EXTRA_SESSION_ID, branchId.toString())
                },
            )
        )
        mBranchNavigation.emit(navigation)
        navigation.waitForConsumption()
        GroupChatUiState.finished(uiState).setup()
    }

    /**
     * 展开/折叠消息中的思考过程块。
     *
     * @param intent 包含思考块 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ToggleThinkBlock::class)
    private fun onToggleThinkBlock(intent: GroupChatUiIntent.ToggleThinkBlock) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val ids = uiState.conversationState.expandedThinkBlockIds
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                expandedThinkBlockIds = if (intent.blockId in ids) {
                    ids - intent.blockId
                } else {
                    ids + intent.blockId
                },
            ),
        ).setup()
    }

    /**
     * 更新正在编辑的群聊消息草稿。
     *
     * @param intent 包含草稿文本的意图
     */
    @UiIntentObserver(GroupChatUiIntent.ChangeEditingMessageDraft::class)
    private fun onChangeEditingMessageDraft(
        intent: GroupChatUiIntent.ChangeEditingMessageDraft,
    ) {
        if (mImageCoordinator.state.loadState.isSubmitting) return
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.conversationState.editingMessageId == null) return
        uiState.copy(conversationState = uiState.conversationState.copy(editingMessageDraft = intent.value))
            .setup()
    }

    /**
     * 保存对单条群聊消息的编辑。
     *
     * 根据消息来源分别应用 User 或 Character 的 Source 正则后持久化写库。
     */
    @UiIntentObserver(GroupChatUiIntent.SaveEditingMessage::class)
    private suspend fun onSaveEditingMessage() {
        if (mIsGenerating) return
        if (mImageCoordinator.state.loadState.isBusy) return
        try {
            val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
            val messageId = uiState.conversationState.editingMessageId ?: return
            val data = mMessageDisplayContext ?: return
            val message = mGroupChatRepository.getMessageById(messageId)
                ?.takeIf { it.sessionId == uiState.sessionId } ?: return
            mImageCoordinator.submitWithRewrites(editing = true) { finalInputs, hashRewrites ->
                val rewrittenDraft = MarkdownImageUri.rewriteLocalHashes(
                    content = uiState.conversationState.editingMessageDraft.trim(),
                    hashReplacements = hashRewrites,
                )
                // 新增附件在提交前处理，保留项直接沿用原来的仓库文件。
                val content = withContext(Dispatchers.IO) {
                    applySourceRegex(
                        data,
                        rewrittenDraft,
                        message,
                    )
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
                mGroupChatRepository.editMessageWithImages(
                    uiState.sessionId,
                    messageId,
                    content,
                    finalInputs
                )
            }
            // 退出编辑状态并刷新 UI
            refreshState(editingMessageId = null, editingMessageDraft = "")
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
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        if (current.conversationState.editingMessageId != null) onCancelEditingMessage()
    }

    /**
     * 取消编辑消息，重置草稿与状态。
     */
    @UiIntentObserver(GroupChatUiIntent.CancelEditingMessage::class)
    private suspend fun onCancelEditingMessage() {
        if (mImageCoordinator.state.loadState.isSubmitting) return
        mImageCoordinator.cancelProcessing()
        mImageCoordinator.cancelEditing()
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                editingMessageId = null,
                editingMessageDraft = "",
            ),
        ).setup()
    }

    /**
     * 点击删除单条群聊消息，弹出确认删除对话框。
     *
     * @param intent 包含待删除消息 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.DeleteMessageClick::class)
    private fun onDeleteMessageClick(intent: GroupChatUiIntent.DeleteMessageClick) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (mIsGenerating) return
        if (uiState.conversationState.messages.none { it.id == intent.messageId }) return
        uiState.copy(dialogState = GroupChatDialogState.DeleteMessageConfirm(intent.messageId))
            .setup()
    }

    /**
     * 确认删除单条群聊消息。
     */
    @UiIntentObserver(GroupChatUiIntent.ConfirmDeleteMessage::class)
    private suspend fun onConfirmDeleteMessage() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val dialog = uiState.dialogState as? GroupChatDialogState.DeleteMessageConfirm ?: return
        if (mIsGenerating) return
        withContext(Dispatchers.IO) {
            mGroupChatRepository.deleteMessage(dialog.messageId)
        }
        if (mReplyRetryContext?.triggerUserMessageId == dialog.messageId
            || mReplyRetryContext?.replacingReply?.id == dialog.messageId
        ) {
            clearReplyRetry()
        }
        refreshState(
            editingMessageId = null,
            editingMessageDraft = "",
            dialogState = GroupChatDialogState.None,
        )
    }

    /**
     * 从指定角色消息处重生成。
     *
     * 生成时排除原回复及其后续历史，只有完整回复落库时才截断。
     *
     * @param intent 包含待重生成消息 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.RegenerateMessage::class)
    private suspend fun onRegenerateMessage(intent: GroupChatUiIntent.RegenerateMessage) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (mIsGenerating) return
        if (!ensureProviderConfigured()) return
        val message = withContext(Dispatchers.IO) {
            mGroupChatRepository.getMessageById(intent.messageId)
        }?.takeIf { it.sessionId == uiState.sessionId } ?: return
        if (message.source != GroupChatMessage.Source.Character) return
        val members = withContext(Dispatchers.IO) {
            mGroupChatRepository.getMembers(uiState.sessionId)
        }
        val speaker =
            members.firstOrNull { it.character.id == message.speakerCharacterId } ?: return
        // 能力不足不能消费等待中的任务，也不能破坏已有消息和附件。
        val fingerprint = try {
            val session = mGroupChatRepository.getSessionById(uiState.sessionId) ?: return
            if (session.agentEnabled) mAgentRuntime.requireToolSpeakers(listOf(speaker))
            mGroupChatRepository.regenerationVersion(message) ?: return
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            presentGenerationFailure(uiState.sessionId, error, R.string.regenerate_failed)
            return
        }
        // 先释放编辑区暂存附件，刷新后将无法通过编辑消息 ID 判断是否需要清理。
        clearEditingForGeneration()
        refreshState(
            editingMessageId = null,
            editingMessageDraft = "",
            generationState = GroupChatGenerationState.Generating(
                speakerName = speaker.character.name,
                current = 1,
                total = 1,
            ),
        )
        // 重新以 Regenerate 模式触发该角色的生成流程
        launchGeneration(
            sessionId = uiState.sessionId,
            speakers = listOf(speaker),
            generationMode = GroupChatGenerationMode.Regenerate,
            replacingReply = message,
            truncateFingerprint = fingerprint,
        )
    }

    /** 从设置页重新生成末尾的角色回复，保留之后可能新增的用户消息。 */
    @UiIntentObserver(GroupChatUiIntent.RegenerateLast::class)
    private suspend fun onRegenerateLast() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        if (state.page != GroupChatPage.Settings || mIsGenerating) return
        if (!ensureProviderConfigured()) return
        val latest =
            withContext(Dispatchers.IO) { mGroupChatRepository.getLatestMessage(state.sessionId) }
        if (latest?.source != GroupChatMessage.Source.Character) {
            AppViewEvent.PopupToastMessageByResId(R.string.no_latest_assistant_reply_to_regenerate)
                .tryEmit()
            return
        }
        // 用原发言者和设置草稿生成，成功后才替换原回复。
        val speaker = findReplySpeaker(state.sessionId, latest) ?: return
        if (!saveSettingsDraft(state, page = GroupChatPage.Conversation)) return
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        // 请求准备阶段也锁定生成操作，避免界面短暂恢复空闲状态。
        current.copy(
            page = GroupChatPage.Conversation,
            conversationState = current.conversationState.copy(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = speaker.character.name,
                    current = 1,
                    total = 1,
                ),
            ),
        ).setup()
        launchGeneration(
            sessionId = state.sessionId,
            speakers = listOf(speaker),
            generationMode = GroupChatGenerationMode.Regenerate,
            replacingReply = latest,
        )
    }

    /**
     * 由最后一条角色消息的原发言者续写下一条回复。
     *
     * 业务流程：
     * - 查找最后一条角色消息及其发言者（Speaker）；
     * - 以 [GroupChatGenerationMode.Continue] 模式调用大模型；
     * - 续写结果依然作为一条新消息保存，避免直接破坏已存在的历史记录。
     */
    @UiIntentObserver(GroupChatUiIntent.ContinueLast::class)
    private suspend fun onContinueLast() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (mIsGenerating) return
        if (!ensureProviderConfigured()) return
        val last = withContext(Dispatchers.IO) {
            mGroupChatRepository.getLatestCharacterMessage(uiState.sessionId)
        } ?: run {
            AppViewEvent.PopupToastMessageByResId(R.string.no_latest_assistant_reply_to_continue)
                .tryEmit()
            return
        }
        val speaker = findReplySpeaker(uiState.sessionId, last) ?: return
        // 设置页和输入栏共用同一次续写，从设置页发起时把生成进度显示在对话中。
        if (uiState.page == GroupChatPage.Settings &&
            !saveSettingsDraft(uiState, page = GroupChatPage.Conversation)
        ) return
        val current = getOrNull<GroupChatUiState.Normal>() ?: return
        current.copy(
            page = GroupChatPage.Conversation,
            conversationState = current.conversationState.copy(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = speaker.character.name,
                    current = 1,
                    total = 1,
                ),
            ),
        ).setup()
        launchGeneration(
            sessionId = uiState.sessionId,
            speakers = listOf(speaker),
            generationMode = GroupChatGenerationMode.Continue,
        )
    }

    /**
     * 解析历史回复的原发言者，已被移出群聊的角色不能继续发言。
     * @param sessionId 群聊 ID。
     * @param message 待操作的角色消息。
     * @return 当前群聊的发言成员，角色缺失时返回空。
     */
    private suspend fun findReplySpeaker(
        sessionId: Long,
        message: GroupChatMessage
    ): GroupChatMemberData? {
        val speaker = withContext(Dispatchers.IO) {
            mGroupChatRepository.getMembers(sessionId)
                .firstOrNull { it.character.id == message.speakerCharacterId }
        }
        if (speaker == null) AppViewEvent.PopupToastMessageByResId(R.string.character_not_found)
            .tryEmit()
        return speaker
    }

    /**
     * 点击删除当前群聊会话，弹出二次确认对话框。
     */
    @UiIntentObserver(GroupChatUiIntent.DeleteSessionClick::class)
    private fun onDeleteSessionClick() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mIsGenerating) return
        uiState.copy(dialogState = GroupChatDialogState.DeleteSessionConfirm(uiState.title)).setup()
    }

    /**
     * 确认删除当前群聊会话，从数据库删除并关闭退出当前页面。
     */
    @UiIntentObserver(GroupChatUiIntent.ConfirmDeleteSession::class)
    private suspend fun onConfirmDeleteSession() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState !is GroupChatDialogState.DeleteSessionConfirm) return
        if (mIsGenerating) return
        uiState.copy(dialogState = GroupChatDialogState.Deleting).setup()
        withContext(Dispatchers.IO) {
            mDeletion.deleteConversation(ConversationRef.Group(uiState.sessionId))
        }
        clearReplyRetry()
        GroupChatUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 将弹窗决定交还给发起本次摘要的协程。
     * @param intent 用户是否确认试用新预算。
     */
    @UiIntentObserver(GroupChatUiIntent.ResolveSummaryBudgetIncrease::class)
    private fun onResolveSummaryBudgetIncrease(intent: GroupChatUiIntent.ResolveSummaryBudgetIncrease) {
        if (getOrNull<GroupChatUiState.Normal>()?.dialogState is GroupChatDialogState.ConfirmSummaryBudgetIncrease) {
            mSummaryBudgetRetry.resolve(intent.accepted)
        }
    }

    /**
     * 在预算确认与摘要生成状态之间切换，保留用户当前的编辑内容。
     * @param proposed 建议预算，值为空时结束当前确认。
     * @param manual 是否由用户主动发起摘要。
     */
    private fun showSummaryBudgetPrompt(proposed: Int?, manual: Boolean) {
        val current = getOrNull<GroupChatUiState.Normal>() ?: run {
            mSummaryBudgetRetry.resolve(false)
            return
        }
        val dialog = if (proposed != null) {
            GroupChatDialogState.ConfirmSummaryBudgetIncrease(proposed)
        } else {
            if (current.dialogState !is GroupChatDialogState.ConfirmSummaryBudgetIncrease) return
            if (manual) GroupChatDialogState.Summarizing else GroupChatDialogState.None
        }
        current.copy(dialogState = dialog).setup()
    }

    /**
     * 关闭当前展示的弹窗对话框；关闭失败或模型配置弹窗时一并放弃本次重试批次并回到空闲状态。
     */
    @UiIntentObserver(GroupChatUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        // 预算确认由挂起的摘要任务收尾，关闭弹窗相当于拒绝增加预算。
        if (uiState.dialogState is GroupChatDialogState.ConfirmSummaryBudgetIncrease) {
            mSummaryBudgetRetry.resolve(false)
            return
        }
        if (uiState.dialogState == GroupChatDialogState.None || uiState.dialogState.isBlocking()) {
            return
        }
        mAddMembersSearchJob?.cancel()
        mAddMembersAvatarLoader.clearVisibleCharacters()
        // 用户退出失败引导时才清除待恢复的发言批次，普通弹窗保留生成状态。
        val shouldResetFailure = uiState.dialogState is GroupChatDialogState.GenerationFailure
            || uiState.dialogState is GroupChatDialogState.ModelSettingsGuide
        val nextAgentState = if (shouldResetFailure) {
            mReplyRetryContext = null
            mAgentBatchRetry = null
            consumeForegroundAgentFailure(sessionId = mSessionId)
        } else {
            uiState.agentState
        }
        val nextGenerationState = if (shouldResetFailure
            && uiState.conversationState.generationState is GroupChatGenerationState.Failed
        ) {
            GroupChatGenerationState.Idle
        } else {
            uiState.conversationState.generationState
        }
        uiState.copy(
            agentState = nextAgentState,
            dialogState = GroupChatDialogState.None,
            conversationState = uiState.conversationState.copy(
                generationState = nextGenerationState,
            ),
        ).setup()
    }

    /**
     * 在用户关闭或放弃前台 Agent 失败弹窗时，收起并异步清理无工具调用的孤儿失败运行。
     * - 弹窗打开期间不删除记录，避免破坏群聊重试的批次配额累计；含工具调用的失败记录保留供回溯。
     *
     * @param sessionId 当前群聊会话 ID。
     * @return 同步更新内存关闭标记后的 Agent 状态。
     */
    private fun consumeForegroundAgentFailure(sessionId: Long?): AgentUiState {
        if (!mHasForegroundAgentFailureDialog) return mAgentPanelState
        mHasForegroundAgentFailureDialog = false
        val updated = mAgentCoordinator.markZeroToolFailureDismissedLocally(mAgentPanelState)
        mAgentPanelState = updated
        if (sessionId != null) {
            viewModelScope.launch(Dispatchers.IO) {
                mAgentCoordinator.dismissHandledZeroToolFailure(ConversationRef.Group(sessionId))
            }
        }
        return updated
    }

    /**
     * 生成首批角色回复并按会话设置推进自动批次。
     * @param speakers 按发言顺序选出的成员。
     * @param replacingReply 首位成员拟原位替换的完整或残缺回复。
     * @param truncateFingerprint 从历史气泡重新生成时的版本，提交前复核。
     * @param batchRetry 本批次失败前的调度状态及可选的正文重试快照。
     * @param fromSend 本次操作已消费发送草稿，需要在本页展示新消息。
     */
    private suspend fun launchGeneration(
        sessionId: Long,
        speakers: List<GroupChatMemberData>,
        generationMode: GroupChatGenerationMode = GroupChatGenerationMode.Normal,
        triggerUserMessageId: Long? = null,
        initialPersona: UserPersona? = null,
        replacingReply: GroupChatMessage? = null,
        isPartialReplacement: Boolean = false,
        fromSend: Boolean = false,
        truncateFingerprint: String? = null,
        batchRetry: GroupChatBatchRetry? = null,
    ) {
        mHasForegroundAgentFailureDialog = false
        clearReplyRetry()
        // 在串行意图内完成准入。页面 Job 只等待已登记的 Agent 批次或执行普通批次。
        val batch: GroupChatReplyBatch
        val isSettingsRetry =
            replacingReply != null && !isPartialReplacement && truncateFingerprint == null
        val schedule = GroupChatReplySchedule(
            triggerUserMessageId = triggerUserMessageId,
            truncateFingerprint = truncateFingerprint,
            allowAuto = !isSettingsRetry && generationMode != GroupChatGenerationMode.Continue,
        )
        val agent = try {
            val session =
                requireNotNull(mGroupChatRepository.getSessionById(sessionId)) { "Group no longer exists" }
            mAgentBatchEnabled =
                session.agentEnabled && generationMode != GroupChatGenerationMode.Continue
            batch = GroupChatReplyBatch(
                sessionId = sessionId,
                speakers = speakers,
                persona = initialPersona ?: mPersonas.resolve(session),
                generationMode = generationMode,
                triggerUserMessageId = triggerUserMessageId,
                replacingReply = replacingReply,
                isPartialReplacement = isPartialReplacement,
                truncateFingerprint = truncateFingerprint,
            )
            check(batchRetry == null || mAgentBatchEnabled) { "Agent disabled before retry" }
            // 发送已在消费草稿时替换等待。其他新批次必须先通过准入，拒绝发言时保留原提问。
            if (!fromSend && batchRetry == null) {
                if (mAgentBatchEnabled) mAgentRuntime.requireToolSpeakers(speakers)
                val needsLatestMessage = generationMode == GroupChatGenerationMode.Normal ||
                    generationMode == GroupChatGenerationMode.Continue
                if (needsLatestMessage && triggerUserMessageId == null && replacingReply == null) {
                    checkWaitingImage(sessionId, speakers)
                }
                mAgentCoordinator.replaceWaiting(ConversationRef.Group(sessionId))
            }
            if (mAgentBatchEnabled) mAgentRuntime.start(batch, schedule, batchRetry) else null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (fromSend) refreshState(inputDraft = "")
            presentGenerationFailure(sessionId, error, R.string.generation_failed)
            return
        }
        if (!fromSend) clearEditingForGeneration()
        mGenerationJob = viewModelScope.launch {
            runCatching {
                if (fromSend) {
                    refreshState(
                        inputDraft = "",
                        generationState = GroupChatGenerationState.Generating(
                            speakerName = speakers.first().character.name,
                            current = 1,
                            total = speakers.size,
                        ),
                    )
                }
                val completed = agent?.await() ?: mReplyScheduler.run(
                    batch,
                    schedule,
                    generateBatch = ::generateReplyBatch
                )
                finishReplyBatches(sessionId, generationMode, completed)
                // 恢复 UI 为空闲状态
                refreshState(generationState = GroupChatGenerationState.Idle)
            }.onFailure { throwable ->
                if (agent != null && throwable is CancellationException) {
                    releaseCancelledAgentWait(sessionId)
                    return@launch
                }
                // 普通流式回复在页面收尾，Agent 批次的片段及重试上下文由运行层一并交回。
                val persistedPartial = persistOrDeleteStreamingMessage()
                if (persistedPartial != null && mReplyRetryContext?.sessionId == sessionId) {
                    mReplyRetryContext = mReplyRetryContext?.copy(
                        replacingReply = persistedPartial,
                        isPartialReplacement = true,
                    )
                }
                val fallbackResId = when (generationMode) {
                    GroupChatGenerationMode.Continue -> R.string.continue_generation_failed
                    GroupChatGenerationMode.Regenerate -> R.string.regenerate_failed
                    else -> R.string.generation_failed
                }
                presentGenerationFailure(
                    sessionId = sessionId,
                    throwable = throwable,
                    fallbackMessageResId = fallbackResId,
                )
            }
        }
    }

    /** 页面仍可见时衔接原有自动摘要和限额提示。 */
    private suspend fun finishReplyBatches(
        sessionId: Long,
        mode: GroupChatGenerationMode,
        completed: GroupChatReplyCompletion,
    ) {
        if (completed.reachedAutoLimit) AppViewEvent.PopupToastMessageByResId(R.string.agent_group_limit)
            .tryEmit()
        if (mode != GroupChatGenerationMode.Continue) maybeAutoSummarize(
            sessionId,
            completed.templates
        )
    }

    /** 顺序执行同一用户触发的发言批次，每完成一个角色就推进恢复快照并清空首位原位覆盖目标。 */
    private suspend fun generateReplyBatch(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        batchId: String,
        schedule: GroupChatReplySchedule
    ) {
        var remaining = batch
        mReplyRetryContext = batch
        mReplyPreparer.requireImages(batch.sessionId, batch.speakers, batch.triggerUserMessageId)
        val summary = PreReplySummaryCoordinator<GeneratedGroupSummaryCandidate>(
            mHasFixedBoundary = batch.triggerUserMessageId != null,
        )
        // 成功落库后推进发言队列，避免失败重试重复已完成的成员或继承上一位的覆盖目标。
        batch.speakers.forEachIndexed { index, _ ->
            currentCoroutineContext().ensureActive()
            generateSpeakerReply(
                batch = remaining,
                templates = templates,
                batchId = batchId,
                schedule = schedule,
                current = index + 1,
                total = batch.speakers.size,
                summary = summary,
            )
            remaining = remaining.afterSpeaker()
            mReplyRetryContext = remaining.takeIf { it.speakers.isNotEmpty() }
        }
        // 必须在 AutoMode 选取下一批之前解除保护，不能等整个 Job 结束。
        clearReplyRetry()
    }

    private fun showUnsupportedModels(throwable: UnsupportedToolCalling) {
        if (throwable.models.isEmpty()) AppViewEvent.PopupToastMessageByResId(R.string.agent_unsupported)
            .tryEmit()
        else AppViewEvent.PopupToastMessage(
            mContext.getString(
                R.string.agent_unsupported_models,
                throwable.models.joinToString(", ")
            )
        ).tryEmit()
    }

    /**
     * 在会话租约内准备并生成当前成员的回复，持久化正文及世界书时序快照。
     * @param batch 截至当前成员的剩余发言队列。
     * @param templates 本批固定的预设。
     * @param batchId 当前批次 ID。
     * @param schedule 本批已发布消息的调度快照。
     * @param current 已开始发言的成员数。
     * @param total 本批总发言人数。
     * @param summary 暂存并校验本批候选摘要的协调器。
     */
    private suspend fun generateSpeakerReply(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        batchId: String,
        schedule: GroupChatReplySchedule,
        current: Int,
        total: Int,
        summary: PreReplySummaryCoordinator<GeneratedGroupSummaryCandidate>,
    ) {
        val sessionId = batch.sessionId
        val speaker = batch.speakers.first()
        val replacingReply = batch.replacingReply
        mGenerationActivities.withActivity(ConversationRef.Group(sessionId)) {
            // 先按该成员的模型试算摘要，再创建新消息或覆盖原位回复。
            val prepared = mSummaryGenerator.prepareReply(
                batch = batch,
                templates = templates,
                schedule = schedule,
                summary = summary,
                redisplayDismissedNotice = true,
                onFailure = { error ->
                    presentSummaryFailure(sessionId, error, manual = false, beforeReply = true)
                },
            )
            val data = prepared.data
            recordPromptInspection(prepared.result.inspection)
            // 重生成复用原消息的展示位置，普通发言才创建占位记录。
            mStreamingOriginalReply = replacingReply
            mStreamingMessageId = replacingReply?.id ?: withContext(Dispatchers.IO) {
                mGroupChatRepository.createMessage(
                    sessionId = sessionId,
                    source = GroupChatMessage.Source.Character,
                    content = "",
                    speakerCharacterId = speaker.character.id,
                    speakerNameSnapshot = speaker.character.name,
                    generationBatchId = batchId,
                )
            }
            mStreamingContent = ""
            mStreamingRegexScripts = prepared.scripts
            mStreamingRegexMacros = prepared.macros
            mStreamingRegexApplied = false
            // 更新 UI 为当前角色的生成中状态
            refreshState(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = speaker.character.name,
                    current = current,
                    total = total,
                ),
            )
            // 分发执行流式或非流式大模型调用，并在收尾统一清洗其他角色台词与应用 Source 正则。
            val streaming = AppModel.streamEnabled
            try {
                collectGroupResponse(sessionId, prepared, streaming) { content ->
                    mStreamingContent = content
                    if (streaming) updateStreamingState(content)
                }
            } finally {
                val speakerName = speaker.character.name
                mStreamingContent = mOutputSanitizer.sanitize(
                    content = mStreamingContent,
                    currentSpeakerName = speakerName,
                    otherSpeakerNames = data.members
                        .map { it.character.name }
                        .filterNot { it == speakerName },
                    trimOtherSpeakers = data.session.trimOtherSpeakers,
                )
                applyStreamingAiRegex()
            }
            // 持久化最终内容并更新世界书激活快照
            persistCompletedReply(batch, batchId, prepared.result.worldInfoStateJson)
            // 刷新 UI
            refreshState(
                generationState = GroupChatGenerationState.Generating(
                    speakerName = speaker.character.name,
                    current = current,
                    total = total,
                ),
            )
        }
    }

    /**
     * 气泡重生成必须原子替换整段历史，普通回复和末条重试沿用原位写入。
     * @param batch 当前成员及历史替换目标。
     * @param batchId 本轮发言批次。
     * @param worldInfoStateJson 与完整正文对应的世界书快照。
     */
    private suspend fun persistCompletedReply(
        batch: GroupChatReplyBatch,
        batchId: String,
        worldInfoStateJson: String,
    ) {
        val content = mStreamingContent
        val fingerprint = batch.truncateFingerprint
        // 纯推理、清洗后为空或被 Source 清空的回复一律视为失败，阻止自动批次继续推进并清空残片缓冲。
        if (content.stripThinkBlocks().isBlank()) {
            mStreamingContent = ""
            throw LLMEmptyResponseException()
        }
        if (fingerprint == null) {
            persistOrDeleteStreamingMessage(worldInfoStateJson)
            return
        }

        // 历史气泡需要在同一事务中复核版本、截断并追加新回复。
        val speaker = batch.speakers.first().character
        mGroupChatRepository.commitRegeneration(
            requireNotNull(batch.replacingReply),
            fingerprint
        ) { truncate ->
            truncate()
            mGroupChatRepository.createMessage(
                sessionId = batch.sessionId,
                source = GroupChatMessage.Source.Character,
                content = content,
                speakerCharacterId = speaker.id,
                speakerNameSnapshot = speaker.name,
                generationBatchId = batchId,
                scripts = mStreamingRegexScripts,
                worldInfoStateJson = worldInfoStateJson,
            )
        }
        resetStreamingReply()
    }

    /**
     * 按群聊路由收集模型输出，流式响应每次交付累计正文，非流式仅交付最终正文。
     * @param onContent 接收当前累计文本，用于对应作者的预览及最终提交。
     */
    private suspend fun collectGroupResponse(
        sessionId: Long,
        prepared: PreparedGroupRequest,
        streaming: Boolean,
        onContent: (String) -> Unit,
    ) {
        val routingKey = "group-chat:$sessionId"
        if (!streaming) {
            val response = withContext(Dispatchers.IO) {
                mLLMRepository.generateWithProvider(
                    prepared.provider,
                    prepared.result.request,
                    routingSessionKey = routingKey
                )
            }
            onContent(response.content)
            return
        }
        // 共用传输层，正文的展示与落库方式由调用者按输出目标决定。
        val content = StringBuilder()
        mLLMRepository.streamGenerateWithProvider(
            provider = prepared.provider,
            request = prepared.result.request,
            routingSessionKey = routingKey,
        ).collect { event ->
            currentCoroutineContext().ensureActive()
            if (event is LLMStreamEvent.Delta) {
                content.append(event.content)
                onContent(content.toString())
            }
        }
    }

    /**
     * 仅在内存 UI 状态中更新流式文本与 Markdown Display 正则渲染，避免高频写入数据库。
     *
     * @param content 当前累积的原始生成文本
     */
    private fun updateStreamingState(content: String) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        val messageId = mStreamingMessageId ?: return
        val displayContent =
            if (!AppModel.streamRegexEnabled) content else mRegexProcessor.applyDisplay(
                input = content,
                source = RegexMessageSource.Character,
                scripts = mStreamingRegexScripts,
                macros = mStreamingRegexMacros,
            )
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                messages = uiState.conversationState.messages.map { groupChatMessageItem ->
                    if (groupChatMessageItem.id == messageId) {
                        groupChatMessageItem.copy(
                            content = displayContent,
                            parts = displayContent.toMessageContentParts(groupChatMessageItem.id.toString()),
                            isStreaming = true,
                        )
                    } else {
                        groupChatMessageItem
                    }
                },
            ),
        ).setup()
    }

    /**
     * 在生成结束、取消或出错时进行安全收尾与持久化。
     *
     * 普通发言落库部分正文或移除空占位。设置页重生成只有完整结果才覆盖原回复。
     *
     * @param worldInfoStateJson 完整回复对应的世界书快照，中断或失败时不推进时序。
     *
     * @return 成功持久化后落库的消息快照；未保存或清理空占位时返回空。
     */
    private suspend fun persistOrDeleteStreamingMessage(
        worldInfoStateJson: String? = null,
    ): GroupChatMessage? {
        val messageId = mStreamingMessageId ?: return null
        // 确保已执行 Source 阶段正则
        applyStreamingAiRegex()
        val content = mStreamingContent
        val original = mStreamingOriginalReply
        // 完整正文提交失败时，外层异常收尾只能清理占位，不能再按部分回复单独写入。
        val completed = worldInfoStateJson != null
        if (completed) mStreamingContent = ""
        val persistedMessage = withContext(NonCancellable + Dispatchers.IO) {
            when {
                original != null -> {
                    // 中断时原回复仍有效，不允许用残缺内容替换。
                    if (!completed) return@withContext null
                    val replaced = mGroupChatRepository.replaceLatestReply(
                        original = original,
                        content = content,
                        scripts = mStreamingRegexScripts,
                        worldInfoStateJson = worldInfoStateJson,
                    )
                    if (replaced) original.copy(content = content) else null
                }
                // 空占位也由仓库复核后删除，防止取消时误删已完成的消息。
                else -> mGroupChatRepository.finishPlaceholder(
                    id = messageId,
                    content = content,
                    scripts = mStreamingRegexScripts,
                    worldInfoStateJson = worldInfoStateJson,
                )
            }
        }
        resetStreamingReply()
        check(!completed || content.isBlank() || persistedMessage != null) {
            "Could not replace the latest group reply"
        }
        return persistedMessage
    }

    /**
     * 在撤销既有 Agent 等待提问前，核对首位发言成员对末条用户原图的视觉支持。
     *
     * - 仅在存在等待提问且未启用图片描述时查询，不扫描历史消息或未选中成员。
     * - 末条消息为普通用户消息且含附件时，复用 [GroupChatReplyPreparer.requireImages] 执行校验。
     *
     * @param sessionId 当前群聊会话主键。
     * @param speakers 本次拟发言的成员列表。
     * @throws ImageRequestException 当首位发言成员不支持图片输入或消息不存在时抛出。
     */
    private suspend fun checkWaitingImage(
        sessionId: Long,
        speakers: List<GroupChatMemberData>,
    ) {
        if (mAgentPanelState.question == null || AppModel.imageCaptionEnabled) return
        val userId = withContext(Dispatchers.IO) {
            mGroupChatRepository.getLatestMessage(sessionId)
                ?.takeIf { it.source == GroupChatMessage.Source.User }
                ?.id
        } ?: return
        // 只有首位成员必带末条原图，后续成员按各自实际保留的历史校验。
        mReplyPreparer.requireImages(sessionId, speakers.take(1), userId)
    }

    private fun resetStreamingReply() {
        mStreamingOriginalReply = null
        mStreamingMessageId = null
        mStreamingContent = ""
        mStreamingRegexScripts = emptyList()
        mStreamingRegexMacros = emptyMap()
        mStreamingRegexApplied = false
    }

    /**
     * 检查是否达到群聊自动总结的触发条件，并在满足时执行自动总结。
     *
     * @param sessionId 会话 ID
     */
    private suspend fun maybeAutoSummarize(sessionId: Long, templates: PromptTemplateSnapshot?) {
        if (!AppModel.autoSummaryEnabled || AppModel.summaryByContextEnabled) return
        val shouldSummarize = withContext(Dispatchers.IO) {
            // 等待回答的运行仍持有历史版本，此时写入摘要会使恢复失效。
            if (mAgentCoordinator.hasActiveRun(ConversationRef.Group(sessionId))) return@withContext false
            val session = mGroupChatRepository.getSessionById(sessionId) ?: return@withContext false
            if (session.autoSummaryPaused) return@withContext false
            mGroupChatRepository.getUnsummarizedMessageCount(sessionId) >=
                AppModel.summaryTriggerMessageCount
        }
        if (!shouldSummarize) return
        summarizeSession(sessionId = sessionId, manual = false, templates = templates)
    }

    /**
     * 按摘要模式生成或重做群聊摘要，手动结果暂存草稿，自动结果即时持久化。
     *
     * 摘要尚未覆盖的历史消息，并推进覆盖边界（coveredMessageId）到构建器实际选中的最后一条消息。
     *
     * @param sessionId 群聊会话 ID。
     * @param manual 是否由用户主动触发。
     * @param templates 调用方固定的预设快照，为空时读取当前预设。
     * @param protectedMessageId 此批次仍需保留的用户消息 ID。
     * @return 成功提交摘要或发布手动草稿时为 true。
     */
    private suspend fun summarizeSession(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot? = null,
        protectedMessageId: Long? = null,
    ): Boolean = mGenerationActivities.withActivity(
        conversation = ConversationRef.Group(sessionId),
        onBusy = {
            // 自动摘要让位给新回复，手动摘要保留用户的设置草稿。
            if (manual) {
                AppViewEvent.PopupToastMessageByResId(R.string.stop_generation_before_summarizing)
                    .tryEmit()
            }
            false
        },
    ) {
        summarizeSessionOrdinary(
            sessionId = sessionId,
            manual = manual,
            templates = templates,
            protectedMessageId = protectedMessageId,
        )
    }

    /** 在当前会话租约内生成并发布手动或自动摘要。 */
    private suspend fun summarizeSessionOrdinary(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot?,
        protectedMessageId: Long?,
    ): Boolean {
        try {
            // 仅手动触发时复用设置页草稿编辑状态，先在内存中生成候选摘要。
            val summaryEditor = mSummaryEditor.takeIf { manual }
            val candidate = generateSummaryCandidate(
                sessionId = sessionId,
                manual = manual,
                templates = templates,
                protectedMessageId = protectedMessageId,
                summaryEditor = summaryEditor,
            ) ?: return false
            currentCoroutineContext().ensureActive()
            // 手动摘要发布到草稿历史，自动摘要直接持久化。
            if (summaryEditor != null) {
                if (!publishGeneratedSummaryDraft(
                        sessionId = sessionId,
                        summaryEditor = summaryEditor,
                        prepared = candidate.prepared,
                        summaryContent = candidate.content,
                    )
                ) return false
                mSummaryGenerator.budgetNotices.clear(sessionId)
                AppViewEvent.PopupToastMessageByResId(R.string.summary_updated).tryEmit()
            } else {
                saveAutoSummary(sessionId = sessionId, candidate = candidate)
            }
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
     * 在内存中生成一条群聊候选摘要，保留覆盖边界与乐观校验快照。
     *
     * @param sessionId 群聊会话 ID。
     * @param manual 是否由用户手动触发。
     * @param templates 固定的预设快照；为空时读取当前激活预设。
     * @param protectedMessageId 此批次仍需保留的用户消息 ID。
     * @param summaryEditor 手动摘要对应的草稿编辑状态；自动摘要为空。
     * @return 成功生成的候选摘要；前置条件不满足或无候选消息时返回 null。
     */
    private suspend fun generateSummaryCandidate(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot?,
        protectedMessageId: Long?,
        summaryEditor: SummaryEditorState?,
    ): GeneratedGroupSummaryCandidate? {
        // 预算确认可能跨越多次请求，先核对页面仍绑定本次摘要的会话。
        val settings = if (manual) {
            val current = getOrNull<GroupChatUiState.Normal>() ?: return null
            if (current.page != GroupChatPage.Settings) return null
            current.settingsState
        } else null
        return mSummaryGenerator.generate(
            sessionId = sessionId,
            manual = manual,
            templates = templates ?: mPromptPresets.getActiveSnapshot(),
            protectedMessageId = protectedMessageId,
            draft = summaryEditor?.toGenerationContext(),
            editSession = { settings?.applyToSession(it) ?: it },
            budgetRetry = mSummaryBudgetRetry,
            onBudgetIncrease = { value ->
                showSummaryBudgetPrompt(proposed = value, manual = manual)
            },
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
     * 在 NonCancellable 保护下提交群聊自动摘要，避免取消中断数据库写入。
     *
     * @param sessionId 群聊会话 ID。
     * @param candidate 待提交的候选摘要及其乐观校验快照。
     */
    private suspend fun saveAutoSummary(
        sessionId: Long,
        candidate: GeneratedGroupSummaryCandidate,
    ) {
        mSummaryGenerator.commit(sessionId, candidate)
    }

    /**
     * 验证摘要覆盖快照后发布手动草稿，留待用户保存。
     * @param sessionId 当前群聊 ID。
     * @param summaryEditor 发起摘要时的编辑状态。
     * @param prepared 实际发送批次的覆盖边界。
     * @param summaryContent 已验证完整的摘要。
     * @return 当前群聊页面仍可显示生成草稿时为 true。
     */
    private suspend fun publishGeneratedSummaryDraft(
        sessionId: Long,
        summaryEditor: SummaryEditorState,
        prepared: PreparedGroupSummaryRequest,
        summaryContent: String,
    ): Boolean {
        val editor = summaryEditor.generated(
            content = summaryContent,
            coveredMessageId = prepared.coveredMessageId,
            inputSnapshot = prepared.inputSnapshot,
            sources = prepared.sourceSummaries,
            intermediateVersions = prepared.intermediateVersions,
        )
        // 确认本次请求所用的覆盖边界仍有效，防止旧结果进入可保存状态。
        editor.toCommit()?.let { commit ->
            withContext(Dispatchers.IO) {
                mGroupChatRepository.validateSummaryDraft(sessionId = sessionId, draft = commit)
            }
        }
        currentCoroutineContext().ensureActive()
        val current = getOrNull<GroupChatUiState.Normal>() ?: return false
        publishSummaryEditor(current, editor)
        return true
    }

    /**
     * 根据摘要的触发位置展示失败，回复前的预算提示保留独立设置入口。
     * @param sessionId 当前群聊 ID。
     * @param error 摘要请求或提交失败的原始异常。
     * @param manual 是否由用户主动发起。
     * @param beforeReply 是否在成员回复前触发。
     */
    private suspend fun presentSummaryFailure(
        sessionId: Long,
        error: Exception,
        manual: Boolean,
        beforeReply: Boolean,
    ) {
        val imageFailure = classifyGenerationFailure(error) is GenerationFailure.Image
        if (!manual && imageFailure) {
            mGroupChatRepository.updateAutoSummaryPaused(sessionId = sessionId, paused = true)
            AppViewEvent.PopupToastMessageByResId(R.string.image_summary_paused).tryEmit()
        }
        // 回复前失败时仍要发送已构建的请求，提示条可与成员的回复同时显示。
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
            is SummaryOutputBudgetTooHighException -> GroupChatDialogState.SummaryOutputBudgetTooHigh(
                responseTokens = error.responseTokens,
                contextTokens = error.contextTokens,
            )

            is SummaryOutputTruncatedException -> GroupChatDialogState.SummaryTokenLimit
            else -> null
        }
        if (budgetDialog != null) {
            val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
            uiState.copy(dialogState = budgetDialog).setup()
            return
        }
        val failure = error.toGenerationFailurePresentation(
            context = mContext, fallbackMessageResId = R.string.summary_failed,
        ) ?: throw error
        val guideDialog = failure.modelSettingsGuide?.toGroupChatDialogState()
        if (guideDialog != null) {
            val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
            uiState.copy(dialogState = guideDialog).setup()
        } else if (manual) {
            AppViewEvent.PopupToastMessage(failure.message).tryEmit()
        }
    }

    /**
     * 重载持久化状态，接受结果后再提交关联游标与编辑基线。
     * @param preserveLiveRuntimeState 恢复页面时保留实时正文及任务状态，丢弃已被生成推进的旧读取。
     * @return 会话是否仍存在；页面已结束或读取过期时不再发布状态。
     */
    private suspend fun refreshState(
        page: GroupChatPage =
            getOrNull<GroupChatUiState.Normal>()?.page ?: GroupChatPage.Conversation,
        inputDraft: String =
            getOrNull<GroupChatUiState.Normal>()?.conversationState?.inputDraft.orEmpty(),
        selectedSpeakerId: Long? =
            getOrNull<GroupChatUiState.Normal>()?.conversationState?.selectedSpeakerId,
        generationState: GroupChatGenerationState =
            getOrNull<GroupChatUiState.Normal>()?.conversationState?.generationState
                ?: GroupChatGenerationState.Idle,
        expandedThinkBlockIds: Set<String> =
            getOrNull<GroupChatUiState.Normal>()?.conversationState?.expandedThinkBlockIds
                ?: emptySet(),
        editingMessageId: Long? =
            getOrNull<GroupChatUiState.Normal>()?.conversationState?.editingMessageId,
        editingMessageDraft: String =
            getOrNull<GroupChatUiState.Normal>()?.conversationState?.editingMessageDraft.orEmpty(),
        dialogState: GroupChatDialogState =
            getOrNull<GroupChatUiState.Normal>()?.dialogState ?: GroupChatDialogState.None,
        messageLimit: Int = getOrNull<GroupChatUiState.Normal>()
            ?.conversationState?.messages?.size
            ?.coerceAtLeast(MESSAGE_PAGE_SIZE)
            ?: MESSAGE_PAGE_SIZE,
        preserveSettingsDraft: Boolean = false,
        preserveLiveRuntimeState: Boolean = false,
    ): Boolean {
        // 主动发送或继续生成后展示最新输出，搜索历史窗口只用于阅读。
        val sessionId = mSessionId ?: return false
        val beforeLoad = getOrNull<GroupChatUiState.Normal>() ?: return true
        val streamingMessageIdBeforeLoad = mStreamingMessageId
        val searchAnchorId =
            mSearchAnchorId.takeUnless { generationState is GroupChatGenerationState.Generating }
        val olderWindowSize = searchAnchorId?.let { anchor ->
            beforeLoad.conversationState.messages.indexOfFirst { it.id == anchor }
                .takeIf { it >= 0 }
        }
        val preserveImpersonation = generationState is GroupChatGenerationState.Impersonating &&
            generationState === beforeLoad.conversationState.generationState
        val loaded = withContext(Dispatchers.IO) {
            loadState(
                sessionId = sessionId,
                page = page,
                inputDraft = inputDraft,
                selectedSpeakerId = selectedSpeakerId,
                generationState = generationState,
                expandedThinkBlockIds = expandedThinkBlockIds,
                editingMessageId = editingMessageId,
                editingMessageDraft = editingMessageDraft,
                dialogState = dialogState,
                messageLimit = messageLimit,
                searchAnchorId = searchAnchorId,
                olderWindowSize = olderWindowSize,
            )
        } ?: return false
        // 读取人设和群成员期间，图片选择器可以提交新的附件草稿。
        val currentState = getOrNull<GroupChatUiState.Normal>() ?: return true
        val next = loaded.state
        // 成员与世界书属于即时持久化项；刷新后保留设置页其余未保存的表单草稿
        val mergedSettings = if (preserveSettingsDraft) {
            val draft = currentState.settingsState
            next.settingsState.copy(
                persona = draft.persona,
                activationStrategy = draft.activationStrategy,
                characterCardMode = draft.characterCardMode,
                allowSelfResponses = draft.allowSelfResponses,
                includeMutedCards = draft.includeMutedCards,
                includeCharacterExamples = draft.includeCharacterExamples,
                autoModeEnabled = draft.autoModeEnabled,
                trimOtherSpeakers = draft.trimOtherSpeakers,
                scenarioDraft = draft.scenarioDraft,
                userNoteDraft = draft.userNoteDraft,
                userNameDraft = draft.userNameDraft,
                userDescriptionDraft = draft.userDescriptionDraft,
                inheritedDescription = draft.inheritedDescription,
                summary = draft.summary,
                autoSummaryPaused = draft.autoSummaryPaused,
                systemPromptDraft = draft.systemPromptDraft,
                groupNudgePromptDraft = draft.groupNudgePromptDraft,
                newGroupChatPromptDraft = draft.newGroupChatPromptDraft,
                titleDraft = draft.titleDraft,
                savedSnapshot = draft.savedSnapshot,
            ).withRefreshedPersona(next.settingsState)
        } else {
            next.settingsState
        }
        // 人设草稿查询也可能挂起，所有实时状态必须在最后一次读取之后校验。
        val latest = getOrNull<GroupChatUiState.Normal>() ?: return true
        val current = latest.conversationState
        if (generationState is GroupChatGenerationState.Impersonating &&
            current.generationState !is GroupChatGenerationState.Impersonating
        ) return true
        if (preserveLiveRuntimeState &&
            (current.generationState !== beforeLoad.conversationState.generationState ||
                current.messages !== beforeLoad.conversationState.messages ||
                mStreamingMessageId != streamingMessageIdBeforeLoad)
        ) return true
        val conversation = if (preserveLiveRuntimeState || preserveImpersonation) {
            // 库内占位正文尚未提交，沿用对应消息的实时展示内容。
            val streaming = current.messages.firstOrNull { it.id == mStreamingMessageId }
            next.conversationState.copy(
                inputDraft = current.inputDraft,
                generationState = current.generationState,
                messages = next.conversationState.messages.map { message ->
                    streaming?.takeIf { it.id == message.id } ?: message
                },
            )
        } else next.conversationState
        // 自动摘要后的刷新可能与用户关闭弹窗或前往设置同时发生，保留最新的弹窗状态。
        val nextDialog = if (preserveLiveRuntimeState || dialogState == beforeLoad.dialogState) {
            latest.dialogState
        } else {
            next.dialogState
        }
        applyLoadedContext(loaded)
        mPendingMemberOrder = null
        if (!preserveSettingsDraft) mSummaryEditor = loaded.summaryEditor
        // 读取群成员和消息期间可能已有成员完成发言，不能回放读取时的任务快照。
        next.copy(
            agentState = mAgentPanelState,
            conversationState = conversation.copy(
                summaryBudgetNoticeResId = current.summaryBudgetNoticeResId,
            ),
            settingsState = mergedSettings,
            imageState = mImageCoordinator.state,
            dialogState = nextDialog,
        ).withCurrentLocalNetworkState().setup()
        return true
    }

    /** 只在主线程接受加载结果后提交游标，过期读取不得污染当前窗口或候选头像。 */
    private fun applyLoadedContext(loaded: LoadedGroupChat) {
        mSearchAnchorId = loaded.state.conversationState.searchAnchorMessageId
        mUnloadedNewerMessageCount = loaded.unloadedNewerMessageCount
        mMessageDisplayContext = loaded.messageDisplayContext
        mOldestLoadedMessageCursor = loaded.oldestLoadedMessageCursor
        mAvailableCharacterAvatarUuids = loaded.availableCharacterAvatarUuids
        mHasExplicitLocalNetworkProvider = loaded.hasExplicitLocalNetworkProvider
        if (loaded.searchAnchorMissing) {
            AppViewEvent.PopupToastMessageByResId(R.string.content_search_missing).tryEmit()
        }
    }

    /** 按主线程最新权限快照与明确局域网配置标记收敛顶部互斥提示条状态。 */
    private fun GroupChatUiState.Normal.withCurrentLocalNetworkState(): GroupChatUiState.Normal =
        copy(
            providerBannerState = resolveProviderBannerState(
                hasAvailableProvider = hasAvailableProvider,
                hasExplicitLocalNetworkProvider = mHasExplicitLocalNetworkProvider,
                localNetworkAccess = mLocalNetworkAccess,
            ),
        )

    /**
     * 同步外部人设编辑和删除，保留仍有效的显式选择及名称、描述草稿。
     * @param loaded 最新持久化表单，包含删除身份后保留的发言者姓名。
     * @return 候选项、继承预览与相关保存基线一致的群聊设置。
     */
    private suspend fun GroupChatSettingsState.withRefreshedPersona(loaded: GroupChatSettingsState): GroupChatSettingsState {
        val baseline = savedSnapshot
        val selectionExists = persona.selectedId == UserPersona.FOLLOW_DEFAULT ||
            loaded.persona.options.any { it.id == persona.selectedId }
        val keepSelection = baseline != null &&
            persona.selectedId != baseline.userPersonaId && selectionExists
        // 候选名称刷新不能替代描述查询，改选的身份也可能刚被其他页面删除。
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
            // 解绑不是用户的新修改，只更新受影响的基线，避免其余草稿被误判为已保存。
            savedSnapshot = baseline?.copy(
                userPersonaId = loaded.persona.selectedId,
                userName = loaded.userNameDraft,
                userDescription = loaded.userDescriptionDraft,
            ),
        )
    }

    /**
     * 从持久化数据层加载并构建完整的群聊页面 [GroupChatUiState.Normal] 状态。
     *
     * 关键组装逻辑：
     * - 成员与可用角色列表映射；
     * - 有效发言人计算：依据当前激活策略计算选中的发言人 ID；
     * - 消息列表转换与 Display 正则渲染；
     * - 设置页草稿与世界书条目列表构建。
     *
     * @param sessionId 群聊会话 ID
     * @param messageLimit 从会话末尾保留的消息窗口大小
     * @return 群聊页面及摘要编辑基线，若群聊不存在返回 null。
     */
    private suspend fun loadState(
        sessionId: Long,
        page: GroupChatPage = GroupChatPage.Conversation,
        inputDraft: String = "",
        selectedSpeakerId: Long? = null,
        generationState: GroupChatGenerationState = GroupChatGenerationState.Idle,
        expandedThinkBlockIds: Set<String> = emptySet(),
        editingMessageId: Long? = null,
        editingMessageDraft: String = "",
        dialogState: GroupChatDialogState = GroupChatDialogState.None,
        messageLimit: Int = MESSAGE_PAGE_SIZE,
        searchAnchorId: Long? = null,
        olderWindowSize: Int? = null,
    ): LoadedGroupChat? {
        // 查询群聊会话、成员与最近消息窗口
        // 刷新时保留锚点两侧已经加载的数量，避免恢复页面丢失一侧的阅读窗口。
        val pageData = mGroupChatRepository.getGroupChatPageData(
            sessionId = sessionId,
            pageSize = messageLimit,
            anchorMessageId = searchAnchorId,
            olderWindowSize = olderWindowSize,
        ) ?: return null
        val data = pageData.data
        val searchAnchorMissing =
            searchAnchorId != null && data.messages.none { it.id == searchAnchorId }
        val members = data.members.map { member ->
            GroupChatMemberItem(
                id = member.character.id,
                name = member.character.name,
                description = resolveCharacterUserMacros(
                    template = member.character.description,
                    characterName = member.character.name,
                    userName = data.persona.name,
                ),
                muted = member.relation.muted,
                avatarImage = loadAvatarImage(member.character.avatar),
            )
        }
        // 计算当前激活策略下的有效选中发言人
        val validSelectedSpeakerId = selectedSpeakerId
            ?.takeIf { id -> members.any { groupChatMemberItem -> groupChatMemberItem.id == id && !groupChatMemberItem.muted } }
        val effectiveSpeakerId = if (
            data.session.activationStrategy ==
            GroupChatSession.ActivationStrategy.Manual
        ) {
            validSelectedSpeakerId
        } else {
            validSelectedSpeakerId ?: members.firstOrNull { !it.muted }?.id
        }
        // 组装可用添加角色列表，同步记录头像 UUID 供添加成员弹窗按需解码缩略图
        val memberIds = members.map { it.id }.toSet()
        val allCharacters = mCharacterRepository.getAllCharacters()
        val availableCharacterAvatarUuids = allCharacters.associate { character ->
            character.id to character.avatar
        }
        val availableCharacters = allCharacters.map { character ->
            // 候选简介仅用于展示与检索，宏展开失败时保留原文，避免影响无关群聊的加载。
            val description = try {
                resolveCharacterUserMacros(
                    template = character.description,
                    characterName = character.name,
                    userName = data.persona.name,
                )
            } catch (_: MacroExpansionException) {
                character.description
            }
            GroupChatAvailableCharacterItem(
                id = character.id,
                name = character.name,
                alreadyMember = character.id in memberIds,
                description = description,
                tags = character.getCharacterTagList(),
            )
        }
        // 组装世界书分组与条目启用状态
        val enabledEntryIds = mGroupChatRepository
            .getSessionLorebookEntryIds(data.session)
            .toSet()
        val lorebooksWithEntries = mLorebookRepository.getRuntimeLorebooks()
        val lorebookGroups = lorebooksWithEntries.map { lorebookWithEntries ->
            val lorebook = lorebookWithEntries.lorebook
            GroupChatLorebookGroupItem(
                lorebookId = lorebook.id,
                lorebookName = lorebook.name,
                entries = lorebookWithEntries.entries.map { entry ->
                    GroupChatLorebookEntryItem(
                        id = entry.id,
                        lorebookId = lorebook.id,
                        lorebookName = lorebook.name,
                        name = entry.name,
                        content = entry.content,
                        keywords = entry.getKeywordList(),
                        secondaryKeywords = entry.getSecondaryKeywordList(),
                        strategy = entry.strategy,
                        order = entry.order,
                        depth = entry.depth,
                        enabled = entry.id in enabledEntryIds,
                    )
                },
            )
        }.filter { it.entries.isNotEmpty() }
        // 检查全局、摘要或关联成员是否存在可用的模型服务配置及明确局域网地址
        val selectedProvider = mLLMRepository.getSelectedProvider()
        val summaryProvider = mProviderSelectionResolver.getSummaryProviderOrNull()
        val memberProviders = data.members.mapNotNull { member ->
            mProviderSelectionResolver.getCharacterProviderOrNull(member.character)
        }
        val hasAvailableProvider = selectedProvider != null || memberProviders.isNotEmpty()
        val hasExplicitLocalNetworkProvider =
            (listOfNotNull(selectedProvider, summaryProvider) + memberProviders)
                .any { provider -> isExplicitLocalNetworkHost(provider.baseUrl) }
        // 构建并返回群聊完整 UI 状态
        val summaryEditor = SummaryEditorState(
            saved = data.summary.toSummaryVersion(),
            latestMessageId = pageData.latestMessageId,
        )
        val state = GroupChatUiState.Normal(
            imageState = mImageCoordinator.state,
            sessionId = sessionId,
            title = data.session.title,
            members = members,
            activeActivationStrategy = data.session.activationStrategy
                .toGroupChatActivationStrategy(),
            page = page,
            conversationState = GroupChatConversationState(
                searchAnchorMessageId = searchAnchorId.takeUnless { searchAnchorMissing },
                canLoadNewerMessages = pageData.canLoadNewerMessages,
                messages = data.toMessageItems(
                    messageImages = pageData.messageImages,
                    newerMessageCount = pageData.newerMessageCount,
                ) ?: return null,
                hasCharacterMessage = pageData.hasCharacterMessage,
                canLoadOlderMessages = pageData.canLoadOlderMessages,
                selectedSpeakerId = effectiveSpeakerId,
                inputDraft = inputDraft,
                generationState = if (generationState is GroupChatGenerationState.Failed) {
                    val retry = mReplyRetryContext?.takeIf { context ->
                        context.sessionId == sessionId && context.speakers.isNotEmpty()
                    }
                    generationState.copy(canRetryReply = retry != null)
                } else generationState,
                expandedThinkBlockIds = expandedThinkBlockIds,
                editingMessageId = editingMessageId,
                editingMessageDraft = editingMessageDraft,
            ),
            settingsState = GroupChatSettingsState(
                canContinueLatestReply = pageData.hasCharacterMessage,
                canRegenerateLatestReply = pageData.latestReplySpeakerId in memberIds,
                persona = mPersonas.chatSelection(data.session.userPersonaId),
                userNameDraft = data.session.userName.orEmpty(),
                userDescriptionDraft = data.session.userDescription.orEmpty(),
                inheritedDescription = mPersonas.chatPersona(data.session.userPersonaId).description,
                activationStrategy = data.session.activationStrategy
                    .toGroupChatActivationStrategy(),
                characterCardMode = data.session.characterCardMode
                    .toGroupChatCharacterCardMode(),
                allowSelfResponses = data.session.allowSelfResponses,
                includeMutedCards = data.session.includeMutedCards,
                includeCharacterExamples = data.session.includeCharacterExamples,
                showCharacterExamplesSwitch =
                    mExampleDialogueBehaviorProvider.current() != ExampleDialogueBehavior.Disabled,
                autoModeEnabled = data.session.autoModeEnabled,
                trimOtherSpeakers = data.session.trimOtherSpeakers,
                scenarioDraft = data.session.scenario,
                userNoteDraft = data.session.userNote,
                summary = summaryEditor.toUiState(),
                autoSummaryPaused = data.session.autoSummaryPaused,
                systemPromptDraft = data.session.systemPromptOverride,
                groupNudgePromptDraft = data.session.groupNudgePromptOverride,
                newGroupChatPromptDraft = data.session.newGroupChatPromptOverride,
                titleDraft = data.session.title,
                availableCharacters = availableCharacters,
                lorebookGroups = lorebookGroups,
                enabledLorebookGroups = lorebookGroups.filter { group -> group.enabledCount > 0 },
                inheritCharacterMemory = data.session.inheritCharacterMemory,
                autoRecallMemory = data.session.autoRecallMemory,
            ).withCurrentAsSavedSnapshot(),
            hasPromptInspection = mLastPromptInspection != null,
            providerBannerState = if (hasAvailableProvider) {
                ProviderBannerState.None
            } else {
                ProviderBannerState.NoProvider
            },
            dialogState = dialogState,
        )
        return LoadedGroupChat(
            state = state,
            summaryEditor = summaryEditor,
            availableCharacterAvatarUuids = availableCharacterAvatarUuids,
            unloadedNewerMessageCount = pageData.newerMessageCount,
            messageDisplayContext = data.copy(messages = emptyList()),
            oldestLoadedMessageCursor = data.messages.firstOrNull()?.toGroupChatMessageCursor(),
            searchAnchorMissing = searchAnchorMissing,
            hasExplicitLocalNetworkProvider = hasExplicitLocalNetworkProvider,
        )
    }

    /**
     * 记录 Prompt 检查详情，并在发生世界书预算超限或上下文裁剪时弹出 Toast 告警。
     *
     * @param inspection Prompt 检查报告
     */
    private fun recordPromptInspection(inspection: PromptInspection) {
        mLastPromptInspection = inspection
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        uiState.copy(hasPromptInspection = true).setup()
        val hasWorldInfoOverflow =
            inspection.omittedItems.any { it.reason == PromptOmissionReason.WorldInfoBudget }
        val hasContextTrimming =
            inspection.omittedItems.any { it.reason == PromptOmissionReason.ContextBudget }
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
     * 将数据库群聊消息转换为 UI 渲染模型，并执行 Display 阶段正则。
     *
     * @receiver 群聊聚合数据快照
     * @param newerMessageCount 当前片段之后已经加载的消息数量
     * @param messageImages 当前片段的图片关联。
     * @return 转换并正则渲染后的消息。群聊已删除时返回空。
     */
    private suspend fun GroupChatData.toMessageItems(
        messageImages: List<MessageWithImages>,
        newerMessageCount: Int = 0,
    ): List<GroupChatMessageItem>? {
        val snapshot = mRegexRepository.displaySnapshotOrNull(RegexOwnerType.Group, session.id)
            ?: return null
        // 历史发言者可能已移出群聊；按角色 ID 补查，避免同名或改名后串用头像。
        val memberCharacters = members.associate { it.character.id to it.character }
        val speakerAvatars = messages
            .filter { it.source == GroupChatMessage.Source.Character }
            .mapNotNull { it.speakerCharacterId }
            .distinct()
            .associateWith { characterId ->
                val character = memberCharacters[characterId]
                    ?: mCharacterRepository.getCharacterById(characterId)
                character?.let { character -> loadAvatarImage(character.avatar) }
            }
        val imageMap = messageImages.associate { snapshot ->
            snapshot.key.messageId to snapshot.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid }
        }
        val imageHashMap = messageImages.associate { snapshot ->
            snapshot.key.messageId to snapshot.images.mapNotNull { attachment ->
                attachment.file?.hash?.let { hash -> attachment.image.imageUuid to hash }
            }.toMap()
        }
        // 角色改名或离群后仍使用发言时署名，与请求中的历史保持一致。
        val macroContext = macroContext()
        val scriptsBySpeaker = mutableMapOf<Long?, List<ScopedRegexScript>>()
        return messages.mapIndexed { index, message ->
            val speaker =
                message.speakerCharacterId.takeIf { message.source == GroupChatMessage.Source.Character }
            val scripts = scriptsBySpeaker.getOrPut(speaker) { snapshot.forSpeaker(speaker) }
            val macros = macroContext.forMessage(message)
            val depth = newerMessageCount + messages.lastIndex - index
            val displayContent = when (message.source) {
                GroupChatMessage.Source.User -> mRegexProcessor.applyDisplay(
                    input = message.content,
                    source = RegexMessageSource.User,
                    scripts = scripts,
                    macros = macros,
                    depth = depth,
                )

                GroupChatMessage.Source.Character -> mRegexProcessor.applyDisplay(
                    input = message.content,
                    source = RegexMessageSource.Character,
                    scripts = scripts,
                    macros = macros,
                    depth = depth,
                )

                GroupChatMessage.Source.System -> message.content
            }
            GroupChatMessageItem(
                id = message.id,
                source = message.source.toGroupChatMessageSource(),
                speakerName = message.speakerName(persona.name),
                content = displayContent,
                parts = displayContent.toMessageContentParts(message.id.toString()),
                time = message.createTime.formatTimestamp("HH:mm"),
                imageUuids = imageMap[message.id].orEmpty(),
                imageHashes = imageHashMap[message.id].orEmpty(),
                isStreaming = message.id == mStreamingMessageId,
                avatarImage = if (message.source == GroupChatMessage.Source.Character) {
                    speakerAvatars[message.speakerCharacterId]
                } else null,
            )
        }
    }

    /**
     * 从文件仓库读取头像并共享成功解码的图片；失败结果不缓存，允许后续刷新重试。
     *
     * @param uuid 角色卡保存的头像文件 UUID。
     * @return 已解码头像；引用为空、文件缺失或无法解码时返回 null。
     */
    private suspend fun loadAvatarImage(uuid: String): ImageBitmap? {
        if (uuid.isBlank()) return null
        mAvatarCache.get(uuid)?.let { return it }
        return mFileRepository.loadAvatarBitmap(uuid)?.asImageBitmap()
            ?.also { mAvatarCache.put(uuid, it) }
    }

    /**
     * 应用 Source 正则。编辑时，脚本使用原消息的署名。
     * @param data 发送时捕获的群聊快照。
     * @param input 待处理的正文。
     * @param message 编辑目标；发送新用户消息时为空。
     * @return 可写入历史的正文。
     */
    private suspend fun applySourceRegex(
        data: GroupChatData,
        input: String,
        message: GroupChatMessage? = null,
    ): String {
        val source = when (message?.source) {
            GroupChatMessage.Source.System -> return input
            GroupChatMessage.Source.Character -> RegexMessageSource.Character
            GroupChatMessage.Source.User, null -> RegexMessageSource.User
        }
        val context = data.macroContext()
        return mRegexProcessor.applyGenerated(
            input = input,
            source = source,
            scripts = mRegexRepository.group(
                data.session.id,
                message?.speakerCharacterId.takeIf { source == RegexMessageSource.Character }),
            macros = message?.let(context::forMessage) ?: context.forCharacter(),
            isEdit = message != null,
        )
    }

    /**
     * 对流式生成的累计文本执行最终 Source 正则替换，防止重复执行。
     */
    private fun applyStreamingAiRegex() {
        if (mStreamingRegexApplied || mStreamingContent.isBlank()) return
        mStreamingContent = mRegexProcessor.applyAiResponse(
            input = mStreamingContent,
            scripts = mStreamingRegexScripts,
            macros = mStreamingRegexMacros,
        )
        mStreamingRegexApplied = true
    }

    /**
     * 弹出 Toast 提示并退出当前群聊页面。
     *
     * @param messageResId 字符串资源 ID
     */
    private fun finishWithToast(messageResId: Int) {
        AppViewEvent.PopupToastMessageByResId(messageResId).tryEmit()
        clearReplyRetry()
        GroupChatUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 仅在设置页更新表单草稿，保持页面状态边界明确。
     *
     * @param transform 表单草稿转换逻辑
     */
    private fun updateSettingsState(
        transform: GroupChatSettingsState.() -> GroupChatSettingsState,
    ) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Settings) return
        if (uiState.dialogState.isBlocking()) return
        uiState.withSettingsDraft(transform).setup()
    }

    /** 同步私有摘要版本栈与设置页的渲染状态。 */
    private fun publishSummaryEditor(state: GroupChatUiState.Normal, editor: SummaryEditorState) {
        mSummaryEditor = editor
        state.withSettingsDraft { copy(summary = editor.toUiState()) }.setup()
    }

    private companion object {
        /** 内存预览不占用数据库的正数消息 ID。 */
        const val PREVIEW_USER_MESSAGE_ID = -1L

        /** 群聊页面首次和后续向前加载的单页消息数量。 */
        const val MESSAGE_PAGE_SIZE = 50

        /** 头像缓存最多持有约八兆字节的像素数据。 */
        const val AVATAR_CACHE_SIZE_BYTES = 8 * 1024 * 1024
    }
}
