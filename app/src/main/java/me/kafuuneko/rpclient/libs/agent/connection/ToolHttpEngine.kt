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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream
import java.util.zip.InflaterInputStream
import javax.net.SocketFactory
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.httplog.HttpLogInterceptor
import me.kafuuneko.rpclient.libs.media.ToolImageSession
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink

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
    internal val imageBytes: ByteArray? = null,
)

/** 一次手工测试的写入派发标记。跨跳共享，网络线程只记录是否开始发送，不保存请求内容。 */
internal class HttpWriteDispatch : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<HttpWriteDispatch>

    val started = AtomicBoolean(false)
}

/**
 * 工具专用 HTTP 传输，独立于允许内网模型的 Provider 客户端。
 * - 每次执行使用独立连接池，逐跳选择系统代理，手动处理重定向。
 * - 动态目标逐跳校验 DNS；跨源读取丢弃全部自定义头，写入不跨源重定向。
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
        .followRedirects(followRedirects = false)
        .followSslRedirects(followProtocolRedirects = false)
        .retryOnConnectionFailure(retryOnConnectionFailure = false)
        .build()

    /**
     * 派发已冻结的请求；secret 仅在构造认证头和响应脱敏时使用。
     *
     * @param config 冻结的连接配置。
     * @param query 已完成绑定并等待 URL 编码的查询参数。
     * @param body 已完成结构化绑定的请求体。
     * @param secret 仅用于本机加密或请求认证的凭据正文。
     * @param readUrl 是否启用无认证的动态网页读取模式。
     * @param metadataOnly 仅读取目标资源响应头，避免下载正文。
     * @param allowPrivateNetworkAccess 是否允许动态 URL 和跨源跳转访问本机与局域网。
     * @return 已限流、解压和脱敏的响应文本及内容类型。
     */
    suspend fun execute(
        config: HttpToolConnection,
        query: Map<String, String>,
        body: String?,
        secret: String? = null,
        readUrl: Boolean = false,
        metadataOnly: Boolean = false,
        allowPrivateNetworkAccess: Boolean = false,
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
                    other = config.authHeader,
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
                name = config.authHeader,
                value = if (config.authMode == ToolAuthMode.Bearer) "Bearer $secret" else requireNotNull(
                    secret
                ),
            )
        }
        val requestBody = body?.toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = builder.method(
            method = config.method,
            body = if (config.method in ToolHttpMethod.requiresBody) {
                requestBody ?: "{}".toRequestBody()
            } else {
                requestBody
            },
        ).build()
        // 逐跳连接使用同一套 DNS 约束，系统代理也只能连接这里批准的地址。
        val client = mBaseClient.newBuilder()
            .connectionPool(
                connectionPool = ConnectionPool(
                    maxIdleConnections = 0,
                    keepAliveDuration = 1,
                    timeUnit = TimeUnit.MILLISECONDS
                )
            )
            .callTimeout(timeout = config.timeoutMillis, unit = TimeUnit.MILLISECONDS)
            .connectTimeout(timeout = config.timeoutMillis, unit = TimeUnit.MILLISECONDS)
            .readTimeout(timeout = config.timeoutMillis, unit = TimeUnit.MILLISECONDS)
            .build()
        try {
            return redirects(
                client = client,
                initial = request,
                config = config,
                secret = secret,
                readUrl = readUrl,
                allowPrivateNetworkAccess = allowPrivateNetworkAccess
            )
        } finally {
            client.connectionPool.evictAll()
        }
    }

    /**
     * 在工具总时限内跟随重定向并读取最终响应。
     * - 每次更换目标都重新核对访问范围，跨源跳转不沿用原站的认证信息。
     * @param client 本轮使用的 HTTP 客户端。
     * @param initial 完成参数绑定的首个请求。
     * @param config 连接配置及响应上限。
     * @param secret 需要从返回内容中排除的凭据。
     * @param readUrl 是否按动态网址读取规则处理。
     * @param allowPrivateNetworkAccess 本轮策略是否允许访问私有网络。
     * @return 最后一跳的响应及最终地址。
     */
    private suspend fun redirects(
        client: OkHttpClient,
        initial: Request,
        config: HttpToolConnection,
        secret: String?,
        readUrl: Boolean,
        allowPrivateNetworkAccess: Boolean,
    ): ToolHttpPayload {
        var request = initial
        var dynamicTarget = readUrl
        // 写请求仅允许同源 307/308，方法和正文始终不变，目标集合只属于本次调用。
        val writeTargets =
            if (initial.method in ToolHttpMethod.writes) mutableSetOf<HttpUrl>() else null
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.timeoutMillis)
        // 总时限包含重定向链，不能用每跳重置计时绕开单工具限额。
        for (hop in 0..5) {
            // 片段不会发给服务端。保留路径和查询参数，阻止同址自环及多跳回环。
            if (writeTargets != null) {
                val target = request.url.newBuilder().fragment(null).build()
                if (!writeTargets.add(target)) throw ToolHttpException(ToolErrorCode.HTTP_REDIRECT_LIMIT)
            }
            // 数字地址不会进入 OkHttp 的 DNS 回调，需在连接之前单独检查。
            val publicOnly = dynamicTarget && !allowPrivateNetworkAccess
            if (publicOnly && ToolNetworkPolicy.isNonPublicLiteral(request.url.host)) {
                throw ToolHttpException(ToolErrorCode.HTTP_ADDRESS_BLOCKED)
            }
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw ToolHttpException(ToolErrorCode.HTTP_TIMEOUT)
            val proxy = selectProxy(request.url)
            // 每跳重新绑定读取目标，避免重定向沿用上一跳的域名或协议许可。
            val route = client.newBuilder()
                .dns(
                    dns = if (publicOnly) ToolSafeDns(
                        mDelegate = mDns,
                        httpsTarget = request.url
                    ) else mDns
                )
                .apply {
                    if (proxy.type() != Proxy.Type.DIRECT) socketFactory(
                        socketFactory = ToolProxySocketFactory(
                            mProxy = proxy
                        )
                    )
                }
                .build()
            val result = await(
                client = route,
                request = request,
                maxBytes = config.maxResponseBytes,
                remainingNanos = remaining,
                readUrl = readUrl
            )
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
                // 离开配置的源后，后续每一跳都由服务端指定，不能继承固定目标的许可。
                dynamicTarget = true
                Request.Builder().url(next).method(method = request.method, body = null)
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
        val origin =
            url.newBuilder().encodedPath("/").query(query = null).fragment(fragment = null).build()
        return runCatching { mProxySelector?.select(origin.toUri())?.firstOrNull() }.getOrNull()
            ?: Proxy.NO_PROXY
    }

    /**
     * 执行一次可取消的请求，在回调释放响应体后交还结果。
     * @param client 用于此次连接的客户端。
     * @param request 当前跳的请求。
     * @param maxBytes 本次允许读取的最大字节数。
     * @param remainingNanos 整条跳转链剩余的纳秒预算。
     * @param readUrl 是否使用网页读取的响应规则。
     * @return 重定向信息或已读取的正文。
     */
    private suspend fun await(
        client: OkHttpClient,
        request: Request,
        maxBytes: Int,
        remainingNanos: Long,
        readUrl: Boolean,
    ): HopResult = suspendCancellableCoroutine { continuation ->
        // 每次显式跳转重新建立发送约束，读取请求沿用原客户端策略。
        val call = if (request.method in ToolHttpMethod.writes) {
            val hop = request.body?.let { body ->
                request.newBuilder().method(request.method, OneShotRequestBody(body)).build()
            } ?: request
            // 无正文 DELETE 无法标记一次性请求体，在日志拦截器之前拒绝同一跳的重发。
            val sent = AtomicBoolean(false)
            val dispatch = continuation.context[HttpWriteDispatch]
            client.newBuilder().apply {
                networkInterceptors().add(0, Interceptor { chain ->
                    if (!sent.compareAndSet(false, true)) {
                        throw ToolHttpException(ToolErrorCode.HTTP_NETWORK_ERROR)
                    }
                    dispatch?.started?.set(true)
                    chain.proceed(chain.request())
                })
            }.build().newCall(hop)
        } else client.newCall(request)
        call.timeout().timeout(remainingNanos, TimeUnit.NANOSECONDS)
        continuation.invokeOnCancellation { call.cancel() }
        // 回调线程负责完整读取与关闭；异常不携带服务端文本或 URL。
        call.enqueue(object : Callback {
            /**
             * 仅向仍在等待的调用方报告传输失败。
             *
             * @param call 失败的请求。
             * @param e 网络层报告的异常。
             */
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isCancelled) return
                val error = when (e) {
                    is ToolHttpException -> e
                    is SocketTimeoutException -> ToolHttpException(ToolErrorCode.HTTP_TIMEOUT)
                    else -> ToolHttpException(ToolErrorCode.HTTP_NETWORK_ERROR)
                }
                continuation.resumeWithException(error)
            }

            /**
             * 在回调内消费响应并将解析结果交还挂起的请求。
             *
             * @param call 已完成的请求。
             * @param response 由回调负责关闭的响应。
             */
            override fun onResponse(call: Call, response: Response) {
                // 在回调内消费并关闭响应，取消后不再恢复调用者。
                val result = runCatching {
                    response.use {
                        consume(
                            response = it,
                            maxBytes = maxBytes,
                            readUrl = readUrl,
                            allowImage = continuation.context[ToolImageSession]?.enabled == true,
                        )
                    }
                }
                if (!continuation.isCancelled) result.fold(
                    onSuccess = { continuation.resume(it) },
                    onFailure = {
                        continuation.resumeWithException(
                            if (it is ToolHttpException) it else ToolHttpException(
                                code = ToolErrorCode.HTTP_INVALID_RESPONSE
                            )
                        )
                    },
                )
            }
        })
    }

    /** 限制 OkHttp 自动重发，显式同源跳转仍从原请求获取可复用的正文。 */
    private class OneShotRequestBody(private val mDelegate: RequestBody) : RequestBody() {
        /** 让自动重试直接返回本跳的真实响应。 */
        override fun isOneShot() = true

        /** 保留原始媒体类型。 */
        override fun contentType() = mDelegate.contentType()

        /** 保留原始长度，避免改变传输编码。 */
        override fun contentLength() = mDelegate.contentLength()

        /** 沿用底层双工约定。 */
        override fun isDuplex() = mDelegate.isDuplex()

        /** 仅在网络层实际发送时写入正文。 */
        override fun writeTo(sink: BufferedSink) = mDelegate.writeTo(sink)
    }

    /** 每次跳转均保留仅检查元数据的请求意图。 */
    private object MetadataRequest

    /**
     * 将单次 HTTP 响应转换为跳转信息或受大小限制的工具结果。
     * - 无正文的成功请求仍保留成功状态，避免重复执行写操作。
     * @param response 调用方负责关闭的响应。
     * @param maxBytes 响应体字节上限。
     * @param readUrl 是否按网页读取规则消费正文。
     * @param allowImage 是否允许将图片作为结果返回。
     * @return 当前跳的处理结果。
     */
    private fun consume(
        response: Response,
        maxBytes: Int,
        readUrl: Boolean,
        allowImage: Boolean
    ): HopResult {
        if (response.code in setOf(301, 302, 303, 307, 308)) {
            return HopResult.Redirect(
                location = response.header("Location")
                    ?: throw ToolHttpException(ToolErrorCode.HTTP_INVALID_REDIRECT),
                status = response.code
            )
        }

        // HEAD 和无正文成功状态仍可提供明确结果，避免把已成功的写入误报为未知。
        if (response.isSuccessful && !readUrl && (response.request.method == ToolHttpMethod.Head || response.code in setOf(
                204,
                205
            ))
        ) {
            return HopResult.Payload(
                value = ToolHttpPayload(
                    text = "{\"status\":${response.code}}",
                    contentType = "application/json",
                    status = response.code
                )
            )
        }
        val contentType =
            response.body?.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty().lowercase()
        // 字段转换只需要最终路径，避免将认证查询参数带入相对链接。
        val finalUrl = if (readUrl) response.request.url.toString() else
            response.request.url.newBuilder().query(null).fragment(null).build().toString()
        // 只对已启用视觉的动态读取下载图片，探测、错误页及其他二进制响应仍只读头。
        val textual = contentType in setOf(
            "text/plain",
            "text/markdown",
            "text/html",
            "application/xhtml+xml",
            "application/json"
        )
        val metadataOnly = response.request.tag(MetadataRequest::class.java) != null
        if (readUrl && (!response.isSuccessful || !textual || metadataOnly)) {
            val length = response.body?.contentLength()?.takeIf { it >= 0 }
            val image = allowImage && response.isSuccessful && contentType.startsWith("image/") &&
                !metadataOnly && (length == null || length <= maxBytes)
            return HopResult.Payload(
                value = ToolHttpPayload(
                    text = "",
                    contentType = contentType,
                    status = response.code,
                    finalUrl = finalUrl,
                    contentLength = length,
                    metadataOnly = true,
                    imageBytes = if (image) try {
                        readBody(response = response, maxBytes = maxBytes)
                    } catch (_: IOException) {
                        null
                    } else null
                )
            )
        }
        val bytes = readBody(response = response, maxBytes = maxBytes)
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
            value = ToolHttpPayload(
                text = String(bytes, charset),
                contentType = contentType,
                status = response.code,
                finalUrl = finalUrl
            )
        )
    }

    private fun readBody(response: Response, maxBytes: Int): ByteArray {
        val input = response.body?.byteStream()
            ?: throw ToolHttpException(ToolErrorCode.HTTP_INVALID_RESPONSE)
        // 显式处理 gzip/deflate，并在解压流上限流，不能信任 Content-Length。
        val decoded = when (response.header("Content-Encoding")?.lowercase()?.trim()) {
            null, "", "identity" -> input
            "gzip" -> GZIPInputStream(input)
            "deflate" -> InflaterInputStream(input)
            else -> throw ToolHttpException(ToolErrorCode.HTTP_UNSUPPORTED_ENCODING)
        }
        return decoded.use { readBounded(input = it, maxBytes = maxBytes) }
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
    pattern = """<meta\b[^>]{0,600}?\bcharset\s*=\s*["']?\s*([a-zA-Z0-9._-]+)""",
    option = RegexOption.IGNORE_CASE
)
