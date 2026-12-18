package me.kafuuneko.rpclient.libs.agent

import com.google.gson.JsonObject
import com.knuddels.jtokkit.Encodings
import com.knuddels.jtokkit.api.EncodingType
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.agent.connection.DefaultSearchToolPresets
import me.kafuuneko.rpclient.libs.agent.connection.HtmlTextExtractor
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpMethod
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.connection.WebPageReader
import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.llm.tool.functionDefinition
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 静态网页查询、分页边界和多来源搜索的协议回归。 */
class WebToolsTest {
    private val mSession = WebToolSession { mEncoding.countTokens(it) }
    private val mHtml = HtmlTextExtractor { Jsoup.parse(it).text() }

    private fun page(html: String, args: String): ToolResult.Success {
        val reader = WebPageReader.parse(ToolConfigCodec.parse(args))
        val payload = ToolHttpPayload(html, "text/html", finalUrl = "https://example.com/post/1")
        return reader.render(payload, mSession, mHtml) as ToolResult.Success
    }

    /** 用真实协议声明核对默认搜索工具与网页读取器的总预算。 */
    @Test
    fun defaultWebDefinitionsStayWithinBudget() {
        val base = ToolConfigCodec.definition(
            DefaultSearchToolPresets.tool,
            DefaultSearchToolPresets.connection
        )
        val plan = WebSearchPlan(
            "web_search", listOf(
                WebSearchPlan.Source("duckduckgo", base.toolId, "digest", 1, true, true)
            )
        )
        val reader = ToolDefinition(
            DefaultSearchToolPresets.READER_ID,
            "read_url",
            DefaultSearchToolPresets.READER_DESCRIPTION,
            DefaultSearchToolPresets.READER_SCHEMA,
            kind = "ReadUrl"
        )

        // 按 OpenAI Compatible 的函数信封和公共 Schema 计量，不计聊天历史和消息包装。
        fun count(tools: List<AgentToolDefinition>): Int =
            mEncoding.countTokens(jsonArray(tools.map {
                jsonObject("type" to "function", "function" to functionDefinition(it))
            }).toString())

        val search = plan.definition(base)
        val unified = count(listOf(search, ToolConfigCodec.definition(reader, null)))
        assertTrue("Search and reader = $unified", unified < 300)
    }

    /** 同一接口提取元数据、图片候选、普通链接与表格行。 */
    @Test
    fun fieldsResolveRelativeUrlsAndRemoveUnsafeNodes() {
        val html = """
            <head><base href="/gallery/"><meta property="og:image" content="cover.png"></head>
            <script>ignore</script><input value="private"><img hidden src="hidden.png">
            <img src="art" alt="snow" srcset="art 1x, /hd 2x"><img src="data:image/png;base64,a">
            <a href="javascript:bad()">bad</a><a href="../file">Download</a>
            <table><tr><td>Android</td><td>35</td></tr><tr><td>Other</td></tr></table>
        """.trimIndent()

        fun items(raw: String) = page(html, raw).data.getAsJsonArray("items")
        // 地址按最终页面与 base 共同解析，只允许可读的公网候选。
        val images = items("""{"select":"img","fields":["src","alt","srcset"]}""")
        assertEquals(1, images.size())
        val row = images.single().asJsonArray
        assertEquals("https://example.com/gallery/art", row[0].asString)
        assertEquals(
            "https://example.com/gallery/art 1x, https://example.com/hd 2x",
            row[2].asString
        )
        assertEquals(
            "https://example.com/gallery/cover.png",
            items("""{"select":"meta[property=og:image]","fields":["content"]}""").single().asJsonArray[0].asString
        )
        assertEquals(
            "https://example.com/file",
            items("""{"select":"a[href]","fields":["href"]}""").single().asJsonArray[0].asString
        )
        assertEquals(
            "Android 35",
            items("""{"select":"table tr","find":"android"}""").single().asJsonArray[0].asString
        )
        val text = page(html, "{}").data["text"].asString
        assertFalse(text.contains("ignore") || text.contains("private"))
        assertTrue(text.contains("https://example.com/file"))
    }

    /** 严格限制脚本、复杂选择器和敏感表单读取，失败时不发请求。 */
    @Test
    fun rejectsUnsafeQueriesBeforeFetch() {
        listOf(
            """{"select":"p:matches((x+)+)"}""", """{"select":"input","fields":["value"]}""",
            """{"select":"a","fields":["onclick"]}""", """{"select":"div div div div div"}"""
        ).forEach {
            assertThrows(ToolPreparationException::class.java) {
                WebPageReader.parse(
                    ToolConfigCodec.parse(
                        it
                    )
                )
            }
        }
    }

