package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractLocalWriteTool
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryOperation

/** 记忆写工具按目录选择具体操作并保持统一授权提交边界。 */
class MemoryWriteTool(
    config: EffectiveToolConfig,
    private val mMemory: MemoryWriteService,
    private val mOperation: MemoryOperation
) :
    AbstractLocalWriteTool(config) {
    /**
     * 将领域变更与实际提交分开，保留用户确认的机会。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 记忆领域校验后的写入或延后提案计划。
     */
    override suspend fun planChange(
        context: ToolExecutionContext,
        arguments: JsonObject
    ): LocalChangePlan =
        mMemory.planChange(context, arguments, mOperation)
}
