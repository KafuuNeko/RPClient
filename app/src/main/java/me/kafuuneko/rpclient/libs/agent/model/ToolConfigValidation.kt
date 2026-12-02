package me.kafuuneko.rpclient.libs.agent.model

import com.google.gson.JsonObject

/**
 * 工具配置校验失败的结构化异常，保留固定错误码供页面映射到具体本地化文案。
 */
class ToolConfigValidationException(
    val code: String,
    message: String,
) : IllegalArgumentException(message)

/** 校验配置约束并在失败时抛出带稳定错误码的异常。 */
internal fun requireConfig(condition: Boolean, code: String, message: String) {
    if (!condition) throw ToolConfigValidationException(code, message)
}

internal fun parseToolConfig(raw: String): JsonObject {
    // 限制大小与嵌套深度，并将原生解析错误归一化为结构化配置校验异常。
    return try {
        val parsed = AgentJson.parse(raw, maxBytes = 256 * 1024, maxDepth = 40)
        requireConfig(parsed.isJsonObject, ToolErrorCode.INVALID_JSON, "Expected JSON object")
        parsed.asJsonObject
    } catch (error: ToolConfigValidationException) {
        throw error
    } catch (error: Exception) {
        throw ToolConfigValidationException(
            ToolErrorCode.INVALID_JSON,
            error.message ?: "Invalid JSON"
        )
    }
}
