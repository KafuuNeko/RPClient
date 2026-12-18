package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

/** 单次 HTTP 交换。头部按原始顺序保存，允许重复字段，正文单独分块存储。 */
@Entity(tableName = "http_logs")
data class HttpRequestLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val method: String,
    val url: String,
    val requestHeaders: String,
    val protocol: String? = null,
    val status: Int? = null,
    val message: String? = null,
    val responseHeaders: String? = null,
    val durationMillis: Long? = null,
    val error: String? = null,
)

/** 仅保存网络层实际读写的字节，清空或淘汰父记录时一并删除。 */
@Entity(
    tableName = "http_log_chunks",
    primaryKeys = ["logId", "response", "position"],
    foreignKeys = [ForeignKey(
        entity = HttpRequestLog::class,
        parentColumns = ["id"],
        childColumns = ["logId"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class HttpLogChunk(
    val logId: Long,
    val response: Boolean,
    val position: Int,
    val bytes: ByteArray,
)
