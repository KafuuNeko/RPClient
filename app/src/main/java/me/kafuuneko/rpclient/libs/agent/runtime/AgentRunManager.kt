package me.kafuuneko.rpclient.libs.agent.runtime

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentRetryPoint
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.tool.ToolInvocationCheckpointCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposedWrite
import me.kafuuneko.rpclient.libs.llm.ToolCallingCapabilityResolver
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.room.entity.EXTERNAL_WRITE_DISPATCHED
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository

/** 等待卡的调用身份与可见选项来自同一运行的本机检查点。 */
data class AgentWaitingQuestion(
    val runId: String,
    val invocationId: String,
    val result: ToolResult.AwaitingUser,
    val allowPublishToGroup: Boolean,
)

/** 进程内运行作用域，不同会话的失败相互隔离。 */
class AgentApplicationScope {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    internal val jobs = MutableStateFlow<Map<ConversationRef, Deferred<*>>>(emptyMap())

    /** 返回运行任务是否仍占用当前会话，包括成员切换期间。 */
    internal fun isRunning(conversation: ConversationRef): Boolean = conversation in jobs.value

    /** 观察应用内执行任务，不为普通聊天创建 Agent 执行器。 */
    internal fun running(conversation: ConversationRef) =
        jobs.map { conversation in it }.distinctUntilChanged()
}

/**
 * 会话运行准入、撤权和等待恢复协调器。
 * - 初始化在后台回收异常中断运行，页面不在主线程等待数据库 IO。
 * - 停止先撤权再取消网络 Job，等待用户的运行不保留协程。
 * - 应用级任务在页面退出后仍占用会话租约，群聊成员切换期间也禁止重入。
 */
