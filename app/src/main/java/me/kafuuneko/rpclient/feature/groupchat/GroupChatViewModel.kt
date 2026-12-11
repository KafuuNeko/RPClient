package me.kafuuneko.rpclient.feature.groupchat

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.Bundle
import androidx.annotation.StringRes
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.groupchat.GroupChatViewModel.Companion.AUTO_MODE_DELAY_MS
import me.kafuuneko.rpclient.feature.groupchat.model.GeneratedGroupSummaryCandidate
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatAvailableCharacterItem
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatGenerationState
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMemberItem
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMessageCursor
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatMessageItem
import me.kafuuneko.rpclient.feature.groupchat.model.GroupLorebookContext
import me.kafuuneko.rpclient.feature.groupchat.model.LoadedGroupChatMessagePage
import me.kafuuneko.rpclient.feature.groupchat.model.PendingMemberOrder
import me.kafuuneko.rpclient.feature.groupchat.model.PreparedGroupRequest
import me.kafuuneko.rpclient.feature.groupchat.model.PreparedGroupSummaryRequest
import me.kafuuneko.rpclient.feature.groupchat.model.ReplyRetryContext
import me.kafuuneko.rpclient.feature.groupchat.model.filterForQuery
import me.kafuuneko.rpclient.feature.groupchat.model.hasUnsavedChanges
import me.kafuuneko.rpclient.feature.groupchat.model.toGroupChatMessageCursor
import me.kafuuneko.rpclient.feature.groupchat.model.toSpeakerHistory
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
import me.kafuuneko.rpclient.feature.groupchat.utils.macroContext
import me.kafuuneko.rpclient.feature.llmproviderlist.LLMProviderListActivity
import me.kafuuneko.rpclient.feature.main.MainActivity
import me.kafuuneko.rpclient.feature.main.model.Route
import me.kafuuneko.rpclient.model.GenerationFailureAction
import me.kafuuneko.rpclient.model.noProviderModelSettingsGuide
import me.kafuuneko.rpclient.model.toGenerationFailurePresentation
import me.kafuuneko.rpclient.feature.worldbooklist.WorldBookListActivity
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.appearance.BackgroundPage
import me.kafuuneko.rpclient.libs.appearance.PageBackgroundProvider
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.chat.UserWritingRuntime
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.core.ViewEventWrapper
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatOutputSanitizer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatPromptBuilder
import me.kafuuneko.rpclient.libs.groupchat.GroupChatPromptContext
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSpeakerSelector
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSummaryPromptBuilder
import me.kafuuneko.rpclient.libs.groupchat.cardMembers
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatMessageSource
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatActivationStrategy
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatLorebookEntryItem
import me.kafuuneko.rpclient.libs.groupchat.model.GroupChatLorebookGroupItem
import me.kafuuneko.rpclient.libs.groupchat.model.toEntity
import me.kafuuneko.rpclient.libs.groupchat.model.toGroupChatActivationStrategy
import me.kafuuneko.rpclient.libs.groupchat.model.toGroupChatCharacterCardMode
import me.kafuuneko.rpclient.libs.groupchat.model.toGroupChatMessageSource
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.isExplicitLocalNetworkHost
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.macro.MacroExpansionException
import me.kafuuneko.rpclient.libs.media.CharacterAvatarLoader
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageCoordinator
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.prompt.macro.resolveCharacterUserMacros
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehaviorProvider
import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.summary.INITIAL_SUMMARY_CANDIDATE_WINDOW_SIZE
import me.kafuuneko.rpclient.libs.prompt.summary.PreReplySummaryCoordinator
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetRetry
import me.kafuuneko.rpclient.libs.prompt.summary.reachesSummaryContextThreshold
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryOutputBudgetTooHighException
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryOutputTruncatedException
import me.kafuuneko.rpclient.libs.prompt.summary.requireCompleteSummaryOutput
import me.kafuuneko.rpclient.libs.prompt.summary.classicSummaryInstruction
import me.kafuuneko.rpclient.libs.prompt.summary.nextSummaryCandidateWindowSize
import me.kafuuneko.rpclient.libs.prompt.summary.summaryCandidateMessageLimit
import me.kafuuneko.rpclient.libs.prompt.summary.summarySafeContent
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.regex.RegexMessageSource
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftConflictException
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftContext
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftVersion
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.model.toSummaryVersion
import me.kafuuneko.rpclient.libs.room.model.withDependency
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatSummaryGenerationData
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.model.ChatWritingState
import me.kafuuneko.rpclient.model.MessageHistoryLoadState
import me.kafuuneko.rpclient.model.ProviderBannerState
import me.kafuuneko.rpclient.model.SummaryEditorState
import me.kafuuneko.rpclient.model.resolveProviderBannerState
import me.kafuuneko.rpclient.model.toUiState
import me.kafuuneko.rpclient.model.toMessageContentParts
import me.kafuuneko.rpclient.utils.MessageEditPolicy
import me.kafuuneko.rpclient.utils.formatTimestamp
import me.kafuuneko.rpclient.utils.matchesCharacterQuery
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
    private val mPersonas by inject<UserPersonaRepository>()
    private val mPromptPresets by inject<PromptPresetRepository>()
    private val mFileRepository by inject<FileRepository>()

    /** 分支已经落库后保留导航通知，Activity 重建也能继续消费同一个包装器。 */
    private val mBranchNavigation = MutableSharedFlow<ViewEventWrapper>(replay = 1)

    /** 分支导航专用事件流，普通 Toast 等瞬时事件仍使用通用通道。 */
    val branchNavigationFlow = mBranchNavigation.asSharedFlow()

    /** 以文件 UUID 共享头像，按像素内存限制缓存，避免每条消息重复解码。 */
    private val mAvatarCache = object : LruCache<String, ImageBitmap>(AVATAR_CACHE_SIZE_BYTES) {
        /** 文件仓库使用 ARGB_8888 解码，按每个像素四字节计算缓存占用。 */
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }

    private var mReplyRetryContext: ReplyRetryContext? = null

    /** 从失败角色恢复剩余轮次；若流式中断留下残缺回复则原位覆盖首位角色，已完成回复及用户图片继续保留。 */
    @UiIntentObserver(GroupChatUiIntent.RetryGeneration::class)
    private suspend fun onRetryGeneration() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if ((uiState.conversationState.generationState as? GroupChatGenerationState.Failed)?.canRetryReply != true) return
        if (mGenerationJob?.isCompleted == false) return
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
        val latest = if (original != null) {
            withContext(Dispatchers.IO) { mGroupChatRepository.getLatestMessage(retry.sessionId) }
        } else {
            null
        }
        if (original != null && latest != original) {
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
        val failure = throwable.toGenerationFailurePresentation(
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
        refreshState(
            generationState = GroupChatGenerationState.Failed(
                message = failure.message,
                canRetryReply = canRetry,
            ),
            dialogState = dialogState,
        )
    }

    /** 丢弃旧恢复目标，同时撤下仍显示在失败状态中的重试标记。 */
    private fun clearReplyRetry() {
        mReplyRetryContext = null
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
    private val mImageCoordinator by lazy {
        MessageImageCoordinator(mImageRuntime, mFileRepository) { state ->
            getOrNull<GroupChatUiState.Normal>()?.copy(imageState = state)?.setup()
        }
    }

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
        val shouldBlockImageActionDuringGeneration = mGenerationJob?.isCompleted == false
            && action !is MessageImageAction.Load
            && action !is MessageImageAction.RegisterDisplay
            && action !is MessageImageAction.ReleaseDisplay
            && action !is MessageImageAction.Preview
            && action != MessageImageAction.ClosePreview
            && action != MessageImageAction.Save
            && action !is MessageImageAction.SaveResult
        if (shouldBlockImageActionDuringGeneration) return
        // 复制任务独立于串行 Intent 收集，取消按钮才能及时结束云端读取。
        when (action) {
            is MessageImageAction.Picked -> {
                if (mImageCoordinator.state.loadState.isBusy) return
                viewModelScope.launch { mImageCoordinator.handle(action) }
            }

            MessageImageAction.CancelProcessing -> mImageCoordinator.cancelProcessing()

            is MessageImageAction.Choose -> {
                mImageCoordinator.choose(action.editing)
                GroupChatViewEvent.PickImages.tryEmit()
            }

            MessageImageAction.Save -> mImageCoordinator.beginSave()?.let { metadata ->
                GroupChatViewEvent.SaveImage(metadata).tryEmit()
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
    private val mSummaryPromptBuilder by inject<GroupChatSummaryPromptBuilder>()
    private val mOutputSanitizer by inject<GroupChatOutputSanitizer>()
    private val mLorebookRepository by inject<LorebookRepository>()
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

    private val mSummaryBudgetRetry = SummaryBudgetRetry()

    /** 首次页面读取任务，加载期间返回时取消。 */
    private var mInitialLoadJob: Job? = null

    /** 当前流式生成在数据库中创建的占位消息 ID。 */
    private var mStreamingMessageId: Long? = null

    /** 设置页重生成的目标快照，取消或失败时保留原正文。 */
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
                displayContext.copy(messages = page.messages).toMessageItems(
                    messageImages = page.messageImages,
                    newerMessageCount = page.newerMessageCount,
                ) to page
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
                    ),
                    cursor = page.messages.firstOrNull()?.toGroupChatMessageCursor(),
                    canLoadOlderMessages = page.canLoadOlderMessages,
                )
            }
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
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
     * - 对话页退出会话前停止生成并保存已生成内容。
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
        clearReplyRetry()
        persistOrDeleteStreamingMessage()
        clearReplyRetry()
        GroupChatUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 打开群聊设置页面（[GroupChatPage.Settings]）。
     */
    @UiIntentObserver(GroupChatUiIntent.OpenSettings::class)
    private fun onOpenSettings() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.page != GroupChatPage.Conversation) return
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
        uiState.copy(page = GroupChatPage.Settings).setup()
    }

    /** 打开当前群聊会话的世界书快捷管理对话框。 */
    @UiIntentObserver(GroupChatUiIntent.ShowSessionLoreDialog::class)
    private fun onShowSessionLoreDialog() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        // 清除当前提示，返回群聊后由下一次摘要重新检查预算。
        uiState.copy(
            dialogState = GroupChatDialogState.None,
            conversationState = uiState.conversationState.copy(summaryBudgetNoticeResId = null),
        ).setup()
        AppViewEvent.StartActivity(
            activity = MainActivity::class.java,
            extras = Bundle().apply {
                putString(
                    MainActivity.EXTRA_ROUTE,
                    Route.SummarySettings.name
                )
            },
        ).tryEmit()
    }

    /** 关闭回复前摘要的预算提示。 */
    @UiIntentObserver(GroupChatUiIntent.DismissSummaryBudgetNotice::class)
    private fun onDismissSummaryBudgetNotice() {
        setSummaryBudgetNotice(messageResId = null)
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
        // 从网络故障弹窗前往授权时，保留原弹窗和重试目标，返回后可继续本轮。
        val failureDialog = uiState.dialogState as? GroupChatDialogState.GenerationFailure
        if (failureDialog?.showModelSettings != true) {
            mReplyRetryContext = null
            val conversation = uiState.conversationState
            val nextGenerationState =
                if (conversation.generationState is GroupChatGenerationState.Failed) {
                    GroupChatGenerationState.Idle
                } else {
                    conversation.generationState
                }
            uiState.copy(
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
        if (mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
            if (mGenerationJob?.isCompleted == false) {
                AppViewEvent.PopupToastMessageByResId(R.string.generation_already_running).tryEmit()
                return
            }
            val sessionId = mSessionId ?: return
            if (mImageCoordinator.state.loadState.isBusy) return
            clearReplyRetry()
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
            if (images.isNotEmpty()) {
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
            // 若有用户输入则持久化一条 User 消息；保护只属于本次选出的角色。
            val triggerUserMessageId =
                if (isUserInput && (input.isNotBlank() || images.isNotEmpty())) {
                    mImageCoordinator.submit { finalInputs ->
                        mGroupChatRepository.createUserMessageWithImages(
                            sessionId = sessionId,
                            content = input,
                            images = finalInputs.filterIsInstance<MessageImageInput.Prepared>(),
                            speakerNameSnapshot = initialData.persona.name,
                        ).key.messageId
                    }
                } else null
            // 切换 UI 为生成中状态并启动多角色生成循环
            refreshState(
                inputDraft = "",
                selectedSpeakerId = uiState.conversationState.selectedSpeakerId,
                generationState = GroupChatGenerationState.Generating(
                    speakerName = speakers.first().character.name,
                    current = 1,
                    total = speakers.size,
                ),
            )
            launchGeneration(
                sessionId = sessionId,
                speakers = speakers,
                triggerUserMessageId = triggerUserMessageId,
                initialPersona = initialData.persona,
            )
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
        if (mGenerationJob?.isCompleted == false || mImageCoordinator.state.loadState.isBusy) return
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
        try {
            val templates = mPromptPresets.getActiveSnapshot()
            val prepared = prepareGroupRequest(
                sessionId = sessionId, templates = templates,
                generationMode = GroupChatGenerationMode.Impersonate, userWritingDraft = draft,
            ) { members -> members.first { it.character.id == memberId } }
            recordPromptInspection(prepared.result.inspection)
            // 输入框模式不产生持久化轮次，也不推进摘要和世界书时序。
            if (draft != null) {
                generateUserDraft(sessionId, prepared, draft)
            } else {
                generateUserMessage(sessionId, prepared)
                if (AppModel.autoSummaryEnabled) {
                    refreshState(generationState = GroupChatGenerationState.Impersonating())
                    maybeAutoSummarize(sessionId, templates)
                }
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
                    val display = mRegexProcessor.applyDisplay(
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
        val generation = uiState.conversationState.generationState
        if (generation !is GroupChatGenerationState.Generating &&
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
        if (mGenerationJob?.isCompleted == false) return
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
        if (mGenerationJob?.isCompleted == false) return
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
        if (mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
        // 最少成员限制与数据库写入故障分别提示，取消不得被转换为业务失败。
        try {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.removeMember(uiState.sessionId, intent.characterId)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IllegalArgumentException) {
            AppViewEvent.PopupToastMessageByResId(R.string.group_chat_select_two_characters)
                .tryEmit()
            return
        } catch (_: SQLiteException) {
            AppViewEvent.PopupToastMessageByResId(R.string.story_save_failed_short).tryEmit()
            return
        }
        refreshState(
            page = uiState.page,
            preserveSettingsDraft = uiState.page == GroupChatPage.Settings,
        )
    }

    /**
     * 调整群聊成员在列表中的顺序位置。
     *
     * @param intent 包含角色 ID 和相对位移 offset 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.MoveMember::class)
    private suspend fun onMoveMember(intent: GroupChatUiIntent.MoveMember) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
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
        if (mGenerationJob?.isCompleted == false) return
        val message = uiState.conversationState.messages
            .firstOrNull { it.id == intent.messageId } ?: return
        // 异步从数据库读取未经 Display 正则修改的原始文本
        val rawContent = withContext(Dispatchers.IO) {
            mGroupChatRepository.getMessageById(intent.messageId)
                ?.takeIf { message -> message.sessionId == uiState.sessionId }
                ?.content
        } ?: return
        mImageCoordinator.startEditing(message.imageUuids)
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
        if (mGenerationJob?.isCompleted == false) {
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
        if (mImageCoordinator.state.loadState.isBusy) return
        try {
            val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
            val messageId = uiState.conversationState.editingMessageId ?: return
            if (mImageCoordinator.state.loadState.isBusy || (uiState.conversationState.editingMessageDraft.isBlank() && mImageCoordinator.state.editing.isEmpty())) return
            val data = mMessageDisplayContext ?: return
            val message = mGroupChatRepository.getMessageById(messageId)
                ?.takeIf { it.sessionId == uiState.sessionId } ?: return
            mImageCoordinator.submit(editing = true) { finalInputs ->
                // 新增附件在提交前处理，保留项直接沿用原来的仓库文件。
                val content = withContext(Dispatchers.IO) {
                    applySourceRegex(
                        data,
                        uiState.conversationState.editingMessageDraft.trim(),
                        message
                    )
                        .let { edited ->
                            mMessageEditPolicy.applyEditedContent(
                                message.content,
                                edited
                            )
                        }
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
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val failure = error.toGenerationFailurePresentation(
                context = mContext, fallbackMessageResId = R.string.image_error_invalid,
            )
            failure?.let { AppViewEvent.PopupToastMessage(it.message).tryEmit() }
        }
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
        if (mGenerationJob?.isCompleted == false) return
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
        if (mGenerationJob?.isCompleted == false) return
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
     * 删除从该消息开始的所有后续消息，并由该消息的原发言角色重新生成一条回复。
     *
     * @param intent 包含待重生成消息 ID 的意图
     */
    @UiIntentObserver(GroupChatUiIntent.RegenerateMessage::class)
    private suspend fun onRegenerateMessage(intent: GroupChatUiIntent.RegenerateMessage) {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (mGenerationJob?.isCompleted == false) return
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
        // 从数据库中截断删除从该消息开始的所有后续历史记录
        withContext(Dispatchers.IO) {
            mGroupChatRepository.deleteMessagesFrom(message.id)
        }
        // 切换 UI 为生成中状态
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
        )
    }

    /** 从设置页重新生成末尾的角色回复，保留之后可能新增的用户消息。 */
    @UiIntentObserver(GroupChatUiIntent.RegenerateLast::class)
    private suspend fun onRegenerateLast() {
        val state = getOrNull<GroupChatUiState.Normal>() ?: return
        if (state.page != GroupChatPage.Settings || mGenerationJob?.isCompleted == false) return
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
        if (mGenerationJob?.isCompleted == false) return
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
        if (uiState.dialogState.isBlocking() || mGenerationJob?.isCompleted == false) return
        uiState.copy(dialogState = GroupChatDialogState.DeleteSessionConfirm(uiState.title)).setup()
    }

    /**
     * 确认删除当前群聊会话，从数据库删除并关闭退出当前页面。
     */
    @UiIntentObserver(GroupChatUiIntent.ConfirmDeleteSession::class)
    private suspend fun onConfirmDeleteSession() {
        val uiState = getOrNull<GroupChatUiState.Normal>() ?: return
        if (uiState.dialogState !is GroupChatDialogState.DeleteSessionConfirm) return
        if (mGenerationJob?.isCompleted == false) return
        uiState.copy(dialogState = GroupChatDialogState.Deleting).setup()
        withContext(Dispatchers.IO) {
            mGroupChatRepository.deleteSession(uiState.sessionId)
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
        if (shouldResetFailure) {
            mReplyRetryContext = null
        }
        val nextGenerationState = if (shouldResetFailure
            && uiState.conversationState.generationState is GroupChatGenerationState.Failed
        ) {
            GroupChatGenerationState.Idle
        } else {
            uiState.conversationState.generationState
        }
        uiState.copy(
            dialogState = GroupChatDialogState.None,
            conversationState = uiState.conversationState.copy(
                generationState = nextGenerationState,
            ),
        ).setup()
    }

    /**
     * 启动一轮或自动多轮的群聊多角色生成循环。
     *
     * 调度架构：
     * - 批次标识（batchId）：本次触发选出的多位角色共享同一个生成批次 ID。
     * - 顺序生成：按选定顺序依次调用 [generateSpeakerReply] 生成回复。
     * - 自动模式循环（AutoMode Loop）：
     *   - 单轮结束后，若开启了 `autoModeEnabled` 且激活策略非手动（Manual），则延迟 [AUTO_MODE_DELAY_MS]（500ms）；
     *   - 从数据库重新加载最新群聊快照，依据上一轮的最后消息重新计算下一轮发言者列表，实现连续交谈；
     *   - 直至无发言者被激活或用户手动停止。
     * - 自动总结监测：普通生成结束后触发 [maybeAutoSummarize]；续写保留原有单次生成行为。
     *
     * @param sessionId 会话 ID
     * @param speakers 本轮被选中的发言成员列表
     * @param generationMode 生成模式（Normal, Regenerate, Continue 等）
     * @param replacingReply 设置页重生成的目标，仅对这一条回复提交替换。
     * @param triggerUserMessageId 仅本批次保护的已提交用户消息，无新输入时为空
     */
    private fun launchGeneration(
        sessionId: Long,
        speakers: List<GroupChatMemberData>,
        generationMode: GroupChatGenerationMode = GroupChatGenerationMode.Normal,
        triggerUserMessageId: Long? = null,
        initialPersona: UserPersona? = null,
        replacingReply: GroupChatMessage? = null,
        isPartialReplacement: Boolean = false,
    ) {
        clearReplyRetry()
        mGenerationJob = viewModelScope.launch {
            runCatching {
                var completedTemplates: PromptTemplateSnapshot? = null
                var batchPersona = initialPersona ?: mPersonas.resolve(
                    mGroupChatRepository.getSessionById(sessionId)
                        ?: error("Group chat does not exist")
                )
                var pendingSpeakers = speakers
                var nextGenerationMode = generationMode
                var batchTriggerMessageId = triggerUserMessageId
                var batchReplacingReply = replacingReply
                var batchIsPartialReplacement = isPartialReplacement
                // 循环处理待发言角色列表（支持单批次及 AutoMode 自动追加的多轮批次）
                while (pendingSpeakers.isNotEmpty()) {
                    completedTemplates = generateReplyBatch(
                        batch = ReplyRetryContext(
                            sessionId = sessionId,
                            speakers = pendingSpeakers,
                            persona = batchPersona,
                            generationMode = nextGenerationMode,
                            triggerUserMessageId = batchTriggerMessageId,
                            replacingReply = batchReplacingReply,
                            isPartialReplacement = batchIsPartialReplacement,
                        ),
                    )
                    // 用户触发批次已完成，AutoMode 下一轮恢复普通历史窗口、新建模式和生成模式。
                    batchTriggerMessageId = null
                    batchReplacingReply = null
                    batchIsPartialReplacement = false
                    nextGenerationMode = GroupChatGenerationMode.Normal
                    // 加载最新群聊快照
                    val nextData = withContext(Dispatchers.IO) {
                        mGroupChatRepository.getSpeakerSelectionData(sessionId)
                    } ?: break
                    // 自动模式下重新选出下一轮发言角色（设置页显式重生成不延续 AutoMode，流式残缺重试保留）
                    pendingSpeakers = if (
                        (replacingReply == null || isPartialReplacement)
                        && generationMode != GroupChatGenerationMode.Continue
                        && nextData.session.autoModeEnabled
                        && nextData.session.activationStrategy !=
                        GroupChatSession.ActivationStrategy.Manual
                    ) {
                        delay(AUTO_MODE_DELAY_MS.milliseconds)
                        batchPersona = mPersonas.resolve(nextData.session)
                        mSpeakerSelector.select(
                            session = nextData.session,
                            members = nextData.members,
                            history = nextData.toSpeakerHistory(),
                            activationText = nextData.latestNonSystemContent,
                            isUserInput = false,
                            manualCharacterId = null,
                        )
                    } else {
                        emptyList()
                    }
                }
                // 续写仅追加一条回复，保持原入口不自动总结的语义。
                if (generationMode != GroupChatGenerationMode.Continue) maybeAutoSummarize(
                    sessionId,
                    completedTemplates
                )
                // 恢复 UI 为空闲状态
                refreshState(generationState = GroupChatGenerationState.Idle)
            }.onFailure { throwable ->
                // 异常处理：收尾当前流式消息，若已落库半截正文则绑定到首位角色以便原位覆盖重试。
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

    /**
     * 顺序执行发言批次，并在每位成员完成后推进恢复快照。
     * @param batch 本批成员、生成模式和仍需保留的原文。
     * @return 本批共用的预设快照。
     */
    private suspend fun generateReplyBatch(batch: ReplyRetryContext): PromptTemplateSnapshot {
        val templates = mPromptPresets.getActiveSnapshot()
        val batchId = UUID.randomUUID().toString()
        var mode = batch.generationMode
        mReplyRetryContext = batch
        preflightImageSpeakers(batch.sessionId, batch.speakers, batch.triggerUserMessageId)

        // 候选摘要暂存在批次协调器内，逐成员按实际历史验证预算，最后一位通过后再落库。
        val preReplySummary = PreReplySummaryCoordinator<GeneratedGroupSummaryCandidate>(
            mHasFixedBoundary = batch.triggerUserMessageId != null,
        )

        // 特殊模式与原位覆盖目标只属于当前队列首位角色，推进后续角色时必须清空。
        batch.speakers.forEachIndexed { index, speaker ->
            currentCoroutineContext().ensureActive()
            val activeReplacingReply = if (index == 0) batch.replacingReply else null
            val activeMode = mode
            val isLastSpeaker = index == batch.speakers.lastIndex
            generateSpeakerReply(
                persona = batch.persona,
                templates = templates,
                sessionId = batch.sessionId,
                speaker = speaker,
                batchId = batchId,
                current = index + 1,
                total = batch.speakers.size,
                generationMode = activeMode,
                triggerUserMessageId = batch.triggerUserMessageId,
                replacingReply = activeReplacingReply,
                resolvePreReplySummary = { build ->
                    preReplySummary.resolve(
                        summaryEnabled = { AppModel.autoSummaryEnabled && AppModel.summaryByContextEnabled },
                        eligibleForSummary = { prepared ->
                            if (activeReplacingReply != null) return@resolve false
                            // 原请求超预算时没有构建快照，仍须检查会话是否暂停自动摘要。
                            val session = prepared?.data?.session ?: withContext(Dispatchers.IO) {
                                mGroupChatRepository.getSessionById(batch.sessionId)
                            }
                            session?.autoSummaryPaused == false
                        },
                        shouldTrigger = { prepared ->
                            prepared.result.inspection.reachesSummaryContextThreshold(
                                AppModel.summaryTriggerContextPercent,
                            )
                        },
                        isLastSpeaker = isLastSpeaker,
                        hasCandidates = {
                            withContext(Dispatchers.IO) {
                                mGroupChatRepository.hasPreReplySummaryCandidates(
                                    sessionId = batch.sessionId,
                                    protectedMessageId = batch.triggerUserMessageId,
                                )
                            }
                        },
                        generate = {
                            generatePreReplySummary(
                                sessionId = batch.sessionId,
                                templates = templates,
                                protectedMessageId = batch.triggerUserMessageId,
                            )
                        },
                        build = { candidate ->
                            val prepared = build(candidate?.toSummaryVersion())
                            // 各成员可能使用不同模型，候选摘要须通过当前成员的图片能力检查。
                            if (candidate != null && prepared.result.request.messages.any { it.images.isNotEmpty() }) {
                                mImageCapabilities.requireImages(prepared.provider.toConfig())
                            }
                            prepared
                        },
                        commit = { candidate -> commitPreReplySummary(batch.sessionId, candidate) },
                    )
                },
            )
            mode = GroupChatGenerationMode.Normal
            mReplyRetryContext =
                batch.speakers.drop(index + 1).takeIf { items -> items.isNotEmpty() }
                    ?.let { items ->
                        batch.copy(
                            speakers = items,
                            generationMode = mode,
                            replacingReply = null,
                            isPartialReplacement = false,
                        )
                    }
        }
        // 必须在 AutoMode 选取下一批之前解除保护，不能等整个 Job 结束。
        clearReplyRetry()
        return templates
    }

    /** 用户触发图片受保护，预检所有角色；普通历史由各角色裁剪后的请求执行能力检查。 */
    private suspend fun preflightImageSpeakers(
        sessionId: Long,
        speakers: List<GroupChatMemberData>,
        triggerUserMessageId: Long?,
    ) {
        val triggerId = triggerUserMessageId ?: return
        val message = mGroupChatRepository.getMessageById(triggerId)
        if (message?.sessionId != sessionId) throw ImageRequestException(ImageRequestFailure.Missing)
        val attachments = mGroupChatRepository.getMessagesWithImages(listOf(triggerId))
        if (attachments.none { it.images.isNotEmpty() }) return
        for (speaker in speakers) {
            val provider = mProviderSelectionResolver.requireCharacterProvider(speaker.character)
            mImageCapabilities.requireImages(provider.toConfig())
        }
    }

    /**
     * 为群聊中指定的单个成员生成回复。
     *
     * 处理时序与安全策略：
     * - 组装上下文：读取群聊聚合数据，加载该角色关联的世界书上下文；
     * - 构建 Prompt：调用 [GroupChatPromptBuilder] 组装多角色 Prompt 请求与预算分配；
     * - 占位与流式生成：在数据库创建占位记录，根据流式开关分发调用模型；
     * - 冒名发言清洗：使用 [GroupChatOutputSanitizer.sanitize] 清洗可能出现的其他成员冒名对话，并应用 `trimOtherSpeakers` 截断；
     * - Source 正则与持久化：执行 AI 正则并提交最终文本，同时原子更新世界书时序快照。
     *
     * @param sessionId 会话 ID
     * @param speaker 当前轮到的发言角色
     * @param batchId 当前生成批次 ID
     * @param current 当前为本批次第几个发言者（1-indexed）
     * @param total 本批次总发言人数
     * @param generationMode 生成模式
     * @param replacingReply 要原位替换的回复，普通发言或续写时为空。
     * @param triggerUserMessageId 本批次触发消息，用于有限历史查询
     * @param resolvePreReplySummary 批次内共用的候选摘要生成、实际历史预算校验与收尾提交操作。
     */
    private suspend fun generateSpeakerReply(
        persona: UserPersona,
        sessionId: Long,
        speaker: GroupChatMemberData,
        batchId: String,
        current: Int,
        total: Int,
        generationMode: GroupChatGenerationMode = GroupChatGenerationMode.Normal,
        triggerUserMessageId: Long? = null,
        templates: PromptTemplateSnapshot,
        replacingReply: GroupChatMessage?,
        resolvePreReplySummary: suspend (
            build: suspend (SummaryVersion?) -> PreparedGroupRequest
        ) -> PreparedGroupRequest,
    ) {
        val prepared = prepareSpeakerReply(
            sessionId = sessionId,
            speaker = speaker,
            templates = templates,
            generationMode = generationMode,
            persona = persona,
            triggerUserMessageId = triggerUserMessageId,
            replacingReply = replacingReply,
            resolvePreReplySummary = resolvePreReplySummary,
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
        // 分发执行流式或非流式大模型调用
        val streaming = AppModel.streamEnabled
        collectGroupResponse(sessionId, prepared, streaming) { content ->
            mStreamingContent = content
            if (streaming) updateStreamingState(content)
        }
        // 清洗模型可能冒充其他成员发言的内容并应用截断策略
        val sanitizedPart = mOutputSanitizer.sanitize(
            content = mStreamingContent,
            currentSpeakerName = speaker.character.name,
            otherSpeakerNames = data.members
                .map { it.character.name }
                .filterNot { it == speaker.character.name },
            trimOtherSpeakers = data.session.trimOtherSpeakers,
        )
        // 执行持久化前的 Source 阶段正则
        val regexedPart = mRegexProcessor.applyAiResponse(
            input = sanitizedPart,
            scripts = mStreamingRegexScripts,
            macros = mStreamingRegexMacros,
        )
        mStreamingContent = regexedPart
        mStreamingRegexApplied = true
        // 持久化最终内容并更新世界书激活快照
        val persisted = persistOrDeleteStreamingMessage(completed = true) != null
        if (persisted && regexedPart.isNotBlank()) {
            withContext(Dispatchers.IO) {
                mGroupChatRepository.updateWorldInfoState(
                    sessionId = sessionId,
                    stateJson = prepared.result.worldInfoStateJson,
                )
            }
        }
        // 刷新 UI
        refreshState(
            generationState = GroupChatGenerationState.Generating(
                speakerName = speaker.character.name,
                current = current,
                total = total,
            ),
        )
    }

    /**
     * 按当前发言者的真实历史构建请求，并协同批次内的回复前摘要校验与延迟提交。
     * @param sessionId 群聊会话 ID。
     * @param speaker 当前发言成员及其角色配置。
     * @param templates 本批固定的预设。
     * @param generationMode 本条消息的生成模式。
     * @param persona 本批固定的用户身份。
     * @param triggerUserMessageId 本批成员都需要保留的触发消息。
     * @param replacingReply 原位重生成或重试的目标，摘要不得改变其回放历史。
     * @param resolvePreReplySummary 批次内共用的候选摘要生成、实际历史预算校验与收尾提交操作。
     * @return 使用本轮模型与最终生效记忆构建的请求。
     */
    private suspend fun prepareSpeakerReply(
        sessionId: Long,
        speaker: GroupChatMemberData,
        templates: PromptTemplateSnapshot,
        generationMode: GroupChatGenerationMode,
        persona: UserPersona,
        triggerUserMessageId: Long?,
        replacingReply: GroupChatMessage?,
        resolvePreReplySummary: suspend (
            build: suspend (SummaryVersion?) -> PreparedGroupRequest
        ) -> PreparedGroupRequest,
    ): PreparedGroupRequest {
        // 先固定当前成员的模型，候选试算和原请求回退共用同一份模型配置。
        val provider = withContext(Dispatchers.IO) {
            mProviderSelectionResolver.requireCharacterProvider(speaker.character)
        }
        return resolvePreReplySummary { summaryOverride ->
            prepareGroupRequest(
                sessionId = sessionId,
                templates = templates,
                generationMode = generationMode,
                persona = persona,
                triggerUserMessageId = triggerUserMessageId,
                replacingReply = replacingReply,
                providerOverride = provider,
                summaryOverride = summaryOverride,
            ) { speaker }
        }
    }

    /**
     * 在同一份历史和预设上构建群聊请求，角色回复及用户代写共用预算、世界书和图片处理。
     * @param contextMember 选取提供角色卡及模型配置的成员，和最终消息作者相互独立。
     * @param userWritingDraft 仅输入框模式携带未发送原文。
     * @param providerOverride 摘要后重建请求时沿用的回复模型快照。
     * @param summaryOverride 回复前校验候选摘要时使用的临时记忆与覆盖边界。
     */
    private suspend fun prepareGroupRequest(
        sessionId: Long,
        templates: PromptTemplateSnapshot,
        generationMode: GroupChatGenerationMode,
        persona: UserPersona? = null,
        triggerUserMessageId: Long? = null,
        replacingReply: GroupChatMessage? = null,
        userWritingDraft: String? = null,
        providerOverride: LLMProvider? = null,
        summaryOverride: SummaryVersion? = null,
        contextMember: (List<GroupChatMemberData>) -> GroupChatMemberData,
    ): PreparedGroupRequest = withContext(Dispatchers.IO) {
        // 普通接话和续写依赖末条原始图文，即使没有新的触发消息。
        val isReplyWithoutNewMessage = generationMode == GroupChatGenerationMode.Normal &&
            triggerUserMessageId == null
        val needsLatestMessage = generationMode == GroupChatGenerationMode.Continue ||
            isReplyWithoutNewMessage
        // 加载群聊快照、模型提供商与世界书上下文
        val promptData = mGroupChatRepository.getGroupChatPromptData(
            batchPersona = persona,
            replacingReply = replacingReply,
            sessionId = sessionId,
            maxHistoryMessages = AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
            protectedUserMessageId = triggerUserMessageId,
            keepLatestMessage = needsLatestMessage,
            summaryOverride = summaryOverride,
        ) ?: error("Group chat no longer exists")
        val data = promptData.data
        val speaker = contextMember(data.members)
        val provider = providerOverride ?: mProviderSelectionResolver.requireCharacterProvider(
            speaker.character
        )
        val lorebookContext = loadLorebookContext(data, speaker)
        val scripts = mRegexRepository.activeScripts(data.members.map { it.character })
        val imageReferences = mImageRuntime.prepareCandidates(promptData.messageImages)
        // 构建多角色群聊 Prompt 请求
        val buildResult = withContext(Dispatchers.Default) {
            mPromptBuilder.buildWithMetadata(
                preferences = templates,
                context = GroupChatPromptContext(
                    persona = data.persona,
                    session = data.session,
                    members = data.members,
                    speaker = speaker.character,
                    messages = data.messages,
                    messageImages = imageReferences.references,
                    unavailableImages = imageReferences.unavailable,
                    protectedUserMessageId = triggerUserMessageId,
                    totalMessageCount = promptData.totalMessageCount,
                    summary = data.summary?.content.orEmpty(),
                    candidateLorebookEntries = lorebookContext.entries,
                    candidateLorebooks = lorebookContext.lorebooks,
                    recursiveScanningLorebookIds = lorebookContext.recursiveLorebookIds,
                    provider = provider,
                    generationMode = generationMode,
                    regexScripts = scripts,
                    userWritingDraft = userWritingDraft,
                    isReplayingTurn = replacingReply != null ||
                        generationMode == GroupChatGenerationMode.Regenerate,
                ),
            )
        }
        PreparedGroupRequest(
            data,
            provider,
            scripts,
            buildResult,
            macros = data.macroContext(speaker.character).forCharacter()
        )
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
        val displayContent = mRegexProcessor.applyDisplay(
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
     * @param completed 是否已成功接收并清洗完整正文。
     *
     * @return 成功持久化后落库的消息快照；未保存或清理空占位时返回空。
     */
    private suspend fun persistOrDeleteStreamingMessage(completed: Boolean = false): GroupChatMessage? {
        val messageId = mStreamingMessageId ?: return null
        // 确保已执行 Source 阶段正则
        applyStreamingAiRegex()
        val content = mStreamingContent
        val original = mStreamingOriginalReply
        // 只有完整且仍匹配原目标的重生成结果才能覆盖历史，普通回复保留已有的部分输出。
        val persistedMessage = withContext(Dispatchers.IO) {
            when {
                original != null -> if (completed && mGroupChatRepository.replaceLatestReply(
                        original,
                        content,
                    )
                ) {
                    mGroupChatRepository.getMessageById(original.id)
                } else {
                    null
                }

                content.isBlank() -> {
                    mGroupChatRepository.deleteMessage(messageId)
                    null
                }

                else -> {
                    mGroupChatRepository.updateMessageContent(messageId, content)
                    mGroupChatRepository.getMessageById(messageId)
                }
            }
        }
        // 重置流式状态字段
        mStreamingOriginalReply = null
        mStreamingMessageId = null
        mStreamingContent = ""
        mStreamingRegexScripts = emptyList()
        mStreamingRegexMacros = emptyMap()
        mStreamingRegexApplied = false
        check(original == null || !completed || persistedMessage != null) {
            "Could not replace the latest group reply"
        }
        return persistedMessage
    }

    /**
     * 检查是否达到群聊自动总结的触发条件，并在满足时执行自动总结。
     *
     * @param sessionId 会话 ID
     */
    private suspend fun maybeAutoSummarize(sessionId: Long, templates: PromptTemplateSnapshot?) {
        if (!AppModel.autoSummaryEnabled || AppModel.summaryByContextEnabled) return
        val shouldSummarize = withContext(Dispatchers.IO) {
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
    ): Boolean {
        try {
            // 仅手动触发时复用设置页草稿编辑状态，先在内存中生成候选摘要。
            val summaryEditor = mSummaryEditor.takeIf { manual }
            val candidate = generateSummaryCandidate(
                sessionId = sessionId,
                manual = manual,
                templates = templates,
                beforeReply = false,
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
                AppViewEvent.PopupToastMessageByResId(R.string.summary_updated).tryEmit()
            } else {
                saveAutoSummary(sessionId = sessionId, candidate = candidate)
            }
            // 成功完成后清除遗留的预算不足提示条。
            setSummaryBudgetNotice(messageResId = null)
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
     * 生成群聊回复前自动摘要的候选结果，但不提前落库，留待本批成员预算校验后再决定是否提交。
     *
     * @param sessionId 群聊会话 ID。
     * @param templates 本批固定的预设快照。
     * @param protectedMessageId 本批仍需保留的用户触发消息 ID。
     * @return 生成成功且完整时返回候选摘要；失败或无可摘要消息时返回 null。
     */
    private suspend fun generatePreReplySummary(
        sessionId: Long,
        templates: PromptTemplateSnapshot,
        protectedMessageId: Long?,
    ): GeneratedGroupSummaryCandidate? {
        return try {
            // 在内存中生成回复前候选摘要，失败时按回复前规则展示提示并继续使用原请求。
            generateSummaryCandidate(
                sessionId = sessionId,
                manual = false,
                templates = templates,
                beforeReply = true,
                protectedMessageId = protectedMessageId,
                summaryEditor = null,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            presentSummaryFailure(
                sessionId = sessionId,
                error = error,
                manual = false,
                beforeReply = true,
            )
            null
        }
    }

    /**
     * 将通过本批成员预算校验的群聊候选摘要写入数据库并清除旧预算提示。
     *
     * @param sessionId 群聊会话 ID。
     * @param candidate 已通过本批预算校验的候选摘要。
     * @return 成功落库返回 true；快照冲突或写入失败时提示并返回 false。
     */
    private suspend fun commitPreReplySummary(
        sessionId: Long,
        candidate: GeneratedGroupSummaryCandidate,
    ): Boolean {
        return try {
            // 提交前检查取消状态，再进入不可取消的持久化区段并清理预算提示条。
            currentCoroutineContext().ensureActive()
            saveAutoSummary(sessionId = sessionId, candidate = candidate)
            setSummaryBudgetNotice(messageResId = null)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            presentSummaryFailure(
                sessionId = sessionId,
                error = error,
                manual = false,
                beforeReply = true,
            )
            false
        }
    }

    /**
     * 在内存中生成一条群聊候选摘要，保留覆盖边界与乐观校验快照。
     *
     * @param sessionId 群聊会话 ID。
     * @param manual 是否由用户手动触发。
     * @param templates 固定的预设快照；为空时读取当前激活预设。
     * @param beforeReply 是否由回复前的输入预算占比触发。
     * @param protectedMessageId 此批次仍需保留的用户消息 ID。
     * @param summaryEditor 手动摘要对应的草稿编辑状态；自动摘要为空。
     * @return 成功生成的候选摘要；前置条件不满足或无候选消息时返回 null。
     */
    private suspend fun generateSummaryCandidate(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot?,
        beforeReply: Boolean,
        protectedMessageId: Long?,
        summaryEditor: SummaryEditorState?,
    ): GeneratedGroupSummaryCandidate? {
        val settings = if (manual) {
            val current = getOrNull<GroupChatUiState.Normal>() ?: return null
            if (current.page != GroupChatPage.Settings) return null
            current.settingsState
        } else null
        val draft = summaryEditor?.toGenerationContext()
        // 同一请求固定摘要模式；Raw 读取最早增量，Classic 读取近期上下文。
        val summaryMode = SummaryMode.fromPersistedValue(AppModel.summaryMode)
        val provider = withContext(Dispatchers.IO) {
            mProviderSelectionResolver.requireSummaryProvider()
        }
        val promptTemplates = templates ?: mPromptPresets.getActiveSnapshot()
        // 按当前输出预算选择候选窗口并调用模型生成群聊摘要正文
        val (prepared, summaryContent) = mSummaryBudgetRetry.run(
            initialBudget = provider.maxTokens,
            contextTokens = provider.contextTokens,
            onPrompt = if (beforeReply) null else { value ->
                showSummaryBudgetPrompt(proposed = value, manual = manual)
            },
        ) { budget ->
            val attemptProvider = provider.copy(maxTokens = budget)
            val prepared = prepareGroupSummaryForBudget(
                sessionId = sessionId,
                manual = manual,
                templates = promptTemplates,
                summaryMode = summaryMode,
                provider = attemptProvider,
                settings = settings,
                draft = draft,
                protectedMessageId = protectedMessageId,
            ) ?: return@run null
            currentCoroutineContext().ensureActive()
            prepared to generateSummaryContent(sessionId, attemptProvider, prepared.request)
        } ?: return null
        return GeneratedGroupSummaryCandidate(
            prepared = prepared,
            content = summaryContent,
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
        withContext(NonCancellable + Dispatchers.IO) {
            // 自动摘要仍即时持久化，不创建设置页的内存版本。
            mGroupChatRepository.saveSummary(
                sessionId = sessionId,
                content = candidate.content,
                coveredMessageId = candidate.prepared.coveredMessageId,
                summaryIdToUpdate = candidate.prepared.summaryIdToUpdate,
                expectedSnapshot = candidate.prepared.inputSnapshot,
            )
        }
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
            when (error) {
                is SummaryOutputBudgetTooHighException ->
                    setSummaryBudgetNotice(R.string.summary_output_budget_too_high_title)

                is SummaryOutputTruncatedException ->
                    setSummaryBudgetNotice(R.string.summary_token_limit_title)

                else -> if (!imageFailure) {
                    AppViewEvent.PopupToastMessageByResId(R.string.summary_failed).tryEmit()
                }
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
     * 按本次输出预算读取候选消息，并重建所有中间批次与实际覆盖边界。
     * @param sessionId 当前群聊会话 ID。
     * @param manual 是否由用户主动触发。
     * @param templates 本轮固定的预设快照。
     * @param summaryMode 本轮固定的历史选择策略。
     * @param provider 本次尝试的摘要模型配置。
     * @param settings 手动操作捕获的表单草稿。
     * @param draft 手动操作使用的当前草稿和历史版本。
     * @param protectedMessageId 本批成员仍需保留的触发用户消息 ID。
     * @return 本次预算下可发送的请求，无候选时返回 null。
     */
    private suspend fun prepareGroupSummaryForBudget(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot,
        summaryMode: SummaryMode,
        provider: LLMProvider,
        settings: GroupChatSettingsState?,
        draft: SummaryDraftContext?,
        protectedMessageId: Long?,
    ): PreparedGroupSummaryRequest? {
        // Raw 按预算逐步扩窗，Classic 直接读取受历史条数设置约束的近期窗口。
        val maximumCandidates = summaryCandidateMessageLimit(
            maxContextTokens = provider.contextTokens,
            responseTokens = provider.maxTokens,
            configuredMaxMessages = if (summaryMode == SummaryMode.Raw) {
                AppModel.summaryMaxMessagesPerRequest
            } else AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
        )
        val initialWindowSize =
            if (summaryMode == SummaryMode.Classic) maximumCandidates else minOf(
                a = INITIAL_SUMMARY_CANDIDATE_WINDOW_SIZE,
                b = maximumCandidates,
            )
        val initialData = withContext(Dispatchers.IO) {
            mGroupChatRepository.getGroupChatSummaryData(
                sessionId = sessionId,
                maxCandidateMessages = initialWindowSize,
                mode = summaryMode,
                manual = manual,
                draft = draft,
                protectedMessageId = protectedMessageId,
                editSession = { settings?.applyToSession(it) ?: it },
            )
        } ?: return null
        // 空窗或缺少 Classic 所需的角色时不发送请求，收尾统一关闭摘要弹窗。
        if (initialData.data.messages.isEmpty()) {
            if (manual) AppViewEvent.PopupToastMessageByResId(R.string.no_unsummarized_messages)
                .tryEmit()
            return null
        }
        if (summaryMode == SummaryMode.Classic && initialData.data.members.isEmpty()) {
            if (manual) AppViewEvent.PopupToastMessageByResId(R.string.summary_failed).tryEmit()
            return null
        }
        // 格式化与 Token 统计在后台线程按需扩展，主线程只负责状态调度
        return prepareGroupSummaryRequest(
            templates = templates,
            sessionId = sessionId,
            provider = provider,
            initialData = initialData,
            initialWindowSize = initialWindowSize,
            maximumCandidates = maximumCandidates,
            mode = summaryMode,
            manual = manual,
            settings = settings,
            draft = draft,
        )
    }

    /**
     * 生成一批完整群聊摘要，任何批次截断时都中止本轮重做。
     * @param sessionId 请求归属的群聊会话。
     * @param provider 本轮固定的摘要模型。
     * @param request 已按单次预算选择的摘要请求。
     * @return 完整正文，输出额度不足时中止当前尝试。
     */
    private suspend fun generateSummaryContent(
        sessionId: Long,
        provider: LLMProvider,
        request: LLMGenerationRequest,
    ): String {
        val response = withContext(Dispatchers.IO) {
            mLLMRepository.generateWithProvider(
                provider = provider,
                request = request,
                routingSessionKey = "group-chat:$sessionId",
            )
        }
        // 中间批次也必须完整，避免后续摘要继承被截断的记忆。
        response.requireCompleteSummaryOutput()
        val content = response.content.summarySafeContent()
        check(content.isNotBlank()) { "Empty summary content" }
        currentCoroutineContext().ensureActive()
        return content
    }

    /**
     * 按需扩展群聊候选窗口，重做时通过分批生成恢复到原覆盖位置。
     *
     * 仅当当前窗口全部符合预算且数据库仍有候选消息时继续扩大；最终请求的消息顺序、
     * 最新消息排除规则和摘要覆盖边界与完整历史构建保持一致。
     * 重做超出单次预算时只暂存中间记忆，末批完成后才发布完整草稿。
     * @param sessionId 群聊会话 ID。
     * @param provider 摘要专用模型。
     * @param initialData 初次读取的会话和摘要窗口。
     * @param initialWindowSize 初次读取的候选上限。
     * @param maximumCandidates Raw 的最大候选上限。
     * @param templates 本轮预设快照。
     * @param mode 本轮固定的摘要历史策略。
     * @param manual 是否允许覆盖末条消息或重做当前摘要。
     * @param settings 手动操作捕获的表单草稿，自动摘要为空。
     * @param draft 手动操作捕获的摘要草稿，在本轮内固定。
     * @return 可提交的摘要请求，没有稳定候选时返回 null。
     */
    private suspend fun prepareGroupSummaryRequest(
        sessionId: Long,
        provider: LLMProvider,
        initialData: GroupChatSummaryGenerationData,
        initialWindowSize: Int,
        maximumCandidates: Int,
        templates: PromptTemplateSnapshot,
        mode: SummaryMode,
        manual: Boolean,
        settings: GroupChatSettingsState?,
        draft: SummaryDraftContext?,
    ): PreparedGroupSummaryRequest? {
        if (mode == SummaryMode.Classic) {
            return buildClassicGroupSummaryRequest(
                sessionId = sessionId,
                provider = provider,
                generationData = initialData,
                windowSize = initialWindowSize,
                templates = templates,
                manual = manual,
                settings = settings,
                draft = draft,
            )
        }
        var generationData = initialData
        var generationDraft = draft
        val replayBoundary = initialData.summaryToUpdate?.coveredMessageId
        val intermediateVersions = mutableListOf<SummaryDraftVersion>()
        // 完整重做可以跨多次请求，各次仍受原有条数和 Token 预算约束。
        while (true) {
            val prepared = buildRawGroupSummaryRequest(
                sessionId = sessionId,
                provider = provider,
                initialData = generationData,
                initialWindowSize = initialWindowSize,
                maximumCandidates = maximumCandidates,
                templates = templates,
                manual = manual,
                settings = settings,
                draft = generationDraft,
            ) ?: return null
            if (replayBoundary == null || prepared.coveredMessageId == replayBoundary) {
                return prepared.copy(
                    summaryIdToUpdate = initialData.summaryToUpdate?.id,
                    intermediateVersions = intermediateVersions.toList(),
                )
            }
            // 取消或失败时丢弃中间批次，原草稿和持久化摘要继续生效。
            val content = generateSummaryContent(
                sessionId = sessionId,
                provider = provider,
                request = prepared.request,
            )
            val currentDraft = checkNotNull(generationDraft)
            generationDraft = currentDraft.copy(
                current = currentDraft.current.copy(
                    summary = SummaryVersion(
                        content = content,
                        coveredMessageId = prepared.coveredMessageId
                    ),
                    inputSnapshot = prepared.inputSnapshot,
                    sources = prepared.sourceSummaries,
                ),
                throughMessageId = replayBoundary,
            )
            intermediateVersions.add(generationDraft.current)
            generationData = withContext(Dispatchers.IO) {
                mGroupChatRepository.getGroupChatSummaryData(
                    sessionId = sessionId,
                    maxCandidateMessages = initialWindowSize,
                    manual = manual,
                    draft = generationDraft,
                    protectedMessageId = initialData.protectedMessageId,
                    editSession = { settings?.applyToSession(it) ?: it },
                )
            } ?: return null
        }
    }

    /**
     * 按需扩展群聊 Raw 窗口，选择单次预算内可覆盖的连续前缀。
     * @param sessionId 群聊会话 ID。
     * @param provider 本轮摘要模型。
     * @param initialData 从本批记忆边界读取的会话及候选消息。
     * @param initialWindowSize 初始候选上限。
     * @param maximumCandidates 本批最多可以探测的消息数。
     * @param templates 本轮预设快照。
     * @param manual 是否允许覆盖末条原文。
     * @param settings 手动操作捕获的设置表单。
     * @param draft 本批继承的记忆及生成依赖。
     * @return 已完成预算选择的请求，没有可摘要消息时返回 null。
     */
    private suspend fun buildRawGroupSummaryRequest(
        sessionId: Long,
        provider: LLMProvider,
        initialData: GroupChatSummaryGenerationData,
        initialWindowSize: Int,
        maximumCandidates: Int,
        templates: PromptTemplateSnapshot,
        manual: Boolean,
        settings: GroupChatSettingsState?,
        draft: SummaryDraftContext?,
    ): PreparedGroupSummaryRequest? {
        var windowSize = initialWindowSize
        var generationData = initialData
        while (true) {
            currentCoroutineContext().ensureActive()
            val data = generationData.data
            val inputSnapshot =
                mGroupChatRepository.getSummaryInputSnapshot(sessionId, data.messages.map { it.id })
            require(
                mGroupChatRepository.getGroupChatSummaryData(
                    sessionId = sessionId,
                    maxCandidateMessages = windowSize,
                    manual = manual,
                    draft = draft,
                    protectedMessageId = initialData.protectedMessageId,
                    editSession = { settings?.applyToSession(it) ?: it },
                ) == generationData
            ) {
                "Summary input changed, retry"
            }
            val summaryImages = mImageRuntime.prepareCandidates(inputSnapshot.messages)
            // 群聊历史格式化和 BPE 统计不得阻塞 Compose 所在的主线程
            val built = withContext(Dispatchers.Default) {
                mSummaryPromptBuilder.buildWithSelection(
                    userName = data.persona.name,
                    templates = templates,
                    session = data.session,
                    memberNames = data.members.map { member -> member.character.name },
                    existingSummary = data.summary?.content.orEmpty(),
                    messages = data.messages,
                    messageImages = summaryImages.references,
                    unavailableImages = summaryImages.unavailable,
                    provider = provider,
                    includeLastMessage = true,
                )
            }
            val shouldExpand = built.selectedMessages.size == data.messages.size
                && generationData.hasMoreCandidateMessages
                && windowSize < maximumCandidates
            if (!shouldExpand) {
                val coveredMessageId = built.selectedMessages.lastOrNull()?.id ?: return null
                return PreparedGroupSummaryRequest(
                    request = built.request,
                    coveredMessageId = coveredMessageId,
                    summaryIdToUpdate = initialData.summaryToUpdate?.id,
                    inputSnapshot = inputSnapshot.withDependency(generationData.draftBase?.inputSnapshot),
                    sourceSummaries = generationData.draftBase?.sources.orEmpty(),
                )
            }
            // 扩展仍从同一摘要边界读取，探测过程不会改变持久化覆盖位置
            windowSize = nextSummaryCandidateWindowSize(windowSize, maximumCandidates)
            val expandedData = withContext(Dispatchers.IO) {
                mGroupChatRepository.getGroupChatSummaryData(
                    sessionId = sessionId,
                    maxCandidateMessages = windowSize,
                    manual = manual,
                    draft = draft,
                    protectedMessageId = initialData.protectedMessageId,
                    editSession = { settings?.applyToSession(it) ?: it },
                )
            } ?: return null
            check(
                expandedData.summaryToUpdate == generationData.summaryToUpdate
                    && expandedData.data.copy(messages = data.messages) == data
                    && expandedData.data.messages.take(data.messages.size) == data.messages
            ) { "Summary input changed, retry" }
            generationData = expandedData
        }
    }

    /**
     * 用近期群聊上下文构建 Classic 摘要，手动摘要可覆盖末条原文。
     *
     * - 手动摘要覆盖末条原文；自动摘要保留末条或受保护触发消息供后续发言使用。
     * - 手动和自动摘要都要求覆盖边界实际进入请求。
     * @param sessionId 群聊会话 ID。
     * @param provider 摘要模型。
     * @param generationData 已读取的会话、成员、摘要与近期消息。
     * @param windowSize 近期消息查询上限。
     * @param templates 本轮预设快照。
     * @param manual 是否允许覆盖末条消息或重做当前摘要。
     * @param settings 手动操作捕获的表单草稿。
     * @param draft 与初次读取相同的摘要草稿。
     * @return 可以提交的摘要请求；无法覆盖目标消息或缺少成员时返回 null。
     */
    private suspend fun buildClassicGroupSummaryRequest(
        sessionId: Long,
        provider: LLMProvider,
        generationData: GroupChatSummaryGenerationData,
        windowSize: Int,
        templates: PromptTemplateSnapshot,
        manual: Boolean,
        settings: GroupChatSettingsState?,
        draft: SummaryDraftContext?,
    ): PreparedGroupSummaryRequest? {
        val data = generationData.data
        // 有触发消息时，数据层已排除受保护范围；其余自动摘要在此保留末条原文。
        val candidates = if (!manual && generationData.protectedMessageId == null) {
            data.messages.dropLast(1)
        } else {
            data.messages
        }
        val boundary = candidates.lastOrNull()?.id ?: return null
        // 将末条原文留给续写时，仍沿用裁剪前的角色卡、宏和绑定世界书。
        val contextSpeakerId = data.messages.lastOrNull()?.speakerCharacterId
        val speaker = data.members.firstOrNull { member ->
            member.character.id == contextSpeakerId
        } ?: data.members.firstOrNull() ?: return null
        // 校验原始快照；旧摘要或输入消息变更时拒绝提交失效结果。
        val snapshot =
            mGroupChatRepository.getSummaryInputSnapshot(sessionId, candidates.map { it.id })
        require(
            mGroupChatRepository.getGroupChatSummaryData(
                sessionId = sessionId,
                maxCandidateMessages = windowSize,
                mode = SummaryMode.Classic,
                manual = manual,
                draft = draft,
                protectedMessageId = generationData.protectedMessageId,
                editSession = { settings?.applyToSession(it) ?: it },
            ) == generationData
        ) { "Summary input changed, retry" }
        val historyLimit = AppModel.maxPromptHistoryMessages.takeIf { it > 0 } ?: candidates.size
        val messages = candidates.takeLast(historyLimit)
        val lorebookContext = loadLorebookContext(data, speaker)
        val images = mImageRuntime.prepareCandidates(snapshot.messages.takeLast(historyLimit))
        val scripts = mRegexRepository.activeScripts(data.members.map { it.character })
        val totalMessageCount = mGroupChatRepository.getMessageCount(sessionId)
        // 普通构建器统一处理多角色背景和最终预算，不创建角色回复或推进世界书状态。
        val built = withContext(Dispatchers.Default) {
            mPromptBuilder.buildWithMetadata(
                preferences = templates,
                context = GroupChatPromptContext(
                    persona = data.persona,
                    session = data.session,
                    members = data.members,
                    speaker = speaker.character,
                    messages = messages,
                    provider = provider,
                    totalMessageCount = totalMessageCount,
                    summary = data.summary?.content.orEmpty(),
                    candidateLorebookEntries = lorebookContext.entries,
                    candidateLorebooks = lorebookContext.lorebooks,
                    recursiveScanningLorebookIds = lorebookContext.recursiveLorebookIds,
                    regexScripts = scripts,
                    messageImages = images.references,
                    unavailableImages = images.unavailable,
                    summaryInstruction = classicSummaryInstruction(
                        templates.groupSummarizePrompt,
                        AppModel.summaryWordsLimit
                    ),
                ),
            )
        }
        // 正则或预算可能移除边界消息，提交摘要后该条原文将退出普通回复的历史窗口。
        val coversBoundary = built.inspection.items.any { item ->
            item.sources.any { source ->
                source.kind == PromptSourceKind.ChatHistory && source.referenceId == boundary
            }
        }
        if (!coversBoundary) {
            if (manual) AppViewEvent.PopupToastMessageByResId(R.string.summary_failed).tryEmit()
            return null
        }
        return PreparedGroupSummaryRequest(
            request = built.request,
            coveredMessageId = boundary,
            summaryIdToUpdate = generationData.summaryToUpdate?.id,
            inputSnapshot = snapshot.withDependency(generationData.draftBase?.inputSnapshot),
            sourceSummaries = generationData.draftBase?.sources.orEmpty(),
        )
    }

    /**
     * 聚合群聊本轮生成所需的世界书上下文。
     *
     * 规则策略：
     * - 提取当前群聊会话中手动勾选启用的条目 ID；
     * - 依据角色卡模式（Join 合并卡模式提取所有未静音角色的世界书，Single 模式仅提取当前发言者的世界书）；
     * - 收集所有相关世界书及其条目，并计算支持递归扫描的世界书 ID 集合。
     *
     * @param data 群聊聚合数据快照
     * @param speaker 当前发言角色
     * @return 组装完成的世界书上下文 [GroupLorebookContext]
     */
    private suspend fun loadLorebookContext(
        data: GroupChatData,
        speaker: GroupChatMemberData,
    ): GroupLorebookContext {
        // 提取会话勾选的条目 ID
        val selectedEntryIds = mGroupChatRepository
            .getSessionLorebookEntryIds(data.session)
            .toSet()
        // 根据角色卡模式确定参与世界书匹配的成员集合
        val cardMembers = data.session.cardMembers(data.members, speaker.character)
        val characterLorebookIds = cardMembers
            .map { it.character.characterLorebookId }
            .filter { it > 0L }
            .toSet()
        // 批量读取全部世界书及条目，再过滤当前会话需要的资源。
        val lorebooksWithEntries = mLorebookRepository.getAllLorebooksWithEntries()
        val lorebooks = lorebooksWithEntries.map { it.lorebook }
        val allEntries = lorebooksWithEntries.flatMap { it.entries }
        val entries = allEntries.filter { entry ->
            entry.id in selectedEntryIds || entry.lorebookId in characterLorebookIds
        }
        val activeLorebookIds = entries.map { it.lorebookId }.toSet()
        val activeLorebooks = lorebooks
            .filter { it.id in activeLorebookIds }
            .associateBy { it.id }
        // 组装返回上下文
        return GroupLorebookContext(
            entries = entries,
            lorebooks = activeLorebooks,
            recursiveLorebookIds = activeLorebooks.values
                .filter { it.recursiveScanning }
                .map { it.id }
                .toSet(),
        )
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
        next.copy(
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
        val lorebooksWithEntries = mLorebookRepository.getAllLorebooksWithEntries()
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
                        constant = entry.constant,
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
                ),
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
     * @return 转换并正则渲染后的 [GroupChatMessageItem] 列表
     */
    private suspend fun GroupChatData.toMessageItems(
        messageImages: List<MessageWithImages>,
        newerMessageCount: Int = 0,
    ): List<GroupChatMessageItem> {
        val scripts = mRegexRepository.activeScripts(members.map { it.character })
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
        // 角色改名或离群后仍使用发言时署名，与请求中的历史保持一致。
        val macroContext = macroContext()
        return messages.mapIndexed { index, message ->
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
            scripts = mRegexRepository.activeScripts(data.members.map { it.character }),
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

        /** 自动群聊模式下，两轮生成之间的短暂缓冲延时（毫秒）。 */
        const val AUTO_MODE_DELAY_MS = 500L

        /** 群聊页面首次和后续向前加载的单页消息数量。 */
        const val MESSAGE_PAGE_SIZE = 50

        /** 头像缓存最多持有约八兆字节的像素数据。 */
        const val AVATAR_CACHE_SIZE_BYTES = 8 * 1024 * 1024
    }
}
