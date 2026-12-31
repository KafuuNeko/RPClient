package me.kafuuneko.rpclient.libs.prompt.tool

import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema

/** 剧情工具的模型说明与参数契约，文本不参与宏展开。 */
object SceneToolPrompts {
    val GetSceneState = ToolPromptSpec(
        description = "Read current scene state plus this run's proposed changes, with an optimistic revision number. Large states return canonical JSON text. Continue with nextOffset as offset. If revision changes, restart at offset 0.",
        parameters = objectSchema(
            "offset" to integer(0).copy(description = "Character offset from nextOffset. Restart at 0 if revision changes."),
        ),
    )

    private const val DOMAIN_SCHEMA =
        "location and time: strings up to 500 characters. inventory.<key>: object with required string name, optional nonnegative quantity, string notes/owner, and boolean equipped. " +
            "goals.<key>: object with required string title, optional string status and notes only. presentCharacters: array of names. relationships: keyed attitudes or notes. attributes: one nested object level; leaves are scalars or short string arrays. custom: up to three nested levels."

    val UpdateSceneState = ToolPromptSpec(
        description = "Stage scene changes with the final reply. $DOMAIN_SCHEMA Use either value or value_json. Omit both or use JSON null to delete a path.",
        parameters = objectSchema(
            "expectedRevision" to integer(0).copy(
                description = "Optional revision from the scene prefix or get_scene_state. Defaults to the latest staged revision.",
            ),
            "sourceMessageId" to integer(0).copy(
                description = "Optional visible message ID in this conversation, including NPC replies. Omit or use 0 for this reply.",
            ),
            "evidence" to string(1, 1000).copy(
                description = "Optional short explanation of the source.",
            ),
            "changes" to ToolSchema(
                ToolSchema.Type.Array,
                description = """Atomic batch. Examples: [{"path":["time"],"value":"noon"},{"path":["inventory","lamp"],"value":{"name":"Lamp"}}]. On rejection, fix the error and resend the full batch.""",
                minItems = 1,
                maxItems = 30,
                items = objectSchema(
                    "path" to ToolSchema(
                        ToolSchema.Type.Array,
                        description = "path[0] must be exactly one of: ${SceneStateCodec.domainNames}. Set location, time and presentCharacters as whole values. Use separate keys for nested fields, e.g. [\"inventory\",\"lamp\",\"quantity\"].",
                        minItems = 1,
                        maxItems = 5,
                        items = string(1, 100).copy(pattern = """^[^\x00-\x1F\x7F-\x9F]+$"""),
                    ),
                    "value" to ToolSchema(
                        ToolSchema.Type.Any,
                        description = "New JSON value for this path."
                    ),
                    "value_json" to string(
                        1,
                        4000
                    ).copy(description = "Alternative JSON-encoded value."),
                    required = setOf("path"),
                ),
            ),
            required = setOf("changes"),
        ),
    )

}
