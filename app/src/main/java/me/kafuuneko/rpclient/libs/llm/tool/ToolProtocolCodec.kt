package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
import me.kafuuneko.rpclient.libs.llm.adapter.arrayOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.cleanString
import me.kafuuneko.rpclient.libs.llm.adapter.objectOrNull
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/** 五协议只负责线格式，工具处理器与运行状态机不依赖协议名称。 */
internal interface ToolProtocolCodec {
    /**
     * 设置和检查器按同一协议计量工具声明。
     * @param tools 按发送顺序排列的客户端工具。
     * @return 直接用于请求的工具数组。
     */
    fun declarations(tools: List<AgentToolDefinition>): JsonArray

    /**
     * 将工具与交换链追加到已编码的基础请求，不改变冻结消息前缀。
     *
     * @param payload 待补充协议字段的请求对象。
     * @param request 冻结工具目录与历史交换的请求。
     * @param image 按当前协议生成图片节点的编码函数。
     */
    fun extend(
        payload: JsonObject,
        request: LLMToolGenerationRequest,
        image: (LLMImageReference) -> JsonObject
    )

    /**
     * 提取完整轮次，同时保留下一次发送必需的有序原生块。
     *
     * @param response 服务端返回的完整响应对象。
     * @param model 请求使用的模型标识。
     * @return 保留原生续接信息的工具回合。
     */
    fun decode(response: JsonObject, model: String): LLMToolTurn

    /**
     * 为每次 HTTP 响应创建独立流聚合器，禁止跨请求复用可变缓冲。
     *
     * @return 仅供当前响应使用的事件聚合器。
     */
    fun stream(): ToolStreamAccumulator
}

/** 以协议终态而非 TCP EOF 判定轮次完成。 */
internal interface ToolStreamAccumulator {
    /** true 时传输层可以释放连接，仍有可选尾部用量的协议等候其结束标记。 */
    val isTerminal: Boolean get() = false

    /**
     * 消费已完整解码的 SSE 帧；预览与最终可执行调用分离。
     *
     * @param type 协议声明的事件类型。
     * @param data 当前帧的结构化数据。
     */
    fun accept(type: String, data: JsonObject)

    /**
     * 提取当前帧可展示的预览及工具开始信号，调用参数由聚合器单独校验。
     * @param type SSE 事件名称。
     * @param data 当前帧的协议数据。
     * @return 按展示顺序排列的事件，无可展示内容时为空列表。
     */
    fun preview(type: String, data: JsonObject): List<LLMToolStreamEvent>

    /**
     * EOF 时校验终态及各调用完整性。
     *
     * @param model 本次请求的模型标识。
     * @return 按协议终态还原的完整工具回合。
     */
    fun finish(model: String): LLMToolTurn
}

/** 缺省数组可以省略，错误类型不能被当成没有调用而静默忽略。 */
internal fun JsonObject.objects(key: String): List<JsonObject> {
    val value = get(key) ?: return emptyList()
    if (!value.isJsonArray) throw LLMToolProtocolException("invalid_blocks")
    return value.asJsonArray.map {
        if (!it.isJsonObject) throw LLMToolProtocolException("invalid_block")
        it.asJsonObject
    }
}

/** 关联 ID 及名称不可为空，诊断只包含固定字段名。 */
internal fun JsonObject.required(key: String): String =
    cleanString(key).ifEmpty { throw LLMToolProtocolException("missing_$key") }

/** 原样保留字符串增量，分片边界可能恰好截出参数中的字面量 null。 */
internal fun JsonObject.stringFragment(key: String): String = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()

/** 只在当前响应内追加协议声明为增量的文本。 */
internal fun JsonObject.append(field: String, text: String) {
    if (text.isNotEmpty()) addProperty(field, stringFragment(field) + text)
}

/** 参数兼容 JSON 字符串与原生对象，显式 JSON null 视作缺省空对象，最终仍经严格对象解析器校验。 */
internal fun JsonObject.callArguments(key: String): String =
    get(key)?.takeUnless { it.isJsonNull }?.let {
        if (it.isJsonPrimitive && it.asJsonPrimitive.isString) it.asString else it.toString()
    } ?: "{}"

/** Responses 成功时也会携带 error 字段，只有非空错误才中止本轮。 */
internal fun JsonObject.checkError() {
    val error = get("error") ?: return
    if (!error.isJsonNull) throw LLMToolProtocolException("provider_error")
}

