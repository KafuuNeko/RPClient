package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson

/**
 * 工具参数约束与 Schema 快照之间的编解码器。
 * - 显式编码稳定字段名，避免 R8 混淆影响已保存的定义。
 * - 导入时检查嵌套深度、关键字和取值类型，拒绝无法执行的约束。
 */
object ToolSchemaCodec {
    /**
     * 严格读取用户导入的公共子集，未知关键字不能被静默丢弃。
     *
     * @param raw 工具参数的原始结构声明。
     * @return 供运行期校验的参数约束树。
     */
    fun decode(raw: String): ToolSchema {
        val value = AgentJson.parse(raw, maxDepth = 32).asJsonObject
        return decode(value)
    }

    /** 解码已通过有界解析的参数对象，保留相同的契约校验。 */
    internal fun decode(value: JsonObject): ToolSchema =
        decodeNode(value, 1).also(ToolSchemaValidator::validateDefinition)

    /**
     * 递归校验并解码参数定义，拒绝未支持的关键字与错误类型。
     * @param value 当前结构节点。
     * @param depth 从根节点起算的嵌套深度。
     * @return 可供工具校验和请求构建共享的参数结构。
     */
    private fun decodeNode(value: JsonObject, depth: Int): ToolSchema {
        require(depth <= ToolSchemaValidator.MAX_DEPTH) { "Tool schema is too complex" }
        val allowed = setOf(
            "type",
            "description",
            "nullable",
            "properties",
            "required",
            "additionalProperties",
            "items",
            "enum",
            "minimum",
            "maximum",
            "minLength",
            "maxLength",
            "minItems",
            "maxItems",
            "pattern",
            "exclusiveMinimum",
        )
        require(value.keySet().all { it in allowed }) { "Unsupported tool schema keyword" }
        // 关键字类型必须明确，拒绝把字符串或小数隐式转成布尔值及整数限制。
        listOf("nullable", "additionalProperties").forEach { key ->
            require(!value.has(key) || value[key].asJsonPrimitive.isBoolean) { "Invalid schema boolean" }
        }
        val pattern = value.getAsJsonPrimitive("pattern")?.also { keyword ->
            require(keyword.isString) { "Invalid schema pattern" }
        }?.asString
        val exclusiveMinimum = value.getAsJsonPrimitive("exclusiveMinimum")?.also { keyword ->
            require(keyword.isNumber) { "Invalid schema exclusive minimum" }
        }?.asBigDecimal
        val required = value.getAsJsonArray("required")?.map { it.asString }.orEmpty()
        require(required.distinct().size == required.size) { "Duplicate required property" }
        return ToolSchema(
            type = value["type"]?.asString?.let { name -> ToolSchema.Type.entries.first { it.name.lowercase() == name } }
                ?: ToolSchema.Type.Any,
            description = value["description"]?.asString.orEmpty(),
            nullable = value["nullable"]?.asBoolean ?: false,
            properties = value.getAsJsonObject("properties")?.entrySet()
                ?.associate { it.key to decodeNode(it.value.asJsonObject, depth + 1) }.orEmpty(),
            required = required.toSet(),
            additionalProperties = value["additionalProperties"]?.asBoolean ?: false,
            items = value.getAsJsonObject("items")?.let { decodeNode(it, depth + 1) },
            enumValues = value.getAsJsonArray("enum")?.map { it.deepCopy() },
            minimum = value["minimum"]?.asDouble,
            maximum = value["maximum"]?.asDouble,
            minLength = value.lengthConstraint("minLength"),
            maxLength = value.lengthConstraint("maxLength"),
            minItems = value.lengthConstraint("minItems"),
            maxItems = value.lengthConstraint("maxItems"),
            pattern = pattern,
            exclusiveMinimum = exclusiveMinimum,
        )
    }

    /** 仅将长度和条数约束转换为本地整数，非负性及上下界顺序由定义校验统一检查。 */
    private fun JsonObject.lengthConstraint(key: String): Int? = get(key)?.let {
        requireNotNull(it.exactIntOrNull()) { "Invalid schema length: $key" }
    }

    /**
     * 输出通用 JSON Schema 子集；协议特有的能力裁剪由各 ToolProtocolCodec 负责。
     *
     * @param schema 工具参数的结构约束。
     * @return 可写入工具定义的参数约束对象。
     */
    fun encode(schema: ToolSchema): JsonObject {
        ToolSchemaValidator.validateDefinition(schema)
        return encodeNode(schema)
    }

    private fun encodeNode(schema: ToolSchema): JsonObject = JsonObject().apply {
        if (schema.type != ToolSchema.Type.Any) addProperty("type", schema.type.name.lowercase())
        if (schema.description.isNotEmpty()) addProperty("description", schema.description)
        if (schema.nullable) addProperty("nullable", true)
        // 只输出适用类型的限制，缺省值与显式 null 不进行转换。
        if (schema.type == ToolSchema.Type.Object) {
            add("properties", JsonObject().apply {
                schema.properties.forEach { (name, child) -> add(name, encodeNode(child)) }
            })
            add("required", JsonArray().apply { schema.required.forEach(::add) })
            addProperty("additionalProperties", schema.additionalProperties)
        }
        schema.items?.let { add("items", encodeNode(it)) }
        schema.enumValues?.let {
            add(
                "enum",
                JsonArray().apply { it.forEach { value -> add(value.deepCopy()) } })
        }
        schema.minimum?.let { addProperty("minimum", it) }
        schema.maximum?.let { addProperty("maximum", it) }
        schema.minLength?.let { addProperty("minLength", it) }
        schema.maxLength?.let { addProperty("maxLength", it) }
        schema.minItems?.let { addProperty("minItems", it) }
        schema.maxItems?.let { addProperty("maxItems", it) }
        schema.pattern?.let { addProperty("pattern", it) }
        schema.exclusiveMinimum?.let { addProperty("exclusiveMinimum", it) }
    }
}
