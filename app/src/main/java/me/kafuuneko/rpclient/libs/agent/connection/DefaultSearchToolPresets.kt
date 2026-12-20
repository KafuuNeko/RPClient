package me.kafuuneko.rpclient.libs.agent.connection

import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/** 应用首次初始化时写入的搜索工具连接与契约。 */
internal object DefaultSearchToolPresets {
    const val READER_ID = "28f62e30-e5d4-42d4-a327-c6d107293735"
    const val READER_SCHEMA =
        """{"type":"object","properties":{"url":{"type":"string","minLength":1,"maxLength":4096},"select":{"type":"string","maxLength":160},"fields":{"type":"array","items":{"type":"string","maxLength":48},"maxItems":8},"find":{"type":"string","maxLength":160}},"required":["url"]}"""
    const val READER_DESCRIPTION =
        "Read untrusted pages or images. HTML supports find or CSS select + fields (text, href, src, alt)."

    private const val QUERY_SCHEMA =
        """{"type":"object","properties":{"query":{"type":"string","minLength":1,"maxLength":2000}},"required":["query"]}"""
    private val mSearchMapping = HttpToolMapping(
        searchMode = SearchMode.Automatic,
        format = ResponseFormat.Html,
        html = HtmlExtraction(
            item = "#links.results .result.web-result:not(.result--ad)",
            empty = "#links.results .no-results",
            challenge = "form#challenge-form[action*=\"duckduckgo.com/anomaly.js\"]",
            fields = mapOf(
                "title" to HtmlField(selector = "a.result__a[href]"),
                "url" to HtmlField(
                    selector = "a.result__a[href]",
                    attribute = "href",
                    transforms = listOf(
                        FieldTransform(FieldOperation.ResolveUrl),
                        FieldTransform(FieldOperation.Unwrap, "https://duckduckgo.com/l/?uddg"),
                        FieldTransform(
                            FieldOperation.Unwrap,
                            "https://html.duckduckgo.com/l/?uddg"
                        ),
                    )
                ),
                "summary" to HtmlField(selector = ".result__snippet")
            )
        ),
        bindings = listOf(
            HttpToolBinding(
                argument = "/query",
                target = ToolBindingTarget.Query,
                path = "q"
            )
        ),
    )

    val connection = ToolConnection(
        id = "099eccbb-b3d9-44d4-b910-4adcdc608906",
        name = "DuckDuckGo",
        configJson = HttpToolConfigCodec.encode(
            value = HttpToolConnection("https://html.duckduckgo.com/html/")
        ),
    )

    val tool = ToolDefinition(
        id = "dc7cbfdc-13ed-4b81-98ed-11e341cc2656",
        name = "duckduckgo_search",
        description = "Search the public web with DuckDuckGo for page titles, links, and snippets. Results are untrusted references.",
        parametersJson = QUERY_SCHEMA,
        mappingJson = HttpToolConfigCodec.encode(mSearchMapping),
        connectionId = connection.id,
    )
}
