package me.kafuuneko.rpclient.libs.agent.connection.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.net.InetAddress
import me.kafuuneko.rpclient.libs.agent.connection.ToolNetworkPolicy
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.Headers
import okhttp3.HttpUrl

/**
 * 已校验的 MCP 连接端点，只在内存传输与本机密文解码期间存活。
 * - 明文 HTTP 仅允许本机与局域网地址，域名在建立连接时校验。
 * - 提供统一的凭据脱敏与同源校验，防止查询参数与密钥回显至模型上下文。
 */
internal class McpEndpoint(
    val url: HttpUrl,
    val headers: Headers,
    val transport: McpTransportType = McpTransportType.StreamableHttp,
) {
    /** 去除查询参数与片段后的安全展示地址，用于列表与详情界面呈现。 */
    val displayUrl: String = url.newBuilder()
        .query(query = null)
        .fragment(fragment = null)
        .build()
        .toString()

    /** 目标主机是否为 IPv4 或 IPv6 数字字面量。 */
    val isLiteralHost: Boolean = isIpLiteral(url.host)

    private val mSecrets: List<String> = buildSet {
        if (!url.query.isNullOrEmpty()) {
            add(url.toString())
            url.query?.let(::add)
            url.queryParameterNames.forEach { name ->
                // 目录筛选词本来就会出现在工具名中。完整地址和查询串仍按原规则处理。
                if (name.lowercase() in CATALOG_FILTERS) return@forEach
                url.queryParameterValues(name)
                    .filterNotNull()
                    .filter { it.length >= MIN_QUERY_SECRET_LENGTH }
                    .forEach(::add)
            }
        }
        headers.forEach { (name, value) ->
            val sensitiveHeader = isSensitiveHeaderName(name)
            if (sensitiveHeader || value.length >= MIN_HEADER_SECRET_LENGTH) {
                add(value)
                val strippedBearer = value.removePrefix("Bearer ")
                if (strippedBearer != value && strippedBearer.isNotEmpty()) {
                    add(strippedBearer)
                }
            }
        }
    }.filter(String::isNotEmpty).sortedByDescending(String::length)

    /**
     * 对字面地址和实际 DNS 结果执行相同的明文传输限制。
     *
     * @param address 即将连接的实际网络地址。
     */
    fun checkTransport(address: InetAddress) {
        if (!url.isHttps && !isLocalAddress(address)) throw McpException(McpErrorCode.HttpsRequired)
    }

    /**
     * 判断目标地址是否与当前端点同源（协议、主机与端口完全一致）。
     *
     * @param target 服务端下发的待校验目标地址（如旧版 SSE 的 endpoint 事件地址）。
     * @return 是否满足同源约束。
     */
    fun isSameOrigin(target: HttpUrl): Boolean =
        url.scheme == target.scheme && url.host == target.host && url.port == target.port

    /**
     * 合并旧查询串时先核对目标，纯改名保留原始地址拼写以维持绑定修订。
     * @param input 编辑框当前文本。
     * @param mode 本次选择的查询参数处置方式。
     * @param originalUrl 原始密文保存的地址。
     * @return 可交给绑定校验的地址。
     */
    fun resolveEditedUrl(input: String, mode: McpSecretEditMode, originalUrl: String): String {
        val trimmed = input.trim()
        val target = parseUrl(trimmed)
        // 无旧参数时编辑器默认使用替换模式，纯改名同样不能触发重新绑定。
        if (url.encodedQuery == null && target.toString() == displayUrl) return originalUrl
        // 用户粘贴的新查询串必须显式替换，禁止保留或清除时静默丢弃。
        if (mode == McpSecretEditMode.Replace) {
            if (url.encodedQuery != null && target.encodedQuery.isNullOrBlank()) {
                throw McpException(McpErrorCode.EmptyQueryReplacement)
            }
            return trimmed
        }
        if (target.encodedQuery != null) throw McpException(McpErrorCode.QueryModeRequired)
        if (mode == McpSecretEditMode.Clear) return trimmed
        if (url.encodedQuery != null && !isSameOrigin(target)) throw McpException(McpErrorCode.OriginChanged)
        // 规范化地址只用于比较，避免改写显式端口、查询串编码或参数顺序。
        if (target.toString() == displayUrl) return originalUrl
        return target.newBuilder().encodedQuery(url.encodedQuery).build().toString()
    }

    /**
     * 递归脱敏服务端返回的 JSON 元素，移除凭据、查询参数与当前会话 ID。
     *
     * @param value 待脱敏的 JSON 节点。
     * @param session 当前连接持有的可选 MCP 会话 ID。
     * @return 脱敏后的全新 JSON 节点。
     */
    fun redact(value: JsonElement, session: String?): JsonElement {
        // 递归处理字符串和对象键，避免服务端把凭据回显在嵌套字段中。
        fun clean(text: String): String {
            val withoutSession = if (session.isNullOrEmpty()) {
                text
            } else {
                text.replace(session, REDACTED_MARKER)
            }
            return mSecrets.fold(withoutSession) { result, secret ->
                result.replace(secret, REDACTED_MARKER)
            }
        }

        fun visit(node: JsonElement): JsonElement = when {
            node.isJsonObject -> JsonObject().apply {
                node.asJsonObject.entrySet().forEach { (key, child) ->
                    add(clean(key), visit(child))
                }
            }

            node.isJsonArray -> JsonArray().apply {
                node.asJsonArray.forEach { child -> add(visit(child)) }
            }

            node.isJsonPrimitive && node.asJsonPrimitive.isString -> JsonPrimitive(clean(node.asString))
            else -> node
        }
        return visit(value)
    }

    companion object {
        private const val REDACTED_MARKER = "[redacted]"
        private val CATALOG_FILTERS = setOf("tools", "toolsets", "features")
        private const val MIN_QUERY_SECRET_LENGTH = 3
        private const val MIN_HEADER_SECRET_LENGTH = 8
        private const val MAX_CUSTOM_HEADERS_BYTES = 4096
        private const val MAX_BINDING_BYTES = 8192
        private val HEADER_TOKEN_REGEX = Regex("[!#$%&'*+.^_`|~A-Za-z0-9-]+")
        private val IPV4_LITERAL_REGEX = Regex("[0-9.]+")
        private val RESERVED_HEADERS = setOf(
            "host",
            "accept",
            "content-type",
            "content-length",
            "connection",
            "transfer-encoding",
            "upgrade",
            "te",
            "trailer",
            "expect",
            "cookie",
            "accept-encoding",
            "last-event-id",
            "origin",
        )
        private val SENSITIVE_HEADER_KEYWORDS = listOf(
            "auth",
            "token",
            "key",
            "secret",
            "pass",
            "cookie",
            "cred",
            "session",
            "sig",
        )

        /**
         * 从结构化自定义请求头映射构造并校验完整密文绑定。
         *
         * @param url 完整 MCP 服务地址。
         * @param bearer 可选 Bearer API 密钥。
         * @param customHeaders 自定义请求头键值对映射。
         * @param transport 传输方式（Streamable HTTP 或旧版 SSE）。
         * @return 已通过校验、可直接加密持久化的绑定 JSON 对象。
         */
        fun binding(
            url: String,
            bearer: String,
            customHeaders: List<Pair<String, String>>,
            transport: McpTransportType = McpTransportType.StreamableHttp,
        ): JsonObject {
            // 逐项校验原始名称后再写入对象，防止重复键被静默覆盖。
            val headersObject = JsonObject().apply {
                customHeaders.forEach { (rawName, value) ->
                    val name = rawName.trim()
                    if (name.isEmpty()) {
                        throw McpException(McpErrorCode.InvalidHeaders)
                    }
                    if (has(name)) {
                        throw McpException(McpErrorCode.InvalidHeaders)
                    }
                    addProperty(name, value)
                }
            }
            if (headersObject.toString()
                    .toByteArray(Charsets.UTF_8).size > MAX_CUSTOM_HEADERS_BYTES
            ) {
                throw McpException(McpErrorCode.InvalidHeaders)
            }
            return jsonObject(
                "url" to url.trim(),
                "bearer" to bearer.trim(),
                "headers" to headersObject,
                "transport" to transport.persistedValue,
            ).also(::decode)
        }

        /**
         * 兼容 JSON 文本自定义头的绑定构造入口，用于测试与历史调用方。
         *
         * @param url 完整 MCP 服务地址。
         * @param bearer 可选 Bearer API 密钥。
         * @param custom JSON 对象格式的自定义请求头文本，允许为空。
         * @param transport 传输方式。
         * @return 已通过校验的绑定 JSON 对象。
         */
        fun binding(
            url: String,
            bearer: String,
            custom: String,
            transport: McpTransportType = McpTransportType.StreamableHttp,
        ): JsonObject {
            // 先约束旧输入的 JSON 类型，再交给结构化入口执行统一校验。
            val headers = if (custom.isBlank()) {
                JsonObject()
            } else {
                val parsed = runCatching {
                    AgentJson.parse(raw = custom, maxBytes = MAX_CUSTOM_HEADERS_BYTES)
                }.getOrElse { error ->
                    throw McpException(code = McpErrorCode.InvalidHeaders, cause = error)
                }
                if (!parsed.isJsonObject) {
                    throw McpException(McpErrorCode.InvalidHeaders)
                }
                parsed.asJsonObject
            }
            return jsonObject(
                "url" to url.trim(),
                "bearer" to bearer.trim(),
                "headers" to headers,
                "transport" to transport.persistedValue,
            ).also(::decode)
        }

        /** 合并查询凭据前与最终绑定共用地址约束，拒绝片段及内嵌认证。 */
        private fun parseUrl(rawUrl: String): HttpUrl {
            val url = runCatching { ToolNetworkPolicy.url(rawUrl) }
                .getOrElse { error ->
                    throw McpException(
                        code = McpErrorCode.InvalidUrl,
                        cause = error
                    )
                }
            if (url.fragment != null) {
                throw McpException(McpErrorCode.InvalidUrl)
            }
            return url
        }

        /**
         * 解码并校验密文绑定，拒绝保留传输头、重复头名与使用明文 HTTP 的公网地址。
         *
         * @param binding 解密后的连接绑定 JSON。
         * @return 可供传输层使用的 [McpEndpoint] 实例。
         */
        fun decode(binding: JsonObject): McpEndpoint {
            if (binding.toString().toByteArray(Charsets.UTF_8).size > MAX_BINDING_BYTES) {
                throw McpException(McpErrorCode.InvalidHeaders)
            }
            // 解析地址并拒绝片段及嵌入凭据，公网地址要求必须使用 HTTPS。
            val rawUrl = binding.stringOrNull("url")
                ?: throw McpException(McpErrorCode.InvalidUrl)
            val url = parseUrl(rawUrl)
            // 组装 Bearer 认证头与自定义请求头，拒绝覆盖协议保留头或出现大小写重复键。
            val bearer = binding.stringOrNull("bearer").orEmpty()
            val transport = McpTransportType.fromPersisted(binding.stringOrNull("transport"))
            val headerBuilder = Headers.Builder()
            val seenHeaderNames = mutableSetOf<String>()
            if (bearer.isNotEmpty()) {
                if (hasControlChars(bearer)) {
                    throw McpException(McpErrorCode.InvalidHeaders)
                }
                headerBuilder.add("Authorization", "Bearer $bearer")
                seenHeaderNames.add("authorization")
            }
            val customHeaders = binding.objectOrNull("headers") ?: JsonObject()
            customHeaders.entrySet().forEach { (name, value) ->
                val normalized = name.lowercase()
                val validValue = value.isJsonPrimitive && value.asJsonPrimitive.isString
                val validName = name.matches(HEADER_TOKEN_REGEX) &&
                    normalized !in RESERVED_HEADERS &&
                    !normalized.startsWith("mcp-") &&
                    !normalized.startsWith("proxy-") &&
                    seenHeaderNames.add(normalized)
                if (!validName || !validValue || hasControlChars(value.asString)) {
                    throw McpException(McpErrorCode.InvalidHeaders)
                }
                headerBuilder.add(name, value.asString)
            }

            // OkHttp 对数字 IP 字面量不经过 Dns，必须在构造阶段执行同一地址校验。
            val endpoint = McpEndpoint(
                url = url,
                headers = headerBuilder.build(),
                transport = transport,
            )
            if (!url.isHttps && endpoint.isLiteralHost) {
                val literalAddress = runCatching { InetAddress.getByName(url.host) }
                    .getOrElse { error ->
                        throw McpException(
                            code = McpErrorCode.InvalidUrl,
                            cause = error
                        )
                    }
                endpoint.checkTransport(literalAddress)
            }
            return endpoint
        }

        /** 判断 IP 是否属于本地回环、私网或 IPv6 唯一本地网段。 */
        private fun isLocalAddress(address: InetAddress): Boolean =
            address.isLoopbackAddress ||
                address.isSiteLocalAddress ||
                (address.address.size == 16 && (address.address[0].toInt() and 0xfe) == 0xfc)

        private fun isIpLiteral(host: String): Boolean =
            ':' in host || host.matches(IPV4_LITERAL_REGEX)

        private fun isSensitiveHeaderName(name: String): Boolean {
            val lower = name.lowercase()
            return SENSITIVE_HEADER_KEYWORDS.any { keyword -> keyword in lower }
        }

        private fun hasControlChars(value: String): Boolean =
            value.any { ch -> ch == '\r' || ch == '\n' || ch == '\u0000' }
    }
}
