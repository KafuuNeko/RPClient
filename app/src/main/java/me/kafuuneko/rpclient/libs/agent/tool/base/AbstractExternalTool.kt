package me.kafuuneko.rpclient.libs.agent.tool.base

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig

/** 不含会话身份的外部请求计划，凭据只在派发时读取。 */
data class ExternalRequestPlan(
    val destinationHost: String,
    val parameterSummary: JsonObject,
    val execute: suspend () -> ToolResult,
)

/** 外部家族按冻结执行性质包装动作，确认与重试始终由执行器决定。 */
abstract class AbstractExternalTool(config: EffectiveToolConfig, availability: ToolAvailability) :
    AbstractAgentTool(config, availability) {
    /**
     * 将通过校验的调用封装为可由执行器统一调度的动作。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 明确区分外发读取与外部写入的动作。
     */
    final override suspend fun createAction(
        context: ToolExecutionContext,
        arguments: JsonObject
    ): ToolAction {
        // 先规划无会话上下文的请求，再严格按冻结执行性质封装对应外发动作。
        val plan = planRequest(
            arguments = arguments,
            allowPrivateNetworkAccess = context.allowPrivateNetworkAccess
        )
        return when (definition.effect) {
            ToolEffect.ReadOnly -> ToolAction.ExternalRead(
                destinationHost = plan.destinationHost,
                parameterSummary = plan.parameterSummary,
                execute = plan.execute
            )

            ToolEffect.ExternalWrite -> ToolAction.ExternalWrite(
                destinationHost = plan.destinationHost,
                parameterSummary = plan.parameterSummary,
                execute = plan.execute
            )

            else -> error("Invalid external tool effect")
        }
    }

    /**
     * 固定确认时使用的目标和参数，网络请求留到派发阶段。
     *
     * @param arguments 此次调用的结构化参数。
     * @param allowPrivateNetworkAccess 是否允许动态地址访问本机与局域网。
     * @return 无上下文请求规划，禁止在准备阶段派发 HTTP。
     */
    protected abstract suspend fun planRequest(
        arguments: JsonObject,
        allowPrivateNetworkAccess: Boolean
    ): ExternalRequestPlan
}
