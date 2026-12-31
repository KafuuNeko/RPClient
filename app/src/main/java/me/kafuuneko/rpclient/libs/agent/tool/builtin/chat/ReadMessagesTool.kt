package me.kafuuneko.rpclient.libs.agent.tool.builtin.chat

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.textPage
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.libs.agent.tool.longArgument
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
        // 在选择窗口前检查全部数字参数，避免定位读取掩盖无效的续页主键。
        val offset = arguments.intArgument("offset") ?: 0
        val id = arguments.longArgument("message_id")
        val before = arguments.longArgument("before_message_id")
        val limit = arguments.intArgument("limit") ?: 5
        val radius = arguments.intArgument("context") ?: 0
        val messages = if (id == null) {
            mData.recentMessages(context, before, limit)
        } else {
            mData.messageWindow(
                context.token.conversation,
                id,
                radius,
                excludedMessageId = context.token.replacingMessageId
            )
        }
        // 定位窗口和最近窗口共用历史快照里的发言者名。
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
            offset,
            "messageId",
            id ?: messages.lastOrNull()?.id ?: 0L
        )
    }
}
