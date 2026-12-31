package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.net.UnknownHostException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.createAppModules
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.AgentHttpServer
import me.kafuuneko.rpclient.libs.agent.ToolFixtureServer
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.ToolAuthMode
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpEngine
import me.kafuuneko.rpclient.libs.agent.connection.mcp.MODERN_MCP
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpClient
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpEndpoint
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.llm.LLMClientFactory
import me.kafuuneko.rpclient.libs.llm.adapter.streamLines
import me.kafuuneko.rpclient.libs.llm.embedding.EmbeddingClient
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingHeaders
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** 回环服务验证原始 HTTP 流量、同库分表存储及模型日志兼容性。 */
@RunWith(AndroidJUnit4::class)
class HttpRequestLogTest {
    private val mContext = InstrumentationRegistry.getInstrumentation().targetContext
    private val mDatabase =
        Room.inMemoryDatabaseBuilder(mContext, RequestLogDatabase::class.java).build()
    private val mApp = koinApplication {
        modules(createAppModules(), module {
            single<RequestLogDatabase> { mDatabase }
        })
    }
    private val mLogs = mApp.koin.get<HttpRequestLogRepository>()
    private val mClient = mApp.koin.get<OkHttpClient>()
    private val mDebug = AppModel.debugModeEnabled

    /** 使用内存数据库隔离用户历史。 */
    @Before
    fun enable() {
        AppModel.debugModeEnabled = true
    }

    /** 恢复全局偏好并释放容器。 */
    @After
    fun close() {
        AppModel.debugModeEnabled = mDebug
        mApp.close()
        mDatabase.close()
    }

    /** 被阻止的自动重发不得产生额外的调试日志。 */
    @Test
    fun blockedWriteRetriesNeverCreatePhantomLogs() = runBlocking {
        val http = mApp.koin.get<ToolHttpEngine>()
        ToolFixtureServer {
            ToolFixtureServer.Reply(
                "busy",
                status = 503,
                retryAfter = 0
            )
        }.use { server ->
            val url = server.url.replace("tool.fixture", "127.0.0.1")
            val post = HttpToolConnection(url = url, method = "POST")
            assertEquals(503, http.execute(post, emptyMap(), body = "{}").status)
            val delete = post.copy(method = "DELETE")
            assertTrue(runCatching { http.execute(delete, emptyMap(), body = null) }.isFailure)
            // 每次业务请求只对应一次真实传输及其原始失败响应。
            assertEquals(2, server.requests.size)
            val rows = mLogs.page(Long.MAX_VALUE, 10)
            assertEquals(listOf(503, 503), rows.map { it.status })
            assertEquals(
                "busy",
                mLogs.preview(rows.last().id, response = true, maxChars = 8192).body
            )
        }
    }

