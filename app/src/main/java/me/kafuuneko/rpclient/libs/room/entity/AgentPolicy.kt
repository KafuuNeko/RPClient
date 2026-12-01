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
    val maxTotalTokens: Long = 256_000L,
    val toolTimeoutMillis: Long = 30_000,
    val maxActiveMillis: Long = 180_000,
    val compactionWatermarkPercent: Int = 80,
    val maxGroupModelRequests: Int = 32,
    val maxGroupTotalTokens: Long = 1_024_000L,
    val maxAutoBatches: Int = 3,
    val maxGroupActiveMillis: Long = 900_000,
) {
    companion object {
        const val BUILTIN_ID = -1L
        const val BUILTIN_NARRATIVE_ID = -2L
        const val BUILTIN_TRPG_ID = -3L

        /** 负数身份保留给只读策略；实际可选项以目录为准。 */
        fun isBuiltin(id: Long): Boolean = id < 0

        val builtins = listOf(
            AgentPolicy(id = BUILTIN_ID),
            AgentPolicy(
                id = BUILTIN_NARRATIVE_ID,
                toolOverridesJson = """{"search_lore":false,"read_lore_entry":false,"search_chat":false,"read_messages":false,"promote_memory_scope":false,"roll_dice":false,"calculate":false,"ask_user":false}""",
                maxToolRounds = 3, maxToolCalls = 8, maxModelRequests = 5,
                maxTotalTokens = 192_000L, maxGroupTotalTokens = 768_000L
            ),
            AgentPolicy(
                id = BUILTIN_TRPG_ID,
                maxToolRounds = 6,
                maxToolCalls = 24,
                maxModelRequests = 10,
                maxTotalTokens = 384_000L,
                maxGroupTotalTokens = 1_536_000L,
                maxActiveMillis = 240_000
            ),
        )
        const val MAX_NAME_LENGTH = 100
    }
}
