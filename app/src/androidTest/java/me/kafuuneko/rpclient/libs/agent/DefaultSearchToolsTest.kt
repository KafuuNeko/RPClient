package me.kafuuneko.rpclient.libs.agent

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.AndroidHtmlTextExtractor
import me.kafuuneko.rpclient.libs.agent.connection.HttpAgentTools
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolInvoker
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolMapping
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigurationStatus
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 验证默认配置可以通过普通 HTTP 工具入口完成请求及 DuckDuckGo 结果映射。 */
@RunWith(AndroidJUnit4::class)
class DefaultSearchToolsTest {
    /** 新增读取模板只执行一次，不会恢复已删除的搜索来源或用户停用的读取器。 */
    @Test
    fun readerInitializesIndependentlyAndPreservesDeletion(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousSearch = AppModel.defaultSearchToolsInitialized
        val previousReader = AppModel.defaultReaderInitialized
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val configs = ToolConfigRepository(db, BuiltinToolRegistrations.catalog)
            AppModel.defaultSearchToolsInitialized = true
            AppModel.defaultReaderInitialized = false
            configs.initializeDefaultSearchTools()
            val reader = configs.tools().single()
            assertEquals("read_url", reader.name)
            assertTrue(reader.enabled)
            assertNull(reader.connectionId)
            // 模拟事务完成、初始化标志尚未保存的重试。
            configs.save(reader.copy(enabled = false))
            AppModel.defaultReaderInitialized = false
            configs.initializeDefaultSearchTools()
            assertFalse(configs.tools().single().enabled)
            configs.deleteTool(reader.id)
            configs.initializeDefaultSearchTools()
            assertTrue(configs.tools().isEmpty())
        } finally {
            AppModel.defaultReaderInitialized = previousReader
            AppModel.defaultSearchToolsInitialized = previousSearch
            db.close()
        }
    }

    /** 已有工具、重试、编辑与删除都应保留用户配置，预置项可以直接执行。 */
    @Test
    fun presetRunsThroughTheHttpToolAndRespectsUserChanges(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousInitialization = AppModel.defaultSearchToolsInitialized
        val previousReader = AppModel.defaultReaderInitialized
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val configs = ToolConfigRepository(db, BuiltinToolRegistrations.catalog)
            val existing = configs.template(readUrl = true)
            configs.save(existing)

            // 用已有自定义工具的数据库模拟首次启动，再模拟偏好落盘前中断。
            AppModel.defaultSearchToolsInitialized = false
            configs.initializeDefaultSearchTools()
            AppModel.defaultSearchToolsInitialized = false
            configs.initializeDefaultSearchTools()
            assertEquals(existing.name, configs.tool(existing.id)?.name)
            val expected = setOf(
                "duckduckgo_search",
                "yahoo_japan_search",
                "wikipedia_en_search",
                "wiby_search"
            )
            assertEquals(expected + existing.name, configs.tools().map { it.name }.toSet())
            val tool = configs.tools().single { it.name == "duckduckgo_search" }
            val connections = configs.connections()
            assertEquals(4, connections.size)
            val connection = connections.single { it.id == tool.connectionId }
            // 验证默认声明会合并，托管同名入口不冲突，且模型不能选择被策略排除的来源。
            val credentials = ToolCredentialRepository(context)
            val registry = ToolRegistry(
                mBase = HttpAgentTools(
                    mConfigurations = configs,
                    mInvoker = HttpToolInvoker(
                        mCredentials = credentials,
                        mHttp = fixtureToolHttpEngine(),
                        mHtml = AndroidHtmlTextExtractor()
                    ),
                    mStatus = ToolConfigurationStatus(
                        mConfigurations = configs,
                        mCredentials = credentials
                    )
                ).create(tools = configs.tools(), connections = connections)
            )
            val all = registry.available { true }
            val projected = WebSearchPlan.project(all)
            assertEquals(
                setOf("read_url", "web_search"),
                projected.map { it.definition.name }.toSet()
            )
            val plan = requireNotNull(projected.firstNotNullOfOrNull { it.search })
            assertEquals(expected, plan.sources.map { it.key }.toSet())
            assertEquals(tool.name, plan.sources.single { it.automatic }.key)
            val restricted = WebSearchPlan.project(registry.available { it.name != tool.name })
            val manual = restricted.firstNotNullOf { it.search }
            assertEquals(expected - tool.name, manual.sources.map { it.key }.toSet())
            assertTrue(manual.sources.none { it.automatic })
            withContext(WebToolSession(setOf("web_search"))) {
                val alias =
                    requireNotNull(WebSearchPlan.project(all).firstNotNullOfOrNull { it.search })
                assertEquals("web_search_1", alias.name)
                assertEquals(plan.sources, alias.sources)
            }
            val transport = HttpToolConfigCodec.connection(connection.configJson)
            assertEquals("https://html.duckduckgo.com/html/", transport.url)

            // 保留预置的参数绑定和响应映射，使用本地 HTML 样本验证完整测试入口。
            ToolFixtureServer {
                ToolFixtureServer.Reply(
                    body = mSearchPage,
                    type = "text/html; charset=utf-8"
                )
            }.use { server ->
                val invoker = HttpToolInvoker(
                    mCredentials = credentials,
                    mHttp = fixtureToolHttpEngine(),
                    mHtml = AndroidHtmlTextExtractor()
                )
                val http =
                    HttpAgentTools(
                        mConfigurations = configs,
                        mInvoker = invoker,
                        mStatus = ToolConfigurationStatus(
                            mConfigurations = configs,
                            mCredentials = credentials
                        )
                    )
                val timeout = transport.copy(timeoutMillis = 5000)
                configs.save(connection.copy(configJson = HttpToolConfigCodec.encode(timeout)))
                fun mode(raw: String) = HttpToolConfigCodec.mapping(raw).searchMode
                assertEquals(
                    SearchMode.Automatic,
                    mode(requireNotNull(configs.tool(tool.id)).mappingJson)
                )
                val fixtureConfig = HttpToolConfigCodec.encode(transport.copy(url = server.url))
                configs.save(connection.copy(configJson = fixtureConfig))
                val rebound = requireNotNull(configs.tool(tool.id))
                assertEquals(SearchMode.Manual, mode(rebound.mappingJson))
                assertEquals(
                    HttpToolConfigCodec.mapping(tool.mappingJson).html,
                    HttpToolConfigCodec.mapping(rebound.mappingJson).html
                )
                // 名称只负责展示和选择。普通工具不会因为使用旧前缀而加入搜索。
                suspend fun project() = WebSearchPlan.project(
                    tools = ToolRegistry(
                        mBase = http.create(
                            tools = configs.tools(),
                            connections = configs.connections()
                        )
                    ).available { true }
                )
                configs.save(rebound.copy(name = "custom_lookup"))
                val source =
                    project().firstNotNullOf { it.search }.sources.single { it.key == "custom_lookup" }
                assertEquals("custom_lookup", source.key)
                assertFalse(source.automatic)
                val standalone = HttpToolConfigCodec.mapping(rebound.mappingJson)
                    .copy(searchMode = SearchMode.None)
                configs.save(
                    value = rebound.copy(
                        name = "web_search_fake",
                        mappingJson = HttpToolConfigCodec.encode(standalone)
                    )
                )
                assertEquals(
                    expected - tool.name,
                    project().firstNotNullOf { it.search }.sources.map { it.key }.toSet()
                )
                configs.save(rebound)
                val query = "a&b +中文"
                val result = http.test(
                    id = tool.id,
                    expectedDigest = ToolConfigCodec.definition(
                        rebound,
                        configs.connection(connection.id)
                    ).configurationDigest,
                    arguments = jsonObject("query" to query)
                ) as ToolResult.Success
                val request = server.requests.single()
                val requestUrl =
                    (server.url.trimEnd('/') + request.target.split(' ')[1]).toHttpUrl()
                assertEquals(setOf("q"), requestUrl.queryParameterNames)
                assertEquals(query, requestUrl.queryParameter("q"))
                assertFalse("authorization" in request.headers)
                assertTrue(result.data["untrusted"].asBoolean)
                val hit = result.data.getAsJsonArray("items").single().asJsonObject
                assertEquals("Android & Kotlin", hit["title"].asString)
                assertEquals("https://example.com/reference", hit["url"].asString)
                assertEquals("A reference snippet.", hit["summary"].asString)

                // 草稿修改提取规则后可直接试运行，关闭预览不应改变已保存的工具。
                val draft = rebound.copy(
                    mappingJson = rebound.mappingJson.replace(
                        ".result__snippet",
                        "a.result__a"
                    )
                )
                val preview = http.preview(
                    draft = draft, connectionDigest = AgentJson.digest(fixtureConfig),
                    arguments = jsonObject("query" to "preview"), allowPrivateNetworkAccess = false
                ) as ToolResult.Success
                val item = preview.data.getAsJsonArray("items").single().asJsonObject
                assertEquals("Android & Kotlin", item["summary"].asString)
                assertEquals(rebound.mappingJson, configs.tool(tool.id)?.mappingJson)
                // 确认后连接配置改变时不得沿用旧预览授权。
                configs.save(connection.copy(configJson = HttpToolConfigCodec.encode(timeout)))
                val changed = runCatching {
                    http.preview(
                        draft = draft,
                        connectionDigest = AgentJson.digest(fixtureConfig),
                        arguments = jsonObject("query" to "stale"),
                        allowPrivateNetworkAccess = false
                    )
                }
                assertTrue(changed.exceptionOrNull() is ToolConfigValidationException)
                assertEquals(2, server.requests.size)
            }

            configs.deleteTool(tool.id)
            configs.deleteConnection(connection.id)
            configs.initializeDefaultSearchTools()
            assertNull(configs.tool(tool.id))
            assertNull(configs.connection(connection.id))
        } finally {
            AppModel.defaultSearchToolsInitialized = previousInitialization
            AppModel.defaultReaderInitialized = previousReader
            db.close()
        }
    }

    /** RSS 响应中的文档类型不得进入资料页。 */
    @Test
    fun rssRejectsDocumentType() {
        val payload = ToolHttpPayload(
            text = "<!DOCTYPE rss SYSTEM 'https://example.invalid/feed.dtd'>$mFeed",
            contentType = "text/xml"
        )
        val result =
            HttpToolResultCodec.map(
                payload = payload,
                mapping = HttpToolMapping(responsePath = "/items"),
                offset = 0
            )
        assertEquals(
            ToolErrorCode.HTTP_INVALID_RESPONSE,
            (result as ToolResult.RecoverableError).code
        )
    }

    private val mSearchPage = """
        <form class="header__form" action="/html/"></form>
        <div id="links" class="results">
          <div class="result web-result">
            <a class="result__a" href="https://example.com/reference">Android &amp; Kotlin</a>
            <span class="result__snippet">A reference snippet.</span>
          </div>
        </div>
    """.trimIndent()

    private val mFeed = """
        <rss version="2.0"><channel><title>Sample</title><item>
          <title>Android &amp; Kotlin</title>
          <link>https://example.com/reference</link>
          <description><![CDATA[A reference snippet.]]></description>
        </item></channel></rss>
    """.trimIndent()
}