    /** 同一客户端切换开关，验证原始认证、回显和向量没有被协议层过滤。 */
    @Test
    fun debugSwitchCoversSearchMcpAndEmbeddings(): Unit = runBlocking {
        val vector = """{"data":[{"index":0,"embedding":[3,4]}]}"""
        ToolFixtureServer { request ->
            val body = when {
                request.target.startsWith("GET") -> "echo fixture-key"
                request.target.contains("embeddings") -> vector
                else -> {
                    val id = AgentJson.parse(request.body).asJsonObject["id"]
                    """{"jsonrpc":"2.0","id":$id,"result":{"supportedVersions":["$MODERN_MCP"]}}"""
                }
            }
            ToolFixtureServer.Reply(body)
        }.use { server ->
            val url = server.url.replace("tool.fixture", "127.0.0.1")
            val http = mApp.koin.get<ToolHttpEngine>()
            val config = HttpToolConnection(
                url = url,
                authMode = ToolAuthMode.Query,
                authHeader = "key",
            )
            // 业务层仍脱敏，日志保留查询参数及原始回显。
            AppModel.debugModeEnabled = false
            http.execute(config = config, query = emptyMap(), body = null, secret = "fixture-key")
            AppModel.debugModeEnabled = true
            val result = http.execute(
                config = config,
                query = mapOf("q" to "hello"),
                body = null,
                secret = "fixture-key"
            )
            assertEquals("echo [redacted]", result.text)
            val endpoint = McpEndpoint.decode(
                McpEndpoint.binding(
                    url = url,
                    bearer = "fixture-key",
                    customHeaders = emptyList()
                )
            )
            McpClient(endpoint, mApp.koin.get()).use { it.connect() }
            mApp.koin.get<EmbeddingClient>().embed(
                url + "embeddings",
                "fixture",
                null,
                embeddingHeaders("fixture-key", ""),
                listOf("input"),
            )
            // 每次网络派发只产生一条记录，MCP 一次性请求体没有重复发送。
            assertEquals(4, server.requests.size)
            val rows = mLogs.page(Long.MAX_VALUE, 10)
            assertEquals(3, rows.size)
            assertTrue(rows.last().url.endsWith("q=hello&key=fixture-key"))
            assertEquals(
                "echo fixture-key",
                mLogs.preview(rows.last().id, response = true, maxChars = 8192).body
            )
            val discovery = mLogs.preview(rows[1].id, response = false, maxChars = 8192)
            assertTrue(discovery.log.requestHeaders.contains("Bearer fixture-key"))
            assertEquals(server.requests[2].body, discovery.body)
            assertEquals(
                vector,
                mLogs.preview(rows.first().id, response = true, maxChars = 8192).body
            )
            assertTrue(mDatabase.getLLMRequestLogDao().getLogOverviews(32, 10).isEmpty())
        }
    }

