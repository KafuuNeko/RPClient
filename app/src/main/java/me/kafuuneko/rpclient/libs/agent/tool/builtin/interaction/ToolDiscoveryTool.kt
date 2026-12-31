package me.kafuuneko.rpclient.libs.agent.tool.builtin.interaction

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.intArgument

/** 内置和外部工具的发现入口，结果由统一工具账本保存与回放。 */
class ToolDiscoveryTool(
    config: EffectiveToolConfig,
    private val mDiscovery: ToolDiscovery,
) : AbstractReadTool(config) {
    /**
     * 从当前可见工具中查找与请求匹配的能力。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前策略中的一页工具名称和说明。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult =
        mDiscovery.search(
            arguments["query"].asString,
            arguments.intArgument("offset") ?: 0,
            context.externalCandidates
        )
}
