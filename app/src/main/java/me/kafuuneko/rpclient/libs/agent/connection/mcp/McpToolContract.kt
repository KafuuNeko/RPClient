package me.kafuuneko.rpclient.libs.agent.connection.mcp

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.Base64
import kotlinx.coroutines.currentCoroutineContext
import me.kafuuneko.rpclient.libs.agent.connection.ToolJsonPointer
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaValidator
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.media.ToolImageSession
import me.kafuuneko.rpclient.libs.room.entity.McpConnection
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 按 MCP 头部规则编码 UTF-8 与可能被误解为编码标记的字面值。
 *
 * @param text 待写入 MCP 请求头的原始字符串。
 * @return 可安全放入 HTTP 头部的编码值。
 */
internal fun mcpHeaderValue(text: String): String =
    if (text != text.trim() || text.any { ch -> ch !in ' '..'~' && ch != '\t' } ||
        (text.startsWith("=?base64?") && text.endsWith("?="))) {
        "=?base64?" + Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8)) + "?="
    } else {
        text
    }

/**
 * 从远端 MCP 工具定义生成本地稳定身份与可验证的参数契约。
 * - 将 JSON Schema 投影至 RPClient 公共 [ToolSchema]，兼容常见标注字段、FastMCP 扩展与 anyOf/oneOf 联合类型。
 * - 统一输出外部写入权限（[ToolEffect.ExternalWrite]），忽略服务自报的只读提示。
 * - 对调用结果实施文本长度与结构化体积裁剪，并经调用方脱敏回调清除凭据回显。
 */
