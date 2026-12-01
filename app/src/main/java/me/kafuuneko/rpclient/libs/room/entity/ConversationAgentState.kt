package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 会话运行归属与提交时钟。
 * - 运行仓库与恢复校验器保障每条记录恰有一个所有者，删除会话级联清理运行及剧情状态。
 */
@Entity(
    tableName = "conversation_agent_states",
    foreignKeys = [
        ForeignKey(
            entity = ChatSession::class,
            parentColumns = ["id"],
            childColumns = ["chatId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GroupChatSession::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        ),
    ],
    indices = [Index(value = ["chatId"], unique = true), Index(value = ["groupId"], unique = true)],
)
data class ConversationAgentState(
    @PrimaryKey val conversationKey: String,
    val chatId: Long? = null,
    val groupId: Long? = null,
    val historyVersion: Long = 0,
    val executionEpoch: Long = 0,
)
