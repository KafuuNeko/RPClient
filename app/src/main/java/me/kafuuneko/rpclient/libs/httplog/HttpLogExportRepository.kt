package me.kafuuneko.rpclient.libs.httplog

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.json.JsonDocumentCodec
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.repository.HttpBodyDescriptor
import me.kafuuneko.rpclient.libs.room.repository.HttpRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.describeHttpBody
import me.kafuuneko.rpclient.libs.room.repository.readFullHttpTextIfWithin
import me.kafuuneko.rpclient.libs.room.repository.streamBase64HttpBodyChunks
import me.kafuuneko.rpclient.libs.room.repository.streamHttpBodyChunks
import okhttp3.MediaType

/** 只向宿主暴露随机任务标识和文件元数据，不暴露私有路径或原始报文。 */
data class PreparedHttpLogExport(
    val token: String,
    val fileName: String,
    val mimeType: String,
)

/** 按冻结导出快照的 MIME 类型与建议文件名启动系统保存选择器。 */
class CreateHttpLogDocumentContract : ActivityResultContract<PreparedHttpLogExport, Uri?>() {
    /**
     * 使用冻结快照的文件名与具体 MIME 打开系统文档保存器。
     *
     * @param context 创建系统选择器的宿主环境。
     * @param input 已固定文件名与类型的导出快照。
     * @return 创建目标文档的系统请求。
     */
    override fun createIntent(context: Context, input: PreparedHttpLogExport): Intent =
        ActivityResultContracts.CreateDocument(input.mimeType)
            .createIntent(context, input.fileName)