internal class McpToolContract(
    row: McpConnection,
    val version: String,
    raw: JsonObject,
) {
    val name: String = raw.stringOrNull("name")
        ?.takeIf { it.isNotBlank() && it.length <= 128 }
        ?: throw IllegalArgumentException("Invalid MCP tool name")

    val title: String? = raw.stringOrNull("title")?.takeIf(String::isNotBlank)

    val description: String = raw.stringOrNull("description").orEmpty()

    private val mInputSchemaRaw: JsonObject = raw.objectOrNull("inputSchema")
        ?: jsonObject("type" to "object", "properties" to JsonObject())

    private val mInput = Projection(mInputSchemaRaw)

    // 部分服务在 outputSchema 中使用非标校验关键字时仅降级跳过本地输出校验，不阻断合法工具。
    private val mOutput: Projection? = raw.objectOrNull("outputSchema")?.let { outputRaw ->
        runCatching { Projection(outputRaw) }.getOrNull()
    }

    private val mKey: String = AgentJson.digest("${row.id}/$name")

    private val mDigest: String = AgentJson.digest(
        AgentJson.canonical(
            jsonObject(
                "revision" to row.credentialRef,
                "version" to version,
                "name" to name,
                "description" to raw.stringOrNull("description"),
                "input" to mInputSchemaRaw,
                "output" to raw.objectOrNull("outputSchema"),
            )
        )
    )

    val definition: AgentToolDefinition = AgentToolDefinition(
        toolId = "mcp.$mKey",
        name = "mcp_${mKey.take(32)}",
        contractVersion = 1,
        description = if (description.isNotBlank()) "$name — $description" else name,
        parameters = mInput.schema,
        effect = ToolEffect.ExternalWrite,
        external = true,
        configurationDigest = mDigest,
    ).also { ToolRegistry.snapshot(it) }

    /**
     * 按工具声明的 x-mcp-header 映射从本次实际参数提取请求头值。
     * - 仅发送参数树中存在的非空标量值。
     * - 整数头要求精确处于 IEEE-754 安全整数区间。
     *
     * @param arguments 已通过参数 Schema 校验的本次调用入参。
     * @return 待附加为 Mcp-Param-* 的请求头键值映射。
     */
    fun headerValues(arguments: JsonObject): Map<String, String> = buildMap {
        // 仅将协议允许的标量转换为头值，数字须满足跨端精度限制。
        mInput.headers.forEach { (key, path) ->
            val value = ToolJsonPointer.read(arguments, path)
                ?.takeUnless(JsonElement::isJsonNull)
                ?: return@forEach
            val text = if (value.asJsonPrimitive.isNumber) {
                val integer = value.asBigDecimal.longValueExact()
                require(integer in -9007199254740991L..9007199254740991L) {
                    "MCP integer header out of safe range"
                }
                integer.toString()
            } else {
                value.asString
            }
            put(key, mcpHeaderValue(text))
        }
    }

    /**
     * 解析远端已返回的匹配终态结果，对文本与结构化内容执行脱敏和有界裁剪。
     * - 遇到 input_required 或 isError 返回已确认终态的可恢复错误。
     * - 内联图片经验证后作为临时附件，其余非文本内容只保留类型，不发起二次抓取。
     *
     * @param message JSON-RPC result 对象。
     * @param redact 连接级凭据与会话脱敏函数。
     * @return 供 Agent 工具执行器回填模型的 [ToolResult]。
     */
    suspend fun result(
        message: JsonObject,
        redact: (JsonElement) -> JsonElement,
    ): ToolResult {
        // 识别现代协议的交互输入要求以及服务端声明的工具执行错误终态。
        if (message.stringOrNull("resultType") == "input_required") {
            return ToolResult.RecoverableError("mcp_input_required", confirmedTerminal = true)
        }
        val blocks = message.arrayOrNull("content")
        val structured = message["structuredContent"]?.takeUnless(JsonElement::isJsonNull)
        if (message.booleanOrNull("isError") == true) {
            val hint = blocks
                ?.firstOrNull { block ->
                    block.isJsonObject && block.asJsonObject.stringOrNull("type") == "text"
                }
                ?.asJsonObject
                ?.get("text")
                ?.takeUnless(JsonElement::isJsonNull)
                ?.let(redact)
                ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
            return ToolResult.RecoverableError(
                code = "mcp_tool_error",
                hint = hint?.take(240),
                confirmedTerminal = true,
            )
        }
        require(blocks != null || structured != null) { "Empty MCP tool result" }
        if (mOutput != null && structured != null) {
            require(
                ToolSchemaValidator.validate(
                    schema = mOutput.schema,
                    value = structured,
                    maxBytes = MCP_CALL_RESULT_LIMIT,
                ).isEmpty()
            ) {
                "MCP structuredContent violates outputSchema"
            }
        }

        // 将内容块和结构化结果限制在安全字符预算内，并按字符边界截断避免拆断代理对。
        var remaining = MAX_RESULT_CHARS
        var truncated = false
        val session = currentCoroutineContext()[ToolImageSession]?.takeIf { it.enabled }
        val images = mutableListOf<LLMImageReference>()
        val items = JsonArray()
        blocks?.forEach { block ->
            if (items.size() >= MAX_RESULT_BLOCKS) {
                truncated = true
                return@forEach
            }
            val item = block.asJsonObject
            val type = when (val rawType = item.stringOrNull("type")) {
                "text", "image", "audio", "resource", "resource_link" -> rawType
                else -> "unsupported"
            }
            // 只解析标准图片块，绝不将 Base64 当作文本交给模型或写入账本。
            if (type == "image" && session != null && images.size < MessageImagePolicy.MAX_IMAGES_PER_MESSAGE) {
                val encoded = item.stringOrNull("data")
                val bytes = try {
                    encoded?.let { Base64.getDecoder().decode(it) }
                } catch (_: IllegalArgumentException) {
                    null
                }
                bytes?.let { session.prepare(it) }?.let { images.add(it) }
            }
            items.add(
                jsonObject("type" to type).apply {
                    if (type == "text") {
                        val rawText = item["text"]?.takeUnless(JsonElement::isJsonNull)
                            ?: return@apply
                        val text = redact(rawText).asString
                        val part = takeSafeChars(text, remaining)
                        remaining -= part.length
                        truncated = truncated || part.length != text.length
                        addProperty("text", part)
                    }
                }
            )
        }

        var structuredToInclude: JsonElement? = null
        if (structured != null && !isDuplicateWrappedText(blocks, structured)) {
            val sanitized = redact(structured)
            val serialized = sanitized.toString()
            if (serialized.length <= remaining) {
                structuredToInclude = sanitized
            } else {
                // 仅返回超大 structuredContent 且无文本块时，降级提取受控文本前缀避免空结果。
                if (items.size() == 0 && remaining > 0) {
                    val preview = takeSafeChars(serialized, remaining)
                    items.add(jsonObject("type" to "text", "text" to preview))
                }
                truncated = true
            }
        }
        val data = jsonObject("content" to items)
        structuredToInclude?.let { data.add("structuredContent", it) }
        return ToolResult.Success(data = data, truncated = truncated, images = images)
    }

    private fun takeSafeChars(text: String, limit: Int): String {
        if (limit <= 0) return ""
        val end = if (text.length > limit && text[limit].isLowSurrogate()) {
            limit - 1
        } else {
            limit
        }
        return text.take(end)
    }

    private fun isDuplicateWrappedText(blocks: JsonArray?, structured: JsonElement): Boolean {
        if (blocks == null || blocks.size() != 1 || !structured.isJsonObject) return false
        val structuredObj = structured.asJsonObject
        if (structuredObj.keySet() != setOf("result")) return false
        val firstBlock = blocks[0].takeIf(JsonElement::isJsonObject)?.asJsonObject ?: return false
        if (firstBlock.stringOrNull("type") != "text") return false
        val rawText = firstBlock.stringOrNull("text") ?: return false
        return structuredObj.stringOrNull("result") == rawText
    }

    companion object {
        private const val MAX_RESULT_CHARS = 6500
        private const val MAX_RESULT_BLOCKS = 64
        private val mPrettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()

        /**
         * 提取工具入参列表供详情页展示，适用于兼容与不兼容工具定义。
         *
         * @param inputSchema 原始工具 inputSchema JSON 对象。
         * @return 按声明顺序排列的参数摘要列表。
         */
        fun extractParameters(inputSchema: JsonObject?): List<McpToolParameterInfo> {
            // 优先使用参数自身的声明，缺少可读类型时保留原有结构信息。
            val properties = inputSchema?.objectOrNull("properties") ?: return emptyList()
            val requiredSet = inputSchema.arrayOrNull("required")
                ?.mapNotNull { element ->
                    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                        element.asString
                    } else {
                        null
                    }
                }
                ?.toSet()
                .orEmpty()
            return properties.entrySet().mapNotNull { (paramName, value) ->
                val propObj = value.takeIf(JsonElement::isJsonObject)?.asJsonObject
                    ?: return@mapNotNull null
                McpToolParameterInfo(
                    name = paramName,
                    typeLabel = describeSchemaType(propObj),
                    required = paramName in requiredSet,
                    description = propObj.stringOrNull("description").orEmpty(),
                )
            }
        }

        /**
         * 将原始入参 Schema 格式化为易读的多行 JSON 预览文本。
         *
         * @param inputSchema 原始工具 inputSchema JSON 对象。
         * @return 格式化后的 JSON 文本。
         */
        fun formatSchemaPreview(inputSchema: JsonObject?): String {
            val target = inputSchema ?: jsonObject("type" to "object", "properties" to JsonObject())
            return mPrettyGson.toJson(target)
        }

        private fun describeSchemaType(node: JsonObject): String {
            // 联合类型可能有多个候选，展示时保留所有可识别的分支。
            node.stringOrNull("type")?.let { return it }
            node.arrayOrNull("type")?.let { array ->
                val labels = array.mapNotNull { element ->
                    if (element.isJsonPrimitive && element.asJsonPrimitive.isString) {
                        element.asString
                    } else {
                        null
                    }
                }
                if (labels.isNotEmpty()) return labels.joinToString(" | ")
            }
            val union = node.arrayOrNull("anyOf") ?: node.arrayOrNull("oneOf")
            if (union != null) {
                val labels = union.mapNotNull { element ->
                    if (element.isJsonObject) describeSchemaType(element.asJsonObject) else null
                }.distinct()
                if (labels.isNotEmpty()) return labels.joinToString(" | ")
            }
            if (node.arrayOrNull("enum") != null) return "enum"
            return "any"
        }
    }
}

