package me.kafuuneko.rpclient.feature.httplog.model

import com.google.gson.JsonParser
import java.util.Locale
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogBodyBlock
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogHeaderItem
import me.kafuuneko.rpclient.libs.json.splitJsonText
import me.kafuuneko.rpclient.utils.JsonSyntaxToken
import me.kafuuneko.rpclient.utils.toPrettyJson
import me.kafuuneko.rpclient.utils.tokenizeJsonSyntax
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 拆分后的 HTTP URL 展示结构，便于列表突出路径与主机层级。 */
data class ParsedHttpUrl(
    val scheme: String,
    val host: String,
    val path: String,
)

/** HTTP 正文的轻量解析结果，用于安全决定格式化、语法高亮与 JSON 查看器入口。 */
data class HttpBodyAnalysis(
    val formattedBody: String?,
    val isJsonContent: Boolean,
    val isEventStream: Boolean,
    val canOpenJsonViewer: Boolean,
)

/**
 * 将原始 URL 拆分为协议、主机（含非默认端口）与路径查询串。
 * - 解析失败时回退保留原字符串作为路径，确保异常地址也能完整可见。
 *
 * @param rawUrl 原始请求地址。
 * @return 用于页面渲染的结构化 URL 片段。
 */
internal fun parseHttpLogUrl(rawUrl: String): ParsedHttpUrl {
    val parsed = rawUrl.toHttpUrlOrNull()
        ?: return ParsedHttpUrl(scheme = "", host = "", path = rawUrl)
    // 仅在非默认端口时附带端口号，IPv6 地址按标准补充方括号。
    val hostText = formatHostAuthority(
        host = parsed.host,
        port = parsed.port,
        scheme = parsed.scheme,
    )
    val query = parsed.encodedQuery
    val pathWithQuery = if (query.isNullOrEmpty()) {
        parsed.encodedPath
    } else {
        "${parsed.encodedPath}?$query"
    }
    return ParsedHttpUrl(
        scheme = parsed.scheme.lowercase(Locale.US),
        host = hostText,
        path = pathWithQuery,
    )
}

/**
 * 将原始 HTTP 头部文本解析为有序键值列表。
 * - 保留原始顺序及重复头字段（如多条 Cookie 或 Set-Cookie）。
 * - 仅按首个冒号拆分，避免值中的时间或 URL 冒号被错误截断。
 *
 * @param rawHeaders 原始头部文本。
 * @return 按记录顺序排列的头部条目列表。
 */
internal fun parseHttpHeaders(rawHeaders: String): List<HttpLogHeaderItem> {
    if (rawHeaders.isBlank()) return emptyList()
    // 仅以首个冒号切分字段名与值，保留值内冒号及重复头部顺序。
    return rawHeaders.lineSequence()
        .map { line -> line.trimEnd('\r') }
        .filter { line -> line.isNotBlank() }
        .map { line ->
            val separator = line.indexOf(':')
            if (separator > 0) {
                HttpLogHeaderItem(
                    name = line.substring(0, separator).trim(),
                    value = line.substring(separator + 1).trim(),
                )
            } else {
                HttpLogHeaderItem(name = "", value = line.trim())
            }
        }
        .toList()
}

/**
 * 大小写不敏感地读取最后一个匹配头部的字段值。
 *
 * @param headers 已解析的头部列表。
 * @param name 目标头部字段名。
 * @return 匹配到的字段值，未找到时返回 null。
 */
internal fun extractHeaderValue(
    headers: List<HttpLogHeaderItem>,
    name: String,
): String? {
    return headers.lastOrNull { header ->
        header.name.equals(name, ignoreCase = true)
    }?.value
}

/**
 * 提取不含参数（如 charset）的精简媒体类型字符串。
 *
 * @param contentType 原始 Content-Type 头部值。
 * @return 小写精简媒体类型，缺失或为空时返回 null。
 */
internal fun extractShortMediaType(contentType: String?): String? {
    val raw = contentType?.substringBefore(';')?.trim()?.lowercase(Locale.US)
    return raw?.takeIf { it.isNotEmpty() }
}

