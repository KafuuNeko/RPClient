package me.kafuuneko.rpclient.libs.agent.tool

import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyValidator
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpAgentTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.rankToolResults
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 根据当前策略发现外部工具，并按模型已经收到的结果决定下一轮的契约。
 * - 内置工具和体积较小的外部工具目录继续直接声明。
 * - 发现结果只激活契约，执行器仍对真实调用复核权限和确认。
 */
class ToolDiscovery(
    private val mRuns: AgentRunRepository,
    private val mRegistry: () -> ToolRegistry,
) {
    /** 返回有界的可用工具索引，不读取调用参数、连接地址和凭据。 */
    internal suspend fun search(
        query: String,
        offset: Int,
        candidates: Map<String, String> = emptyMap()
    ): ToolResult.Success {
        // 目录更新或权限收紧后，查询只能看到当前仍获授权的外部工具。
        val registry = mRegistry()
        registry.refresh()
        val policy = mRuns.policy()
        val reviewed = AgentPolicyValidator.mcpGrants(policy)
        val matches = registry.available(mRuns.enabledTools(policy))
            .filter { tool ->
                val definition = tool.definition
                !definition.toolId.startsWith("mcp.") ||
                    (candidates[definition.toolId] == tool.digest &&
                        reviewed[definition.toolId] == definition.configurationDigest)
            }
            .filter { it.definition.external && it.handler.isEnabled() }
            .rankToolResults(query) {
                listOf(
                    it.definition.name,
                    it.definition.description,
                    (it.handler as? McpAgentTool)?.row?.name.orEmpty()
                )
            }
        val start = offset.coerceAtMost(matches.size)
        val results = matches.drop(start).take(MAX_ACTIVE_EXTERNAL)
        val next = (start + results.size).takeIf { it < matches.size }
        // 工具描述参与匹配，但结果只需提供简短说明供模型选择。
        return ToolResult.Success(
            data = jsonObject("tools" to jsonArray(results.map { tool ->
                jsonObject(
                    "name" to tool.definition.name,
                    "description" to tool.definition.description.take(160)
                )
            })),
            truncated = next != null,
            nextOffset = next,
        )
    }

    companion object {
        internal const val ID = "tool_search"
        private const val MAX_ACTIVE_EXTERNAL = 4
        private const val MAX_DIRECT_EXTERNAL_CHARS = 4_096

        /**
         * 将本次发现的目录收敛到实际可调用的工具，保留原目录的分页位置。
         * @param exchange 尚未发送给模型的工具交换。
         * @param names 下一次请求中真实声明的工具名。
         * @return 面向模型的交换，完整执行记录仍独立保留。
         */
        internal fun offeredResults(
            exchange: LLMToolExchange,
            names: Set<String>
        ): LLMToolExchange {
            if (exchange.turn.calls.none { it.name == ID }) return exchange
            val results = exchange.turn.calls.zip(exchange.results).map { (call, result) ->
                if (call.name != ID || result["kind"]?.asString != "success") return@map result
                val tools = result.getAsJsonObject("data").getAsJsonArray("tools")
                val offered = tools.filter { it.asJsonObject["name"].asString in names }
                if (offered.size == tools.size()) return@map result
                result.deepCopy().apply {
                    getAsJsonObject("data").apply {
                        add("tools", jsonArray(offered))
                        addProperty(
                            "note",
                            "Some matches are unavailable within the current permissions or context budget."
                        )
                    }
                }
            }
            return exchange.copy(results = results)
        }

        /** 小目录可直出，延迟目录只加入最近发现且仍获授权的契约。 */
        internal fun select(
            tools: List<RegisteredAgentTool>,
            history: List<LLMToolExchange>,
        ): List<RegisteredAgentTool> {
            val discovery = tools.firstOrNull { it.definition.toolId == ID }
            val direct = tools.filterNot { it == discovery || it.definition.external }
            val external = tools.filter { it.definition.external }
            val shouldDefer = discovery != null && (external.size > MAX_ACTIVE_EXTERNAL ||
                external.sumOf { it.snapshotJson.length } > MAX_DIRECT_EXTERNAL_CHARS)
            if (!shouldDefer) {
                if (discovery != null) return direct + external
                // 缺少发现器时限制 MCP 的直接声明数量，保留既有 HTTP 目录行为。
                val (mcp, http) = external.partition { it.definition.toolId.startsWith("mcp.") }
                return direct + http + mcp.take(MAX_ACTIVE_EXTERNAL)
            }

            // 只认已经通过预算裁剪、实际回传给模型的候选，并限制每轮暴露的外部契约数量。
            val byName = external.associateBy { it.definition.name }
            val activated = history.asReversed().asSequence().flatMap { exchange ->
                exchange.turn.calls.zip(exchange.results).asReversed().asSequence()
                    .filter { (call, result) -> call.name == ID && result["kind"]?.asString == "success" }
                    .flatMap { (_, result) ->
                        result.getAsJsonObject("data").getAsJsonArray("tools")?.asSequence()
                            .orEmpty()
                    }
                    .mapNotNull { byName[it.asJsonObject["name"].asString] }
            }.distinct().take(MAX_ACTIVE_EXTERNAL).toList()
            return direct + requireNotNull(discovery) + activated
        }
    }
}
