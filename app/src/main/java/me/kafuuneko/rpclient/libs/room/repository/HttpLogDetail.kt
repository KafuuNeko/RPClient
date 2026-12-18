package me.kafuuneko.rpclient.libs.room.repository

import java.io.IOException
import java.io.InputStream
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okio.Buffer
import okio.Source
import okio.Timeout
import okio.buffer
import okio.ByteString.Companion.toByteString

/** 仅供用户打开调试详情时展示的单页快照。 */
data class HttpLogDetail(
    val head: String,
    val body: String,
    val hasMore: Boolean,
    val base64: Boolean,
)

/** 单次 HTTP 交换的结构化调试快照，包含原始记录元信息与当前页解码正文。 */
data class HttpLogInspection(
    val log: HttpRequestLog,
    val detail: HttpLogDetail,
)

private const val PAGE_SIZE = 8192

/**
 * 按需解码一页正文，不将整个响应或解压结果装入内存。
 * - 文本按 UTF-16 偏移展示，分页边界不拆分代理对。
 * - 非文本或无法解压的内容可用 Base64 查看原始字节。
 */
internal fun readHttpLogDetail(
    log: HttpRequestLog,
    response: Boolean,
    page: Long,
    chunk: (Int) -> ByteArray?,
): HttpLogDetail {
    val headers = if (response) log.responseHeaders.orEmpty() else log.requestHeaders
    val head = if (response) {
        listOfNotNull(
            log.protocol,
            log.status,
            log.message,
            log.error
        ).joinToString(" ") + "\n" + headers
    } else {
        "${log.method} ${log.url}\n$headers"
    }

    // 只为查看解码，重复头和传输字节保持原样。
    fun header(name: String) = headers.lineSequence()
        .lastOrNull { it.substringBefore(':').equals(name, ignoreCase = true) }
        ?.substringAfter(':')?.trim()

    val type = header("Content-Type")?.toMediaTypeOrNull()
    val encoding = header("Content-Encoding")?.lowercase()
    val binary = type?.type in setOf("image", "audio", "video") ||
        type?.subtype == "octet-stream" || encoding !in listOf(null, "identity", "gzip", "deflate")
    if (!binary) {
        try {
            val raw = ChunkSource(chunk).buffer().inputStream()
            val stream = when (encoding) {
                "gzip" -> GZIPInputStream(raw)
                "deflate" -> InflaterInputStream(raw)
                else -> raw
            }
            return stream.textPage(head, page, type?.charset() ?: Charsets.UTF_8)
        } catch (_: IOException) {
            // 不完整的压缩流仍可检查已收到的原始数据。
        }
    }
    val bytes = chunk(page.toInt())
    return HttpLogDetail(
        head = head,
        body = bytes?.toByteString()?.base64().orEmpty(),
        hasMore = bytes != null && chunk(page.toInt() + 1) != null,
        base64 = true,
    )
}

/** 只在读取时访问下一块，关闭详情无需扫描剩余记录。 */
private class ChunkSource(private val mChunk: (Int) -> ByteArray?) : Source {
    private val mPending = Buffer()
    private var mPosition = 0

    override fun read(sink: Buffer, byteCount: Long): Long {
        if (byteCount == 0L) return 0L
        if (mPending.exhausted()) mPending.write(mChunk(mPosition++) ?: return -1L)
        return mPending.read(sink, byteCount)
    }

    override fun timeout() = Timeout.NONE
    override fun close() = mPending.clear()
}

/** 页码按固定窗口计算，跨页的代理对整体归到下一页。 */
private fun InputStream.textPage(head: String, page: Long, charset: Charset): HttpLogDetail =
    bufferedReader(charset).use { reader ->
        var remaining = (page * PAGE_SIZE - 1).coerceAtLeast(0)
        while (remaining > 0) {
            val skipped = reader.skip(remaining)
            if (skipped == 0L) break
            remaining -= skipped
        }
        // 前后各多看一个字符，避免拆分跨页表情。
        val prefix = if (page == 0L) -1 else reader.read()
        val text = CharArray(PAGE_SIZE + 1)
        var size = 0
        while (size < text.size) {
            val count = reader.read(text, size, text.size - size)
            if (count < 0) break
            size += count
        }
        val body = buildString {
            if (prefix >= 0 && prefix.toChar().isHighSurrogate()) append(prefix.toChar())
            append(text, 0, minOf(size, PAGE_SIZE))
            if (lastOrNull()?.isHighSurrogate() == true) deleteCharAt(lastIndex)
        }
        HttpLogDetail(head, body, hasMore = size > PAGE_SIZE, base64 = false)
    }
