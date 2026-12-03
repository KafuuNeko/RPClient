package me.kafuuneko.rpclient.libs.agent.tool.builtin.interaction

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig

/** 外部工具发现入口，结果由统一工具账本保存与回放。 */
class ToolDiscoveryTool(
    config: EffectiveToolConfig,
    private val mDiscovery: ToolDiscovery,
) : AbstractReadTool(config) {
    /** @return 当前策略中的一页工具名称和说明。 */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult =
        mDiscovery.search(
            arguments["query"].asString,
            arguments["offset"]?.asInt ?: 0,
            context.mcpCandidates
        )
}
