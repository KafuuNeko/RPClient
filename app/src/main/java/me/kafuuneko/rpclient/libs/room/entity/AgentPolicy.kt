package me.kafuuneko.rpclient.libs.room.entity

import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyLimits
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** 玩家自定义的应用级 Agent 策略；内置默认仅在读取时构造。 */
@Entity(tableName = "agent_policy")
data class AgentPolicy(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String = "",
    val toolOverridesJson: String = "{}",
    val memoryReadOnly: Boolean = false,
    val autoPromoteMemory: Boolean = false,
    @ColumnInfo(defaultValue = "0") val proactiveSceneState: Boolean = false,
    @ColumnInfo(defaultValue = "0") val proactiveMemory: Boolean = false,
    val maxToolRounds: Int = AgentPolicyLimits.Rounds.default,
    val maxToolCalls: Int = AgentPolicyLimits.Calls.default,
    val maxModelRequests: Int = AgentPolicyLimits.Requests.default,
    val maxTotalTokens: Long = AgentPolicyLimits.Tokens.storedDefault,
    val toolTimeoutMillis: Long = AgentPolicyLimits.ToolSeconds.storedDefault,
    val maxActiveMillis: Long = AgentPolicyLimits.Seconds.storedDefault,
    val compactionWatermarkPercent: Int = AgentPolicyLimits.Watermark.default,
    val maxGroupModelRequests: Int = AgentPolicyLimits.GroupRequests.default,
    val maxGroupTotalTokens: Long = AgentPolicyLimits.GroupTokens.storedDefault,
    val maxAutoBatches: Int = AgentPolicyLimits.AutoBatches.default,
    val maxGroupActiveMillis: Long = AgentPolicyLimits.GroupSeconds.storedDefault,
    @ColumnInfo(defaultValue = "'{}'") val mcpGrantsJson: String = "{}",
    @ColumnInfo(defaultValue = "1") val skipExternalConfirmation: Boolean = true,
    @ColumnInfo(defaultValue = "0") val allowPrivateNetworkAccess: Boolean = false,
) {
    companion object {
        const val BUILTIN_ID = -1L

        /**
         * 负数身份保留给只读策略；实际可选项以目录为准。
         *
         * @param id 策略的稳定标识。
         * @return 该标识是否属于预置策略。
         */
        fun isBuiltin(id: Long): Boolean = id < 0

        val builtins = listOf(AgentPolicy(id = BUILTIN_ID))
        const val MAX_NAME_LENGTH = 100
    }
}
