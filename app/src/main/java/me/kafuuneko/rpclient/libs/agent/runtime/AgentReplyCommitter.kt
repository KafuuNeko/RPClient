package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.builtin.memory.MemoryOperation
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalRegistry
import me.kafuuneko.rpclient.libs.groupchat.GroupChatOutputSanitizer
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.repository.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository

/**
 * 最终正文及提案的原子收尾，不依赖页面存活。
 * - 清洗、Source Regex 和检查点 IO 在事务外完成。
 * - 短事务复核执行时钟、替换目标、证据、剧情乐观锁及世界书快照。
 */
class AgentReplyCommitter(
    private val mRuns: AgentRunRepository,
    private val mData: AgentLocalDataRepository,
    private val mProposals: LocalProposalRegistry,
    private val mChats: ChatRepository,
    private val mGroups: GroupChatRepository,
    private val mRegex: RegexMessageProcessor,
    private val mSanitizer: GroupChatOutputSanitizer,
) {
    /**
     * 使用与普通聊天一致的正文清洗和 Source Regex 顺序。
     *
     * @param plan 当前轮次使用的发言者及正则配置。
     * @param content 原始正文。
     * @return 将用于存储的正文。
     */
    fun clean(plan: AgentTurnPlan, content: String): String {
        val input = plan.input
        val sanitized = if (input.conversation is ConversationRef.Group) mSanitizer.sanitize(
            content,
            input.speakerName,
            input.otherSpeakerNames,
            input.trimOtherSpeakers
        ) else content
        return mRegex.applyAiResponse(sanitized, input.scripts, input.macros)
    }

    /**
     * 在同一授权事务提交最终正文及核验成功的提案。
     *
     * @param token 本次生成的授权令牌。
     * @param plan 本次生成使用的冻结计划。
     * @param content 模型生成的原始正文。
     * @return 关联已提交正文的执行令牌。
     */
    suspend fun commit(
        token: AgentExecutionToken,
        plan: AgentTurnPlan,
        content: String
    ): AgentExecutionToken {
        val accepted = clean(plan, content)
        if (accepted.isBlank()) throw AgentRuntimeException("empty_final_content")
        val proposals = mData.proposedWrites(token.runId)
        val input = plan.input
        return mRuns.commitAuthorized(token) {
            val id = persistBody(input, accepted)
            val context = ToolExecutionContext(
                token,
                0,
                "final/${token.runId}",
                input.characterId,
                input.personaId
            )
            // 提案可能来自挂起前的工具调用，写入时应用同一份当前全局策略。
            val policy = mRuns.policy()
            val enabledTools = mRuns.enabledTools(policy)
            proposals.forEach { proposal ->
                val body = proposal.body
                val promotionNeedsConsent =
                    body["operation"].asString == MemoryOperation.Promote.id &&
                        !policy.autoPromoteMemory && !proposal.confirmationGranted
                // 延迟提交的用户证据核对原文及指纹，新剧情则核对清洗后的正文。
                val quote = body["evidence"].asString
                val fromUser =
                    (body["sourceMessageId"]?.asLong ?: 0) > 0 && body.has("sourceFingerprint")
                val matched = if (fromUser) {
                    quote.takeIf { mData.proposalSource(context, body, id)?.user == true }
                } else AgentLocalDataRepository.matchEvidenceQuote(accepted, quote)
                val outcome = when {
                    proposal.toolId !in enabledTools || policy.memoryReadOnly && proposal.writesMemory || promotionNeedsConsent -> ProposalOutcome.PolicyRejected
                    matched == null -> ProposalOutcome.EvidenceRejected
                    else -> {
                        body.addProperty("evidence", matched)
                        if (mProposals.commit(
                                context,
                                body,
                                id
                            )
                        ) ProposalOutcome.Applied else ProposalOutcome.Conflict
                    }
                }
                mRuns.resolveProposals(token.runId, proposal.invocationIds, outcome)
            }
            mRuns.attachMessage(token, id)
        }
    }

    /** 取消时只提交已知最终阶段的正文；原位重生成必须等待完整结果。 */
    internal suspend fun persistPartial(plan: AgentTurnPlan, accepted: String): Long? {
        if (accepted.isBlank() || plan.input.replacingMessageId != null) return null
        return persistBody(plan.input, accepted)
    }

    private suspend fun persistBody(input: AgentTurnInput, accepted: String): Long {
        // 只复用原消息规则，不处理提案、网络或检查点文件。
        return when (val conversation = input.conversation) {
            is ConversationRef.Single -> requireNotNull(
                mChats.commitGenerationResult(
                    conversation.id,
                    input.replacingMessageId,
                    ChatMessage.Source.Char,
                    accepted,
                    false,
                    input.worldInfoStateJson
                )
            )

            is ConversationRef.Group -> {
                val replacing = input.replacingMessageId
                if (replacing != null) {
                    val original =
                        requireNotNull(
                            mGroups.getMessageById(replacing)
                                ?.takeIf { it.sessionId == conversation.id })
                    check(
                        mGroups.replaceLatestReply(
                            original,
                            accepted,
                            input.groupSchedule.publishedMessageIds,
                        )
                    ) { "Group reply changed before commit" }
                    mGroups.updateWorldInfoState(conversation.id, input.worldInfoStateJson)
                    replacing
                } else mGroups.createMessage(
                    conversation.id,
                    GroupChatMessage.Source.Character,
                    accepted,
                    input.characterId,
                    input.speakerName,
                    input.batchId,
                    worldInfoStateJson = input.worldInfoStateJson
                )
            }
        }
    }

}
