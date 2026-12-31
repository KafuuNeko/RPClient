package me.kafuuneko.rpclient.libs.agent.tool.proposal

import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome

/**
 * 单次最终回复短事务内的领域提案提交上下文。
 * - 在截断或覆盖旧消息前捕获领域基线，避免历史修订删除后丢失复核依据。
 * - 按领域规则逐条裁决冲突、策略拒绝、证据失效及实际写入，隔离提交器与具体领域实现。
 */
interface LocalProposalCommitSession {
    /**
     * 在短事务内校验并提交一条待落库提案。
     *
     * @param write 待提交的提案及其原始工具授权记录。
     * @param policy 当前生效的全局 Agent 策略。
     * @param enabledTools 当前策略下启用的工具标识集合。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @param verifyEvidence 核验提案所绑定的历史消息或最终回复依据是否仍有效。
     * @return 该提案的最终裁决结果。
     */
    suspend fun commit(
        write: ProposedWrite,
        policy: AgentPolicy,
        enabledTools: Set<String>,
        finalMessageId: Long,
        verifyEvidence: suspend (ProposalEvidenceRef?) -> Boolean,
    ): ProposalOutcome
}

/** 领域提案的对称生命周期，持久化的 operation 标识保持检查点兼容。 */
interface LocalProposalHandler {
    val operations: Set<String>

    /**
     * 在截断旧消息前初始化本次提交事务的领域会话。
     * - 无跨提案状态或截断前基线的处理器可继承 [SimpleLocalProposalHandler]。
     *
     * @param context 本次最终提交的授权上下文。
     * @param proposals 本批待核验的全部延后提案。
     * @return 绑定本次提交事务的领域会话。
     */
    suspend fun beginCommit(
        context: ToolExecutionContext,
        proposals: List<ProposedWrite>,
    ): LocalProposalCommitSession
}

/**
 * 无跨提案依赖的处理器，统一在授权与证据复核后调用领域写入。
 * - 固定会话创建流程，子类必须提供实际提交逻辑。
 */
abstract class SimpleLocalProposalHandler : LocalProposalHandler {
    /**
     * 在当前回复事务内绑定授权上下文，提交时再复核策略与证据。
     * @param context 本次最终提交的授权上下文。
     * @param proposals 本批延后提案，简单处理器无需预读其他提案。
     * @return 仅在当前事务内有效的提交会话。
     */
    final override suspend fun beginCommit(
        context: ToolExecutionContext,
        proposals: List<ProposedWrite>,
    ): LocalProposalCommitSession = DefaultLocalProposalCommitSession(context, this)

    /**
     * 在回复提交事务中执行领域持久化写入。
     *
     * @param context 本次调用的授权上下文。
     * @param proposal 尚待核验的强类型本地变更提案。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 短事务内是否成功提交；乐观锁或领域条件不满足时返回 false。
     */
    abstract suspend fun commit(
        context: ToolExecutionContext,
        proposal: LocalProposal,
        finalMessageId: Long,
    ): Boolean
}

/** 适用于无跨提案依赖链的默认提交会话，统一处理策略与证据门禁。 */
private class DefaultLocalProposalCommitSession(
    private val mContext: ToolExecutionContext,
    private val mHandler: SimpleLocalProposalHandler,
) : LocalProposalCommitSession {
    override suspend fun commit(
        write: ProposedWrite,
        policy: AgentPolicy,
        enabledTools: Set<String>,
        finalMessageId: Long,
        verifyEvidence: suspend (ProposalEvidenceRef?) -> Boolean,
    ): ProposalOutcome = when {
        write.toolId !in enabledTools || policy.memoryReadOnly && write.writesMemory ->
            ProposalOutcome.PolicyRejected

        !verifyEvidence(write.proposal.evidence) -> ProposalOutcome.EvidenceRejected
        mHandler.commit(mContext, write.proposal, finalMessageId) -> ProposalOutcome.Applied
        else -> ProposalOutcome.Conflict
    }
}

/** 按稳定操作身份分派提案，不在执行器、提交器或基础数据仓库增加领域条件分支。 */
class LocalProposalRegistry(handlers: List<LocalProposalHandler>) {
    private val mHandlers = buildMap {
        handlers.distinct().forEach { handler ->
            handler.operations.forEach { operation ->
                require(put(operation, handler) == null) { "Duplicate proposal operation" }
            }
        }
    }

    /**
     * 在截断旧消息前为本批涉及的领域处理器建立提交会话。
     *
     * @param context 本次最终提交的授权上下文。
     * @param proposals 按原始调用顺序排列的待提交提案。
     * @param verifyEvidence 核验提案依据消息仍有效的回调。
     * @return 按提案操作身份路由到对应领域会话的复合提交器。
     */
    suspend fun beginCommit(
        context: ToolExecutionContext,
        proposals: List<ProposedWrite>,
        verifyEvidence: suspend (ProposalEvidenceRef?, Long) -> Boolean,
    ): CommitSession {
        // 先校验全部操作类型均已注册，再按去重后的处理器在截断前捕获领域基线。
        val uniqueHandlers = proposals.map { write ->
            requireNotNull(mHandlers[write.proposal.operation]) { "Unknown proposal operation" }
        }.distinct()
        val sessions = uniqueHandlers.associateWith { handler ->
            handler.beginCommit(context, proposals)
        }
        return CommitSession(mHandlers, sessions, verifyEvidence)
    }

    /** 绑定到单次最终回复事务的提案提交协调器。 */
    class CommitSession internal constructor(
        private val mHandlers: Map<String, LocalProposalHandler>,
        private val mSessions: Map<LocalProposalHandler, LocalProposalCommitSession>,
        private val mVerifyEvidence: suspend (ProposalEvidenceRef?, Long) -> Boolean,
    ) {
        /**
         * 将单条提案路由至对应领域会话完成校验与提交。
         *
         * @param write 待提交的提案及其原始工具授权记录。
         * @param policy 当前生效的全局 Agent 策略。
         * @param enabledTools 当前策略下启用的工具标识集合。
         * @param finalMessageId 本次最终提交的角色消息主键。
         * @return 提案的最终裁决结果。
         */
        suspend fun commit(
            write: ProposedWrite,
            policy: AgentPolicy,
            enabledTools: Set<String>,
            finalMessageId: Long,
        ): ProposalOutcome {
            // 按稳定操作身份路由到截断前已初始化的领域提交会话。
            val handler =
                requireNotNull(mHandlers[write.proposal.operation]) { "Unknown proposal operation" }
            val session = requireNotNull(mSessions[handler]) { "Missing proposal commit session" }
            return session.commit(
                write = write,
                policy = policy,
                enabledTools = enabledTools,
                finalMessageId = finalMessageId,
                verifyEvidence = { evidence -> mVerifyEvidence(evidence, finalMessageId) },
            )
        }
    }
}
