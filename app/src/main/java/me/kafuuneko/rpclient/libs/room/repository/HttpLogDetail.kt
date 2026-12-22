package me.kafuuneko.rpclient.libs.room.repository

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.Charset
import java.util.Locale
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okio.Buffer
import okio.ByteString.Companion.toByteString
import okio.Source
import okio.Timeout
import okio.buffer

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

/** 详情页连续预览使用的有界快照，不将超长响应或二进制载荷整体装入内存。 */
data class HttpLogPreview(
    val log: HttpRequestLog,
    val body: String,
    val hasMore: Boolean,
    val binary: Boolean,
    val rawBytes: Long,
)

/** HTTP 单侧正文的解码与媒体类型描述，供预览和流式导出共享。 */
internal data class HttpBodyDescriptor(
    val mediaType: MediaType?,
    val encoding: String?,
    val charset: Charset,
    val binary: Boolean,
)

private const val PAGE_SIZE = 8192
private const val STREAM_BUFFER_SIZE = 8192
private const val BASE64_CHUNK_BYTES = 3 * 1024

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
    val head = formatHttpLogHead(log = log, response = response)
    val descriptor = describeHttpBody(log = log, response = response)
    // 仅对文本且支持解压的流按分页窗口解码，避免整段正文驻留内存。
    if (!descriptor.binary) {
        try {
            return openDecodedStream(encoding = descriptor.encoding, chunk = chunk)
                .textPage(head = head, page = page, charset = descriptor.charset)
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

/**
 * 按最大字符预算连续读取解码后的正文前缀，供详情页无缝滚动与按需向下追加使用。
 * - 二进制或无法解压的正文不转换为 Base64 堆进内存，直接标记为二进制交由文件导出处理。
 * - 截断边界自动避开 UTF-16 高代理项，避免末尾出现乱码字符。
 *
 * @param log 原始交换记录。
 * @param response 是否读取响应侧；为 false 时读取请求侧。
 * @param maxChars 本次最多加载的解码字符数。
 * @param rawBytes 数据库中该侧已录制的原始字节总数。
 * @param chunk 按分块序号读取原始字节的回调。
 * @return 有界预览快照。
 */
internal fun readHttpLogPreview(
    log: HttpRequestLog,
    response: Boolean,
    maxChars: Int,
    rawBytes: Long,
    chunk: (Int) -> ByteArray?,
): HttpLogPreview {
    require(maxChars > 0) { "Preview character limit must be positive." }
    val descriptor = describeHttpBody(log = log, response = response)
    if (rawBytes <= 0L) {
        return HttpLogPreview(
            log = log,
            body = "",
            hasMore = false,
            binary = false,
            rawBytes = 0L,
        )
    }
    if (!descriptor.binary) {
        try {
            // 仅顺序读取预算窗口内的字符，到达上限即停止扫描后续分块。
            val result = openDecodedStream(encoding = descriptor.encoding, chunk = chunk)
                .readBoundedText(maxChars = maxChars, charset = descriptor.charset)
            return HttpLogPreview(
                log = log,
                body = result.first,
                hasMore = result.second,
                binary = false,
                rawBytes = rawBytes,
            )
        } catch (_: IOException) {
            // 损坏或提前中断的压缩流降级为二进制原始文件导出，不丢失已收到的字节。
        }
    }
    return HttpLogPreview(
        log = log,
        body = "",
        hasMore = false,
        binary = true,
        rawBytes = rawBytes,
    )
}

/**
 * 若指定侧为文本且完整长度不超过上限，则读取完整文本（供 JSON 查看器或格式化导出使用）。
 *
 * @param log 原始交换记录。
 * @param response 是否读取响应侧。
 * @param maxChars 允许的最大字符数上限。
 * @param chunk 按分块序号读取原始字节的回调。
 * @return 完整解码文本；若为二进制、解压失败或超出字符上限则返回 null。
 */
internal fun readFullHttpTextIfWithin(
    log: HttpRequestLog,
    response: Boolean,
    maxChars: Int,
    chunk: (Int) -> ByteArray?,
): String? {
    val descriptor = describeHttpBody(log = log, response = response)
    if (descriptor.binary) return null
    return try {
        val (text, hasMore) = openDecodedStream(encoding = descriptor.encoding, chunk = chunk)
            .readBoundedText(maxChars = maxChars, charset = descriptor.charset)
        if (hasMore) null else text
    } catch (_: IOException) {
        null
    }
}

/**
 * 解析 HTTP 单侧头部中的媒体类型、编码方式与二进制判定结果。
 *
 * @param log 原始交换记录。
 * @param response 是否检查响应侧头部。
 * @return 标准化后的正文描述信息。
 */
internal fun describeHttpBody(log: HttpRequestLog, response: Boolean): HttpBodyDescriptor {
    val headers = if (response) log.responseHeaders.orEmpty() else log.requestHeaders

    // 按最后一次出现的同名头部读取媒体类型与传输编码，保持与解码路径一致。
    fun header(name: String): String? = headers.lineSequence()
        .lastOrNull { line -> line.substringBefore(':').equals(name, ignoreCase = true) }
        ?.substringAfter(':')
        ?.trim()

    val mediaType = header("Content-Type")?.toMediaTypeOrNull()
    val encoding = header("Content-Encoding")?.lowercase(Locale.US)
    val binary = mediaType?.type in setOf("image", "audio", "video")
        || mediaType?.subtype == "octet-stream"
        || encoding !in listOf(null, "identity", "gzip", "deflate")
    return HttpBodyDescriptor(
        mediaType = mediaType,
        encoding = encoding,
        charset = mediaType?.charset() ?: Charsets.UTF_8,
        binary = binary,
    )
}

/**
 * 以恒定内存将单侧完整正文流式写出到目标输出流。
 * - 文本且可解压时写出完整解码字节，二进制或解压异常时由调用方决定回退写入原始压缩字节。
 *
 * @param encoding 响应或请求的 Content-Encoding。
 * @param decompress 是否尝试按编码方式透明解压。
 * @param chunk 按序号读取原始分块的回调。
 * @param output 目标输出流，关闭由调用方管理。
 * @param checkActive 协程取消检查回调。
 */
internal fun streamHttpBodyChunks(
    encoding: String?,
    decompress: Boolean,
    chunk: (Int) -> ByteArray?,
    output: OutputStream,
    checkActive: () -> Unit = {},
) {
    val sourceStream = if (decompress) {
        openDecodedStream(encoding = encoding, chunk = chunk)
    } else {
        ChunkSource(chunk).buffer().inputStream()
    }
    // 固定 8 KB 缓冲区边读边写并持续响应取消，避免大载荷驻留堆内存。
    sourceStream.use { input ->
        val buffer = ByteArray(STREAM_BUFFER_SIZE)
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
    }
}

/**
 * 将原始字节流按 3 字节对齐分块编码为无损 Base64 写入输出流，避免大二进制在报文导出时 OOM。
 *
 * @param chunk 按序号读取原始分块的回调。
 * @param output 目标输出流，关闭由调用方管理。
 * @param checkActive 协程取消检查回调。
 */
internal fun streamBase64HttpBodyChunks(
    chunk: (Int) -> ByteArray?,
    output: OutputStream,
    checkActive: () -> Unit = {},
) {
    // 每次读满 3 的倍数个字节再编码，保证分段 Base64 之间不产生非法填充等号。
    ChunkSource(chunk).buffer().inputStream().use { input ->
        val buffer = ByteArray(BASE64_CHUNK_BYTES)
        while (true) {
            checkActive()
            var filled = 0
            while (filled < buffer.size) {
                val read = input.read(buffer, filled, buffer.size - filled)
                if (read < 0) break
                filled += read
            }
            if (filled == 0) break
            val encoded = buffer.toByteString(0, filled).base64()
            output.write(encoded.toByteArray(Charsets.US_ASCII))
            if (filled < buffer.size) break
        }
    }
}

/** 拼装单侧标准起始行与原始头部文本。 */
internal fun formatHttpLogHead(log: HttpRequestLog, response: Boolean): String {
    val headers = if (response) log.responseHeaders.orEmpty() else log.requestHeaders
    return if (response) {
        listOfNotNull(
            log.protocol,
            log.status,
            log.message,
            log.error,
        ).joinToString(" ") + "\n" + headers
    } else {
        "${log.method} ${log.url}\n$headers"
    }
}

/** 打开原始或透明解压后的输入流，只在读取时按需拉取下一分块。 */
private fun openDecodedStream(
    encoding: String?,
    chunk: (Int) -> ByteArray?,
): InputStream {
    val raw = ChunkSource(chunk).buffer().inputStream()
    return when (encoding) {
        "gzip" -> GZIPInputStream(raw)
        "deflate" -> InflaterInputStream(raw)
        else -> raw
    }
}

/** 只在读取时访问下一块，关闭详情无需扫描剩余记录。 */
private class ChunkSource(private val mChunk: (Int) -> ByteArray?) : Source {
    private val mPending = Buffer()
    private var mPosition = 0

    /**
     * 按需从日志分块读取正文，避免一次装入整个载荷。
     *
     * @param sink 接收正文的缓冲区。
     * @param byteCount 本次最多读取的字节数。
     * @return 实际读取长度，结束时为负一。
     */
    override fun read(sink: Buffer, byteCount: Long): Long {
        if (byteCount == 0L) return 0L
        if (mPending.exhausted()) mPending.write(mChunk(mPosition++) ?: return -1L)
        return mPending.read(sink, byteCount)
    }

    /**
     * 声明本地分块读取不使用网络超时。
     *
     * @return 本地读取的超时策略。
     */
    override fun timeout() = Timeout.NONE

    /** 释放尚未消费的正文缓冲。 */
    override fun close() = mPending.clear()
}

/** 从流首部顺序读取至多 [maxChars] 个字符，并返回是否仍有未读内容。 */
private fun InputStream.readBoundedText(
    maxChars: Int,
    charset: Charset,
): Pair<String, Boolean> = bufferedReader(charset).use { reader ->
    val builder = StringBuilder(minOf(maxChars, PAGE_SIZE))
    val buffer = CharArray(PAGE_SIZE)
    var remaining = maxChars
    var hasMore = false
    // 读取满预算后再多探测一个字符以确定是否存在后续内容。
    while (remaining > 0) {
        val toRead = minOf(buffer.size, remaining)
        val count = reader.read(buffer, 0, toRead)
        if (count < 0) break
        builder.append(buffer, 0, count)
        remaining -= count
    }
    if (remaining == 0 && reader.read() >= 0) {
        hasMore = true
        if (builder.lastOrNull()?.isHighSurrogate() == true) {
            builder.deleteCharAt(builder.lastIndex)
        }
    }
    builder.toString() to hasMore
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
