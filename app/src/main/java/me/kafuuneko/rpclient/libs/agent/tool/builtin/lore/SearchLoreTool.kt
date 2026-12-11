package me.kafuuneko.rpclient.libs.agent.tool.builtin.lore

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractReadTool
import me.kafuuneko.rpclient.libs.agent.tool.builtin.page
import me.kafuuneko.rpclient.libs.agent.tool.builtin.rankToolResults
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EffectiveToolConfig
import me.kafuuneko.rpclient.utils.jsonObject

/** search_lore 的领域读取实现，结果与重试由统一执行器管理。 */
class SearchLoreTool(config: EffectiveToolConfig, private val mData: AgentLocalDataRepository) :
    AbstractReadTool(config) {
    /** @return 当前授权范围内的有界结果。 */
    override suspend fun read(context: ToolExecutionContext, arguments: JsonObject): ToolResult {
        val query = arguments["query"].asString
        val entries = mData.lore(context).sortedBy { it.id }.rankToolResults(query) {
            listOf(
                it.name,
                it.content
            ) + it.getKeywordList() + it.getSecondaryKeywordList() + it.getCategoryList()
        }
        return page(entries.map {
            jsonObject(
                "id" to it.id,
                "title" to it.name.take(100),
                "constant" to it.constant,
                "category" to JsonArray().apply { it.getCategoryList().forEach(::add) },
                "excerpt" to it.content.take(150)
            )
        }, arguments, context)
    }
}
