package me.kafuuneko.rpclient.libs.room.repository

import androidx.sqlite.db.SupportSQLiteDatabase
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * 在 Agent 授权或群聊重生成时校验已提交的消息、群摘要和图片引用。
 * @param conversation 需要校验历史版本的单聊或群聊。
 * @return 按消息和附件顺序计算的 SHA-256 指纹。
 */
internal fun SupportSQLiteDatabase.historyFingerprint(conversation: ConversationRef): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val single = conversation is ConversationRef.Single
    val family = if (single) "chat_messages" else "group_chat_messages"
    val arguments = arrayOf<Any>(conversation.id)

    fun field(bytes: ByteArray?) {
        digest.update(ByteBuffer.allocate(4).putInt(bytes?.size ?: -1).array())
        if (bytes != null) digest.update(bytes)
    }

    fun messages(table: String, metadata: String) {
        field(table.toByteArray())
        val projection =
            "id, $metadata, length(CAST(content AS BLOB)), substr(CAST(content AS BLOB), 1, 65536)"
        query(
            "SELECT $projection FROM $table WHERE sessionId = ? ORDER BY id",
            arguments
        ).use { rows ->
            while (rows.moveToNext()) {
                val last = rows.columnCount - 1
                for (column in 0 until last) field(rows.getString(column)?.toByteArray())
                // 空正文的长度已经参与散列，SQLite 对空 BLOB 切片可能返回 NULL。
                if (rows.getLong(last - 1) > 0L) digest.update(rows.getBlob(last))
                // 长消息只为溢出部分读取后续块，短消息一次游标即可完成。
                var offset = 65536
                while (offset < rows.getLong(last - 1)) {
                    query(
                        "SELECT substr(CAST(content AS BLOB), ?, 65536) FROM $table WHERE id = ?",
                        arrayOf<Any>(offset + 1, rows.getLong(0))
                    ).use { part ->
                        check(part.moveToFirst())
                        digest.update(part.getBlob(0))
                    }
                    offset += 65536
                }
            }
        }
    }

    messages(
        family,
        if (single) "createTime, source, coveredMessageId" else "createTime, source, speakerCharacterId, speakerNameSnapshot, generationBatchId"
    )
    if (!single) messages("group_chat_summaries", "createTime, coveredMessageId")
    val type = if (single) "single" else "group"
    field("images".toByteArray())
    query(
        """SELECT i.messageId, i.position, i.imageUuid, i.captionRevision FROM message_images i JOIN $family m ON m.id = i.messageId
        WHERE m.sessionId = ? AND i.messageType = ? ORDER BY i.messageId, i.position""",
        arrayOf<Any>(conversation.id, type)
    ).use { rows ->
        while (rows.moveToNext()) for (i in 0 until rows.columnCount) field(
            rows.getString(i).toByteArray()
        )
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
