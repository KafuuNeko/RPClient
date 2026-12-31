package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.runtime.AgentMessage
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCommitSession
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryRollbackIdentity
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposalEvidenceRef
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposedWrite
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRestoreValidator
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceFields
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository

/**
 * 单次最终回复短事务内的记忆提案提交会话。
 * - 持有截断前的回滚基线和本轮依赖结果，禁止跨事务复用。
 * - 依次复核冲突、授权与证据，再按目标当前版本保存或提升记忆。
 */
internal class MemoryCommitSession(
    private val mData: AgentLocalDataRepository,
    private val mMemories: MemoryRepository,
    private val mContext: ToolExecutionContext,
    private val mRollbackSources: Map<MemoryRef, MemoryRollbackIdentity>,
) : LocalProposalCommitSession {
    private val mAppliedProposals = mutableSetOf<String>()
    private val mFailedTargets = mutableSetOf<MemoryRef>()

    /**
     * 先裁决本条提案，再记录同一目标后续提案需要复核的依赖状态。
     * @param write 携带原调用授权的记忆提案。
     * @param policy 最终提交时生效的策略。
     * @param enabledTools 当前已授权的工具标识。
     * @param finalMessageId 本次最终回复的消息主键。
     * @param verifyEvidence 通用证据校验器，记忆提交直接核验并取得来源消息以保存摘录。
     * @return 该条提案的最终裁决。
     */
    override suspend fun commit(
        write: ProposedWrite,
        policy: AgentPolicy,
        enabledTools: Set<String>,
        finalMessageId: Long,
        verifyEvidence: suspend (ProposalEvidenceRef?) -> Boolean,
    ): ProposalOutcome {
        val proposal = write.proposal as? MemoryProposal
            ?: error("Unexpected proposal type for memory commit session")
        val target = proposal.target
        val isPromotion = proposal is MemoryProposal.Promote
        // 保持冲突优先于策略拒绝、策略优先于证据校验的既定裁决顺序。
        val outcome = when {
            target != null && proposal.rollbackSource != mRollbackSources[target] ->
                ProposalOutcome.Conflict

            proposal.dependsOn != null && proposal.dependsOn !in mAppliedProposals ->
                ProposalOutcome.Conflict

            target != null && target in mFailedTargets ->
                ProposalOutcome.Conflict

            write.toolId !in enabledTools || policy.memoryReadOnly && write.writesMemory ->
                ProposalOutcome.PolicyRejected

            isPromotion && !write.confirmationGranted &&
                (!policy.autoPromoteMemory || requiresExplicitConsent(target)) ->
                ProposalOutcome.PolicyRejected

            else -> {
                val source = mData.proposalSource(mContext, proposal.evidence, finalMessageId)
                when {
                    source == null -> ProposalOutcome.EvidenceRejected
                    commitMemory(proposal, source, finalMessageId) -> ProposalOutcome.Applied
                    else -> ProposalOutcome.Conflict
                }
            }
        }
        // 提升不会改源版本，自身失败不阻断后续编辑或独立条目。
        if (outcome == ProposalOutcome.Applied) {
            if (proposal.proposalId.isNotBlank()) mAppliedProposals.add(proposal.proposalId)
        } else if (target != null && !isPromotion) {
            mFailedTargets.add(target)
        }
        return outcome
    }

    /** 最终提交时按实际源条目复核强制确认的记忆类别。 */
    private suspend fun requiresExplicitConsent(target: MemoryRef?): Boolean {
        if (target == null) return true
        val current = mContext.copy(token = mContext.token.copy(replacingMessageId = null))
        return mData.memories(current).any { entry ->
            entry.ref == target && MemoryKind.valueOf(entry.fields.content.kind).requiresPromotionConfirmation
        }
    }

    /**
     * 短事务内复核修订并落库记忆，继承条目只能通过显式提升授权写入。
     *
     * @param proposal 已通过冲突与策略复核的强类型记忆提案。
     * @param source 已通过指纹核验的依据消息。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 提案是否仍然有效并已写入。
     */
    private suspend fun commitMemory(
        proposal: MemoryProposal,
        source: AgentMessage,
        finalMessageId: Long,
    ): Boolean {
        // 引用只能来自当前可见集；写入继承条目必须显式提升授权，不能跨表偷偷改通用记忆。
        val existing = proposal.target?.let { target ->
            mData.memories(mContext.copy(token = mContext.token.copy(replacingMessageId = null)))
                .firstOrNull { it.ref == target }
                ?: return false
        }
        if (existing != null && existing.fields.currentRevision != proposal.expectedRevision) {
            return false
        }
        if (proposal is MemoryProposal.Promote) {
            val promotedSource = requireNotNull(existing) { "Missing promotion source" }
            return mMemories.tryPromote(
                target = promotedSource.target,
                ref = promotedSource.ref,
                expectedRevision = proposal.expectedRevision,
                characterId = mContext.characterId,
            ) != null
        }
        require(existing == null || existing.target == mData.target(mContext)) {
            "Inherited memory is read only"
        }
        val draft = when (proposal) {
            is MemoryProposal.Upsert -> MemoryDraft(
                body = proposal.body,
                kind = proposal.kind,
                status = MemoryStatus.Active,
                importance = existing?.fields?.content?.importance ?: 50,
                pinned = existing?.fields?.content?.pinned ?: false,
                personaId = if (existing != null) existing.fields.personaId else mContext.personaId,
                privateCharacterId = if (existing != null) {
                    existing.privateCharacterId
                } else {
                    privateReader(mContext, proposal.visibility)
                },
                overrideCharacterMemoryId = existing?.overrideCharacterMemoryId,
            )

            is MemoryProposal.Invalidate -> {
                val targetEntry = requireNotNull(existing) { "Missing invalidation target" }
                MemoryDraft(
                    body = targetEntry.fields.content.body,
                    kind = MemoryKind.valueOf(targetEntry.fields.content.kind),
                    status = MemoryStatus.Invalidated,
                    importance = targetEntry.fields.content.importance,
                    pinned = targetEntry.fields.content.pinned,
                    personaId = targetEntry.fields.personaId,
                    privateCharacterId = targetEntry.privateCharacterId,
                    overrideCharacterMemoryId = targetEntry.overrideCharacterMemoryId,
                )
            }

            is MemoryProposal.Promote -> error("Unreachable promotion branch")
        }
        // 证据与修订随最终回复共同写入，不能在提案预览时提前落库。
        mMemories.saveAgent(
            target = mData.target(mContext),
            draft = draft,
            ref = existing?.ref,
            expectedRevision = proposal.expectedRevision ?: 0L,
            evidence = listOf(sourceFields(proposal, source)),
            floorMessageId = finalMessageId,
        )
        return true
    }

    /**
     * 只对可逐字定位的摘录保存范围，未命中的说明仍保留原文。
     * @param proposal 携带证据摘录的提案。
     * @param source 通过指纹校验的来源消息。
     * @return 与当前会话绑定的记忆来源记录。
     */
    private fun sourceFields(proposal: MemoryProposal, source: AgentMessage): MemorySourceFields {
        val sourceId = source.id
        val quote = proposal.evidenceQuote
        val exact = AgentLocalDataRepository.matchEvidenceQuote(source.content, quote)
        val start = exact?.let(source.content::indexOf)
        // 来源身份由会话与真实消息确定，不采信工具参数中的作者信息。
        return MemorySourceFields(
            revisionId = 0,
            sourceKind = if (mContext.token.conversation is ConversationRef.Single) {
                "ChatMessage"
            } else {
                "GroupMessage"
            },
            confidence = "Observed",
            sourceKey = "${mContext.token.conversation.key}/$sourceId",
            chatMessageId = sourceId.takeIf { mContext.token.conversation is ConversationRef.Single },
            groupMessageId = sourceId.takeIf { mContext.token.conversation is ConversationRef.Group },
            authorKey = when {
                source.user -> "user"
                mContext.token.conversation is ConversationRef.Single -> "character/${mContext.characterId}"
                source.speakerCharacterId != null -> "character/${source.speakerCharacterId}"
                else -> source.speaker.orEmpty()
            },
            fingerprint = MemoryRestoreValidator.fingerprint(source.content),
            quote = exact ?: quote,
            rangeStart = start,
            rangeEnd = start?.let { it + exact.length },
            originRef = proposal.proposalId.ifBlank { mContext.invocationId },
            createdAt = System.currentTimeMillis(),
        )
    }
}
