package me.kafuuneko.rpclient.libs.agent.model

/** 运行或群聊批次已用尽策略配额。 */
class AgentCostLimitException : IllegalStateException("Agent cost limit reached")

/** 主动执行时间已用完，等待用户的时间不计入限额。 */
class AgentActiveTimeLimit : IllegalStateException("Agent active time limit reached") {
    companion object {
        const val CODE = "active_budget_exceeded"
    }
}