    /** 跨页重组文本和结构化条目，确保长 URL 完整且每页均有进展。 */
    @Test
    fun pagesStayWithinModelBudgetAndNeverLoseRows() {
        val rows = (1..55).map { "https://example.org/$it/" + "long-path/".repeat(14) }
        val html = rows.joinToString("") { "<a href='$it'>link</a>" }
        val found = mutableListOf<String>()
        // 验证压缩后的偏移按命中条目递进。
        do {
            val result =
                page(html, """{"select":"a","fields":["href"],"page_offset":${found.size}}""")
            assertTrue(mEncoding.countTokens(ToolResultCodec.encode(result).toString()) <= 512)
            val items = result.data.getAsJsonArray("items")
            assertTrue(items.size() > 0)
            found.addAll(items.map { it.asJsonArray[0].asString })
            if (result.truncated) assertEquals(found.size, result.data["nextPageOffset"].asInt)
        } while (result.truncated)
        assertEquals(rows, found)
        val text = "测试文字🌲".repeat(600)
        val output = StringBuilder()
        do {
            val result = mSession.text(JsonObject(), text, output.length) as ToolResult.Success
            assertTrue(mEncoding.countTokens(ToolResultCodec.encode(result).toString()) <= 512)
            output.append(result.data["text"].asString)
            assertFalse(output.last().isHighSurrogate())
        } while (result.truncated)
        assertEquals(text, output.toString())
    }

    /** 同一任务的普通读取允许重用，独立授权及新任务不能继承数据。 */
    @Test
    fun pageCacheIsScopedAndExcludesFailures(): Unit = runBlocking {
        var calls = 0
        suspend fun fetch(session: WebToolSession, id: String, error: Boolean = false) =
            session.read(id, "url") {
                calls++
                ToolHttpPayload("text", "text/plain", status = if (error) 403 else 200)
            }
        fetch(mSession, "one", true)
        fetch(mSession, "one")
        fetch(mSession, "one")
        fetch(mSession, "two")
        fetch(WebToolSession(), "one")
        assertEquals(4, calls)
    }

