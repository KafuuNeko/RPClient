package me.kafuuneko.rpclient.libs.agent.connection

import androidx.annotation.Keep
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.requireConfig
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import okhttp3.Headers

/**
 * 连接的非敏感配置，认证正文只通过 credentialRef 在派发前读取。
 */
data class HttpToolConnection(
    val url: String,
    val method: String = ToolHttpMethod.Get,
    val query: Map<String, String> = emptyMap(),
    val headers: Map<String, String> = emptyMap(),
    val authMode: String = ToolAuthMode.None,
    val authHeader: String = "Authorization",
    val credentialRef: String? = null,
    val timeoutMillis: Long = 30_000,
    val maxResponseBytes: Int = MAX_RESPONSE_BYTES,
) {
    companion object {
        const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024
    }
}

/** 绑定仅能写入查询参数或 JSON 请求体，不接受模型指定的主机、路径或认证头。 */
data class HttpToolBinding(val argument: String, val target: String, val path: String)

/** 自动识别结构化响应。HTML 必须提供显式的提取规则。 */
@Keep
enum class ResponseFormat { Auto, Json, Rss, Html }

/** 响应映射使用 JSON Pointer，数组保持顺序且支持列表字段投影。 */
data class HttpToolMapping(
    val body: JsonObject = JsonObject(),
    val bindings: List<HttpToolBinding> = emptyList(),
    val responsePath: String = "",
    val errorPath: String? = null,
    val nextCursorPath: String? = null,
    val fields: Map<String, String> = emptyMap(),
    val searchMode: SearchMode = SearchMode.None,
    val format: ResponseFormat = ResponseFormat.Auto,
    val html: HtmlExtraction? = null,
)

/**
 * 手工 JSON 编解码配置，不依赖 Gson 反射，混淆前后字段保持稳定。
 * - 未知字段、认证头明文和过量配置均在保存与导入边界拒绝。
 * - 支持 Header 与 Query 两种加密凭据注入方式，并对分页参数放行非凭据 token。
 * - 程序字段使用英文，错误由页面映射为资源文案。
 */
object HttpToolConfigCodec {
    /**
     * 解码并验证连接配置；空 URL 仅允许用于尚未绑定的搜索模板。
     *
     * @param raw 待严格解析的 JSON 或地址文本。
     * @return 通过安全和体积校验的连接。
     */
    fun connection(raw: String): HttpToolConnection =
        validateConfig(ToolErrorCode.INVALID_JSON) {
            // 解析连接 JSON 并拦截未知配置字段。
            val value = objectValue(raw)
            known(
                value = value,
                names = setOf(
                    "url",
                    "method",
                    "query",
                    "headers",
                    "authMode",
                    "authHeader",
                    "credentialRef",
                    "timeoutMillis",
                    "maxResponseBytes",
                )
            )
            // 读取强类型字段，拒绝将字符串隐式转换成整数。
            ToolConfigValues.validate(
                value = value,
                strings = setOf("url", "method", "authMode", "authHeader"),
                nullableStrings = setOf("credentialRef"),
                integers = setOf("timeoutMillis", "maxResponseBytes"),
                objects = setOf("query", "headers")
            )
            val result = HttpToolConnection(
                url = value["url"]?.asString.orEmpty(),
                method = value["method"]?.asString ?: ToolHttpMethod.Get,
                query = strings(value, "query"),
                headers = strings(value, "headers"),
                authMode = value["authMode"]?.asString ?: ToolAuthMode.None,
                authHeader = value["authHeader"]?.asString ?: "Authorization",
                credentialRef = value["credentialRef"]?.takeUnless { it.isJsonNull }?.asString,
                timeoutMillis = value["timeoutMillis"]?.asBigDecimal?.longValueExact() ?: 30_000,
                maxResponseBytes = value["maxResponseBytes"]?.asBigDecimal?.intValueExact()
                    ?: HttpToolConnection.MAX_RESPONSE_BYTES,
            )
            validateConnection(result)
            result
        }

    private fun HttpToolConnection.isAuthHeader(name: String): Boolean = when (authMode) {
        ToolAuthMode.Bearer ->
            name.equals(other = "Authorization", ignoreCase = true) ||
                name.equals(other = authHeader, ignoreCase = true)

        ToolAuthMode.ApiKey, ToolAuthMode.Header -> name.equals(
            other = authHeader,
            ignoreCase = true
        )

        else -> false
    }

    private fun HttpToolConnection.isAuthQuery(name: String): Boolean =
        authMode == ToolAuthMode.Query && name.equals(other = authHeader, ignoreCase = true)

