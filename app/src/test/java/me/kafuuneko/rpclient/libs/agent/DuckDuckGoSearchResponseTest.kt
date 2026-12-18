package me.kafuuneko.rpclient.libs.agent

import me.kafuuneko.rpclient.libs.agent.connection.HtmlAdapter
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolMapping
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 校验 DuckDuckGo HTML 响应与通用 HTTP 投影的兼容性。 */
class DuckDuckGoSearchResponseTest {
    /** 自然结果应输出原始目标与净化后的文本，并忽略广告和非网页链接。 */
    @Test
    fun extractsOrganicSearchResults() {
        val body = """
            <form class="header__form" action="/html/"></form>
            <div id="links" class="results">
              <div class="result result--ad web-result"><a class="result__a" href="https://ads.example/">Ad</a></div>
              <div class="result web-result">
                <a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fquery%3Fa%3Db%26c%3Dd&amp;rut=tracking">Tea &amp; <b>coffee</b></a>
                <span class="result__snippet">A <b>short</b> summary.</span>
              </div>
              <div class="result web-result"><a class="result__a" href="javascript:void(0)">Bad link</a></div>
            </div>
        """.trimIndent()
        val result = HttpToolResultCodec.map(
            ToolHttpPayload(body, "text/html"),
            HttpToolMapping(
                htmlAdapter = HtmlAdapter.DuckDuckGo,
                responsePath = "/items",
                fields = mapOf("title" to "/title", "url" to "/link", "summary" to "/description"),
            ),
            offset = 0,
        ) as ToolResult.Success
        assertTrue(result.data["untrusted"].asBoolean)
        val hit = result.data.getAsJsonArray("items").single().asJsonObject
        assertEquals("Tea & coffee", hit["title"].asString)
        assertEquals("https://example.com/query?a=b&c=d", hit["url"].asString)
        assertEquals("A short summary.", hit["summary"].asString)
    }

    /** 请求落到服务验证页时应区分限流和无搜索结果。 */
    @Test
    fun challengeReturnsRateLimited() {
        val body =
            """<form id="challenge-form" action="//duckduckgo.com/anomaly.js?sv=html"></form>"""
        val result = HttpToolResultCodec.map(
            ToolHttpPayload(body, "text/html", status = 202),
            HttpToolMapping(responsePath = "/items", htmlAdapter = HtmlAdapter.DuckDuckGo),
            offset = 0,
        ) as ToolResult.RecoverableError
        assertEquals(ToolErrorCode.HTTP_RATE_LIMITED, result.code)
        val plain =
            HttpToolResultCodec.map(ToolHttpPayload(body, "text/html"), HttpToolMapping(), 0)
        assertEquals(
            ToolErrorCode.HTTP_UNSUPPORTED_CONTENT,
            (plain as ToolResult.RecoverableError).code
        )
    }
}
