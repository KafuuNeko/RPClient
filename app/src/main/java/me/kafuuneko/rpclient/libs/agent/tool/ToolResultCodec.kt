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

    /** 判断已编码的工具结果是否表示执行成功。 */
    fun isSuccess(encoded: JsonObject): Boolean = encoded["kind"]?.asString == "success"

    /** 判断已编码的工具结果是否为可恢复错误，可选同时匹配指定错误码。 */
    fun isRecoverableError(encoded: JsonObject, code: String? = null): Boolean =
        encoded["kind"]?.asString == "recoverable_error" &&
            (code == null || encoded["code"]?.asString == code)

    /** 读取已编码错误结果中的稳定诊断码，成功结果返回空。 */
    fun errorCode(encoded: JsonObject): String? = encoded["code"]?.asString

    /** 判断已编码结果是否声明了可按字符续读的文本页偏移。 */
    fun isTextPage(encoded: JsonObject): Boolean = encoded.has("textOffset")

    /** 读取可续读文本页中的当前正文片段，非文本页返回空。 */
    fun textPageContent(encoded: JsonObject): String? =
        if (isTextPage(encoded)) encoded.getAsJsonObject("data")?.get("text")?.asString else null

    /** 返回移除修正提示后的结果副本，供最低正文预算试算压缩错误占位。 */
    fun stripHint(encoded: JsonObject): JsonObject = encoded.deepCopy().apply { remove("hint") }

    /**
     * 裁剪成功结果的数据体并保留截断标记，非成功或已空载荷原样返回。
     *
     * @param encoded 已编码的工具结果 JSON。
     * @return 精简数据体后的结果对象。
     */
    fun withoutPayload(encoded: JsonObject): JsonObject {
        if (!isSuccess(encoded)) return encoded
        if (encoded.getAsJsonObject("data").size() == 0) return encoded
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
     */
    fun limitTextPage(result: JsonObject, limit: Int): JsonObject {
        // 缩短正文时同步修正游标，避免后续读取跳过被裁剪的内容。
        val offset = result["textOffset"]?.asInt ?: return result
        val data = result.getAsJsonObject("data")
        val text = data["text"].asString
        if (text.length <= limit) return result
        val end = if (limit > 0 && text[limit].isLowSurrogate()) limit - 1 else limit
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
     */
    fun decode(value: JsonObject): ToolResult {
        // 等待用户的结果按显式请求类型恢复读取和写入确认。
        return when (value["kind"].asString) {
            "success" -> ToolResult.Success(
                value.getAsJsonObject("data").deepCopy(),
                value["writeDisposition"]?.asString?.let(ToolWriteDisposition::valueOf),
                value["truncated"].asBoolean,
                value["nextCursor"]?.asString,
                value["textOffset"]?.asInt,
                nextOffset = value["nextOffset"]?.asInt,
            )

            "recoverable_error" -> ToolResult.RecoverableError(
                value["code"].asString,
                value["hint"]?.asString,
                value["httpStatus"]?.asInt,
            )

            "fatal_error" -> ToolResult.FatalError(value["code"].asString)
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
