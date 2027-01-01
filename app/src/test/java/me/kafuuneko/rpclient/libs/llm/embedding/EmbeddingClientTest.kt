package me.kafuuneko.rpclient.libs.llm.embedding

import com.google.gson.JsonParser
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.classifyModelCatalogFailure
import okhttp3.OkHttpClient
import okio.buffer
import okio.source
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 使用回环 HTTP 夹具覆盖协议、错误脱敏和真实协程取消。 */
class EmbeddingClientTest {
    private val mServer = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
    private val mClients = CopyOnWriteArrayList<Socket>()
    private var mWorker: Thread? = null
    private val mClient = EmbeddingClient(OkHttpClient())
    private val mUrl = "http://127.0.0.1:${mServer.localPort}/v1/embeddings"
    private val mRequests = ConcurrentLinkedQueue<String>()

    @Volatile
    private var mBody = """{"data":[{"index":0,"embedding":[3,4]}]}"""

    @Volatile
    private var mStatus = 200

    @Volatile
    private var mDelay = 0L

    @Volatile
    private var mAuth = emptyList<String>()

    /** 只记录测试请求，不访问外部服务。 */
    @Before
    fun start() {
        mWorker = thread(isDaemon = true, name = "embedding-client-fixture") {
            while (!mServer.isClosed) {
                try {
                    val client = mServer.accept()
                    mClients.add(client)
                    try {
                        handleRequest(client)
                    } finally {
                        mClients.remove(client)
                        runCatching { client.close() }
                    }
                } catch (_: Exception) {
                    if (mServer.isClosed) break
                }
            }
        }
    }

    /** 每项独立释放端口与活动连接。 */
    @After
    fun stop() {
        runCatching { mServer.close() }
        mClients.forEach { runCatching { it.close() } }
        mWorker?.interrupt()
        mWorker?.join(1000)
    }

    /** 解析本地回环 HTTP 请求并按当前用例配置返回响应。 */
    private fun handleRequest(client: Socket) {
        client.soTimeout = 10_000
        val input = client.getInputStream().source().buffer()
        // 解析请求行与请求头，提取目标路径、认证头与正文长度。
        val requestLine = input.readUtf8LineStrict()
        val path = requestLine.substringAfter(' ').substringBefore(' ')
        var contentLength = 0L
        val authHeaders = mutableListOf<String>()
        while (true) {
            val line = input.readUtf8LineStrict()
            if (line.isEmpty()) break
            val name = line.substringBefore(':').trim()
            val value = line.substringAfter(':').trim()
            if (name.equals("Authorization", ignoreCase = true)) authHeaders += value
            if (name.equals("Content-Length", ignoreCase = true)) {
                contentLength = value.toLongOrNull() ?: 0L
            }
        }
        val body = if (contentLength > 0) input.readUtf8(contentLength) else ""
        val catalogRequest = path == "/v1/models" && requestLine.startsWith("GET ")
        if (!catalogRequest && path != "/v1/embeddings") {
            writeResponse(client, status = 404, bytes = ByteArray(0), location = null)
            return
        }
        // 先记录请求再模拟延迟，保证取消用例在等待前即可观测到请求。
        mAuth = authHeaders
        mRequests += body
        if (mDelay > 0) Thread.sleep(mDelay)
        val location = if (mStatus == 307) mUrl else null
        writeResponse(client, status = mStatus, bytes = mBody.toByteArray(), location = location)
    }

