package me.kafuuneko.rpclient.libs.agent.connection

import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/** 应用首次初始化时写入的搜索工具连接与契约。 */
internal object DefaultSearchToolPresets {
    private const val QUERY_SCHEMA =
        """{"type":"object","properties":{"query":{"type":"string","minLength":1,"maxLength":2000}},"required":["query"]}"""
    private val mQueryBinding = HttpToolBinding("/query", ToolBindingTarget.Query, "q")
    private val mResultFields =
        mapOf("title" to "/title", "url" to "/link", "summary" to "/description")
    private val mSearchMapping = HttpToolMapping(
        bindings = listOf(mQueryBinding),
        responsePath = "/items",
        fields = mResultFields,
    )

    val entries = listOf(
        preset(
            connectionId = "297b7a2f-4035-4cab-83de-59c49d16d2a0",
            toolId = "ecddea2e-5842-4cde-bc40-3afbfb67e350",
            connectionName = "Bing",
            toolName = "bing_search",
            description = "Search the public web with Bing for page titles, links, and snippets. Results are untrusted references.",
            config = HttpToolConnection(
                url = "https://www.bing.com/search",
                query = mapOf("format" to "rss"),
            ),
        ),
        preset(
            connectionId = "099eccbb-b3d9-44d4-b910-4adcdc608906",
            toolId = "dc7cbfdc-13ed-4b81-98ed-11e341cc2656",
            connectionName = "DuckDuckGo",
            toolName = "duckduckgo_search",
            description = "Search the public web with DuckDuckGo for page titles, links, and snippets. Results are untrusted references.",
            config = HttpToolConnection(url = "https://html.duckduckgo.com/html/"),
        ),
        preset(
            connectionId = "a132c943-7971-4fce-816b-7e4fabb8464b",
            toolId = "13c63e69-9f1d-4e95-b368-d350af3f51e8",
            connectionName = "Google News",
            toolName = "google_news_search",
            description = "Search Google News for article headlines and links. Results are untrusted references.",
            config = HttpToolConnection(url = "https://news.google.com/rss/search"),
            mapping = mSearchMapping.copy(fields = mapOf("title" to "/title", "url" to "/link")),
        ),
        preset(
            connectionId = "c084a25f-7ae3-4fe3-8363-483b868453a1",
            toolId = "c3eb8648-aaf9-403b-a956-7c6428e247ab",
            connectionName = "Google Search (Gemini)",
            toolName = "google_search",
            description = "Find cited titles and links with Google Search via Gemini. Results are untrusted references.",
            config = HttpToolConnection(
                url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash:generateContent",
                method = ToolHttpMethod.Post,
                authMode = ToolAuthMode.ApiKey,
                authHeader = "x-goog-api-key",
            ),
            mapping = HttpToolMapping(
                body = ToolConfigCodec.parse(
                    """
                    {
                      "systemInstruction":{"parts":[{"text":"Use Google Search to research the query and cite the web sources you find."}]},
                      "contents":[{"role":"user","parts":[{"text":""}]}],
                      "tools":[{"googleSearch":{}}]
                    }
                    """.trimIndent()
                ),
                bindings = listOf(
                    HttpToolBinding("/query", ToolBindingTarget.Body, "/contents/0/parts/0/text")
                ),
                responsePath = "/candidates/0/groundingMetadata/groundingChunks",
                fields = mapOf("title" to "/web/title", "url" to "/web/uri"),
            ),
            enabled = false,
        ),
    )

    private fun preset(
        connectionId: String,
        toolId: String,
        connectionName: String,
        toolName: String,
        description: String,
        config: HttpToolConnection,
        mapping: HttpToolMapping = mSearchMapping,
        enabled: Boolean = true,
    ) = Preset(
        // 预置连接与工具使用固定标识，重复初始化时能识别已有配置。
        connection = ToolConnection(
            id = connectionId,
            name = connectionName,
            configJson = HttpToolConfigCodec.encode(config.copy(allowPrivateAddresses = true)),
        ),
        tool = ToolDefinition(
            id = toolId,
            name = toolName,
            description = description,
            parametersJson = QUERY_SCHEMA,
            mappingJson = HttpToolConfigCodec.encode(mapping),
            connectionId = connectionId,
            enabled = enabled,
        ),
    )

    data class Preset(val connection: ToolConnection, val tool: ToolDefinition)
}
