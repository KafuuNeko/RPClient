package me.kafuuneko.rpclient.libs.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.media.ImageCaptionCoordinator
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.summary.INITIAL_SUMMARY_CANDIDATE_WINDOW_SIZE
import me.kafuuneko.rpclient.libs.prompt.summary.PreReplySummaryCoordinator
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetNotices
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetRetry
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPreparationIssue
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPromptBuildResult
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPromptBuilder
import me.kafuuneko.rpclient.libs.prompt.summary.attemptPreReplySummary
import me.kafuuneko.rpclient.libs.prompt.summary.classicSummaryInstruction
import me.kafuuneko.rpclient.libs.prompt.summary.nextSummaryCandidateWindowSize
import me.kafuuneko.rpclient.libs.prompt.summary.reachesSummaryContextThreshold
import me.kafuuneko.rpclient.libs.prompt.summary.requireCompleteSummaryOutput
import me.kafuuneko.rpclient.libs.prompt.summary.summaryCandidateMessageLimit
import me.kafuuneko.rpclient.libs.prompt.summary.summarySafeContent
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftContext
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftVersion
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.model.withDependency
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatPromptHistoryContext
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatSummaryGenerationContext
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.vector.VectorRecallTurn

/**
 * 构建单聊 Raw 与 Classic 摘要。
 * - 手动摘要、普通回复与 Agent 共用预算计算、输入快照和输出完整性校验。
 * - 将摘要候选交给调用方决定何时发布草稿或持久化。
 */