    private fun writeResponse(client: Socket, status: Int, bytes: ByteArray, location: String?) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(" Fixture\r\n")
            append("Content-Type: application/json\r\n")
            location?.let { append("Location: ").append(it).append("\r\n") }
            append("Connection: close\r\n")
            append("Content-Length: ").append(bytes.size).append("\r\n\r\n")
        }
        client.getOutputStream().apply {
            write(header.toByteArray())
            write(bytes)
            flush()
        }
    }

    private suspend fun request(count: Int = 1, dimensions: Int? = null, query: Boolean = false) =
        mClient.embed(
            url = mUrl, model = "fixture", dimensions = dimensions,
            headers = embeddingHeaders("unused", "Authorization: Custom\nx-extra: yes"),
            texts = List(count) { "item-$it" }, query = query,
        )

    /** 自建端点路径保留，禁止 URL 内携带认证或查询参数。 */
    @Test
    fun destinationIsUnambiguous() {
        assertEquals(mUrl, embeddingUrl("$mUrl/"))
        assertEquals(mUrl, embeddingUrl(mUrl.removeSuffix("embeddings")))
        assertNull(embeddingUrl("$mUrl?token=x"))
        assertNull(embeddingUrl("$mUrl#fragment"))
        assertNull(embeddingUrl("https://a:b@example.invalid/v1"))
        assertNull(embeddingUrl("file:///tmp"))
        assertEquals(0, embeddingHeaders("", "").size)
    }

    /** 专用目录只命中官方目标，自建网关仍保留自己的前缀和主机。 */
    @Test
    fun catalogKeepsTheConfiguredDestination() {
        assertEquals(
            "https://openrouter.ai/api/v1/embeddings/models",
            embeddingCatalogUrl("https://openrouter.ai/api/v1/embeddings"),
        )
        assertEquals(
            "https://api.siliconflow.cn/v1/models?sub_type=embedding",
            embeddingCatalogUrl("https://api.siliconflow.cn/v1/embeddings"),
        )
        val proxy = "https://example.invalid/proxy/openrouter.ai/api/v1"
        assertEquals("$proxy/models", embeddingCatalogUrl("$proxy/embeddings"))
    }

    /** 混合目录优先显示向量模型，保留私有别名，认证覆盖规则与向量请求一致。 */
    @Test
    fun catalogRetainsAliasesAndHonorsCustomAuth() = runBlocking {
        mBody = """{"data":[{"id":"alias"},{"id":"x","name":"Embedding"},{"id":"x"},{"id":" " }]}"""
        val models = mClient.listModels(
            url = mUrl,
            headers = embeddingHeaders("unused", "Authorization: Custom"),
        )
        assertEquals(listOf("x", "alias"), models.map { it.id })
        assertEquals(listOf("Custom"), mAuth)
        assertEquals("", mRequests.single())
    }

    /** 禁止跟随目录重定向，错误分类与诊断异常均不包含服务端回显。 */
    @Test
    fun catalogRejectsRedirectsAndDiscardsErrorBodies() = runBlocking {
        mBody = "private fixture"
        val cases = mapOf(
            307 to LLMModelCatalogFailure.HttpFailure(307),
            401 to LLMModelCatalogFailure.Unauthorized,
            404 to LLMModelCatalogFailure.UnsupportedEndpoint,
        )
        // 夹具会将重定向指回向量接口，若误跟随则请求计数会增加。
        for ((status, failure) in cases) {
            mStatus = status
            val error = runCatching {
                mClient.listModels(url = mUrl, headers = embeddingHeaders("", ""))
            }.exceptionOrNull() as LLMHttpStatusException
            assertEquals("", error.responseDetail)
            assertEquals(failure, classifyModelCatalogFailure(error))
        }
        assertEquals(cases.size, mRequests.size)
    }

    /** 验证批次还原、浮点编码和认证覆盖。 */
    @Test
    fun restoresOrderAndNormalizes() = runBlocking {
        assertArrayEquals(floatArrayOf(.6f, .8f), request().single(), 0f)
        val first = JsonParser.parseString(mRequests.first()).asJsonObject
        assertEquals("float", first["encoding_format"].asString)
        assertFalse(first.has("dimensions"))
        assertEquals(listOf("Custom"), mAuth)
        mBody = """{"data":[{"index":1,"embedding":[1,0]},{"index":0,"embedding":[0,2]}]}"""
        val batch = request(count = 2, dimensions = 2)
        assertArrayEquals(floatArrayOf(0f, 1f), batch[0], 0f)
        assertArrayEquals(floatArrayOf(1f, 0f), batch[1], 0f)
        assertEquals(2, JsonParser.parseString(mRequests.last()).asJsonObject["dimensions"].asInt)
    }

    /** 一个元素损坏时整批拒绝，不能发布部分向量。 */
    @Test
    fun rejectsBrokenBatches() = runBlocking {
        val item = """{"index":0,"embedding":[1,0]}"""
        // 即使首项有效，也不能从损坏的批次中发布部分向量。
        val invalid = listOf(
            item, "$item,$item", """$item,{"index":2,"embedding":[1,0]}""",
            """$item,{"embedding":[1,0]}""", """$item,{"index":1,"embedding":[1]}""",
        ) + listOf("0,0", "", "NaN,1", "Infinity,1", "1e999,1", "\"1\",0").map {
            """$item,{"index":1,"embedding":[$it]}"""
        }
        for (rows in invalid) {
            mBody = """{"data":[$rows]}"""
            assertEquals(VectorFailure.InvalidResponse, failure { request(count = 2) })
        }
        mBody = """{"data":[$item]}"""
        assertEquals(VectorFailure.Dimension, failure { request(dimensions = 3) })
        // 超过体积上限的非流式响应归类为无效响应，而非网络传输失败。
        mBody = " ".repeat(4 * 1024 * 1024 + 64)
        assertEquals(VectorFailure.InvalidResponse, failure { request(count = 1) })
    }

    /** 错误响应和重定向不会触发第二次提交。 */
    @Test
    fun mapsFailureWithoutEchoingBody() = runBlocking {
        mBody = "private fixture"
        val cases = mapOf(
            401 to VectorFailure.Unauthorized,
            403 to VectorFailure.Forbidden,
            429 to VectorFailure.RateLimited,
            307 to VectorFailure.Network,
            404 to VectorFailure.Network,
            503 to VectorFailure.Network,
            400 to VectorFailure.Input
        )
        for ((code, reason) in cases) {
            mStatus = code
            // 保存弹窗需要原始状态码区分服务错误，异常本身仍不能携带错误正文。
            val error = runCatching { request() }.exceptionOrNull() as VectorException
            assertEquals(reason, error.failure)
            assertEquals(code, error.httpStatus)
            assertFalse(error.message.orEmpty().contains(mBody))
            assertNull(error.cause)
        }
        assertEquals(cases.size, mRequests.size)
    }

    /** 只有内部查询时限触发超时状态。 */
    @Test
    fun queryTimesOut() = runBlocking {
        mDelay = 6000
        withTimeout(5800.milliseconds) {
            assertEquals(
                VectorFailure.Timeout,
                failure { request(query = true) })
        }
    }

    /** 外层取消不能被转换为降级结果。 */
    @Test
    fun externalCancellationPropagates() = runBlocking {
        mDelay = 700
        val work = async { request(query = true) }
        withTimeout(1000.milliseconds) { while (mRequests.isEmpty()) delay(5) }
        work.cancelAndJoin()
        assertTrue(work.isCancelled)
    }

    private suspend fun failure(request: suspend () -> Unit): VectorFailure {
        val error = runCatching { request() }.exceptionOrNull() as VectorException
        assertFalse(error.message.orEmpty().contains("private fixture"))
        return error.failure
    }
}
