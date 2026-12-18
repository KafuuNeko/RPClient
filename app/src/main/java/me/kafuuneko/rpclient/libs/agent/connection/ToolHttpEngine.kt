package me.kafuuneko.rpclient.libs.agent.connection

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.nio.charset.Charset
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.net.SocketFactory
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.httplog.HttpLogInterceptor
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * 一次有界响应；不会把认证头、Cookie 或底层 Response 暴露给调用者。
 */
data class ToolHttpPayload(
    val text: String,
    val contentType: String,
    val status: Int = 200,
    val finalUrl: String? = null,
    val contentLength: Long? = null,
    val metadataOnly: Boolean = false,
)

/**
 * 工具专用 HTTP 传输，独立于允许内网模型的 Provider 客户端。
 * - 每次执行使用独立连接池，逐跳选择系统代理，手动处理重定向。
 * - 每跳经过安全 DNS；跨源读取丢弃全部自定义头，写入不跨源重定向。
 * - 回调内关闭响应并限制解压字节数，取消会主动断开 socket。
 */
class ToolHttpEngine(
    private val mDns: Dns = Dns.SYSTEM,
    private val mSocketFactory: SocketFactory = DEFAULT_SOCKET_FACTORY,
    private val mProxySelector: ProxySelector? = ProxySelector.getDefault(),
    logs: HttpLogInterceptor? = null,
) {
    private val mBaseClient = OkHttpClient.Builder()
        .apply { logs?.install(this) }
        .socketFactory(mSocketFactory)
        // OkHttp 解析并选择目标地址；系统代理由该跳的 SocketFactory 连接到同一地址。
        .proxy(Proxy.NO_PROXY)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    /**
     * 派发已冻结的请求；secret 仅在构造认证头和响应脱敏时使用。
     *
     * @param config 冻结的连接配置。
     * @param query 已完成绑定并等待 URL 编码的查询参数。
     * @param body 已完成结构化绑定的请求体。
     * @param secret 仅用于本机加密或请求认证的凭据正文。
     * @param readUrl 是否启用无认证的公网文本读取限制。
     * @param metadataOnly 仅读取公网资源响应头，避免下载正文。
     * @param webSearch 公开搜索请求和网页读取共用逐跳 HTTPS 代理策略。
     * @return 已限流、解压和脱敏的响应文本及内容类型。
     */
    suspend fun execute(
        config: HttpToolConnection,
        query: Map<String, String>,
        body: String?,
        secret: String? = null,
        readUrl: Boolean = false,
        metadataOnly: Boolean = false,
        webSearch: Boolean = false,
    ): ToolHttpPayload {
        // 网页读取模式禁止携带任何凭据或自定义请求头。
        if (readUrl && (config.authMode != ToolAuthMode.None || config.credentialRef != null || config.headers.isNotEmpty() || secret != null)) {
            throw ToolHttpException(ToolErrorCode.HTTP_INVALID_CONFIGURATION)
        }
        if (config.authMode != ToolAuthMode.None && secret == null) {
            throw ToolHttpException(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
        }
        if (config.authMode == ToolAuthMode.Query && query.keys.any {
                it.equals(
                    config.authHeader,
                    ignoreCase = true
                )
            }) {
            throw ToolHttpException(ToolErrorCode.HTTP_INVALID_CONFIGURATION)
        }
        // 合并静态查询和模型参数后注入独立的 Query 凭据。
        val url = ToolNetworkPolicy.url(config.url).newBuilder().apply {
            (config.query + query).forEach { (name, value) -> setQueryParameter(name, value) }
            if (config.authMode == ToolAuthMode.Query) {
                setQueryParameter(config.authHeader, requireNotNull(secret))
            }
        }.build()
        // 构造请求头与请求体；Header 类认证统一经此注入。
        val builder = Request.Builder().url(url).header("Accept-Encoding", "gzip, deflate")
            .header("User-Agent", "RPClient/1.0")
        if (readUrl && metadataOnly) builder.tag(MetadataRequest::class.java, MetadataRequest)
        config.headers.forEach { (name, value) -> builder.header(name, value) }
        if (config.authMode in setOf(
                ToolAuthMode.Bearer,
                ToolAuthMode.ApiKey,
                ToolAuthMode.Header
            )
        ) {
            builder.header(
                config.authHeader,
                if (config.authMode == ToolAuthMode.Bearer) "Bearer $secret" else requireNotNull(
                    secret
                ),
            )
        }
        val requestBody = body?.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = builder.method(
            config.method,
            if (config.method in ToolHttpMethod.requiresBody) {
                requestBody ?: "{}".toRequestBody()
            } else {
                requestBody
            },
        ).build()
        // 逐跳连接使用同一套 DNS 约束，系统代理也只能连接这里批准的地址。
        val client = mBaseClient.newBuilder()
            .connectionPool(ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
            .callTimeout(config.timeoutMillis, TimeUnit.MILLISECONDS)
            .connectTimeout(config.timeoutMillis, TimeUnit.MILLISECONDS)
            .readTimeout(config.timeoutMillis, TimeUnit.MILLISECONDS)
            .build()
        try {
            return redirects(client, request, config, secret, readUrl, webSearch)
        } finally {
            client.connectionPool.evictAll()
        }
    }

    private suspend fun redirects(
        client: OkHttpClient,
        initial: Request,
        config: HttpToolConnection,
        secret: String?,
        readUrl: Boolean,
        webSearch: Boolean,
    ): ToolHttpPayload {
        var request = initial
        val allowPrivate = config.allowPrivateAddresses && !readUrl
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.timeoutMillis)
        // 总时限包含重定向链，不能用每跳重置计时绕开单工具限额。
        for (hop in 0..5) {
            ToolNetworkPolicy.checkLiteralHost(request.url.host, allowPrivate)
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw ToolHttpException(ToolErrorCode.HTTP_TIMEOUT)
            val proxy = selectProxy(request.url)
            // 每跳重新绑定读取目标，避免重定向沿用上一跳的域名或协议许可。
            val route = client.newBuilder()
                .dns(ToolSafeDns(allowPrivate, mDns, request.url.takeIf { readUrl || webSearch }))
                .apply {
                    if (proxy.type() != Proxy.Type.DIRECT) socketFactory(
                        ToolProxySocketFactory(
                            proxy
                        )
                    )
                }
                .build()
            val result = await(route, request, config.maxResponseBytes, remaining, readUrl)
            if (result is HopResult.Payload) {
                val payload = result.value
                return payload.copy(
                    text = if (secret.isNullOrEmpty()) payload.text else {
                        val encoded = URLEncoder.encode(secret, "UTF-8")
                        listOf(encoded.replace("+", "%20"), encoded, secret).distinct()
                            .sortedByDescending(String::length)
                            .fold(payload.text) { text, value -> text.replace(value, "[redacted]") }
                    }
                )
            }
            result as HopResult.Redirect
            if (hop == 5) throw ToolHttpException(ToolErrorCode.HTTP_REDIRECT_LIMIT)
            val next =
                request.url.resolve(result.location)
                    ?: throw ToolHttpException(ToolErrorCode.HTTP_INVALID_URL)
            ToolNetworkPolicy.url(next.toString())
            val sameOrigin =
                request.url.scheme == next.scheme && request.url.host == next.host && request.url.port == next.port
            val writes = request.method !in ToolHttpMethod.reads
            if (writes && (!sameOrigin || result.status !in setOf(
                    307,
                    308
                ))
            ) throw ToolHttpException(ToolErrorCode.HTTP_UNSAFE_REDIRECT)
            if (request.url.isHttps && !next.isHttps) throw ToolHttpException(ToolErrorCode.HTTP_UNSAFE_REDIRECT)
            request = if (sameOrigin) request.newBuilder().url(next).build() else {
                Request.Builder().url(next).method(request.method, null)
                    .tag(MetadataRequest::class.java, request.tag(MetadataRequest::class.java))
                    .header("Accept-Encoding", "gzip, deflate").header("User-Agent", "RPClient/1.0")
                    .build()
            }
        }
        throw ToolHttpException(ToolErrorCode.HTTP_REDIRECT_LIMIT)
    }

    private fun selectProxy(url: HttpUrl): Proxy {
        if (mSocketFactory !== DEFAULT_SOCKET_FACTORY || ToolNetworkPolicy.isNonPublicLiteral(url.host)) return Proxy.NO_PROXY
        // 选择器只需要站点身份，不应收到请求路径、凭据或查询值。
        val origin = url.newBuilder().encodedPath("/").query(null).fragment(null).build()
        return runCatching { mProxySelector?.select(origin.toUri())?.firstOrNull() }.getOrNull()
            ?: Proxy.NO_PROXY
    }

    private suspend fun await(
        client: OkHttpClient,
        request: Request,
        maxBytes: Int,
        remainingNanos: Long,
        readUrl: Boolean,
    ): HopResult = suspendCancellableCoroutine { continuation ->
        val call = client.newCall(request)
        call.timeout().timeout(remainingNanos, TimeUnit.NANOSECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        // 回调线程负责完整读取与关闭；异常不携带服务端文本或 URL。
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                val error = when (e) {
                    is ToolHttpException -> e
                    is SocketTimeoutException -> ToolHttpException(ToolErrorCode.HTTP_TIMEOUT)
                    else -> ToolHttpException(ToolErrorCode.HTTP_NETWORK_ERROR)
                }
                continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use { consume(it, maxBytes, readUrl) } }
                if (!continuation.isCancelled) result.fold(
                    onSuccess = { continuation.resume(it) },
                    onFailure = {
                        continuation.resumeWithException(
                            if (it is ToolHttpException) it else ToolHttpException(
                                ToolErrorCode.HTTP_INVALID_RESPONSE
                            )
                        )
                    },
                )
            }
        })
    }

    /** 每次跳转均保留仅检查元数据的请求意图。 */
    private object MetadataRequest

    private fun consume(response: Response, maxBytes: Int, readUrl: Boolean): HopResult {
        if (response.code in setOf(301, 302, 303, 307, 308)) {
            return HopResult.Redirect(
                response.header("Location")
                    ?: throw ToolHttpException(ToolErrorCode.HTTP_INVALID_REDIRECT),
                response.code
            )
        }

        // HEAD 和无正文成功状态仍可提供明确结果，避免把已成功的写入误报为未知。
        if (response.isSuccessful && !readUrl && (response.request.method == ToolHttpMethod.Head || response.code in setOf(
                204,
                205
            ))
        ) {
            return HopResult.Payload(
                ToolHttpPayload(
                    "{\"status\":${response.code}}",
                    "application/json", response.code
                )
            )
        }
        val contentType =
            response.body?.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty().lowercase()
        // 同一次 GET 即可检查跳转后的真实响应，不为二进制资源或错误页下载正文。
        val finalUrl = if (readUrl) response.request.url.toString() else null
        val textual = contentType in setOf(
            "text/plain",
            "text/markdown",
            "text/html",
            "application/xhtml+xml",
            "application/json"
        )
        if (readUrl && (!response.isSuccessful || !textual || response.request.tag(MetadataRequest::class.java) != null)) {
            return HopResult.Payload(
                ToolHttpPayload(
                    "", contentType, response.code, finalUrl,
                    response.body?.contentLength()?.takeIf { it >= 0 }, metadataOnly = true
                )
            )
        }
        val input = response.body?.byteStream()
            ?: throw ToolHttpException(ToolErrorCode.HTTP_INVALID_RESPONSE)
        // 显式处理 gzip/deflate，并在解压流上限流，不能信任 Content-Length。
        val decoded = when (response.header("Content-Encoding")?.lowercase()?.trim()) {
            null, "", "identity" -> input
            "gzip" -> GZIPInputStream(input)
            "deflate" -> InflaterInputStream(input)
            else -> throw ToolHttpException(ToolErrorCode.HTTP_UNSUPPORTED_ENCODING)
        }
        val bytes = decoded.use { readBounded(it, maxBytes) }
        val headerCharset = response.body?.contentType()?.charset()
        val metaCharset = if (headerCharset == null && contentType in setOf(
                "text/html",
                "application/xhtml+xml"
            )
        ) {
            val head = String(bytes, 0, minOf(8192, bytes.size), Charsets.ISO_8859_1)
            val name = HTML_CHARSET.find(head)?.groupValues?.get(1)
            name?.let { runCatching { Charset.forName(it) }.getOrNull() }
        } else null
        val charset = headerCharset ?: metaCharset ?: Charsets.UTF_8
        return HopResult.Payload(
            ToolHttpPayload(
                String(bytes, charset),
                contentType,
                response.code, finalUrl
            )
        )
    }

    private fun readBounded(input: InputStream, maxBytes: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer, 0, minOf(buffer.size, maxBytes + 1 - output.size()))
            if (count < 0) return output.toByteArray()
            if (output.size() + count > maxBytes) throw ToolHttpException(ToolErrorCode.HTTP_RESPONSE_TOO_LARGE)
            output.write(buffer, 0, count)
        }
    }

    private sealed interface HopResult {
        data class Redirect(val location: String, val status: Int) : HopResult
        data class Payload(val value: ToolHttpPayload) : HopResult
    }
}

private val DEFAULT_SOCKET_FACTORY: SocketFactory = SocketFactory.getDefault()
private val HTML_CHARSET = Regex(
    """<meta\b[^>]{0,600}?\bcharset\s*=\s*["']?\s*([a-zA-Z0-9._-]+)""",
    RegexOption.IGNORE_CASE
)
