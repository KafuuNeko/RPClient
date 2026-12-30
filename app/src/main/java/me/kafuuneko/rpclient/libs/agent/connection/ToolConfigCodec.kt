package me.kafuuneko.rpclient.libs.agent.connection

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.util.UUID
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.parseToolConfig
import me.kafuuneko.rpclient.libs.agent.model.requireConfig
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaValidator
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/**
 * 配置编辑器与便携包共享的显式字段编解码器。
 * - 验证稳定身份、函数名、Schema 和结构化映射。
 * - 不对 Room 实体使用反射序列化，导出内容只包含凭据引用。
 */
object ToolConfigCodec {
    const val MAX_PACKAGE_BYTES = 2 * 1024 * 1024
    private val mPretty =
        GsonBuilder().serializeNulls().setPrettyPrinting().disableHtmlEscaping().create()

    /**
     * 编辑连接所需的非敏感 JSON。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @return 可编辑、可导出的非敏感 JSON 对象。
     */
    fun connection(value: ToolConnection): JsonObject = JsonObject().apply {
        addProperty("id", value.id)
        addProperty("name", value.name)
        addProperty("enabled", value.enabled)
        add("config", AgentJson.parse(value.configJson, maxDepth = 24))
    }

    /**
     * 编辑工具所需的参数与结构化映射。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @return 保留契约与映射的 JSON 对象。
     */
    fun tool(value: ToolDefinition): JsonObject = JsonObject().apply {
        // 按稳定字段名输出非敏感定义，供导出与运行指纹计算共用。
        addProperty("id", value.id)
        addProperty("name", value.name)
        addProperty("description", value.description)
        addProperty("enabled", value.enabled)
        addProperty("kind", value.kind)
        value.connectionId?.let { addProperty("connectionId", it) }
        add("parameters", AgentJson.parse(value.parametersJson, maxDepth = 32))
        add("mapping", AgentJson.parse(value.mappingJson, maxDepth = 24))
    }

    /**
     * 读取编辑内容，稳定身份由调用者提供而非从文件信任。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @param id 客户端持有的稳定身份。
     * @return 通过校验的连接配置。
     */
    fun readConnection(value: JsonObject, id: String): ToolConnection =
        checkedConnection(connectionDraft(value, id)).first

    /** 校验导入记录的外层类型，只提取一次待保存的强类型字段。 */
    internal fun connectionDraft(value: JsonObject, id: String): ToolConnection =
        validateConfig(ToolErrorCode.INVALID_JSON) {
            // 导入时拒绝未知字段和隐式类型转换。
            ToolConfigValues.validate(
                value,
                strings = setOf("id", "name"),
                booleans = setOf("enabled"),
                objects = setOf("config")
            )
            requireConfig(
                value.keySet().all { it in setOf("id", "name", "enabled", "config") },
                ToolErrorCode.INVALID_JSON,
                "Unknown connection field",
            )
            // URL、认证边界与传输限额在共用的保存校验中处理。
            val configObject = value["config"]?.takeIf { it.isJsonObject }?.asJsonObject
                ?: throw ToolConfigValidationException(
                    ToolErrorCode.INVALID_JSON,
                    "Missing connection config"
                )
            ToolConnection(
                id,
                value["name"]?.asString.orEmpty(),
                configObject.toString(),
                value["enabled"]?.asBoolean ?: true
            )
        }

    /** @return 名称与配置规范化后的连接，以及供跨表校验复用的传输配置。 */
    internal fun checkedConnection(row: ToolConnection): Pair<ToolConnection, HttpToolConnection> =
        validateConfig(ToolErrorCode.INVALID_JSON) {
            requireIdentity(row.id)
            val config = HttpToolConfigCodec.connection(row.configJson)
            val name = row.name.trim()
            requireConfig(
                name.isNotEmpty() && name.length <= 120,
                ToolErrorCode.INVALID_NAME,
                "Invalid connection name"
            )
            // 补齐默认值后的记录仍需满足后续读取时的配置体积边界。
            val encoded = HttpToolConfigCodec.encode(config)
            requireConfig(
                encoded.toByteArray().size <= ToolSchemaValidator.MAX_ARGUMENT_BYTES,
                ToolErrorCode.INVALID_JSON,
                "Connection configuration is too large"
            )
            row.copy(name = name, configJson = encoded) to config
        }

    private fun requireIdentity(id: String) {
        requireConfig(
            UUID.fromString(id).toString() == id,
            ToolErrorCode.INVALID_JSON,
            "Invalid configuration identity"
        )
    }

