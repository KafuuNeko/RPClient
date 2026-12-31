package me.kafuuneko.rpclient.libs.prompt.tool

import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.memory.MemoryKind

/** 记忆工具的模型说明与参数契约，文本不参与宏展开。 */
object MemoryToolPrompts {
    val SearchMemory = ToolPromptSpec(
        description = "Use an empty query to browse the paged catalog, or enter multiple search terms. Search visible character, conversation and speaker-private memories. Proposed writes are marked and have no permanent ID yet.",
        parameters = searchSchema(),
    )

    val ReadMemory = ToolPromptSpec(
        description = "Use table and memoryId together for a saved memory, or proposalId for a staged one. Inherited memories are read-only.",
        parameters = objectSchema(
            "memoryId" to integer(1).copy(description = "ID returned by search_memory."),
            "table" to tableSchema().copy(description = "Memory scope returned by search_memory."),
            "proposalId" to string(
                1,
                128
            ).copy(description = "ID of a change proposed in this run."),
            "offset" to integer(0).copy(description = "Zero-based offset. Pass nextOffset from the previous page."),
        ),
    )

    val UpsertMemory = ToolPromptSpec(
        description = "Stage one memory. Create with body and kind, e.g. {\"body\":\"Prefers tea.\",\"kind\":\"preference\"}. To revise, also copy memoryId, table and revision (as expectedRevision) from the existing entry. Group memories default to shared.",
        parameters = memoryWriteSchema("upsert_memory"),
    )

    val InvalidateMemory = ToolPromptSpec(
        description = "Invalidate a conversation memory using evidence, preserving its history. Does not physically delete the memory.",
        parameters = memoryWriteSchema("invalidate_memory"),
    )

    val PromoteMemoryScope = ToolPromptSpec(
        description = "Promote a visible conversation memory to this speaker's character memory. Requires explicit user confirmation unless policy permits non-event, non-relationship promotion.",
        parameters = memoryWriteSchema("promote_memory_scope"),
    )

    /**
     * 按记忆操作选择正文、证据和版本约束，限制模型可提交的字段。
     * @param name 记忆写工具的名称。
     * @return 对应操作的参数定义。
     */
    private fun memoryWriteSchema(name: String): ToolSchema {
        // 先组装所有记忆写工具共用的身份定位、乐观版本与逐字证据参数。
        val isUpsert = name == "upsert_memory"
        val properties = linkedMapOf(
            "memoryId" to integer(1).copy(
                description = if (isUpsert) {
                    "Existing memory ID to update. Omit when creating a new memory."
                } else {
                    "Target conversation memory ID returned by search_memory or read_memory."
                },
            ),
            "table" to tableSchema().copy(
                enumValues = listOf(JsonPrimitive("Chat"), JsonPrimitive("Group")),
                description = if (isUpsert) {
                    "Existing memory table (Chat or Group; Character is read-only). Omit when creating a new memory."
                } else {
                    "Target memory table (Chat or Group; Character is read-only)."
                },
            ),
            "expectedRevision" to integer(0).copy(
                description = if (isUpsert) {
                    "Use revision from the latest memory preview. Omit when creating a new memory."
                } else {
                    "Use revision from search_memory or read_memory."
                },
            ),
            "sourceMessageId" to integer(0).copy(
                description = "Optional visible user or character message ID in this conversation. Omit or use 0 to anchor to this reply.",
            ),
            "evidence" to string(1, 1000).copy(
                description = "Optional short explanation or excerpt for the player.",
            ),
        )
        // 仅新增与更正操作需要写入正文和分类，失效与范围提升只引用原记录。
        if (isUpsert) {
            properties["body"] = string(1, 4000).copy(
                description = "Concise, durable memory content to store.",
            )
            properties["kind"] = string(1, 20).copy(
                description = "One exact, lowercase category.",
                enumValues = MemoryKind.entries.map { JsonPrimitive(it.name) },
            )
        }
        if (isUpsert) properties["visibility"] = string(1, 7).copy(
            description = "Visibility of a new memory. Shared is the default, private limits it to the current speaker. Updates preserve existing visibility.",
            enumValues = listOf(JsonPrimitive("shared"), JsonPrimitive("private")),
        )
        val required = if (isUpsert) {
            setOf("body", "kind")
        } else {
            setOf("memoryId", "table", "expectedRevision")
        }
        return ToolSchema(ToolSchema.Type.Object, properties = properties, required = required)
    }

}
