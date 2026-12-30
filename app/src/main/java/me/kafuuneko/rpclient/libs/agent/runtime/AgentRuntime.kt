package me.kafuuneko.rpclient.libs.agent.runtime

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.AgentRunOutcome
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.AgentStepType
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutor
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.activeTimeLimitResult
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.llm.model.outputForEstimate
import me.kafuuneko.rpclient.libs.llm.model.isTruncated
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.media.ToolImageSession
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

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
    private val mImages: MessageImageRuntime,
    private val mCapabilities: ImageInputCapabilityResolver,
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
    suspend fun preparePublicAnswer(plan: AgentTurnPlan, answer: String) =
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
     * @param retry 已结算的交换只用于补全正文，不允许再次派发工具。
     * @return 正文提交时使用的运行计划。
     * @throws AgentWaitingForUser 等待玩家操作，外层须暂停调度。
     */
    internal suspend fun execute(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint,
        retry: AgentReplyRetry? = null,
    ): AgentTurnPlan {
        // 网页和图片缓存都绑定到本轮协程，运行结束时释放临时图片。
        val tokenizer = mTokenizers.resolve(initial.plan.input.provider)
        val input = initial.plan.input
        val provider =
            input.provider.toConfig().copy(model = input.request.model ?: input.provider.model)
        val web = WebToolSession(
            hostedNames = ToolWireRequest.hostedToolNames(provider),
            mCount = tokenizer::countText
        )
        val vision = mCapabilities.resolve(provider) != ImageInputSetting.Unsupported
        return ToolImageSession(mRuntime = mImages, enabled = vision).use { images ->
            withContext(web + images) {
                executeLoop(
                    token = token,
                    initial = initial,
                    images = images,
                    retry = retry
                )
            }
        }
    }

    /** 只在当前运行的协程内共享网页读取快照。 */
    private suspend fun executeLoop(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint,
        images: ToolImageSession,
        retry: AgentReplyRetry?,
    ): AgentTurnPlan {
        val planner =
            AgentRequestPlanner(mComposer, mTokenizers.resolve(initial.plan.input.provider))
        var checkpoint = initial
        while (true) {
            // 仅派发已经返回的调用。结果先保留原貌，选择工具和缩页都在副本上进行。
            checkpoint.pending?.let { pending ->
                checkpoint = completePending(token, checkpoint, pending, planner)
            }
            // 仅保护已结算的工具交换。等待确认和工具派发不能进入正文重试。
            val turn: LLMToolTurn
            val request: LLMToolGenerationRequest
            try {
                val projection =
                    planNextRequest(token, checkpoint, planner, retryReplyOnly = retry != null)
                checkpoint = projection.checkpoint
                val plan = checkpoint.plan
                request = projection.request.copy(runId = token.runId)
                // 检查器、恢复和实际发送共用同一个已通过硬上限校验的版本。
                if (checkpoint.batches.isNotEmpty()) save(token, checkpoint)
                mComposer.recordProjection(projection)
                turn = try {
                    requestModel(
                        token = token,
                        plan = plan,
                        request = request,
                        inputTokens = projection.tokens
                    )
                } catch (error: ImageRequestException) {
                    // 服务端明确拒绝视觉时只重排模型请求，不重复派发工具，也不静默丢弃用户附件。
                    if (request.exchanges.none { it.resultImages != null }) throw error
                    if (error.failure == ImageRequestFailure.Unsupported && request.base.messages.any { it.images.isNotEmpty() }) throw error
                    if (error.failure !in setOf(
                            ImageRequestFailure.Unsupported,
                            ImageRequestFailure.TooLarge
                        )
                    ) throw error
                    images.enabled = false
                    checkpoint = checkpoint.copy(batches = checkpoint.batches.map { batch ->
                        batch.copy(exchange = batch.exchange.copy(resultImages = null))
                    })
                    continue
                }
                // 角色署名或正则清洗可能使正文变空，提交前的校验失败也须保留已生效的写入。
                if (turn.calls.isEmpty()) {
                    mRuns.transition(token, AgentRunState.Committing)
                    mCommitter.commit(
                        token = token,
                        plan = plan,
                        content = turn.content,
                        reasoning = turn.reasoning,
                        retry = retry,
                    )
                    return plan
                }
                if (request.choice == LLMToolChoice.None) throw AgentRuntimeException("tools_returned_after_finalize")
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 免确认的写入也可能已经生效，重试时只补全正文，避免再次派发工具。
                if (initial.pending != null || retry != null || checkpoint.hasSuccessfulExternalWrite()) {
                    // 失败清理会删除原运行的工具检查点，多次重试均沿用首次冻结的提案。
                    val proposals = retry?.proposals ?: mCommitter.pendingWrites(token.runId)
                    throw AgentResumeFailure(checkpoint, error, proposals)
                }
                throw error
            }
            checkpoint = prepareToolBatch(token, checkpoint, turn, request.tailInstruction)
            save(token, checkpoint)
        }
    }

    /**
     * 在工具结算后规划下一轮，临时摘要的模型请求失败时也要保留已成功的写入。
     * @param token 当前运行令牌。
     * @param checkpoint 已结算调用和本轮计划。
     * @param planner 当前模型对应的请求规划器。
     * @param retryReplyOnly 是否仅补全正文。
     * @return 按最新额度和工具选择生成的请求。
     */
    private suspend fun planNextRequest(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        planner: AgentRequestPlanner,
        retryReplyOnly: Boolean,
    ): AgentProjection {
        val repeated = repeatsWithoutProgress(checkpoint)
        val policy = mRuns.policy()
        val budget = requestBudget(token, checkpoint.plan, policy)
        val local =
            planner.plan(checkpoint, budget, policy, repeated, retryReplyOnly = retryReplyOnly)
        val projection = compactOnce(token, checkpoint, policy, planner, budget, local)
        // 摘要可能耗尽最后的时间，必须以最终发送版本为准。
        when {
            repeated -> mRuns.noteOutcome(token, AgentRunOutcome.REPEATED_READS)
            projection.stoppedByActiveTime -> mRuns.noteOutcome(
                token,
                AgentRunOutcome.ACTIVE_TIME_LIMIT
            )
        }
        return projection
    }

    /**
     * 按调用顺序核对已结算批次中冻结的工具类型和执行结果。
     * @return 有外部写入成功时为真，跳过或参数校验失败的调用不限制重试。
     */
    private fun AgentRuntimeCheckpoint.hasSuccessfulExternalWrite(): Boolean =
        batches.any { batch ->
            batch.effects.indices.any { index ->
                batch.effects[index] == ToolEffect.ExternalWrite &&
                    batch.exchange.results[index]["kind"]?.asString == "success"
            }
        }

    /** 模型返回时重新核算主动时长，整批未派发时只补协议结果，不创建空工具步骤。 */
    private suspend fun prepareToolBatch(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        turn: LLMToolTurn,
        instruction: String,
    ): AgentRuntimeCheckpoint {
        val budget = requestBudget(token, checkpoint.plan, mRuns.policy())
        if (!budget.activeTimeExhausted) {
            return checkpoint.copy(
                pending = turn,
                pendingStepId = mRuns.beginTools(token),
                pendingInstruction = instruction,
            )
        }
        // 保留模型原始调用、签名和引导，五种协议沿用正常交换的配对逻辑。
        mRuns.noteOutcome(token, AgentRunOutcome.ACTIVE_TIME_LIMIT)
        val batch = AgentToolBatch(
            exchange = LLMToolExchange(
                turn = turn,
                results = turn.calls.map { ToolResultCodec.encode(activeTimeLimitResult) },
                instructionBefore = instruction,
            ),
            effects = toolEffects(checkpoint.plan, turn),
        )
        return checkpoint.copy(batches = checkpoint.batches + batch)
    }

    /** 单聊和群聊均按当前持久化账本试算，等待期间的策略变更即时生效。 */
    private suspend fun requestBudget(
        token: AgentExecutionToken,
        plan: AgentTurnPlan,
        policy: AgentPolicy
    ): AgentRequestBudget {
        val run = requireNotNull(mRuns.get(token.runId))
        val batch = if (token.conversation is ConversationRef.Group && run.batchId != null)
            mRuns.batchUsage(run) else null
        return AgentRequestBudget(policy, run, batch, plan.input.groupSchedule.previousActiveMillis)
    }

    /** 派发前冻结普通工具的契约，聚合搜索须等实际来源确定后再填入。 */
    private fun toolEffects(plan: AgentTurnPlan, turn: LLMToolTurn): List<ToolEffect?> =
        turn.calls.map { call ->
            if (call.name == plan.search?.name) return@map null
            plan.toolNames[call.name]?.let { id ->
                mRegistry.find(id, plan.toolDigests.getValue(id))?.definition?.effect
            }
        }

    /** 回放或执行未结算的批次，外部写入前使用同一套协议结果试算收尾成本。 */
    private suspend fun completePending(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        pending: LLMToolTurn,
        planner: AgentRequestPlanner,
    ): AgentRuntimeCheckpoint {
        val plan = checkpoint.plan
        val effects = toolEffects(plan, pending)

        // 只认客户端在聚合结果中记录的实际来源，预算试算时尚未执行的占位没有副作用。
        fun resolvedEffects(results: List<JsonObject>): List<ToolEffect?> {
            val search = plan.search ?: return effects
            return pending.calls.mapIndexed { index, call ->
                if (call.name != search.name) return@mapIndexed effects[index]
                val source = results[index].getAsJsonObject("data")?.get("source")?.asString
                search.sources.firstOrNull { it.key == source }?.let {
                    if (it.read) ToolEffect.ReadOnly else ToolEffect.ExternalWrite
                }
            }
        }

        fun completed(
            results: List<JsonObject>,
            images: Map<Int, List<LLMImageReference>>? = null
        ) = checkpoint.copy(
            batches = checkpoint.batches + AgentToolBatch(
                exchange = LLMToolExchange(
                    turn = pending,
                    results = results,
                    instructionBefore = checkpoint.pendingInstruction,
                    resultImages = images
                ),
                effects = resolvedEffects(results),
            ),
            pending = null, pendingStepId = 0, pendingInstruction = ""
        )
        // 不可逆操作紧邻派发前按真实参数、已经完成的结果与剩余调用占位重新核对。
        val results = executeTools(token, checkpoint, pending, mRuns.policy()) { previous ->
            val minimum =
                previous.map(ToolResultCodec::encode) + List(pending.calls.size - previous.size) {
                    ToolResultCodec.encode(ToolResult.RecoverableError(ToolErrorCode.TOOL_RESULT_TOO_LARGE))
                }
            val budget = requestBudget(token, plan, mRuns.policy())
            budget.requireReply(plan, planner.minimumReplyTokens(completed(minimum)))
        }
        return completed(
            results = results.map(ToolResultCodec::encode),
            images = selectImages(checkpoint = checkpoint, results = results)
        )
    }

    /** 同一资源只附带一次，优先保留用户附件，按 Base64 膨胀比例预留请求体空间。 */
    private fun selectImages(
        checkpoint: AgentRuntimeCheckpoint,
        results: List<ToolResult>,
    ): Map<Int, List<LLMImageReference>>? {
        if (results.none { it is ToolResult.Success && it.images.isNotEmpty() }) return null
        val plan = checkpoint.plan
        // 用户附件与此前的工具图片已占用额度，剩余资源按工具返回顺序选取。
        val existing =
            plan.input.request.messages.flatMap { it.images } + checkpoint.exchanges.flatMap { it.images }
        val seen = existing.toMutableSet()
        var remaining = MessageImagePolicy.MAX_IMAGES_PER_REQUEST - existing.size
        var bytes = MessageImagePolicy.MAX_REQUEST_BYTES * 3 / 4 - existing.sumOf { it.byteCount }
        val attachments = mutableMapOf<Int, List<LLMImageReference>>()
        results.forEachIndexed { index, result ->
            val kept = (result as? ToolResult.Success)?.images.orEmpty().filter { image ->
                if (remaining <= 0 || image.byteCount > bytes || !seen.add(image)) return@filter false
                remaining--
                bytes -= image.byteCount
                true
            }
            if (kept.isNotEmpty()) attachments[index] = kept
        }
        return attachments.ifEmpty { null }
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
        mProgress.release(conversation)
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
    ): LLMToolTurn {
        // 先切换运行状态并预占估算成本，确保中途失败或取消也能记账。
        mRuns.transition(token, AgentRunState.RequestingModel)
        val step = mRuns.reserveRequest(
            token = token,
            requestId = UUID.randomUUID().toString(),
            estimate = inputTokens + plan.outputLimit,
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
        val turn = try {
            generateTurn(token = token, plan = plan, request = request)
        } catch (error: ImageRequestException) {
            // 失败的请求也占用一次机会，重试仍须通过运行与群聊的剩余额度检查。
            mRuns.completeRequest(
                token = token,
                stepId = step,
                tokens = inputTokens,
                activeMillis = (System.nanoTime() - start) / 1_000_000,
                outcomeCode = "image_rejected"
            )
            throw error
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            recordFailedRequestTime(token, start, error)
            throw error
        }
        // 完整正文以协议终态为准，按服务端上报或同源估算核销本步用量。
        if (turn.calls.isEmpty()) mPartials.computeIfPresent(token.conversation.key) { _, partial ->
            partial.copy(content = turn.content)
        }
        mProgress.complete(token.conversation, token.runId, turn.content, turn.reasoning)
        val usage = turn.usage.takeIf { plan.input.provider.useServerReportedUsage }
        val estimatedOutput =
            mTokenizers.resolve(plan.input.provider)
                .countText(turn.outputForEstimate())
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

    /**
     * 补记未进入正常核销流程的模型耗时，避免同批重试重新获得已经消耗的时间。
     *
     * @param token 本次运行的执行令牌。
     * @param start 发起请求前的单调时钟读数，单位为纳秒。
     * @param error 原始请求异常，记账失败时仅附加诊断信息。
     */
    private suspend fun recordFailedRequestTime(
        token: AgentExecutionToken,
        start: Long,
        error: Exception,
    ) {
        try {
            mRuns.addActiveTime(token = token, elapsed = (System.nanoTime() - start) / 1_000_000)
        } catch (accountingError: Exception) {
            error.addSuppressed(accountingError)
        }
    }

    /** 已开始的正文和工具请求按协议读到终态，主动时长只限制后续新操作。 */
    private suspend fun generateTurn(
        token: AgentExecutionToken,
        plan: AgentTurnPlan,
        request: LLMToolGenerationRequest,
    ): LLMToolTurn {
        if (!plan.input.streaming) return mLLM.generateToolTurn(plan.input.provider, request)
        // Auto 轮可能先输出文字再调用工具，过程预览不能成为停止后保存的角色消息。
        var finished: LLMToolTurn? = null
        mLLM.streamToolTurn(provider = plan.input.provider, request = request)
            .collect { event ->
                when (event) {
                    is LLMToolStreamEvent.Finished -> finished = event.turn
                    is LLMToolStreamEvent.Preview -> {
                        // 可保存的正文先写入停止快照，再通知页面显示。
                        if (!event.reasoning) mPartials.computeIfPresent(
                            token.conversation.key
                        ) { _, partial -> partial.copy(content = partial.content + event.text) }
                        mProgress.append(
                            conversation = token.conversation,
                            runId = token.runId,
                            text = event.text,
                            reasoning = event.reasoning
                        )
                    }

                    LLMToolStreamEvent.ToolCallStarted -> {
                        mPartials.remove(token.conversation.key)
                    }

                    LLMToolStreamEvent.Connected -> Unit
                }
            }
        return finished ?: throw AgentRuntimeException("stream_interrupted")
    }

    /** 按冻结工具定义构造调用批次并交由执行器派发，遇等待态或致命错误立即中止后续调用。 */
    private suspend fun executeTools(
        token: AgentExecutionToken,
        checkpoint: AgentRuntimeCheckpoint,
        pending: LLMToolTurn,
        policy: AgentPolicy,
        beforeExternalWrite: suspend (List<ToolResult>) -> Unit,
    ): List<ToolResult> {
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
                includeThinkInContext = plan.input.templates.includeThinkInContext,
                imageTemplates = plan.input.templates.takeIf { it.imageCaptionEnabled }?.let {
                    ImageCaptionTemplates(it.values)
                },
                search = search,
                independent = search == null && definition?.effect == ToolEffect.ReadOnly && definition.parallelSafe,
            )
        }
        // 在派发边界检查剩余时间，已经开始的调用只受单工具超时约束。
        val remaining = requestBudget(token, plan, policy).activeTimeRemaining
        val start = System.nanoTime()
        fun elapsedMillis() = (System.nanoTime() - start) / 1_000_000
        val results = mExecutor.executeBatch(
            token = token.copy(rollbackRevisionLimit = plan.rollbackRevisionLimit),
            calls = calls,
            remainingMillis = { remaining - elapsedMillis() },
            beforeExternalWrite = beforeExternalWrite,
        )
        mRuns.addActiveTime(token, elapsedMillis())
        if (results.any { it is ToolResult.RecoverableError && it.code == ToolErrorCode.ACTIVE_TIME_LIMIT }) {
            mRuns.noteOutcome(token, AgentRunOutcome.ACTIVE_TIME_LIMIT)
        }
        // 致命错误直接终止运行，等待用户前持久化检查点并释放执行栈。
        results.filterIsInstance<ToolResult.FatalError>().firstOrNull()
            ?.let { throw AgentRuntimeException(it.code) }
        if (results.any { it is ToolResult.AwaitingUser }) {
            save(token, checkpoint)
            throw AgentWaitingForUser()
        }
        mRuns.completeTools(token, checkpoint.pendingStepId)
        return results
    }

    /** 仅在本地重排会舍弃大段可摘要历史且仍能继续工具时，尝试一次付费压缩。 */
    private suspend fun compactOnce(
        token: AgentExecutionToken,
        initial: AgentRuntimeCheckpoint,
        policy: AgentPolicy,
        planner: AgentRequestPlanner,
        budget: AgentRequestBudget,
        local: AgentProjection,
    ): AgentProjection {
        val plan = initial.plan
        if (local.request.choice == LLMToolChoice.None || budget.requests < 3 ||
            local.beforeTrimming * 100 < plan.window.toLong() * policy.compactionWatermarkPercent
        ) return local
        // 已有会话摘要只保留未覆盖的草稿，不再把摘要本身送去压缩。
        val retained = local.checkpoint.plan.input.drafts
        if (retained.size >= plan.input.drafts.size) return local
        val retainedSet = retained.toSet()
        val candidates = mComposer.compactionCandidates(plan.input).takeWhile { it !in retainedSet }
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        val removed = candidates.sumOf { tokenizer.countText(it.content) }
        // 摘要最多使用本地方案空出的空间，不能为它再挤掉最近原文。
        val available = local.inspection.inputLimit - local.tokens.toInt()
        val output = minOf(AppModel.summaryResponseTokens, plan.outputLimit, available)
        if (output <= 0 || removed < output + MIN_EXCHANGE_TOKENS) return local
        if (mRuns.steps(token.runId).any { it.kind == AgentStepType.Compaction }) return local

        // 除本次摘要外，还要有继续工具和最终正文各自的输入与输出。
        val request = summaryRequest(
            token,
            plan,
            candidates.joinToString("\n\n") { "${it.role}: ${it.content}" },
            output
        )
        val input =
            mComposer.inputTokens(plan.copy(input = plan.input.copy(streaming = false)), request)
        val estimate = input + output
        if (estimate > plan.input.provider.contextTokens) return local
        val remainingCost = local.tokens + output + 2L * plan.outputLimit +
            planner.minimumReplyTokens(local.checkpoint) + EXCHANGE_RESERVE
        if (estimate + remainingCost > budget.remaining) return local
        val frozen = plan.copy(externalCandidates = local.checkpoint.plan.externalCandidates)
        val result = summarize(token, plan, policy, request, input, removed)

        // 较长的请求返回时策略可能已变，所有分支都从原始命中重排，不重新发现外部服务。
        val current = mRuns.policy()
        val updated = requestBudget(token, plan, current)
        if (result != null) {
            val compacted = mComposer.compact(frozen, candidates, result)
            val candidate =
                planner.plan(initial.copy(plan = compacted), updated, current, mustFinalize = false)
            val kept = candidate.checkpoint.plan.input.drafts
            val retainsSummary = kept.any {
                it.source.kind == PromptSourceKind.Summary && it.source.detail == COMPACTION_SOURCE
            }
            if (retainsSummary && candidate.request.choice == LLMToolChoice.Auto &&
                candidate.beforeTrimming < local.beforeTrimming && kept.containsAll(retainedSet)
            ) return candidate
        }
        return planner.plan(initial.copy(plan = frozen), updated, current, mustFinalize = false)
    }

    /** 仅完整且缩短了原文的摘要可以参与试排，所有已发送的请求均计费。 */
    private suspend fun summarize(
        token: AgentExecutionToken, plan: AgentTurnPlan, policy: AgentPolicy,
        request: LLMToolGenerationRequest, input: Long, removed: Int,
    ): String? {
        val estimate = input + requireNotNull(request.base.options.maxTokens)
        val step = try {
            mRuns.reserveRequest(token, UUID.randomUUID().toString(), estimate, compaction = true)
        } catch (_: AgentCostLimitException) {
            return null
        }
        // 账本已预占本次开销，只有模型报告可用时才按服务端用量替换。
        val tokenizer = mTokenizers.resolve(plan.input.provider)
        val start = System.nanoTime()
        val response = try {
            requestCompaction(token, plan, request, policy)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            recordFailedRequestTime(token, start, error)
            throw error
        }
        // 降级为本地重排的空响应仍由下方统一核销，避免重复计算耗时。
        val usage = response?.usage?.takeIf { plan.input.provider.useServerReportedUsage }
        val actual = if (response == null) estimate else (usage?.promptTokens?.toLong() ?: input) +
            (usage?.completionTokens ?: tokenizer.countText(response.content + response.reasoning))
        val usable = response != null && !response.isTruncated && response.calls.isEmpty() &&
            tokenizer.countText(response.content) < removed
        mRuns.completeRequest(
            token = token,
            stepId = step,
            tokens = actual,
            activeMillis = (System.nanoTime() - start) / 1_000_000,
            outcomeCode = if (usable) "completed" else "discarded_summary"
        )
        return response?.content?.takeIf { usable }
    }

    /** 临时摘要不携带工具、图片和活动交换。 */
    private fun summaryRequest(
        token: AgentExecutionToken, plan: AgentTurnPlan, history: String, output: Int,
    ): LLMToolGenerationRequest {
        // 临时摘要只读取待压缩的历史，防止摘要请求再次发起工具调用。
        val provider = plan.input.provider
        val messages = listOfNotNull(
            provider.systemPrompt.takeIf(String::isNotBlank)
                ?.let { LLMMessage(LLMMessageRole.System, it) },
            LLMMessage(LLMMessageRole.System, plan.compactionInstruction),
            LLMMessage(LLMMessageRole.User, history)
        )
        return LLMToolGenerationRequest(
            base = LLMGenerationRequest(
                messages = messages, model = provider.model,
                options = LLMGenerationOptions(maxTokens = output),
                routingSessionId = plan.input.request.routingSessionId, isPromptFinalized = true
            ),
            tools = emptyList(),
            choice = LLMToolChoice.None,
            systemPromptApplied = true,
            runId = token.runId
        )
    }

    /** 可选摘要只使用剩余主动时间，超时与不可用摘要一样退回本地重排。 */
    private suspend fun requestCompaction(
        token: AgentExecutionToken, plan: AgentTurnPlan, request: LLMToolGenerationRequest,
        policy: AgentPolicy,
    ): LLMToolTurn? = try {
        val remaining = requestBudget(token, plan, policy).activeTimeRemaining
        if (remaining <= 0L) null else withTimeoutOrNull(remaining) {
            mLLM.generateToolTurn(plan.input.provider, request)
        }
    } catch (_: LLMToolProtocolException) {
        // 摘要不执行工具，无法验证的响应整段弃用。
        null
    } catch (error: LLMHttpStatusException) {
        // 临时服务故障可继续原任务，鉴权失败和限流等拒绝仍交给上层。
        if (error.statusCode !in 500..599) throw error
        null
    } catch (_: IOException) {
        null
    }

    /** 确定性读取连续三轮完全相同时没有进展；随机工具永远不触发此拦截。 */
    private fun repeatsWithoutProgress(checkpoint: AgentRuntimeCheckpoint): Boolean {
        val last = checkpoint.batches.takeLast(3)
        if (last.size != 3) return false
        // 读取性质随每批调用冻结，工具撤下后仍能区分随机操作和写入。
        if (last.any { batch ->
                batch.effects.any { it != ToolEffect.ReadOnly }
            }) return false
        // 比较连续三轮调用参数与规范化结果指纹，完全一致即触发强制收尾。
        return last.map { (exchange) ->
            AgentJson.digest(value = exchange.turn.calls.joinToString { it.name + it.arguments } + exchange.results.joinToString {
                AgentJson.canonical(
                    value = it
                )
            })
        }.distinct().size == 1
    }

}
