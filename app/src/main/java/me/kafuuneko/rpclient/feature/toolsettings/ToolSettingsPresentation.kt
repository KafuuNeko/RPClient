package me.kafuuneko.rpclient.feature.toolsettings

import androidx.annotation.StringRes
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.compactSearchHit
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.connection.ToolAuthMode
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec

/** 根据参数 Schema 生成紧凑参数摘要列表供编辑器与测试框展示。 */
internal fun summarizeSchema(rawSchema: String): List<String> {
    val schema = runCatching { ToolSchemaCodec.decode(rawSchema) }.getOrNull() ?: return emptyList()
    return schema.properties.entries.take(12).map { (name, child) ->
        val mark = if (name in schema.required) "*" else ""
        "$name$mark (${child.type.name.lowercase()})"
    }
}

/** 根据工具参数 Schema 预生成可直接填写的测试参数 JSON 模板。 */
internal fun defaultTestArguments(rawSchema: String): String {
    val schema = runCatching { ToolSchemaCodec.decode(rawSchema) }.getOrNull() ?: return "{}"
    // 必要字段全部展示；仅有可选参数时提供少量示例，避免预填大型对象。
    val selectedKeys = if (schema.required.isNotEmpty()) {
        schema.properties.keys.filter { it in schema.required }
    } else {
        schema.properties.keys.take(3)
    }
    val sample = JsonObject()
    selectedKeys.forEach { key ->
        val prop = schema.properties[key] ?: return@forEach
        when (prop.type) {
            ToolSchema.Type.String -> sample.addProperty(
                key,
                if (key == "url") "https://example.com" else "",
            )

            ToolSchema.Type.Integer -> sample.addProperty(key, prop.minimum?.toLong() ?: 0L)
            ToolSchema.Type.Number -> sample.addProperty(key, prop.minimum ?: 0.0)
            ToolSchema.Type.Boolean -> sample.addProperty(key, false)
            ToolSchema.Type.Array -> sample.add(key, JsonArray())
            ToolSchema.Type.Object -> sample.add(key, JsonObject())
            ToolSchema.Type.Any, ToolSchema.Type.Null -> sample.add(key, null)
        }
    }
    return ToolConfigCodec.pretty(sample)
}

/** 为模板新建或复制的工具生成不与已有列表冲突的模型函数名。 */
internal fun suggestUniqueToolName(base: String, existing: Set<String>): String {
    if (base !in existing) return base
    var suffix = 2
    while (true) {
        val candidate = "${base.take(56)}_$suffix"
        if (candidate !in existing) return candidate
        suffix++
    }
}

/** 根据认证方式给出建议的默认认证头或查询参数名。 */
internal fun defaultAuthFieldName(authMode: String): String = when (authMode) {
    ToolAuthMode.Query -> "api_key"
    ToolAuthMode.ApiKey, ToolAuthMode.Header -> "X-API-Key"
    else -> "Authorization"
}

/** 将结构化配置校验异常映射为本地化提示资源，不向用户暴露内部异常原文。 */
@StringRes
internal fun validationErrorResource(error: Exception): Int {
    // 仅识别结构化工具配置错误码，未知异常统一回落为通用非法配置提示。
    val code = (error as? ToolConfigValidationException)?.code
    return when (code) {
        ToolErrorCode.INVALID_JSON -> R.string.tool_settings_error_invalid_json
        ToolErrorCode.INVALID_NAME -> R.string.tool_settings_error_invalid_name
        ToolErrorCode.DUPLICATE_NAME -> R.string.tool_settings_error_duplicate_name
        ToolErrorCode.INVALID_URL -> R.string.tool_settings_error_invalid_url
        ToolErrorCode.CREDENTIAL_IN_PLAIN_CONFIG -> R.string.tool_settings_error_plain_credential
        ToolErrorCode.ORIGIN_CHANGED -> R.string.tool_settings_error_origin_changed
        ToolErrorCode.EMPTY_HEADER_REPLACEMENT -> R.string.mcp_error_empty_header_replacement
        ToolErrorCode.INVALID_HEADERS, ToolErrorCode.INVALID_AUTH, ToolErrorCode.INVALID_METHOD, ToolErrorCode.INVALID_LIMITS ->
            R.string.tool_settings_error_invalid_connection

        ToolErrorCode.INVALID_SCHEMA -> R.string.tool_settings_error_invalid_schema
        ToolErrorCode.INVALID_SELECTOR -> R.string.tool_settings_invalid_css
        ToolErrorCode.INVALID_MAPPING -> R.string.tool_settings_error_invalid_mapping
        ToolErrorCode.CONNECTION_IN_USE_BODY_BINDING -> R.string.tool_settings_error_connection_body_conflict
        ToolErrorCode.MISSING_CONNECTION -> R.string.tool_settings_needs_configuration
        ToolErrorCode.INVALID_OVERRIDE -> R.string.tool_settings_error_invalid_override
        ToolErrorCode.INVALID_PACKAGE -> R.string.tool_settings_error_invalid_package
        ToolErrorCode.TOOL_CONTRACT_CHANGED -> R.string.tool_settings_test_changed
        ToolErrorCode.INVALID_TEST_ARGUMENTS -> R.string.tool_settings_error_invalid_test_args
        ToolErrorCode.INVALID_CREDENTIAL -> R.string.tool_settings_error_invalid_credential
        else -> R.string.tool_settings_invalid
    }
}

