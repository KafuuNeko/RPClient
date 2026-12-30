package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.withTransaction
import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.AgentBatchUsage
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentRetryPoint
import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyValidator
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.AgentStepType
import me.kafuuneko.rpclient.libs.agent.model.AgentToolPermissions
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolAuthorization
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.dao.AgentRunDao
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.AgentRun
import me.kafuuneko.rpclient.libs.room.entity.AgentStep
import me.kafuuneko.rpclient.libs.room.entity.ConversationAgentState
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.entity.EXTERNAL_WRITE_DISPATCHED
import me.kafuuneko.rpclient.libs.room.entity.ToolInvocation
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.security.CheckpointCipher

/** 运行或策略已变化时拒绝提交，异常不包含会话正文和工具参数。 */
class AgentAuthorizationException : IllegalStateException("Agent execution is no longer authorized")

/** 调用是否首次取得执行权，已有调用只能回放结果或报告未决。 */
data class ToolInvocationClaim(
    val invocation: ToolInvocation,
    val isNew: Boolean,
    val context: ToolExecutionContext,
    val policy: AgentPolicy
)

/** 应用级策略列表条目，包含当前启用标记与摘要展示所需的策略快照。 */
data class AgentPolicyListing(
    val id: Long,
    val name: String,
    val active: Boolean,
    val policy: AgentPolicy = AgentPolicy(id = id, name = name),
)

/**
 * Agent 权威元数据和短事务提交入口。
 * - 会话独占、历史时钟和执行世代共同决定写入资格。
 * - 从应用偏好解析全局策略，内置默认由程序提供。
 * - 先持久化派发标记再执行，恢复时不自动重发未决副作用。
 * - 不在事务内发网络请求、等待用户或读写检查点文件。
 */
