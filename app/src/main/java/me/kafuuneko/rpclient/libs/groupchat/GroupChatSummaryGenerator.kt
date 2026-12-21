package me.kafuuneko.rpclient.libs.groupchat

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
import me.kafuuneko.rpclient.libs.media.retainedHistoryIds
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.summary.INITIAL_SUMMARY_CANDIDATE_WINDOW_SIZE
import me.kafuuneko.rpclient.libs.prompt.summary.PreReplySummaryCoordinator
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetNotices
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryBudgetRetry
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPreparationIssue
import me.kafuuneko.rpclient.libs.prompt.summary.attemptPreReplySummary
import me.kafuuneko.rpclient.libs.prompt.summary.classicSummaryInstruction
import me.kafuuneko.rpclient.libs.prompt.summary.nextSummaryCandidateWindowSize
import me.kafuuneko.rpclient.libs.prompt.summary.reachesSummaryContextThreshold
import me.kafuuneko.rpclient.libs.prompt.summary.requireCompleteSummaryOutput
import me.kafuuneko.rpclient.libs.prompt.summary.summaryCandidateMessageLimit
import me.kafuuneko.rpclient.libs.prompt.summary.summarySafeContent
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftContext
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftVersion
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.model.withDependency
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatSummaryGenerationData
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.vector.VectorRecallTurn

/**
 * 构建群聊 Raw 与 Classic 摘要。
 * - 按同一份覆盖边界和图文快照校验普通批次与 Agent 批次的摘要。
 * - 手动摘要与自动摘要共用窗口选择及完整性校验。
 */
