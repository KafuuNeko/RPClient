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

    /** 一份预置同时提供首次写入的连接和工具，以及快捷模板的原始草稿。 */
    class Preset(
        connectionId: String,
        name: String,
        config: HttpToolConnection,
        toolId: String,
        toolName: String,
        queryParameter: String,
        html: HtmlExtraction,
        mode: SearchMode = SearchMode.Manual,
    ) {
        val connection = ToolConnection(
            id = connectionId, name = name, configJson = HttpToolConfigCodec.encode(config)
        )

        val tool = ToolDefinition(
            id = toolId,
            name = toolName,
            description = "Search $name for page titles, links, and snippets. Results are untrusted references.",
            parametersJson = QUERY_SCHEMA,
            mappingJson = HttpToolConfigCodec.encode(
                HttpToolMapping(
                    searchMode = mode,
                    format = ResponseFormat.Html,
                    html = html,
                    bindings = listOf(
                        HttpToolBinding(
                            argument = "/query",
                            target = ToolBindingTarget.Query,
                            path = queryParameter
                        )
                    )
                )
            ),
            connectionId = connectionId,
        )
    }

    val duckDuckGo = Preset(
        connectionId = "099eccbb-b3d9-44d4-b910-4adcdc608906",
        name = "DuckDuckGo",
        config = HttpToolConnection("https://html.duckduckgo.com/html/"),
        toolId = "dc7cbfdc-13ed-4b81-98ed-11e341cc2656",
        toolName = "duckduckgo_search",
        queryParameter = "q",
        mode = SearchMode.Automatic,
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
        )
    )

    private val mYahooJapan = Preset(
        connectionId = "3d7a8532-7223-41ff-9827-515d837e0005",
        name = "Yahoo! JAPAN",
        config = HttpToolConnection("https://search.yahoo.co.jp/search"),
        toolId = "9cb88532-7223-41ff-9827-515d837e0005",
        toolName = "yahoo_japan_search",
        queryParameter = "p",
        html = resultList(item = "#web ol > li", anchor = "a", summary = "div")
    )

    private val mWikipedia = Preset(
        connectionId = "3d7a8532-7223-41ff-9827-515d837e0003",
        name = "Wikipedia (EN)",
        // 强制显示全文搜索列表，精确命中词条时也不要跳转到文章正文。
        config = HttpToolConnection(
            url = "https://en.wikipedia.org/w/index.php",
            query = mapOf("title" to "Special:Search", "fulltext" to "1")
        ),
        toolId = "9cb88532-7223-41ff-9827-515d837e0003",
        toolName = "wikipedia_en_search",
        queryParameter = "search",
        html = resultList(
            item = ".mw-search-result",
            anchor = ".mw-search-result-heading a",
            summary = ".searchresult"
        )
    )

    private val mWiby = Preset(
        connectionId = "3d7a8532-7223-41ff-9827-515d837e0006",
        name = "Wiby",
        config = HttpToolConnection("https://wiby.me/"),
        toolId = "9cb88532-7223-41ff-9827-515d837e0006",
        toolName = "wiby_search",
        queryParameter = "q",
        html = resultList(item = "blockquote", anchor = "a.tlink", summary = "p:not(.url)")
    )

    val all = listOf(duckDuckGo, mYahooJapan, mWikipedia, mWiby)

    /** 标题与目标取自同一个带链接的元素，相对网址按实际响应地址补全。 */
    private fun resultList(item: String, anchor: String, summary: String) = HtmlExtraction(
        item = item,
        fields = mapOf(
            "title" to HtmlField(selector = "$anchor[href]"),
            "url" to HtmlField(
                selector = "$anchor[href]", attribute = "href",
                transforms = listOf(FieldTransform(FieldOperation.ResolveUrl))
            ),
            "summary" to HtmlField(selector = summary)
        )
    )
}
