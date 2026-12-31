package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind

/**
 * 工具结果与持久化快照之间的编解码器。
 * - 显式映射结果类别和请求类型，避免混淆改名或序列化运行期上下文。
 * - 裁剪分页正文时同步修正游标，保证下一页从实际截断处继续。
 */
object ToolResultCodec {
    const val MAX_RESULT_BYTES = 64 * 1024
    const val MAX_TEXT_CHARACTERS = 8000

    /**
     * 编码完整结果，超限时交由执行器报告错误，禁止截断 JSON。
     *
     * @param result 当前调用的结构化结果。
     * @return 供模型或检查点读取的结构化结果。
     */
    fun encode(result: ToolResult): JsonObject = JsonObject().apply {
        // 结果类别使用稳定键，用户提问与程序确认保留各自身份。
        when (result) {
            is ToolResult.Success -> {
                addProperty("kind", "success")
                add("data", result.data.deepCopy())
                result.writeDisposition?.let { addProperty("writeDisposition", it.name) }
                addProperty("truncated", result.truncated)
                result.textOffset?.let { addProperty("textOffset", it) }
                result.nextOffset?.let { addProperty("nextOffset", it) }
                result.nextCursor?.let { addProperty("nextCursor", it) }
            }

            is ToolResult.RecoverableError -> {
                addProperty("kind", "recoverable_error")
                result.httpStatus?.let { addProperty("httpStatus", it) }
                addProperty("code", result.code)
                result.hint?.trim()?.takeIf(String::isNotEmpty)
                    ?.let { addProperty("hint", it.take(240)) }
            }

            is ToolResult.FatalError -> {
                addProperty("kind", "fatal_error"); addProperty("code", result.code)
            }

            is ToolResult.AwaitingUser -> {
                addProperty("kind", "awaiting_user")
                addProperty("requestKind", result.kind.name)
                addProperty("question", result.question)
                add("options", JsonArray().apply { result.options.forEach(::add) })
                add("details", result.details.deepCopy())
            }
        }
        val contentLength = when (result) {
            is ToolResult.Success -> textLength(result.data)
            is ToolResult.AwaitingUser -> result.question.length + result.options.sumOf { it.length } + textLength(
                result.details
            )

            else -> 0
        }
        require(toString().toByteArray(Charsets.UTF_8).size <= MAX_RESULT_BYTES && contentLength <= MAX_TEXT_CHARACTERS) { "Tool result is too large" }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString

    private fun JsonObject.optionalInt(key: String): Int? = get(key)?.let { value ->
        requireNotNull(value.exactIntOrNull()) { "Invalid integer in tool result: $key" }
    }

    /**
     * 判断工具结果的成功标记，不把缺失或异常类型当作成功。
     * @param encoded 已编码的工具结果。
     * @return 是否为成功结果。
     */
    fun isSuccess(encoded: JsonObject): Boolean = encoded.stringOrNull("kind") == "success"

    /**
     * 为聚合工具提取成功结果的数据体，失败或试算占位不能提供来源依据。
     * @param encoded 已编码的工具结果。
     * @return 供调用方只读访问的数据对象，缺失或类型异常时为空。
     */
    internal fun successDataOrNull(encoded: JsonObject): JsonObject? {
        if (!isSuccess(encoded)) return null
        return encoded["data"]?.takeIf { it.isJsonObject }?.asJsonObject
    }

    /**
     * 匹配可恢复错误，拒绝回执还需核对错误码。
     * @param encoded 已编码的工具结果。
     * @param code 指定错误码，缺省时只判断类别。
     * @return 结果是否满足指定的错误条件。
     */
    fun isRecoverableError(encoded: JsonObject, code: String? = null): Boolean =
        encoded.stringOrNull("kind") == "recoverable_error" &&
            (code == null || errorCode(encoded) == code)

    /**
     * 读取失败结果中的稳定诊断码。
     * @param encoded 已编码的工具结果。
     * @return 字符串错误码，未提供或类型无效时为空。
     */
    fun errorCode(encoded: JsonObject): String? = encoded.stringOrNull("code")

    /**
     * 判断工具是否声明了可按字符续读的文本页。
     * @param encoded 已编码的工具结果。
     * @return 是否携带可用的页起点。
     */
    fun isTextPage(encoded: JsonObject): Boolean = encoded["textOffset"]?.exactIntOrNull() != null

    /**
     * 读取可续读文本页的当前正文片段。
     * @param encoded 已编码的工具结果。
     * @return 可参与预算裁剪的正文，非文本页返回空。
     */
    fun textPageContent(encoded: JsonObject): String? =
        if (isTextPage(encoded)) successDataOrNull(encoded)?.stringOrNull("text") else null

    /** 返回移除修正提示后的结果副本，供最低正文预算试算压缩错误占位。 */
    fun stripHint(encoded: JsonObject): JsonObject = encoded.deepCopy().apply { remove("hint") }

    /**
     * 裁剪成功结果的数据体并保留截断标记，非成功或已空载荷原样返回。
     *
     * @param encoded 已编码的工具结果 JSON。
     * @return 精简数据体后的结果对象。
     */
    fun withoutPayload(encoded: JsonObject): JsonObject {
        val data = successDataOrNull(encoded) ?: return encoded
        if (data.size() == 0) return encoded
        return encoded.deepCopy().apply {
            add("data", JsonObject())
            addProperty("truncated", true)
        }
    }

    /**
     * 仅缩小工具显式声明可续读的文本页，保留外部资料标签和对应的续读偏移。
     *
     * @param result 当前调用的结构化结果。
     * @param limit 允许保留的最大文本长度。
     * @return 满足当前文本额度的结果页。
     * @throws IllegalArgumentException 起始偏移、长度限制或裁剪后的游标无效。
     */
    fun limitTextPage(result: JsonObject, limit: Int): JsonObject {
        // 缩短正文时同步修正游标，避免后续读取跳过被裁剪的内容。
        val offset = result.optionalInt("textOffset") ?: return result
        require(offset >= 0 && limit >= 0) { "Invalid text page bounds" }
        val text = successDataOrNull(result)?.stringOrNull("text") ?: return result
        if (text.length <= limit) return result
        val end = if (limit > 0 && text[limit].isLowSurrogate()) limit - 1 else limit
        // 即使起点能装入整数，累加保留长度后也不能回绕到前一页。
        require(offset <= Int.MAX_VALUE - end) { "Text page offset overflow" }
        val next = offset + end
        return result.deepCopy().apply {
            getAsJsonObject("data").apply {
                addProperty("text", text.take(end))
                if (has("untrusted")) addProperty("nextPageOffset", next)
            }
            addProperty("nextOffset", next)
            remove("nextCursor")
            addProperty("truncated", true)
        }
    }

    /**
     * 解码已通过信封指纹校验的结果，未知结果类型显式失败。
     *
     * @param value 已保存的工具结果对象。
     * @return 从结构化记录恢复的工具结果。
     * @throws IllegalArgumentException 检查点中的定宽整数无效。
     */
    fun decode(value: JsonObject): ToolResult {
        // 等待用户的结果按显式请求类型恢复读取和写入确认。
        return when (value.stringOrNull("kind")) {
            "success" -> ToolResult.Success(
                data = value.getAsJsonObject("data").deepCopy(),
                writeDisposition = value["writeDisposition"]?.asString?.let(ToolWriteDisposition::valueOf),
                truncated = value["truncated"].asBoolean,
                nextCursor = value["nextCursor"]?.asString,
                textOffset = value.optionalInt("textOffset"),
                nextOffset = value.optionalInt("nextOffset"),
            )

            "recoverable_error" -> ToolResult.RecoverableError(
                code = requireNotNull(errorCode(value)) { "Missing tool error code" },
                hint = value["hint"]?.asString,
                httpStatus = value.optionalInt("httpStatus"),
            )

            "fatal_error" -> ToolResult.FatalError(requireNotNull(errorCode(value)) { "Missing tool error code" })
            "awaiting_user" -> ToolResult.AwaitingUser(
                value["question"].asString,
                value.getAsJsonArray("options").map { it.asString },
                ToolUserRequestKind.valueOf(value["requestKind"].asString),
                value.getAsJsonObject("details").deepCopy(),
            )

            else -> error("Unsupported tool result kind")
        }
    }

    private fun textLength(value: JsonElement): Int = when {
        value.isJsonObject -> value.asJsonObject.entrySet().sumOf { textLength(it.value) }
        value.isJsonArray -> value.asJsonArray.sumOf(::textLength)
        value.isJsonPrimitive && value.asJsonPrimitive.isString -> value.asString.length
        else -> 0
    }
}
