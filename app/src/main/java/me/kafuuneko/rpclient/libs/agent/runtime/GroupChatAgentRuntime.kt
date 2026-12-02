package me.kafuuneko.rpclient.libs.agent.runtime

import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyBatch
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyCompletion
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyPreparer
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
    private val mScheduler: GroupChatReplyScheduler,
) {
    /** 接受已选好的首批成员，后续任务不捕获页面回调。 */
    internal suspend fun run(
        batch: GroupChatReplyBatch,
        schedule: AgentGroupSchedule,
    ): GroupChatReplyCompletion =
        mManager.withConversation(ConversationRef.Group(batch.sessionId)) {
            drive(batch, schedule)
        }

    /** 在同一会话任务内恢复等待发言及其未完成队列。 */
    internal suspend fun resume(
        groupId: Long,
        answer: String,
        confirmed: Boolean,
        publishToGroup: Boolean,
        invocationId: String,
    ): GroupChatReplyCompletion = mManager.withConversation(ConversationRef.Group(groupId)) {
        // 先完成挂起回合，再为原队列解析当前有效成员及人设。
        val resumed = mManager.resumeTurn(
            ConversationRef.Group(groupId), answer, confirmed, publishToGroup, invocationId
        ).input
        val session = requireNotNull(mGroups.getSessionById(groupId)) { "Group no longer exists" }
        val persona = mPersonas.resolve(session)
        check(persona.id == resumed.personaId) { "Group persona changed" }
        val members = mGroups.getMembers(groupId).associateBy { it.character.id }
        val batch = GroupChatReplyBatch(
            sessionId = groupId,
            speakers = resumed.remainingSpeakers.map { requireNotNull(members[it]) { "Group member removed" } },
            persona = persona,
            generationMode = GroupChatGenerationMode.Normal,
            triggerUserMessageId = resumed.groupSchedule.triggerUserMessageId,
        )
        drive(batch, resumed.groupSchedule, resumed.batchId, resumed.templates)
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
        schedule: AgentGroupSchedule,
        resumedBatchId: String? = null,
        resumedTemplates: PromptTemplateSnapshot? = null,
    ): GroupChatReplyCompletion = mScheduler.run(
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

    /** 逐人推进重试边界，只将当前和未发言的成员交回页面。 */
    private suspend fun generateBatch(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        batchId: String,
        schedule: AgentGroupSchedule,
    ) {
        var remaining = batch
        try {
            // 首位发言前验证整批，避免后继成员不支持图片或工具时才发现无法继续。
            requireToolSpeakers(batch.speakers)
            mRequests.requireImages(batch.sessionId, batch.speakers, batch.triggerUserMessageId)
            while (remaining.speakers.isNotEmpty()) {
                mManager.runTurn(prepareTurn(remaining, templates, batchId, schedule))
                remaining = remaining.afterSpeaker()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: AgentWaitingForUser) {
            throw error
        } catch (error: AgentPartialFailure) {
            val partial = mGroups.getMessageById(error.messageId)
            val retry =
                remaining.copy(replacingReply = partial, isPartialReplacement = partial != null)
            throw GroupChatAgentBatchFailure(retry, error.failure)
        } catch (error: Exception) {
            throw GroupChatAgentBatchFailure(remaining, error)
        }
    }

    /** 按当前已提交消息重建请求，保留排队顺序、触发消息和首位原位替换目标。 */
    private suspend fun prepareTurn(
        batch: GroupChatReplyBatch,
        templates: PromptTemplateSnapshot,
        batchId: String,
        schedule: AgentGroupSchedule,
    ): AgentTurnInput {
        val speakerId = batch.speakers.first().character.id
        val prepared = mRequests.prepare(
            sessionId = batch.sessionId,
            templates = templates,
            generationMode = batch.generationMode,
            persona = batch.persona,
            triggerUserMessageId = batch.triggerUserMessageId,
            replacingReply = batch.replacingReply,
            publishedMessageIds = schedule.publishedMessageIds,
        ) { members -> requireNotNull(members.firstOrNull { it.character.id == speakerId }) { "Group member removed" } }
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
            templates = templates,
            scripts = prepared.scripts,
            macros = prepared.macros,
            worldInfoStateJson = prepared.result.worldInfoStateJson,
            replacingMessageId = batch.replacingReply?.id,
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

/** 批次执行失败时附带尚未完成的成员边界，错误原因仍由原有界面映射。 */
internal class GroupChatAgentBatchFailure(
    val remaining: GroupChatReplyBatch,
    val failure: Exception,
) : IllegalStateException("Group agent batch failed", failure)