class ChatSummaryGenerator(
    private val mChatRepository: ChatRepository,
    private val mCharacterRepository: CharacterRepository,
    private val mPersonas: UserPersonaRepository,
    private val mProviderSelectionResolver: LLMProviderSelectionResolver,
    private val mLLMRepository: LLMRepository,
    private val mCaptions: ImageCaptionCoordinator,
    private val mSummaryPromptBuilder: SummaryPromptBuilder,
    private val mReplyPreparer: ChatReplyPreparer,
    private val mImageCapabilities: ImageInputCapabilityResolver,
    private val mPromptPresets: PromptPresetRepository,
) {
    internal val budgetNotices = SummaryBudgetNotices()

    /**
     * 为新角色回复和续写准备请求。候选摘要通过同一请求准备器的预算及图片校验后才提交。
     * @param sessionId 当前单聊 ID。
     * @param generationMode 原始回复模式。
     * @param excludedMessageId 重放或原位替换的目标。
     * @param templates 本轮固定的预设。
     * @param persona 已随用户发送操作捕获的有效身份。
     * @param maySummarize 当前入口是否允许修改持久化摘要。
     * @param redisplayDismissedNotice 普通聊天允许重显已关闭的同类提示，后台 Agent 默认保持静默。
     * @param onCommitted 通知仍在等待结果的页面刷新摘要。
     * @param onFailure 通知页面预算或图片失败。应用作用域只持久化必要的暂停状态。
     * @return 最终用于此次回复的请求。
     */
    internal suspend fun prepareReply(
        sessionId: Long,
        generationMode: PromptGenerationMode,
        excludedMessageId: Long? = null,
        templates: PromptTemplateSnapshot? = null,
        persona: UserPersona? = null,
        newUserMessageId: Long? = null,
        maySummarize: Boolean = true,
        redisplayDismissedNotice: Boolean = false,
        onCommitted: suspend () -> Unit = {},
        onFailure: (suspend (Exception) -> Unit)? = null,
    ): BuiltGenerationRequest {
        val keepLatest = generationMode == PromptGenerationMode.Normal ||
            generationMode == PromptGenerationMode.Continue
        if (!keepLatest || excludedMessageId != null || !maySummarize ||
            !AppModel.autoSummaryEnabled || !AppModel.summaryByContextEnabled
        ) {
            return withContext(Dispatchers.IO) {
                mReplyPreparer.prepare(
                    newUserMessageId = newUserMessageId,
                    sessionId = sessionId,
                    generationMode = generationMode,
                    excludedMessageId = excludedMessageId,
                    templates = templates,
                    personaOverride = persona,
                    keepLatestMessage = keepLatest,
                    vectorTurn = VectorRecallTurn(),
                )
            }
        }
        // 固定本轮与试算共用的预设、人设和模型，原位回放继续使用已保存的历史边界。
        val promptTemplates = templates ?: mPromptPresets.getActiveSnapshot()
        val data = withContext(Dispatchers.IO) {
            mReplyPreparer.loadGenerationData(sessionId = sessionId, personaOverride = persona)
        }
        val reportFailure: suspend (Exception) -> Unit = { error ->
            budgetNotices.report(sessionId, error, redisplayDismissed = redisplayDismissedNotice)
            if (onFailure != null) {
                onFailure(error)
            } else if (classifyGenerationFailure(error) is GenerationFailure.Image) {
                mChatRepository.updateAutoSummaryPaused(id = sessionId, paused = true)
            }
        }
        // 即使原请求超预算，也可以使用保持末条原文的候选摘要重建。
        val vectorTurn = VectorRecallTurn()
        return PreReplySummaryCoordinator<GeneratedSummaryCandidate>(mHasFixedBoundary = true).resolve(
            summaryEnabled = { AppModel.autoSummaryEnabled && AppModel.summaryByContextEnabled },
            eligibleForSummary = {
                mChatRepository.getSessionById(sessionId)?.autoSummaryPaused == false
            },
            shouldTrigger = {
                it.inspection.reachesSummaryContextThreshold(AppModel.summaryTriggerContextPercent)
            },
            isLastSpeaker = true,
            hasCandidates = { mChatRepository.getUnsummarizedMessageCount(sessionId) > 1 },
            generate = {
                attemptPreReplySummary(reportFailure) {
                    generate(
                        sessionId = sessionId,
                        manual = false,
                        templates = promptTemplates,
                        persona = data.persona,
                        beforeReply = true,
                    )
                }
            },
            build = { candidate ->
                withContext(Dispatchers.IO) {
                    val request = mReplyPreparer.prepare(
                        newUserMessageId = newUserMessageId,
                        sessionId = sessionId,
                        generationMode = generationMode,
                        templates = promptTemplates,
                        keepLatestMessage = true,
                        summaryOverride = candidate?.toSummaryVersion(),
                        vectorTurn = vectorTurn,
                        generationData = data,
                    )
                    // 摘要释放的预算可能让原来被裁剪的图片重新进入请求。
                    if (candidate != null && request.request.messages.any { it.images.isNotEmpty() }) {
                        mImageCapabilities.requireImages(request.provider.toConfig())
                    }
                    request
                }
            },
            commit = { candidate ->
                attemptPreReplySummary(reportFailure) {
                    currentCoroutineContext().ensureActive()
                    commit(sessionId, candidate)
                }?.let {
                    onCommitted()
                    true
                } ?: false
            },
        )
    }

    /**
     * 使用生成时捕获的输入与摘要基线提交候选。
     * @param sessionId 当前单聊 ID。
     * @param candidate 已通过调用方校验的摘要。
     */
    internal suspend fun commit(sessionId: Long, candidate: GeneratedSummaryCandidate) {
        withContext(NonCancellable + Dispatchers.IO) {
            mChatRepository.saveSummary(
                sessionId = sessionId,
                content = candidate.content,
                coveredMessageId = candidate.prepared.coveredMessageId,
                summaryIdToUpdate = candidate.prepared.summaryIdToUpdate,
                expectedSnapshot = candidate.prepared.inputSnapshot,
            )
            // 保存成功后同步清除关闭状态，避免离页取消导致下次预算问题仍被隐藏。
            budgetNotices.clear(sessionId)
        }
    }

    /**
     * 生成尚未落库的单聊摘要，记录覆盖边界和并发提交时需复核的输入。
     * @param sessionId 当前单聊 ID。
     * @param manual 是否由设置页触发。
     * @param templates 本轮已固定的预设。
     * @param persona 本轮已固定的有效身份，省略时从会话解析。
     * @param beforeReply 是否按回复前的上下文用量触发。
     * @param draft 手动生成使用的草稿。
     * @param editSession 对会话应用未保存的设置。
     * @param budgetRetry 输出预算重试状态。
     * @param onBudgetIncrease 展示手动确认；省略时仅使用已配置预算。
     * @param onUnavailable 报告无可用历史或无法覆盖目标边界。
     * @return 完整候选摘要，或无可摘要内容时的空值。
     */
    internal suspend fun generate(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot,
        persona: UserPersona? = null,
        beforeReply: Boolean = false,
        draft: SummaryDraftContext? = null,
        editSession: (ChatSession) -> ChatSession = { it },
        budgetRetry: SummaryBudgetRetry = SummaryBudgetRetry(),
        onBudgetIncrease: ((Int?) -> Unit)? = null,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)? = null,
    ): GeneratedSummaryCandidate? {
        val summaryMode = SummaryMode.fromPersistedValue(AppModel.summaryMode)
        // 异步组装不会随候选窗口变化的会话、角色和模型配置
        val data = withContext(Dispatchers.IO) {
            val persisted = mChatRepository.getSessionById(sessionId) ?: return@withContext null
            val session = editSession(persisted)
            val character = mCharacterRepository.getCharacterById(session.characterId)
                ?: return@withContext null
            val provider = mProviderSelectionResolver.requireSummaryProvider()
            ChatGenerationData(
                persona = persona ?: mPersonas.resolve(session),
                session = session,
                character = character,
                provider = provider,
            )
        } ?: return null
        // 按条数触发才复核条数，回复前的摘要已按输入预算检查。
        if (!manual && !beforeReply) {
            val unsummarizedCount = withContext(Dispatchers.IO) {
                mChatRepository.getUnsummarizedMessageCount(sessionId)
            }
            if (unsummarizedCount < AppModel.summaryTriggerMessageCount) return null
        }
        // 按当前输出预算选择候选窗口并调用模型生成摘要正文
        val (prepared, summaryContent) = budgetRetry.run(
            initialBudget = data.provider.maxTokens,
            contextTokens = data.provider.contextTokens,
            onPrompt = onBudgetIncrease,
        ) { budget ->
            val attemptProvider = data.provider.copy(maxTokens = budget)
            val prepared = prepareSummaryForBudget(
                sessionId = sessionId,
                manual = manual,
                templates = templates,
                summaryMode = summaryMode,
                data = data.copy(provider = attemptProvider),
                draft = draft,
                onUnavailable = onUnavailable,
            ) ?: return@run null
            currentCoroutineContext().ensureActive()
            prepared to generateSummaryContent(sessionId, attemptProvider, prepared.request)
        } ?: return null

        return GeneratedSummaryCandidate(
            prepared = prepared,
            content = summaryContent,
        )
    }

    /**
     * 按本次输出预算读取候选消息，并重建所有中间批次与实际覆盖边界。
     * @param sessionId 当前会话 ID。
     * @param manual 是否由用户主动触发。
     * @param templates 本轮固定的预设快照。
     * @param summaryMode 本轮固定的历史选择策略。
     * @param data 会话、角色和本次尝试的摘要模型配置。
     * @param draft 手动操作使用的当前草稿和历史版本。
     * @return 本次预算下可发送的请求，无候选时返回 null。
     */
    private suspend fun prepareSummaryForBudget(
        sessionId: Long,
        manual: Boolean,
        templates: PromptTemplateSnapshot,
        summaryMode: SummaryMode,
        data: ChatGenerationData,
        draft: SummaryDraftContext?,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)?,
    ): PreparedSummaryRequest? {
        // Raw 按预算逐步扩窗，Classic 直接读取受历史条数设置约束的近期窗口。
        val maximumCandidates = summaryCandidateMessageLimit(
            maxContextTokens = data.provider.contextTokens,
            responseTokens = data.provider.maxTokens,
            configuredMaxMessages = if (summaryMode == SummaryMode.Raw) {
                AppModel.summaryMaxMessagesPerRequest
            } else AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
        )
        val initialWindowSize =
            if (summaryMode == SummaryMode.Classic) maximumCandidates else minOf(
                a = INITIAL_SUMMARY_CANDIDATE_WINDOW_SIZE,
                b = maximumCandidates,
            )
        val initialContext = withContext(Dispatchers.IO) {
            mChatRepository.getSummaryGenerationContext(
                sessionId = sessionId,
                manual = manual,
                maxCandidateMessages = initialWindowSize,
                mode = summaryMode,
                draft = draft,
            )
        }
        if (initialContext.messages.isEmpty()) {
            if (manual) onUnavailable?.invoke(SummaryPreparationIssue.NoMessages)
            return null
        }

        // 在后台计算线程按需扩展候选窗口并构建最终摘要请求
        return prepareSummaryRequest(
            templates = templates,
            sessionId = sessionId,
            manual = manual,
            data = data,
            initialContext = initialContext,
            initialWindowSize = initialWindowSize,
            maximumCandidates = maximumCandidates,
            mode = summaryMode,
            draft = draft,
            onUnavailable = onUnavailable,
        )
    }

    /**
     * 生成一批完整摘要正文，任何批次截断时都中止本轮重做。
     * @param sessionId 请求归属的单聊会话。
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
                routingSessionKey = "chat:$sessionId",
            )
        }
        // 中间批次与最终批次使用相同的完整性校验，截断内容不能成为下一批的记忆。
        response.requireCompleteSummaryOutput()
        val content = response.content.summarySafeContent()
        check(content.isNotBlank()) { "Empty summary content" }
        currentCoroutineContext().ensureActive()
        return content
    }

    /**
     * 按需扩展候选窗口，重做时通过分批生成恢复到原覆盖位置。
     *
     * 只有当前窗口全部进入预算且数据库仍有更早候选时才扩大窗口；一旦 Token 预算截断，
     * 返回连续前缀。重做范围超出单次预算时，先用临时记忆处理前缀，直到末批覆盖原末尾。
     * @param sessionId 单聊会话 ID。
     * @param manual 是否允许覆盖末条消息或重做当前摘要。
     * @param data 固定的会话、角色和模型配置。
     * @param initialContext 初次读取的摘要窗口。
     * @param initialWindowSize 初次读取窗口的条数上限。
     * @param maximumCandidates Raw 可以扩展到的最终上限。
     * @param templates 本轮预设快照。
     * @param mode 本轮固定的历史选择策略。
     * @param draft 手动操作使用的当前草稿和历史版本；自动摘要为空。
     * @return 可提交的摘要请求，没有稳定候选时返回 null。
     */
    private suspend fun prepareSummaryRequest(
        sessionId: Long,
        manual: Boolean,
        data: ChatGenerationData,
        initialContext: ChatSummaryGenerationContext,
        initialWindowSize: Int,
        maximumCandidates: Int,
        templates: PromptTemplateSnapshot,
        mode: SummaryMode,
        draft: SummaryDraftContext?,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)?,
    ): PreparedSummaryRequest? {
        if (mode == SummaryMode.Classic) {
            return buildClassicSummaryRequest(
                sessionId = sessionId,
                data = data,
                context = initialContext,
                windowSize = initialWindowSize,
                templates = templates,
                manual = manual,
                draft = draft,
                onUnavailable = onUnavailable,
            )
        }
        var context = initialContext
        var generationDraft = draft
        val replayBoundary = initialContext.summaryToUpdate?.coveredMessageId
        val intermediateVersions = mutableListOf<SummaryDraftVersion>()
        // 重做沿用原覆盖末尾，只有完成全部批次才把最终请求交回调用方。
        while (true) {
            val prepared = buildRawSummaryRequest(
                sessionId = sessionId,
                manual = manual,
                data = data,
                initialContext = context,
                initialWindowSize = initialWindowSize,
                maximumCandidates = maximumCandidates,
                templates = templates,
                draft = generationDraft,
            ) ?: return null
            if (replayBoundary == null || prepared.coveredMessageId == replayBoundary) {
                return prepared.copy(
                    summaryIdToUpdate = initialContext.summaryToUpdate?.id,
                    intermediateVersions = intermediateVersions.toList(),
                )
            }
            // 中间批次只作为本次请求的记忆，完整重做成功前不发布草稿或写库。
            val content = generateSummaryContent(
                sessionId = sessionId,
                provider = data.provider,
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
            context = withContext(Dispatchers.IO) {
                mChatRepository.getSummaryGenerationContext(
                    sessionId = sessionId,
                    manual = manual,
                    maxCandidateMessages = initialWindowSize,
                    draft = generationDraft,
                )
            }
        }
    }

    /**
     * 按需扩展 Raw 候选窗口，选择单次预算内可覆盖的连续前缀。
     * @param sessionId 单聊会话 ID。
     * @param manual 是否允许覆盖末条原文。
     * @param data 本轮固定的会话、角色及模型。
     * @param initialContext 从本批记忆边界读取的候选消息。
     * @param initialWindowSize 初始候选上限。
     * @param maximumCandidates 本批最多可以探测的消息数。
     * @param templates 本轮预设快照。
     * @param draft 本批继承的记忆及生成依赖。
     * @return 已完成预算选择的请求，没有可摘要消息时返回 null。
     */
    private suspend fun buildRawSummaryRequest(
        sessionId: Long,
        manual: Boolean,
        data: ChatGenerationData,
        initialContext: ChatSummaryGenerationContext,
        initialWindowSize: Int,
        maximumCandidates: Int,
        templates: PromptTemplateSnapshot,
        draft: SummaryDraftContext?,
    ): PreparedSummaryRequest? {
        var windowSize = initialWindowSize
        var context = initialContext
        while (true) {
            currentCoroutineContext().ensureActive()
            val inputSnapshot =
                mChatRepository.getSummaryInputSnapshot(sessionId, context.messages.map { it.id })
            require(
                mChatRepository.getSummaryGenerationContext(
                    sessionId = sessionId,
                    manual = manual,
                    maxCandidateMessages = windowSize,
                    draft = draft,
                ) == context
            ) {
                "Summary input changed, retry"
            }
            // 扩窗只试算，确认连续前缀后才允许为选中的图片请求描述。
            fun shouldExpand(result: SummaryPromptBuildResult) =
                result.selectedMessages.size == context.messages.size
                    && context.hasMoreCandidateMessages && windowSize < maximumCandidates

            val prepared = mCaptions.prepare(
                messages = inputSnapshot.messages,
                provider = data.provider,
                templates = templates,
                preferOldest = true,
                selected = { result: SummaryPromptBuildResult ->
                    if (shouldExpand(result)) emptySet() else result.selectedMessages.mapTo(
                        mutableSetOf()
                    ) { it.id }
                },
            ) { summaryImages ->
                // 格式化与 BPE Token 统计属于 CPU 密集任务，不能占用 UI 主线程
                withContext(Dispatchers.Default) {
                    mSummaryPromptBuilder.buildWithSelection(
                        templates = templates,
                        userName = data.persona.name,
                        userDescription = data.persona.description,
                        character = data.character,
                        session = data.session,
                        existingSummary = context.existingSummary,
                        messages = context.messages,
                        imageCaptions = summaryImages.captions,
                        messageImages = summaryImages.references,
                        unavailableImages = summaryImages.unavailable,
                        provider = data.provider,
                        includeLastMessage = true,
                    )
                }
            }
            val built = prepared.result
            if (!shouldExpand(built)) {
                val coveredMessageId = built.selectedMessages.lastOrNull()?.id ?: return null
                return PreparedSummaryRequest(
                    request = built.request,
                    coveredMessageId = coveredMessageId,
                    summaryIdToUpdate = initialContext.summaryToUpdate?.id,
                    inputSnapshot = inputSnapshot.copy(messages = prepared.messages)
                        .withDependency(context.draftBase?.inputSnapshot),
                    sourceSummaries = context.draftBase?.sources.orEmpty(),
                )
            }
            // 下一窗口仍从同一摘要边界读取，最终结果不依赖中间探测请求
            windowSize = nextSummaryCandidateWindowSize(windowSize, maximumCandidates)
            val expandedContext = withContext(Dispatchers.IO) {
                mChatRepository.getSummaryGenerationContext(
                    sessionId = sessionId,
                    manual = manual,
                    maxCandidateMessages = windowSize,
                    draft = draft,
                )
            }
            check(
                expandedContext.summaryToUpdate == context.summaryToUpdate
                    && expandedContext.existingSummary == context.existingSummary
                    && expandedContext.messages.take(context.messages.size) == context.messages
            ) { "Summary input changed, retry" }
            context = expandedContext
        }
    }

    /**
     * 使用近期普通聊天上下文生成 Classic 摘要请求。
     *
     * - 手动摘要覆盖末条原文；自动摘要保留末条作为后续回复的直接上下文。
     * - 所有入口都要求覆盖边界进入实际请求。手动触发时会提示边界缺失。
     * - 乐观快照仍校验原始消息和旧摘要，网络失败或输入变更不会推进位置。
     * @param sessionId 单聊会话 ID。
     * @param data 会话、角色及摘要模型。
     * @param context 近期消息与已有摘要。
     * @param windowSize 查询使用的近期窗口大小。
     * @param templates 本轮预设快照。
     * @param manual 是否允许覆盖末条消息或重做当前摘要。
     * @param draft 手动操作使用的当前草稿和历史版本。
     * @return 可以提交的摘要请求；无法覆盖目标消息时返回 null。
     */
    private suspend fun buildClassicSummaryRequest(
        sessionId: Long,
        data: ChatGenerationData,
        context: ChatSummaryGenerationContext,
        windowSize: Int,
        templates: PromptTemplateSnapshot,
        manual: Boolean,
        draft: SummaryDraftContext?,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)?,
    ): PreparedSummaryRequest? {
        // 自动摘要保留末条原文，让普通 Prompt 的末条保护落在可覆盖的历史上。
        val candidates = if (manual) context.messages else context.messages.dropLast(1)
        val boundary = candidates.lastOrNull()?.id ?: return null
        // 读取原始图文快照后复核摘要基线，避免预算构建和写回使用不同版本。
        val snapshot = mChatRepository.getSummaryInputSnapshot(
            sessionId = sessionId,
            messageIds = candidates.map { it.id },
        )
        require(
            mChatRepository.getSummaryGenerationContext(
                sessionId = sessionId,
                manual = manual,
                maxCandidateMessages = windowSize,
                mode = SummaryMode.Classic,
                draft = draft,
            ) == context
        ) { "Summary input changed, retry" }
        val historyLimit =
            AppModel.maxPromptHistoryMessages.takeIf { it > 0 } ?: snapshot.messages.size
        val history = ChatPromptHistoryContext(
            summary = context.existingSummary,
            messages = snapshot.messages.takeLast(historyLimit),
            totalMessageCount = mChatRepository.getMessageCountBySessionId(sessionId),
        )
        // 复用聊天构建器的背景、Regex、图片和裁剪规则，末尾任务改为摘要。
        var updated = snapshot.messages
        val built = mReplyPreparer.prepare(
            onPreparedHistory = { prepared ->
                updated = snapshot.messages.dropLast(prepared.size) + prepared
            },
            sessionId = sessionId,
            templates = templates,
            historyOverride = history,
            generationData = data,
            summaryInstruction = classicSummaryInstruction(
                templates.summarizePrompt,
                AppModel.summaryWordsLimit
            ),
        )
        // 正则或预算可能移除边界消息，提交后该条原文将退出普通回复的历史窗口。
        val coversBoundary = built.inspection.items.any { item ->
            item.sources.any { source ->
                source.kind == PromptSourceKind.ChatHistory && source.referenceId == boundary
            }
        }
        if (!coversBoundary) {
            if (manual) onUnavailable?.invoke(SummaryPreparationIssue.MissingContext)
            return null
        }
        return PreparedSummaryRequest(
            request = built.request,
            coveredMessageId = boundary,
            summaryIdToUpdate = context.summaryToUpdate?.id,
            inputSnapshot = snapshot.copy(messages = updated)
                .withDependency(context.draftBase?.inputSnapshot),
            sourceSummaries = context.draftBase?.sources.orEmpty(),
        )
    }
}
