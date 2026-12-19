package me.kafuuneko.rpclient.libs.agent.tool

import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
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
        candidates: Map<String, String>
    ): ToolResult.Success {
        // 目录更新或权限收紧后，查询只能看到当前仍获授权的外部工具。
        val registry = mRegistry()
        registry.refresh()
        val permissions = mRuns.toolPermissions(mRuns.policy())
        val external = catalog(registry.available(permissions::allows), candidates)
            .filter { it.definition.external }
        // 优先匹配工具本身。仅在无匹配时查连接名，避免同一服务下的无关工具挤占预算。
        val matches = external.rankToolResults(query) {
            listOf(it.definition.name, it.definition.description) +
                it.search?.sources.orEmpty().map { source -> source.key }
        }.ifEmpty { external.rankToolResults(query) { it.handler.discoveryTerms } }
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
            // 仅展示实际加入本轮模型目录的工具，避免推荐无法派发的名称。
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

        /** 区分真实空搜和因权限、预算或收尾而不可调用的命中，无需记录原始名称。 */
        internal fun filteredMatches(exchange: LLMToolExchange, names: Set<String>): Int =
            exchange.turn.calls.zip(exchange.results).sumOf { (call, result) ->
                if (call.name == ID && result["kind"]?.asString == "success") {
                    result.getAsJsonObject("data").getAsJsonArray("tools")
                        .count { it.asJsonObject["name"].asString !in names }
                } else 0
            }

        /** 直接声明和目录检索共享就绪条件与首次核准的外部契约快照。 */
        internal suspend fun catalog(
            authorized: List<RegisteredAgentTool>,
            frozenExternal: Map<String, String>
        ): List<RegisteredAgentTool> {
            val ready = authorized.filter { tool ->
                !tool.definition.external ||
                    (frozenExternal[tool.definition.toolId] == tool.digest && tool.handler.isReady())
            }
            // 本地工具保留注册顺序，外部工具在相关性相同时按公开名称排序。
            val (external, local) = WebSearchPlan.project(ready)
                .partition { it.definition.external }
            return local + external.sortedBy { it.definition.name }
        }

        /** 优先按最近发现顺序激活。无发现器时所有外部契约共享同一数量和实际协议预算。 */
        internal fun select(
            tools: List<RegisteredAgentTool>,
            history: List<LLMToolExchange>,
            fits: (List<RegisteredAgentTool>) -> Boolean,
        ): List<RegisteredAgentTool> {
            val discovery = tools.firstOrNull { it.definition.toolId == ID }
            val direct = tools.filterNot { it == discovery || it.definition.external }
            val external = tools.filter { it.definition.external }
            if (external.isEmpty()) return direct
            if (discovery == null) return fitExternal(direct, external, fits)
            if (external.size <= MAX_ACTIVE_EXTERNAL &&
                external.sumOf { it.snapshotJson.length } <= MAX_DIRECT_EXTERNAL_CHARS &&
                fits(direct + external)
            ) return direct + external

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
            }.distinct().toList()
            return fitExternal(direct + discovery, activated, fits)
        }

        /** 单个声明超限时继续尝试后续候选，不预先丢弃能放入剩余预算的工具。 */
        private fun fitExternal(
            direct: List<RegisteredAgentTool>,
            candidates: List<RegisteredAgentTool>,
            fits: (List<RegisteredAgentTool>) -> Boolean,
        ): List<RegisteredAgentTool> {
            val accepted = direct.toMutableList()
            for (candidate in candidates) {
                if (accepted.size - direct.size >= MAX_ACTIVE_EXTERNAL) break
                if (fits(accepted + candidate)) accepted.add(candidate)
            }
            return accepted
        }
    }
}
