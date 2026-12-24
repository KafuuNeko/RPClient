package me.kafuuneko.rpclient.libs.agent.model

/** 运行或群聊批次已用尽策略配额。 */
class AgentCostLimitException(group: Boolean = false) :
    IllegalStateException("Agent cost limit reached") {
    val code = if (group) "group_budget_exceeded" else "run_budget_exceeded"
}

/** 正常收尾时供任务卡解释提前停用工具的原因。 */
object AgentRunOutcome {
    const val ACTIVE_TIME_LIMIT = "active_budget_exceeded"
    const val REPEATED_READS = "repeated_reads"
}

/** 同一群聊批次已结算及正在预占的用量。 */
data class AgentBatchUsage(val requests: Int, val tokens: Long, val activeMillis: Long)
