package me.kafuuneko.rpclient.libs.agent.tool.builtin.time

import com.google.gson.JsonObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.utils.jsonObject

/** 在当前运行内串行挂起，协程取消时立即退出，不创建独立计时任务。 */
class WaitTool(config: EffectiveToolConfig) : AbstractReadTool(config) {
    /**
     * 在派发后复核可用时间，为结果落库和协程调度预留安全余量。
     *
     * @param context 执行器提供的单次调用时间预算。
     * @param arguments 已校验的整秒等待参数及可选原因。
     * @return 实际耗时，或可供模型调整等待时长的错误提示。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val seconds = arguments.intArgument("seconds")
            ?: return ToolResult.RecoverableError(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
        // 预留数据库事务与调度余量，避免临界时长触发外层致命超时。
        val available = (context.availableMillis - SAFETY_MARGIN_MILLIS).coerceAtLeast(0L) / 1000L
        if (seconds > available) {
            return ToolResult.RecoverableError(
                code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                hint = "Wait exceeds the time budget. At most $available whole seconds are available.",
            )
        }

        // 使用单调时钟计量耗时，等待结束后清空同轮网页页缓存以便重读最新状态。
        val start = System.nanoTime()
        delay(seconds * 1000L)
        val elapsed = (System.nanoTime() - start) / 1_000_000L
        currentCoroutineContext()[WebToolSession]?.clearPages()

        // 在任务进度中展示等待秒数及可选原因，跨轮回顾仓库仍排除该工具。
        val reason = arguments["reason"]?.asString?.trim()?.takeIf(String::isNotBlank)
        val summary = if (reason != null) "${reason.take(180)} · ${seconds}s" else "${seconds}s"
        return ToolResult.Success(
            data = jsonObject(
                "requested_seconds" to seconds,
                "elapsed_ms" to elapsed,
                "completed" to true,
            ),
            displaySummary = summary,
        )
    }

    private companion object {
        const val SAFETY_MARGIN_MILLIS = 1_000L
    }
}
