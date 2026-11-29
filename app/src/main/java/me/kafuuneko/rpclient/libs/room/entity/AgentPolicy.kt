package me.kafuuneko.rpclient.libs.room.entity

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
) {
    companion object {
        const val BUILTIN_ID = -1L
        const val MAX_NAME_LENGTH = 100
    }
}
