package me.kafuuneko.rpclient.libs.prompt.tool

import me.kafuuneko.rpclient.libs.search.SearchTextCodec

/** 聊天检索工具的模型说明与参数契约，文本不参与宏展开。 */
object ChatToolPrompts {
    val SearchChat = ToolPromptSpec(
        description = "Search only committed text in the current conversation. Returned cursors must be passed unchanged.",
        parameters = objectSchema(
            "query" to string(min = 1, max = SearchTextCodec.MAX_QUERY_POINTS).copy(
                description = "Search text, limited to ${SearchTextCodec.MAX_QUERY_POINTS} Unicode code points after normalization.",
            ),
            "cursor" to string(
                1,
                2000
            ).copy(description = "Opaque continuation returned as nextCursor. Pass it unchanged."),
            required = setOf("query"),
        ),
    )

    val ReadSummary = ToolPromptSpec(
        description = "Read the latest saved summary of this conversation. Pass nextOffset as offset to continue.",
        parameters = objectSchema("offset" to integer(0).copy(description = "Character offset from the previous page.")),
    )

    val ReadMessages = ToolPromptSpec(
        description = "Read recent committed messages (default 5), page backwards with before_message_id, or read a message_id with optional neighbouring context. Text is paged; IDs from another conversation are rejected.",
        parameters = objectSchema(
            "message_id" to integer(1).copy(description = "ID of a committed message in this conversation."),
            "context" to integer(
                0,
                5
            ).copy(description = "Number of neighbours to read on each side of the message."),
            "before_message_id" to integer(1).copy(description = "Read the preceding messages, excluding this ID."),
            "limit" to integer(1, 10).copy(description = "Maximum number of results to return."),
            "offset" to integer(0).copy(description = "Zero-based offset. Pass nextOffset from the previous page."),
        ),
    )

}