class GroupChatSummaryGenerator(
    private val mGroupChatRepository: GroupChatRepository,
    private val mProviderSelectionResolver: LLMProviderSelectionResolver,
    private val mLLMRepository: LLMRepository,
    private val mCaptions: ImageCaptionCoordinator,
    private val mRegexRepository: RegexScriptRepository,
    private val mSummaryPromptBuilder: GroupChatSummaryPromptBuilder,
    private val mPromptBuilder: GroupChatPromptBuilder,
    private val mReplyPreparer: GroupChatReplyPreparer,
    private val mImageCapabilities: ImageInputCapabilityResolver,
) {
    internal val budgetNotices = SummaryBudgetNotices()

    /**
     * 为当前队首成员构建请求，并在整批通过预算和图片校验后提交候选摘要。
     * @param batch 截至当前成员的剩余发言队列。
     * @param templates 本批固定的预设。
     * @param schedule 包含本批次已发布消息的调度快照。
     * @param summary 暂存本批候选摘要的协调器。
     * @param redisplayDismissedNotice 普通群聊允许重显已关闭的同类提示，后台 Agent 默认保持静默。
     * @param onFailure 通知页面预算或图片失败。应用作用域只持久化必要的暂停状态。
     * @return 使用最终生效记忆构建的当前发言请求。
     */
    internal suspend fun prepareReply(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        schedule: GroupChatReplySchedule,
        summary: PreReplySummaryCoordinator<GeneratedGroupSummaryCandidate>,
        redisplayDismissedNotice: Boolean = false,
        onFailure: (suspend (Exception) -> Unit)? = null,
    ): PreparedGroupRequest {
        // 当前角色的模型在原请求、试算与回退间固定，后续角色按他们自己的模型校验。
        val speaker = batch.speakers.first()
        val provider = withContext(Dispatchers.IO) {
            mProviderSelectionResolver.requireCharacterProvider(speaker.character)
        }
        val reportFailure: suspend (Exception) -> Unit = { error ->
            budgetNotices.report(
                batch.sessionId,
                error,
                redisplayDismissed = redisplayDismissedNotice
            )
            if (onFailure != null) {
                onFailure(error)
            } else if (classifyGenerationFailure(error) is GenerationFailure.Image) {
                mGroupChatRepository.updateAutoSummaryPaused(
                    sessionId = batch.sessionId,
                    paused = true
                )
            }
        }
        // 正常发言可用候选摘要重建；原位重试与重生成保留重放所需的历史。
        val vectorTurn = VectorRecallTurn()
        return summary.resolve(
            summaryEnabled = { AppModel.autoSummaryEnabled && AppModel.summaryByContextEnabled },
            eligibleForSummary = { prepared ->
                if (batch.replacingReply != null) return@resolve false
                val session =
                    prepared?.data?.session ?: mGroupChatRepository.getSessionById(batch.sessionId)
                session?.autoSummaryPaused == false
            },
            shouldTrigger = {
                it.result.inspection.reachesSummaryContextThreshold(AppModel.summaryTriggerContextPercent)
            },
            isLastSpeaker = batch.speakers.size == 1,
            hasCandidates = {
                mGroupChatRepository.hasPreReplySummaryCandidates(
                    sessionId = batch.sessionId,
                    protectedMessageId = batch.triggerUserMessageId,
                )
            },
            generate = {
                attemptPreReplySummary(reportFailure) {
                    generate(
                        sessionId = batch.sessionId,
                        manual = false,
                        templates = templates,
                        protectedMessageId = batch.triggerUserMessageId,
                    )
                }
            },
            build = { candidate ->
                val prepared = mReplyPreparer.prepare(
                    sessionId = batch.sessionId,
                    templates = templates,
                    generationMode = batch.generationMode,
                    persona = batch.persona,
                    triggerUserMessageId = batch.triggerUserMessageId,
                    replacingReply = batch.replacingReply,
                    publishedMessageIds = schedule.publishedMessageIds,
                    providerOverride = provider,
                    summaryOverride = candidate?.toSummaryVersion(),
                    vectorTurn = vectorTurn,
                ) { members ->
                    requireNotNull(members.firstOrNull { it.character.id == speaker.character.id }) {
                        "Group member removed"
                    }
                }
                if (candidate != null && prepared.result.request.messages.any { it.images.isNotEmpty() }) {
                    mImageCapabilities.requireImages(prepared.provider.toConfig())
                }
                prepared
            },
            commit = { candidate ->
                attemptPreReplySummary(reportFailure) {
                    currentCoroutineContext().ensureActive()
                    commit(batch.sessionId, candidate)
                } != null
            },
        )
    }

    /**
     * 使用生成时捕获的输入与摘要基线提交候选。
     * @param sessionId 当前群聊 ID。
     * @param candidate 已通过本批预算校验的摘要。
     */
    internal suspend fun commit(sessionId: Long, candidate: GeneratedGroupSummaryCandidate) {
        withContext(NonCancellable + Dispatchers.IO) {
            mGroupChatRepository.saveSummary(
                sessionId = sessionId,
                content = candidate.content,
                coveredMessageId = candidate.prepared.coveredMessageId,
                summaryIdToUpdate = candidate.prepared.summaryIdToUpdate,
                expectedSnapshot = candidate.prepared.inputSnapshot,
            )
            // 整批校验并保存后再清理，离页取消也不会遗留已解决的问题。
            budgetNotices.clear(sessionId)
        }
    }

    /**
     * 生成尚未落库的群聊摘要，保留本批成员仍需读取的触发消息。
     * @param sessionId 当前群聊 ID。
     * @param manual 是否由设置页触发。
     * @param templates 本轮已固定的预设。
     * @param protectedMessageId 本批仍需保留的用户输入。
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
        protectedMessageId: Long? = null,
        draft: SummaryDraftContext? = null,
        editSession: (GroupChatSession) -> GroupChatSession = { it },
        budgetRetry: SummaryBudgetRetry = SummaryBudgetRetry(),
        onBudgetIncrease: ((Int?) -> Unit)? = null,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)? = null,
    ): GeneratedGroupSummaryCandidate? {
        // 同一请求固定摘要模式；Raw 读取最早增量，Classic 读取近期上下文。
        val summaryMode = SummaryMode.fromPersistedValue(AppModel.summaryMode)
        val provider = withContext(Dispatchers.IO) {
            mProviderSelectionResolver.requireSummaryProvider()
        }
        // 按当前输出预算选择候选窗口并调用模型生成群聊摘要正文
        val (prepared, summaryContent) = budgetRetry.run(
            initialBudget = provider.maxTokens,
            contextTokens = provider.contextTokens,
            onPrompt = onBudgetIncrease,
        ) { budget ->
            val attemptProvider = provider.copy(maxTokens = budget)
            val prepared = prepareGroupSummaryForBudget(
                sessionId = sessionId,
                manual = manual,
                templates = templates,
                summaryMode = summaryMode,
                provider = attemptProvider,
                editSession = editSession,
                draft = draft,
                protectedMessageId = protectedMessageId,
                onUnavailable = onUnavailable,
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
     * 按本次输出预算读取候选消息，并重建所有中间批次与实际覆盖边界。
     * @param sessionId 当前群聊会话 ID。
     * @param manual 是否由用户主动触发。
     * @param templates 本轮固定的预设快照。
     * @param summaryMode 本轮固定的历史选择策略。
     * @param provider 本次尝试的摘要模型配置。
     * @param editSession 手动操作捕获的表单草稿。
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
        editSession: (GroupChatSession) -> GroupChatSession,
        draft: SummaryDraftContext?,
        protectedMessageId: Long?,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)?,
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
                editSession = editSession,
            )
        } ?: return null
        // 空窗或缺少 Classic 所需的角色时不发送请求，收尾统一关闭摘要弹窗。
        if (initialData.data.messages.isEmpty()) {
            if (manual) onUnavailable?.invoke(SummaryPreparationIssue.NoMessages)
            return null
        }
        if (summaryMode == SummaryMode.Classic && initialData.data.members.isEmpty()) {
            if (manual) onUnavailable?.invoke(SummaryPreparationIssue.MissingContext)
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
            editSession = editSession,
            draft = draft,
            onUnavailable = onUnavailable,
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
     * @param editSession 手动操作捕获的表单草稿，自动摘要为空。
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
        editSession: (GroupChatSession) -> GroupChatSession,
        draft: SummaryDraftContext?,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)?,
    ): PreparedGroupSummaryRequest? {
        if (mode == SummaryMode.Classic) {
            return buildClassicGroupSummaryRequest(
                sessionId = sessionId,
                provider = provider,
                generationData = initialData,
                windowSize = initialWindowSize,
                templates = templates,
                manual = manual,
                editSession = editSession,
                draft = draft,
                onUnavailable = onUnavailable,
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
                editSession = editSession,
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
                    editSession = editSession,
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
     * @param editSession 手动操作捕获的设置表单。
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
        editSession: (GroupChatSession) -> GroupChatSession,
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
                    editSession = editSession,
                ) == generationData
            ) {
                "Summary input changed, retry"
            }
            // 扩窗只试算，确认连续前缀后才允许为选中的图片请求描述。
            fun shouldExpand(result: GroupChatSummaryBuildResult) =
                result.selectedMessages.size == data.messages.size
                    && generationData.hasMoreCandidateMessages && windowSize < maximumCandidates

            val prepared = mCaptions.prepare(
                messages = inputSnapshot.messages,
                provider = provider,
                templates = templates,
                preferOldest = true,
                selected = { result: GroupChatSummaryBuildResult ->
                    if (shouldExpand(result)) emptySet() else result.selectedMessages.mapTo(
                        mutableSetOf()
                    ) { it.id }
                },
            ) { summaryImages ->
                // 群聊历史格式化和 BPE 统计不得阻塞 Compose 所在的主线程
                withContext(Dispatchers.Default) {
                    mSummaryPromptBuilder.buildWithSelection(
                        userName = data.persona.name,
                        templates = templates,
                        session = data.session,
                        memberNames = data.members.map { member -> member.character.name },
                        existingSummary = data.summary?.content.orEmpty(),
                        messages = data.messages,
                        imageCaptions = summaryImages.captions,
                        messageImages = summaryImages.references,
                        unavailableImages = summaryImages.unavailable,
                        provider = provider,
                        includeLastMessage = true,
                    )
                }
            }
            val built = prepared.result
            if (!shouldExpand(built)) {
                val coveredMessageId = built.selectedMessages.lastOrNull()?.id ?: return null
                return PreparedGroupSummaryRequest(
                    request = built.request,
                    coveredMessageId = coveredMessageId,
                    summaryIdToUpdate = initialData.summaryToUpdate?.id,
                    inputSnapshot = inputSnapshot.copy(messages = prepared.messages)
                        .withDependency(generationData.draftBase?.inputSnapshot),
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
                    editSession = editSession,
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
     * @param editSession 手动操作捕获的表单草稿。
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
        editSession: (GroupChatSession) -> GroupChatSession,
        draft: SummaryDraftContext?,
        onUnavailable: ((SummaryPreparationIssue) -> Unit)?,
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
                editSession = editSession,
            ) == generationData
        ) { "Summary input changed, retry" }
        val historyLimit = AppModel.maxPromptHistoryMessages.takeIf { it > 0 } ?: candidates.size
        val messages = candidates.takeLast(historyLimit)
        val lorebookContext = mReplyPreparer.loadLorebookContext(data, speaker)
        val scripts = mRegexRepository.activeScripts(data.members.map { it.character })
        val totalMessageCount = mGroupChatRepository.getMessageCount(sessionId)
        // 普通构建器统一处理多角色背景和最终预算，不创建角色回复或推进世界书状态。
        val prepared = mCaptions.prepare(
            messages = snapshot.messages.takeLast(historyLimit),
            provider = provider,
            templates = templates,
            selected = { result: GroupChatPromptBuildResult -> result.retainedDrafts.retainedHistoryIds() },
        ) { images ->
            withContext(Dispatchers.Default) {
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
                        imageCaptions = images.captions,
                        messageImages = images.references,
                        unavailableImages = images.unavailable,
                        summaryInstruction = classicSummaryInstruction(
                            templates.groupSummarizePrompt,
                            AppModel.summaryWordsLimit
                        ),
                    ),
                )
            }
        }
        val built = prepared.result
        val updated = snapshot.messages.dropLast(prepared.messages.size) + prepared.messages
        // 正则或预算可能移除边界消息，提交摘要后该条原文将退出普通回复的历史窗口。
        val coversBoundary = built.inspection.items.any { item ->
            item.sources.any { source ->
                source.kind == PromptSourceKind.ChatHistory && source.referenceId == boundary
            }
        }
        if (!coversBoundary) {
            if (manual) onUnavailable?.invoke(SummaryPreparationIssue.MissingContext)
            return null
        }
        return PreparedGroupSummaryRequest(
            request = built.request,
            coveredMessageId = boundary,
            summaryIdToUpdate = generationData.summaryToUpdate?.id,
            inputSnapshot = snapshot.copy(messages = updated)
                .withDependency(generationData.draftBase?.inputSnapshot),
            sourceSummaries = generationData.draftBase?.sources.orEmpty(),
        )
    }
}
