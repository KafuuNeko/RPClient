package me.kafuuneko.rpclient.feature.agentpolicy

import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentLimitDraft
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentLimitField
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy

/** 将策略的毫秒限额投影为编辑器使用的秒数。 */
internal fun AgentPolicy.toLimitDraft(): AgentLimitDraft = AgentLimitDraft(
    rounds = maxToolRounds.toString(),
    calls = maxToolCalls.toString(),
    requests = maxModelRequests.toString(),
    tokens = maxTotalTokens.toString(),
    seconds = (maxActiveMillis / 1000).toString(),
    toolSeconds = (toolTimeoutMillis / 1000).toString(),
    groupRequests = maxGroupModelRequests.toString(),
    groupTokens = maxGroupTotalTokens.toString(),
    autoBatches = maxAutoBatches.toString(),
    groupSeconds = (maxGroupActiveMillis / 1000).toString(),
    watermark = compactionWatermarkPercent.toString(),
)

/** 修改草稿的指定字段。 */
internal fun AgentLimitDraft.change(field: AgentLimitField, value: String): AgentLimitDraft =
    when (field) {
        AgentLimitField.Rounds -> copy(rounds = value)
        AgentLimitField.Calls -> copy(calls = value)
        AgentLimitField.Requests -> copy(requests = value)
        AgentLimitField.Tokens -> copy(tokens = value)
        AgentLimitField.Seconds -> copy(seconds = value)
        AgentLimitField.ToolSeconds -> copy(toolSeconds = value)
        AgentLimitField.GroupRequests -> copy(groupRequests = value)
        AgentLimitField.GroupTokens -> copy(groupTokens = value)
        AgentLimitField.AutoBatches -> copy(autoBatches = value)
        AgentLimitField.GroupSeconds -> copy(groupSeconds = value)
        AgentLimitField.Watermark -> copy(watermark = value)
    }

/** 解析整份限额草稿，未编辑的时长保留已有毫秒精度。 */
internal fun AgentLimitDraft.applyTo(policy: AgentPolicy): AgentPolicy = policy.copy(
    maxToolRounds = rounds.trim().toInt(),
    maxToolCalls = calls.trim().toInt(),
    maxModelRequests = requests.trim().toInt(),
    maxTotalTokens = tokens.trim().toLong(),
    maxActiveMillis = seconds.toMillis(policy.maxActiveMillis),
    toolTimeoutMillis = toolSeconds.toMillis(policy.toolTimeoutMillis),
    maxGroupModelRequests = groupRequests.trim().toInt(),
    maxGroupTotalTokens = groupTokens.trim().toLong(),
    maxAutoBatches = autoBatches.trim().toInt(),
    maxGroupActiveMillis = groupSeconds.toMillis(policy.maxGroupActiveMillis),
    compactionWatermarkPercent = watermark.trim().toInt(),
)

private fun String.toMillis(previousMillis: Long): Long {
    val seconds = trim().toLong()
    return if (seconds == previousMillis / 1000) previousMillis else Math.multiplyExact(
        seconds,
        1000L
    )
}