/**
 * 分析预览正文的格式特征，决定页内 JSON 美化、语法高亮以及分层 JSON 查看器入口。
 * - 完整且在页内格式化预算内的 JSON 对象或数组生成美化文本；已格式化一致时不提供无意义切换。
 * - 预览截断但疑似 JSON 且总传输体积可控时仍开放 JSON 查看器，点击后再按需读取完整载荷。
 *
 * @param rawBody 当前加载的解码正文文本。
 * @param contentType 精简或原始 Content-Type 头部值。
 * @param isBinary 是否为二进制或无法解压的载荷。
 * @param hasMore 正文在当前预览上限之后是否仍有未加载部分。
 * @param rawBytes 数据库中已录制的原始字节总数。
 * @return 正文展示模式与能力标记。
 */
internal fun analyzeHttpBody(
    rawBody: String,
    contentType: String?,
    isBinary: Boolean,
    hasMore: Boolean,
    rawBytes: Long,
): HttpBodyAnalysis {
    if (isBinary || rawBody.isBlank()) {
        return HttpBodyAnalysis(
            formattedBody = null,
            isJsonContent = false,
            isEventStream = false,
            canOpenJsonViewer = false,
        )
    }
    val mediaType = extractShortMediaType(contentType)
    val isEventStream = mediaType == "text/event-stream"
    if (isEventStream) {
        return HttpBodyAnalysis(
            formattedBody = null,
            isJsonContent = false,
            isEventStream = true,
            canOpenJsonViewer = false,
        )
    }
    val trimmed = rawBody.trim()
    val looksLikeJsonContainer = (trimmed.startsWith("{") && trimmed.endsWith("}"))
        || (trimmed.startsWith("[") && trimmed.endsWith("]"))
    val declaresJson = mediaType?.contains("json") == true
    // 完整加载且在页内解析预算内的 JSON 才执行美化，避免超大文档拖慢预览。
    if (!hasMore && (looksLikeJsonContainer || declaresJson)) {
        val parsed = if (trimmed.length <= MAX_INLINE_PRETTY_CHARS) {
            runCatching { JsonParser.parseString(trimmed) }.getOrNull()
        } else {
            null
        }
        if (parsed != null && (parsed.isJsonObject || parsed.isJsonArray)) {
            val pretty = parsed.toPrettyJson()
            return HttpBodyAnalysis(
                formattedBody = pretty.takeIf { formatted -> formatted != rawBody },
                isJsonContent = true,
                isEventStream = false,
                canOpenJsonViewer = true,
            )
        }
        if (trimmed.length > MAX_INLINE_PRETTY_CHARS && declaresJson) {
            return HttpBodyAnalysis(
                formattedBody = null,
                isJsonContent = true,
                isEventStream = false,
                canOpenJsonViewer = rawBytes <= MAX_JSON_VIEWER_RAW_BYTES,
            )
        }
    }
    // 预览截断但属于 JSON 载荷时，仍保留语法高亮并允许在合理体积内打开完整 JSON 查看器。
    val looksLikePartialJson = declaresJson
        || trimmed.startsWith("{")
        || trimmed.startsWith("[")
    return HttpBodyAnalysis(
        formattedBody = null,
        isJsonContent = looksLikePartialJson,
        isEventStream = false,
        canOpenJsonViewer = hasMore && looksLikePartialJson && rawBytes <= MAX_JSON_VIEWER_RAW_BYTES,
    )
}

/**
 * 将正文拆分为可由 LazyColumn 虚拟化渲染的连续文本块，并将全局 JSON 词法区间投影到各块内。
 * - 先整体分词再按块投影，确保跨块长字符串保持连续正确的语法着色。
 * - 超出词法上限时安全降级为无着色文本块，不阻塞主线程或引发 OOM。
 *
 * @param text 待拆分的正文文本。
 * @param isJsonContent 是否按 JSON 词法高亮。
 * @return 有界连续正文块列表。
 */
