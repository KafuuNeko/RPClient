package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.math.BigDecimal
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException

/** 只在转换为本地定宽整数时检查范围，外部工具的 JSON 整数仍按原精度透传。 */
private inline fun <T : Number> JsonElement.exactIntegerOrNull(convert: BigDecimal.() -> T): T? {
    if (!isJsonPrimitive || !asJsonPrimitive.isNumber) return null
    return try {
        asBigDecimal.convert()
    } catch (_: ArithmeticException) {
        null
    } catch (_: NumberFormatException) {
        null
    }
}

/** 仅接受能精确表示为 Long 的 JSON 数值，供本地引用与持久化提案共用。 */
internal fun JsonElement.exactLongOrNull(): Long? = exactIntegerOrNull(BigDecimal::longValueExact)

/** 仅接受能精确表示为 Int 的 JSON 数值，避免分页时低位截断。 */
internal fun JsonElement.exactIntOrNull(): Int? = exactIntegerOrNull(BigDecimal::intValueExact)

/**
 * 读取本地工具的主键或修订号，仅缺省参数允许调用方采用默认值。
 * @param key 工具参数名。
 * @return 精确的整数或缺省时的空值。
 * @throws ToolPreparationException 已提供的参数不能无损转换为 Long。
 */
internal fun JsonObject.longArgument(key: String): Long? = get(key)?.let {
    it.exactLongOrNull() ?: throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
}

/**
 * 读取本地分页、数量或等待参数，拒绝把非法参数当作缺省值。
 * @param key 工具参数名。
 * @return 精确的整数或缺省时的空值。
 * @throws ToolPreparationException 已提供的参数不能无损转换为 Int。
 */
internal fun JsonObject.intArgument(key: String): Int? = get(key)?.let {
    it.exactIntOrNull() ?: throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
}
