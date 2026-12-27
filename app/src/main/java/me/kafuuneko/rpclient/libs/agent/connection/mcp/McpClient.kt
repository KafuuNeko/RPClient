package me.kafuuneko.rpclient.libs.agent.connection.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.httplog.HttpLogInterceptor
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.Headers

internal const val MODERN_MCP = "2026-07-28"
internal const val LEGACY_SSE_MCP = "2024-11-05"

private val HANDSHAKE_VERSIONS = listOf("2025-11-25", "2025-06-18", "2025-03-26", "2024-11-05")
private val VERSION_DATE_REGEX = Regex("\\d{4}-\\d{2}-\\d{2}")

/**
 * MCP 服务端返回的 JSON-RPC 业务错误。
 *
 * @property code JSON-RPC 错误码。
 * @property data 可选的结构化错误附加数据。
 */
internal class McpRpcError(val code: Int, val data: JsonObject?) :
    IOException("MCP RPC failure: $code")

/**
 * 单个 MCP 连接修订独享的协议客户端。
 * - Streamable HTTP 模式优先探测 2026-07-28，并在兼容错误上自动降级至握手版 initialize。
 * - 旧版 SSE 模式按 2024-11-05 规范建立 GET 事件流并向同源 endpoint 发送 POST 请求。
 * - 提取服务元信息、指令、能力以及工具/提示词/资源目录；工具调用绝不因失败重发。
 */
