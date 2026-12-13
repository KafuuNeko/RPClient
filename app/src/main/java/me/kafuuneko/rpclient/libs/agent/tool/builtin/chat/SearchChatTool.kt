package me.kafuuneko.rpclient.libs.agent.tool.builtin.chat

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.search.SearchEngineKind

/** search_chat 的领域读取实现，结果与重试由统一执行器管理。 */
class SearchChatTool(config: EffectiveToolConfig, private val mData: AgentLocalDataRepository) :
    AbstractReadTool(config) {
    /**
     * 按会话边界和检索游标读取一页消息命中结果。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前授权范围内的有界结果。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        // 检索游标与会话范围绑定，不能借用另一会话的位置继续读取。
        val cursor = arguments["cursor"]?.asString?.let { raw ->
            try {
                AgentJson.parse(raw).asJsonObject.also { value ->
                    listOf("revision", "phase", "time", "kind", "id", "sourceId").forEach { key ->
                        require(value[key]?.asString?.toLongOrNull() != null)
                    }
                    SearchEngineKind.valueOf(value["engine"].asString)
                    require(value["session"].asString.isNotBlank())
                }
            } catch (_: RuntimeException) {
                throw ToolPreparationException(
                    ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                    "Invalid search cursor"
                )
            }
        }
        return mData.searchChat(context, arguments["query"].asString, cursor)
    }
}
