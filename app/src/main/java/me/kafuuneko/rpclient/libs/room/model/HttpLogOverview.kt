package me.kafuuneko.rpclient.libs.room.model

/** 列表仅需请求行与状态，不读取认证头及正文。 */
data class HttpLogOverview(
    val id: Long,
    val startedAt: Long,
    val method: String,
    val url: String,
    val status: Int?,
    val durationMillis: Long?,
    val failed: Boolean,
)