    /** 在强类型字段解码后验证方法、限额、认证与目标 URL 的安全约束。 */
    private fun validateConnection(result: HttpToolConnection) {
        // 校验方法、认证模式与限额，凭据必须走加密仓库且不能明文写入静态配置。
        requireConfig(
            condition = result.method in setOf(
                ToolHttpMethod.Get,
                ToolHttpMethod.Head,
                ToolHttpMethod.Post,
                ToolHttpMethod.Put,
                ToolHttpMethod.Patch,
                ToolHttpMethod.Delete
            ),
            code = ToolErrorCode.INVALID_METHOD,
            message = "Invalid HTTP method",
        )
        requireConfig(
            condition = result.authMode in setOf(
                ToolAuthMode.None,
                ToolAuthMode.Bearer,
                ToolAuthMode.ApiKey,
                ToolAuthMode.Header,
                ToolAuthMode.Query
            ),
            code = ToolErrorCode.INVALID_AUTH,
            message = "Invalid HTTP authentication",
        )
        requireConfig(
            condition = result.timeoutMillis in 1000..120_000 &&
                result.maxResponseBytes in 1..HttpToolConnection.MAX_RESPONSE_BYTES,
            code = ToolErrorCode.INVALID_LIMITS,
            message = "Invalid HTTP limits",
        )
        requireConfig(
            condition = result.credentialRef == null || result.credentialRef.matches(Regex("[0-9a-f-]{36}")),
            code = ToolErrorCode.INVALID_AUTH,
            message = "Invalid credential reference",
        )
        requireConfig(
            condition = result.headers.keys.none { reservedHeader(it) || result.isAuthHeader(it) } &&
                result.query.keys.none { sensitiveQueryName(it) || result.isAuthQuery(name = it) },
            code = ToolErrorCode.CREDENTIAL_IN_PLAIN_CONFIG,
            message = "Credentials require encrypted storage",
        )
        requireConfig(
            condition = result.authHeader.matches(Regex("[A-Za-z0-9_-]{1,100}")) &&
                (result.authMode == ToolAuthMode.Query || result.authHeader.lowercase() !in TRANSPORT_HEADERS),
            code = ToolErrorCode.INVALID_AUTH,
            message = "Invalid authentication header",
        )
        requireConfig(
            condition = result.headers.keys.distinctBy { it.lowercase() }.size == result.headers.size,
            code = ToolErrorCode.INVALID_HEADERS,
            message = "Duplicate HTTP header",
        )
        // 验证静态请求头格式并校验非空 URL 的协议与敏感参数约束。
        try {
            Headers.Builder().apply { result.headers.forEach { (name, text) -> add(name, text) } }
                .build()
        } catch (error: IllegalArgumentException) {
            throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_HEADERS,
                message = error.message ?: "Invalid HTTP headers"
            )
        }
        if (result.url.isNotBlank()) {
            val url = try {
                ToolNetworkPolicy.url(result.url)
            } catch (error: ToolHttpException) {
                throw ToolConfigValidationException(
                    code = ToolErrorCode.INVALID_URL,
                    message = error.message ?: "Invalid HTTP URL"
                )
            }
            requireConfig(
                condition = url.queryParameterNames.none {
                    sensitiveQueryName(it) || result.isAuthQuery(name = it)
                },
                code = ToolErrorCode.CREDENTIAL_IN_PLAIN_CONFIG,
                message = "Credentials require encrypted storage",
            )
            requireConfig(
                condition = url.fragment == null,
                code = ToolErrorCode.INVALID_URL,
                message = "URL fragment is not supported",
            )
        }
    }

    /**
     * 输出可导出连接，始终只包含凭据引用。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @return 使用稳定字段名输出的 JSON。
     */
    fun encode(value: HttpToolConnection): String = JsonObject().apply {
        // 凭据字段仅输出引用，不提供任何明文认证入口。
        addProperty("url", value.url)
        addProperty("method", value.method)
        add("query", stringObject(value.query))
        add("headers", stringObject(value.headers))
        addProperty("authMode", value.authMode)
        addProperty("authHeader", value.authHeader)
        value.credentialRef?.let { addProperty("credentialRef", it) }
        addProperty("timeoutMillis", value.timeoutMillis)
        addProperty("maxResponseBytes", value.maxResponseBytes)
    }.toString()

    /**
     * 解码结构化请求绑定与响应路径，不执行脚本或字符串模板。
     *
     * @param raw 待严格解析的 JSON 或地址文本。
     * @return 通过路径和目标限制校验的映射。
     */
    fun mapping(raw: String): HttpToolMapping = validateConfig(ToolErrorCode.INVALID_MAPPING) {
        // 解析映射对象并验证允许的顶层配置键。
        val value = objectValue(raw)
        known(
            value = value,
            names = setOf(
                "body",
                "bindings",
                "responsePath",
                "errorPath",
                "nextCursorPath",
                "fields",
                "searchMode",
                "format", "html"
            )
        )
        ToolConfigValues.validate(
            value = value,
            strings = setOf("responsePath", "searchMode", "format"),
            nullableStrings = setOf("errorPath", "nextCursorPath"),
            objects = setOf("body", "fields", "html"),
            arrays = setOf("bindings")
        )
        // 读取参数绑定列表并校验每个绑定项的必填字段。
        val bindings = value.getAsJsonArray("bindings")?.map { item ->
            val binding = item.asJsonObject
            known(binding, setOf("argument", "target", "path"))
            ToolConfigValues.validate(
                value = binding,
                strings = setOf("argument", "target", "path")
            )
            HttpToolBinding(
                argument = binding["argument"]?.asString
                    ?: throw ToolConfigValidationException(
                        code = ToolErrorCode.INVALID_MAPPING,
                        message = "Missing binding argument"
                    ),
                target = binding["target"]?.asString
                    ?: throw ToolConfigValidationException(
                        code = ToolErrorCode.INVALID_MAPPING,
                        message = "Missing binding target"
                    ),
                path = binding["path"]?.asString
                    ?: throw ToolConfigValidationException(
                        code = ToolErrorCode.INVALID_MAPPING,
                        message = "Missing binding path"
                    ),
            )
        }.orEmpty()
        val result = HttpToolMapping(
            body = value.getAsJsonObject("body") ?: JsonObject(),
            bindings = bindings,
            responsePath = value["responsePath"]?.asString.orEmpty(),
            errorPath = value["errorPath"]?.takeUnless { it.isJsonNull }?.asString,
            nextCursorPath = value["nextCursorPath"]?.takeUnless { it.isJsonNull }?.asString,
            fields = strings(value, "fields"),
            searchMode = value["searchMode"]?.asString?.let(SearchMode::valueOf) ?: SearchMode.None,
            format = value["format"]?.asString?.let(ResponseFormat::valueOf) ?: ResponseFormat.Auto,
            html = value.getAsJsonObject("html")?.let(HtmlExtractionCodec::decode),
        )
        validateMappingRules(result)
        result
    }

    /** 预编译并校验所有绑定路径、目标约束与响应投影指针。 */
    private fun validateMappingRules(result: HttpToolMapping) {
        requireConfig(
            condition = (result.format == ResponseFormat.Html) == (result.html != null) &&
                (result.html == null || result.fields.isEmpty() && result.responsePath.isEmpty() &&
                    result.errorPath == null && result.nextCursorPath == null),
            code = ToolErrorCode.INVALID_MAPPING, message = "Conflicting response mappings"
        )
        val bindings = result.bindings
        // 路径预先编译校验，配置错误不留到实际外部派发之后才发现。
        requireConfig(
            condition = bindings.size <= 100 && result.fields.size <= 32,
            code = ToolErrorCode.INVALID_MAPPING,
            message = "Too many HTTP mappings",
        )
        bindings.forEach { binding ->
            requireConfig(
                condition = binding.target in setOf(
                    ToolBindingTarget.Query,
                    ToolBindingTarget.Body
                ),
                code = ToolErrorCode.INVALID_MAPPING,
                message = "Invalid HTTP binding target",
            )
            validatePointer(binding.argument)
            if (binding.target == ToolBindingTarget.Body) {
                requireConfig(
                    condition = validatePointer(binding.path).isNotEmpty(),
                    code = ToolErrorCode.INVALID_MAPPING,
                    message = "Cannot replace request root",
                )
            } else {
                requireConfig(
                    condition = binding.path.isNotBlank(),
                    code = ToolErrorCode.INVALID_MAPPING,
                    message = "Query binding path cannot be empty",
                )
                requireConfig(
                    condition = !sensitiveQueryName(binding.path),
                    code = ToolErrorCode.CREDENTIAL_IN_PLAIN_CONFIG,
                    message = "Cannot bind authentication query",
                )
            }
        }
        // 禁止同一目标路径重复绑定，并验证响应与游标 JSON Pointer 语法合法。
        requireConfig(
            condition = bindings.map { it.target to it.path }.distinct().size == bindings.size,
            code = ToolErrorCode.INVALID_MAPPING,
            message = "Duplicate HTTP binding",
        )
        (listOfNotNull(
            result.responsePath,
            result.errorPath,
            result.nextCursorPath
        ) + result.fields.values).forEach(::validatePointer)
    }

    /**
     * 导出响应映射与绑定，字段顺序不影响运行指纹。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @return 使用稳定字段名输出的 JSON。
     */
    fun encode(value: HttpToolMapping): String = JsonObject().apply {
        // 每个绑定保留独立目标和路径，不把 JSON 降为字符串模板。
        add("body", value.body.deepCopy())
        add("bindings", JsonArray().apply {
            value.bindings.forEach { binding ->
                add(JsonObject().apply {
                    addProperty("argument", binding.argument)
                    addProperty("target", binding.target)
                    addProperty("path", binding.path)
                })
            }
        })
        addProperty("responsePath", value.responsePath)
        value.errorPath?.let { addProperty("errorPath", it) }
        value.nextCursorPath?.let { addProperty("nextCursorPath", it) }
        add("fields", stringObject(value.fields))
        if (value.searchMode != SearchMode.None) addProperty("searchMode", value.searchMode.name)
        if (value.format != ResponseFormat.Auto) addProperty("format", value.format.name)
        value.html?.let { add("html", HtmlExtractionCodec.encode(it)) }
    }.toString()

    private fun objectValue(raw: String): JsonObject = try {
        val parsed = AgentJson.parse(raw = raw, maxDepth = 24)
        requireConfig(
            condition = parsed.isJsonObject,
            code = ToolErrorCode.INVALID_JSON,
            message = "Expected JSON object"
        )
        parsed.asJsonObject
    } catch (error: ToolConfigValidationException) {
        throw error
    } catch (error: Exception) {
        throw ToolConfigValidationException(
            code = ToolErrorCode.INVALID_JSON,
            message = error.message ?: "Invalid JSON"
        )
    }

    private fun validatePointer(pointer: String): List<String> = try {
        ToolJsonPointer.segments(pointer)
    } catch (error: IllegalArgumentException) {
        throw ToolConfigValidationException(
            code = ToolErrorCode.INVALID_MAPPING,
            message = error.message ?: "Invalid JSON pointer"
        )
    }

    private fun strings(value: JsonObject, key: String): Map<String, String> =
        value.getAsJsonObject(key)?.entrySet()?.associate { (name, text) ->
            requireConfig(
                condition = text.isJsonPrimitive && text.asJsonPrimitive.isString,
                code = ToolErrorCode.INVALID_JSON,
                message = "Expected string mapping",
            )
            name to text.asString
        }.orEmpty()

    private fun stringObject(values: Map<String, String>) = JsonObject().apply {
        values.forEach { (name, value) -> addProperty(name, value) }
    }

    private fun known(value: JsonObject, names: Set<String>) {
        requireConfig(
            condition = value.keySet().all { it in names },
            code = ToolErrorCode.INVALID_JSON,
            message = "Unknown HTTP configuration field",
        )
    }

    /** 校验查询参数名是否属于敏感凭据字段，但对常见分页游标参数放行。 */
    private fun sensitiveQueryName(name: String): Boolean {
        val normalized = name.lowercase().replace(Regex("[^a-z0-9]"), "")
        val segments =
            name.replace(Regex("([a-z])([A-Z])"), "$1_$2").lowercase().split(Regex("[^a-z0-9]+"))
                .filter(String::isNotEmpty)
        return normalized in CREDENTIAL_PARTS || normalized == "token" || normalized == "authentication" ||
            segments.lastOrNull() in setOf(
            "secret",
            "password",
            "passwd",
            "credential",
            "cookie",
            "authorization"
        ) ||
            listOf("apikey", "accesstoken", "refreshtoken", "privatekey").any(normalized::endsWith)
    }

    /** 校验请求头名是否属于传输保留头、Cookie 或敏感认证字段。 */
    private fun reservedHeader(name: String): Boolean {
        val normalized = name.lowercase().replace(Regex("[^a-z0-9]"), "")
        return name.lowercase() in TRANSPORT_HEADERS ||
            sensitiveNormalized(normalized) ||
            normalized.endsWith("token")
    }

    private fun sensitiveNormalized(normalized: String): Boolean =
        normalized == "token" || CREDENTIAL_PARTS.any(normalized::contains) ||
            normalized.endsWith("auth") || normalized == "authentication"

    private val CREDENTIAL_PARTS = setOf(
        "accesstoken", "refreshtoken", "idtoken", "authtoken", "apikey", "bearer", "secret",
        "password", "passwd", "credential", "privatekey", "authorization", "cookie",
    )

    private val TRANSPORT_HEADERS = setOf(
        "host",
        "connection",
        "content-length",
        "transfer-encoding",
        "accept-encoding",
        "proxy-authorization",
        "proxy-connection",
        "upgrade",
        "trailer",
        "te"
    )
}
