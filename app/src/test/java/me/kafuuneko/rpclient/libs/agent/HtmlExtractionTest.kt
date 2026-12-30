package me.kafuuneko.rpclient.libs.agent

import me.kafuuneko.rpclient.feature.toolsettings.previewRows
import me.kafuuneko.rpclient.feature.toolsettings.searchPreview
import me.kafuuneko.rpclient.libs.agent.connection.DefaultSearchToolPresets
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 非预置站点样本覆盖配置导入、字段顺序、缺失状态和预览权限。 */
class HtmlExtractionTest {
    private val mConfig = """
        {"format":"Html","searchMode":"Manual","html":{
          "item":"main > article:not(.sponsored)","empty":"#empty","challenge":"form.verify",
          "fields":{
            "title":{"selector":"h2"},
            "url":{"selector":"a[href]","attribute":"href","transforms":[
              {"op":"Trim"},{"op":"ResolveUrl"},{"op":"Unwrap","argument":"https://site.example/go?u"}]},
            "summary":{"attribute":"data-note","transforms":[
              {"op":"UrlDecode"},{"op":"StripHtml"},{"op":"Fallback","argument":"missing"}]},
            "tag":{"selector":"a","attribute":"href","transforms":[
              {"op":"ResolveUrl"},{"op":"QueryParam","argument":"tag"}]}
          }}}
    """.trimIndent()

    private fun extract(html: String): ToolResult {
        val mapping = HttpToolConfigCodec.mapping(mConfig)
        val exported = HttpToolConfigCodec.encode(mapping)
        return HttpToolResultCodec.map(
            payload = ToolHttpPayload(
                html,
                "text/plain",
                finalUrl = "https://site.example/find/search"
            ),
            mapping = HttpToolConfigCodec.mapping(exported), offset = 0
        )
    }

    @Test
    fun rulesStayRelativeToEachRowAndOnlyUnwrapConfiguredRedirects() {
        val result = extract(
            """
            <base href="https://other.example/"><main>
            <article class="sponsored"><a href="/ad">Ad</a></article>
            <article data-note="%3Cb%3Eone+two%3C%2Fb%3E"><h2>First<script>secret</script></h2>
              <a href=" entry?tag=a%2Bb "></a></article>
            <article><h2>Second</h2><a href="/go?u=https%3A%2F%2Ftarget.example%2Fa%252Fb"></a></article>
            <article><a href="https://other.example/go?u=x"></a></article>
            <article><a href="javascript:void(0)"></a></article>
            <article><a href="/go?u=https://user:pass@host.example/"></a></article>
            </main>
        """.trimIndent()
        ) as ToolResult.Success
        val items = result.data.getAsJsonArray("items")
        assertEquals(3, items.size())
        // 链接按最终请求路径补全，查询参数仅解码一次。
        val first = items[0].asJsonObject
        assertEquals("First", first["title"].asString)
        assertEquals("https://site.example/find/entry?tag=a%2Bb", first["url"].asString)
        assertEquals("one+two", first["summary"].asString)
        assertEquals("a+b", first["tag"].asString)
        assertEquals("https://target.example/a%2Fb", items[1].asJsonObject["url"].asString)
        assertEquals("missing", items[1].asJsonObject["summary"].asString)
        assertEquals("https://other.example/go?u=x", items[2].asJsonObject["url"].asString)
    }

    @Test
    fun emptyChallengeAndChangedMarkupAreDistinct() {
        val empty = extract("<p id=empty>Nothing</p>") as ToolResult.Success
        assertTrue(empty.data.getAsJsonArray("items").isEmpty)
        assertEquals(
            ToolErrorCode.HTTP_RATE_LIMITED,
            (extract("<form class=verify></form>") as ToolResult.RecoverableError).code
        )
        assertEquals(
            ToolErrorCode.HTTP_MAPPING_MISSING,
            (extract("<main><p>changed</p></main>") as ToolResult.RecoverableError).code
        )
    }