    /**
     * 仅在用户确认保存时返回目标 URI，取消返回 null。
     *
     * @param resultCode 系统文档选择器的结果码。
     * @param intent 选择器返回的数据。
     * @return 用户确认的文档地址，取消时为空。
     */
    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

/**
 * HTTP 调试日志流式导出仓库。
 *
 * 核心职责：
 * - 在私有缓存中流式冻结完整正文或整次 HTTP 交换报文，避免剪贴板字数上限与 OOM。
 * - JSON 正文在安全预算内自动美化为 `.json`，二进制正文原样导出原始字节与匹配扩展名。
 * - 系统选择器返回目标 URI 后分块写出，完成、失败或取消均及时清理临时快照。
 */
class HttpLogExportRepository(
    private val mContext: Context,
    private val mLogs: HttpRequestLogRepository,
) {
    private val mDirectory: File get() = File(mContext.cacheDir, "http-log-exports")

    /**
     * 冻结单侧（请求或响应）的完整正文到临时文件，返回系统保存器所需的元数据。
     * - 合法且在预算内的 JSON 自动格式化为 `.json`；超限或非法 JSON 降级保留完整解码原文。
     * - 二进制或无法解压的内容直接流式写出原始字节，不转 Base64。
     *
     * @param logId 目标 HTTP 日志主键。
     * @param response 是否导出响应侧；为 false 时导出请求侧。
     * @return 冻结完成的导出任务描述。
     */
    suspend fun prepareBody(logId: Long, response: Boolean): PreparedHttpLogExport {
        val token = UUID.randomUUID().toString()
        val file = exportFile(token)
        val sideSuffix = if (response) "response" else "request"
        return try {
            withContext(Dispatchers.IO) {
                clearExpired()
                val context = currentCoroutineContext()
                val log = requireNotNull(mLogs.findLog(logId)) { "HTTP log $logId is unavailable." }
                val descriptor = describeHttpBody(log = log, response = response)
                val chunkReader: (Int) -> ByteArray? = { position ->
                    mLogs.readChunk(id = logId, response = response, position = position)
                }
                // 按媒体类型分流：JSON 优先尝试受控美化，其余文本与二进制全程流式直写。
                val (extension, mimeType) = writeBodyToFile(
                    file = file,
                    log = log,
                    response = response,
                    descriptor = descriptor,
                    chunk = chunkReader,
                    checkActive = context::ensureActive,
                )
                context.ensureActive()
                // 分块读取遇到淘汰也会返回空块，仍在增长的响应则允许导出当前快照。
                check(mLogs.findLog(logId) != null) { "HTTP log removed during export." }
                PreparedHttpLogExport(
                    token = token,
                    fileName = "http-log-$logId-$sideSuffix.$extension",
                    mimeType = mimeType,
                )
            }
        } catch (error: Throwable) {
            // 协程取消或写入失败时同步清理残留缓存，防止遗留未引用的明文敏感文件。
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            throw error
        }
    }

    /**
     * 冻结整次 HTTP 交换（包含完整请求与响应的起始行、全部头部及正文）到临时文本文件。
     * - 全程流式分块写出，不把大响应体整体载入内存；二进制正文按 3 字节对齐流式 Base64 输出。
     *
     * @param logId 目标 HTTP 日志主键。
     * @return 冻结完成的导出任务描述。
     */
    suspend fun prepareExchange(logId: Long): PreparedHttpLogExport {
        val token = UUID.randomUUID().toString()
        val file = exportFile(token)
        return try {
            withContext(Dispatchers.IO) {
                clearExpired()
                val context = currentCoroutineContext()
                val log = requireNotNull(mLogs.findLog(logId)) { "HTTP log $logId is unavailable." }
                val requestBytes = mLogs.totalBytes(id = logId, response = false)
                val responseBytes = mLogs.totalBytes(id = logId, response = true)
                // 依次写出请求段与响应段，兼容连接前失败（尚无响应头）和仍在接收中的流式请求。
                file.outputStream().buffered().use { output ->
                    writeExchangeSection(
                        title = "REQUEST",
                        headLines = buildRequestHeadLines(log),
                        log = log,
                        response = false,
                        rawBytes = requestBytes,
                        chunk = { pos -> mLogs.readChunk(logId, false, pos) },
                        output = output,
                        checkActive = context::ensureActive,
                    )
                    output.write("\n\n".toByteArray(Charsets.UTF_8))
                    writeExchangeSection(
                        title = "RESPONSE",
                        headLines = buildResponseHeadLines(log),
                        log = log,
                        response = true,
                        rawBytes = responseBytes,
                        chunk = { pos -> mLogs.readChunk(logId, true, pos) },
                        output = output,
                        checkActive = context::ensureActive,
                    )
                    output.flush()
                }
                context.ensureActive()
                check(mLogs.findLog(logId) != null) { "HTTP log removed during export." }
                PreparedHttpLogExport(
                    token = token,
                    fileName = "http-log-$logId-exchange.txt",
                    mimeType = "text/plain",
                )
            }
        } catch (error: Throwable) {
            withContext(NonCancellable + Dispatchers.IO) { file.delete() }
            throw error
        }
    }

    /**
     * 将冻结快照分块复制到用户选择的目标 URI，完成后删除临时快照。
     *
     * @param token 准备阶段生成的任务标识。
     * @param destination 系统保存选择器返回的文档 URI。
     */
    suspend fun write(token: String, destination: Uri) = withContext(Dispatchers.IO) {
        val file = exportFile(token)
        try {
            // 分块写出并在每块前检查取消，失败时回滚清理目标空文件。
            file.inputStream().use { input ->
                val output = mContext.contentResolver.openOutputStream(destination, "wt")
                    ?: error("Cannot open HTTP log export destination.")
                output.use { stream ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        stream.write(buffer, 0, count)
                    }
                }
            }
        } catch (error: Throwable) {
            runCatching { DocumentsContract.deleteDocument(mContext.contentResolver, destination) }
            throw error
        } finally {
            file.delete()
        }
    }

    /**
     * 清理取消或已失效的私有导出快照。
     *
     * @param token 待清理快照的任务标识。
     */
    fun discard(token: String) {
        exportFile(token).delete()
    }

