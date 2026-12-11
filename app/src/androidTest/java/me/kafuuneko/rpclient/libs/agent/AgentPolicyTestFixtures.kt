package me.kafuuneko.rpclient.libs.agent

import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository

/** 将测试所需的工具集合编码为目录默认值的差异。 */
internal fun AgentRunRepository.onlyTestTools(vararg ids: String): String {
    val defaults = AgentPolicy()
    val selected = ids.toSet()
    return toolOverrides(defaults, enabledTools(defaults) + selected, selected)
}

/** 保存并启用测试策略，常量默认策略仍由生产仓库保护。 */
internal suspend fun AgentRunRepository.updateTestPolicy(update: (AgentPolicy) -> AgentPolicy) {
    val current = policy()
    val id = current.id.takeIf { it > 0 } ?: 0
    val saved = savePolicy(update(current).copy(id = id, name = "Fixture"))
    activatePolicy(saved)
}
