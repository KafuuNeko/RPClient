package me.kafuuneko.rpclient.libs.agent.tool.builtin.math

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.RestrictedCalculator
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.utils.jsonObject

/** calculate 的领域读取实现，结果与重试由统一执行器管理。 */
class CalculateTool(config: EffectiveToolConfig) : AbstractReadTool(config) {
    /**
     * 在本地受限求值器中计算表达式。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前授权范围内的有界结果。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val expression = arguments["expression"].asString
        val value = RestrictedCalculator.calculate(expression)
        return ToolResult.Success(
            jsonObject("value" to value),
            displaySummary = (if (expression.length <= 208) expression else expression.take(207) + "…") + " = " + value
        )
    }
}
