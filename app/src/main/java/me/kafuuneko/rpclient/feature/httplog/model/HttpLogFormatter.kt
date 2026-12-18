package me.kafuuneko.rpclient.feature.httplog.model

import com.google.gson.JsonParser
import java.util.Locale
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogHeaderItem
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
 * 分析当前页正文的格式特征，仅对单页完整 JSON 对象或数组生成格式化文本。
 * - 二进制 Base64 或空正文直接跳过解析。
 * - 多页 JSON 仍标记为 JSON 内容以启用轻量语法高亮，但不执行全量格式化。
 *
 * @param rawBody 当前页解码后的正文文本。
 * @param contentType 精简或原始 Content-Type 头部值。
 * @param isBase64 是否为二进制 Base64 视图。
 * @param hasMore 后续是否还有未加载分页。
 * @param page 当前页码（从 0 开始）。
 * @return 正文展示模式与能力标记。
 */
internal fun analyzeHttpBody(
    rawBody: String,
    contentType: String?,
    isBase64: Boolean,
    hasMore: Boolean,
    page: Long,
): HttpBodyAnalysis {
    if (isBase64 || rawBody.isBlank()) {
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
    // 仅在单页完整载荷时尝试解析 JSON，避免分页截断导致无意义的解析开销。
    val trimmed = rawBody.trim()
    val looksLikeJsonContainer = (trimmed.startsWith("{") && trimmed.endsWith("}"))
        || (trimmed.startsWith("[") && trimmed.endsWith("]"))
    val declaresJson = mediaType?.contains("json") == true
    val isSinglePage = page == 0L && !hasMore
    if (isSinglePage && (looksLikeJsonContainer || declaresJson)) {
        val parsed = runCatching { JsonParser.parseString(trimmed) }.getOrNull()
        if (parsed != null && (parsed.isJsonObject || parsed.isJsonArray)) {
            val pretty = parsed.toPrettyJson()
            return HttpBodyAnalysis(
                formattedBody = pretty.takeIf { formatted -> formatted != rawBody },
                isJsonContent = true,
                isEventStream = false,
                canOpenJsonViewer = true,
            )
        }
    }
    val looksLikePartialJson = declaresJson
        || trimmed.startsWith("{")
        || trimmed.startsWith("[")
    return HttpBodyAnalysis(
        formattedBody = null,
        isJsonContent = looksLikePartialJson,
        isEventStream = false,
        canOpenJsonViewer = false,
    )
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
 * 拼接供一键复制使用的完整原始 HTTP 文本，避免空正文产生多余空行。
 *
 * @param rawHead 请求行/状态行及全部原始头部。
 * @param rawBody 当前页原始正文。
 * @param isBase64 正文是否为 Base64 编码视图。
 * @return 可直接写入剪贴板的文本。
 */
internal fun buildRawHttpCopyText(
    rawHead: String,
    rawBody: String,
    isBase64: Boolean,
): String {
    val normalizedHead = rawHead.trimEnd('\r', '\n')
    if (rawBody.isEmpty()) return normalizedHead
    val prefix = if (isBase64) "[Base64]\n" else ""
    return "$normalizedHead\n\n$prefix$rawBody"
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

private const val MAX_SYNTAX_TOKENS = 8_000
