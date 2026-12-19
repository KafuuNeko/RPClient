package me.kafuuneko.rpclient.libs.agent.model

/** 运行或群聊批次已用尽策略配额。 */
class AgentCostLimitException(group: Boolean = false) :
    IllegalStateException("Agent cost limit reached") {
    val code = if (group) "group_budget_exceeded" else "run_budget_exceeded"
}

/** 主动执行时间已用完，等待用户的时间不计入限额。 */
class AgentActiveTimeLimit : IllegalStateException("Agent active time limit reached") {
    companion object {
        const val CODE = "active_budget_exceeded"
    }
}

/** 同一群聊批次已结算及正在预占的用量。 */
data class AgentBatchUsage(val requests: Int, val tokens: Long, val activeMillis: Long)
