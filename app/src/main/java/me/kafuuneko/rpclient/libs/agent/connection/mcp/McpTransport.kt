package me.kafuuneko.rpclient.libs.agent.connection.mcp

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.StringReader
import java.net.InetAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.httplog.HttpLogInterceptor
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Dns
import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.BufferedSource
import okio.utf8Size

internal const val MCP_LIMIT = 1024 * 1024
internal const val MCP_CALL_RESULT_LIMIT = 8 * 1024 * 1024

/**
 * 远端返回的非 2xx HTTP 状态异常，仅保留状态码与可选 JSON-RPC 错误信封。
 *
 * @property status HTTP 状态码。
 * @property envelope 可选的 JSON-RPC 错误响应体。
 */
internal class McpHttpError(val status: Int, val envelope: JsonObject?) :
    IOException("MCP HTTP failure: $status")

/** 单次传输交换返回的匹配 JSON-RPC 消息及可选会话标识。 */
internal data class McpResponse(val message: JsonObject?, val session: String?)

/**
 * MCP 网络传输层，同时支持 Streamable HTTP 与旧版 2024-11-05 HTTP+SSE。
 * - 禁用重定向和自动重发，取消协程同时中止正在读取的响应体。
 * - 明文连接直连并校验实际目标，HTTPS 域名兼容系统代理。
 * - JSON-RPC 请求体采用 one-shot 写入，避免工具调用被底层 HTTP 栈重复发送。
 */
