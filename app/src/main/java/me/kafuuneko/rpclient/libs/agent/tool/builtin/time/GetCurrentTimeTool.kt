package me.kafuuneko.rpclient.libs.agent.tool.builtin.time

import com.google.gson.JsonObject
import java.time.DateTimeException
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.utils.jsonObject

/** 从同一时刻生成全部时间字段，避免跨午夜读到不同日期。 */
class GetCurrentTimeTool(config: EffectiveToolConfig) : AbstractReadTool(config) {
    /**
     * 按指定时区读取设备时钟，非法时区允许模型更正。
     * @param context 由执行器提供的调用上下文。
     * @param arguments 可选时区，缺省时沿用设备设置。
     * @return 同一时刻的当地日期、时间、星期、时区及偏移。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        // 清理可选时区首尾空白，避免模型误带空格时产生无谓重试。
        val zone = try {
            arguments["timezone"]?.asString?.trim()?.let { ZoneId.of(it) } ?: ZoneId.systemDefault()
        } catch (_: DateTimeException) {
            return ToolResult.RecoverableError(
                code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                hint = "Invalid time zone ID.",
            )
        }
        // 同一时区在夏令时切换前后可能具有不同偏移。
        val now = ZonedDateTime.now(zone).withNano(0)
        val date = now.toLocalDate().toString()
        val time = now.format(DateTimeFormatter.ISO_LOCAL_TIME)
        return ToolResult.Success(
            data = jsonObject(
                "datetime" to now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME),
                "date" to date,
                "time" to time,
                "weekday" to now.dayOfWeek.name,
                "timezone" to zone.id,
                "utc_offset" to now.offset.id,
            ),
            displaySummary = "$date $time (${zone.id})",
        )
    }
}
