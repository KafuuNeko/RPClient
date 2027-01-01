package me.kafuuneko.rpclient.libs.agent.runtime

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyBatch
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyCompletion
import me.kafuuneko.rpclient.libs.groupchat.GeneratedGroupSummaryCandidate
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyPreparer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSummaryGenerator
import me.kafuuneko.rpclient.libs.prompt.summary.PreReplySummaryCoordinator
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyScheduler
import me.kafuuneko.rpclient.libs.llm.LLMProviderSelectionResolver
import me.kafuuneko.rpclient.libs.llm.ToolCallingCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.model.ToolCallingSetting
import me.kafuuneko.rpclient.libs.llm.model.UnsupportedToolCalling
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository

/**
 * 群聊 Agent 在应用作用域执行完整成员队列。
 * - 前一位成员提交后才构建下一位成员的请求。
 * - 等待提问或确认时释放会话租约，恢复后继续同一批次。
 */
class GroupChatAgentRuntime(
    private val mManager: AgentRunManager,
    private val mRuns: AgentRunRepository,
    private val mGroups: GroupChatRepository,
    private val mPersonas: UserPersonaRepository,
    private val mProviders: LLMProviderSelectionResolver,
    private val mCapabilities: ToolCallingCapabilityResolver,
    private val mRequests: GroupChatReplyPreparer,
    private val mSummaries: GroupChatSummaryGenerator,
    private val mScheduler: GroupChatReplyScheduler,
) {
    /**
     * 接受已选好的首批成员，在应用作用域继续执行。
     * @param batch 已确定的成员顺序与身份。
     * @param schedule 自动发言与触发消息的边界。
     * @param retry 失败批次的调度快照，含已结算工具交换时仅补全当前正文。
     * @return 已登记的批次任务。
     */
    internal suspend fun start(
        batch: GroupChatReplyBatch,
        schedule: GroupChatReplySchedule,
        retry: GroupChatBatchRetry? = null,
    ): Deferred<GroupChatReplyCompletion> =
        mManager.startConversation(ConversationRef.Group(batch.sessionId)) {
            val reply = retry?.reply
            if (reply != null) {
                resumeQueue(batch.sessionId) {
                    mManager.retryReply(ConversationRef.Group(batch.sessionId), reply)
                }
            } else {
                drive(batch, retry?.schedule ?: schedule, resumedBatchId = retry?.batchId)
            }
        }

    /**
     * 在同一会话任务内恢复等待发言及其未完成队列。
     * @param groupId 群聊身份。
     * @param answer 普通问题的答案。
     * @param confirmed 玩家对授权请求的决定。
     * @param publishToGroup 玩家是否要求将答案公开给群成员。
     * @param invocationId 玩家操作的等待卡身份。
     * @return 已登记的批次任务。
     */
    internal suspend fun startResume(
        groupId: Long,
        answer: String,
        confirmed: Boolean,
        publishToGroup: Boolean,
        invocationId: String,
    ): Deferred<GroupChatReplyCompletion> =
        mManager.startConversation(ConversationRef.Group(groupId)) {
            resumeQueue(groupId) {
                mManager.resumeTurn(
                    ConversationRef.Group(groupId), answer, confirmed, publishToGroup, invocationId
                )
            }
        }

    /**
     * 恢复提问者与原成员队列，断流片段和已完成的回答可以同时保留。
     * @param groupId 当前群聊主键。
     * @param resume 恢复当前成员的发言，成功后继续剩余队列。
     * @return 批次完成时使用的预设和限额状态。
     */
    private suspend fun resumeQueue(
        groupId: Long,
        resume: suspend () -> AgentTurnPlan,
    ): GroupChatReplyCompletion {
        // 首位角色的正文重试需要工具快照，剩余角色只继承同一批的调度信息。
        val resumed = try {
            resume().input
        } catch (error: AgentReplyFailure) {
            throw replyBatchFailure(groupId, error)
        } catch (error: AgentPartialFailure) {
            val batch = restoredBatch(groupId, error.input, error.messageId)
            val retry = GroupChatBatchRetry(error.input.groupSchedule, error.input.batchId)
            throw GroupChatAgentBatchFailure(batch, error.failure, retry)
        }
        val batch = restoredBatch(groupId, resumed)
        // 当前成员已成功提交，按等待恢复时的实际成员继续原队列。
        return drive(batch, resumed.groupSchedule, resumed.batchId, resumed.templates)
    }

    /**
     * 首次发言和等待恢复均保留当前成员已结算的工具交换。
     * @param groupId 当前群聊主键。
     * @param error 携带正文重试快照的模型请求错误。
     * @return 包含当前成员和剩余发言队列的批次错误。
     */
    private suspend fun replyBatchFailure(
        groupId: Long,
        error: AgentReplyFailure,
    ): GroupChatAgentBatchFailure {
        val input = error.input
        val batch = restoredBatch(
            groupId = groupId,
            input = input,
            partialId = error.retry.point.partialMessageId,
            retryCurrent = true,
        )
        // 只补全当前成员的正文，后续成员仍沿用原批次的顺序和额度。
        val retry = GroupChatBatchRetry(
            schedule = input.groupSchedule,
            batchId = input.batchId,
            reply = error.retry,
        )
        return GroupChatAgentBatchFailure(remaining = batch, failure = error.failure, retry = retry)
    }

    /**
     * 重建可继续执行的队列。已提交的成员跳过，残缺回复的作者仍是重试队首。
     * @param groupId 当前群聊。
     * @param input 已结算工具调用所对应的冻结发言。
     * @param partialId 断流时落库的残缺正文，成功完成时为空。
     * @param retryCurrent 已完成工具交换的角色仍待补全正文。
     * @return 按原顺序恢复的批次。
     */
    private suspend fun restoredBatch(
        groupId: Long,
        input: AgentTurnInput,
        partialId: Long? = null,
        retryCurrent: Boolean = false,
    ): GroupChatReplyBatch {
        // 按保存的成员顺序恢复队列，不能使用当前列表顺序替换待发言者。
        val session = requireNotNull(mGroups.getSessionById(groupId)) { "Group no longer exists" }
        val persona = mPersonas.resolve(session)
        check(persona.id == input.personaId) { "Group persona changed" }
        val members = mGroups.getMembers(groupId).associateBy { it.character.id }
        // 残缺回复只能由原作者原位重试。排队成员按恢复时的成员列表与禁言状态筛选，不重新抽取顺序。
        val speakers = buildList {
            if (retryCurrent || partialId != null) add(requireNotNull(members[input.characterId]) { "Group member removed" })
            for (id in input.remainingSpeakers) {
                val member = members[id] ?: continue
                if (!member.relation.muted) add(member)
            }
        }
        val targetId = partialId ?: input.replacingMessageId.takeIf { retryCurrent }
        return GroupChatReplyBatch(
            sessionId = groupId,
            speakers = speakers,
            persona = persona,
            generationMode = if (input.isContinuation) GroupChatGenerationMode.Continue
            else GroupChatGenerationMode.Normal,
            triggerUserMessageId = input.groupSchedule.triggerUserMessageId,
            truncateFingerprint = input.groupSchedule.truncateFingerprint.takeIf { retryCurrent },
            replacingReply = targetId?.let {
                requireNotNull(mGroups.getMessageById(it)) { "Original reply no longer exists" }
            },
            isPartialReplacement = partialId != null,
        )
    }

    /** 在消费草稿前汇总本批次所有无法使用原生工具调用的模型。 */
    internal suspend fun requireToolSpeakers(speakers: List<GroupChatMemberData>) {
        val unsupported = speakers.map { mProviders.requireCharacterProvider(it.character) }
            .filter { mCapabilities.resolve(it.toConfig()) == ToolCallingSetting.Disabled }
            .map { it.model }.distinct()
        if (unsupported.isNotEmpty()) throw UnsupportedToolCalling(unsupported)
    }

    private suspend fun drive(
        batch: GroupChatReplyBatch,
        schedule: GroupChatReplySchedule,
        resumedBatchId: String? = null,
        resumedTemplates: PromptTemplateSnapshot? = null,
    ): GroupChatReplyCompletion = mScheduler.run(
        // 恢复和首次执行使用相同调度器，确保后续成员遵守同一批次边界。
        initial = batch,
        initialSchedule = schedule,
        resumedBatchId = resumedBatchId,
        resumedTemplates = resumedTemplates,
        nextActiveMillis = { batchId, state ->
            val active = state.previousActiveMillis +
                mRuns.groupBatchActiveMillis(ConversationRef.Group(batch.sessionId), batchId)
            val policy = mRuns.policy()
            active.takeIf { state.batchNumber < policy.maxAutoBatches && it < policy.maxGroupActiveMillis }
        },
        generateBatch = ::generateBatch,
    )

    /**
     * 逐人推进重试边界，只将当前和未发言的成员交回页面。
     * @param batch 本次需要执行的成员队列。
     * @param templates 本批使用的提示词预设。
     * @param batchId 用于累计本批请求和耗时的标识。
     * @param schedule 包含触发消息、公开回答和自动接话限额的调度状态。
     */
    private suspend fun generateBatch(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        batchId: String,
        schedule: GroupChatReplySchedule,
    ) {
        var remaining = batch
        val summary = PreReplySummaryCoordinator<GeneratedGroupSummaryCandidate>(
            mHasFixedBoundary = batch.triggerUserMessageId != null,
        )
        try {
            // 首位发言前验证整批，避免后继成员不支持图片或工具时才发现无法继续。
            requireToolSpeakers(batch.speakers)
            mRequests.requireImages(batch.sessionId, batch.speakers, batch.triggerUserMessageId)
            while (remaining.speakers.isNotEmpty()) {
                mManager.runTurn(prepareTurn(remaining, templates, batchId, schedule, summary))
                remaining = remaining.afterSpeaker()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: AgentWaitingForUser) {
            throw error
        } catch (error: AgentReplyFailure) {
            throw replyBatchFailure(batch.sessionId, error)
        } catch (error: AgentPartialFailure) {
            // 保留批次身份和已发布的回答，重试只覆盖实际保存的片段。
            val partial = mGroups.getMessageById(error.messageId)
            val retry =
                remaining.copy(replacingReply = partial, isPartialReplacement = partial != null)
            throw GroupChatAgentBatchFailure(
                retry,
                error.failure,
                GroupChatBatchRetry(schedule, batchId)
            )
        } catch (error: Exception) {
            throw GroupChatAgentBatchFailure(
                remaining,
                error,
                GroupChatBatchRetry(schedule, batchId)
            )
        }
    }

    /** 按当前已提交消息重建请求，保留排队顺序、触发消息和首位原位替换目标。 */
    private suspend fun prepareTurn(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        batchId: String,
        schedule: GroupChatReplySchedule,
        summary: PreReplySummaryCoordinator<GeneratedGroupSummaryCandidate>,
    ): AgentTurnInput {
        val speakerId = batch.speakers.first().character.id
        val prepared = mSummaries.prepareReply(
            batch = batch,
            templates = templates,
            schedule = schedule,
            summary = summary,
        )
        // 只将本轮实际使用的世界书与正则快照交给共享 Agent，提交器不读取页面状态。
        val data = prepared.data
        val speakerName = data.members.first { it.character.id == speakerId }.character.name
        return AgentTurnInput(
            conversation = ConversationRef.Group(batch.sessionId),
            characterId = speakerId,
            personaId = data.persona.id,
            provider = prepared.provider,
            request = prepared.result.request,
            drafts = prepared.result.retainedDrafts,
            omittedItems = prepared.result.inspection.omittedItems,
            regexExecutions = prepared.result.inspection.regexExecutions,
            regexErrors = prepared.result.inspection.regexErrors,
            vectorRecall = prepared.result.inspection.vectorRecall,
            worldBookMatches = prepared.result.inspection.worldBookMatches,
            worldBookNames = prepared.result.inspection.worldBookNames,
            // 模型级提示词由 Agent 单独注入，基础检查器可能比请求多一条前缀。
            messageSources = prepared.result.inspection.items.takeLast(prepared.result.request.messages.size)
                .map { it.sources },
            templates = templates,
            scripts = prepared.scripts,
            macros = prepared.macros,
            worldInfoStateJson = prepared.result.worldInfoStateJson,
            replacingMessageId = batch.replacingReply?.id,
            isContinuation = batch.generationMode == GroupChatGenerationMode.Continue,
            speakerName = speakerName,
            otherSpeakerNames = data.members.map { it.character.name }
                .filterNot { it == speakerName },
            trimOtherSpeakers = data.session.trimOtherSpeakers,
            batchId = batchId,
            remainingSpeakers = batch.speakers.drop(1).map { it.character.id },
            streaming = AppModel.streamEnabled,
            groupSchedule = schedule,
        )
    }
}

/** 失败弹窗持有本批的公开回答和累计限额。工具交换仅限原发言者补全正文时使用。 */
internal class GroupChatBatchRetry(
    val schedule: GroupChatReplySchedule,
    val batchId: String?,
    val reply: AgentReplyRetry? = null,
)

/** 批次执行失败时附带尚未完成的成员边界，错误原因仍由原有界面映射。 */
internal class GroupChatAgentBatchFailure(
    val remaining: GroupChatReplyBatch,
    val failure: Exception,
    val retry: GroupChatBatchRetry,
) : IllegalStateException("Group agent batch failed", failure)