    /**
     * 严格校验跨协议名字及 Schema；分页参数由运行时补充，禁止配置抢占。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @param id 客户端持有的稳定身份。
     * @param reservedNames 不允许自定义工具占用的函数名集合。
     * @return 通过校验的工具定义。
     */
    fun readTool(
        value: JsonObject,
        id: String,
        reservedNames: Set<String> = BuiltinToolRegistrations.catalog.reservedNames
    ): ToolDefinition = checkedTool(toolDraft(value, id), reservedNames).row

    /** 从便携包提取工具字段，名称与契约按编辑器保存路径统一校验。 */
    internal fun toolDraft(value: JsonObject, id: String): ToolDefinition =
        validateConfig(ToolErrorCode.INVALID_JSON) {
            // 顶层类型和白名单只在 JSON 导入边界检查。
            ToolConfigValues.validate(
                value,
                strings = setOf("id", "name", "kind", "description"),
                nullableStrings = setOf("connectionId"),
                booleans = setOf("enabled"),
                objects = setOf("parameters", "mapping")
            )
            requireConfig(
                value.keySet().all { it in TOOL_FIELDS },
                ToolErrorCode.INVALID_JSON,
                "Unknown tool field",
            )
            ToolDefinition(
                id = id,
                name = value["name"]?.asString.orEmpty(),
                description = value["description"]?.asString.orEmpty(),
                kind = value["kind"]?.asString ?: HttpToolKind.Http,
                connectionId = value["connectionId"]?.takeUnless { it.isJsonNull }?.asString,
                parametersJson = value["parameters"]?.toString().orEmpty(),
                mappingJson = value["mapping"]?.toString() ?: "{}",
                enabled = value["enabled"]?.asBoolean ?: true
            )
        }

    /** 保存及跨表绑定共用解析后的 Schema 和映射。 */
    internal data class CheckedTool(
        val row: ToolDefinition,
        val schema: ToolSchema,
        val mapping: HttpToolMapping
    )

    /** @return 已校验的规范实体及本次保存使用的参数结构。 */
    internal fun checkedTool(row: ToolDefinition, reservedNames: Set<String>): CheckedTool =
        validateConfig(ToolErrorCode.INVALID_JSON) {
            requireIdentity(row.id)
            val name = row.name
            requireConfig(
                name.matches(Regex("^[a-zA-Z_][a-zA-Z0-9_-]{0,63}$")) && name !in reservedNames,
                ToolErrorCode.INVALID_NAME,
                "Invalid tool name",
            )
            // 解码并校验参数 Schema、类型专属约束及结构化映射。
            val schema = parseToolSchema(row.parametersJson)
            val kind = row.kind
            requireConfig(
                kind in setOf(HttpToolKind.Http, HttpToolKind.ReadUrl),
                ToolErrorCode.INVALID_JSON,
                "Invalid HTTP tool kind"
            )
            val description = row.description
            requireConfig(
                description.length <= 8000,
                ToolErrorCode.INVALID_DESCRIPTION,
                "Tool description is too long"
            )
            val mapping = HttpToolConfigCodec.mapping(row.mappingJson)
            val connection = row.connectionId
            if (kind == HttpToolKind.ReadUrl) {
                requireConfig(
                    connection == null && mapping.searchMode == SearchMode.None &&
                        mapping.format == ResponseFormat.Auto &&
                        schema.supportsPageReader(),
                    ToolErrorCode.INVALID_SCHEMA,
                    "Invalid read URL template",
                )
            }
            // 生成规范实体后按最大运行快照计量，防止补入分页字段后超预算。
            val normalized = row.copy(
                parametersJson = ToolSchemaCodec.encode(schema).toString(),
                mappingJson = HttpToolConfigCodec.encode(mapping)
            )
            // 规范映射可能因补入默认字段而增大，仍须可被运行时的有界解码器读取。
            requireConfig(
                normalized.mappingJson.toByteArray().size <= ToolSchemaValidator.MAX_ARGUMENT_BYTES,
                ToolErrorCode.INVALID_SCHEMA,
                "Tool mapping is too large"
            )
            validateToolSnapshot(normalized, schema)
            CheckedTool(normalized, schema, mapping)
        }

    /** 网页读取器只支持非空字符串和字符串数组，省略可选字段与元数据探测均合法。 */
    private fun ToolSchema.supportsPageReader(): Boolean {
        fun ToolSchema.isText() = type == ToolSchema.Type.String && !nullable && maxLength != 0
        if ("url" !in required || properties["url"]?.isText() != true) return false
        if (listOf("select", "find").any { properties[it]?.isText() == false }) return false
        val fields = properties["fields"] ?: return true
        return fields.type == ToolSchema.Type.Array && !fields.nullable && fields.items?.isText() == true
    }

