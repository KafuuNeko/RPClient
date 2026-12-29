package me.kafuuneko.rpclient.libs.agent.tool.builtin.time

import com.google.gson.JsonObject
import kotlinx.coroutines.delay
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.utils.jsonObject

/** 在当前运行内串行挂起，协程取消时立即退出，不创建独立计时任务。 */
class WaitTool(config: EffectiveToolConfig) : AbstractReadTool(config) {
    /**
     * 在派发后复核可用时间，给结果落库和协程调度留出余量。
     * @param context 执行器提供的单次调用时间预算。
     * @param arguments 已校验的整秒等待参数。
     * @return 实际耗时，或可供模型调整等待时长的错误提示。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val seconds = arguments["seconds"].asInt
        val available = (context.availableMillis - 500L).coerceAtLeast(0L) / 1000L
        if (seconds > available) {
            return ToolResult.RecoverableError(
                ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                "Wait exceeds the time budget. At most $available whole seconds are available.",
            )
        }

        // 使用单调时钟，避免用户修改系统时间导致耗时为负。
        val start = System.nanoTime()
        delay(seconds * 1000L)
        val elapsed = (System.nanoTime() - start) / 1_000_000L
        return ToolResult.Success(
            jsonObject("requested_seconds" to seconds, "elapsed_ms" to elapsed, "completed" to true)
        )
    }
}
