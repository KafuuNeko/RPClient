package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/** 应用级 Agent 工具授权、记忆权限与运行限额。 */
@Entity(tableName = "agent_policy")
data class AgentPolicy(
    @PrimaryKey val id: Int = 0,
    val enabledToolIdsJson: String = "[]",
    val memoryReadOnly: Boolean = false,
    val autoPromoteMemory: Boolean = false,
    val maxToolRounds: Int = 5,
    val maxToolCalls: Int = 20,
    val maxModelRequests: Int = 8,
    val maxTotalTokens: Long = 64_000,
    val toolTimeoutMillis: Long = 30_000,
    val maxActiveMillis: Long = 180_000,
    val compactionWatermarkPercent: Int = 80,
    val maxGroupModelRequests: Int = 32,
    val maxGroupTotalTokens: Long = 256_000,
    val maxAutoBatches: Int = 3,
    val maxGroupActiveMillis: Long = 900_000,
)