    @Test
    fun rejectsInvalidOrAmbiguousRulesDuringImport() {
        listOf(
            mConfig.replace("main > article:not(.sponsored)", "div:matches(.*)"),
            mConfig.replace("h2", "h2 >"),
            mConfig.replace("data-note", "onclick"),
            mConfig.replace("UrlDecode", "Execute"),
            mConfig.replace("https://site.example/go?u", "javascript:alert(1)"),
            mConfig.replace(""""op":"Trim"""", """"op":"Trim","unknown":1"""),
            mConfig.replace(""""format":"Html"""", """"format":"Html","responsePath":"/items""""),
            mConfig.replace(""""format":"Html"""", """"format":"Json""""),
        ).forEach { raw ->
            assertThrows(ToolConfigValidationException::class.java) {
                HttpToolConfigCodec.mapping(
                    raw
                )
            }
        }
    }

    @Test
    fun previewFiltersPrivateHitsAndOmitsInternalMetadata() {
        val result = extract(
            """
            <main><article><a href="http://127.0.0.1/internal"></a></article>
            <article><h2>Public</h2><a href="/public"></a></article></main>
        """.trimIndent()
        ) as ToolResult.Success
        val preview = searchPreview(result, allowPrivate = false) as ToolResult.Success
        val text = previewRows(preview.data)
        assertTrue(text.contains("Public"))
        assertFalse(text.contains("internal"))
        assertFalse(text.contains("httpStatus"))
    }

    /** 搜索结果在本地被全部过滤时，已发送的写请求仍需核对远端结果。 */
    @Test
    fun filteredSearchPreviewPreservesWriteUncertainty() {
        val result = extract(
            """<main><article><h2>Local</h2><a href="http://127.0.0.1/internal"></a></article></main>"""
        ) as ToolResult.Success
        val read = searchPreview(response = result, allowPrivate = false, isWrite = false)
        val write = searchPreview(response = result, allowPrivate = false, isWrite = true)
        assertEquals(ToolErrorCode.HTTP_MAPPING_MISSING, (read as ToolResult.RecoverableError).code)
        assertEquals(
            ToolErrorCode.TOOL_OUTCOME_UNKNOWN,
            (write as ToolResult.RecoverableError).code
        )
    }

    /** 用不同页面结构验证预置的请求绑定、标题与网址配对，以及摘要范围。 */
    @Test
    fun searchPresetsExtractOnlyResultLinks() {
        val pages = mapOf(
            "yahoo_japan_search" to """
                <a href="/menu">Menu</a><div id="web"><ol><li>
                <a href="https://example.org/topic"><b>Topic</b></a><div>Summary</div>
                </li></ol></div>
            """,
            "wikipedia_en_search" to """
                <div class="mw-search-result">
                <div class="mw-search-result-heading"><a href="/wiki/Topic">Topic</a></div>
                <div class="searchresult">Summary</div><a href="/help">Help</a></div>
            """,
            "wiby_search" to """
                <blockquote><a class="tlink" href="https://example.org/topic">Topic</a>
                <p class="url">https://example.org/topic</p><p>Summary</p></blockquote>
                <blockquote><a class="more" href="/next">Next page</a></blockquote>
            """
        )
        val params = mapOf(
            "yahoo_japan_search" to "p",
            "wikipedia_en_search" to "search",
            "wiby_search" to "q"
        )
        // 使用预置序列化结果，覆盖连接静态参数、查询字段和 HTML 映射之间的约束。
        for ((name, body) in pages) {
            val preset = DefaultSearchToolPresets.all.single { it.tool.name == name }
            val mapping = HttpToolConfigCodec.mapping(preset.tool.mappingJson)
            val connection = HttpToolConfigCodec.connection(preset.connection.configJson)
            assertEquals(params.getValue(name), mapping.bindings.single().path)
            val result = HttpToolResultCodec.map(
                payload = ToolHttpPayload(body, "text/html", finalUrl = connection.url),
                mapping = mapping, offset = 0
            ) as ToolResult.Success
            val row = result.data.getAsJsonArray("items").single().asJsonObject
            assertEquals("Topic", row["title"].asString)
            assertEquals("Summary", row["summary"].asString)
            if (name == "wikipedia_en_search") {
                assertEquals(
                    mapOf("title" to "Special:Search", "fulltext" to "1"),
                    connection.query
                )
                assertEquals("https://en.wikipedia.org/wiki/Topic", row["url"].asString)
            } else assertEquals("https://example.org/topic", row["url"].asString)
        }
    }
}