class AgentRunRepository(
    private val mDatabase: AppDatabase,
    private val mDefaultToolIds: Set<String>
) {
    private val mPolicySelection = Mutex()

    init {
        AppModel.activeAgentPolicyId
    }

    private val mDao = mDatabase.getAgentRunDao()
    private val mBuiltinPolicy = AgentPolicy.builtins.first()

    /**
     * 观察指定身份域的运行摘要。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 按创建时间倒序排列的最近运行记录流，最多返回 100 条。
     */
    fun observe(conversation: ConversationRef) = mDao.observeRuns(conversation.key)

    /**
     * 永久清理当前会话未绑定正文的终态异常运行，确保关闭错误任务卡后重进页面不再重现。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    suspend fun dismissOrphanRuns(conversation: ConversationRef) {
        mDao.deleteDismissibleRuns(conversation.key)
    }

    /**
     * 读取当前应用级策略；缺失的选择回到内置默认。
     *
     * @return 当前选中的策略，已删除时回退到内置策略。
     */
    suspend fun policy(): AgentPolicy =
        policy(AppModel.activeAgentPolicyId) ?: mBuiltinPolicy

    /**
     * 按详情页的指定身份读取策略，区分内置项与已删除的自定义项。
     *
     * @param id 策略的稳定标识。
     * @return 指定策略，不存在时为空。
     */
    suspend fun policy(id: Long): AgentPolicy? = when {
        AgentPolicy.isBuiltin(id) -> AgentPolicy.builtins.find { it.id == id }
        id > 0 -> mDao.policy(id)
        else -> null
    }

    /**
     * 读取可管理的自定义策略与内置策略。
     *
     * @return 包含当前生效标记的策略列表。
     */
    suspend fun policies(): List<AgentPolicyListing> {
        val policies = AgentPolicy.builtins + mDao.policies()
        val active = AppModel.activeAgentPolicyId.takeIf { id -> policies.any { it.id == id } }
            ?: AgentPolicy.BUILTIN_ID
        return policies.map { entity ->
            AgentPolicyListing(
                id = entity.id,
                name = entity.name,
                active = entity.id == active,
                policy = entity,
            )
        }
    }

    /**
     * 新建草稿使用自动主键，已有策略只更新指定记录；保存不切换全局选择。
     *
     * @param value 需要保存的策略配置。
     * @return 保存后可用于切换策略的主键。
     */
    suspend fun savePolicy(value: AgentPolicy): Long {
        val next = value.copy(name = value.name.trim())
        require(next.id >= 0 && AgentPolicyValidator.validName(next.name)) { "Invalid custom agent policy" }
        AgentPolicyValidator.validate(next)
        if (next.id == 0L) return mDao.insertPolicy(next)
        check(mDao.updatePolicy(next) == 1) { "Agent policy is missing" }
        return next.id
    }

    /**
     * 在运行授权与策略删除共用的事务边界内切换策略，避免选中并发删除的记录。
     *
     * @param id 策略的稳定标识。
     */
    suspend fun activatePolicy(id: Long) = mPolicySelection.withLock {
        check(policy(id) != null) { "Agent policy is missing" }
        AppModel.activeAgentPolicyId = id
    }

    /**
     * 删除自定义策略；先回到默认，以便进程中断时仍有有效选择。
     *
     * @param id 策略的稳定标识。
     */
    suspend fun deletePolicy(id: Long) = mPolicySelection.withLock {
        require(id > 0) { "Built-in agent policy is read-only" }
        if (AppModel.activeAgentPolicyId == id) AppModel.activeAgentPolicyId =
            AgentPolicy.BUILTIN_ID
        mDao.deletePolicy(id)
    }

    /**
     * 保存可见工具相对于目录默认值的差异。
     *
     * @param policy 待核验的运行策略。
     * @param visibleIds 本次编辑可见的工具标识集合。
     * @param enabledIds 当前选中的工具标识集合。
     * @return 供策略持久化的稀疏工具开关 JSON。
     */
    fun toolOverrides(
        policy: AgentPolicy,
        visibleIds: Set<String>,
        enabledIds: Set<String>
    ): String {
        return AgentPolicyValidator.updateToolOverrides(
            policy.toolOverridesJson,
            visibleIds,
            enabledIds,
            mDefaultToolIds,
        )
    }

    /**
     * 保存会话 Agent 开关，和该会话的运行撤销在同一事务提交。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param enabled 操作后的启用状态。
     */
    suspend fun setEnabled(conversation: ConversationRef, enabled: Boolean) =
        mDatabase.withTransaction {
            when (conversation) {
                is ConversationRef.Single -> mDatabase.getChatSessionDao()
                    .updateAgentSettings(id = conversation.id, enabled = enabled)

                is ConversationRef.Group -> mDatabase.getGroupChatSessionDao()
                    .updateAgentSettings(id = conversation.id, enabled = enabled)
            }
            revoke(conversation)
        }

    /** @return 会话的运行归属，首次使用时在调用者事务内创建。 */
    internal suspend fun ensureConversationState(conversation: ConversationRef): ConversationAgentState =
        mDao.conversationState(conversation.key) ?: ConversationAgentState(
            conversationKey = conversation.key,
            chatId = (conversation as? ConversationRef.Single)?.id,
            groupId = (conversation as? ConversationRef.Group)?.id,
        ).also { mDao.insertConversationState(it) }

    /**
     * 创建独占运行并冻结当前提交时钟；角色与实际人设必须属于当前会话。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param characterId 当前角色的主键。
     * @param personaId 实际使用的用户人设主键。
     * @param batchId 关联同一批群聊发言的标识。
     * @param retryOf 失败收尾后的历史版本，只允许未发生变化的会话重试。
     * @return 绑定新运行和会话版本的执行令牌。
     */
    suspend fun start(
        conversation: ConversationRef,
        characterId: Long,
        personaId: Long,
        batchId: String? = null,
        retryOf: AgentRetryPoint? = null,
    ): AgentExecutionToken = mDatabase.withTransaction {
        val settings = settings(conversation)
        if (!settings.enabled || mDao.activeRun(conversation.key) != null) throw AgentAuthorizationException()
        validateIdentity(conversation, settings, characterId, personaId)
        val state = ensureConversationState(conversation)
        val fingerprint = fingerprint(conversation)
        // 重试只能接续失败时的会话，校验通过后才推进世代。
        if (retryOf != null) {
            val sameRun =
                retryOf.conversation == conversation && retryOf.executionEpoch == state.executionEpoch
            if (!sameRun || retryOf.historyFingerprint != fingerprint) throw AgentAuthorizationException()
        }
        val epoch = state.executionEpoch + 1
        mDao.updateConversationState(state.copy(executionEpoch = epoch))
        val now = System.currentTimeMillis()
        val run = AgentRun(
            id = UUID.randomUUID().toString(),
            batchId = batchId,
            conversationKey = conversation.key,
            activeConversationKey = conversation.key,
            characterId = characterId,
            personaId = personaId,
            historyFingerprint = fingerprint,
            executionEpoch = epoch,
            createdAt = now,
            updatedAt = now,
        )
        mDao.insertRun(run)
        AgentExecutionToken(conversation, run.id, fingerprint, epoch)
    }

    /**
     * 分配低频步骤，协议 requestId 的唯一约束防止重复账本条目。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param kind 本次记账的运行步骤类型。
     * @param requestId 关联模型请求与步骤记录的标识。
     * @return 本次追加的步骤主键。
     */
    suspend fun appendStep(
        token: AgentExecutionToken,
        kind: String,
        requestId: String? = null
    ): Long = mDatabase.withTransaction {
        checkAuthorized(token)
        insertStep(token.runId, kind, requestId)
    }

    /** 在调用方的授权事务内分配序号，将预估成本与步骤一并写入。 */
    private suspend fun insertStep(
        runId: String,
        kind: String,
        requestId: String? = null,
        estimatedTokens: Long = 0,
    ): Long {
        require(
            kind in setOf(
                AgentStepType.Model,
                AgentStepType.Tools,
                AgentStepType.Compaction
            )
        ) { "Invalid agent step kind" }
        // 在同一事务中分配序号并登记本次预占，失败时与运行账本一起回滚。
        return mDao.insertStep(
            AgentStep(
                runId = runId,
                ordinal = mDao.nextStepOrdinal(runId),
                kind = kind,
                requestId = requestId,
                estimatedTokens = estimatedTokens,
                createdAt = System.currentTimeMillis(),
            )
        )
    }

    /**
     * 校验当前运行和工具授权；对回放同样检查停用与版本收紧。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param definition 派发前需要复核的工具契约。
     */
    suspend fun authorizeTool(token: AgentExecutionToken, definition: ToolAuthorization) =
        mDatabase.withTransaction {
            checkAuthorizedTool(token, definition)
            Unit
        }

    /** 在调用方事务内核验运行和当前策略，供同次派发、回放或提交复用。 */
    private suspend fun checkAuthorizedTool(
        token: AgentExecutionToken,
        definition: ToolAuthorization,
    ): Pair<AgentRun, AgentPolicy> {
        val run = checkAuthorized(token, verifyHistory = true)
        val policy = policy()
        if (!toolPermissions(policy).allows(definition)) throw AgentAuthorizationException()
        return run to policy
    }

    /**
     * 副作用之前持久化派发标记，同一 Prepared 调用仅允许一个执行者取得资格。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param invocationId 本次工具调用的唯一标识。
     * @param definition 派发前需要复核的工具契约。
     * @param externalWrite 通过准备、确认和预算检查，即将执行外部写入。仅登记准备错误时保持关闭。
     */
    suspend fun dispatchInvocation(
        token: AgentExecutionToken,
        invocationId: String,
        definition: ToolAuthorization,
        externalWrite: Boolean = false,
    ) = mDatabase.withTransaction {
        val (run, _) = checkAuthorizedTool(token, definition)
        val invocation = requireNotNull(mDao.invocation(invocationId))
        check(invocation.runId == token.runId && invocation.state == ToolInvocationState.Prepared) { "Tool invocation is not prepared" }
        check(run.state != AgentRunState.WaitingForUser) { "Agent run is awaiting user" }
        mDao.updateInvocation(
            invocation.copy(
                state = ToolInvocationState.Dispatching,
                writeDisposition = if (externalWrite) EXTERNAL_WRITE_DISPATCHED else null,
            )
        )
    }

    /**
     * 用户明确确认后重新准备本地写入或外部调用。此入口只能由用户操作调用。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param invocationId 本次工具调用的唯一标识。
     */
    suspend fun confirmInvocation(token: AgentExecutionToken, invocationId: String) =
        mDatabase.withTransaction {
            // 复核运行授权并限定仅确认类等待状态可转为已授权待派发。
            val run = checkAuthorized(token, verifyHistory = true)
            val invocation = requireNotNull(mDao.invocation(invocationId))
            check(
                invocation.runId == run.id && invocation.state == ToolInvocationState.AwaitingUser &&
                    invocation.awaitingKind in setOf(
                    ToolUserRequestKind.ExternalReadConfirmation.name,
                    ToolUserRequestKind.ExternalWriteConfirmation.name,
                    ToolUserRequestKind.LocalWriteConfirmation.name
                )
            ) { "Tool invocation is not awaiting confirmation" }
            // 保留等待检查点供执行器核对原始提案，实际派发结果将覆盖该槽位。
            mDao.updateInvocation(
                invocation.copy(
                    state = ToolInvocationState.Prepared,
                    confirmationGranted = true,
                )
            )
            mDao.updateRun(
                run.copy(
                    state = AgentRunState.ExecutingTools,
                    expiresAt = null,
                    updatedAt = System.currentTimeMillis()
                )
            )
        }

    /**
     * 原子取得客户端调用的执行权，返回已有记录时绝不再次执行处理器。
     *
     * @param invocation 已绑定定义、参数指纹与客户端序号的调用记录。
     * @param token 绑定会话与运行版本的执行令牌。
     * @param definition 派发前需要复核的工具契约。
     * @return 此次调用的派发或复用决定。
     */
    suspend fun claimInvocation(
        token: AgentExecutionToken,
        invocation: ToolInvocation,
        definition: ToolAuthorization
    ): ToolInvocationClaim = mDatabase.withTransaction {
        val (run, policy) = checkAuthorizedTool(token, definition)
        val context = ToolExecutionContext(
            token,
            invocation.stepId,
            invocation.id,
            requireNotNull(run.characterId),
            requireNotNull(run.personaId)
        )
        val previous = mDao.invocation(invocation.id)
        if (previous != null) {
            require(
                previous.runId == invocation.runId && previous.stepId == invocation.stepId && previous.ordinal == invocation.ordinal &&
                    previous.toolId == invocation.toolId && previous.contractVersion == invocation.contractVersion &&
                    previous.definitionDigest == invocation.definitionDigest && previous.argumentsDigest == invocation.argumentsDigest
            ) { "Tool invocation identity mismatch" }
            return@withTransaction ToolInvocationClaim(previous, false, context, policy)
        }
        check(run.state != AgentRunState.WaitingForUser) { "Agent run is awaiting user" }
        // 已有调用的回放不额外计数；全新调用在派发前消耗额度。
        if (run.toolCalls >= policy.maxToolCalls) throw ToolPreparationException(ToolErrorCode.TOOL_CALL_LIMIT)
        mDao.insertInvocation(invocation)
        mDao.updateRun(
            run.copy(
                toolCalls = run.toolCalls + 1,
                updatedAt = System.currentTimeMillis()
            )
        )
        ToolInvocationClaim(invocation, true, context, policy)
    }

    /**
     * 保存结果引用并原子执行本地变更；文件载荷必须由调用方在事务外预先发布。
     *
     * @param commit 仅执行短时本地数据库操作，禁止网络、文件 IO、等待和长计算。
     * @param token 绑定会话与运行版本的执行令牌。
     * @param invocationId 本次工具调用的唯一标识。
     * @param definition 派发前需要复核的工具契约。
     * @param payload 用于后续恢复的结构化载荷。
     * @param state 当前调用的结算状态。
     * @param writeDisposition 本次写入的处置方式。
     * @param awaitingKind 等待用户输入或确认的类型。
     * @param displaySummary 允许在运行记录中显示的简要说明。
     */
    suspend fun completeInvocation(
        token: AgentExecutionToken,
        invocationId: String,
        definition: ToolAuthorization,
        payload: JsonObject,
        state: ToolInvocationState,
        writeDisposition: String?,
        awaitingKind: String? = null,
        displaySummary: String? = null,
        commit: suspend () -> Unit = {},
    ) {
        val checkpoint = CheckpointCipher.seal(token.runId, invocationId, payload)
        mDatabase.withTransaction {
            val (run, _) = checkAuthorizedTool(token, definition)
            val invocation = requireNotNull(mDao.invocation(invocationId))
            check(
                invocation.runId == token.runId && (invocation.state == ToolInvocationState.Dispatching ||
                    (invocation.state == ToolInvocationState.Prepared && (state == ToolInvocationState.AwaitingUser || definition.isLocalRead)))
            ) { "Tool invocation is not dispatching" }
            require(
                state in setOf(
                    ToolInvocationState.Completed,
                    ToolInvocationState.Failed,
                    ToolInvocationState.AwaitingUser
                )
            ) { "Invalid tool completion state" }
            // 处理器写入与完成标记同一事务，取消或冲突时整批回滚。
            mDao.saveCheckpoint(checkpoint)
            commit()
            // 恢复确认时若源版本已变，准备阶段即被拒绝，不会再进入正文的提案循环。
            val confirmationConflict = definition.writesMemory && invocation.confirmationGranted &&
                state == ToolInvocationState.Failed &&
                payload.getAsJsonObject("result")?.get("code")?.asString in setOf(
                ToolErrorCode.MEMORY_REVISION_CONFLICT, ToolErrorCode.MEMORY_NOT_VISIBLE
            )
            mDao.updateInvocation(
                invocation.copy(
                    state = state,
                    proposalOutcome = if (confirmationConflict) ProposalOutcome.Conflict.name else invocation.proposalOutcome,
                    // 已确认失败的调用清除派发标记，外部成功不冒充本地已提交的提案。
                    writeDisposition = if (state == ToolInvocationState.Completed) {
                        invocation.writeDisposition ?: writeDisposition
                    } else null,
                    awaitingKind = awaitingKind,
                    displaySummary = displaySummary?.takeUnless { definition.external }?.trim()
                        ?.take(240),
                    completedAt = System.currentTimeMillis()
                )
            )
            val updatedRun = when {
                definition.external && (state == ToolInvocationState.Completed || (definition.toolId.startsWith(
                    "mcp."
                ) && state == ToolInvocationState.Failed)) -> run.copy(
                    untrustedExternalOutput = true
                )

                state == ToolInvocationState.AwaitingUser -> {
                    val now = System.currentTimeMillis()
                    run.copy(
                        state = AgentRunState.WaitingForUser,
                        expiresAt = now + 86_400_000,
                        updatedAt = now
                    )
                }

                else -> return@withTransaction
            }
            mDao.updateRun(updatedRun)
        }
    }

    /**
     * 将未决派发标记为结果未知；不确定时宁可终止，也不重复掷骰或写入。
     *
     * @param invocationId 本次工具调用的唯一标识。
     */
    suspend fun markUnknown(invocationId: String) = mDatabase.withTransaction {
        val invocation = mDao.invocation(invocationId) ?: return@withTransaction
        if (invocation.state == ToolInvocationState.Dispatching) mDao.updateInvocation(
            invocation.copy(
                state = ToolInvocationState.UnknownOutcome
            )
        )
    }

    /**
     * 在同一短事务执行消息/状态提交并推进运行自身的历史时钟。
     *
     * @param commit 已清洗、已计量的数据库变更，禁止网络及文件 IO。
     * @param token 绑定会话与运行版本的执行令牌。
     * @return 提交后的新令牌，群聊下一成员必须使用此令牌。
     */
    suspend fun commitAuthorized(
        token: AgentExecutionToken,
        commit: suspend () -> Unit
    ): AgentExecutionToken = mDatabase.withTransaction {
        checkAuthorized(token, verifyHistory = true)
        // 本次提交自身触发的历史时钟变更要回写给后续角色运行。
        commit()
        val historyFingerprint = fingerprint(token.conversation)
        mDao.updateRun(
            requireNotNull(mDao.run(token.runId)).copy(
                historyFingerprint = historyFingerprint,
                updatedAt = System.currentTimeMillis()
            )
        )
        token.copy(historyFingerprint = historyFingerprint)
    }

    /**
     * 完成最终回复并释放会话归属，确保进程在提交边界退出时可读到一致的终态。
     * @param token 当前会话和历史的执行令牌。
     * @param commit 短事务内保存完整正文及关联变更，返回正文消息 ID。
     */
    internal suspend fun completeReply(
        token: AgentExecutionToken,
        commit: suspend () -> Long,
    ) = mDatabase.withTransaction {
        val run = checkAuthorized(token, verifyHistory = true)
        val messageId = commit()
        mDao.interrupt(
            run.copy(messageId = messageId, historyFingerprint = fingerprint(token.conversation)),
            AgentRunState.Completed
        )
    }

    /**
     * 停止先递增世代并释放归属，迟到回调不能提交；Job 取消由运行管理器负责。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    suspend fun revoke(conversation: ConversationRef) = mDatabase.withTransaction {
        val state = ensureConversationState(conversation)
        mDao.updateConversationState(state.copy(executionEpoch = state.executionEpoch + 1))
        revokeActive(conversation, AgentRunState.Cancelled)
    }

    /**
     * 在正文提交事务中记录已核验的提案结果。
     *
     * @param runId 正在提交正文的运行 ID。
     * @param invocationIds 对应同一提案的调用 ID。
     * @param outcome 最终核验结果。
     */
    internal suspend fun resolveProposals(
        runId: String,
        invocationIds: List<String>,
        outcome: ProposalOutcome,
    ) {
        mDao.resolveProposals(runId, invocationIds, outcome.name)
    }

    /**
     * 先独立提交撤权，再在另一短事务中挽救合法 partial，挽救失败不能恢复旧授权。
     * @param conversation 需要停止的单聊或群聊。
     * @param partialToken 只来自已明确禁工具的收尾请求，其他阶段为空。
     * @param terminal 停止或失败的终态。
     * @param outcome 需要保留的稳定失败代码。
     * @param persistPartial 已完成清洗的本地正文变更，禁止 IO 或提案提交。
     * @return 撤权后的重试版本，含实际保存的片段主键。归属或历史变化时返回空。
     */
    suspend fun revokeWithPartial(
        conversation: ConversationRef,
        partialToken: AgentExecutionToken?,
        terminal: AgentRunState = AgentRunState.Cancelled,
        outcome: String? = null,
        persistPartial: suspend () -> Long?
    ): AgentRetryPoint? {
        // 撤权前复核片段归属，仅将通过校验的运行和新世代交给保存事务。
        val proof = mDatabase.withTransaction {
            val run = mDao.activeRun(conversation.key) ?: return@withTransaction null
            if (partialToken != null && partialToken.runId != run.id) return@withTransaction null
            val authorized = partialToken?.takeIf { it.runId == run.id }
                ?.let { token ->
                    runCatching {
                        checkAuthorized(
                            token,
                            verifyHistory = true
                        )
                    }.isSuccess
                } == true
            val state = ensureConversationState(conversation)
            mDao.updateConversationState(state.copy(executionEpoch = state.executionEpoch + 1))
            mDao.interrupt(run.copy(outcomeCode = outcome ?: run.outcomeCode), terminal)
            if (authorized) run to (state.executionEpoch + 1) else null
        } ?: return null
        // 挽救失败不能回滚已经提交的撤权；新消息或新运行出现时放弃旧片段。
        return runCatching {
            mDatabase.withTransaction {
                val (run, epoch) = proof
                val state = mDao.conversationState(conversation.key) ?: return@withTransaction null
                if (mDao.activeRun(conversation.key) != null || state.executionEpoch != epoch ||
                    fingerprint(conversation) != run.historyFingerprint || !settings(conversation).enabled
                ) return@withTransaction null
                val messageId = persistPartial()
                if (messageId != null) {
                    mDao.updateRun(requireNotNull(mDao.run(run.id)).copy(messageId = messageId))
                }
                // 片段改变了历史。必须在同一事务内固定版本，防止把之后的编辑误认成本轮输出。
                AgentRetryPoint(
                    conversation = conversation,
                    executionEpoch = epoch,
                    historyFingerprint = if (messageId == null) run.historyFingerprint else fingerprint(
                        conversation
                    ),
                    partialMessageId = messageId,
                )
            }
        }.getOrNull()
    }

    /** 全库替换前撤销全部资格，不依赖页面存活。 */
    suspend fun revokeAll() = mDatabase.withTransaction {
        mDao.activeRuns().forEach { run -> mDao.cancelActiveRun(run) }
    }

    /**
     * 冷启动回收非等待运行，等待超过一天同样过期；调用者应在后台协程执行。
     *
     * @param now 判断等待期限的当前时间戳。
     */
    suspend fun recoverInterrupted(now: Long = System.currentTimeMillis()) =
        mDatabase.withTransaction {
            // 旧版本可能在正文和任务终态的两次提交之间退出，此时正文已经完整保存。
            mDao.activeRuns().forEach { run ->
                when {
                    run.state == AgentRunState.Committing && run.messageId != null ->
                        mDao.interrupt(run, AgentRunState.Completed)

                    run.state != AgentRunState.WaitingForUser ->
                        mDao.interrupt(run, AgentRunState.Interrupted)

                    run.expiresAt == null || run.expiresAt <= now ->
                        mDao.interrupt(run, AgentRunState.Expired)
                }
            }
        }

    /**
     * 完成或失败收尾并释放会话归属。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param state 目标运行状态。
     */
    suspend fun finish(token: AgentExecutionToken, state: AgentRunState) =
        mDatabase.withTransaction {
            require(state.isTerminal) { "Expected terminal agent state" }
            val run = checkAuthorized(token)
            mDao.interrupt(run, state)
        }

    /**
     * 仅撤销仍归属于旧运行的执行权；历史冲突后也不能遗留锁死的占有者。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param state 目标运行状态。
     * @param outcome 本次操作的最终处理结果。
     */
    suspend fun abortOwned(
        token: AgentExecutionToken,
        state: AgentRunState,
        outcome: String? = null
    ) =
        mDatabase.withTransaction {
            val run = mDao.run(token.runId) ?: return@withTransaction
            if (run.activeConversationKey != token.conversation.key) return@withTransaction
            mDao.interrupt(run.copy(outcomeCode = outcome ?: run.outcomeCode), state)
        }

    /**
     * 等待超时独立于冷启动回收，不能误中止同进程仍在执行的网络请求。
     *
     * @param now 判断等待期限的当前时间戳。
     */
    suspend fun expireWaiting(now: Long = System.currentTimeMillis()) = mDatabase.withTransaction {
        mDao.activeRuns()
            .filter { it.state == AgentRunState.WaitingForUser && (it.expiresAt ?: 0) <= now }
            .forEach { mDao.interrupt(it, AgentRunState.Expired) }
    }

    /**
     * 按实际人设查找活动会话，包含绑定 FOLLOW_DEFAULT 时解析得到的身份。
     *
     * @param personaId 实际使用的用户人设主键。
     * @return 使用该人设且仍有活动运行的会话。
     */
    suspend fun activeForPersona(personaId: Long): List<ConversationRef> =
        mDao.activeRuns().filter { it.personaId == personaId }.map { run ->
            val id = run.conversationKey.substringAfter('/').toLong()
            if (run.conversationKey.startsWith("single/")) ConversationRef.Single(id) else ConversationRef.Group(
                id
            )
        }

    /**
     * 角色删除也会移除群成员关系，在同一群发言的其他运行同样需要先停止。
     *
     * @param ids 目标角色的主键集合。
     * @return 受这些角色变更影响的活动会话。
     */
    suspend fun activeForCharacters(ids: List<Long>): List<ConversationRef> =
        mDao.activeRuns().mapNotNull { run ->
            val id = run.conversationKey.substringAfter('/').toLong()
            if (run.conversationKey.startsWith("single/")) ConversationRef.Single(id)
                .takeIf { run.characterId in ids }
            else ConversationRef.Group(id).takeIf {
                mDatabase.getGroupChatMemberDao().getMembers(id).any { it.characterId in ids }
            }
        }

    /**
     * 获取运行摘要，恢复和任务卡不依赖调试日志。
     *
     * @param runId 所属运行的唯一标识。
     * @return 指定运行的元数据，不存在时为空。
     */
    suspend fun get(runId: String): AgentRun? = mDao.run(runId)

    /**
     * 查询当前会话占有者，包括持久化等待状态。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 仍持有会话执行权的运行，空闲时为空。
     */
    suspend fun active(conversation: ConversationRef): AgentRun? = mDao.activeRun(conversation.key)

    /**
     * 获取当前运行的步骤摘要。
     *
     * @param runId 所属运行的唯一标识。
     * @return 当前运行的有序步骤记录。
     */
    suspend fun steps(runId: String): List<AgentStep> = mDao.steps(runId)

    /**
     * 按运行身份有序分批读取明细，避免超过 SQLite 绑定参数上限。
     *
     * @param runIds 需要批量读取的运行标识集合。
     * @return 所选运行的步骤明细。
     */
    suspend fun stepsForRuns(runIds: List<String>): List<AgentStep> =
        runIds.toSortedSet().chunked(500).flatMap { mDao.stepsForRuns(it) }

    /**
     * 获取用于恢复的有序调用索引，不返回原始参数。
     *
     * @param runId 所属运行的唯一标识。
     * @return 当前运行的工具调用明细。
     */
    suspend fun invocations(runId: String): List<ToolInvocation> = mDao.invocations(runId)

    /**
     * 按运行身份有序分批读取明细，避免超过 SQLite 绑定参数上限。
     *
     * @param runIds 需要批量读取的运行标识集合。
     * @return 所选运行的工具调用记录。
     */
    suspend fun invocationsForRuns(runIds: List<String>): List<ToolInvocation> =
        runIds.toSortedSet().chunked(500).flatMap { mDao.invocationsForRuns(it) }

    /**
     * 仅提取可见历史中仍获授权的内置调用，提问、工具发现及外部资料没有跨轮投影。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param characterId 当前角色的主键。
     * @param personaId 实际使用的用户人设主键。
     * @param messageIds 对应回复的消息主键集合。
     * @return 匹配所选回复和工具范围的近期调用记录。
     */
    internal suspend fun recentReplyInvocations(
        token: AgentExecutionToken,
        characterId: Long,
        personaId: Long,
        messageIds: List<Long>,
    ): List<ToolInvocation> {
        // 限定已授权工具和当前回复范围，空集合不能退化成全表查询。
        val enabled =
            (enabledTools(policy()) intersect mDefaultToolIds) - setOf(
                "ask_user",
                "tool_search",
                "wait",
                "get_current_time"
            )
        if (messageIds.isEmpty() || enabled.isEmpty()) return emptyList()
        return mDao.recentReplyInvocations(
            token.conversation.key,
            messageIds,
            characterId,
            personaId,
            enabled.toList()
        )
    }

    /**
     * 复核资格后更新低频阶段。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param state 目标运行状态。
     */
    suspend fun transition(token: AgentExecutionToken, state: AgentRunState) =
        mDatabase.withTransaction {
            val run = checkAuthorized(token)
            require(!state.isTerminal && state != AgentRunState.WaitingForUser) { "Invalid execution transition" }
            mDao.updateRun(
                run.copy(
                    state = state,
                    updatedAt = System.currentTimeMillis(),
                    expiresAt = null
                )
            )
        }

    /**
     * 冻结计划和授权复核共用一个事务，失败时仍可读取上一份完整计划。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param payload 用于后续恢复的结构化载荷。
     */
    suspend fun checkpoint(token: AgentExecutionToken, payload: JsonObject) {
        val row = CheckpointCipher.seal(token.runId, "", payload)
        mDatabase.withTransaction {
            checkAuthorized(token)
            mDao.saveCheckpoint(row)
        }
    }

    /**
     * 从一致的快照读取载荷，再在事务外用本机密钥解密。空槽代表冻结的运行计划。
     *
     * @param runId 所属运行的唯一标识。
     * @param slot 运行内的检查点槽位。
     * @return 解密后的检查点内容，尚未保存时为空。
     */
    suspend fun readCheckpoint(runId: String, slot: String = ""): JsonObject? {
        val bytes = mDatabase.withTransaction {
            val output = ByteArrayOutputStream()
            val chunkSize = 256 * 1024
            do {
                val chunk = mDao.checkpointChunk(runId, slot, output.size() + 1, chunkSize)
                    ?: return@withTransaction null
                if (output.size() + chunk.size > CheckpointCipher.MAX_BYTES + 28) return@withTransaction null
                output.write(chunk)
            } while (chunk.size == chunkSize)
            output.toByteArray()
        } ?: return null
        return CheckpointCipher.open(runId, slot, bytes)
    }

    /**
     * 预占唯一请求及估算额度，失败或取消不退还已可能消耗的成本。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param requestId 关联模型请求与步骤记录的标识。
     * @param estimate 本次请求预占的 Token 数。
     * @param compaction 是否属于历史压缩请求。
     * @return 已预占请求成本的步骤主键。
     */
    suspend fun reserveRequest(
        token: AgentExecutionToken,
        requestId: String,
        estimate: Long,
        compaction: Boolean
    ): Long = mDatabase.withTransaction {
        // 主动耗时只决定是否继续工具，正文仍须满足单次运行和群聊的请求数与 Token 限额。
        val run = checkAuthorized(token, verifyHistory = true)
        val policy = policy()
        if (run.modelRequests >= policy.maxModelRequests || run.totalTokens + estimate > policy.maxTotalTokens) {
            throw AgentCostLimitException()
        }
        if (token.conversation is ConversationRef.Group && run.batchId != null) {
            val batch = batchUsage(run)
            if (batch.requests >= policy.maxGroupModelRequests || batch.tokens + estimate > policy.maxGroupTotalTokens) {
                throw AgentCostLimitException(group = true)
            }
        }
        // 写入步骤并预先累加估算成本，防止失败重试绕过限额。
        val step = insertStep(
            runId = token.runId,
            kind = if (compaction) AgentStepType.Compaction else AgentStepType.Model,
            requestId = requestId,
            estimatedTokens = estimate,
        )
        mDao.updateRun(
            run.copy(
                modelRequests = run.modelRequests + 1,
                totalTokens = run.totalTokens + estimate
            )
        )
        step
    }

    /**
     * 成功请求按实际或同源估算核销一次，重复完成不能重复记账。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param stepId 本次需要结算的步骤主键。
     * @param tokens 本次请求计入的 Token 数。
     * @param activeMillis 应计入执行配额的活跃时长，单位为毫秒。
     * @param outcomeCode 用于记录调用结果的稳定分类码。
     */
    suspend fun completeRequest(
        token: AgentExecutionToken,
        stepId: Long,
        tokens: Long,
        activeMillis: Long,
        outcomeCode: String = "completed",
    ) = mDatabase.withTransaction {
        // 校验账本数值及步骤归属，已完成步骤直接幂等返回。
        require(tokens >= 0 && activeMillis >= 0) { "Invalid request accounting" }
        val run = checkAuthorized(token)
        val step = requireNotNull(mDao.step(stepId))
        require(step.runId == token.runId) { "Invalid request step owner" }
        if (step.completedAt != null) return@withTransaction
        // 用实际用量替换预占估算值并累计主动耗时。
        mDao.updateStep(
            step.copy(
                completedAt = System.currentTimeMillis(),
                actualTokens = tokens,
                outcomeCode = outcomeCode
            )
        )
        mDao.updateRun(
            run.copy(
                totalTokens = (run.totalTokens - step.estimatedTokens + tokens).coerceAtLeast(
                    0
                ), activeMillis = run.activeMillis + activeMillis
            )
        )
    }

    /**
     * 群聊外层调度从已持久化的成员账本累加主动耗时，不计入等待回答的时间。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param batchId 关联同一批群聊发言的标识。
     * @return 整批发言累计的活跃毫秒数。
     */
    suspend fun groupBatchActiveMillis(conversation: ConversationRef.Group, batchId: String): Long =
        mDao.batchRuns(batchId, conversation.key).sumOf { it.activeMillis }

    /**
     * 群聊成员共用同一批次账本，收尾请求也需为其他成员已耗额度留出空间。
     *
     * @param run 当前发言已读取的运行快照。
     * @return 批次已用请求数、Token 总数和活跃毫秒数。
     */
    internal suspend fun batchUsage(run: AgentRun): AgentBatchUsage {
        val batch = run.batchId?.let { mDao.batchRuns(it, run.conversationKey) }.orEmpty()
        return AgentBatchUsage(
            requests = batch.sumOf { it.modelRequests },
            tokens = batch.sumOf { it.totalTokens },
            activeMillis = batch.sumOf { it.activeMillis }
        )
    }

    /**
     * 工具轮次也计入根运行限额，不因用户等待和恢复而重置。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @return 当前工具轮对应的步骤主键。
     */
    suspend fun beginTools(token: AgentExecutionToken): Long = mDatabase.withTransaction {
        val run = checkAuthorized(token)
        val policy = policy()
        if (!(run.toolRounds < policy.maxToolRounds)) throw AgentCostLimitException()
        mDao.updateRun(
            run.copy(
                state = AgentRunState.ExecutingTools,
                toolRounds = run.toolRounds + 1
            )
        )
        insertStep(token.runId, AgentStepType.Tools)
    }

    /**
     * 整批工具均返回结果后完成步骤，用户等待与恢复不会重复创建或提前结束步骤。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param stepId 本次需要结算的步骤主键。
     */
    suspend fun completeTools(token: AgentExecutionToken, stepId: Long) =
        mDatabase.withTransaction {
            checkAuthorized(token)
            val step = requireNotNull(mDao.step(stepId))
            require(step.runId == token.runId && step.kind == AgentStepType.Tools) { "Invalid tool step owner" }
            if (step.completedAt == null) mDao.updateStep(
                step.copy(
                    completedAt = System.currentTimeMillis(),
                    outcomeCode = "completed"
                )
            )
        }

    /**
     * 保存可展示的稳定终止原因，避免把协议载荷或异常原文写入任务卡。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param code 不含原始载荷的结果分类码。
     */
    suspend fun noteOutcome(token: AgentExecutionToken, code: String) = mDatabase.withTransaction {
        val run = checkAuthorized(token)
        mDao.updateRun(run.copy(outcomeCode = code))
    }

    /**
     * 工具耗时计入主动执行时间，等待用户不计入该账本。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param elapsed 本次累计的活跃毫秒数。
     */
    suspend fun addActiveTime(token: AgentExecutionToken, elapsed: Long) =
        mDatabase.withTransaction {
            val run = checkAuthorized(token)
            mDao.updateRun(run.copy(activeMillis = run.activeMillis + elapsed.coerceAtLeast(0)))
        }

    /**
     * 本机等待恢复重建令牌后仍须通过完整授权校验。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 重新授权后的执行令牌。
     * @throws AgentAuthorizationException 运行已失去授权或历史已变更时抛出。
     */
    suspend fun resumeToken(conversation: ConversationRef): AgentExecutionToken =
        mDatabase.withTransaction {
            val run = mDao.activeRun(conversation.key) ?: throw AgentAuthorizationException()
            val token = AgentExecutionToken(
                conversation,
                run.id,
                run.historyFingerprint,
                run.executionEpoch
            )
            checkAuthorized(token)
            if (fingerprint(conversation) == token.historyFingerprint) return@withTransaction token

            // 已持久化的旧提问可能在历史改变后才恢复。先提交撤权，再向调用方报告失败。
            if (run.state == AgentRunState.WaitingForUser) mDao.cancelActiveRun(run)
            null
        } ?: throw AgentAuthorizationException()

    /**
     * 用户输入完成后更新调用结果引用，提问答案不能授予写入确认。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param invocationId 本次工具调用的唯一标识。
     * @param payload 用于后续恢复的结构化载荷。
     * @param declined 用户是否拒绝本次确认请求。
     * @param publish 需要公开回答时在事务中写入群消息的操作。
     * @return 更新后的令牌和可选的公开回答消息主键。
     */
    suspend fun answerInput(
        token: AgentExecutionToken,
        invocationId: String,
        payload: JsonObject,
        declined: Boolean = false,
        publish: (suspend () -> Long)? = null,
    ): Pair<AgentExecutionToken, Long?> {
        if (declined) {
            val encodedResult = payload.getAsJsonObject("result")
            require(
                publish == null &&
                    ToolResultCodec.isRecoverableError(
                        encodedResult,
                        ToolErrorCode.USER_DECLINED
                    ) &&
                    !payload.has("proposal")
            )
        }
        require(publish == null || token.conversation is ConversationRef.Group)
        val checkpoint = CheckpointCipher.seal(token.runId, invocationId, payload)
        return mDatabase.withTransaction {
            // 仅允许普通输入类型的等待调用写回用户回答，防止绕过确认机制。
            val run = checkAuthorized(token, verifyHistory = true)
            val invocation = requireNotNull(mDao.invocation(invocationId))
            check(invocation.runId == token.runId && invocation.state == ToolInvocationState.AwaitingUser && (if (declined) invocation.awaitingKind in ToolUserRequestKind.entries.filterNot { it == ToolUserRequestKind.Input }
                .map { it.name } else invocation.awaitingKind == ToolUserRequestKind.Input.name)) { "Invocation is not awaiting input" }
            // 标记该调用已完成并切回工具执行阶段，清除等待过期时间。
            mDao.saveCheckpoint(checkpoint)
            mDao.updateInvocation(
                invocation.copy(
                    state = ToolInvocationState.Completed,
                    completedAt = System.currentTimeMillis()
                )
            )
            val messageId = publish?.invoke()
            val version = fingerprint(token.conversation)
            mDao.updateRun(
                run.copy(
                    state = AgentRunState.ExecutingTools,
                    expiresAt = null,
                    historyFingerprint = version
                )
            )
            token.copy(historyFingerprint = version) to messageId
        }
    }

    /**
     * 解析策略授权的稳定工具 ID，供请求、执行和本地提案提交共用。
     *
     * @param policy 待核验的运行策略。
     * @return 合并默认值和策略覆写后启用的工具标识。
     */
    fun enabledTools(policy: AgentPolicy): Set<String> =
        AgentPolicyValidator.enabledTools(policy.toolOverridesJson, mDefaultToolIds)

    /** 从同一策略快照解析工具开关与契约核准。 */
    internal fun toolPermissions(policy: AgentPolicy): AgentToolPermissions =
        AgentToolPermissions(policy, mDefaultToolIds)

    /** 每次提交重新读取全部时钟，界面关闭和历史编辑均可立即撤销旧资格。 */
    private fun fingerprint(conversation: ConversationRef) =
        mDatabase.openHelper.writableDatabase.historyFingerprint(conversation)

    private suspend fun checkAuthorized(
        token: AgentExecutionToken,
        verifyHistory: Boolean = false
    ): AgentRun {
        val settings = settings(token.conversation)
        val run = mDao.run(token.runId) ?: throw AgentAuthorizationException()
        val state =
            mDao.conversationState(token.conversation.key) ?: throw AgentAuthorizationException()
        if (!settings.enabled || verifyHistory && fingerprint(token.conversation) != token.historyFingerprint ||
            state.executionEpoch != token.executionEpoch || run.activeConversationKey != token.conversation.key || run.state.isTerminal ||
            run.state == AgentRunState.Cancelling || run.historyFingerprint != token.historyFingerprint ||
            run.executionEpoch != token.executionEpoch
        ) throw AgentAuthorizationException()
        if (run.state == AgentRunState.WaitingForUser && (run.expiresAt == null || run.expiresAt <= System.currentTimeMillis())) throw AgentAuthorizationException()
        // 人设删除、默认人设切换及成员移除也会让旧运行失效。
        validateIdentity(
            token.conversation,
            settings,
            run.characterId ?: throw AgentAuthorizationException(),
            run.personaId ?: throw AgentAuthorizationException()
        )
        return run
    }

    /** 校验当前实际人设与发言角色，不信任过期的默认指针或群成员快照。 */
    private suspend fun validateIdentity(
        conversation: ConversationRef,
        settings: Settings,
        characterId: Long,
        personaId: Long
    ) {
        // FOLLOW_DEFAULT 在执行时重新解析，默认身份变化不能沿用旧权限。
        val personas = mDatabase.getUserPersonaDao()
        val actual = if (settings.personaId == UserPersona.FOLLOW_DEFAULT) {
            personas.active()
        } else {
            personas.find(settings.personaId)
        }
        if (actual?.id != personaId) throw AgentAuthorizationException()
        val visible = when (conversation) {
            is ConversationRef.Single -> settings.characterId == characterId
            is ConversationRef.Group -> mDatabase.getGroupChatMemberDao()
                .getMembers(conversation.id).any { it.characterId == characterId }
        }
        if (!visible) throw AgentAuthorizationException()
    }

    private data class Settings(
        val enabled: Boolean,
        val personaId: Long,
        val characterId: Long? = null
    )

    private suspend fun settings(conversation: ConversationRef): Settings = when (conversation) {
        is ConversationRef.Single -> mDatabase.getChatSessionDao().getSessionById(conversation.id)
            ?.let { Settings(it.agentEnabled, it.userPersonaId, it.characterId) }

        is ConversationRef.Group -> mDatabase.getGroupChatSessionDao()
            .getSessionById(conversation.id)
            ?.let { Settings(it.agentEnabled, it.userPersonaId) }
    } ?: throw AgentAuthorizationException()

    private suspend fun revokeActive(conversation: ConversationRef, state: AgentRunState) {
        mDao.activeRun(conversation.key)?.let { mDao.interrupt(it, state) }
    }
}

