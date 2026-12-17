package me.kafuuneko.rpclient.libs.room.model

/** 角色目录轻量投影，包含通用记忆数、关联单聊统计与最近活跃时间。 */
data class MemoryCharacterOverview(
    val id: Long,
    val name: String,
    val avatar: String,
    val memoryCount: Int,
    val sessionCount: Int = 0,
    val sessionMemoryCount: Int = 0,
    val latestActivity: Long = 0L,
)

/** 记忆中心中可直接打开的会话条目，附带记忆数量、归属信息与记忆开关状态。 */
data class MemoryConversationOverview(
    val id: Long,
    val title: String,
    val isGroup: Boolean,
    val latest: Long,
    val characterId: Long = 0L,
    val subtitle: String = "",
    val memoryCount: Int = 0,
    val inheritMemory: Boolean = true,
    val recallMemory: Boolean = false,
)