    /** 将单侧正文写出到缓存文件，返回最终扩展名与 MIME 类型。 */
    private fun writeBodyToFile(
        file: File,
        log: HttpRequestLog,
        response: Boolean,
        descriptor: HttpBodyDescriptor,
        chunk: (Int) -> ByteArray?,
        checkActive: () -> Unit,
    ): Pair<String, String> {
        val mediaType = descriptor.mediaType
        val isJsonType = mediaType?.subtype?.lowercase(Locale.US)?.contains("json") == true
        // 对体积在格式化预算内的 JSON 尝试受控两空格美化，保持导出文件直接可读。
        if (!descriptor.binary) {
            val candidate = readFullHttpTextIfWithin(
                log = log,
                response = response,
                maxChars = MAX_FORMAT_JSON_CHARS,
                chunk = chunk,
            )
            if (candidate != null && shouldTryFormatJson(
                    candidate = candidate,
                    isJsonType = isJsonType
                )
            ) {
                val formatted = tryFormatJsonToFile(
                    source = candidate,
                    file = file,
                    checkActive = checkActive,
                )
                if (formatted) return "json" to "application/json"
            }
            // 超预算、非 JSON 或语法不完整的文本正文直接流式写出完整解码内容。
            val streamed = tryStreamBody(
                file = file,
                encoding = descriptor.encoding,
                decompress = true,
                chunk = chunk,
                checkActive = checkActive,
            )
            if (streamed) {
                return resolveTextFileSpec(mediaType)
            }
        }
        // 二进制内容或解压失败的残缺压缩流直接导出原始字节，不损坏底层载荷。
        file.outputStream().buffered().use { output ->
            streamHttpBodyChunks(
                encoding = descriptor.encoding,
                decompress = false,
                chunk = chunk,
                output = output,
                checkActive = checkActive,
            )
        }
        return resolveBinaryFileSpec(mediaType = mediaType, encoding = descriptor.encoding)
    }

    /** 尝试用流式编解码器将合法 JSON 格式化写入文件，失败或超预算时返回 false 以便降级。 */
    private fun tryFormatJsonToFile(
        source: String,
        file: File,
        checkActive: () -> Unit,
    ): Boolean {
        // 格式化失败或超预算时主动删除半成品缓存，交由上层回退为原文流式导出。
        return try {
            file.bufferedWriter(Charsets.UTF_8).use { writer ->
                JsonDocumentCodec.format(
                    source = source,
                    output = writer,
                    checkActive = checkActive,
                )
            }
            true
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            file.delete()
            false
        }
    }

    /** 尝试流式解压写出正文，遇到中断压缩流时返回 false 以便回退原始字节。 */
    private fun tryStreamBody(
        file: File,
        encoding: String?,
        decompress: Boolean,
        chunk: (Int) -> ByteArray?,
        checkActive: () -> Unit,
    ): Boolean {
        // 解压流遇到提前中断或损坏时清理半截文件，让调用方回退导出原始压缩字节。
        return try {
            file.outputStream().buffered().use { output ->
                streamHttpBodyChunks(
                    encoding = encoding,
                    decompress = decompress,
                    chunk = chunk,
                    output = output,
                    checkActive = checkActive,
                )
            }
            true
        } catch (_: IOException) {
            file.delete()
            false
        }
    }

    /** 写出整次交换文本文件中的单个方向分段（起始行、头部与正文）。 */
    private fun writeExchangeSection(
        title: String,
        headLines: String,
        log: HttpRequestLog,
        response: Boolean,
        rawBytes: Long,
        chunk: (Int) -> ByteArray?,
        output: OutputStream,
        checkActive: () -> Unit,
    ) {
        val headerBlock = "=== $title ===\n${headLines.trimEnd('\r', '\n')}"
        output.write(headerBlock.toByteArray(Charsets.UTF_8))
        if (rawBytes <= 0L) return
        output.write("\n\n".toByteArray(Charsets.UTF_8))
        val descriptor = describeHttpBody(log = log, response = response)
        // 文本优先流式解码写出，解压异常或二进制载荷回退为带标记的无损 Base64 流。
        if (!descriptor.binary) {
            try {
                streamHttpBodyChunks(
                    encoding = descriptor.encoding,
                    decompress = true,
                    chunk = chunk,
                    output = output,
                    checkActive = checkActive,
                )
                return
            } catch (_: IOException) {
                output.write("\n[Raw Base64 Fallback]\n".toByteArray(Charsets.UTF_8))
                streamBase64HttpBodyChunks(
                    chunk = chunk,
                    output = output,
                    checkActive = checkActive,
                )
                return
            }
        }
        output.write("[Base64]\n".toByteArray(Charsets.UTF_8))
        streamBase64HttpBodyChunks(
            chunk = chunk,
            output = output,
            checkActive = checkActive,
        )
    }

