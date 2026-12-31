package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.textPage
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.libs.agent.tool.longArgument

/** read_memory 的领域读取实现，结果与重试由统一执行器管理。 */
class ReadMemoryTool(config: EffectiveToolConfig, private val mMemory: MemoryWriteService) :
    AbstractReadTool(config) {
    /**
     * 读取当前发言者可见的记忆及本轮提案。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前授权范围内的有界结果。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val offset = arguments.intArgument("offset") ?: 0
        // 优先按提案 ID 定位未提交预览，否则按表与主键匹配可见记忆。
        val entry = if (arguments.has("proposalId")) {
            // 主键即使不参与提案定位也不能溢出，只有按主键查询时才要求表名。
            arguments.longArgument("memoryId")
            val proposalId = arguments["proposalId"]?.takeUnless { it.isJsonNull }?.asString
                ?: return ToolResult.RecoverableError(ToolErrorCode.MEMORY_NOT_VISIBLE)
            mMemory.memoryView(context).firstOrNull { it.proposalId == proposalId }
        } else {
            val target = parseMemoryRefOrNull(arguments)
                ?: return ToolResult.RecoverableError(
                    ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                    "Provide table and memoryId together, or proposalId for a staged memory."
                )
            mMemory.memoryView(context).firstOrNull { it.ref == target }
        } ?: return ToolResult.RecoverableError(ToolErrorCode.MEMORY_NOT_VISIBLE)
        // 按固定字符窗口分页返回正文，并附带当前提案与状态标记。
        val page = textPage(
            text = entry.body,
            offset = offset,
            idName = "revision",
            id = entry.revision,
        )
        return page.copy(
            data = page.data.apply {
                addProperty("proposed", entry.proposed)
                addProperty("status", entry.status.name)
            }
        )
    }
}
