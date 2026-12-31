package me.kafuuneko.rpclient.libs.prompt.tool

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
        "location/time: strings up to 500 characters. inventory.<key>: object with required string name, optional nonnegative quantity, string notes/owner, and boolean equipped. " +
            "goals.<key>: object with required string title, optional string status and notes only. presentCharacters: array of names. relationships: keyed attitudes or notes. attributes: one nested object level; leaves are scalars or short string arrays. custom: up to three nested levels."

    val UpdateSceneState = ToolPromptSpec(
        description = "Stage scene changes with the final reply. $DOMAIN_SCHEMA Use value or value_json. Omit both or use JSON null to delete a path.",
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
                description = "Ordered path updates.",
                minItems = 1,
                maxItems = 30,
                items = objectSchema(
                    "path" to ToolSchema(
                        ToolSchema.Type.Array,
                        description = "Keys from the scene domain to the field.",
                        minItems = 1,
                        maxItems = 5,
                        items = string(1, 100),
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