/**
 * 将远端 JSON Schema 投影到 RPClient 公共 [ToolSchema] 子集。
 * - 显式处理省略 additionalProperties 时的开放对象语义与对象形式 additionalProperties。
 * - 支持文档内 $ref 展开、type 数组可空写法以及 anyOf/oneOf 联合类型，同时严格受深度和节点预算限制。
 * - 移除无校验语义的 JSON Schema 标注字段与厂商 x-* 扩展（在提取 x-mcp-header 之后）。
 */
private class Projection(private val mRoot: JsonObject) {
    val headers: MutableMap<String, String> = mutableMapOf()
    private var mNodes: Int = 0
    val schema: ToolSchema = ToolSchemaCodec.decode(project(mRoot, 1, "", reachable = true))

    /**
     * 递归展开本地引用并将 MCP 参数定义转换为工具支持的结构。
     * - 引用与联合分支共享深度和节点限制，只有可定位的标量字段参与请求头映射。
     * @param node 当前参数定义。
     * @param depth 当前递归深度。
     * @param path 参数在请求对象内的路径。
     * @param reachable 当前路径是否允许提取请求头标注。
     * @return 规范化后的参数定义。
     */
    private fun project(
        node: JsonObject,
        depth: Int,
        path: String,
        reachable: Boolean,
    ): JsonObject {
        require(depth <= ToolSchemaValidator.MAX_DEPTH && ++mNodes <= MAX_PROJECTION_NODES) {
            "MCP schema exceeds complexity budget"
        }
        val result = node.deepCopy()
        // 移除显式 null 属性与无约束语义的标注字段，保留所有结构校验关键字。
        result.entrySet().toList().forEach { (key, value) ->
            if (value.isJsonNull) result.remove(key)
        }
        IGNORED_ANNOTATIONS.forEach(result::remove)
        result.remove("\$schema")?.let { schemaUri ->
            val value = schemaUri.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?.asString
                ?: throw IllegalArgumentException("Invalid JSON Schema URI")
            require(value in SUPPORTED_SCHEMA_DRAFTS) { "Unsupported JSON Schema draft" }
        }

        // 展开文档内局部引用，禁止外部引用并受深度与节点预算约束。
        result.remove("\$ref")?.let { refElement ->
            val ref = refElement.asString
            require(ref.startsWith("#/")) { "External JSON Schema ref is not supported" }
            val outerDescription = result.stringOrNull("description")
            val target = requireNotNull(ToolJsonPointer.read(mRoot, ref.drop(1))).asJsonObject
            val projected = project(target, depth + 1, path, reachable = false)
            if (outerDescription != null && !projected.has("description")) {
                projected.addProperty("description", outerDescription)
            }
            return projected
        }

        // 提取 x-mcp-header 注解后再剥离其余厂商扩展字段（例如 FastMCP 的 x-fastmcp-wrap-result）。
        val mcpHeader = result.remove("x-mcp-header")
        result.keySet().toList().filter { it.startsWith("x-") }.forEach(result::remove)

        // 兼容 anyOf/oneOf：单非空分支加 null 投影为 nullable，多类型联合投影为 Any 保留描述。
        val unionKey = when {
            result.has("anyOf") -> "anyOf"
            result.has("oneOf") -> "oneOf"
            else -> null
        }
        if (unionKey != null) {
            require(mcpHeader == null) { "x-mcp-header cannot be used on union schema" }
            return projectUnion(result, unionKey, depth, path)
        }

        // 将 JSON Schema 联合类型数组（例如 ["string", "null"]）映射为公共 nullable 标记。
        result["type"]?.takeIf(JsonElement::isJsonArray)?.let { typeArray ->
            val types = typeArray.asJsonArray.map { element -> element.asString }
            require(types.size == 2 && "null" in types) { "Unsupported multi-type array" }
            result.addProperty("type", types.single { item -> item != "null" })
            result.addProperty("nullable", true)
        }
        val type = result.stringOrNull("type")
        require(type !in setOf("any", "Any")) { "Literal any type is not allowed" }

        // 校验 x-mcp-header 只能标注在可达的标量参数上且头名合法不冲突。
        if (mcpHeader != null) {
            val headerName = mcpHeader.asString
            require(
                reachable &&
                    path.isNotEmpty() &&
                    type in setOf("integer", "string", "boolean") &&
                    headerName.matches(HEADER_NAME_REGEX) &&
                    headers.keys.none { existing -> existing.equals(headerName, ignoreCase = true) }
            ) { "Invalid x-mcp-header binding" }
            headers[headerName] = path
        }

        // 规范化对象与数组子节点，兼容未显式声明 additionalProperties 或声明为对象 Schema 的情况。
        if (type == "object") {
            val additional = result["additionalProperties"]
            if (additional == null || additional.isJsonObject) {
                result.addProperty("additionalProperties", true)
            }
        }
        result.objectOrNull("properties")?.let { properties ->
            properties.entrySet().toList().forEach { (propName, child) ->
                val nextPath = "$path/${propName.replace("~", "~0").replace("/", "~1")}"
                properties.add(
                    propName,
                    project(child.asJsonObject, depth + 1, nextPath, reachable),
                )
            }
        }
        if (type == "array") {
            val itemsNode = result.objectOrNull("items") ?: JsonObject()
            result.add("items", project(itemsNode, depth + 1, path, reachable = false))
        }
        return result
    }

