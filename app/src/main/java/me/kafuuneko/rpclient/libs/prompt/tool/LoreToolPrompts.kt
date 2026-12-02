package me.kafuuneko.rpclient.libs.prompt.tool


/** 世界书工具的模型说明与参数契约，文本不参与宏展开。 */
object LoreToolPrompts {
    val SearchLore = ToolPromptSpec(
        description = "Use an empty query to browse the paged catalog, or enter multiple search terms. Search enabled lore entries for this conversation. Returns IDs and short excerpts; pass nextOffset as offset to continue.",
        parameters = searchSchema(),
    )

    val ReadLoreEntry = ToolPromptSpec(
        description = "Read an enabled lore entry by ID. Text pages preserve the original content; pass nextOffset as offset to continue.",
        parameters = objectSchema(
            "id" to integer(1).copy(description = "ID returned by search_lore."),
            "offset" to integer(0).copy(description = "Zero-based offset. Pass nextOffset from the previous page."),
            required = setOf("id"),
        ),
    )

}
