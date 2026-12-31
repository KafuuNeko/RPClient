package me.kafuuneko.rpclient.libs.agent.connection

import androidx.annotation.Keep
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.currentCoroutineContext
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.RegisteredAgentTool
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.intArgument
import me.kafuuneko.rpclient.libs.memory.MemoryRetriever
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 模型只看见一份搜索契约。检查点保留本轮获准的来源顺序和每份真实契约的指纹。
 * - 自动查询只发往明确允许的只读来源，手动来源始终依赖显式选择。
 * - 每次尝试均由执行器独立计费、确认、复核权限和回放。
 */
@Keep
data class WebSearchPlan(val name: String, val sources: List<Source>) {
    @Keep
    data class Source(
        val key: String,
        val id: String,
        val digest: String,
        val version: Int,
        val automatic: Boolean,
        val read: Boolean
    )

    companion object {
        private const val MAX_SOURCES = 12
        private val mRetryable = setOf(
            ToolErrorCode.HTTP_RATE_LIMITED, ToolErrorCode.HTTP_NETWORK_ERROR,
            ToolErrorCode.HTTP_TIMEOUT, ToolErrorCode.HTTP_STATUS_ERROR,
            ToolErrorCode.HTTP_UNSUPPORTED_CONTENT, ToolErrorCode.HTTP_INVALID_RESPONSE,
            ToolErrorCode.HTTP_MAPPING_MISSING, ToolErrorCode.HTTP_NEEDS_CONFIGURATION,
        )

        /** 仅聚合能识别且可用的搜索契约。自定义同名函数不会被遮蔽。 */
        internal suspend fun project(tools: List<RegisteredAgentTool>): List<RegisteredAgentTool> {
            val session = currentCoroutineContext()[WebToolSession]
            // 仅折叠显式声明的搜索能力。枚举以外的工具仍由普通目录负责发现。
            val ready = tools.filter { it.handler.searchMode != SearchMode.None }
                .sortedBy { it.definition.name }.take(MAX_SOURCES)
            if (ready.isEmpty()) return tools
            val remaining = tools - ready.toSet()
            // 在模型请求前固定冷却次序，等待确认后不能因进程重建而改变已派发的顺序。
            val sources = ready.map { tool ->
                val def = tool.definition
                val read = def.effect == ToolEffect.ReadOnly
                Source(
                    key = def.name,
                    id = def.toolId,
                    digest = tool.digest,
                    version = def.contractVersion,
                    automatic = read && tool.handler.searchMode == SearchMode.Automatic,
                    read = read
                )
            }.sortedBy { session?.isCooling(it.id) == true }
            val names = remaining.mapTo(hashSetOf()) { it.definition.name }
            names.addAll(session?.hostedNames.orEmpty())
            val name =
                generateSequence(0) { it + 1 }.map { if (it == 0) "web_search" else "web_search_$it" }
                    .first { it !in names }
            val plan = WebSearchPlan(name = name, sources = sources)
            val base = ready.first { it.definition.toolId == sources.first().id }
            val definition = plan.definition(base.definition)
            return remaining + RegisteredAgentTool(
                definition = definition,
                snapshotJson = ToolRegistry.snapshot(definition),
                digest = base.digest,
                handler = base.handler,
                search = plan
            )
        }
    }

