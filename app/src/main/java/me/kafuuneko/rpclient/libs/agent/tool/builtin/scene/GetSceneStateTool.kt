package me.kafuuneko.rpclient.libs.agent.tool.builtin.scene

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.intArgument

/** 读取当前剧情与本轮提案叠加预览，不直接访问 Room。 */
class GetSceneStateTool(config: EffectiveToolConfig, private val mScene: SceneStateService) :
    AbstractReadTool(config) {
    /**
     * 读取当前剧情快照，为后续乐观更新提供修订依据。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 带乐观修订号的剧情预览。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val offset = arguments.intArgument("offset")
        return mScene.scene(context).toToolResult(offset)
    }
}
