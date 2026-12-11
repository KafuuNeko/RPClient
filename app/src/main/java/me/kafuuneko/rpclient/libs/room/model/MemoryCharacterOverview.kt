package me.kafuuneko.rpclient.libs.room.model

/** 角色目录轻量投影，数量包含全部仍保存的通用条目。 */
data class MemoryCharacterOverview(
    val id: Long,
    val name: String,
    val avatar: String,
    val memoryCount: Int
)

/** 记忆中心中可直接打开的会话条目，两种会话表的 ID 各自独立。 */
data class MemoryConversationOverview(
    val id: Long,
    val title: String,
    val isGroup: Boolean,
    val latest: Long
)
