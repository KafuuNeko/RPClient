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
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.llm.tool.functionDefinition
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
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
        val payload = ToolHttpPayload(
            text = html,
            contentType = "text/html",
            finalUrl = "https://example.com/post/1"
        )
        return reader.render(
            payload = payload,
            session = mSession,
            html = mHtml
        ) as ToolResult.Success
    }

    /** 用真实协议声明核对默认搜索工具与网页读取器的总预算。 */
    @Test
    fun defaultWebDefinitionsStayWithinBudget() {
        val base = ToolConfigCodec.definition(
            tool = DefaultSearchToolPresets.duckDuckGo.tool,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search",
            sources = DefaultSearchToolPresets.all.map { preset ->
                WebSearchPlan.Source(
                    key = preset.tool.name,
                    id = preset.tool.id,
                    digest = "digest",
                    version = 1,
                    automatic = HttpToolConfigCodec.mapping(preset.tool.mappingJson).searchMode == SearchMode.Automatic,
                    read = true
                )
            }
        )
        val reader = ToolDefinition(
            id = DefaultSearchToolPresets.READER_ID,
            name = "read_url",
            description = DefaultSearchToolPresets.READER_DESCRIPTION,
            parametersJson = DefaultSearchToolPresets.READER_SCHEMA,
            kind = "ReadUrl"
        )

        // 按 OpenAI Compatible 的函数信封和公共 Schema 计量，不计聊天历史和消息包装。
        fun count(tools: List<AgentToolDefinition>): Int =
            mEncoding.countTokens(jsonArray(tools.map {
                jsonObject("type" to "function", "function" to functionDefinition(it))
            }).toString())

        val search = plan.definition(base)
        val unified =
            count(listOf(search, ToolConfigCodec.definition(tool = reader, connection = null)))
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

    /** 图片直链容忍多余属性，但 HTML 仍需要指定要读取的元素。 */
    @Test
    fun directImagesIgnoreHtmlFieldsWithoutWeakeningHtmlValidation() {
        val reader = WebPageReader.parse(ToolConfigCodec.parse("""{"fields":["alt","src"]}"""))
        fun render(type: String) = reader.render(
            payload = ToolHttpPayload(
                text = "",
                contentType = type,
                metadataOnly = type == "image/jpeg"
            ),
            session = mSession,
            html = mHtml
        )
        assertTrue(render("image/jpeg") is ToolResult.Success)
        val error = render("text/html") as ToolResult.RecoverableError
        assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, error.code)
        assertFalse(error.hint.orEmpty().contains("fields=[]"))
    }

    /** 配置和运行阶段都应拒绝类型不符的网页参数。 */
    @Test
    fun readerRejectsInvalidArgumentShapes() {
        val reader = ToolDefinition(
            id = DefaultSearchToolPresets.READER_ID, name = "read_url", description = "reader",
            parametersJson = DefaultSearchToolPresets.READER_SCHEMA,
            kind = "ReadUrl",
        )
        // 编辑读取器时不能将已知参数改为无法执行的类型。
        for (key in listOf("url", "select", "find", "fields")) {
            val schema = ToolConfigCodec.parse(reader.parametersJson)
            schema.getAsJsonObject("properties").add(key, jsonObject("type" to "integer"))
            assertThrows(ToolConfigValidationException::class.java) {
                ToolConfigCodec.checkedTool(
                    reader.copy(parametersJson = schema.toString()),
                    emptySet()
                )
            }
        }
        // 空筛选项与省略时读取相同正文，显式 null 和非字符串仍应被拒绝。
        val emptyFilters = """{"url":"https://example.com","select":"","find":""}"""
        val html = "<p>Visible text</p>"
        assertEquals(page(html, "{}").data, page(html, emptyFilters).data)
        for (raw in listOf(
            """{"url":42}""", """{"url":" "}""", """{"fields":"text"}""", """{"fields":[null]}""",
            """{"select":false}""", """{"select":null}""", """{"find":42}""", """{"find":null}""",
            """{"fields":[""]}"""
        )) {
            val error = assertThrows(ToolPreparationException::class.java) {
                WebPageReader.parse(ToolConfigCodec.parse(raw))
            }
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, error.code)
        }
        assertTrue(WebPageReader.parse(ToolConfigCodec.parse("""{"fields":[]}""")).metadataOnly)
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
                    arguments = ToolConfigCodec.parse(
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

    /** 搜索和网页中的局域网链接跟随同一个开关，嵌入凭据的地址始终丢弃。 */
    @Test
    fun localLinksFollowPolicyInSearchAndReader(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            tool = DefaultSearchToolPresets.duckDuckGo.tool,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search",
            sources = listOf(
                WebSearchPlan.Source(
                    key = "test",
                    id = "a",
                    digest = "d",
                    version = 1,
                    automatic = true,
                    read = true
                )
            )
        )
        val call = ToolCallRequest(
            stepId = 1,
            ordinal = 0,
            toolId = "a",
            contractVersion = 1,
            definitionDigest = "d",
            argumentsJson = """{"query":"page"}"""
        )
        val urls = listOf("http://192.168.1.8/page", "http://user:pass@192.168.1.8/page")
        val payload = ToolHttpPayload(
            text = urls.joinToString { "<a href='$it'>page</a>" },
            contentType = "text/html"
        )
        // 只投影链接，不发起请求。
        for (allow in listOf(false, true)) {
            val search = plan.execute(call = call, base = base, allowPrivateNetworkAccess = allow) {
                ToolResult.Success(jsonObject("items" to jsonArray(urls.map { jsonObject("url" to it) })))
            } as ToolResult.Success
            val reader = WebPageReader.parse(
                arguments = ToolConfigCodec.parse("""{"select":"a","fields":["href"]}"""),
                allowPrivateNetworkAccess = allow
            )
            val page = reader.render(
                payload = payload,
                session = mSession,
                html = mHtml
            ) as ToolResult.Success
            for (result in listOf(page, search)) {
                val items = result.data.getAsJsonArray("items")
                assertEquals(if (allow) 1 else 0, items.size())
                assertEquals(allow, items.toString().contains(urls.first()))
            }
        }
    }

    /** 同一任务的普通读取允许重用，独立授权及新任务不能继承数据。 */
    @Test
    fun pageCacheIsScopedAndExcludesFailures(): Unit = runBlocking {
        var calls = 0
        suspend fun fetch(session: WebToolSession, id: String, error: Boolean = false) =
            session.read(toolKey = id, url = "url") {
                calls++
                ToolHttpPayload(
                    text = "text",
                    contentType = "text/plain",
                    status = if (error) 403 else 200
                )
            }
        fetch(session = mSession, id = "one", error = true)
        fetch(session = mSession, id = "one")
        fetch(session = mSession, id = "one")
        fetch(session = mSession, id = "two")
        fetch(session = WebToolSession(), id = "one")
        assertEquals(4, calls)
    }

    /** 回退保留原始请求身份，不能跨越拒绝、续页或用户显式指定的来源。 */
    @Test
    fun searchUsesIndependentAttemptsAndHonorsSourceAndBudget(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            tool = DefaultSearchToolPresets.duckDuckGo.tool,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search", sources = listOf(
                WebSearchPlan.Source(
                    key = "fixture",
                    id = "b",
                    digest = "db",
                    version = 1,
                    automatic = true,
                    read = true
                ),
                WebSearchPlan.Source(
                    key = "duckduckgo",
                    id = "d",
                    digest = "dd",
                    version = 1,
                    automatic = true,
                    read = true
                ),
                WebSearchPlan.Source(
                    key = "web_search_custom",
                    id = "n",
                    digest = "dn",
                    version = 1,
                    automatic = false,
                    read = true
                )
            )
        )
        val call = ToolCallRequest(
            stepId = 9,
            ordinal = 3,
            toolId = "b",
            contractVersion = 1,
            definitionDigest = "db",
            argumentsJson = """{"query":"雪","limit":2}"""
        )
        val attempts = mutableListOf<ToolCallRequest>()
        // 首个来源限流时第二个来源仍以自身的权限与参数派发。
        val response = plan.execute(call = call, base = base) {
            attempts += it
            if (it.toolId == "b") ToolResult.RecoverableError(
                ToolErrorCode.HTTP_REMOTE_ERROR,
                httpStatus = 429
            )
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
        plan.execute(
            call = call,
            base = base
        ) { attempts += it; ToolResult.RecoverableError("user_declined") }
        assertEquals("b", attempts.single().toolId)
        attempts.clear()
        plan.execute(
            call = call.copy(argumentsJson = """{"query":"q","source":"web_search_custom","page_offset":2}"""),
            base = base
        ) {
            attempts += it
            ToolResult.RecoverableError(ToolErrorCode.HTTP_RATE_LIMITED)
        }
        assertEquals("n", attempts.single().toolId)
        val invalid = plan.execute(
            call = call.copy(argumentsJson = """{"query":"q","page_offset":2}"""),
            base = base
        ) { error("Unexpected dispatch") }
        assertTrue(invalid is ToolResult.RecoverableError)
    }

    /** 手动来源不因仅剩一个就自动发送，名称前缀不参与授权。 */
    @Test
    fun manualSearchRequiresSelectionAndPostCannotRunAutomatically(): Unit = runBlocking {
        val preset = DefaultSearchToolPresets.duckDuckGo.tool
        val base = ToolConfigCodec.definition(
            tool = preset,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search", sources = listOf(
                WebSearchPlan.Source(
                    key = "web_search_custom",
                    id = "c",
                    digest = "digest",
                    version = 1,
                    automatic = false,
                    read = true
                )
            )
        )
        val call = ToolCallRequest(
            stepId = 1,
            ordinal = 0,
            toolId = "c",
            contractVersion = 1,
            definitionDigest = "digest",
            argumentsJson = """{"query":"sample"}"""
        )
        val missing = plan.execute(call = call, base = base) { error("Unexpected dispatch") }
        assertTrue(missing is ToolResult.RecoverableError)
        // 保存时即拒绝会自动重放的 POST 绑定，手动来源仍需走正常确认。
        val mapping = HttpToolConfigCodec.mapping(preset.mappingJson)
        val schema = ToolSchemaCodec.decode(preset.parametersJson)
        assertThrows(IllegalArgumentException::class.java) {
            ToolConfigCodec.validateBindings(schema, mapping, ToolHttpMethod.Post)
        }
        val manual = mapping.copy(searchMode = SearchMode.Manual)
        ToolConfigCodec.validateBindings(schema, manual, ToolHttpMethod.Post)
    }

    /** 续页从上游实际消费的位置开始，过滤掉的条目也占用偏移。 */
    /** 损坏的资料页必须报告映射错误，合法页则按原始位置跳过不可用链接。 */
    @Test
    fun searchCursorSkipsInvalidLinks(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            tool = DefaultSearchToolPresets.duckDuckGo.tool,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search", sources = listOf(
                WebSearchPlan.Source(
                    key = "custom",
                    id = "c",
                    digest = "digest",
                    version = 1,
                    automatic = false,
                    read = true
                )
            )
        )
        val args = """{"query":"sample","source":"custom","limit":1}"""
        val call = ToolCallRequest(
            stepId = 1,
            ordinal = 0,
            toolId = "c",
            contractVersion = 1,
            definitionDigest = "digest",
            argumentsJson = args
        )
        // 错误类型的条目集合不能抛出类型转换异常或制造空命中。
        val invalid = plan.execute(call = call, base = base) {
            ToolResult.Success(data = jsonObject("items" to "invalid"))
        }
        assertEquals(
            ToolErrorCode.HTTP_INVALID_RESPONSE,
            (invalid as ToolResult.RecoverableError).code
        )
        // 过滤掉不可用链接后仍按上游原始下标续读。
        val result = plan.execute(
            call = call,
            base = base
        ) {
            ToolResult.Success(
                data = jsonObject(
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
            tool = DefaultSearchToolPresets.duckDuckGo.tool,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search", sources = listOf(
                WebSearchPlan.Source(
                    key = "one",
                    id = "a",
                    digest = "da",
                    version = 1,
                    automatic = true,
                    read = true
                ),
                WebSearchPlan.Source(
                    key = "manual",
                    id = "b",
                    digest = "db",
                    version = 1,
                    automatic = false,
                    read = true
                ),
                WebSearchPlan.Source(
                    key = "two",
                    id = "c",
                    digest = "dc",
                    version = 1,
                    automatic = true,
                    read = true
                ),
            )
        )
        val call = ToolCallRequest(
            stepId = 1,
            ordinal = 0,
            toolId = "a",
            contractVersion = 1,
            definitionDigest = "da",
            argumentsJson = """{"query":"Kotlin"}"""
        )
        val attempts = mutableListOf<String>()
        val result = plan.execute(call = call, base = base) {
            attempts += it.toolId
            val title = if (it.toolId == "a") "unrelated" else "Kotlin reference"
            ToolResult.Success(
                data = jsonObject(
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

    /** 切换来源遇到主动时限跳过时，保留已有弱匹配结果并停止继续尝试后续来源。 */
    @Test
    fun activeTimeLimitPreservesWeakSearchFallback(): Unit = runBlocking(mSession) {
        val base = ToolConfigCodec.definition(
            tool = DefaultSearchToolPresets.duckDuckGo.tool,
            connection = DefaultSearchToolPresets.duckDuckGo.connection
        )
        val plan = WebSearchPlan(
            name = "web_search", sources = listOf(
                WebSearchPlan.Source(
                    key = "one",
                    id = "a",
                    digest = "da",
                    version = 1,
                    automatic = true,
                    read = true
                ),
                WebSearchPlan.Source(
                    key = "two",
                    id = "b",
                    digest = "db",
                    version = 1,
                    automatic = true,
                    read = true
                ),
                WebSearchPlan.Source(
                    key = "three",
                    id = "c",
                    digest = "dc",
                    version = 1,
                    automatic = true,
                    read = true
                ),
            )
        )
        val call = ToolCallRequest(
            stepId = 1,
            ordinal = 0,
            toolId = "a",
            contractVersion = 1,
            definitionDigest = "da",
            argumentsJson = """{"query":"Kotlin"}"""
        )

        // 首源已返回弱匹配候选，次源因超时跳过时应保留首源结果而非回传错误。
        val weakAttempts = mutableListOf<String>()
        val kept = plan.execute(call = call, base = base) {
            weakAttempts += it.toolId
            when (it.toolId) {
                "a" -> ToolResult.Success(
                    data = jsonObject(
                        "items" to jsonArray(
                            listOf(
                                jsonObject("title" to "unrelated", "url" to "https://example.org/1")
                            )
                        )
                    )
                )

                "b" -> ToolResult.RecoverableError(ToolErrorCode.ACTIVE_TIME_LIMIT)
                else -> error("Should not dispatch source c after active time limit")
            }
        } as ToolResult.Success
        assertEquals(listOf("a", "b"), weakAttempts)
        assertEquals("one", kept.data["source"].asString)
        assertTrue(kept.data["weakMatch"].asBoolean)

        // 首源本身失败且无回退候选时，应直接返回时限错误并停止后续来源。
        val errorAttempts = mutableListOf<String>()
        val skipped = plan.execute(call = call, base = base) {
            errorAttempts += it.toolId
            when (it.toolId) {
                "a" -> ToolResult.RecoverableError(ToolErrorCode.HTTP_RATE_LIMITED)
                "b" -> ToolResult.RecoverableError(ToolErrorCode.ACTIVE_TIME_LIMIT)
                else -> error("Should not dispatch source c after active time limit")
            }
        } as ToolResult.RecoverableError
        assertEquals(listOf("a", "b"), errorAttempts)
        assertEquals(ToolErrorCode.ACTIVE_TIME_LIMIT, skipped.code)
    }

    private companion object {
        val mEncoding by lazy {
            Encodings.newDefaultEncodingRegistry().getEncoding(EncodingType.O200K_BASE)
        }
    }
}