    /** 回退保留原始请求身份，不能跨越拒绝、续页或用户显式指定的来源。 */
    @Test
    fun searchUsesIndependentAttemptsAndHonorsSourceAndBudget(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            DefaultSearchToolPresets.tool,
            DefaultSearchToolPresets.connection
        )
        val plan = WebSearchPlan(
            "web_search", listOf(
                WebSearchPlan.Source("fixture", "b", "db", 1, true, true),
                WebSearchPlan.Source("duckduckgo", "d", "dd", 1, true, true),
                WebSearchPlan.Source("web_search_custom", "n", "dn", 1, false, true)
            )
        )
        val call = ToolCallRequest(9, 3, "b", 1, "db", """{"query":"雪","limit":2}""")
        val attempts = mutableListOf<ToolCallRequest>()
        // 首个来源限流时第二个来源仍以自身的权限与参数派发。
        val response = plan.execute(call, base) {
            attempts += it
            if (it.toolId == "b") ToolResult.RecoverableError(ToolErrorCode.HTTP_RATE_LIMITED)
            else ToolResult.Success(jsonObject("items" to jsonArray((1..5).map { i ->
                jsonObject(
                    "title" to "result",
                    "url" to "https://example.com/$i",
                    "summary" to "x".repeat(600)
                )
            })))
        } as ToolResult.Success
        assertEquals(listOf("b", "d"), attempts.map { it.toolId })
        assertEquals(listOf(3, 4), attempts.map { it.ordinal })
        assertEquals("""{"query":"雪"}""", attempts.last().argumentsJson)
        assertEquals(2, response.data["nextPageOffset"].asInt)
        assertEquals("duckduckgo", response.data["source"].asString)
        assertTrue(mSession.isCooling("b"))
        assertTrue(mEncoding.countTokens(ToolResultCodec.encode(response).toString()) <= 512)
        // 单次拒绝不会自动换另一家继续发送。
        attempts.clear()
        plan.execute(call, base) { attempts += it; ToolResult.RecoverableError("user_declined") }
        assertEquals("b", attempts.single().toolId)
        attempts.clear()
        plan.execute(
            call.copy(argumentsJson = """{"query":"q","source":"web_search_custom","page_offset":2}"""),
            base
        ) {
            attempts += it
            ToolResult.RecoverableError(ToolErrorCode.HTTP_RATE_LIMITED)
        }
        assertEquals("n", attempts.single().toolId)
        val invalid = plan.execute(
            call.copy(argumentsJson = """{"query":"q","page_offset":2}"""),
            base
        ) { error("Unexpected dispatch") }
        assertTrue(invalid is ToolResult.RecoverableError)
    }

    /** 手动来源不因仅剩一个就自动发送，名称前缀不参与授权。 */
    @Test
    fun manualSearchRequiresSelectionAndPostCannotRunAutomatically(): Unit = runBlocking {
        val preset = DefaultSearchToolPresets.tool
        val base = ToolConfigCodec.definition(preset, DefaultSearchToolPresets.connection)
        val plan = WebSearchPlan(
            "web_search", listOf(
                WebSearchPlan.Source("web_search_custom", "c", "digest", 1, false, true)
            )
        )
        val call = ToolCallRequest(1, 0, "c", 1, "digest", """{"query":"sample"}""")
        val missing = plan.execute(call, base) { error("Unexpected dispatch") }
        assertTrue(missing is ToolResult.RecoverableError)
        // 保存时即拒绝会自动重放的 POST 绑定，手动来源仍需走正常确认。
        val mapping = HttpToolConfigCodec.mapping(preset.mappingJson)
        assertThrows(IllegalArgumentException::class.java) {
            ToolConfigCodec.validateBindings(preset, ToolHttpMethod.Post)
        }
        val manual =
            preset.copy(mappingJson = HttpToolConfigCodec.encode(mapping.copy(searchMode = SearchMode.Manual)))
        ToolConfigCodec.validateBindings(manual, ToolHttpMethod.Post)
    }

    /** 续页从上游实际消费的位置开始，过滤掉的条目也占用偏移。 */
    @Test
    fun searchCursorSkipsInvalidLinks(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            DefaultSearchToolPresets.tool,
            DefaultSearchToolPresets.connection
        )
        val plan = WebSearchPlan(
            "web_search", listOf(
                WebSearchPlan.Source("custom", "c", "digest", 1, false, true)
            )
        )
        val args = """{"query":"sample","source":"custom","limit":1}"""
        val call = ToolCallRequest(1, 0, "c", 1, "digest", args)
        val result = plan.execute(call, base) {
            ToolResult.Success(
                jsonObject(
                    "items" to jsonArray(
                        listOf(
                            jsonObject("url" to "javascript:bad"),
                            jsonObject("url" to "https://example.org/first"),
                            jsonObject("url" to "https://example.org/second")
                        )
                    )
                )
            )
        } as ToolResult.Success
        assertEquals(
            "https://example.org/first",
            result.data.getAsJsonArray("items").single().asJsonObject["url"].asString
        )
        assertEquals(2, result.data["nextPageOffset"].asInt)
    }

    /** 无关的非空页可以回退，但更换来源不能丢失用户投影的额外字段。 */
    @Test
    fun weakMatchesFallBackOnlyToAuthorizedAutomaticSources(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            DefaultSearchToolPresets.tool,
            DefaultSearchToolPresets.connection
        )
        val plan = WebSearchPlan(
            "web_search", listOf(
                WebSearchPlan.Source("one", "a", "da", 1, true, true),
                WebSearchPlan.Source("manual", "b", "db", 1, false, true),
                WebSearchPlan.Source("two", "c", "dc", 1, true, true),
            )
        )
        val call = ToolCallRequest(1, 0, "a", 1, "da", """{"query":"Kotlin"}""")
        val attempts = mutableListOf<String>()
        val result = plan.execute(call, base) {
            attempts += it.toolId
            val title = if (it.toolId == "a") "unrelated" else "Kotlin reference"
            ToolResult.Success(
                jsonObject(
                    "items" to jsonArray(
                        listOf(
                            jsonObject(
                                "title" to title,
                                "url" to "https://example.org",
                                "license" to "CC0"
                            )
                        )
                    )
                )
            )
        } as ToolResult.Success
        assertEquals(listOf("a", "c"), attempts)
        assertEquals("two", result.data["source"].asString)
        assertEquals(
            "CC0",
            result.data.getAsJsonArray("items").single().asJsonObject["license"].asString
        )
    }

    private companion object {
        val mEncoding by lazy {
            Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.O200K_BASE)
        }
    }
}