    /** 解析并校验工具参数 Schema，保留 page_offset 给客户端分页机制。 */
    private fun parseToolSchema(raw: String): ToolSchema {
        val parameters =
            validateConfig(ToolErrorCode.INVALID_SCHEMA) { AgentJson.parse(raw, maxDepth = 32) }
        requireConfig(parameters.isJsonObject, ToolErrorCode.INVALID_JSON, "Expected schema object")
        val schema = try {
            ToolSchemaCodec.decode(parameters.asJsonObject)
        } catch (error: Exception) {
            throw ToolConfigValidationException(
                ToolErrorCode.INVALID_SCHEMA,
                error.message ?: "Invalid parameter schema"
            )
        }
        // 顶层必须为对象且禁止配置占用客户端保留的分页参数键。
        requireConfig(
            schema.type == ToolSchema.Type.Object && "page_offset" !in schema.properties,
            ToolErrorCode.INVALID_SCHEMA,
            "Invalid HTTP parameter schema",
        )
        return schema
    }

    /** 按最保守运行快照计量完整契约体积，避免后续切换为带分页参数的读取方法时注册失败。 */
    private fun validateToolSnapshot(tool: ToolDefinition, schema: ToolSchema) {
        try {
            // SHA-256 指纹固定为等长十六进制文本，大小校验可直接复用已解析的参数。
            ToolRegistry.snapshot(
                definition(
                    tool,
                    schema,
                    ToolEffect.ReadOnly,
                    "0".repeat(64)
                )
            )
        } catch (error: Exception) {
            throw ToolConfigValidationException(
                ToolErrorCode.INVALID_SCHEMA,
                error.message ?: "Tool definition is too large"
            )
        }
    }

    /**
     * 校验工具映射中的参数引用与绑定连接的 HTTP 方法是否兼容，供保存、导入与恢复共用。
     *
     * @param tool 已完成自身结构校验的工具定义。
     * @param connectionMethod 绑定连接的 HTTP 方法，未绑定时为空。
     */
    fun validateBindings(tool: ToolDefinition, connectionMethod: String?) {
        // 先校验映射与 Schema 本身结构合法。
        val mapping = HttpToolConfigCodec.mapping(tool.mappingJson)
        val schema = try {
            ToolSchemaCodec.decode(tool.parametersJson)
        } catch (error: Exception) {
            throw ToolConfigValidationException(
                ToolErrorCode.INVALID_SCHEMA,
                error.message ?: "Invalid parameter schema"
            )
        }
        validateBindings(schema, mapping, connectionMethod)
    }

    /** 模型映射不能与连接声明的凭据参数重名。 */
    internal fun validateAuthBindings(config: HttpToolConnection, mapping: HttpToolMapping) {
        requireConfig(config.authMode != ToolAuthMode.Query || mapping.bindings.none {
            it.target == ToolBindingTarget.Query && it.path.equals(
                config.authHeader,
                ignoreCase = true
            )
        }, ToolErrorCode.INVALID_MAPPING, "Binding conflicts with authentication")
    }

    /** 修改连接方法时也要核验自动派发资格，POST 搜索只允许显式选择。 */
    internal fun validateSearchMethod(mapping: HttpToolMapping, method: String) {
        requireConfig(
            mapping.searchMode == SearchMode.None || method == ToolHttpMethod.Get ||
                (method == ToolHttpMethod.Post && mapping.searchMode == SearchMode.Manual),
            ToolErrorCode.INVALID_MAPPING, "Search requires a compatible method"
        )
    }

    /** 对本次保存已解码的契约执行参数引用与请求方法检查。 */
    internal fun validateBindings(
        schema: ToolSchema,
        mapping: HttpToolMapping,
        connectionMethod: String?
    ) {
        // 搜索模板只接受统一入口能表达的查询。其他接口保留独立工具契约。
        if (mapping.searchMode != SearchMode.None) {
            requireConfig(
                schema.required == setOf("query") && schema.properties["query"]?.type == ToolSchema.Type.String &&
                    mapping.bindings.any { it.argument == "/query" } &&
                    mapping.nextCursorPath == null && "url" in (mapping.html?.fields?.keys
                    ?: mapping.fields.keys),
                ToolErrorCode.INVALID_MAPPING, "Search requires a query binding and URL projection"
            )
            if (connectionMethod != null) validateSearchMethod(mapping, connectionMethod)
        }
        // 确保每个绑定引用的根参数均存在于 Schema properties 中。
        requireConfig(
            mapping.bindings.all { binding ->
                val first = ToolJsonPointer.segments(binding.argument).firstOrNull()
                first != null && first in schema.properties
            },
            ToolErrorCode.INVALID_MAPPING,
            "HTTP binding references unknown argument",
        )
        // GET/HEAD 请求不允许携带 body 绑定，避免运行期必然失败。
        if (connectionMethod != null) {
            requireConfig(
                connectionMethod !in ToolHttpMethod.reads ||
                    mapping.bindings.none { it.target == ToolBindingTarget.Body },
                ToolErrorCode.INVALID_MAPPING,
                "Read requests cannot bind a body",
            )
        }
    }

