package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.builtin.memory.MemoryOperation
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalRegistry
import me.kafuuneko.rpclient.libs.groupchat.GroupChatOutputSanitizer
import me.kafuuneko.rpclient.libs.llm.adapter.mergeReasoningContent
import me.kafuuneko.rpclient.libs.regex.RegexMessageProcessor
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.utils.stripThinkBlocks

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
    private val mScripts: RegexScriptRepository,
    private val mSanitizer: GroupChatOutputSanitizer,
) {
    /**
     * 由调用结果的 Room 事务承载公开回答，和普通群聊共用署名、消息与会话更新时间规则。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param text 当前回复的文本内容。
     * @return 已公开到群聊的用户消息主键。
     */
    suspend fun publishAnswer(plan: AgentTurnPlan, text: String): Long = mGroups.createMessage(
        plan.input.conversation.id,
        GroupChatMessage.Source.User,
        text,
        null,
        plan.input.macros["user"].orEmpty()
    )

    /**
     * 将准备公开的回答应用用户输入正则，拒绝处理后为空的正文。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param answer 用户提交的回答。
     * @return 可写入群聊的非空回答。
     * @throws InvalidPublicAnswer 正则清空了正文或替换结果超过回答长度限制。
     */
    suspend fun preparePublicAnswer(plan: AgentTurnPlan, answer: String): String {
        val processed = mRegex.applyUserInput(
            input = answer,
            scripts = mScripts.group(
                id = plan.input.conversation.id,
                speakerId = null,
                presetId = plan.input.templates.presetId,
            ),
            macros = checkNotNull(plan.publicAnswerMacros) { "Missing group answer context" },
        )
        if (processed.isBlank() || processed.length > MAX_AGENT_ANSWER_LENGTH) throw InvalidPublicAnswer()
        return processed
    }

    /**
     * 使用与普通聊天一致的正文清洗和 Source Regex 顺序。
     *
     * @param plan 当前轮次使用的发言者及正则配置。
     * @param content 原始正文。
     * @return 将用于存储的正文。
     */
    fun clean(plan: AgentTurnPlan, content: String): String = clean(plan, content, "")

    private fun clean(plan: AgentTurnPlan, content: String, reasoning: String): String {
        val input = plan.input
        val sanitized = if (input.conversation is ConversationRef.Group) mSanitizer.sanitize(
            content, input.speakerName, input.otherSpeakerNames, input.trimOtherSpeakers,
        ) else content
        // 群聊署名清洗先处理正文；合并后 Source 正则能按推理和正文分别匹配。
        val withReasoning = if (input.request.includeReasoningInContent && !content.contains(
                "<think",
                ignoreCase = true
            )
        )
            mergeReasoningContent(reasoning, sanitized) else sanitized
        return mRegex.applyAiResponse(withReasoning, input.scripts, input.macros)
    }

    /**
     * 在旧运行清理检查点前冻结尚未落库的本地提案，不重新派发工具。
     * @param runId 持有提案的原始运行。
     * @return 含原调用身份、证据和确认状态的待核验提案。
     */
    internal suspend fun pendingWrites(runId: String) = mData.proposedWrites(runId)

    /**
     * 在同一授权事务提交最终正文及核验成功的提案。
     *
     * @param token 本次生成的授权令牌。
     * @param plan 本次生成使用的冻结计划。
     * @param content 模型生成的原始正文。
     * @param reasoning 独立返回的模型推理。
     * @param retry 仅补全正文时沿用的待核验提案，仍受当前策略与最终证据约束。
     */
    internal suspend fun commit(
        token: AgentExecutionToken,
        plan: AgentTurnPlan,
        content: String,
        reasoning: String = "",
        retry: AgentReplyRetry? = null,
    ) {
        val accepted = clean(plan, content, reasoning)
        if (accepted.stripThinkBlocks()
                .isBlank()
        ) throw AgentRuntimeException("empty_final_content")
        val proposals = retry?.proposals ?: pendingWrites(token.runId)
        val input = plan.input
        val fingerprint = input.groupSchedule.truncateFingerprint
        if (input.conversation is ConversationRef.Group && fingerprint != null) {
            val original =
                requireNotNull(mGroups.getMessageById(requireNotNull(input.replacingMessageId)))
            check(original.sessionId == input.conversation.id && original.speakerCharacterId == input.characterId)
            // 文件锁在外，授权复核和派生数据变更都在同一个提交事务内。
            mGroups.commitRegeneration(original, fingerprint) { truncate ->
                commitAuthorized(
                    token,
                    input.copy(replacingMessageId = null),
                    accepted,
                    proposals,
                    truncate
                )
            }
        } else {
            commitAuthorized(token, input, accepted, proposals)
        }
    }

    /**
     * 授权通过后才允许截断历史，提案始终与最终消息共同提交。
     * @param token 本次提交的执行授权。
     * @param input 本轮冻结的发言者和会话。
     * @param accepted 已清洗并通过非空校验的正文。
     * @param proposals 按原工具顺序等待核验的本地提案。
     * @param truncate 仅在替换历史气泡时执行的截断操作。
     */
    private suspend fun commitAuthorized(
        token: AgentExecutionToken,
        input: AgentTurnInput,
        accepted: String,
        proposals: List<AgentLocalDataRepository.ProposedWrite>,
        truncate: suspend () -> Unit = {},
    ) {
        mRuns.completeReply(token) {
            truncate()
            val id = persistBody(input, accepted)
            val context = ToolExecutionContext(
                token = token,
                stepId = 0,
                invocationId = "final/${token.runId}",
                characterId = input.characterId,
                personaId = input.personaId,
            )
            // 提案可能来自挂起前的工具调用，写入时应用同一份当前全局策略。
            val policy = mRuns.policy()
            val enabledTools = mRuns.enabledTools(policy)
            proposals.forEach { proposal ->
                val body = proposal.body
                val promotionNeedsConsent =
                    body["operation"].asString == MemoryOperation.Promote.id &&
                        !proposal.confirmationGranted && (!policy.autoPromoteMemory ||
                        mData.memories(context.copy(token = token.copy(replacingMessageId = null)))
                            .any {
                                it.ref.id == body["memoryId"].asLong && it.ref.table.name == body["table"].asString &&
                                    it.fields.content.kind in setOf("event", "relationship")
                            })
                val outcome = when {
                    proposal.toolId !in enabledTools || policy.memoryReadOnly && proposal.writesMemory || promotionNeedsConsent -> ProposalOutcome.PolicyRejected
                    mData.proposalSource(
                        context,
                        body,
                        id
                    ) == null -> ProposalOutcome.EvidenceRejected

                    else -> {
                        if (mProposals.commit(
                                context,
                                body,
                                id
                            )
                        ) ProposalOutcome.Applied else ProposalOutcome.Conflict
                    }
                }
                // 人工重试只新建模型请求，审核结果仍归入首次执行工具的记录。
                mRuns.resolveProposals(proposal.runId, proposal.invocationIds, outcome)
            }
            id
        }
    }

    /**
     * 只保存已进入最终阶段的新回复，原位替换必须等待完整正文。
     * @param plan 断流或取消时的发言快照。
     * @param accepted 经过清洗的已接收正文。
     * @return 留给重试的消息主键，无可保存正文时为空。
     */
    internal suspend fun persistPartial(plan: AgentTurnPlan, accepted: String): Long? {
        if (accepted.stripThinkBlocks()
                .isBlank() || plan.input.replacingMessageId != null
        ) return null
        return persistBody(plan.input, accepted, completed = false)
    }

    /**
     * 将已校验的正文及世界书快照提交到目标会话。
     * - 原位替换复核目标归属，提案和检查点由调用方处理。
     * @param input 本轮会话、角色及脚本快照。
     * @param accepted 已清洗并通过正文校验的回复。
     * @param completed 群聊只有完整回复才推进世界书时序，单聊沿用片段提交规则。
     * @return 实际写入的消息主键。
     */
    private suspend fun persistBody(
        input: AgentTurnInput,
        accepted: String,
        completed: Boolean = true,
    ): Long {
        // 只复用原消息规则，不处理提案、网络或检查点文件。
        return when (val conversation = input.conversation) {
            is ConversationRef.Single -> requireNotNull(
                mChats.commitGenerationResult(
                    sessionId = conversation.id,
                    messageId = input.replacingMessageId,
                    source = ChatMessage.Source.Char,
                    content = accepted,
                    deleteEmptyPlaceholder = false,
                    worldInfoStateJson = input.worldInfoStateJson,
                    scripts = input.scripts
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
                            original = original,
                            content = accepted,
                            scripts = input.scripts,
                            worldInfoStateJson = input.worldInfoStateJson,
                        )
                    ) { "Group reply changed before commit" }
                    replacing
                } else mGroups.createMessage(
                    sessionId = conversation.id,
                    source = GroupChatMessage.Source.Character,
                    content = accepted,
                    speakerCharacterId = input.characterId,
                    speakerNameSnapshot = input.speakerName,
                    generationBatchId = input.batchId,
                    scripts = input.scripts,
                    worldInfoStateJson = input.worldInfoStateJson.takeIf { completed },
                )
            }
        }
    }

}
