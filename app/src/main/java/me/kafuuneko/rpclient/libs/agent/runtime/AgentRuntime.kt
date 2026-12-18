package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule
import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.model.AgentActiveTimeLimit
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.AgentStepType
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutor
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.llm.model.isTruncated
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository

/**
 * 单次角色工具循环，单聊与群聊共用且不包含工具名分支。
 * - 只执行经过协议正常终态和强参数校验的调用。
 * - 每次请求预占成本；等待用户释放执行栈，检查点保存完整有序续接。
 * - 最终正文及证据提案通过独立提交器原子写入。
 */
class AgentRuntime(
    private val mRuns: AgentRunRepository,
    private val mLLM: LLMRepository,
    private val mComposer: AgentPromptComposer,
    private val mRegistry: ToolRegistry,
    private val mExecutor: ToolExecutor,
    private val mCodec: AgentCheckpointCodec,
    private val mCommitter: AgentReplyCommitter,
    private val mTokenizers: PromptTokenizerRegistry,
    private val mProgress: AgentProgressStore,
) {
    private val mPartials = ConcurrentHashMap<String, AgentPartialReply>()

    /** 在准备阶段即可把流式过程关联到原位重生成目标。 */
    internal fun beginPreview(token: AgentExecutionToken, input: AgentTurnInput) {
        mProgress.begin(
            conversation = token.conversation,
            runId = token.runId,
            replacingMessageId = input.replacingMessageId,
            scripts = input.scripts,
            macros = input.macros
        )
    }

    /**
     * 将玩家主动公开的回答写入该群聊的正常消息历史。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param text 当前回复的文本内容。
     */
    suspend fun publishAnswer(plan: AgentTurnPlan, text: String) =
        mCommitter.publishAnswer(plan, text)

    /**
     * 在提交事务外执行玩家回答的 Source 正则。
     *
     * @param plan 当前轮冻结的执行计划。
     * @param answer 用户提交的回答。
     */
    fun preparePublicAnswer(plan: AgentTurnPlan, answer: String) =
        mCommitter.preparePublicAnswer(plan, answer)

    /** 停止或断流时只挽救已确定为正文的片段。 */
    internal fun partial(conversation: ConversationRef): AgentPartialReply? =
        mPartials[conversation.key]?.takeIf { it.content.isNotBlank() }
            ?.let { it.copy(content = mCommitter.clean(it.plan, it.content)) }

    /**
     * 执行或恢复角色运行。
     *
     * @param token 本次运行的授权令牌。
     * @param initial 执行起点的检查点。
     * @return 正文提交时使用的运行计划。
     * @throws AgentWaitingForUser 等待玩家操作，外层须暂停调度。
     */
    suspend fun execute(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint
    ): AgentTurnPlan {
        val tokenizer = mTokenizers.resolve(initial.plan.input.provider)
        val hosted = ToolWireRequest.hostedToolNames(initial.plan.input.provider.toConfig())
        return withContext(WebToolSession(hostedNames = hosted, mCount = tokenizer::countText)) {
            executeLoop(token, initial)
        }
    }

    /** 只在当前运行的协程内共享网页读取快照。 */
    private suspend fun executeLoop(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint
    ): AgentTurnPlan {
        var checkpoint = initial
        var mustFinalize = false
        while (true) {
            // 先接续已经返回的工具，下一轮模型必须收到同一顺序的已完成结果。
            val pending = checkpoint.pending
            if (pending == null && checkpoint.exchanges.isEmpty()) {
                checkpoint = checkpoint.copy(
                    plan = mComposer.selectTools(
                        plan = checkpoint.plan,
                        policy = mRuns.policy(),
                        history = checkpoint.exchanges
                    )
                )
            } else if (pending != null) {
                checkpoint = completePending(token, checkpoint, pending)
                if (repeatsWithoutProgress(checkpoint)) {
                    mustFinalize = true
                    mRuns.noteOutcome(token, "repeated_reads")
                }
                save(token, checkpoint)
            }

            val policy = mRuns.policy()
            checkpoint = prepareContext(token, checkpoint, policy, mustFinalize)
            val plan = checkpoint.plan
            val (request, projectedInput) = projectRequest(token, checkpoint, policy, mustFinalize)
            mComposer.recordProjection(plan, request, projectedInput)
            val turn = requestModel(token, plan, request, projectedInput, policy)
            // 正文完成即提交消息及提案；工具调用只在非收尾轮进入待办检查点。
            if (turn.calls.isEmpty()) {
                mRuns.transition(token, AgentRunState.Committing)
                mCommitter.commit(token, plan, turn.content, turn.reasoning)
                return plan
            }
            if (request.choice == LLMToolChoice.None) throw AgentRuntimeException("tools_returned_after_finalize")
            checkpoint = checkpoint.copy(
                pending = turn,
                pendingStepId = mRuns.beginTools(token),
                pendingInstruction = request.tailInstruction,
            )
            save(token, checkpoint)
        }
    }

    private suspend fun completePending(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        pending: LLMToolTurn,
    ): AgentRuntimeCheckpoint {
        // 工具按本轮冻结契约执行，下一轮才应用新配置，并按预算回填结果。
        val results = executeTools(token, checkpoint, pending, mRuns.policy())
        val policy = mRuns.policy()
        val original = LLMToolExchange(pending, results, checkpoint.pendingInstruction)
        val plan = mComposer.selectTools(checkpoint.plan, policy, checkpoint.exchanges + original)
        val offered = ToolDiscovery.offeredResults(original, plan.toolNames.keys)
        val exchange = mComposer.fitResultPages(plan, checkpoint.exchanges, offered)
        val history = checkpoint.exchanges + exchange
        val nextPlan =
            if (exchange == offered) plan else mComposer.selectTools(plan, policy, history)
        return checkpoint.copy(
            plan = nextPlan.copy(
                omittedItems = nextPlan.omittedItems + mComposer.resultOmissions(
                    plan = plan,
                    original = original,
                    fitted = exchange
                )
            ),
            exchanges = history,
            pending = null,
            pendingStepId = 0,
            pendingInstruction = "",
        )
    }

    private suspend fun prepareContext(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint,
        policy: AgentPolicy,
        mustFinalize: Boolean,
    ): AgentRuntimeCheckpoint {
        val plan = initial.plan
        val projection = mComposer.request(plan).copy(exchanges = initial.exchanges)
        val maxInput = plan.input.provider.contextTokens - plan.input.provider.maxTokens
        val projected = mComposer.inputTokens(plan, projection)
        val continueTools =
            !mustFinalize && projection.tools.isNotEmpty() && initial.exchanges.isNotEmpty()
        val enoughPressure =
            projected * 100 >= maxInput.toLong() * policy.compactionWatermarkPercent
        // 到达水位只是前提。只有工具交换确实将当前请求推近窗口上限时才支付摘要开销。
        val needsCompaction = projected > maxInput ||
            (enoughPressure && continueTools && projected + MIN_EXCHANGE_TOKENS >= maxInput)
        val checkpoint = if (needsCompaction) compactOnce(token, initial, policy) else initial
        val reserve = if (projection.tools.isNotEmpty()) MIN_EXCHANGE_TOKENS else 0
        return checkpoint.copy(plan = mComposer.reserveExchange(checkpoint.plan, reserve))
    }

    private suspend fun projectRequest(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        policy: AgentPolicy,
        mustFinalize: Boolean,
    ): Pair<LLMToolGenerationRequest, Long> {
        val plan = checkpoint.plan
        val run = requireNotNull(mRuns.get(token.runId))
        val base =
            mComposer.request(plan).copy(exchanges = checkpoint.exchanges, runId = token.runId)
        val inputTokens = mComposer.inputTokens(plan, base)
        val (batchRequests, batchTokens) = mRuns.batchUsage(token)
        val grouped = token.conversation is ConversationRef.Group && run.batchId != null
        val maxOutput = plan.input.provider.maxTokens
        val inputBudget = plan.input.provider.contextTokens - maxOutput
        // 首轮只预估工具输出，后续轮为已经深化的上下文同时保留正文请求预算。
        val callReserve = minOf(maxOutput, TOOL_CALL_OUTPUT_RESERVE)
        val continuing = checkpoint.exchanges.isNotEmpty()
        val jointCost =
            if (continuing) 2 * inputTokens + maxOutput + callReserve else inputTokens + callReserve
        val groupNearLimit = grouped &&
            (batchRequests >= policy.maxGroupModelRequests - 1 || batchTokens + jointCost >= policy.maxGroupTotalTokens)
        val contextNearLimit = continuing && inputTokens + MIN_EXCHANGE_TOKENS >= inputBudget
        val finalize = mustFinalize || contextNearLimit || groupNearLimit ||
            run.toolRounds >= policy.maxToolRounds || run.toolCalls >= policy.maxToolCalls ||
            run.modelRequests >= policy.maxModelRequests - 1 || run.totalTokens + jointCost >= policy.maxTotalTokens
        val lastFailed =
            checkpoint.exchanges.lastOrNull()?.results?.any { it["kind"]?.asString != "success" } == true
        val guidance = when {
            finalize -> plan.finalizeInstruction
            lastFailed -> plan.errorInstruction
            else -> ""
        }
        val mayUseTools = base.tools.isNotEmpty() ||
            ToolWireRequest.hasHostedTools(plan.input.provider.toConfig())
        val request = base.copy(
            choice = if (finalize || !mayUseTools) LLMToolChoice.None else LLMToolChoice.Auto,
            tailInstruction = guidance
        )
        val guidedTokens = mComposer.inputTokens(plan, request)
        // 引导可以省略，此时按真实收尾请求重新核对窗口与账本，而非拿 Auto 的工具声明挡住回复。
        val guidedCost = guidedTokens + maxOutput
        val omitGuidance = guidance.isNotEmpty() && (guidedTokens > inputBudget ||
            guidedCost > policy.maxTotalTokens - run.totalTokens ||
            grouped && guidedCost > policy.maxGroupTotalTokens - batchTokens)
        val projected = if (omitGuidance) request.copy(tailInstruction = "") else request
        val tokens = if (omitGuidance) mComposer.inputTokens(plan, projected) else guidedTokens
        requireInputBudget(plan, tokens)
        return projected to tokens
    }

    /** 仅由撤权事务使用已冻结并清洗的停止快照，不提交任何未决工具提案。 */
    internal suspend fun persistPartial(partial: AgentPartialReply): Long? =
        mCommitter.persistPartial(partial.plan, partial.content)

    /**
     * 释放已删除会话的临时状态，包括正常结束后留给页面查看的内容。
     * @param conversation 已删除的单聊或群聊。
     */
    internal fun clear(conversation: ConversationRef) {
        release(conversation)
        mProgress.clear(conversation)
        mComposer.clearInspection(conversation)
    }

    /** 停止全部运行并替换数据库后清理本机临时状态。 */
    fun clear() {
        mPartials.clear()
        mProgress.clear()
    }

    /**
     * 撤权或异常收尾后释放内存预览引用。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     */
    fun release(conversation: ConversationRef) {
        mComposer.release(conversation)
        mPartials.remove(conversation.key)
    }

    /**
     * 检查点在轮次边界发布，签名和原始结果不进入 Room 或 UiState。
     *
     * @param token 绑定会话与运行版本的执行令牌。
     * @param checkpoint 等待或恢复时使用的运行快照。
     */
    suspend fun save(token: AgentExecutionToken, checkpoint: AgentRuntimeCheckpoint) {
        mRuns.checkpoint(token, mCodec.encode(checkpoint))
    }

    /** 预占请求成本并按流式或非流式模式获取一轮模型响应，结束后核销实际用量。 */
    private suspend fun requestModel(
        token: AgentExecutionToken,
        plan: AgentTurnPlan,
        request: LLMToolGenerationRequest,
        inputTokens: Long,
        policy: AgentPolicy
    ): LLMToolTurn {
        // 先切换运行状态并预占估算成本，确保中途失败或取消也能记账。
        mRuns.transition(token, AgentRunState.RequestingModel)
        val step = mRuns.reserveRequest(
            token = token,
            requestId = UUID.randomUUID().toString(),
            estimate = inputTokens + plan.input.provider.maxTokens,
            compaction = false
        )
        val start = System.nanoTime()
        mProgress.begin(
            conversation = token.conversation,
            runId = token.runId,
            replacingMessageId = plan.input.replacingMessageId,
            scripts = plan.input.scripts,
            macros = plan.input.macros
        )
        if (request.choice == LLMToolChoice.None && plan.input.replacingMessageId == null) {
            mPartials[token.conversation.key] = AgentPartialReply(token, plan, "")
        }
        // Auto 轮可能先输出文字再调用工具，过程预览不能成为停止后保存的角色消息。
        val turn = withinActiveBudget(
            token = token,
            policy = policy,
            schedule = plan.input.groupSchedule
        ) {
            if (!plan.input.streaming) mLLM.generateToolTurn(plan.input.provider, request)
            else {
                var finished: LLMToolTurn? = null
                mLLM.streamToolTurn(plan.input.provider, request).collect { event ->
                    when (event) {
                        is LLMToolStreamEvent.Finished -> finished = event.turn
                        is LLMToolStreamEvent.Preview -> {
                            // 可保存的正文先写入停止快照，再通知页面显示。
                            if (!event.reasoning) mPartials.computeIfPresent(
                                token.conversation.key
                            ) { _, partial -> partial.copy(content = partial.content + event.text) }
                            mProgress.append(
                                token.conversation,
                                token.runId,
                                event.text,
                                event.reasoning
                            )
                        }

                        LLMToolStreamEvent.ToolCallStarted -> {
                            mPartials.remove(token.conversation.key)
                        }

                        LLMToolStreamEvent.Connected -> Unit
                    }
                }
                finished ?: throw AgentRuntimeException("stream_interrupted")
            }
        }
        // 完整正文以协议终态为准，按服务端上报或同源估算核销本步用量。
        if (turn.calls.isEmpty()) mPartials.computeIfPresent(token.conversation.key) { _, partial ->
            partial.copy(content = turn.content)
        }
        mProgress.complete(token.conversation, token.runId, turn.content, turn.reasoning)
        val usage = turn.usage.takeIf { plan.input.provider.useServerReportedUsage }
        val estimatedOutput =
            mTokenizers.resolve(plan.input.provider)
                .countText(turn.content + turn.reasoning + turn.calls.joinToString { it.name + it.arguments })
                .toLong()
        mRuns.completeRequest(
            token = token,
            stepId = step,
            tokens = (usage?.promptTokens?.toLong()
                ?: inputTokens) + (usage?.completionTokens?.toLong()
                ?: estimatedOutput),
            activeMillis = (System.nanoTime() - start) / 1_000_000
        )
        return turn
    }

    /** 按冻结工具定义构造调用批次并交由执行器派发，遇等待态或致命错误立即中止后续调用。 */
    private suspend fun executeTools(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        pending: LLMToolTurn,
        policy: AgentPolicy
    ): List<JsonObject> {
        mRuns.transition(token, AgentRunState.ExecutingTools)
        // 按本轮冻结指纹查找每个工具定义，运行中改配置不能悄悄改变并发判定或契约。
        val plan = checkpoint.plan
        var nextOrdinal = 0
        val calls = pending.calls.map { call ->
            val toolId = plan.toolNames[call.name]
            val registered = toolId?.let {
                mRegistry.find(it, plan.toolDigests.getValue(it))
                    ?: throw AgentRuntimeException(ToolErrorCode.TOOL_CONTRACT_CHANGED)
            }
            val definition = registered?.definition
            // 给每个候选来源预留独立序号，确认后回放不能与同批其他调用共用身份。
            val search = plan.search?.takeIf { it.name == call.name }
            val ordinal = nextOrdinal
            nextOrdinal += search?.sources?.size ?: 1
            ToolCallRequest(
                stepId = checkpoint.pendingStepId,
                ordinal = ordinal,
                toolId = definition?.toolId ?: "unknown/${call.name}",
                contractVersion = definition?.contractVersion ?: 1,
                definitionDigest = registered?.digest.orEmpty(),
                argumentsJson = call.arguments,
                remoteCallId = call.remoteId,
                externalCandidates = plan.externalCandidates.orEmpty(),
                search = search,
                independent = registered?.definition?.let { it.effect == ToolEffect.ReadOnly && it.parallelSafe } == true)
        }
        // 在剩余主动预算内执行工具批次并记录主动耗时。
        val start = System.nanoTime()
        val results =
            withinActiveBudget(
                token = token,
                policy = policy,
                schedule = checkpoint.plan.input.groupSchedule
            ) { mExecutor.executeBatch(token, calls) }
        mRuns.addActiveTime(token, (System.nanoTime() - start) / 1_000_000)
        // 致命错误直接终止运行，等待用户前持久化检查点并释放执行栈。
        results.filterIsInstance<ToolResult.FatalError>().firstOrNull()
            ?.let { throw AgentRuntimeException(it.code) }
        if (results.any { it is ToolResult.AwaitingUser }) {
            save(token, checkpoint)
            throw AgentWaitingForUser()
        }
        mRuns.completeTools(token, checkpoint.pendingStepId)
        return results.map(ToolResultCodec::encode)
    }

    /** 剩余配额允许时只尝试一次，压缩仅处理最旧且可替换的消息。 */
    private suspend fun compactOnce(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint,
        policy: AgentPolicy
    ): AgentRuntimeCheckpoint {
        val plan = initial.plan
        if (mRuns.steps(token.runId).any { it.kind == AgentStepType.Compaction }) return initial
        val run = requireNotNull(mRuns.get(token.runId))
        if (run.modelRequests >= policy.maxModelRequests - 1) return initial
        val (batchRequests, batchTokens) = mRuns.batchUsage(token)
        val grouped = token.conversation is ConversationRef.Group && run.batchId != null
        if (grouped && batchRequests >= policy.maxGroupModelRequests - 1) return initial
        val candidates = mComposer.compactionCandidates(plan.input)
        if (candidates.isEmpty()) return initial
        val provider = plan.input.provider
        // 摘要请求只接收将被替换的历史草稿，最近消息和工具交换继续原样续接。
        val history = candidates.joinToString("\n\n") { "${it.role}: ${it.content}" }
        val messages = listOfNotNull(
            provider.systemPrompt.takeIf(String::isNotBlank)
                ?.let { LLMMessage(LLMMessageRole.System, it) },
            LLMMessage(LLMMessageRole.System, plan.compactionInstruction),
            LLMMessage(LLMMessageRole.User, history)
        )
        val tokenizer = mTokenizers.resolve(provider)
        val request = LLMToolGenerationRequest(
            base = LLMGenerationRequest(
                messages = messages,
                model = provider.model,
                routingSessionId = plan.input.request.routingSessionId,
                isPromptFinalized = true
            ),
            tools = emptyList(),
            choice = LLMToolChoice.None,
            systemPromptApplied = true,
            runId = token.runId,
        )
        val inputTokens =
            mComposer.inputTokens(plan.copy(input = plan.input.copy(streaming = false)), request)
        if (inputTokens > provider.contextTokens - provider.maxTokens) return initial
        val estimate = inputTokens + provider.maxTokens
        // 压缩也使用同源投影和运行关联账本，空工具集不发送工具字段。
        val remaining = policy.maxTotalTokens - run.totalTokens
        if (estimate + provider.maxTokens > remaining ||
            grouped && estimate + provider.maxTokens > policy.maxGroupTotalTokens - batchTokens
        ) return initial
        val step = try {
            mRuns.reserveRequest(
                token = token,
                requestId = UUID.randomUUID().toString(),
                estimate = estimate,
                compaction = true
            )
        } catch (_: AgentCostLimitException) {
            return initial
        }
        val start = System.nanoTime()
        val response = requestCompaction(token, plan, request, policy, step, estimate, start)
            ?: return initial
        if (response.calls.isNotEmpty()) throw AgentRuntimeException("tools_returned_after_finalize")
        val usage = response.usage.takeIf { provider.useServerReportedUsage }
        val actual =
            (usage?.promptTokens?.toLong() ?: inputTokens) + (usage?.completionTokens?.toLong()
                ?: tokenizer.countText(response.content + response.reasoning).toLong())
        if (response.isTruncated) {
            mRuns.completeRequest(
                token = token,
                stepId = step,
                tokens = actual,
                activeMillis = (System.nanoTime() - start) / 1_000_000,
                outcomeCode = "discarded_incomplete"
            )
            return initial
        }
        mRuns.completeRequest(
            token = token,
            stepId = step,
            tokens = actual,
            activeMillis = (System.nanoTime() - start) / 1_000_000
        )
        val compacted = mComposer.compact(plan, candidates, response.content)
        val checkpoint = initial.copy(plan = compacted)
        save(token, checkpoint)
        return checkpoint
    }

    private suspend fun requestCompaction(
        token: AgentExecutionToken, plan: AgentTurnPlan, request: LLMToolGenerationRequest,
        policy: AgentPolicy, step: Long, estimate: Long, start: Long,
    ): LLMToolTurn? = try {
        withinActiveBudget(token = token, policy = policy, schedule = plan.input.groupSchedule) {
            mLLM.generateToolTurn(plan.input.provider, request)
        }
    } catch (error: LLMToolProtocolException) {
        if (error.code != ToolErrorCode.INCOMPLETE_OR_REJECTED) throw error
        // 已发送却截断的请求维持账本，同时让原始历史继续用于收尾。
        mRuns.completeRequest(
            token = token,
            stepId = step,
            tokens = estimate,
            activeMillis = (System.nanoTime() - start) / 1_000_000,
            outcomeCode = "discarded_incomplete"
        )
        null
    }

    /** 复用普通 Prompt 的结构化预算错误，页面可显示已本地化的具体 Token 缺口。 */
    private fun requireInputBudget(plan: AgentTurnPlan, tokens: Long) {
        val budget = plan.input.provider.contextTokens - plan.input.provider.maxTokens
        if (tokens > budget) throw PromptBudgetExceededException(
            requiredTokens = tokens.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            promptBudget = budget
        )
    }

    /** 只有本层耗时用尽才记为预算失败，外部停止信号沿调用链传播。 */
    private suspend fun <T : Any> withinActiveBudget(
        token: AgentExecutionToken,
        policy: AgentPolicy,
        schedule: GroupChatReplySchedule,
        block: suspend () -> T,
    ): T {
        val remaining = activeBudget(token, policy, schedule.previousActiveMillis)
        return withTimeoutOrNull(remaining) { block() } ?: run {
            mRuns.addActiveTime(token, remaining)
            throw AgentActiveTimeLimit()
        }
    }

    /** 单成员与群聊批次同时约束当前请求，等待用户不进入主动耗时。 */
    private suspend fun activeBudget(
        token: AgentExecutionToken,
        policy: AgentPolicy,
        previousActiveMillis: Long,
    ): Long {
        val run = requireNotNull(mRuns.get(token.runId))
        val own = policy.maxActiveMillis - run.activeMillis
        val batch =
            if (token.conversation is ConversationRef.Group && run.batchId != null) policy.maxGroupActiveMillis - previousActiveMillis - mRuns.batchUsage(
                token = token
            ).third else Long.MAX_VALUE
        return minOf(own, batch).takeIf { it > 0 }
            ?: throw AgentActiveTimeLimit()
    }

    /** 确定性读取连续三轮完全相同时没有进展；随机工具永远不触发此拦截。 */
    private fun repeatsWithoutProgress(checkpoint: AgentRuntimeCheckpoint): Boolean {
        val last = checkpoint.exchanges.takeLast(3)
        if (last.size != 3) return false
        // 按本轮冻结指纹复核执行性质，只要含非确定性读取或写入便放行。
        if (last.any { exchange ->
                exchange.turn.calls.any { call ->
                    checkpoint.plan.toolDigests.mapNotNull { (id, digest) ->
                        mRegistry.find(
                            toolId = id,
                            digest = digest
                        )
                    }
                        .firstOrNull { it.definition.name == call.name }?.definition?.effect?.let { it != ToolEffect.ReadOnly } == true
                }
            }) return false
        // 比较连续三轮调用参数与规范化结果指纹，完全一致即触发强制收尾。
        return last.map { exchange ->
            AgentJson.digest(value = exchange.turn.calls.joinToString { it.name + it.arguments } + exchange.results.joinToString {
                AgentJson.canonical(
                    value = it
                )
            })
        }.distinct().size == 1
    }

}

private const val TOOL_CALL_OUTPUT_RESERVE = 1024
