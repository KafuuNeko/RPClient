package me.kafuuneko.rpclient.libs.agent.connection.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.IOException

/**
 * MCP 连接支持的网络传输方式。
 * - [StreamableHttp] 为推荐传输，优先探测 2026-07-28 并自动降级至握手版 Streamable HTTP。
 * - [LegacySse] 兼容 2024-11-05 旧版 HTTP+SSE 服务端。
 */
enum class McpTransportType(val persistedValue: String) {
    StreamableHttp("streamable_http"),
    LegacySse("sse");

    companion object {
        /**
         * 将持久化字符串解析为传输方式枚举，未知值回退至 [StreamableHttp]。
         *
         * @param raw 数据库或密文绑定中保存的传输方式标识。
         * @return 对应的 [McpTransportType] 枚举值。
         */
        fun fromPersisted(raw: String?): McpTransportType =
            entries.firstOrNull { it.persistedValue == raw } ?: StreamableHttp
    }
}

/**
 * MCP 配置、网络与协议层的结构化错误码，用于上层映射本地化提示而不暴露内部异常原文。
 */
enum class McpErrorCode {
    InvalidName,
    InvalidUrl,
    HttpsRequired,
    InvalidHeaders,
    QueryModeRequired,
    EmptyQueryReplacement,
    EmptyBearerReplacement,
    CatalogChanged,
    EmptyHeaderReplacement,
    OriginChanged,
    AuthFailed,
    HttpError,
    Timeout,
    NetworkError,
    ProtocolError,
    CatalogLimitExceeded,
    ConnectionMissing,
}

/**
 * 跨越 MCP 传输与仓库边界的结构化异常，确保错误路径不携带 URL、Token 或原始响应体。
 *
 * @property code 结构化错误分类。
 * @property httpStatus 可选的远端 HTTP 状态码。
 * @property rpcCode 可选的 JSON-RPC 错误码。
 */
class McpException(
    val code: McpErrorCode,
    val httpStatus: Int? = null,
    val rpcCode: Int? = null,
    cause: Throwable? = null,
) : IOException("MCP failure: $code", cause)

/** 编辑已有连接时对敏感字段（API 密钥或自定义请求头）的更新意图。 */
enum class McpSecretEditMode {
    KeepExisting,
    Replace,
    Clear,
}

/** 服务端在握手或发现阶段声明的能力集合。 */
data class McpCapabilities(
    val tools: Boolean = false,
    val prompts: Boolean = false,
    val resources: Boolean = false,
    val logging: Boolean = false,
)

/** 单个 MCP 工具入参的结构化摘要，用于详情页清晰展示参数类型与必填约束。 */
data class McpToolParameterInfo(
    val name: String,
    val typeLabel: String,
    val required: Boolean,
    val description: String,
)

/** 单个已发现 MCP 工具的展示模型，同时涵盖可用工具与不兼容跳过项。 */
data class McpToolCatalogItem(
    val name: String,
    val title: String?,
    val description: String,
    val compatible: Boolean,
    val approved: Boolean = false,
    val parameters: List<McpToolParameterInfo>,
    val inputSchemaJson: String,
)

/** 单个 MCP 提示词参数摘要。 */
data class McpPromptArgumentInfo(
    val name: String,
    val description: String,
    val required: Boolean,
)

/** 单个已发现 MCP 提示词模板摘要。 */
data class McpPromptCatalogItem(
    val name: String,
    val title: String?,
    val description: String,
    val arguments: List<McpPromptArgumentInfo>,
)

/** 单个已发现 MCP 资源条目摘要。 */
data class McpResourceCatalogItem(
    val uri: String,
    val name: String,
    val title: String?,
    val description: String,
    val mimeType: String?,
)

