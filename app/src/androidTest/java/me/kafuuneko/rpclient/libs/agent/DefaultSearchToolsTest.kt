package me.kafuuneko.rpclient.libs.agent

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.AndroidHtmlTextExtractor
import me.kafuuneko.rpclient.libs.agent.connection.HttpAgentTools
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolInvoker
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolMapping
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigurationStatus
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.connection.ToolJsonPointer
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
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

/** 验证默认配置可以通过普通 HTTP 工具入口完成请求及 RSS 映射。 */
@RunWith(AndroidJUnit4::class)
class DefaultSearchToolsTest {
    /** 已有工具、重试、编辑与删除都应保留用户配置，预置项可以直接执行。 */
    @Test
    fun presetRunsThroughTheHttpToolAndRespectsUserChanges(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousInitialization = AppModel.defaultSearchToolsInitialized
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
            assertEquals(
                setOf(
                    existing.name,
                    "bing_search",
                    "duckduckgo_search",
                    "google_news_search",
                    "google_search"
                ),
                configs.tools().map { it.name }.toSet(),
            )
            val tool = configs.tools().single { it.name == "bing_search" }
            val connections = configs.connections()
            assertEquals(4, connections.size)
            assertTrue(connections.all { HttpToolConfigCodec.connection(it.configJson).allowPrivateAddresses })
            val connection = connections.single { it.id == tool.connectionId }
            val transport = HttpToolConfigCodec.connection(connection.configJson)
            assertEquals("https://www.bing.com/search", transport.url)

            // 保留预置的参数绑定和响应映射，使用本地 RSS 样本验证完整测试入口。
            ToolFixtureServer {
                ToolFixtureServer.Reply(
                    mFeed,
                    "text/xml; charset=utf-8"
                )
            }.use { server ->
                val credentials = ToolCredentialRepository(context)
                val invoker = HttpToolInvoker(
                    credentials,
                    fixtureToolHttpEngine(),
                    AndroidHtmlTextExtractor()
                )
                val http =
                    HttpAgentTools(configs, invoker, ToolConfigurationStatus(configs, credentials))
                val fixtureConfig = HttpToolConfigCodec.encode(transport.copy(url = server.url))
                configs.save(connection.copy(configJson = fixtureConfig))
                val query = "a&b +中文"
                val result = http.test(tool.id, jsonObject("query" to query)) as ToolResult.Success
                val request = server.requests.single()
                val requestUrl =
                    (server.url.trimEnd('/') + request.target.split(' ')[1]).toHttpUrl()
                assertEquals("rss", requestUrl.queryParameter("format"))
                assertEquals(query, requestUrl.queryParameter("q"))
                assertFalse("authorization" in request.headers)
                assertTrue(result.data["untrusted"].asBoolean)
                val hit = result.data.getAsJsonArray("items").single().asJsonObject
                assertEquals("Android & Kotlin", hit["title"].asString)
                assertEquals("https://example.com/reference", hit["url"].asString)
                assertEquals("A reference snippet.", hit["summary"].asString)
            }

            configs.deleteTool(tool.id)
            configs.deleteConnection(connection.id)
            configs.initializeDefaultSearchTools()
            assertNull(configs.tool(tool.id))
            assertNull(configs.connection(connection.id))
        } finally {
            AppModel.defaultSearchToolsInitialized = previousInitialization
            db.close()
        }
    }

    /** Google 搜索只使用工具连接的凭据，并从 Gemini 的搜索引用中返回链接。 */
    @Test
    fun googleSearchUsesItsOwnCredentialAndGroundedLinks(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val previousInitialization = AppModel.defaultSearchToolsInitialized
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val credentials = ToolCredentialRepository(context)
        try {
            val configs = ToolConfigRepository(db, BuiltinToolRegistrations.catalog)
            AppModel.defaultSearchToolsInitialized = false
            configs.initializeDefaultSearchTools()
            val tool = configs.tools().single { it.name == "google_search" }
            val connection = configs.connections().single { it.id == tool.connectionId }
            val invoker =
                HttpToolInvoker(credentials, fixtureToolHttpEngine(), AndroidHtmlTextExtractor())
            val http =
                HttpAgentTools(configs, invoker, ToolConfigurationStatus(configs, credentials))
            val arguments = jsonObject("query" to "Android 协程")
            val disabled = http.test(tool.id, arguments) as ToolResult.FatalError
            assertEquals(ToolErrorCode.TOOL_AUTHORIZATION_REVOKED, disabled.code)

            configs.save(tool.copy(enabled = true))
            val unavailable = http.test(tool.id, arguments) as ToolResult.RecoverableError
            assertEquals(ToolErrorCode.HTTP_NEEDS_CONFIGURATION, unavailable.code)

            // 用带引用的本地响应验证请求和字段映射，无需依赖远端账号。
            val secret = "fixture-google-tool-key"
            val reference = credentials.save(secret)
            try {
                ToolFixtureServer { ToolFixtureServer.Reply(mGoogleResponse) }.use { server ->
                    val transport = HttpToolConfigCodec.connection(connection.configJson)
                    val fixture = transport.copy(url = server.url, credentialRef = reference)
                    configs.save(connection.copy(configJson = HttpToolConfigCodec.encode(fixture)))
                    val result = http.test(tool.id, arguments) as ToolResult.Success
                    val request = server.requests.single()
                    assertTrue(request.target.startsWith("POST "))
                    assertEquals(secret, request.headers["x-goog-api-key"])
                    val body = AgentJson.parse(request.body)
                    assertEquals(
                        "Android 协程",
                        ToolJsonPointer.read(body, "/contents/0/parts/0/text")?.asString
                    )
                    assertTrue(
                        ToolJsonPointer.read(
                            body,
                            "/tools/0/googleSearch"
                        )?.isJsonObject == true
                    )
                    val item = result.data.getAsJsonArray("items").single().asJsonObject
                    assertEquals("Android Developers", item["title"].asString)
                    assertEquals(
                        "https://developer.android.com/kotlin/coroutines",
                        item["url"].asString
                    )
                }
            } finally {
                credentials.delete(reference)
            }
        } finally {
            AppModel.defaultSearchToolsInitialized = previousInitialization
            db.close()
        }
    }

    /** RSS 响应中的文档类型不得进入资料页。 */
    @Test
    fun rssRejectsDocumentType() {
        val payload = ToolHttpPayload(
            "<!DOCTYPE rss SYSTEM 'https://example.invalid/feed.dtd'>$mFeed",
            "text/xml"
        )
        val result =
            HttpToolResultCodec.map(payload, HttpToolMapping(responsePath = "/items"), offset = 0)
        assertEquals(
            ToolErrorCode.HTTP_INVALID_RESPONSE,
            (result as ToolResult.RecoverableError).code
        )
    }

    private val mGoogleResponse = """
        {"candidates":[{"groundingMetadata":{"groundingChunks":[
          {"web":{"title":"Android Developers","uri":"https://developer.android.com/kotlin/coroutines"}}
        ]}}]}
    """.trimIndent()

    private val mFeed = """
        <rss version="2.0"><channel><title>Bing</title><item>
          <title>Android &amp; Kotlin</title>
          <link>https://example.com/reference</link>
          <description><![CDATA[A reference snippet.]]></description>
        </item></channel></rss>
    """.trimIndent()
}