internal fun buildHttpBodyBlocks(
    text: String,
    isJsonContent: Boolean,
): List<HttpLogBodyBlock> {
    if (text.isEmpty()) return emptyList()
    val chunks = splitJsonText(source = text, blockSize = BODY_BLOCK_SIZE)
    val tokens = if (isJsonContent) tokenizeHttpJsonSafely(text) else emptyList()
    if (tokens.isEmpty()) {
        return chunks.map { chunk -> HttpLogBodyBlock(text = chunk) }
    }
    // 顺序扫描投影全局 Token 到每个 2 KB 渲染块，避免重复分词或复制整份 Token 列表。
    var offset = 0
    var tokenIndex = 0
    return chunks.map { chunk ->
        val end = offset + chunk.length
        while (tokenIndex < tokens.size && tokens[tokenIndex].end <= offset) {
            tokenIndex++
        }
        val spans = mutableListOf<JsonSyntaxToken>()
        var cursor = tokenIndex
        while (cursor < tokens.size && tokens[cursor].start < end) {
            val token = tokens[cursor++]
            spans += token.copy(
                start = maxOf(token.start, offset) - offset,
                end = minOf(token.end, end) - offset,
            )
        }
        offset = end
        HttpLogBodyBlock(text = chunk, jsonTokens = spans)
    }
}

/**
 * 对 JSON 文本执行受上限保护的词法高亮分析，超限时安全降级为空列表。
 *
 * @param text 待着色的 JSON 文本。
 * @return 用于 Compose 着色的词法区间列表。
 */
internal fun tokenizeHttpJsonSafely(text: String): List<JsonSyntaxToken> {
    if (text.isBlank()) return emptyList()
    return runCatching {
        tokenizeJsonSyntax(source = text, maxTokens = MAX_SYNTAX_TOKENS)
    }.getOrDefault(emptyList())
}

/**
 * 将达到 1 秒及以上的耗时格式化为简洁的小数秒数值（不含单位）。
 * - 10 秒以内保留至多两位小数，10 秒及以上保留一位小数并去除多余末尾零。
 *
 * @param durationMillis 请求耗时（毫秒）。
 * @return 用于填入秒级本地化资源占位符的数值字符串。
 */
internal fun formatDurationSecondsValue(durationMillis: Long): String {
    val seconds = durationMillis / 1000.0
    val pattern = if (seconds >= 10.0) "%.1f" else "%.2f"
    return String.format(Locale.US, pattern, seconds)
        .trimEnd('0')
        .trimEnd('.')
}

/**
 * 将字节数格式化为紧凑的人类可读体积（B / KB / MB）。
 *
 * @param bytes 字节数。
 * @return 标准化体积标签，如 `512 B`、`14.2 KB`、`2.35 MB`。
 */
internal fun formatByteSize(bytes: Long): String {
    val safe = bytes.coerceAtLeast(0L)
    if (safe < 1024L) return "$safe B"
    val kib = safe / 1024.0
    if (kib < 1024.0) {
        val number = if (kib >= 100.0) {
            String.format(Locale.US, "%.0f", kib)
        } else {
            String.format(Locale.US, "%.1f", kib).removeSuffix(".0")
        }
        return "$number KB"
    }
    val mib = kib / 1024.0
    val pattern = if (mib >= 10.0) "%.1f" else "%.2f"
    val number = String.format(Locale.US, pattern, mib).trimEnd('0').trimEnd('.')
    return "$number MB"
}

/** 按主机类型与默认端口规则拼装权威主机名。 */
private fun formatHostAuthority(host: String, port: Int, scheme: String): String {
    val defaultPort = when (scheme.lowercase(Locale.US)) {
        "https" -> 443
        "http" -> 80
        else -> -1
    }
    if (port == defaultPort || port <= 0) return host
    return if (host.contains(':')) "[$host]:$port" else "$host:$port"
}

private const val BODY_BLOCK_SIZE = 2_048
private const val MAX_INLINE_PRETTY_CHARS = 262_144
private const val MAX_JSON_VIEWER_RAW_BYTES = 1_048_576L
private const val MAX_SYNTAX_TOKENS = 40_000
