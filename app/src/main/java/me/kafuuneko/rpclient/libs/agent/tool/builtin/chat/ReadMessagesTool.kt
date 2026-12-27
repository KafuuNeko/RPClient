package me.kafuuneko.rpclient.libs.agent.tool.builtin.chat

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.textPage
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.prompt.PromptLocalImageResolver
import me.kafuuneko.rpclient.utils.stripThinkBlocks

/** read_messages 的领域读取实现，结果与重试由统一执行器管理。 */
class ReadMessagesTool(config: EffectiveToolConfig, private val mData: AgentLocalDataRepository) :
    AbstractReadTool(config) {
    /**
     * 按会话边界读取消息窗口，限制单次暴露的历史范围。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前授权范围内的有界结果。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        // 定位窗口和最近窗口共用历史快照里的发言者名。
        val id = arguments["message_id"]?.asLong
        val messages = if (id == null) mData.recentMessages(
            context,
            arguments["before_message_id"]?.asLong,
            arguments["limit"]?.asInt ?: 5
        ) else mData.messageWindow(
            context.token.conversation,
            id,
            arguments["context"]?.asInt ?: 0,
            excludedMessageId = context.token.replacingMessageId
        )
        val names = mData.macros(context)
        val imageSlots = mData.imageSlots(context.token.conversation, messages.map { it.id })
        val text = messages.joinToString("\n\n") { message ->
            val author = message.speaker ?: names[if (message.user) "user" else "char"].orEmpty()
            val slots = imageSlots[message.id].orEmpty()
            val body = if (context.includeThinkInContext) {
                message.content
            } else {
                message.content.stripThinkBlocks()
            }
            // 主动翻页只能读取已有描述，不授权额外识图。没有描述时保留替代文字或缺项提示。
            val rendered = context.imageTemplates?.render(message.id, author, body, slots)
            val cleanContent = PromptLocalImageResolver.replaceLocalImagesWithPlaceholders(
                content = rendered ?: body,
                imageHashes = if (rendered == null) slots.map { it.hash } else emptyList(),
            )
            val attachments =
                if (rendered == null && slots.isNotEmpty()) "[image x${slots.size}]" else ""
            listOf("[" + message.id + " " + author + "]", cleanContent, attachments).filter(
                String::isNotBlank
            ).joinToString("\n")
        }
        return textPage(
            text,
            arguments["offset"]?.asInt ?: 0,
            "messageId",
            id ?: messages.lastOrNull()?.id ?: 0L
        )
    }
}