/** 列表页展示的 MCP 服务器摘要，不包含任何 Room 实体引用或敏感凭据。 */
data class McpServerSummary(
    val id: String,
    val name: String,
    val host: String,
    val displayUrl: String,
    val transport: McpTransportType,
    val enabled: Boolean,
    val hasCredential: Boolean,
    val protocolVersion: String?,
    val serverName: String?,
    val serverVersion: String?,
    val compatibleToolCount: Int,
    val incompatibleToolCount: Int,
    val unapprovedToolCount: Int = 0,
    val promptCount: Int,
    val resourceCount: Int,
    val catalogRevision: String? = null,
    val updatedAtMillis: Long?,
) {
    /** 已成功拉取目录快照且本机凭据存在时允许启用。 */
    val canEnable: Boolean get() = hasCredential && protocolVersion != null

    /** 已启用服务器中存在尚未核准的兼容工具定义，需要用户复核后生效。 */
    val hasPendingReview: Boolean get() = enabled && unapprovedToolCount > 0
}

/** 详情页展示的完整 MCP 服务器能力、指令与目录快照。 */
data class McpServerDetail(
    val summary: McpServerSummary,
    val instructions: String?,
    val capabilities: McpCapabilities,
    val tools: List<McpToolCatalogItem>,
    val prompts: List<McpPromptCatalogItem>,
    val resources: List<McpResourceCatalogItem>,
)

/** 编辑页读取已有连接时的非敏感元数据，不向 UI 状态暴露密钥正文或请求头值。 */
data class McpEditorBindingMeta(
    val id: String,
    val name: String,
    val url: String,
    val transport: McpTransportType,
    val hasExistingQuery: Boolean,
    val hasBearer: Boolean,
    val headerNames: List<String>,
)

/** 保存 MCP 连接配置的结构化输入。 */
data class McpServerSaveInput(
    val existingId: String?,
    val name: String,
    val url: String,
    val transport: McpTransportType,
    val bearerMode: McpSecretEditMode,
    val bearerValue: String,
    val headersMode: McpSecretEditMode,
    val customHeaders: List<Pair<String, String>>,
    val queryMode: McpSecretEditMode = McpSecretEditMode.KeepExisting,
)

/** 握手或发现阶段从远端提取的服务元信息。 */
internal data class McpHandshakeInfo(
    val protocolVersion: String,
    val serverName: String? = null,
    val serverVersion: String? = null,
    val instructions: String? = null,
    val capabilities: McpCapabilities = McpCapabilities(),
)

/** 安全读取 JSON 字符串属性，缺失、显式 null 或非字符串时返回 null。 */
internal fun JsonObject.stringOrNull(key: String): String? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return if (primitive.isString) primitive.asString else null
}

/** 安全读取 JSON 对象属性，缺失、显式 null 或非对象时返回 null。 */
internal fun JsonObject.objectOrNull(key: String): JsonObject? {
    val element = get(key) ?: return null
    return if (element.isJsonObject) element.asJsonObject else null
}

/** 安全读取 JSON 数组属性，缺失、显式 null 或非数组时返回 null。 */
internal fun JsonObject.arrayOrNull(key: String): JsonArray? {
    val element = get(key) ?: return null
    return if (element.isJsonArray) element.asJsonArray else null
}

/** 安全读取 JSON 布尔属性，缺失、显式 null 或非布尔时返回 null。 */
internal fun JsonObject.booleanOrNull(key: String): Boolean? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    return if (primitive.isBoolean) primitive.asBoolean else null
}

/** 安全读取 JSON 整数属性，缺失、显式 null 或非精确长整型时返回 null。 */
internal fun JsonObject.longOrNull(key: String): Long? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber) return null
    return runCatching { primitive.asBigDecimal.longValueExact() }.getOrNull()
}

/** 安全读取 JSON 整型属性，缺失、显式 null 或非精确整型时返回 null。 */
internal fun JsonObject.intOrNull(key: String): Int? {
    val element = get(key) ?: return null
    if (element.isJsonNull || !element.isJsonPrimitive) return null
    val primitive = element.asJsonPrimitive
    if (!primitive.isNumber) return null
    return runCatching { primitive.asBigDecimal.intValueExact() }.getOrNull()
}