    /** 拼装请求段起始行与原始请求头。 */
    private fun buildRequestHeadLines(log: HttpRequestLog): String = buildString {
        append(log.method).append(' ').append(log.url)
        if (log.requestHeaders.isNotBlank()) {
            append('\n').append(log.requestHeaders.trimEnd('\r', '\n'))
        }
    }

    /** 拼装响应段状态行、错误信息与原始响应头。 */
    private fun buildResponseHeadLines(log: HttpRequestLog): String = buildString {
        val statusLine = listOfNotNull(log.protocol, log.status, log.message).joinToString(" ")
        if (statusLine.isNotEmpty()) append(statusLine)
        if (!log.error.isNullOrBlank()) {
            if (isNotEmpty()) append('\n')
            append("Error: ").append(log.error)
        }
        if (!log.responseHeaders.isNullOrBlank()) {
            if (isNotEmpty()) append('\n')
            append(log.responseHeaders.trimEnd('\r', '\n'))
        }
        if (isEmpty()) append("(No response received)")
    }

    /** 判断文本是否可能是 JSON 容器，避免普通词句或纯数字误走 JSON 格式化。 */
    private fun shouldTryFormatJson(candidate: String, isJsonType: Boolean): Boolean {
        val trimmed = candidate.trim()
        if (trimmed.isEmpty()) return false
        val container = (trimmed.startsWith("{") && trimmed.endsWith("}"))
            || (trimmed.startsWith("[") && trimmed.endsWith("]"))
        return container || (isJsonType && (trimmed.startsWith("{") || trimmed.startsWith("[")))
    }

    /** 为非 JSON 文本正文选择恰当的扩展名与 MIME 类型。 */
    private fun resolveTextFileSpec(mediaType: MediaType?): Pair<String, String> {
        val subtype = mediaType?.subtype?.lowercase(Locale.US)
        return when {
            subtype == "html" -> "html" to "text/html"
            subtype == "xml" || subtype?.endsWith("+xml") == true -> "xml" to "application/xml"
            subtype == "csv" -> "csv" to "text/csv"
            else -> "txt" to "text/plain"
        }
    }

    /** 为二进制或未解压载荷匹配原始文件扩展名与 MIME 类型。 */
    private fun resolveBinaryFileSpec(
        mediaType: MediaType?,
        encoding: String?,
    ): Pair<String, String> {
        // 未解压时按传输编码选择后缀，不能让调用方误认成已解码的原文件。
        if (encoding == "gzip") return "gz" to "application/gzip"
        val type = mediaType?.type?.lowercase(Locale.US)
        val subtype = mediaType?.subtype?.lowercase(Locale.US)
        return when {
            type == "image" && subtype == "png" -> "png" to "image/png"
            type == "image" && (subtype == "jpeg" || subtype == "jpg") -> "jpg" to "image/jpeg"
            type == "image" && subtype == "webp" -> "webp" to "image/webp"
            type == "image" && subtype == "gif" -> "gif" to "image/gif"
            type == "application" && subtype == "pdf" -> "pdf" to "application/pdf"
            type == "audio" && subtype == "mpeg" -> "mp3" to "audio/mpeg"
            type == "audio" && subtype == "wav" -> "wav" to "audio/wav"
            else -> "bin" to "application/octet-stream"
        }
    }

    /** 每次准备导出前清理超过 24 小时的遗留缓存文件。 */
    private fun clearExpired() {
        mDirectory.apply { mkdirs() }.listFiles()
            ?.filter { file -> System.currentTimeMillis() - file.lastModified() > MAX_AGE }
            ?.forEach { file -> file.delete() }
    }

    /** 仅接受合法 UUID 作为缓存文件名，防止路径穿越。 */
    private fun exportFile(token: String): File {
        require(UUID.fromString(token).toString() == token) { "Invalid HTTP log export token." }
        return File(mDirectory, token)
    }

    private companion object {
        const val MAX_FORMAT_JSON_CHARS = 2_097_152
        const val MAX_AGE = 24 * 60 * 60 * 1000L
    }
}