internal class McpClient(
    private val mEndpoint: McpEndpoint,
    logs: HttpLogInterceptor? = null,
) : Closeable {
    private val mTransport = McpTransport(mEndpoint, mLogs = logs)
    private val mIdentity = jsonObject("name" to "RPClient", "version" to "1.0")
    private var mSession: String? = null
    private var mSseSession: McpTransport.LegacySseSession? = null

    /** 当前协商完成的 MCP 协议版本。 */
    var version: String = MODERN_MCP
        private set

    /** 握手或发现阶段获取的服务名称、版本、指令与能力声明。 */
    var handshakeInfo: McpHandshakeInfo = McpHandshakeInfo(protocolVersion = MODERN_MCP)
        private set

    /** 当前客户端底层传输是否仍可用（旧版 SSE 断开后返回 false 以便重建）。 */
    val isAlive: Boolean
        get() = mEndpoint.transport != McpTransportType.LegacySse || mSseSession?.isActive == true

    /**
     * 按连接配置的传输方式完成协议探测或握手初始化。
     * - [McpTransportType.LegacySse] 建立 SSE 长连接后发送 2024-11-05 initialize。
     * - [McpTransportType.StreamableHttp] 先探测 server/discover，再按需降级至握手版 initialize。
     */
    suspend fun connect() {
        if (mEndpoint.transport == McpTransportType.LegacySse) {
            connectLegacySse()
            return
        }
        connectStreamableHttp()
    }

    /**
     * 完整分页枚举远端工具目录，受页数、工具数和总字节数上限保护。
     *
     * @return 包含协议版本、过期时间、可用定义与因回显凭据而跳过的工具数的目录快照。
     */
    suspend fun listTools(): JsonObject {
        val tools = JsonArray()
        val seenNames = mutableSetOf<String>()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        var budget = MCP_LIMIT
        var expires = Long.MAX_VALUE

        // 逐页拉取 tools/list，校验游标唯一性与工具名唯一性，防止恶意服务无限分页。
        repeat(MAX_TOOL_PAGES) {
            val params = JsonObject().apply { cursor?.let { addProperty("cursor", it) } }
            val page = rpc("tools/list", params)
            budget -= page.toString().toByteArray(Charsets.UTF_8).size
            if (budget < 0) throw McpException(McpErrorCode.CatalogLimitExceeded)

            val ttl = if (version == MODERN_MCP) {
                page.longOrNull("ttlMs") ?: 0L
            } else {
                DEFAULT_HANDSHAKE_TTL_MS
            }
            expires = minOf(expires, System.currentTimeMillis() + ttl.coerceIn(0, MAX_TTL_MS))

            val pageTools = page.arrayOrNull("tools") ?: JsonArray()
            for (itemElement in pageTools) {
                if (!itemElement.isJsonObject) throw McpException(McpErrorCode.ProtocolError)
                val item = itemElement.asJsonObject
                val name = item.stringOrNull("name")
                    ?: throw McpException(McpErrorCode.ProtocolError)
                if (seenNames.size >= MAX_TOOL_COUNT || !seenNames.add(name)) {
                    throw McpException(McpErrorCode.CatalogLimitExceeded)
                }
                // 缓存仅保留构建契约与详情展示所需字段，不保存服务端私有调试信息。
                val definition = JsonObject().apply {
                    TOOL_CATALOG_FIELDS.forEach { field ->
                        item[field]?.takeUnless { it.isJsonNull }?.let { add(field, it) }
                    }
                }
                // 回显凭据的契约无法保留原有语义，只计入跳过数，避免占位名成为可调用工具。
                if (mEndpoint.redact(definition, mSession) == definition) tools.add(definition)
            }

            val nextCursor = page.stringOrNull("nextCursor")?.takeIf(String::isNotEmpty)
                ?: return jsonObject(
                    "version" to version,
                    "expires" to expires,
                    "tools" to tools,
                    "skippedTools" to seenNames.size - tools.size(),
                )
            if (!seenCursors.add(nextCursor)) {
                throw McpException(McpErrorCode.CatalogLimitExceeded)
            }
            cursor = nextCursor
        }
        throw McpException(McpErrorCode.CatalogLimitExceeded)
    }

    /**
     * 拉取完整服务端目录快照，包含服务元信息、指令、能力、工具、提示词与资源。
     * - 若服务端未声明 tools 能力，tools/list 返回 Method Not Found 时降级为空列表。
     * - 对话前后台预热可通过 [includeAuxiliary] = false 跳过 prompts/list 与 resources/list 以降低延迟。
     *
     * @param includeAuxiliary 是否同时拉取 prompts/list 与 resources/list 辅助目录。
     * @return 可直接写入本机快照文件的完整目录 JSON 对象。
     */
    suspend fun fetchCatalog(includeAuxiliary: Boolean = true): JsonObject {
        val toolsSnapshot = if (handshakeInfo.capabilities.tools) {
            listTools()
        } else {
            try {
                listTools()
            } catch (error: McpRpcError) {
                if (error.code == -32601) {
                    jsonObject(
                        "version" to version,
                        "expires" to (System.currentTimeMillis() + DEFAULT_HANDSHAKE_TTL_MS),
                        "tools" to JsonArray(),
                    )
                } else {
                    throw error
                }
            }
        }
        val prompts = if (includeAuxiliary && handshakeInfo.capabilities.prompts) {
            optionalCatalog { listPrompts() }
        } else {
            JsonArray()
        }
        val resources = if (includeAuxiliary && handshakeInfo.capabilities.resources) {
            optionalCatalog { listResources() }
        } else {
            JsonArray()
        }

        // 对指令、提示词与资源摘要执行脱敏后再与工具目录合并落盘。
        val sanitizedInstructions = handshakeInfo.instructions?.let { raw ->
            mEndpoint.redact(jsonObject("text" to raw), mSession).asJsonObject.stringOrNull("text")
        }
        val sanitizedPrompts = mEndpoint.redact(prompts, mSession).asJsonArray
        val sanitizedResources = mEndpoint.redact(resources, mSession).asJsonArray

        return toolsSnapshot.deepCopy().apply {
            addProperty("updatedAt", System.currentTimeMillis())
            handshakeInfo.serverName?.let { addProperty("serverName", it) }
            handshakeInfo.serverVersion?.let { addProperty("serverVersion", it) }
            sanitizedInstructions?.let { addProperty("instructions", it) }
            add(
                "capabilities",
                jsonObject(
                    "tools" to handshakeInfo.capabilities.tools,
                    "prompts" to handshakeInfo.capabilities.prompts,
                    "resources" to handshakeInfo.capabilities.resources,
                    "logging" to handshakeInfo.capabilities.logging,
                ),
            )
            add("prompts", sanitizedPrompts)
            add("resources", sanitizedResources)
        }
    }

    /**
     * 使用用户核准的服务端原名和参数映射派发单次工具调用。
     *
     * @param tool 经用户授权的本地工具契约。
     * @param arguments 已校验的工具调用参数。
     * @return 远端返回的匹配 JSON-RPC result 对象。
     */
    suspend fun call(tool: McpToolContract, arguments: JsonObject): JsonObject {
        val mirroredHeaders =
            if (version == MODERN_MCP) tool.headerValues(arguments) else emptyMap()
        return rpc(
            method = "tools/call",
            params = jsonObject("name" to tool.name, "arguments" to arguments),
            mirrors = mirroredHeaders,
            maxResponseBytes = MCP_CALL_RESULT_LIMIT,
        )
    }

    /**
     * 在结果通过契约校验后清洗文本与结构化内容中的凭据回显。
     *
     * @param tool 本次调用的工具契约。
     * @param terminal 已收到的匹配终态 result 对象。
     * @return 供 Agent 工具执行器使用的受限结果。
     */
    suspend fun result(tool: McpToolContract, terminal: JsonObject): ToolResult =
        tool.result(message = terminal) { element -> mEndpoint.redact(element, mSession) }

    /** 释放旧版 SSE 长连接句柄。 */
    override fun close() {
        mSseSession?.close()
        mSseSession = null
    }

    /**
     * 为流式 HTTP 连接协商 MCP 版本。
     * - 优先使用无状态发现，仅在服务明确不兼容时切换到初始化握手。
     * - 握手不复用旧会话，避免新连接继承过期状态。
     */
    private suspend fun connectStreamableHttp() {
        var preferred = HANDSHAKE_VERSIONS.first()
        // 优先尝试 2026-07-28 无状态发现接口，不兼容时回退至标准 initialize 握手。
        val discovery = try {
            rpc("server/discover", JsonObject())
        } catch (error: McpHttpError) {
            if (error.status !in DISCOVER_FALLBACK_HTTP_STATUS) throw error
            val rpcCode = error.envelope?.objectOrNull("error")?.intOrNull("code")
            if (rpcCode != null && rpcCode in -32023..-32020 && rpcCode != -32022) {
                throw error
            }
            if (rpcCode == -32022) {
                preferred = pickSupportedHandshakeVersion(
                    error.envelope.objectOrNull("error")?.objectOrNull("data")
                ) ?: throw error
            }
            null
        } catch (error: McpRpcError) {
            when (error.code) {
                -32022 -> preferred = pickSupportedHandshakeVersion(error.data) ?: throw error
                in DISCOVER_FALLBACK_RPC_CODES -> Unit
                else -> throw error
            }
            null
        }

        if (discovery != null) {
            val supported = discovery.arrayOrNull("supportedVersions")
                ?.mapNotNull { element ->
                    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                        element.asString
                    } else {
                        null
                    }
                }
                .orEmpty()
            if (MODERN_MCP in supported) {
                handshakeInfo = extractHandshakeInfo(
                    result = discovery,
                    negotiatedVersion = MODERN_MCP,
                )
                return
            }
            preferred = HANDSHAKE_VERSIONS.firstOrNull { candidate -> candidate in supported }
                ?: preferred
        }

        // 握手阶段不携带现代元数据或旧会话 ID。
        performInitializeHandshake(preferred)
    }

    private suspend fun connectLegacySse() {
        version = LEGACY_SSE_MCP
        val session = mTransport.openSseSession { incoming ->
            replyToLegacySseServerRequest(incoming)
        }
        mSseSession = session
        performInitializeHandshake(LEGACY_SSE_MCP)
    }

    private suspend fun performInitializeHandshake(preferred: String) {
        version = preferred
        val negotiated = rpc(
            method = "initialize",
            params = jsonObject(
                "protocolVersion" to preferred,
                "clientInfo" to mIdentity,
                "capabilities" to JsonObject(),
            ),
        )
        val serverVersion = negotiated.stringOrNull("protocolVersion")
            ?.takeIf { candidate ->
                candidate in HANDSHAKE_VERSIONS ||
                    candidate == MODERN_MCP ||
                    candidate.matches(VERSION_DATE_REGEX)
            }
            ?: throw McpException(McpErrorCode.ProtocolError)
        version = serverVersion
        handshakeInfo = extractHandshakeInfo(
            result = negotiated,
            negotiatedVersion = serverVersion,
        )
        // 发送 initialized 通知完成握手，旧版 SSE 沿用已建立的同源 POST 地址。
        sendNotification(
            jsonObject("jsonrpc" to "2.0", "method" to "notifications/initialized"),
            headers("notifications/initialized"),
        )
    }

    /** 辅助目录不可用时仍允许刷新工具，取消和超时必须交还上层处理。 */
    private suspend fun optionalCatalog(fetch: suspend () -> JsonArray): JsonArray = try {
        fetch()
    } catch (error: CancellationException) {
        throw error
    } catch (_: IOException) {
        JsonArray()
    }

    private suspend fun listPrompts(): JsonArray {
        // 按服务端游标收集提示词声明，目录同步不执行提示词。
        val prompts = JsonArray()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        repeat(MAX_AUXILIARY_PAGES) {
            val params = JsonObject().apply { cursor?.let { addProperty("cursor", it) } }
            val page = rpc("prompts/list", params)
            val entries = page.arrayOrNull("prompts") ?: JsonArray()
            for (element in entries) {
                if (!element.isJsonObject || prompts.size() >= MAX_TOOL_COUNT) continue
                val obj = element.asJsonObject
                val name = obj.stringOrNull("name") ?: continue
                prompts.add(
                    JsonObject().apply {
                        addProperty("name", name)
                        obj.stringOrNull("title")?.let { addProperty("title", it) }
                        obj.stringOrNull("description")?.let { addProperty("description", it) }
                        obj.arrayOrNull("arguments")?.let { add("arguments", it) }
                    }
                )
            }
            val next = page.stringOrNull("nextCursor")?.takeIf(String::isNotEmpty) ?: return prompts
            if (!seenCursors.add(next)) return prompts
            cursor = next
        }
        return prompts
    }

    private suspend fun listResources(): JsonArray {
        // 只遍历资源目录，连接测试不读取资源正文。
        val resources = JsonArray()
        val seenCursors = mutableSetOf<String>()
        var cursor: String? = null
        repeat(MAX_AUXILIARY_PAGES) {
            val params = JsonObject().apply { cursor?.let { addProperty("cursor", it) } }
            val page = rpc("resources/list", params)
            val entries = page.arrayOrNull("resources") ?: JsonArray()
            for (element in entries) {
                if (!element.isJsonObject || resources.size() >= MAX_TOOL_COUNT) continue
                val obj = element.asJsonObject
                val uri = obj.stringOrNull("uri") ?: continue
                val name = obj.stringOrNull("name") ?: uri
                resources.add(
                    JsonObject().apply {
                        addProperty("uri", uri)
                        addProperty("name", name)
                        obj.stringOrNull("title")?.let { addProperty("title", it) }
                        obj.stringOrNull("description")?.let { addProperty("description", it) }
                        obj.stringOrNull("mimeType")?.let { addProperty("mimeType", it) }
                    }
                )
            }
            val next =
                page.stringOrNull("nextCursor")?.takeIf(String::isNotEmpty) ?: return resources
            if (!seenCursors.add(next)) return resources
            cursor = next
        }
        return resources
    }

    private fun extractHandshakeInfo(
        result: JsonObject,
        negotiatedVersion: String,
    ): McpHandshakeInfo {
        // 从协商结果提取可展示的服务信息，缺省能力不能推断为已支持。
        val metaServerInfo = result.objectOrNull("_meta")
            ?.objectOrNull("io.modelcontextprotocol/serverInfo")
        val serverInfo = result.objectOrNull("serverInfo") ?: metaServerInfo
        val caps = result.objectOrNull("capabilities")
        return McpHandshakeInfo(
            protocolVersion = negotiatedVersion,
            serverName = serverInfo?.stringOrNull("name")?.takeIf(String::isNotBlank),
            serverVersion = serverInfo?.stringOrNull("version")?.takeIf(String::isNotBlank),
            instructions = result.stringOrNull("instructions")?.takeIf(String::isNotBlank),
            capabilities = McpCapabilities(
                tools = caps?.get("tools")
                    ?.let { it.isJsonObject || (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean) } == true,
                prompts = caps?.get("prompts")
                    ?.let { it.isJsonObject || (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean) } == true,
                resources = caps?.get("resources")
                    ?.let { it.isJsonObject || (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean) } == true,
                logging = caps?.get("logging")
                    ?.let { it.isJsonObject || (it.isJsonPrimitive && it.asJsonPrimitive.isBoolean && it.asBoolean) } == true,
            ),
        )
    }

    private fun pickSupportedHandshakeVersion(data: JsonObject?): String? {
        val supported = data?.arrayOrNull("supported")
            ?.mapNotNull { element ->
                if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                    element.asString
                } else {
                    null
                }
            }
            .orEmpty()
        return HANDSHAKE_VERSIONS.firstOrNull { candidate -> candidate in supported }
    }

    private fun headers(method: String): Headers = Headers.Builder().apply {
        if (mEndpoint.transport == McpTransportType.LegacySse) return@apply
        if (method != "initialize" && method.isNotEmpty()) {
            add("MCP-Protocol-Version", version)
        }
        if (version == MODERN_MCP) {
            if (method.isNotEmpty()) add("Mcp-Method", method)
        } else {
            mSession?.let { add("Mcp-Session-Id", it) }
        }
    }.build()

    private suspend fun sendNotification(message: JsonObject, headers: Headers) {
        val sse = mSseSession
        if (sse != null) {
            sse.send(message, headers)
        } else {
            mTransport.post(message, headers)
        }
    }

    /**
     * 按已协商的传输方式发送调用，校验响应并更新会话。
     * - 等待结果时允许处理协议支持的服务端请求。
     * @param method 请求方法。
     * @param params 本次调用参数。
     * @param mirrors 需要同步写入 HTTP 请求头的元数据。
     * @param maxResponseBytes 允许读取的响应字节上限。
     * @return 与请求匹配的结果对象。
     */
    private suspend fun rpc(
        method: String,
        params: JsonObject,
        mirrors: Map<String, String> = emptyMap(),
        maxResponseBytes: Int = MCP_LIMIT,
    ): JsonObject = coroutineScope {
        val id = UUID.randomUUID().toString()
        val requestHeaders = headers(method).newBuilder()
        // 现代 Streamable HTTP 请求同时携带 _meta 与标准化头部镜像。
        if (mEndpoint.transport == McpTransportType.StreamableHttp && version == MODERN_MCP) {
            params.add(
                "_meta",
                jsonObject(
                    "io.modelcontextprotocol/protocolVersion" to version,
                    "io.modelcontextprotocol/clientInfo" to mIdentity,
                    "io.modelcontextprotocol/clientCapabilities" to JsonObject(),
                ),
            )
            params.stringOrNull("name")?.let { name ->
                requestHeaders.add("Mcp-Name", mcpHeaderValue(name))
            }
            mirrors.forEach { (key, value) -> requestHeaders.add("Mcp-Param-$key", value) }
        }

        val request = jsonObject(
            "jsonrpc" to "2.0",
            "id" to id,
            "method" to method,
            "params" to params,
        )
        val builtHeaders = requestHeaders.build()
        val response = try {
            val sse = mSseSession
            if (sse != null) {
                sse.send(request, builtHeaders, maxResponseBytes)
            } else {
                mTransport.post(request, builtHeaders, maxResponseBytes) { incoming ->
                    // 握手版允许服务在请求流中发起 ping；未声明的能力明确返回方法缺失。
                    if (version == MODERN_MCP || incoming.stringOrNull("jsonrpc") != "2.0") {
                        throw McpException(McpErrorCode.ProtocolError)
                    }
                    launch { replyToServerRequest(incoming) }
                }
            }
        } catch (cancelled: CancellationException) {
            sendCancellationBestEffort(method, id)
            throw cancelled
        } catch (error: McpHttpError) {
            val envelope = error.envelope
            val matchingRpcError = envelope != null &&
                envelope["id"] == request["id"] &&
                envelope.stringOrNull("jsonrpc") == "2.0" &&
                !envelope.has("result")
            if (matchingRpcError) {
                parseRpcError(envelope)?.let { throw it }
            }
            throw error
        }

        val envelope = response.message ?: throw McpException(McpErrorCode.ProtocolError)
        parseRpcError(envelope)?.let { throw it }
        if (method == "initialize") {
            mSession = response.session
        }
        envelope.objectOrNull("result") ?: throw McpException(McpErrorCode.ProtocolError)
    }

    private suspend fun replyToLegacySseServerRequest(incoming: JsonObject) {
        if (incoming.stringOrNull("jsonrpc") != "2.0") return
        val answer = buildServerRequestAnswer(incoming)
        val sse = mSseSession ?: return
        runCatching { sse.send(answer, Headers.Builder().build()) }
    }

    private suspend fun replyToServerRequest(incoming: JsonObject) {
        val answer = buildServerRequestAnswer(incoming)
        runCatching { mTransport.post(answer, headers("")) }
    }

    private fun buildServerRequestAnswer(incoming: JsonObject): JsonObject =
        jsonObject("jsonrpc" to "2.0", "id" to incoming["id"]).apply {
            if (incoming.stringOrNull("method") == "ping") {
                add("result", JsonObject())
            } else {
                add(
                    "error",
                    jsonObject("code" to -32601, "message" to "Method not found"),
                )
            }
        }

    private suspend fun sendCancellationBestEffort(method: String, requestId: String) {
        // 取消通知可能与远端完成并发，发送失败不能覆盖原始取消原因。
        if (version == MODERN_MCP || method == "initialize") return
        withContext(NonCancellable) {
            withTimeoutOrNull(CANCEL_NOTIFICATION_TIMEOUT_MS) {
                runCatching {
                    sendNotification(
                        jsonObject(
                            "jsonrpc" to "2.0",
                            "method" to "notifications/cancelled",
                            "params" to jsonObject("requestId" to requestId),
                        ),
                        headers("notifications/cancelled"),
                    )
                }
            }
        }
    }

    private fun parseRpcError(envelope: JsonObject): McpRpcError? {
        val error = envelope.objectOrNull("error") ?: return null
        val code = error.intOrNull("code") ?: throw McpException(McpErrorCode.ProtocolError)
        val message =
            error.stringOrNull("message") ?: throw McpException(McpErrorCode.ProtocolError)
        if (message.isEmpty()) throw McpException(McpErrorCode.ProtocolError)
        return McpRpcError(code = code, data = error.objectOrNull("data"))
    }

    private companion object {
        const val MAX_TOOL_PAGES = 20
        const val MAX_AUXILIARY_PAGES = 10
        const val MAX_TOOL_COUNT = 200
        const val DEFAULT_HANDSHAKE_TTL_MS = 300_000L
        const val MAX_TTL_MS = 86_400_000L
        const val CANCEL_NOTIFICATION_TIMEOUT_MS = 300L
        val TOOL_CATALOG_FIELDS =
            listOf("name", "title", "description", "inputSchema", "outputSchema")
        val DISCOVER_FALLBACK_HTTP_STATUS = setOf(400, 404, 405, 406, 415, 422, 500, 501)
        val DISCOVER_FALLBACK_RPC_CODES =
            setOf(-32601, -32600, -32602, -32603, -32000, -32001, -32002)
    }
}
