package me.kafuuneko.rpclient.libs.agent.tool

import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.agent.tool.builtin.rankToolResults
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 根据当前策略发现内置和外部工具，并按模型已经收到的结果决定下一轮的契约。
 * - 常驻工具直接声明，按需工具根据本次运行的发现结果激活。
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
        // 目录更新或权限收紧后，查询只能看到当前仍获授权的工具，常驻项也能被检索。
        val registry = mRegistry()
        registry.refresh()
        val permissions = mRuns.toolPermissions(mRuns.policy())
        val available = catalog(registry.available(permissions::allows), candidates)
            .filterNot { it.definition.toolId == ID }
        // 优先匹配工具本身。仅在无匹配时查连接名，避免同一服务下的无关工具挤占预算。
        val name = query.trim()
        val matches = available.filter { it.definition.name == name }.ifEmpty {
            available.rankToolResults(query) {
                listOf(it.definition.name, it.definition.description) +
                    it.search?.sources.orEmpty().map { source -> source.key }
            }
        }.ifEmpty { available.rankToolResults(query) { it.handler.discoveryTerms } }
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

        /** 仅索引获准的按需内置函数名，说明覆写和授权收紧均在本轮生效。 */
        internal fun builtinIndex(tools: List<AgentToolDefinition>): String =
            tools.filter { !it.external && it.toolId != ID && !it.resident }
                .joinToString(", ") { it.name }

        /** 设置页计量与运行期发送共用相同的发现器说明，不改变执行指纹。 */
        internal fun withIndex(tool: AgentToolDefinition, index: String): AgentToolDefinition =
            if (tool.toolId == ID && index.isNotEmpty()) {
                tool.copy(description = tool.description + "\nOn-demand built-ins: " + index)
            } else tool

        /** 计算首轮本地目录。关闭发现时直接提供全部获准内置工具。 */
        internal fun initialBuiltins(tools: List<AgentToolDefinition>): List<AgentToolDefinition> {
            val builtins = tools.filterNot { it.external }
            val discovery = builtins.firstOrNull { it.toolId == ID } ?: return builtins
            val resident = builtins.filter { it.toolId != ID && it.resident }
            return if (resident.size + 1 == builtins.size) resident else resident + discovery
        }

        /** 优先按最近发现顺序激活，最后一次工具机会只保留能立即执行的工具。 */
        internal fun select(
            tools: List<RegisteredAgentTool>,
            history: List<LLMToolExchange>,
            canDiscover: Boolean = true,
            fits: (List<RegisteredAgentTool>) -> Boolean,
        ): List<RegisteredAgentTool> {
            val discovery = tools.firstOrNull { it.definition.toolId == ID }
            val external = tools.filter { it.definition.external }
            val initial =
                initialBuiltins(tools.map { it.definition }).mapTo(hashSetOf()) { it.toolId }
            val direct =
                tools.filter { it.definition.toolId in initial && (canDiscover || it != discovery) }
            if (discovery == null) return fitCandidates(direct, external, fits)

            // 小型外部目录仍可直发，已发现的内置工具不能因外部目录较小而丢失。
            val activated = activatedTools(tools, history)
            if (external.isEmpty()) return fitCandidates(direct, activated, fits)
            if (external.size <= MAX_ACTIVE_EXTERNAL &&
                external.sumOf { it.snapshotJson.length } <= MAX_DIRECT_EXTERNAL_CHARS
            ) {
                val local = activated.filterNot { it.definition.external }
                val selected = fitCandidates(direct, local, fits)
                if (fits(selected + external)) return selected + external
            }

            // 大型外部目录可能单独需要发现器。给最新命中重新试排，不重复加入常驻工具。
            val base = if (canDiscover && discovery !in direct) direct + discovery else direct
            return fitCandidates(base, activated, fits)
        }

        /** 按最近一次命中顺序激活，原始目录负责限制可见性，历史名称不提供授权。 */
        private fun activatedTools(
            tools: List<RegisteredAgentTool>,
            history: List<LLMToolExchange>,
        ): List<RegisteredAgentTool> {
            val byName = tools.associateBy { it.definition.name }
            return history.asReversed().asSequence().flatMap { exchange ->
                exchange.turn.calls.zip(exchange.results).asReversed().asSequence()
                    .filter { (call, result) -> call.name == ID && result["kind"]?.asString == "success" }
                    .flatMap { (_, result) ->
                        result.getAsJsonObject("data").getAsJsonArray("tools")?.asSequence()
                            .orEmpty()
                    }
                    .mapNotNull { byName[it.asJsonObject["name"].asString] }
            }.distinct().toList()
        }

        /** 单个声明超限时继续试放后续候选，内置命中不消耗外部目录的位置。 */
        private fun fitCandidates(
            direct: List<RegisteredAgentTool>,
            candidates: List<RegisteredAgentTool>,
            fits: (List<RegisteredAgentTool>) -> Boolean,
        ): List<RegisteredAgentTool> {
            val accepted = direct.toMutableList()
            var externalCount = 0
            for (candidate in candidates) {
                if (candidate in accepted) continue
                if (candidate.definition.external && externalCount >= MAX_ACTIVE_EXTERNAL) continue
                if (!fits(accepted + candidate)) continue
                accepted.add(candidate)
                if (candidate.definition.external) externalCount++
            }
            return accepted
        }
    }
}