    /**
     * 逐个校验联合类型分支，将可空单类型与多类型分别转换。
     * @param node 联合类型所在的定义。
     * @param unionKey 声明分支的关键字。
     * @param depth 当前递归深度。
     * @param path 参数路径。
     * @return 适用于公共工具模型的可空类型或通用类型。
     */
    private fun projectUnion(
        node: JsonObject,
        unionKey: String,
        depth: Int,
        path: String,
    ): JsonObject {
        val branches = node.arrayOrNull(unionKey)
            ?: throw IllegalArgumentException("Union schema must be an array")
        require(branches.size() in 1..MAX_UNION_BRANCHES) { "Unsupported union branch count" }
        val outerDescription = node.stringOrNull("description")
        var hasNull = false
        val nonNullBranches = mutableListOf<JsonObject>()

        // 先递归校验所有分支合法性，防止联合类型绕过循环引用或预算限制。
        for (element in branches) {
            require(element.isJsonObject) { "Union branch must be an object" }
            val branch = element.asJsonObject
            if (branch.stringOrNull("type") == "null" && branch.size() == 1) {
                hasNull = true
            } else {
                nonNullBranches.add(project(branch, depth + 1, path, reachable = false))
            }
        }
        if (nonNullBranches.size == 1) {
            val single = nonNullBranches.single()
            if (hasNull) single.addProperty("nullable", true)
            if (outerDescription != null && !single.has("description")) {
                single.addProperty("description", outerDescription)
            }
            return single
        }
        return JsonObject().apply {
            if (outerDescription != null) addProperty("description", outerDescription)
            if (hasNull) addProperty("nullable", true)
        }
    }

    private companion object {
        const val MAX_PROJECTION_NODES = 1024
        const val MAX_UNION_BRANCHES = 16
        val HEADER_NAME_REGEX = Regex("[!#$%&'*+.^_`|~A-Za-z0-9-]+")
        val IGNORED_ANNOTATIONS = listOf(
            "title",
            "default",
            "examples",
            "\$comment",
            "\$defs",
            "definitions",
            "\$id",
            "\$anchor",
            "readOnly",
            "writeOnly",
            "deprecated",
            "format",
            "contentEncoding",
            "contentMediaType",
            "contentSchema",
        )
        val SUPPORTED_SCHEMA_DRAFTS = setOf(
            "https://json-schema.org/draft/2020-12/schema",
            "https://json-schema.org/draft/2020-12/schema#",
            "https://json-schema.org/draft/2019-09/schema",
            "https://json-schema.org/draft/2019-09/schema#",
            "http://json-schema.org/draft-07/schema",
            "http://json-schema.org/draft-07/schema#",
            "https://json-schema.org/draft-07/schema",
            "https://json-schema.org/draft-07/schema#",
            "http://json-schema.org/draft-06/schema#",
            "http://json-schema.org/draft-04/schema#",
        )
    }
}
