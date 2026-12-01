package me.kafuuneko.rpclient.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy

/** 内置策略在列表、详情与会话设置中共用同一套本地化名称和说明。 */
@StringRes
internal fun builtinPolicyTitle(id: Long): Int = when (id) {
    AgentPolicy.BUILTIN_NARRATIVE_ID -> R.string.agent_policy_narrative
    AgentPolicy.BUILTIN_TRPG_ID -> R.string.agent_policy_trpg
    else -> R.string.agent_policy_default
}

@StringRes
internal fun builtinPolicyDescription(id: Long): Int = when (id) {
    AgentPolicy.BUILTIN_NARRATIVE_ID -> R.string.agent_narrative_desc
    AgentPolicy.BUILTIN_TRPG_ID -> R.string.agent_trpg_desc
    else -> R.string.agent_balanced_desc
}