internal class McpTransport(
    private val mEndpoint: McpEndpoint,
    private val mProxySelector: ProxySelector? = ProxySelector.getDefault(),
    private val mLogs: HttpLogInterceptor? = null,
    private val mSseEndpointTimeoutMs: Long = SSE_ENDPOINT_TIMEOUT_MS,
) {
    private val mLocalHttpDns = object : Dns {
        /**
         * 在建立连接前对每个解析结果检查传输限制。
         *
         * @param hostname 目标服务域名。
         * @return 通过地址校验的解析结果。
         */
        override fun lookup(hostname: String): List<InetAddress> =
            Dns.SYSTEM.lookup(hostname).also { addresses ->
                addresses.forEach(mEndpoint::checkTransport)
            }
    }

    private class StreamPosition(maxResponseBytes: Int) {
        var lastId: String? = null
        var retryMillis: Long = 0L
        var remaining: Long = maxResponseBytes.toLong()
    }

    /**
     * 通过 Streamable HTTP 发送单条 JSON-RPC 消息并等待匹配响应。
     * - 通知类消息接受任意 2xx 响应状态。
     * - 握手版流中断且已记录事件游标时，仅通过 GET + Last-Event-ID 续读原响应流，绝不重发 POST。
     *
     * @param message 待发送的 JSON-RPC 消息对象。
     * @param headers 协议版本、会话 ID 或方法元数据请求头。
     * @param maxResponseBytes 允许读取的单次响应最大字节数（目录沿用 [MCP_LIMIT]，工具调用放宽至 [MCP_CALL_RESULT_LIMIT]）。
     * @param onRequest 收到服务端反向发起的 JSON-RPC 请求时的回调。
     * @return 解析后的响应消息与可选会话 ID。
     */
    suspend fun post(
        message: JsonObject,
        headers: Headers,
        maxResponseBytes: Int = MCP_LIMIT,
        onRequest: (JsonObject) -> Unit = {},
    ): McpResponse {
        val request = buildPostRequest(
            endpoint = mEndpoint,
            targetUrl = mEndpoint.url,
            message = message,
            headers = headers
        )
        val position = StreamPosition(maxResponseBytes)
        val client = buildClient(streaming = false)
        return try {
            exchange(
                client = client,
                request = request,
                message = message,
                position = position,
                maxResponseBytes = maxResponseBytes,
                onRequest = onRequest
            )
        } catch (error: IOException) {
            val cursor = position.lastId
            val canResume = error !is McpHttpError &&
                error !is McpException &&
                cursor != null &&
                headers["MCP-Protocol-Version"] in RESUMABLE_VERSIONS
            if (!canResume) throw mapTransportError(error)
            // 仅恢复已消费事件后的原响应流；GET 沿用认证与会话，绝不再次提交工具调用。
            delay(position.retryMillis)
            val resumeRequest = request.newBuilder()
                .get()
                .header("Accept", "text/event-stream")
                .header("Last-Event-ID", requireNotNull(cursor))
                .build()
            try {
                exchange(
                    client = client,
                    request = resumeRequest,
                    message = message,
                    position = position,
                    maxResponseBytes = maxResponseBytes,
                    onRequest = onRequest
                )
            } catch (resumeError: IOException) {
                throw mapTransportError(resumeError)
            }
        }
    }

    /**
     * 建立旧版 2024-11-05 HTTP+SSE 长连接，等待首个同源 endpoint 事件后返回会话句柄。
     *
     * @param onRequest 收到服务端反向发起的 JSON-RPC 请求时的回调。
     * @return 已就绪且可收发消息的 [LegacySseSession]。
     */
    suspend fun openSseSession(
        onRequest: suspend (JsonObject) -> Unit = {},
    ): LegacySseSession {
        // 旧版 SSE 先建立接收通道，再使用服务端下发的同源地址发送请求。
        val session = LegacySseSession(
            mEndpoint = mEndpoint,
            mStreamClient = buildClient(streaming = true),
            mPostClient = buildClient(streaming = false),
            mOnRequest = onRequest,
            mEndpointTimeoutMs = mSseEndpointTimeoutMs,
        )
        try {
            session.connect()
            return session
        } catch (error: Exception) {
            session.close()
            throw error
        }
    }

    /** 明文 HTTP 只允许直连本地地址，HTTPS 沿用系统代理设置。 */
    private fun buildClient(streaming: Boolean): OkHttpClient {
        val builder = if (streaming) mStreamBase.newBuilder() else mRequestBase.newBuilder()
        builder.proxy(selectProxy(mEndpoint.url))
        if (!mEndpoint.url.isHttps) builder.dns(mLocalHttpDns)
        mLogs?.install(builder)
        return builder.build()
    }

    /** 查询系统代理，仅向选择器暴露站点源信息而不传递路径或查询参数。 */
    private fun selectProxy(url: HttpUrl): Proxy {
        if (mEndpoint.isLiteralHost || isLocalHostname(url.host) || !url.isHttps) {
            return Proxy.NO_PROXY
        }
        val origin =
            url.newBuilder().encodedPath("/").query(query = null).fragment(fragment = null).build()
        return runCatching { mProxySelector?.select(origin.toUri())?.firstOrNull() }
            .getOrNull()
            ?: Proxy.NO_PROXY
    }

    /**
     * 执行可取消的 MCP 请求，直至读到对应响应或传输结束。
     * @param client 当前连接的客户端。
     * @param request 已构造的 HTTP 请求。
     * @param message 用于匹配响应的协议消息。
     * @param position 事件流的读取位置与剩余预算。
     * @param maxResponseBytes 响应字节上限。
     * @param onRequest 收到服务端请求时的处理函数。
     * @return 匹配的响应及会话信息。
     */
    private suspend fun exchange(
        client: OkHttpClient,
        request: Request,
        message: JsonObject,
        position: StreamPosition,
        maxResponseBytes: Int,
        onRequest: (JsonObject) -> Unit,
    ): McpResponse = suspendCancellableCoroutine { continuation ->
        // 取消句柄持续有效至读到匹配终态，避免响应体读取期间泄漏底层套接字。
        val call = client.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            /**
             * 仅向仍在等待的调用方报告传输失败。
             *
             * @param call 失败的请求。
             * @param e 网络层报告的异常。
             */
            override fun onFailure(call: Call, e: IOException) {
                if (!continuation.isCancelled) {
                    continuation.resumeWithException(e)
                }
            }

            /**
             * 处理服务端响应并协调取消与资源释放。
             *
             * @param call 对应的 MCP 请求。
             * @param response 服务端返回的传输响应。
             */
            override fun onResponse(call: Call, response: Response) {
                // 由回调负责消费并释放响应，协程取消时也不会遗留打开的连接。
                try {
                    val result = response.use {
                        read(
                            response = it,
                            request = message,
                            position = position,
                            maxResponseBytes = maxResponseBytes,
                            onRequest = onRequest
                        )
                    }
                    if (!continuation.isCancelled) {
                        continuation.resume(result)
                    }
                } catch (error: Exception) {
                    if (!continuation.isCancelled) {
                        continuation.resumeWithException(error)
                    }
                }
            }
        })
    }

    /**
     * 按响应类型读取 JSON 或事件流，并校验请求标识。
     * - 通知与客户端应答允许成功状态下没有响应体。
     * @param response 本次 HTTP 响应。
     * @param request 原始协议消息。
     * @param position 事件流的读取进度。
     * @param maxResponseBytes 响应字节上限。
     * @param onRequest 服务端请求的分派入口。
     * @return 响应消息及当前会话信息。
     */
    private fun read(
        response: Response,
        request: JsonObject,
        position: StreamPosition,
        maxResponseBytes: Int,
        onRequest: (JsonObject) -> Unit,
    ): McpResponse {
        val body = response.body
        val source = body?.source()
        if (!response.isSuccessful) {
            val errorEnvelope = source?.let {
                runCatching {
                    readJson(
                        source = it,
                        maxBytes = MCP_LIMIT
                    )
                }.getOrNull()
            }
            throw McpHttpError(status = response.code, envelope = errorEnvelope)
        }
        val session = response.header("Mcp-Session-Id")
        // 通知及客户端应答接受任意 2xx 成功状态，兼容返回 200/202/204 的不同服务端实现。
        if (!request.has("id") || !request.has("method")) {
            return McpResponse(message = null, session = session)
        }
        if (body == null || source == null) {
            throw McpException(McpErrorCode.ProtocolError)
        }
        val subtype = body.contentType()?.subtype?.lowercase().orEmpty()
        val message = when {
            isJsonSubtype(subtype) -> readJson(source = source, maxBytes = maxResponseBytes)
            subtype == "event-stream" -> readEvents(
                source = source,
                request = request,
                position = position,
                maxResponseBytes = maxResponseBytes,
                onRequest = onRequest,
            )

            else -> throw McpException(McpErrorCode.ProtocolError)
        }
        validateRpcResponseEnvelope(message, request["id"])
        return McpResponse(message = message, session = session)
    }

    /**
     * 旧版 2024-11-05 HTTP+SSE 长连接会话。
     * - 通过 GET 持续读取 SSE 帧并按 JSON-RPC ID 路由响应。
     * - 所有客户端请求通过 one-shot POST 发送至同源 endpoint 地址。
     */
    internal class LegacySseSession(
        private val mEndpoint: McpEndpoint,
        private val mStreamClient: OkHttpClient,
        private val mPostClient: OkHttpClient,
        private val mOnRequest: suspend (JsonObject) -> Unit,
        private val mEndpointTimeoutMs: Long = SSE_ENDPOINT_TIMEOUT_MS,
    ) : Closeable {
        private val mScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val mClosed = AtomicBoolean(false)
        private val mEndpointDeferred = CompletableDeferred<HttpUrl>()

        /** 事件流复用同一连接，每个等待方仍须遵守自己请求的响应预算。 */
        private class PendingResponse(val maxBytes: Int) {
            val result = CompletableDeferred<JsonObject>()
        }

        private val mPending = ConcurrentHashMap<String, PendingResponse>()
        private var mStreamCall: Call? = null

        /** 当前会话是否仍处于可收发状态。 */
        val isActive: Boolean
            get() = !mClosed.get() && mEndpointDeferred.isCompleted && !mEndpointDeferred.isCancelled

        /**
         * 建立 GET SSE 流并等待服务端下发首个同源 endpoint 事件。
         */
        suspend fun connect() {
            val request = Request.Builder()
                .url(mEndpoint.url)
                .headers(mEndpoint.headers)
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            val call = mStreamClient.newCall(request)
            mStreamCall = call

            // 在独立 IO 协程中读取长连接响应流，建连失败或流结束时统一关闭会话并唤醒等待方。
            mScope.launch {
                try {
                    val response = call.execute()
                    response.use { handleStreamResponse(it) }
                    failAll(IOException("MCP SSE stream ended"))
                } catch (error: Exception) {
                    failAll(error)
                } finally {
                    mClosed.set(true)
                }
            }

            try {
                // 等待首个同源 endpoint 事件超时转为结构化超时异常，避免被上层误判为外部取消。
                withTimeoutOrNull(mEndpointTimeoutMs) {
                    mEndpointDeferred.await()
                } ?: throw McpException(code = McpErrorCode.Timeout)
            } catch (error: CancellationException) {
                throw error
            } catch (error: McpHttpError) {
                throw error
            } catch (error: McpException) {
                throw error
            } catch (error: IOException) {
                throw mapTransportError(error)
            }
        }

        /**
         * 向服务端下发的同源 POST 地址发送 JSON-RPC 消息，并从 SSE 流等待匹配响应。
         *
         * @param message 待发送的 JSON-RPC 消息。
         * @param headers 可选的附加协议请求头。
         * @param maxResponseBytes 本次调用允许消费的最大响应字节数。
         * @return 匹配的 JSON-RPC 响应，通知消息返回空载荷。
         */
        suspend fun send(
            message: JsonObject,
            headers: Headers,
            maxResponseBytes: Int = MCP_LIMIT,
        ): McpResponse {
            if (mClosed.get()) {
                throw McpException(McpErrorCode.NetworkError)
            }
            val postUrl = mEndpointDeferred.await()
            val isRequest = message.has("id") && message.has("method")
            val idKey = if (isRequest) canonicalIdKey(message["id"]) else null
            val pending = if (idKey != null) PendingResponse(maxResponseBytes) else null
            if (idKey != null && pending != null) {
                mPending[idKey] = pending
                // 写入等待表后复核关闭标记，消除与断流清理之间的竞态窗口。
                if (mClosed.get()) {
                    mPending.remove(idKey)
                    throw McpException(McpErrorCode.NetworkError)
                }
            }

            try {
                // 先完成 POST 投递；若服务端直接同步返回 JSON 响应则立即消费，否则等待 SSE 分发。
                val request = buildPostRequest(
                    endpoint = mEndpoint,
                    targetUrl = postUrl,
                    message = message,
                    headers = headers
                )
                val directResponse = executePost(request, message, maxResponseBytes)
                if (!isRequest) {
                    return McpResponse(message = null, session = null)
                }
                if (directResponse != null) {
                    mPending.remove(idKey)
                    return McpResponse(message = directResponse, session = null)
                }
                val incoming = requireNotNull(pending).result.await()
                validateRpcResponseEnvelope(incoming, message["id"])
                return McpResponse(message = incoming, session = null)
            } catch (error: IOException) {
                throw mapTransportError(error)
            } finally {
                if (idKey != null) {
                    mPending.remove(idKey)
                }
            }
        }

        /** 主动断开 SSE 长连接并唤醒全部挂起请求。 */
        override fun close() {
            val wasOpen = mClosed.compareAndSet(false, true)
            mStreamCall?.cancel()
            if (wasOpen) {
                failAll(IOException("MCP SSE session closed"))
            }
            mScope.cancel()
        }

        /**
         * 消费旧版 SSE 长连接。
         * - 首个端点事件确定后续提交地址，消息事件按请求标识分派。
         * - 连接关闭前处理末尾未以空行结束的事件。
         * @param response 服务端建立的长连接响应。
         */
        private fun handleStreamResponse(response: Response) {
            val body = response.body
            val source = body?.source()
            if (!response.isSuccessful) {
                val envelope = source?.let {
                    runCatching {
                        readJson(
                            source = it,
                            maxBytes = MCP_LIMIT
                        )
                    }.getOrNull()
                }
                throw McpHttpError(status = response.code, envelope = envelope)
            }
            val subtype = body?.contentType()?.subtype?.lowercase().orEmpty()
            if (source == null || subtype != "event-stream") {
                throw McpException(McpErrorCode.ProtocolError)
            }
            // 按行持续解析 SSE 帧，首个 endpoint 事件确定 POST 目标，message 帧按 ID 派发。
            val data = StringBuilder()
            var dataBytes = 0L
            var hasData = false
            var event = ""
            var firstLine = true
            while (!mClosed.get()) {
                val rawLine =
                    readSseLine(source = source, limit = MCP_CALL_RESULT_LIMIT.toLong()) ?: break
                val line = if (firstLine) {
                    firstLine = false
                    rawLine.removePrefix("\uFEFF")
                } else {
                    rawLine
                }
                when {
                    line.startsWith(":") -> Unit
                    line.startsWith("event:") -> event = line.substringAfter(':').trim()
                    line == "data" || line.startsWith("data:") -> {
                        val chunk = line.substringAfter(':', "").removePrefix(" ")
                        // 空的 data 行也贡献一个换行，累计值只计算相邻片段间的分隔符。
                        dataBytes += chunk.utf8Size() + if (hasData) 1 else 0
                        if (dataBytes > MCP_CALL_RESULT_LIMIT) {
                            throw McpException(McpErrorCode.CatalogLimitExceeded)
                        }
                        if (hasData) data.append('\n')
                        data.append(chunk)
                        hasData = true
                    }

                    line.isEmpty() -> {
                        dispatchSseEvent(
                            event = event,
                            payload = data.toString(),
                            bytes = dataBytes
                        )
                        data.clear()
                        dataBytes = 0L
                        hasData = false
                        event = ""
                    }
                }
            }
            if (data.isNotEmpty()) {
                dispatchSseEvent(event = event, payload = data.toString(), bytes = dataBytes)
            }
        }

        /** 共享事件流中只让对应请求接收超限或协议错误，无法定位的消息不影响其他等待方。 */
        private fun dispatchSseEvent(event: String, payload: String, bytes: Long) {
            if (payload.isBlank()) return
            if (event == "endpoint") {
                // 解析相对或绝对 POST 地址并强制校验与初始 SSE 地址同源。
                val resolved = mEndpoint.url.resolve(payload.trim())
                    ?: throw McpException(McpErrorCode.ProtocolError)
                if (!mEndpoint.isSameOrigin(resolved)) {
                    throw McpException(McpErrorCode.ProtocolError)
                }
                mEndpointDeferred.complete(resolved)
                return
            }
            if (event !in setOf("", "message")) return
            val parsed = try {
                parseSseMessage(payload, MCP_CALL_RESULT_LIMIT)
            } catch (error: McpException) {
                val id = rejectedResponseId(payload) ?: return
                mPending.remove(id)?.result?.completeExceptionally(error)
                return
            }
            if (parsed.has("method") && parsed.has("id")) {
                mScope.launch { mOnRequest(parsed) }
            } else if (!parsed.has("method") && parsed.has("id")) {
                val idKey = canonicalIdKey(parsed["id"])
                val pending = mPending.remove(idKey) ?: return
                if (bytes > pending.maxBytes) {
                    pending.result.completeExceptionally(McpException(McpErrorCode.CatalogLimitExceeded))
                } else {
                    pending.result.complete(parsed)
                }
            }
        }

        /**
         * 严格解析拒绝超深结果后，仅扫描顶层标识来结束等待，绝不返回未校验的结果。
         * 通知、服务端请求、重复标识或不完整的 JSON 均不能归属到客户端请求。
         */
        private fun rejectedResponseId(payload: String): String? = runCatching {
            JsonReader(StringReader(payload)).use { reader ->
                reader.strictness = Strictness.STRICT
                reader.beginObject()
                var id: String? = null
                while (reader.hasNext()) {
                    // 跳过载荷，不为超深或过宽的结果再次构建 JSON 树。
                    when (reader.nextName()) {
                        "method" -> return null
                        "id" -> {
                            if (id != null) return null
                            id = when (reader.peek()) {
                                JsonToken.NUMBER -> reader.nextString()
                                JsonToken.STRING -> canonicalIdKey(JsonPrimitive(reader.nextString()))
                                else -> return null
                            }
                        }

                        else -> reader.skipValue()
                    }
                }
                reader.endObject()
                id.takeIf { reader.peek() == JsonToken.END_DOCUMENT }
            }
        }.getOrNull()

        /**
         * 向协商出的 SSE 端点提交消息，取消时同步终止底层调用。
         * @param request 本次提交的 HTTP 请求。
         * @param message 原始协议消息，用于校验直接返回的结果。
         * @param maxResponseBytes 直接响应的读取上限。
         * @return 服务直接返回的协议结果，需等待事件流时为空。
         */
        private suspend fun executePost(
            request: Request,
            message: JsonObject,
            maxResponseBytes: Int,
        ): JsonObject? = suspendCancellableCoroutine { continuation ->
            // 将协程取消传给底层请求，避免页面停止后继续占用网络连接。
            val call = mPostClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                /**
                 * 仅向仍在等待的调用方报告传输失败。
                 *
                 * @param call 失败的请求。
                 * @param e 网络层报告的异常。
                 */
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isCancelled) {
                        continuation.resumeWithException(e)
                    }
                }

                /**
                 * 在回调内处理旧版流式传输的响应，避免取消时泄漏连接。
                 *
                 * @param call 当前传输请求。
                 * @param response 服务端返回的响应。
                 */
                override fun onResponse(call: Call, response: Response) {
                    // 响应体的所有权留在回调内，取消与正常完成竞争时也要及时关闭。
                    try {
                        val result = response.use { res ->
                            val body = res.body
                            val source = body?.source()
                            if (!res.isSuccessful) {
                                val envelope = source?.let {
                                    runCatching {
                                        readJson(
                                            source = it,
                                            maxBytes = MCP_LIMIT
                                        )
                                    }.getOrNull()
                                }
                                throw McpHttpError(status = res.code, envelope = envelope)
                            }
                            val subtype = body?.contentType()?.subtype?.lowercase().orEmpty()
                            if (message.has("id") && source != null && isJsonSubtype(subtype)) {
                                val direct =
                                    runCatching {
                                        readJson(
                                            source = source,
                                            maxBytes = maxResponseBytes
                                        )
                                    }.getOrNull()
                                if (direct != null && direct.has("jsonrpc") && direct["id"] == message["id"]) {
                                    return@use direct
                                }
                            }
                            null
                        }
                        if (!continuation.isCancelled) {
                            continuation.resume(result)
                        }
                    } catch (error: Exception) {
                        if (!continuation.isCancelled) {
                            continuation.resumeWithException(error)
                        }
                    }
                }
            })
        }

        private fun failAll(error: Throwable) {
            // 断流或异常终止时先标记关闭，阻止上层复用已失效会话或挂起新请求。
            mClosed.set(true)
            if (!mEndpointDeferred.isCompleted) {
                mEndpointDeferred.completeExceptionally(error)
            }
            mPending.keys.toList().forEach { key ->
                mPending.remove(key)?.result?.completeExceptionally(error)
            }
        }
    }

    companion object {
        private const val SSE_ENDPOINT_TIMEOUT_MS = 15_000L
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val RESUMABLE_VERSIONS = setOf("2025-06-18", "2025-11-25", "2025-03-26")

        // 不启用 OkHttp 隐式 10s readTimeout，交由调用方协程超时（刷新 30s / 策略 toolTimeoutMillis）统一取消。
        private val mRequestBase = OkHttpClient.Builder()
            .followRedirects(followRedirects = false)
            .followSslRedirects(followProtocolRedirects = false)
            .retryOnConnectionFailure(retryOnConnectionFailure = false)
            .connectTimeout(timeout = 15, unit = TimeUnit.SECONDS)
            .writeTimeout(timeout = 30, unit = TimeUnit.SECONDS)
            .readTimeout(timeout = 0, unit = TimeUnit.MILLISECONDS)
            .callTimeout(timeout = 0, unit = TimeUnit.MILLISECONDS)
            .build()

        private val mStreamBase = OkHttpClient.Builder()
            .followRedirects(followRedirects = false)
            .followSslRedirects(followProtocolRedirects = false)
            .retryOnConnectionFailure(retryOnConnectionFailure = false)
            .connectTimeout(timeout = 15, unit = TimeUnit.SECONDS)
            .readTimeout(timeout = 0, unit = TimeUnit.MILLISECONDS)
            .build()

        /**
         * 使用当前会话冻结的配置构造 SSE 消息提交请求。
         * @param endpoint 创建本轮连接时的端点配置。
         * @param targetUrl 服务协商出的提交地址。
         * @param message 要提交的协议消息。
         * @param headers 此次调用附带的请求头。
         * @return 可交给传输层执行的请求。
         */
        private fun buildPostRequest(
            endpoint: McpEndpoint,
            targetUrl: HttpUrl,
            message: JsonObject,
            headers: Headers,
        ): Request {
            // 请求体与当前会话绑定，发送过程中不能重新读取已变更的配置。
            val bytes = message.toString().toByteArray(Charsets.UTF_8)
            val body = object : RequestBody() {
                /**
                 * 声明协议消息使用的媒体类型。
                 *
                 * @return 请求的 JSON 媒体类型。
                 */
                override fun contentType() = JSON_MEDIA_TYPE

                /**
                 * 按编码后的内容计算传输长度。
                 *
                 * @return 请求体的实际字节数。
                 */
                override fun contentLength() = bytes.size.toLong()

                /**
                 * 禁止网络层自动重放带副作用的调用。
                 *
                 * @return 请求体是否只允许派发一次。
                 */
                override fun isOneShot() = true

                /**
                 * 原样写出已经编码的协议消息。
                 *
                 * @param sink 当前请求的输出缓冲区。
                 */
                override fun writeTo(sink: BufferedSink) {
                    sink.write(bytes)
                }
            }
            val builder = Request.Builder()
                .url(targetUrl)
                .headers(endpoint.headers)
                .header("Accept", "application/json, text/event-stream")
                .post(body)
            headers.forEach { (name, value) -> builder.header(name, value) }
            return builder.build()
        }

        private fun readJson(source: BufferedSource, maxBytes: Int): JsonObject {
            if (source.request(maxBytes + 1L)) {
                throw McpException(McpErrorCode.CatalogLimitExceeded)
            }
            val parsed = runCatching {
                AgentJson.parse(raw = source.readUtf8(), maxBytes = maxBytes, maxDepth = 48)
            }.getOrElse { error ->
                throw McpException(code = McpErrorCode.ProtocolError, cause = error)
            }
            if (!parsed.isJsonObject) {
                throw McpException(McpErrorCode.ProtocolError)
            }
            return parsed.asJsonObject
        }

        /**
         * 按事件边界累计数据，直到读到与请求对应的终态。
         * - 心跳不参与拼接，流关闭时也检查尚未派发的最后一帧。
         * @param source 事件流输入。
         * @param request 待匹配的请求。
         * @param position 跨事件维护的读取位置和剩余预算。
         * @param maxResponseBytes 响应字节上限。
         * @param onRequest 服务端请求的处理入口。
         * @return 与当前调用匹配的响应对象。
         */
        private fun readEvents(
            source: BufferedSource,
            request: JsonObject,
            position: StreamPosition,
            maxResponseBytes: Int,
            onRequest: (JsonObject) -> Unit,
        ): JsonObject {
            var pendingId = position.lastId
            val data = StringBuilder()
            var event = ""
            var firstLine = true

            // 逐行消费响应流，兼容 BOM、心跳注释、服务端 ping 与流末尾缺省空行。
            while (position.remaining > 0) {
                val rawLine = readSseLine(source = source, limit = position.remaining) ?: break
                val line = if (firstLine) {
                    firstLine = false
                    rawLine.removePrefix("\uFEFF")
                } else {
                    rawLine
                }
                position.remaining -= line.toByteArray(Charsets.UTF_8).size + 1
                when {
                    line.startsWith(":") -> Unit
                    line.startsWith("id:") -> pendingId = line.substringAfter(':')
                        .removePrefix(" ")
                        .takeIf { id -> id.length in 1..512 && id.all { ch -> ch in ' '..'~' } }

                    line.startsWith("retry:") -> line.substringAfter(':')
                        .trim()
                        .toLongOrNull()
                        ?.let { millis -> position.retryMillis = millis.coerceIn(0, 30_000) }

                    line.startsWith("event:") -> event = line.substringAfter(':').trim()
                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.substringAfter(':').removePrefix(" "))
                    }

                    line.isEmpty() -> {
                        val matched = consumeSseFrame(
                            event = event,
                            payload = data.toString(),
                            request = request,
                            maxBytes = maxResponseBytes,
                            onRequest = onRequest,
                        )
                        position.lastId = pendingId
                        data.clear()
                        event = ""
                        if (matched != null) return matched
                    }
                }
            }
            // 流正常结束前若仍有未刷出的完整事件载荷，补充消费一次。
            if (data.isNotBlank()) {
                val matched = consumeSseFrame(
                    event = event,
                    payload = data.toString(),
                    request = request,
                    maxBytes = maxResponseBytes,
                    onRequest = onRequest,
                )
                if (matched != null) return matched
            }
            if (position.remaining <= 0) {
                throw McpException(McpErrorCode.CatalogLimitExceeded)
            }
            throw EOFException("MCP event stream ended before response")
        }

        private fun consumeSseFrame(
            event: String,
            payload: String,
            request: JsonObject,
            maxBytes: Int,
            onRequest: (JsonObject) -> Unit,
        ): JsonObject? {
            // 先按协议安全解析完整事件帧，将非法 JSON 或非对象载荷统一映射为协议错误。
            if (payload.isBlank() || event !in setOf("", "message")) return null
            val value = parseSseMessage(payload, maxBytes)
            if (value.has("method") && value.has("id")) {
                onRequest(value)
                return null
            }
            if (!value.has("method") && value["id"] == request["id"]) {
                return value
            }
            return null
        }

        private fun readSseLine(source: BufferedSource, limit: Long): String? {
            if (source.exhausted()) return null
            return try {
                source.readUtf8LineStrict(limit)
            } catch (_: EOFException) {
                val remaining = source.buffer.size
                // Okio 单行超限同样抛出 EOFException，仅当流真正结束且未超限时返回末尾残余行。
                if (remaining > limit || source.request(remaining + 1L)) {
                    throw McpException(McpErrorCode.CatalogLimitExceeded)
                }
                if (remaining > 0L) source.readUtf8(remaining) else null
            }
        }

        private fun validateRpcResponseEnvelope(message: JsonObject, requestId: JsonElement?) {
            val validEnvelope = message.stringOrNull("jsonrpc") == "2.0" &&
                message["id"] == requestId &&
                !message.has("method") &&
                (message.has("result") xor message.has("error"))
            if (!validEnvelope) {
                throw McpException(McpErrorCode.ProtocolError)
            }
        }

        private fun isJsonSubtype(subtype: String): Boolean =
            subtype == "json" || subtype == "json-rpc" || subtype.endsWith("+json")

        private fun isLocalHostname(host: String): Boolean {
            val lower = host.lowercase()
            return lower == "localhost" || lower.endsWith(".localhost") || lower.endsWith(".local")
        }

        private fun canonicalIdKey(id: JsonElement?): String =
            if (id == null) "" else AgentJson.canonical(id)

        private fun parseSseMessage(payload: String, maxBytes: Int): JsonObject = try {
            AgentJson.parse(raw = payload, maxBytes = maxBytes, maxDepth = 48).asJsonObject
        } catch (error: Exception) {
            throw McpException(code = McpErrorCode.ProtocolError, cause = error)
        }

        private fun mapTransportError(error: IOException): IOException = when (error) {
            is McpHttpError -> error
            is McpException -> error
            is SocketTimeoutException -> McpException(code = McpErrorCode.Timeout, cause = error)
            else -> error
        }
    }
}