    /**
     * 从权威配置构建运行契约，保存、恢复和实际派发共享客户端分页参数。
     *
     * @param tool 已完成配置校验的工具。
     * @param connection 本次冻结的连接；待配置工具可为空。
     * @return 绑定配置指纹的跨协议工具定义。
     */
    fun definition(tool: ToolDefinition, connection: ToolConnection?): AgentToolDefinition {
        val config = connection?.let { HttpToolConfigCodec.connection(it.configJson) }
        val schema = ToolSchemaCodec.decode(tool.parametersJson)
        val effect = if (config != null && config.method !in ToolHttpMethod.reads) {
            ToolEffect.ExternalWrite
        } else {
            ToolEffect.ReadOnly
        }
        val digest = AgentJson.digest(tool(tool).toString() + connection?.configJson.orEmpty())
        return definition(tool, schema, effect, digest)
    }

    /** 将分页能力及绑定指纹加入跨协议工具契约，运行和体积检查共用此处。 */
    private fun definition(
        tool: ToolDefinition,
        schema: ToolSchema,
        effect: ToolEffect,
        digest: String
    ): AgentToolDefinition {
        // 读取行为由客户端决定，既有模板也要获得参数约束，保留用户填写的说明。
        val properties = schema.properties.toMutableMap()
        if (tool.kind == HttpToolKind.ReadUrl) {
            val fields = properties["fields"]
            if (fields != null && fields.description.isBlank()) {
                properties["fields"] =
                    fields.copy(description = "Omit for images. [] = metadata only.")
            }
        }
        // 本地翻页会重新发送 HTTP 请求，写操作绝不能向模型提供此参数。
        if (effect != ToolEffect.ExternalWrite) {
            properties["page_offset"] = ToolSchema(
                type = ToolSchema.Type.Integer, minimum = 0.0, maximum = 2_097_152.0,
                description = "Use nextPageOffset to continue.",
            )
        }
        return AgentToolDefinition(
            toolId = "http.${tool.id}", name = tool.name, contractVersion = 1,
            description = tool.description, parameters = schema.copy(properties = properties),
            effect = effect,
            external = true,
            configurationDigest = digest,
        )
    }

    /**
     * 输出供用户编辑的缩进 JSON；不执行宏展开。
     *
     * @param value 经过领域校验的配置或 JSON 值。
     * @return 供配置编辑器展示的格式化文本。
     */
    fun pretty(value: JsonObject): String = mPretty.toJson(value)

    /**
     * 解析编辑器的有界 JSON，Schema 树允许结构层次多于普通参数。
     *
     * @param raw 待严格解析的 JSON 或地址文本。
     * @return 通过大小、深度和重复键检查的对象。
     */
    fun parse(raw: String): JsonObject = parseToolConfig(raw)

    /**
     * 创建独立的凭据引用便携包，不包含本机密文或检查点。
     *
     * @param connections 不含凭据正文的连接快照。
     * @param tools 待导出的工具定义快照。
     * @param overrides 按内置工具 ID 保存的稀疏覆盖。
     * @return 不含凭据正文与本机检查点的便携包。
     */
    fun export(
        connections: List<ToolConnection>,
        tools: List<ToolDefinition>,
        overrides: Map<String, String>
    ): String {
        // 组装固定版本头与非敏感配置列表，并对导出总字节数执行上限校验。
        val value = JsonObject().apply {
            addProperty("format", "rpclient.http-tools")
            addProperty("version", 1)
            add("connections", JsonArray().apply {
                connections.forEach { row ->
                    HttpToolConfigCodec.connection(row.configJson)
                    add(connection(row))
                }
            })
            add("tools", JsonArray().apply { tools.forEach { add(tool(it)) } })
            add(
                "overrides",
                JsonObject().apply { overrides.forEach { (id, json) -> add(id, parse(json)) } })
        }
        val json = mPretty.toJson(value)
        require(json.toByteArray(Charsets.UTF_8).size <= MAX_PACKAGE_BYTES) { "Tool package is too large" }
        return json
    }

    private val TOOL_FIELDS = setOf(
        "id",
        "name",
        "description",
        "enabled",
        "kind",
        "connectionId",
        "parameters",
        "mapping",
    )
}
