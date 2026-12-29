package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.model.AgentBatchUsage
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.prompt.model.AgentRequestDecision
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.AgentRun

/** 请求覆盖的输出上限优先于服务默认值，与协议编码一致。 */
internal val AgentTurnPlan.outputLimit: Int
    get() = input.request.options.maxTokens ?: input.provider.maxTokens

internal val AgentTurnPlan.window: Int get() = input.provider.contextTokens - outputLimit

/**
 * 单轮决策使用同一份额度快照。
 * - 窗口约束每一笔请求，单次运行和群聊账本约束所有后续请求之和。
 * - 最终扣款仍由仓库在事务内校验，等待恢复后重新读取快照。
 */
internal class AgentRequestBudget(
    policy: AgentPolicy,
    run: AgentRun,
    batch: AgentBatchUsage?,
    previousActiveMillis: Long = 0L,
) {
    private val mRunTokens = policy.maxTotalTokens - run.totalTokens
    private val mBatchTokens =
        batch?.let { policy.maxGroupTotalTokens - it.tokens } ?: Long.MAX_VALUE
    private val mRunRequests = policy.maxModelRequests - run.modelRequests
    private val mBatchRequests =
        batch?.let { policy.maxGroupModelRequests - it.requests } ?: Int.MAX_VALUE

    private val mRunActiveRemaining = policy.maxActiveMillis - run.activeMillis
    private val mBatchActiveRemaining = batch?.let {
        policy.maxGroupActiveMillis - previousActiveMillis - it.activeMillis
    } ?: Long.MAX_VALUE

    val activeTimeRemaining = minOf(mRunActiveRemaining, mBatchActiveRemaining)
    val activeTimeExhausted = activeTimeRemaining <= 0L
    val remaining = minOf(mRunTokens, mBatchTokens)
    val requests = minOf(mRunRequests, mBatchRequests)

    // 至少留出发现、实际执行、最终回复三个请求，避免发现后只能收尾。
    val canDiscover = requests >= 3 && policy.maxToolRounds - run.toolRounds >= 2 &&
        policy.maxToolCalls - run.toolCalls >= 2

    // 正常用完工具机会时，即使最后一次调用跨过时限也不提示提前收尾。
    private val mQuotaStopReason = when {
        mRunRequests < 2 -> AgentRequestDecision.RunLimit
        mBatchRequests < 2 -> AgentRequestDecision.GroupLimit
        run.toolRounds >= policy.maxToolRounds || run.toolCalls >= policy.maxToolCalls -> AgentRequestDecision.ToolLimit
        else -> null
    }
    val stoppedByActiveTime = mQuotaStopReason == null && activeTimeExhausted
    val stopReason = mQuotaStopReason ?: when {
        mBatchActiveRemaining <= 0L -> AgentRequestDecision.GroupLimit
        mRunActiveRemaining <= 0L -> AgentRequestDecision.TimeLimit
        else -> null
    }
    val tokenLimitReason =
        if (mBatchTokens < mRunTokens) AgentRequestDecision.GroupLimit else AgentRequestDecision.RunLimit

    /**
     * 本次正文必须同时满足两个账本以及单请求窗口。
     *
     * @param plan 当前运行的请求计划。
     * @return 此轮正文请求可用的 Token 上限。
     */
    fun replyLimit(plan: AgentTurnPlan): Int =
        minOf(plan.window.toLong(), remaining - plan.outputLimit).toInt()

    /**
     * 为工具轮和下一次最小正文分别保留输出，并为新增的配对交换留出输入空间。
     *
     * @param plan 当前运行的请求计划。
     * @param finalInput 已有交换和必留内容在收尾协议中的成本。
     * @return 预留收尾成本后的工具请求上限。
     */
    fun toolLimit(plan: AgentTurnPlan, finalInput: Long): Int {
        val available = remaining - plan.outputLimit * 2L - finalInput
        return minOf(plan.window.toLong(), available).toInt() - EXCHANGE_RESERVE
    }

    /**
     * 窗口不足和累计配额不足需要不同的恢复操作。
     *
     * @param plan 本轮请求计划。
     * @param input 实际输入的 Token 成本。
     */
    fun requireReply(plan: AgentTurnPlan, input: Long) {
        if (input > plan.window) throw PromptBudgetExceededException(
            requiredTokens = input.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            promptBudget = plan.window
        )
        val cost = input + plan.outputLimit
        if (mRunRequests <= 0 || cost > mRunTokens) throw AgentCostLimitException()
        if (mBatchRequests <= 0 || cost > mBatchTokens) throw AgentCostLimitException(group = true)
    }

    companion object {
        /**
         * 判断策略限额是否足够完成“发现工具、执行工具、输出正文”最短链路。
         *
         * @param policy 当前生效的 Agent 策略。
         * @return 为假时首轮无法启用按需发现，运行期和设置页均回退为直接声明。
         */
        fun allowsDiscovery(policy: AgentPolicy): Boolean =
            policy.maxModelRequests >= 3 && policy.maxToolRounds >= 2 && policy.maxToolCalls >= 2
    }
}
