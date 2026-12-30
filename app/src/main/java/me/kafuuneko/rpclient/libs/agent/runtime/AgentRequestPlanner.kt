package me.kafuuneko.rpclient.libs.agent.runtime

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.prompt.model.AgentBudgetInspection
import me.kafuuneko.rpclient.libs.prompt.model.AgentRequestDecision
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizer
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.toConfig

/** 只有被选中的发送版本才能成为下一轮的检查点。 */
internal data class AgentProjection(
    val checkpoint: AgentRuntimeCheckpoint,
    val request: LLMToolGenerationRequest,
    val tokens: Long,
    val beforeTrimming: Long,
    val inspection: AgentBudgetInspection,
    /** 群聊时长和请求额度共用 GroupLimit，必须保留本次实际试排的触发原因。 */
    val stoppedByActiveTime: Boolean = false,
    /** 引导每轮重新选择，裁剪记录仅供本次检查器使用，不随检查点累积。 */
    val omittedGuidance: PromptOmittedItem? = null,
)

/**
 * 每轮从同一份原始命中和冻结草稿试算可继续的请求与正文请求。
 * - 候选仅修改发送副本，绝不重复派发工具。
 * - 旧结果只回收确定性读取的正文，最新调用保留分页能力和写入状态。
 */
internal class AgentRequestPlanner(
    private val mComposer: AgentPromptComposer,
    private val mTokenizer: PromptTokenizer,
) {
    /**
     * 检查策略、窗口和累计配额，决定当前发送版本。
     *
     * @param initial 尚未过滤本批发现结果的检查点。
     * @param budget 运行与批次剩余配额。
     * @param policy 当前授权策略。
     * @param mustFinalize 重复读取等原因要求结束工具循环。
     * @param retryReplyOnly 已完成工具交换的人工重试仅补正文。
     * @return 满足上下文窗口和运行配额的请求投影。
     */
    suspend fun plan(
        initial: AgentRuntimeCheckpoint,
        budget: AgentRequestBudget,
        policy: AgentPolicy,
        mustFinalize: Boolean,
        retryReplyOnly: Boolean = false,
    ): AgentProjection {
        val plan = initial.plan
        fun reply(reason: AgentRequestDecision): AgentProjection {
            val projected = fit(initial, reason, budget.replyLimit(plan), budget)
            budget.requireReply(plan, projected.tokens)
            return projected
        }
        // 在准备外部目录前先判断是否还有工具机会，避免最后一轮无用的连接。
        if (retryReplyOnly) return reply(AgentRequestDecision.NoTools)
        if (mustFinalize) return reply(AgentRequestDecision.RepeatedReads)
        budget.stopReason?.let {
            return reply(it).copy(stoppedByActiveTime = budget.stoppedByActiveTime)
        }
        val finalTokens = if (budget.remaining >= 2L * plan.input.provider.contextTokens) 0L
        else minimumReplyTokens(initial)
        val limit = budget.toolLimit(plan, finalTokens)
        val reason =
            if (limit < plan.window - EXCHANGE_RESERVE) budget.tokenLimitReason else AgentRequestDecision.ContextLimit
        if (limit <= 0) return reply(reason)

        // 保留原始命中直到最终目录确定；只有目录需要试排时才估算可回收的旧结果。
        val selected =
            mComposer.selectTools(plan, policy, initial.exchanges, limit, budget.canDiscover) {
                reducedHistory(initial, minimumReply = false)
            }
        if (selected.toolDigests.isEmpty() && !ToolWireRequest.hasHostedTools(plan.input.provider.toConfig())) {
            return reply(if (selected.externalCandidates.isNullOrEmpty()) AgentRequestDecision.NoTools else reason)
        }
        val attempt = fit(initial.copy(plan = selected), AgentRequestDecision.Tools, limit, budget)
        return if (attempt.tokens <= limit) attempt else reply(reason)
    }

    /**
     * 用实际原生调用、最小配对结果和必留草稿核对外部派发后的正文成本。
     *
     * @param checkpoint 包含待派发调用的运行检查点。
     * @return 为最终回复至少需要保留的 Token 数。
     */
    fun minimumReplyTokens(checkpoint: AgentRuntimeCheckpoint): Long {
        val plan = mComposer.requiredPlan(checkpoint.plan)
        val request = mComposer.request(plan, LLMToolChoice.None).copy(
            exchanges = reducedHistory(checkpoint, minimumReply = true)
        )
        return mComposer.inputTokens(plan, request)
    }

    /** 先保留有用结果，按需缩减旧只读正文和可续读页，最后由统一最终化器重排历史。 */
    private fun fit(
        initial: AgentRuntimeCheckpoint,
        decision: AgentRequestDecision,
        limit: Int,
        budget: AgentRequestBudget
    ): AgentProjection {
        val plan = initial.plan
        val final = decision != AgentRequestDecision.Tools
        val choice = if (final) LLMToolChoice.None else LLMToolChoice.Auto
        val names = if (final) emptySet() else plan.toolNames.keys
        var history = initial.exchanges.mapLatest { ToolDiscovery.offeredResults(it, names) }
        fun request(candidate: AgentTurnPlan) =
            mComposer.request(candidate, choice).copy(exchanges = history)

        fun cost(candidate: AgentTurnPlan) = mComposer.inputTokens(candidate, request(candidate))
        val before = cost(plan)

        if (before > limit && history.isNotEmpty()) {
            history = fitResults(initial, choice, history, limit)
        }
        var fitted = mComposer.fitDrafts(plan, limit, ::cost)
        // 只有常规方案连正文也发不出时，才使用与写入前试算相同的最小配对结果。
        if (final && cost(fitted) > limit) {
            history = reducedHistory(initial, minimumReply = true)
            fitted = mComposer.fitDrafts(plan, limit, ::cost)
        }
        val base = request(fitted)
        // 引导只使用剩余空间，避免挤掉结果正文或最近对话。
        val guidance = when {
            final -> plan.finalizeInstruction
            history.lastOrNull()?.results?.any { it["kind"]?.asString != "success" } == true -> plan.errorInstruction
            else -> ""
        }
        val guided = base.copy(tailInstruction = guidance)
        val tokens = mComposer.inputTokens(fitted, guided)
        val include = tokens <= limit
        val omissions = initial.batches.zip(history).flatMap { (batch, kept) ->
            mComposer.resultOmissions(fitted, batch.exchange, kept)
        }
        val batches = initial.batches.zip(history) { batch, kept -> batch.copy(exchange = kept) }
        return AgentProjection(
            checkpoint = initial.copy(
                plan = fitted.copy(omittedItems = fitted.omittedItems + omissions),
                batches = batches
            ),
            request = if (include) guided else base,
            tokens = if (include) tokens else cost(fitted),
            beforeTrimming = before,
            inspection = AgentBudgetInspection(
                decision = decision,
                inputLimit = limit,
                remainingRequests = budget.requests,
                remainingTokens = budget.remaining,
                clientToolCount = base.tools.size,
                filteredMatches = initial.batches.lastOrNull()
                    ?.let { ToolDiscovery.filteredMatches(it.exchange, names) } ?: 0
            ),
            omittedGuidance = if (!include && guidance.isNotBlank()) {
                PromptOmittedItem(
                    source = PromptSource(PromptSourceKind.AuxiliaryPrompt),
                    tokenCount = mTokenizer.countText(guidance),
                    reason = PromptOmissionReason.ContextBudget,
                )
            } else null,
        )
    }

    /** 先尝试保持上一页原貌；只有新结果无法提供有效内容时才回收已使用的旧页。 */
    private fun fitResults(
        initial: AgentRuntimeCheckpoint,
        choice: LLMToolChoice,
        history: List<LLMToolExchange>,
        limit: Int,
    ): List<LLMToolExchange> {
        val floor = mComposer.requiredPlan(initial.plan, keepRecent = true)
        val base = mComposer.request(floor, choice)
        val latest = history.last()
        val older = history.dropLast(1).toMutableList()
        val effects = initial.batches.last().effects
        fun cost(exchange: LLMToolExchange) =
            mComposer.inputTokens(floor, base.copy(exchanges = older + exchange))
        if (cost(latest) <= limit) return history

        // 连续翻页优先缩短新页，保证前页正文和下一页的起点仍连续。
        fun page(exchange: LLMToolExchange) = fitToolExchange(
            exchange, limit, mTokenizer::countText,
            canReduce = { effects[it] == ToolEffect.ReadOnly && latest.turn.calls[it].name != ToolDiscovery.ID },
            cost = ::cost
        )
        if (latest.resultImages == null && latest.results.any { it.has("textOffset") }) {
            val fitted = page(latest)
            if (cost(fitted) <= limit && fitted.results.any { it.has("textOffset") }) return older + fitted
        }

        // 旧写入、随机值、用户回答与搜索契约始终按原序保留。
        for (index in older.indices) {
            val reduced = reduce(older[index], initial.batches[index].effects, minimumReply = false)
            if (reduced == older[index]) continue
            older[index] = reduced
            if (cost(latest) <= limit) return older + latest
        }
        // 最后一批图片放不下时优先保留工具文本和元数据。
        val textOnly = latest.copy(resultImages = null)
        if (cost(textOnly) <= limit) return older + textOnly
        // 写入返回过大时仅精简数据，不能把已经成功的动作报告为可重试错误。
        val bounded = textOnly.copy(results = latest.results.mapIndexed { index, result ->
            if (effects[index] == ToolEffect.ExternalWrite) withoutPayload(result) else result
        })
        return older + page(bounded)
    }

    /** 选工具时保留原始命中供目录筛选，最低正文试算则不再推荐任何工具。 */
    private fun reducedHistory(
        checkpoint: AgentRuntimeCheckpoint,
        minimumReply: Boolean
    ): List<LLMToolExchange> =
        checkpoint.batches.mapIndexed { index, (exchange, effects) ->
            val projected = if (minimumReply && index == checkpoint.batches.lastIndex)
                ToolDiscovery.offeredResults(exchange, emptySet()) else exchange
            reduce(projected, effects, minimumReply)
        }

    private fun reduce(
        exchange: LLMToolExchange,
        effects: List<ToolEffect?>,
        minimumReply: Boolean
    ): LLMToolExchange {
        val results = exchange.results.mapIndexed { index, result ->
            // 批量跳过时，重复的收尾引导可能超过写入前预留的占位成本。最小版本仍保留每个配对错误码。
            if (minimumReply && result["code"]?.asString == ToolErrorCode.ACTIVE_TIME_LIMIT) {
                return@mapIndexed result.deepCopy().apply { remove("hint") }
            }
            if (result["kind"]?.asString != "success") return@mapIndexed result
            if (effects[index] == ToolEffect.ExternalWrite && minimumReply) return@mapIndexed withoutPayload(
                result
            )
            if (effects[index] != ToolEffect.ReadOnly || exchange.turn.calls[index].name == ToolDiscovery.ID) return@mapIndexed result
            // 已向模型发送过的页不改写游标，保留继续读取的位置。
            if (!minimumReply && mTokenizer.countText(result.toString()) <= MIN_EXCHANGE_TOKENS) return@mapIndexed result
            withoutPayload(result)
        }
        return exchange.copy(results = results, resultImages = null)
    }

    private fun withoutPayload(result: JsonObject): JsonObject {
        if (result["kind"]?.asString != "success") return result
        if (result.getAsJsonObject("data").size() == 0) return result
        return result.deepCopy().apply {
            add("data", JsonObject())
            addProperty("truncated", true)
        }
    }
}

/** 只投影尚未回传的最后一批，较早的发现结果不随目录变化而改写。 */
internal fun List<LLMToolExchange>.mapLatest(transform: (LLMToolExchange) -> LLMToolExchange): List<LLMToolExchange> =
    if (isEmpty()) this else dropLast(1) + transform(last())