class AgentRunManager(
    private val mRuns: AgentRunRepository,
    private val mRuntime: AgentRuntime,
    private val mComposer: AgentPromptComposer,
    private val mCodec: AgentCheckpointCodec,
    private val mProviders: LLMRepository,
    private val mCapabilities: ToolCallingCapabilityResolver,
    private val mActivities: ConversationGenerationActivityRegistry,
    private val mApplication: AgentApplicationScope,
) {
    private val mJobs = mApplication.jobs
    private val mCommands = Mutex()
    private val mInitialization =
        mApplication.scope.async {
            mRuns.recoverInterrupted()
        }

    /**
     * 返回独立工具请求的同源预算检查信息，不影响普通生成的检查器快照。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 最近一次发送的检查快照，未生成或缓存已淘汰时为空。
     */
    fun inspection(conversation: ConversationRef) = mComposer.inspection(conversation)

    /**
     * 将会话任务交给应用作用域。页面可以取消等待结果，显式停止仍通过 [stop] 撤权。
     * @param conversation 本次任务独占的会话。
     * @param execute 只包含领域逻辑的单次回复或群聊批次。
     * @return 已在应用作用域登记的任务，调用方可独立取消等待。
     */
    internal suspend fun <T> startConversation(
        conversation: ConversationRef,
        execute: suspend () -> T,
    ): Deferred<T> {
        mInitialization.await()
        return mCommands.withLock {
            val lease = mActivities.acquire(conversation)
            val task =
                mApplication.scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) { execute() }
            // 先登记任务再启动，退出页面、备份和停止操作始终能找到同一个任务。
            mJobs.update { it + (conversation to task) }
            task.invokeOnCompletion {
                mActivities.release(conversation, lease)
                mJobs.update { jobs -> if (jobs[conversation] == task) jobs - conversation else jobs }
            }
            task.start()
            task
        }
    }

    /**
     * 创建新运行，准备阶段固定输入中的身份、预设和模型配置。
     *
     * @param input 生成入口采集的本轮输入快照。
     * @return 完成时使用的运行计划。
     */
    internal suspend fun run(input: AgentTurnInput): AgentTurnPlan =
        startConversation(input.conversation) { runTurn(input) }.await()

    /** 在已取得会话租约的任务内执行一个发言角色。 */
    internal suspend fun runTurn(input: AgentTurnInput): AgentTurnPlan {
        val resolved = input.withEffectiveModel()
        if (!resolved.provider.isEnabled) throw AgentRuntimeException("provider_disabled")
        mCapabilities.requireSupported(resolved.provider.toConfig())
        // 准入和撤权共用短锁，停止群聊时，下一成员不能在撤权之后才开始写入。
        val token = mCommands.withLock {
            currentCoroutineContext().ensureActive()
            mRuns.start(input.conversation, input.characterId, input.personaId, input.batchId)
                .copy(replacingMessageId = input.replacingMessageId)
        }
        try {
            // 首个检查点冻结本轮请求，模型和工具均在会话租约内执行。
            mRuntime.beginPreview(token, resolved)
            val checkpoint =
                AgentRuntimeCheckpoint(mComposer.prepare(input = resolved, token = token))
            mRuntime.save(token, checkpoint)
            return mRuntime.execute(token, checkpoint)
        } catch (error: Exception) {
            throw failureAfterCleanup(token, error)
        } finally {
            // 成员收尾只释放本轮临时状态，批次仍占用会话租约。
            mRuntime.release(input.conversation)
        }
    }

    /**
     * 接受回答或确认，从已授权的本机快照继续原运行。
     *
     * @param conversation 等待用户的会话。
     * @param answer 普通提问的用户答案。
     * @param confirmed 明确授权确认类工具请求时为 true。
     * @param expectedInvocationId 用户提交时所看到的具体调用，防止旧卡片授权新请求。
     * @param publishToGroup 是否将回答写入群聊历史。
     * @return 续跑完成时实际使用的计划。
     */
    internal suspend fun resume(
        conversation: ConversationRef,
        answer: String,
        confirmed: Boolean,
        publishToGroup: Boolean = false,
        expectedInvocationId: String? = null,
    ): AgentTurnPlan = startConversation(conversation) {
        resumeTurn(conversation, answer, confirmed, publishToGroup, expectedInvocationId)
    }.await()

    /**
     * 用原会话已完成的工具交换补全正文，不重新执行工具。
     * - 先核对租约所属会话，再解码快照，启动时校验人设、历史版本与执行世代。
     * - 重试使用新运行，群聊仍保留原批次累计额度。
     * @param conversation 当前任务占用的会话。
     * @param retry 失败时冻结的历史版本、工具交换和待提交提案。
     * @return 本次回复实际使用的运行计划。
     */
    internal suspend fun retryReply(
        conversation: ConversationRef,
        retry: AgentReplyRetry,
    ): AgentTurnPlan {
        val previous = retry.point
        check(previous.conversation == conversation) { "Retry conversation mismatch" }
        val checkpoint = decodeCheckpoint(conversation, retry.payload)
        check(checkpoint.pending == null && checkpoint.batches.isNotEmpty())
        val input = checkpoint.plan.input
        mCapabilities.requireSupported(input.provider.toConfig())
        // 失败任务已经清理，只有原会话未再推进时才能使用冻结的回答。
        val token = mCommands.withLock {
            currentCoroutineContext().ensureActive()
            mRuns.start(
                conversation = conversation,
                characterId = input.characterId,
                personaId = input.personaId,
                batchId = input.batchId,
                retryOf = previous,
            ).copy(replacingMessageId = input.replacingMessageId)
        }
        try {
            mRuntime.beginPreview(token, input)
            return mRuntime.execute(token, checkpoint, retry = retry)
        } catch (error: Exception) {
            throw failureAfterCleanup(token, error)
        } finally {
            mRuntime.release(conversation)
        }
    }

    /**
     * 在现有会话租约内恢复等待角色，群聊随后可继续原批次。
     * - 先核实等待调用，再持久化回答或确认结果。
     * - 公开回答经正则处理后不符合发送条件时保留原等待。
     * @param conversation 正在等待用户的会话。
     * @param answer 用户填写的原文。
     * @param confirmed 是否确认执行待授权的工具。
     * @param publishToGroup 是否将回答同步发布到群聊。
     * @param expectedInvocationId 页面实际展示的调用标识。
     * @return 恢复后完成的发言计划。
     * @throws InvalidPublicAnswer 公开回答需要修改后重新提交。
     */
    internal suspend fun resumeTurn(
        conversation: ConversationRef,
        answer: String,
        confirmed: Boolean,
        publishToGroup: Boolean,
        expectedInvocationId: String?,
    ): AgentTurnPlan {
        var token: AgentExecutionToken? = null
        try {
            // 重建运行令牌并加载本机检查点，复核供应商能力与配置指纹未漂移。
            var current = mCommands.withLock {
                currentCoroutineContext().ensureActive()
                mRuns.resumeToken(conversation)
            }
            val invocation = mRuns.invocations(current.runId)
                .firstOrNull { it.state == ToolInvocationState.AwaitingUser }
                ?: throw AgentRuntimeException("waiting_call_missing")
            // 迟到的页面操作不接管当前等待，因此失败收尾也不能撤销它。
            if (expectedInvocationId != null && invocation.id != expectedInvocationId) {
                throw AgentRuntimeException("waiting_call_changed")
            }
            token = current
            var checkpoint = load(conversation)
            val provider = checkpoint.plan.input.provider.toConfig()
            mCapabilities.requireSupported(provider)
            mComposer.validatePending(checkpoint, current)
            mRuntime.beginPreview(current, checkpoint.plan.input)
            // 区分普通提问回答与显式确认，回答仅写结果而确认重新打开待派发状态。
            if (invocation.awaitingKind == ToolUserRequestKind.Input.name) {
                val (updated, answered) = answerQuestion(
                    current,
                    invocation.id,
                    checkpoint,
                    answer,
                    publishToGroup
                )
                current = updated
                token = updated
                checkpoint = answered
            } else if (confirmed) {
                mRuns.confirmInvocation(current, invocation.id)
            } else {
                // 玩家拒绝只结束当前工具，角色仍能根据结果继续回复。
                val declined = ToolResult.RecoverableError(
                    ToolErrorCode.USER_DECLINED,
                    hint = "The player declined this action. Continue in character without performing it.",
                )
                val payload = ToolInvocationCheckpointCodec.encode(ToolResultCodec.encode(declined))
                current = mRuns.answerInput(current, invocation.id, payload, declined = true).first
                token = current
            }
            return mRuntime.execute(
                current.copy(replacingMessageId = checkpoint.plan.input.replacingMessageId),
                checkpoint
            )
        } catch (error: InvalidPublicAnswer) {
            // 尚未提交回答，保留原调用和检查点供同一张等待卡再次提交。
            throw error
        } catch (error: Exception) {
            throw token?.let { failureAfterCleanup(it, error) } ?: error
        } finally {
            mRuntime.release(conversation)
        }
    }

    /**
     * 对同一调用原子登记答案及可选的群聊公开消息。
     * @param token 通过调用身份复核的原运行。
     * @param invocationId 等待回答的调用。
     * @param checkpoint 原发言及其群聊队列。
     * @param answer 玩家填写的文字。
     * @param publishToGroup 玩家是否要求把回答加入群聊时间线。
     * @return 提交后的令牌与携带公开消息 ID 的检查点。
     */
    private suspend fun answerQuestion(
        token: AgentExecutionToken, invocationId: String, checkpoint: AgentRuntimeCheckpoint,
        answer: String, publishToGroup: Boolean,
    ): Pair<AgentExecutionToken, AgentRuntimeCheckpoint> {
        require(answer.isNotBlank() && answer.length <= MAX_AGENT_ANSWER_LENGTH) { "Invalid user answer" }
        val input = checkpoint.plan.input
        val canPublish =
            publishToGroup && token.conversation is ConversationRef.Group && input.replacingMessageId == null
        val publicText =
            if (canPublish) mRuntime.preparePublicAnswer(checkpoint.plan, answer) else null
        val payload = mRuns.readCheckpoint(token.runId, invocationId)
            ?: throw AgentRuntimeException("checkpoint_missing")
        val answered = ToolInvocationCheckpointCodec.withAnswer(
            payload = payload,
            answer = publicText ?: answer,
            published = canPublish,
        )
        // 公开回答和其对应的工具结果同事务写入，接下来的成员仍能读取这条消息。
        val (updated, publishedId) = mRuns.answerInput(
            token, invocationId, answered,
            publish = publicText?.let { text -> { mRuntime.publishAnswer(checkpoint.plan, text) } })
        if (publishedId == null) return updated to checkpoint
        val schedule =
            input.groupSchedule.copy(publishedMessageIds = input.groupSchedule.publishedMessageIds + publishedId)
        return updated to checkpoint.copy(
            plan = checkpoint.plan.copy(
                input = input.copy(
                    groupSchedule = schedule
                )
            )
        )
    }

    /** 新回复可以替换旧等待，正在执行的会话由显式停止按钮处理。 */
    internal suspend fun replaceWaiting(conversation: ConversationRef) =
        withContext(Dispatchers.IO) {
            mInitialization.await()
            mCommands.withLock {
                if (conversation in mJobs.value) throw AgentRuntimeException("conversation_busy")
                if (mRuns.active(conversation)?.state == AgentRunState.WaitingForUser) mRuns.revoke(
                    conversation
                )
            }
        }

    /**
     * 先以短事务撤权，随后至多等待五秒本地取消收尾。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 是否存在需要停止的执行任务或等待记录。
     */
    suspend fun stop(conversation: ConversationRef): Boolean = withContext(Dispatchers.IO) {
        mInitialization.await()
        // 同时覆盖尚未开始成员生成的群聊批次和已经持久化的等待状态。
        val (stopped, job) = mCommands.withLock {
            val task = mJobs.value[conversation]
            val active = mRuns.active(conversation) != null
            val partial = mRuntime.partial(conversation)
            mRuns.revokeWithPartial(conversation, partial?.token) {
                partial?.let { mRuntime.persistPartial(it) }
            }
            task?.cancel()
            (active || task != null) to task
        }
        if (job != currentCoroutineContext().job) withTimeoutOrNull(5000) { job?.join() }
        stopped
    }

    /**
     * 在任务准入锁内提交剧情操作，避免群聊成员切换或恢复等待任务时插入历史变更。
     *
     * @param conversation 待修改的会话。
     * @param commit 只执行本地事务，等待任务的身份由事务复核。
     * @return 会话正在生成或事务拒绝变更时返回 false。
     */
    internal suspend fun commitSceneWhenIdle(
        conversation: ConversationRef,
        commit: suspend () -> Boolean,
    ): Boolean {
        mInitialization.await()
        return mCommands.withLock {
            !mApplication.isRunning(conversation) && commit()
        }
    }

    /** 整库替换前终止所有活动运行，包括无人展示的等待状态。 */
    suspend fun stopAll() = withContext(Dispatchers.IO) {
        mInitialization.await()
        val jobs = mCommands.withLock {
            mRuns.revokeAll()
            mJobs.value.values.toList().also { tasks -> tasks.forEach { it.cancel() } }
        }
        withTimeoutOrNull(5000) { jobs.forEach { it.join() } }
    }

    /**
     * 会话删除提交后释放本机预览和请求快照，保留其他会话的检查记录。
     * @param conversation 已停止并删除的单聊或群聊。
     */
    internal fun clearConversation(conversation: ConversationRef) = mRuntime.clear(conversation)

    /** 恢复数据库完成后清理本机旧载荷，避免跨库 ID 碰撞。 */
    suspend fun clearCheckpoints() {
        mRuntime.clear()
        mComposer.clearInspections()
        mComposer.clearTools()
    }

    /**
     * 读取等待问题的可展示投影，不把原始参数与协议续接放入 UI。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 当前待回答的问题或授权请求，无等待时为空。
     */
    suspend fun waiting(conversation: ConversationRef): AgentWaitingQuestion? {
        mInitialization.await()
        mRuns.expireWaiting()
        val run = mRuns.active(conversation)?.takeIf { it.state == AgentRunState.WaitingForUser }
            ?: return null
        val invocation =
            mRuns.invocations(run.id).firstOrNull { it.state == ToolInvocationState.AwaitingUser }
                ?: return null
        val payload = mRuns.readCheckpoint(run.id, invocation.id) ?: return null
        val result =
            ToolInvocationCheckpointCodec.decodeResult(payload) as? ToolResult.AwaitingUser
                ?: return null
        // 群聊普通提问才读取运行快照，冷启动后仍按原轮次判断能否追加公开消息。
        val canPublish =
            if (conversation is ConversationRef.Group && result.kind == ToolUserRequestKind.Input) {
                val checkpoint = mRuns.readCheckpoint(run.id) ?: return null
                !mCodec.isReplacingMessage(checkpoint)
            } else false
        return AgentWaitingQuestion(run.id, invocation.id, result, canPublish)
    }

    /**
     * 获取冻结队列和模板，群聊在恢复当前成员后继续原批次剩余成员。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 通过恢复检查的运行快照。
     */
    internal suspend fun load(conversation: ConversationRef): AgentRuntimeCheckpoint {
        val run = mRuns.active(conversation) ?: throw AgentRuntimeException("run_missing")
        val payload =
            mRuns.readCheckpoint(run.id) ?: throw AgentRuntimeException("checkpoint_missing")
        return decodeCheckpoint(conversation, payload)
    }

    /** 从等待卡或一次性重试快照恢复当前可用的模型与工具配置。 */
    private suspend fun decodeCheckpoint(
        conversation: ConversationRef,
        payload: JsonObject
    ): AgentRuntimeCheckpoint {
        val provider =
            mProviders.getProviderById(mCodec.providerId(payload)) ?: throw AgentRuntimeException(
                "provider_missing"
            )
        val checkpoint = mCodec.decode(payload, provider, conversation)
        mComposer.refreshTools()
        if (checkpoint.plan.input.conversation != conversation) throw AgentRuntimeException("checkpoint_owner_mismatch")
        return checkpoint
    }

    /**
     * 先独立完成撤权与片段保存，再决定是否向页面提供重试。
     * @param token 失败请求所属的运行。
     * @param failure 请求错误，续跑时可能带有已结算的工具交换。
     * @return 携带原位替换目标的重试信息，取消时保留原始异常。
     */
    private suspend fun failureAfterCleanup(
        token: AgentExecutionToken,
        failure: Exception
    ): Exception =
        withContext(NonCancellable + Dispatchers.IO) {
            val error = (failure as? AgentResumeFailure)?.failure ?: failure
            if (error is AgentWaitingForUser) return@withContext error
            val cancelled = error is CancellationException
            val terminal = if (cancelled) AgentRunState.Cancelled else AgentRunState.Failed
            val outcome = when (error) {
                is AgentCostLimitException -> error.code
                is PromptBudgetExceededException -> "context_budget_exceeded"
                else -> null
            }
            // 只允许当前运行挽救片段，迟到的预览不能覆盖其他运行的结果。
            val partial =
                mRuntime.partial(token.conversation)?.takeIf { it.token.runId == token.runId }
            val point = partial?.let {
                mRuns.revokeWithPartial(token.conversation, token, terminal, outcome) {
                    mRuntime.persistPartial(it)
                }
            }
            // 旧库或旧运行的迟到收尾只能终止自身，不能撤销之后启动的新占有者。
            mRuns.abortOwned(token, terminal, outcome)
            if (cancelled) return@withContext error

            // 工具已结算时即使收到过正文也只补全回复，保留回答、提案及已落库的气泡。
            if (failure is AgentResumeFailure && (partial == null || point != null)) {
                val version = point ?: AgentRetryPoint(
                    conversation = token.conversation,
                    executionEpoch = token.executionEpoch,
                    historyFingerprint = token.historyFingerprint,
                )
                return@withContext replyFailure(failure, version)
            }
            // 没有可用的正文快照时，任一步已派发的外部写入都可能被整轮重试再次执行。
            if (outcome == null && mRuns.invocations(token.runId)
                    .any { it.writeDisposition == EXTERNAL_WRITE_DISPATCHED }
            ) {
                return@withContext AgentExternalWriteFailure(error)
            }
            val messageId = point?.partialMessageId ?: return@withContext error
            AgentPartialFailure(messageId, partial.plan.input, error)
        }

    /**
     * 仅将实际落库的片段设为新的替换目标，连续失败时保留上一次的目标。
     * @param failure 已经完成工具交换的模型请求错误。
     * @param point 收尾事务确认的重试版本。
     * @return 只允许重试最终正文的失败快照。
     */
    private fun replyFailure(
        failure: AgentResumeFailure,
        point: AgentRetryPoint,
    ): AgentReplyFailure {
        val checkpoint = failure.checkpoint
        val input = checkpoint.plan.input
        val target = point.partialMessageId ?: input.replacingMessageId
        val plan = checkpoint.plan.copy(input = input.copy(replacingMessageId = target))
        val payload = mCodec.encode(checkpoint.copy(plan = plan))
        return AgentReplyFailure(
            input = plan.input,
            retry = AgentReplyRetry(point, payload, failure.proposals),
            failure = failure.failure,
        )
    }
}

/** 外部写入已成功或结果不明，保留失败原因，但不能从头执行工具。 */
internal class AgentExternalWriteFailure(val failure: Exception) :
    IllegalStateException("Agent turn cannot replay an external write", failure)

/** 待重试的是已完成工具交换后的模型请求，不能再确认或执行同一工具。 */
internal class AgentResumeFailure(
    val checkpoint: AgentRuntimeCheckpoint,
    val failure: Exception,
    val proposals: List<ProposedWrite>,
) : IllegalStateException("Model request failed after resume", failure)

/** 仅由失败弹窗持有，关闭后释放；编码快照不包含模型密钥。 */
internal class AgentReplyRetry(
    val point: AgentRetryPoint,
    val payload: JsonObject,
    val proposals: List<ProposedWrite>,
)

/** 清理旧运行后向会话入口交付可恢复的工具结果和原始错误。 */
internal class AgentReplyFailure(
    val input: AgentTurnInput,
    val retry: AgentReplyRetry,
    val failure: Exception,
) : IllegalStateException("Agent reply unavailable", failure)
