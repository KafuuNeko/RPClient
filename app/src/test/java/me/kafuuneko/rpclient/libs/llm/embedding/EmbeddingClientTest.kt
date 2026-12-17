package me.kafuuneko.rpclient.libs.llm.embedding

import com.google.gson.JsonParser
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.time.Duration.Companion.milliseconds

/** 使用回环 HTTP 夹具覆盖协议、错误脱敏和真实协程取消。 */
class EmbeddingClientTest {
    private val mServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    private val mClient = EmbeddingClient(OkHttpClient())
    private val mUrl = "http://127.0.0.1:${mServer.address.port}/v1/embeddings"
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
        mServer.createContext("/v1/embeddings") { exchange ->
            try {
                mAuth = exchange.requestHeaders["Authorization"].orEmpty()
                mRequests += exchange.requestBody.bufferedReader().readText()
                if (mDelay > 0) Thread.sleep(mDelay)
                if (mStatus == 307) exchange.responseHeaders.set("Location", mUrl)
                val bytes = mBody.toByteArray()
                exchange.sendResponseHeaders(mStatus, bytes.size.toLong())
                exchange.responseBody.write(bytes)
            } finally {
                exchange.close()
            }
        }
        mServer.start()
    }

    /** 每项独立释放端口。 */
    @After
    fun stop() = mServer.stop(0)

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
            400 to VectorFailure.Input
        )
        for ((code, reason) in cases) {
            mStatus = code
            assertEquals(reason, failure { request() })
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
