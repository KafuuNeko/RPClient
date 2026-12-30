package me.kafuuneko.rpclient.libs.agent.tool

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryOperation
import me.kafuuneko.rpclient.utils.jsonObject

/** 外部联网读/写确认卡的结构化展示载荷。 */
data class ExternalConfirmationDetails(
    val toolName: String? = null,
    val destinationHost: String? = null,
    val parameters: List<Pair<String, String>> = emptyList(),
)

/** 记忆范围提升确认卡的结构化展示载荷。 */
data class MemoryPromotionDetails(
    val targetName: String,
    val targetId: Long?,
    val personaName: String?,
    val personaId: Long?,
    val excerpt: String,
    val truncated: Boolean,
    val totalLength: Int,
)

/**
 * 用户确认载荷在 [ToolResult.AwaitingUser.details] 上的强类型编解码边界。
 * - 统一外部联网确认与记忆提升确认的字段契约，消除执行器、记忆服务与展示层之间的重复字符串硬编码。
 * - 保持既有检查点 JSON 字段不变，兼容升级前挂起的确认卡片。
 */
object ToolConfirmationDetailsCodec {
    private val RESERVED_DETAIL_KEYS = setOf(
        "operation",
        "toolName",
        "destinationHost",
        "parameters",
        "targetName",
        "targetId",
        "personaName",
        "personaId",
        "totalLength",
        "truncated",
    )

    /**
     * 将外部调用的参数截断为有界确认摘要，字符串参数保持原文避免二次引号转义。
     *
     * @param toolName 展示给用户的工具名称。
     * @param destinationHost 目标主机名。
     * @param arguments 此次调用的结构化参数。
     * @return 有界的外部调用确认载荷。
     */
    fun fromExternalArguments(
        toolName: String,
        destinationHost: String,
        arguments: JsonObject,
    ): ExternalConfirmationDetails {
        // 确认卡仅展示有限条目的截断键值，字符串保持原文避免二次引号转义。
        val parameters = arguments.entrySet().take(20).map { (name, value) ->
            val preview = if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                value.asString
            } else {
                value.toString()
            }
            name.take(100) to preview.take(250)
        }
        return ExternalConfirmationDetails(
            toolName = toolName,
            destinationHost = destinationHost,
            parameters = parameters,
        )
    }

    /** 将外部联网确认模型编码为可持久化的 JSON 详情对象。 */
    fun encodeExternal(details: ExternalConfirmationDetails): JsonObject = JsonObject().apply {
        details.toolName?.let { addProperty("toolName", it) }
        details.destinationHost?.let { addProperty("destinationHost", it) }
        add(
            "parameters",
            JsonObject().apply {
                details.parameters.forEach { (key, value) -> addProperty(key, value) }
            }
        )
    }

    /** 从确认详情 JSON 中解码外部联网确认信息。 */
    fun decodeExternal(raw: JsonObject): ExternalConfirmationDetails {
        val toolName = raw.primitiveString("toolName")?.takeIf(String::isNotBlank)
        val host = raw.primitiveString("destinationHost")?.takeIf(String::isNotBlank)
        val parameters = raw["parameters"]?.takeIf { it.isJsonObject }?.asJsonObject
            ?.entrySet()
            ?.map { (key, value) ->
                val text = if (value.isJsonPrimitive) value.asString else value.toString()
                key to text
            }
            .orEmpty()
        return ExternalConfirmationDetails(
            toolName = toolName,
            destinationHost = host,
            parameters = parameters,
        )
    }

    /** 将记忆范围提升确认模型编码为可持久化的 JSON 详情对象。 */
    fun encodePromotion(details: MemoryPromotionDetails): JsonObject = jsonObject(
        "operation" to MemoryOperation.Promote.id,
        "targetName" to details.targetName,
        "targetId" to details.targetId,
        "personaName" to details.personaName,
        "personaId" to details.personaId,
        "excerpt" to details.excerpt,
        "truncated" to details.truncated,
        "totalLength" to details.totalLength,
    )

    /** 从确认详情 JSON 中解码记忆范围提升信息，非记忆提升确认时返回空。 */
    fun decodePromotion(raw: JsonObject): MemoryPromotionDetails? {
        if (raw.primitiveString("operation") != MemoryOperation.Promote.id) return null
        return MemoryPromotionDetails(
            targetName = raw.primitiveString("targetName").orEmpty(),
            targetId = raw.primitiveString("targetId")?.toLongOrNull(),
            personaName = raw.primitiveString("personaName"),
            personaId = raw.primitiveString("personaId")?.toLongOrNull(),
            excerpt = raw.primitiveString("excerpt").orEmpty(),
            truncated = raw.primitiveString("truncated").toBoolean(),
            totalLength = raw.primitiveString("totalLength")?.toIntOrNull() ?: 0,
        )
    }

    /**
     * 提取未归入结构化确认字段的附加说明文本，供自定义本地确认展示。
     *
     * @param raw 原始确认详情 JSON。
     * @param excludeExcerpt 结构化提升卡片已单独展示摘录时设为 true，避免重复呈现。
     * @return 拼接后的附加说明文本。
     */
    fun extraDetailsText(raw: JsonObject, excludeExcerpt: Boolean): String =
        raw.entrySet()
            .filter { it.key !in RESERVED_DETAIL_KEYS && (!excludeExcerpt || it.key != "excerpt") }
            .joinToString("\n") { entry ->
                val value = entry.value
                if (value.isJsonPrimitive) value.asString else value.toString()
            }

    private fun JsonObject.primitiveString(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString
}