/**
 * 在用户消息的写入事务内取消旧提问，插入或附件关联失败时同步恢复检查点。
 * - 调用方已持有会话生成权，事务内不再争用运行管理器的命令锁。
 * @param conversation 接收新消息的单聊或群聊。
 */
internal suspend fun AgentRunDao.replaceWaitingForUserMessage(conversation: ConversationRef) {
    val run = activeRun(conversation.key) ?: return
    if (run.state != AgentRunState.WaitingForUser) throw AgentAuthorizationException()
    cancelActiveRun(run)
}

/**
 * 在历史写入事务内撤销依赖旧上下文的提问，写入回滚时保留原检查点。
 * - 正在执行的运行由提交时的授权校验处理，不能在这里撤销。
 * @param conversation 历史实际发生变化的单聊或群聊。
 */
internal suspend fun AgentRunDao.invalidateWaitingForHistoryChange(conversation: ConversationRef) {
    val run = activeRun(conversation.key) ?: return
    if (run.state == AgentRunState.WaitingForUser) cancelActiveRun(run)
}

/**
 * 在静音事务内释放当前提问者的检查点，迟到的回答不能再派发工具。
 *
 * @param groupId 发生静音操作的群聊。
 * @param characterId 被静音的角色。
 */
internal suspend fun AgentRunDao.cancelWaitingForMutedSpeaker(groupId: Long, characterId: Long) {
    val run = activeRun(ConversationRef.Group(groupId).key) ?: return
    if (run.state == AgentRunState.WaitingForUser && run.characterId == characterId) cancelActiveRun(
        run
    )
}

/**
 * 递增世代使迟到的回答失效，再释放当前运行占用。
 * @param run 事务内读取的活动运行。
 */
private suspend fun AgentRunDao.cancelActiveRun(run: AgentRun) {
    val state = requireNotNull(conversationState(run.conversationKey))
    updateConversationState(state.copy(executionEpoch = state.executionEpoch + 1))
    interrupt(run, AgentRunState.Cancelled)
}

/**
 * 终止运行并清理检查点，已派发的调用不能恢复成可重复执行状态。
 * @param run 需要释放会话占用的运行。
 * @param state 本次终止的最终状态。
 */
private suspend fun AgentRunDao.interrupt(run: AgentRun, state: AgentRunState) {
    clearCheckpoints(run.id)
    dispatchingInvocations(run.id)
        .forEach { updateInvocation(it.copy(state = ToolInvocationState.UnknownOutcome)) }
    updateRun(
        run.copy(
            state = state,
            activeConversationKey = null,
            expiresAt = null,
            updatedAt = System.currentTimeMillis()
        )
    )
}
