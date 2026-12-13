package me.kafuuneko.rpclient.libs.agent.tool.builtin.math

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.DiceNotation
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.utils.jsonObject

/** roll_dice 的领域读取实现，结果与重试由统一执行器管理。 */
class RollDiceTool(config: EffectiveToolConfig) : AbstractReadTool(config) {
    /**
     * 按本次调用的骰子表达式产生掷骰结果。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @return 当前授权范围内的有界结果。
     */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val notation = arguments["notation"].asString.filterNot(Char::isWhitespace)
        val result = DiceNotation.roll(notation)
        // 大骰池缩短点数清单，保留骰式、修正值和总计。
        val limit =
            if (result.rolls.toString().length + result.kept.toString().length > 195) 12 else Int.MAX_VALUE

        fun points(values: List<Int>) =
            values.joinToString(prefix = "[", postfix = "]", limit = limit, truncated = "…")
        return ToolResult.Success(
            jsonObject(
                "rolls" to JsonArray().apply { result.rolls.forEach(::add) },
                "kept" to JsonArray().apply { result.kept.forEach(::add) },
                "pools" to JsonArray().apply {
                    result.pools.forEach { pool ->
                        add(
                            jsonObject(
                                "notation" to pool.notation, "sign" to pool.sign,
                                "rolls" to JsonArray().apply { pool.rolls.forEach(::add) },
                                "kept" to JsonArray().apply { pool.kept.forEach(::add) })
                        )
                    }
                },
                "modifier" to result.modifier,
                "total" to result.total
            ),
            displaySummary = buildString {
                arguments["reason"]?.asString?.takeIf(String::isNotBlank)
                    ?.let { append(it).append(" · ") }
                append(notation).append(" → ").append(points(result.rolls))
                if (result.kept != result.rolls) append(" → ").append(points(result.kept))
                if (result.modifier > 0) append(" + ").append(result.modifier)
                else if (result.modifier < 0) append(" - ").append(-result.modifier)
                append(" = ").append(result.total)
            }
        )
    }
}
