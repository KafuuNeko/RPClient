package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException

/** 严格解析原始参数，执行器与手工测试共享相同的结构校验边界。 */
object ToolInputParser {
    private val mIdentifier = Regex("[A-Za-z][A-Za-z0-9_]{0,23}")

    /**
     * 仅接受符合工具契约的调用参数。
     *
     * @param raw 模型提供的原始参数 JSON。
     * @param schema 工具参数的结构约束。
     * @return 未合并默认值的独立参数对象；非法输入抛出稳定准备错误。
     */
    fun parse(raw: String, schema: ToolSchema): JsonObject {
        val value = try {
            AgentJson.parse(raw).asJsonObject
        } catch (_: Exception) {
            throw ToolPreparationException(
                ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                "Expected valid JSON object"
            )
        }
        val violations = ToolSchemaValidator.validate(schema, value)
        if (violations.isNotEmpty()) {
            // 路径由契约提供，未知参数只报告父级路径。
            val hint = violations.take(5).joinToString("; ") { describe(schema, it) }
            throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS, hint)
        }
        return value
    }

    /** 只列出契约中的短枚举标识，不拼接模型传来的值或远端自由文本。 */
    private fun describe(schema: ToolSchema, violation: ToolSchemaViolation): String {
        val rule = "${violation.path}:${violation.code}"
        if (violation.code != "enum") return rule
        val property = schema.properties[violation.path.removePrefix("$.")] ?: return rule
        val options = property.enumValues ?: return rule
        if (options.size > 8 || property.type != ToolSchema.Type.String) return rule
        val names = options.map { option ->
            if (!option.isJsonPrimitive || !mIdentifier.matches(option.asString)) return rule
            option.asString
        }
        return "$rule (use ${names.joinToString()})"
    }
}
