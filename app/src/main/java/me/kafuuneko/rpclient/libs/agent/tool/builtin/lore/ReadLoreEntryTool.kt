package me.kafuuneko.rpclient.libs.agent.tool.builtin.lore

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.textPage
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.libs.agent.tool.longArgument

/** read_lore_entry 的领域读取实现，结果与重试由统一执行器管理。 */
class ReadLoreEntryTool(config: EffectiveToolConfig, private val mData: AgentLocalDataRepository) :
    AbstractReadTool(config) {
    /**
     * 仅在当前会话启用的世界书范围内查找指定条目。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前授权范围内的有界结果。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val id = arguments.longArgument("id")
            ?: return ToolResult.RecoverableError(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
        val offset = arguments.intArgument("offset") ?: 0
        val entry = mData.lore(context).firstOrNull { it.id == id }
            ?: return ToolResult.RecoverableError(ToolErrorCode.LORE_NOT_VISIBLE)
        return textPage(entry.content, offset, "id", entry.id)
    }
}