    /** 按实际授权来源生成短枚举，避免将每家服务的说明、映射和连接重复发给模型。 */
    internal fun definition(base: AgentToolDefinition): AgentToolDefinition {
        // 仅列出本轮可用的来源标识，避免模型选择未授权的搜索服务。
        val parameters = ToolSchema(
            type = ToolSchema.Type.Object,
            properties = mapOf(
                "query" to ToolSchema(
                    type = ToolSchema.Type.String,
                    minLength = 1,
                    maxLength = 2000
                ),
                "limit" to ToolSchema(
                    type = ToolSchema.Type.Integer,
                    minimum = 1.0,
                    maximum = 10.0
                ),
                "source" to ToolSchema(
                    type = ToolSchema.Type.String,
                    enumValues = sources.map { JsonPrimitive(it.key) }),
                "page_offset" to ToolSchema(
                    type = ToolSchema.Type.Integer,
                    minimum = 0.0,
                    maximum = 2097152.0
                ),
            ),
            required = if (sources.any { it.automatic }) setOf("query") else setOf(
                "query",
                "source"
            )
        )
        return base.copy(
            name = name, description = "Web search. Reuse source for nextPageOffset. Untrusted.",
            parameters = parameters, parallelSafe = false
        )
    }

    /**
     * 仅依据客户端写入的成功结果和本轮冻结的来源契约判断实际副作用。
     * @param encodedResult 已编码的聚合工具结果，可能是预算试算占位。
     * @return 已知来源的读写性质，尚未执行或无法确认来源时为空。
     */
    internal fun resolvedEffect(encodedResult: JsonObject): ToolEffect? {
        val data = ToolResultCodec.successDataOrNull(encodedResult) ?: return null
        val source =
            data["source"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
                ?: return null
        val route = sources.firstOrNull { it.key == source.asString } ?: return null
        return if (route.read) ToolEffect.ReadOnly else ToolEffect.ExternalWrite
    }

    /**
     * 按冻结的来源顺序执行搜索，显式来源和续页不参与自动切换。
     * @param call 模型发起的聚合调用。
     * @param base 用于校验聚合参数的基础定义。
     * @param allowPrivateNetworkAccess 本轮允许的链接范围是否包含私有网络。
     * @param dispatch 派发实际来源调用并记录回执。
     * @return 带实际来源的资料页，或可恢复的请求错误。
     */
    internal suspend fun execute(
        call: ToolCallRequest,
        base: AgentToolDefinition,
        allowPrivateNetworkAccess: Boolean = false,
        dispatch: suspend (ToolCallRequest) -> ToolResult,
    ): ToolResult {
        val arguments: JsonObject
        val limit: Int
        val offset: Int
        try {
            arguments = ToolInputParser.parse(
                raw = call.argumentsJson,
                schema = definition(base).parameters
            )
            limit = arguments.intArgument("limit") ?: 5
            offset = arguments.intArgument("page_offset") ?: 0
        } catch (error: ToolPreparationException) {
            return ToolResult.RecoverableError(code = error.code, hint = error.hint)
        }
        arguments.remove("limit")
        if (arguments["query"].asString.isBlank()) return ToolResult.RecoverableError(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
        val source = arguments.remove("source")?.asString
        val session = currentCoroutineContext()[WebToolSession] ?: WebToolSession()
        // 续页必须使用原来源，不能把一个搜索引擎的偏移套到另一个引擎上。
        if (offset > 0 && source == null && sources.size > 1) {
            return ToolResult.RecoverableError(
                code = ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                hint = "Include source for pagination"
            )
        }
        val selected =
            sources.filter { if (source != null) it.key == source else it.automatic }
        var fallback: ToolResult? = null
        var last: ToolResult = ToolResult.RecoverableError(ToolErrorCode.HTTP_NEEDS_CONFIGURATION)
        for ((index, route) in selected.withIndex()) {
            // 写入类契约不允许通过重发同一查询翻页。
            if (!route.read && offset > 0) return ToolResult.RecoverableError(ToolErrorCode.HTTP_INVALID_CURSOR)
            if (!route.read) arguments.remove("page_offset")
            val attempt = call.copy(
                ordinal = call.ordinal + index, toolId = route.id, contractVersion = route.version,
                definitionDigest = route.digest, argumentsJson = arguments.toString(), search = null
            )
            val result = dispatch(attempt)
            // 自定义错误路径可能覆盖业务码，HTTP 限流状态仍应触发冷却与换源。
            val limited = result is ToolResult.RecoverableError &&
                (result.httpStatus == 429 || result.code == ToolErrorCode.HTTP_RATE_LIMITED)
            if (limited) session.cool(route.id)
            if (result is ToolResult.Success) {
                val items = HttpToolResultCodec.itemsOrNull(result)
                    ?: return ToolResult.RecoverableError(ToolErrorCode.HTTP_INVALID_RESPONSE)
                val hits = compactHits(items, allowPrivateNetworkAccess)
                val weak = source == null && offset == 0 && hits.isNotEmpty() &&
                    !matches(query = arguments["query"].asString, hits = hits.map { it.value })
                val data = jsonObject("untrusted" to true, "source" to route.key)
                if (weak) data.addProperty("weakMatch", true)
                last = session.rows(
                    metadata = data,
                    rows = hits.asSequence().map { it.value },
                    offset = offset,
                    limit = limit,
                    more = result.truncated,
                    canPage = route.read,
                    nextOffset = { count ->
                        offset + (hits.getOrNull(count)?.index ?: items.size())
                    })
                if (hits.isNotEmpty() && !weak) return last
                if (weak && fallback == null) fallback = last
            } else {
                // 切换来源时若主动时长已耗尽，优先保留前序弱匹配结果，避免白白丢弃已抓到的候选。
                if (result is ToolResult.RecoverableError && result.code == ToolErrorCode.ACTIVE_TIME_LIMIT) {
                    return fallback ?: result
                }
                if (result !is ToolResult.RecoverableError || (!limited && result.code !in mRetryable)) return result
                last = result
            }
        }
        return fallback ?: last
    }

    /**
     * 保留原始下标，跳过无效链接时仍按上游的偏移续读。
     * @param items HTTP 映射得到的原始资料页。
     * @param allowPrivateNetworkAccess 当前链接可见范围。
     * @return 带有源页位置的可用命中项。
     */
    private fun compactHits(
        items: JsonArray,
        allowPrivateNetworkAccess: Boolean,
    ): List<IndexedValue<JsonObject>> = items.mapIndexedNotNull { index, item ->
        if (!item.isJsonObject) return@mapIndexedNotNull null
        val hit = compactSearchHit(item.asJsonObject, allowPrivateNetworkAccess)
            ?: return@mapIndexedNotNull null
        IndexedValue(index, hit)
    }

    /** 词面匹配只用于决定是否再试一个来源，保留跨语言结果作为候选。 */
    private fun matches(query: String, hits: List<JsonObject>): Boolean {
        val terms = MemoryRetriever.terms(query)
        return terms.isEmpty() || hits.any { hit ->
            hit.entrySet().any { (_, value) ->
                value.isJsonPrimitive && MemoryRetriever.terms(value.asString).any { it in terms }
            }
        }
    }
}

/** 校验链接，保留显式投影的附加字段。完整条目仍受统一分页预算限制。 */
internal fun compactSearchHit(hit: JsonObject, allowPrivateNetworkAccess: Boolean): JsonObject? {
    // 先校验解析后的链接，再将规范化地址写回结果，避免展示值与校验值不一致。
    val url =
        hit["url"]?.takeIf { it.isJsonPrimitive }?.asString?.toHttpUrlOrNull() ?: return null
    if (!ToolNetworkPolicy.acceptsLink(
            url = url,
            allowPrivate = allowPrivateNetworkAccess
        )
    ) return null
    return JsonObject().apply {
        hit.entrySet().forEach { (name, value) ->
            if (name == "url") addProperty(name, url.toString())
            else if (value.isJsonPrimitive && value.asJsonPrimitive.isString &&
                !value.asString.startsWith(
                    prefix = "https://",
                    ignoreCase = true
                ) && !value.asString.startsWith(prefix = "http://", ignoreCase = true)
            ) {
                addProperty(name, value.asString.webExcerpt(160))
            } else add(name, value)
        }
    }
}