    /** 同一个模型调用分别写入模型表和 HTTP 表，清理 HTTP 日志不改变模型日志。 */
    @Test
    fun modelRequestPersistsIndependently(): Unit = runBlocking {
        val raw = """{"choices":[{"message":{"content":"hello"}}]}"""
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(raw) }.use { server ->
            val modelLogs = mApp.koin.get<LLMRequestLogRepository>()
            val provider = LLMProviderConfig(
                name = "Test", providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible, baseUrl = server.baseUrl,
                apiKey = "fixture-key", model = "test",
            )
            LLMClientFactory(mClient, modelLogs).create(provider).generate("hello")
            val id = mLogs.page(Long.MAX_VALUE, 10).single().id
            assertEquals(raw, mLogs.preview(id, response = true, maxChars = 8192).body)
            // 清除传输日志后，模型请求的独立预览必须仍可读取。
            mLogs.clear()
            assertTrue(mLogs.page(Long.MAX_VALUE, 10).isEmpty())
            assertEquals(raw, modelLogs.getLogOverviews(200, 10).single().responsePreview)
        }
    }

    /** 主线程收集方在终态行提前返回时，关闭动作仍须把最后一块日志和耗时写入 Room。 */
    @Test
    fun mainCollectorClosesStreamWithCompleteLog(): Unit = runBlocking {
        val first = "data: start\n\n"
        val last = "data: done\n"
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(
                body = last,
                firstFrame = first,
                delayMillis = 150,
                stream = true,
                hold = true,
            )
        }.use { server ->
            // 故意不等 EOF，让首帧与尾段分别经过记录器的即时写入和关闭收尾。
            val request = Request.Builder().url(server.baseUrl).post("{}".toRequestBody()).build()
            withContext(Dispatchers.Main) {
                mClient.streamLines(request).first { it == last.trimEnd() }
            }
            val row = mLogs.page(Long.MAX_VALUE, 10).single()
            assertNotNull(row.durationMillis)
            assertEquals(first + last, mLogs.preview(row.id, response = true, maxChars = 8192).body)
        }
    }

    /** 长连接在消费过程中即可查看片段，主动取消后保留已读内容。 */
    @Test
    fun streamIsNotDrainedBeforeConsumption() {
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(
                body = "data: first\n\n",
                stream = true,
                hold = true
            )
        }.use { server ->
            val call = mClient.newCall(
                Request.Builder().url(server.baseUrl).post("{}".toRequestBody()).build()
            )
            call.execute().use { response ->
                // 服务端保持连接，在主动取消前就应能查看已消费的片段。
                assertEquals("data: first", response.body!!.source().readUtf8Line())
                val id = mLogs.page(Long.MAX_VALUE, 10).single().id
                assertTrue(mLogs.preview(id, response = true, maxChars = 8192).body.isNotEmpty())
                call.cancel()
            }
            val row = mLogs.page(Long.MAX_VALUE, 10).single()
            assertTrue(row.failed)
            assertEquals(
                "data: first\n\n",
                mLogs.preview(row.id, response = true, maxChars = 8192).body
            )
        }
    }

    /** 大正文跨越存储块和预览边界，保留代理对、重复认证头及原始编码内容。 */
    @Test
    fun largePayloadRoundTripsAcrossChunks() {
        val text = "a".repeat(8191) + "🙂" + "测试".repeat(14000)
        ToolFixtureServer { ToolFixtureServer.Reply(text) }.use { server ->
            val request = Request.Builder()
                .url(server.url.replace("tool.fixture", "127.0.0.1"))
                .addHeader("Cookie", "first=one")
                .addHeader("Cookie", "second=two")
                .post(text.toRequestBody())
                .build()
            mClient.newCall(request).execute().use { assertEquals(text, it.body!!.string()) }
            val id = mLogs.page(Long.MAX_VALUE, 10).single().id
            // 原始值不能经过 OkHttp 的头部脱敏或模型日志的长编码内容过滤。
            val preview = mLogs.preview(id, response = false, maxChars = 8192)
            assertTrue(preview.log.requestHeaders.contains("Cookie: first=one\r\nCookie: second=two"))
            assertTrue(preview.hasMore)
            assertEquals("a".repeat(8191), preview.body)

            // 预览边界不能截断表情，完整读取超出预算时也不能返回残缺的正文。
            for (response in listOf(false, true)) {
                assertNull(mLogs.readFullTextIfWithin(id, response, maxChars = text.length - 1))
                assertEquals(text, mLogs.readFullTextIfWithin(id, response, maxChars = text.length))
            }
        }
    }

    /** 连接前异常和未被业务读取的错误体也应保留。 */
    @Test
    fun capturesFailuresAndIgnoredErrorBody() {
        val failing = mClient.newBuilder().dns(object : Dns {
            override fun lookup(hostname: String) = throw UnknownHostException(hostname)
        }).build()
        val request = Request.Builder().url("https://fixture.invalid/").build()
        assertTrue(runCatching {
            failing.newCall(request).execute()
        }.exceptionOrNull() is IOException)
        assertTrue(mLogs.page(Long.MAX_VALUE, 10).single().failed)
        ToolFixtureServer {
            ToolFixtureServer.Reply(
                body = "raw error",
                status = 401
            )
        }.use { server ->
            val url = server.url.replace("tool.fixture", "127.0.0.1")
            mClient.newCall(Request.Builder().url(url).build()).execute().close()
            val row = mLogs.page(Long.MAX_VALUE, 10).first()
            assertEquals(401, row.status)
            assertNotNull(row.durationMillis)
            assertEquals("raw error", mLogs.preview(row.id, response = true, maxChars = 8192).body)
        }
        // 未被业务读取的 2xx 成功探测响应关闭时不得由日志拦截器补读正文。
        ToolFixtureServer {
            ToolFixtureServer.Reply(
                body = "unread success body",
                status = 200,
            )
        }.use { server ->
            val url = server.url.replace("tool.fixture", "127.0.0.1")
            mClient.newCall(Request.Builder().url(url).build()).execute().close()
            val row = mLogs.page(Long.MAX_VALUE, 10).first()
            assertEquals(200, row.status)
            assertNotNull(row.durationMillis)
            assertEquals("", mLogs.preview(row.id, response = true, maxChars = 8192).body)
        }
    }
}
