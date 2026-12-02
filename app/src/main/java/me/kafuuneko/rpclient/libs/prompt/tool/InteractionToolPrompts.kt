package me.kafuuneko.rpclient.libs.prompt.tool

import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema

/** 用户提问工具的模型说明与参数契约，文本不参与宏展开。 */
object InteractionToolPrompts {
    val SearchTools = ToolPromptSpec(
        description = "Find configured external tools by purpose or name. Use an empty query to browse. Returned tools become callable with their schemas on the next turn.",
        parameters = objectSchema(
            "query" to string(0, 200).copy(description = "Tool name or task keywords."),
            "offset" to integer(
                0,
                1000
            ).copy(description = "Pass nextOffset to browse more matches."),
            required = setOf("query"),
        ),
    )

    val AskUser = ToolPromptSpec(
        description = "Ask the player only for an out-of-character decision, a pivotal choice, or a missing setting. Continue ordinary in-character dialogue directly.",
        parameters = objectSchema(
            "question" to string(
                1,
                2000
            ).copy(description = "Decision or missing detail only the player can supply."),
            "options" to ToolSchema(
                ToolSchema.Type.Array,
                description = "Optional short, distinct choices for the player.",
                items = string(1, 200),
                maxItems = 8,
            ),
            required = setOf("question"),
        ),
    )

}