/**
 * 将工具测试返回的可恢复错误映射为本地化提示。
 * @param code 已结合实际派发状态判断的错误码。
 * @return 测试弹窗应展示的字符串资源。
 */
@StringRes
internal fun testErrorResource(code: String): Int {
    // 由测试调用器按实际派发状态判断结果是否明确，避免新错误码遗漏写入提示。
    return when (code) {
        ToolErrorCode.TOOL_OUTCOME_UNKNOWN -> R.string.tool_settings_test_write_unknown
        ToolErrorCode.HTTP_NEEDS_CONFIGURATION -> R.string.tool_settings_needs_configuration
        ToolErrorCode.HTTP_AUTH_REQUIRED -> R.string.tool_settings_test_auth_failed
        ToolErrorCode.HTTP_RATE_LIMITED -> R.string.tool_settings_test_rate_limited
        ToolErrorCode.HTTP_TIMEOUT -> R.string.tool_settings_test_timeout
        ToolErrorCode.HTTP_REMOTE_ERROR -> R.string.tool_settings_test_remote_error
        ToolErrorCode.HTTP_ADDRESS_BLOCKED, ToolErrorCode.HTTP_UNSAFE_REDIRECT, ToolErrorCode.HTTP_INVALID_URL, ToolErrorCode.HTTP_REDIRECT_LIMIT ->
            R.string.tool_settings_blocked

        ToolErrorCode.HTTP_RESPONSE_TOO_LARGE, ToolErrorCode.HTTP_ITEM_TOO_LARGE -> R.string.tool_settings_too_large
        ToolErrorCode.HTTP_MAPPING_MISSING, ToolErrorCode.HTTP_INVALID_MAPPING, ToolErrorCode.HTTP_INVALID_JSON, ToolErrorCode.HTTP_UNSUPPORTED_CONTENT ->
            R.string.tool_settings_mapping_failed

        else -> R.string.tool_settings_test_failed
    }
}

/**
 * 与搜索调度共用链接过滤和文本裁剪，只预览首批可用条目。
 * @param response 已收到的远端响应。
 * @param allowPrivate 当前策略是否允许本地地址。
 * @param isWrite 本次搜索是否通过写入方法发送。
 * @return 搜索预览或映射错误，已发送的写入沿用结果核对提示。
 */
internal fun searchPreview(
    response: ToolResult.Success,
    allowPrivate: Boolean,
    isWrite: Boolean = false
): ToolResult {
    // 远端已经返回结果，不能把本地过滤失败解释成写入未执行。
    val items = response.data.getAsJsonArray("items")
    val hits = items.mapNotNull {
        if (it.isJsonObject) compactSearchHit(it.asJsonObject, allowPrivate) else null
    }
    val httpStatus = HttpToolResultCodec.httpStatus(response)
    if (!items.isEmpty && hits.isEmpty()) return ToolResult.RecoverableError(
        code = if (isWrite) ToolErrorCode.TOOL_OUTCOME_UNKNOWN else ToolErrorCode.HTTP_MAPPING_MISSING,
        httpStatus = httpStatus,
    )
    // 只保留首批可展示的搜索条目，内部元数据不进入预览。
    val data = JsonObject().apply {
        HttpToolResultCodec.putHttpStatus(this, httpStatus)
        add("items", JsonArray().apply { hits.take(5).forEach { add(it) } })
    }
    return response.copy(data = data, truncated = response.truncated || hits.size > 5)
}

/** 预览只显示有界字段，不复制响应正文、游标和工具内部元数据。 */
internal fun previewRows(data: JsonObject): String {
    val items = data.getAsJsonArray("items") ?: return ""
    if (items.isEmpty) return "[]"
    return items.joinToString("\n\n") { row ->
        if (row.isJsonObject) row.asJsonObject.entrySet().joinToString("\n") { (name, value) ->
            name + "  " + if (value.isJsonPrimitive) value.asString else value.toString()
        } else row.toString()
    }
}