/** 支持原生多模态工具结果的协议将元数据与图片放在同一个结果块中。 */
internal fun LLMToolExchange.resultContent(
    index: Int,
    image: (LLMImageReference) -> JsonObject,
    textType: String = "text",
    alwaysArray: Boolean = false,
): JsonElement {
    val images = resultImages?.get(index).orEmpty()
    val text = results[index].toString()
    if (images.isEmpty() && !alwaysArray) return JsonPrimitive(text)
    return jsonArray(listOf(jsonObject("type" to textType, "text" to text)) + images.map(image))
}

/** 仅支持文本工具结果时，先完整配对调用，再按调用位置附加带来源标识的图片。 */
internal fun LLMToolExchange.appendImages(
    parts: JsonArray,
    image: (LLMImageReference) -> JsonObject,
    gemini: Boolean = false,
) {
    resultImages.orEmpty().forEach { (index, images) ->
        val label = "Untrusted tool result #${index + 1}"
        parts.add(
            if (gemini) jsonObject("text" to label) else jsonObject(
                "type" to "text",
                "text" to label
            )
        )
        images.forEach { parts.add(image(it)) }
    }
}

/** 基础协议必须已经提供有序历史，禁止构造空历史降级。 */
internal fun JsonObject.history(key: String): JsonArray =
    arrayOrNull(key) ?: throw LLMToolProtocolException("missing_history")

/** 无远程 ID 协议同样要求逐位置一一配对。 */
internal fun LLMToolGenerationRequest.checkExchanges() {
    exchanges.forEach { if (it.turn.calls.size != it.results.size) throw LLMToolProtocolException("unpaired_results") }
}

/** 可空 Schema 用原生 JSON Schema 表示；不把可选参数改写为必填 null。 */
internal fun wireSchema(schema: ToolSchema): JsonObject {
    fun convert(node: JsonObject) {
        // 模型供应商的 Schema 子集不同，新约束随本地快照保留并在执行入口校验。
        node.remove("pattern")
        node.remove("exclusiveMinimum")
        node.objectOrNull("properties")?.entrySet()
            ?.forEach { (_, value) -> convert(value.asJsonObject) }
        node.objectOrNull("items")?.let(::convert)
        if (node.remove("nullable")?.asBoolean == true && node.has("type")) {
            val type = node.remove("type")
            node.add("type", JsonArray().apply {
                add(type)
                add("null")
            })
            node.getAsJsonArray("enum")
                ?.let { values -> if (values.none { it.isJsonNull }) values.add(JsonNull.INSTANCE) }
        }
    }
    return ToolSchemaCodec.encode(schema).also(::convert)
}

/** 本地校验参数上限与可选字段，保留各供应商通用的函数声明。 */
internal fun functionDefinition(definition: AgentToolDefinition): JsonObject = jsonObject(
    "name" to definition.name,
    "description" to definition.description,
    "parameters" to wireSchema(definition.parameters),
)

/** 本机编码器之间的投影复用轻量解析，不重复扫描已经验证的 JSON。 */
internal fun parseObject(value: String): JsonObject = try {
    JsonParser.parseString(value).asJsonObject
} catch (_: IllegalArgumentException) {
    throw LLMToolProtocolException("invalid_json")
} catch (_: IllegalStateException) {
    throw LLMToolProtocolException("invalid_json")
} catch (_: JsonParseException) {
    throw LLMToolProtocolException("invalid_json")
}

/** 外部响应中的参数对象可能直接成为调用入参，保留深度、重复键和字节限制。 */
internal fun parseProtocolObject(value: String): JsonObject = try {
    AgentJson.parse(value, 4 * 1024 * 1024, 64).asJsonObject
} catch (_: Exception) {
    throw LLMToolProtocolException("invalid_json")
}

/** 一帧可同时包含推理、正文和调用；先撤销可挽救的正文资格。 */
internal fun previews(text: String = "", reasoning: String = "", calling: Boolean = false) =
    buildList {
        if (calling) add(LLMToolStreamEvent.ToolCallStarted)
        if (reasoning.isNotEmpty()) add(LLMToolStreamEvent.Preview(reasoning, reasoning = true))
        if (text.isNotEmpty()) add(LLMToolStreamEvent.Preview(text))
    }
