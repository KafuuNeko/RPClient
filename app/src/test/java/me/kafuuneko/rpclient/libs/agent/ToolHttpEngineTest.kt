package me.kafuuneko.rpclient.libs.agent

import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolMapping
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.GZIPOutputStream
import java.util.zip.DeflaterOutputStream
import javax.net.SocketFactory
import kotlin.concurrent.thread
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpEngine
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpException
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 真实 socket 验证每跳安全边界、认证隔离、解压上限和取消，不依赖外网。 */
class ToolHttpEngineTest {
    @Test
    fun fixedTargetIsAllowedButDynamicReadsAndRedirectsFollowPolicy(): Unit = runBlocking {
        val http = ToolHttpEngine()
        Fixture { Reply("ok") }.use { server ->
            val config = HttpToolConnection(server.localUrl)
            assertEquals("ok", http.execute(config = config, query = emptyMap(), body = null).text)
            expect("http_address_blocked") {
                http.execute(config = config, query = emptyMap(), body = null, readUrl = true)
            }
            assertEquals(
                "ok", http.execute(
                    config = config,
                    query = emptyMap(),
                    body = null,
                    readUrl = true,
                    allowPrivateNetworkAccess = true
                ).text
            )

            // 端口变化也属于跨源跳转，允许访问目标时仍需剥离原站请求头。
            Fixture { Reply(body = "", status = 302, location = server.localUrl) }.use { origin ->
                val redirect =
                    HttpToolConnection(
                        url = origin.localUrl,
                        headers = mapOf("X-Origin" to "secret")
                    )
                expect("http_address_blocked") {
                    http.execute(
                        config = redirect,
                        query = emptyMap(),
                        body = null
                    )
                }
                http.execute(
                    config = redirect,
                    query = emptyMap(),
                    body = null,
                    allowPrivateNetworkAccess = true
                )
                assertFalse(server.requests.last().second.containsKey("x-origin"))
            }
            assertEquals(3, server.requests.size)
        }
    }

    @Test
    fun queryEncodingAndCredentialRedactionUseIsolatedHttpClient(): Unit = runBlocking {
        // 认证仅存在于线上请求头，服务端回显也要在返回上下文前脱敏。
        Fixture { Reply(body = "secret-fixture", contentType = "application/json") }.use { server ->
            val result = ToolHttpEngine().execute(
                config = HttpToolConnection(
                    url = server.localUrl,
                    authMode = "Bearer",
                ), query = mapOf("q" to "a&b +中文"), body = null, secret = "secret-fixture"
            )
            assertEquals("[redacted]", result.text)
            val request = server.requests.single()
            assertTrue(request.first.contains("a%26b%20%2B%E4%B8%AD%E6%96%87"))
            assertEquals("Bearer secret-fixture", request.second["authorization"])
            assertFalse(request.second.containsKey("cookie"))
        }
    }

    @Test
    fun redirectsRecheckDnsStripCrossOriginHeadersAndStopAfterFiveHops(): Unit = runBlocking {
        // 每跳重新授权地址，不允许通过已放行的公共主机跳入内网。
        Fixture { index ->
            if (index == 1) Reply(
                body = "",
                status = 302,
                location = "/next"
            ) else Reply("ok")
        }.use { server ->
            assertEquals(
                "ok",
                engine().execute(
                    config = HttpToolConnection(server.publicUrl),
                    query = emptyMap(),
                    body = null
                ).text
            )
            assertEquals(2, server.requests.size)
        }
        Fixture {
            Reply(
                body = "",
                status = 302,
                location = "http://private.fixture/"
            )
        }.use { server ->
            expect("http_address_blocked") {
                engine().execute(
                    config = HttpToolConnection(server.publicUrl),
                    query = emptyMap(),
                    body = null
                )
            }
            assertEquals(1, server.requests.size)
        }
        Fixture { Reply(body = "", status = 302, location = "/again") }.use { server ->
            expect("http_redirect_limit") {
                engine().execute(
                    config = HttpToolConnection(server.publicUrl),
                    query = emptyMap(),
                    body = null
                )
            }
            assertEquals(6, server.requests.size)
        }
        Fixture { Reply("ok") }.use { destination ->
            Fixture {
                Reply(
                    body = "",
                    status = 302,
                    location = destination.publicUrl.replace("public.fixture", "other.fixture")
                )
            }.use { origin ->
                engine().execute(
                    config = HttpToolConnection(
                        url = origin.publicUrl,
                        headers = mapOf("X-Fixture" to "private"),
                        authMode = "Bearer"
                    ), query = emptyMap(), body = null, secret = "credential"
                )
                assertFalse(destination.requests.single().second.containsKey("authorization"))
                assertFalse(destination.requests.single().second.containsKey("x-fixture"))
            }
        }
    }

    @Test
    fun fixedAndDynamicHttpsDomainsSupportFakeIp(): Unit = runBlocking {
        val fakeIp = InetAddress.getByName("198.18.0.48")
        val dns = object : Dns {
            override fun lookup(hostname: String) = listOf(fakeIp)
        }
        // 在建连边界记录路由并主动中断，无需连接外网或跳过 TLS 验证。
        val attempts = CopyOnWriteArrayList<InetSocketAddress>()
        val http = ToolHttpEngine(
            mDns = dns,
            mSocketFactory = FixtureSocketFactory { address ->
                attempts.add(address)
                throw IOException("Stop before TLS")
            })
        val page = HttpToolConnection("https://en.wikipedia.org/wiki/Is_the_Order_a_Rabbit%3F")
        expect(ToolErrorCode.HTTP_ADDRESS_BLOCKED) {
            http.execute(
                config = HttpToolConnection("http://en.wikipedia.org/"),
                query = emptyMap(),
                body = null,
                readUrl = true
            )
        }
        assertTrue(attempts.isEmpty())
        expect(ToolErrorCode.HTTP_NETWORK_ERROR) {
            http.execute(config = page, query = emptyMap(), body = null, readUrl = true)
        }
        expect(ToolErrorCode.HTTP_NETWORK_ERROR) {
            http.execute(config = page, query = emptyMap(), body = null)
        }
        expect(ToolErrorCode.HTTP_ADDRESS_BLOCKED) {
            http.execute(
                config = HttpToolConnection("https://198.18.0.48/"),
                query = emptyMap(),
                body = null,
                readUrl = true
            )
        }
        assertEquals(List(2) { InetSocketAddress(fakeIp, 443) }, attempts.toList())
    }

    @Test
    fun readerRechecksFakeIpLiteralsAfterRedirect(): Unit = runBlocking {
        // 域名的 HTTPS 代理许可不能授权 Location 中直接指定的映射地址。
        for (host in listOf("198.18.0.48", "[2001:2::d5]")) {
            Fixture {
                Reply(
                    body = "",
                    status = 302,
                    location = "https://$host/image"
                )
            }.use { server ->
                expect(ToolErrorCode.HTTP_ADDRESS_BLOCKED) {
                    engine().execute(
                        config = HttpToolConnection(server.publicUrl),
                        query = emptyMap(), body = null, readUrl = true
                    )
                }
                assertEquals(1, server.requests.size)
            }
        }
    }

    /** 服务端允许立即重试时，每种带体写入都只建连一次并保留实际错误。 */
    @Test
    fun writesNeverReplayAnImmediateRetryResponse() = runBlocking {
        for (method in listOf("POST", "PUT", "PATCH", "DELETE")) {
            val attempts = CopyOnWriteArrayList<InetSocketAddress>()
            val http = ToolHttpEngine(mSocketFactory = FixtureSocketFactory { attempts.add(it) })
            Fixture { Reply("busy", status = 503, retryAfter = 0) }.use { server ->
                val config = HttpToolConnection(url = server.localUrl, method = method)
                val payload = http.execute(config, emptyMap(), body = "{}")
                assertEquals(503, payload.status)
                assertEquals("busy", payload.text)
                val error = HttpToolResultCodec.map(
                    payload,
                    HttpToolMapping(),
                    0
                ) as ToolResult.RecoverableError
                assertEquals(503, error.httpStatus)
                assertEquals(1, attempts.size)
                assertEquals("$method / HTTP/1.1", server.requests.single().first)
            }
        }

        // 无正文请求无法利用一次性正文标记，重试必须在发出第二条请求行之前失败。
        Fixture { Reply("busy", status = 503, retryAfter = 0) }.use { server ->
            expect(ToolErrorCode.HTTP_NETWORK_ERROR) {
                val config = HttpToolConnection(url = server.localUrl, method = "DELETE")
                ToolHttpEngine().execute(config, emptyMap(), body = null)
            }
            assertEquals("DELETE / HTTP/1.1", server.requests.single().first)
        }
    }

    /** 允许新目标接收同源写入，循环跳转不应向已有目标重复派发。 */
    @Test
    fun writeRedirectsCannotRevisitTheSameTarget(): Unit = runBlocking {
        // 加上不同片段也仍是同一次写入的原目标。
        for (status in listOf(307, 308)) {
            Fixture { Reply(body = "", status = status, location = "/#next") }.use { server ->
                val config = HttpToolConnection(url = server.localUrl, method = "POST")
                expect(ToolErrorCode.HTTP_REDIRECT_LIMIT) {
                    ToolHttpEngine().execute(config = config, query = emptyMap(), body = "{}")
                }
                assertEquals("POST / HTTP/1.1", server.requests.single().first)
            }
        }

        // 查询参数不同允许进入下一跳，回到最初的无正文 DELETE 时必须在发送前终止。
        Fixture { index ->
            Reply("", status = 307, location = if (index == 1) "/?page=2" else "/")
        }.use { server ->
            val config = HttpToolConnection(url = server.localUrl, method = "DELETE")
            expect(ToolErrorCode.HTTP_REDIRECT_LIMIT) {
                ToolHttpEngine().execute(config = config, query = emptyMap(), body = null)
            }
            assertEquals(
                listOf("DELETE / HTTP/1.1", "DELETE /?page=2 HTTP/1.1"),
                server.requests.map { it.first }
            )
        }
    }

    /** 显式同源跳转允许复用原正文，新跳拥有独立的发送标记。 */
    @Test
    fun sameOriginWriteRedirectsCanSendTheNextHop() = runBlocking {
        for (status in listOf(307, 308)) {
            Fixture { index ->
                if (index == 1) Reply("", status = status, location = "/next") else Reply("ok")
            }.use { server ->
                val config = HttpToolConnection(url = server.localUrl, method = "POST")
                val result = ToolHttpEngine().execute(config, emptyMap(), body = "{}")
                assertEquals(200, result.status)
                assertEquals(
                    listOf("POST / HTTP/1.1", "POST /next HTTP/1.1"),
                    server.requests.map { it.first })
                assertTrue(server.requests.all { it.second["content-length"] == "2" })
            }
        }
    }

    @Test
    fun unsafeSchemesAndCrossOriginWriteRedirectsNeverDispatch(): Unit = runBlocking {
        // 写入确认绑定固定目标，跨源跳转不能继承原确认。
        Fixture { Reply(body = "", status = 302, location = "file:///etc/hosts") }.use { server ->
            expect("http_invalid_url") {
                engine().execute(
                    config = HttpToolConnection(server.publicUrl),
                    query = emptyMap(),
                    body = null
                )
            }
        }
        Fixture {
            Reply(
                body = "",
                status = 307,
                location = "http://other.fixture/"
            )
        }.use { server ->
            expect("http_unsafe_redirect") {
                engine().execute(
                    config = HttpToolConnection(
                        url = server.publicUrl,
                        method = "POST"
                    ), query = emptyMap(), body = "{}"
                )
            }
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun limitsApplyAfterBothGzipAndDeflateDecompression(): Unit = runBlocking {
        // 压缩体积很小但展开超限时，仍须在有界读取中明确失败。
        for (encoding in listOf("gzip", "deflate")) {
            val output = ByteArrayOutputStream()
            val compressor =
                if (encoding == "gzip") GZIPOutputStream(output) else DeflaterOutputStream(output)
            compressor.use { it.write(ByteArray(2 * 1024 * 1024 + 1) { 65 }) }
            Fixture {
                Reply(
                    body = "",
                    compressed = output.toByteArray(),
                    encoding = encoding
                )
            }.use { server ->
                expect("http_response_too_large") {
                    engine().execute(
                        config = HttpToolConnection(server.publicUrl),
                        query = emptyMap(),
                        body = null,
                        readUrl = true
                    )
                }
                assertTrue(output.size() < 10_000)
            }
        }
    }

    @Test
    fun cancellationClosesSocketWhileWaitingForResponseBody(): Unit = runBlocking {
        // 服务端保持响应体打开，验证取消不依赖 read 自行返回。
        Fixture { Reply(body = "", hold = true) }.use { server ->
            val job =
                async {
                    engine().execute(
                        config = HttpToolConnection(server.publicUrl),
                        query = emptyMap(),
                        body = null
                    )
                }
            withTimeout(3000) { while (server.requests.isEmpty()) delay(10) }
            withTimeout(3000) { job.cancelAndJoin() }
            withTimeout(3000) { while (!server.disconnected) delay(10) }
        }
    }

    @Test
    fun noContentWritesReturnExplicitSuccessMetadata(): Unit = runBlocking {
        Fixture { Reply(body = "", status = 204) }.use { server ->
            val result = engine().execute(
                config = HttpToolConnection(url = server.publicUrl, method = "DELETE"),
                query = emptyMap(),
                body = "{}"
            )
            assertEquals("{\"status\":204}", result.text)
            assertEquals("application/json", result.contentType)
            assertEquals(1, server.requests.size)
        }
    }

    @Test
    fun queryAuthRejectsAnyCaseOfCredentialParameterBeforeDispatch(): Unit = runBlocking {
        Fixture { Reply("unexpected") }.use { server ->
            val config = HttpToolConnection(
                url = server.localUrl,
                authMode = "Query",
                authHeader = "key",
            )
            for (name in listOf("key", "KEY")) {
                expect(ToolErrorCode.HTTP_INVALID_CONFIGURATION) {
                    ToolHttpEngine().execute(
                        config = config,
                        query = mapOf(name to "override"),
                        body = null,
                        secret = "secret"
                    )
                }
            }
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test
    fun queryAuthInjectsCredentialAndRedactsRawAndEncodedEchoes(): Unit = runBlocking {
        val secret = "fixture key/+"
        Fixture {
            Reply(
                body = "echo $secret fixture+key%2F%2B fixture%20key%2F%2B",
                contentType = "application/json"
            )
        }.use { server ->
            val result = ToolHttpEngine().execute(
                config = HttpToolConnection(
                    url = server.localUrl,
                    authMode = "Query",
                    authHeader = "key",
                ),
                query = mapOf("q" to "hello"), body = null, secret = secret,
            )
            assertEquals("echo [redacted] [redacted] [redacted]", result.text)
            val firstLine = server.requests.single().first
            assertTrue(firstLine.contains("key=fixture%20key%2F%2B"))
            assertTrue(firstLine.contains("q=hello"))
        }
    }

    /** 元数据模式跟随跳转但不读取大正文，普通图片请求也不会把二进制传给模型。 */
    @Test
    fun readerReportsFinalUrlTypeAndStatusWithoutReadingBodies(): Unit = runBlocking {
        Fixture { count ->
            when (count) {
                1 -> Reply(body = "", status = 302, location = "/media")
                2 -> Reply(body = "long HTML", contentType = "text/html")
                3 -> Reply(body = "binary", contentType = "image/webp")
                else -> Reply(body = "private", contentType = "text/plain", status = 403)
            }
        }.use { server ->
            val config = HttpToolConnection(url = server.publicUrl, maxResponseBytes = 1)
            // 不论响应大小，仅读取元数据时都不触发解压或正文限额。
            val result =
                engine().execute(
                    config = config,
                    query = emptyMap(),
                    body = null,
                    readUrl = true,
                    metadataOnly = true
                )
            assertEquals(server.publicUrl + "media", result.finalUrl)
            assertTrue(result.metadataOnly)
            assertEquals(9L, result.contentLength)
            val media =
                engine().execute(config = config, query = emptyMap(), body = null, readUrl = true)
            assertEquals("image/webp", media.contentType)
            assertEquals("", media.text)
            val denied =
                engine().execute(config = config, query = emptyMap(), body = null, readUrl = true)
            assertEquals(403, denied.status)
            assertEquals("", denied.text)
        }
    }

    @Test
    fun readUrlAcceptsTextMarkdownContentType(): Unit = runBlocking {
        // 文档站常见的 text/markdown 响应在网页读取模式中也应放行。
        Fixture {
            Reply(
                body = "# Heading\nBody",
                contentType = "text/markdown; charset=utf-8"
            )
        }.use { server ->
            val result = engine().execute(
                config = HttpToolConnection(server.publicUrl),
                query = emptyMap(),
                body = null,
                readUrl = true,
            )
            assertEquals("# Heading\nBody", result.text)
        }
    }

    @Test
    fun honorsHtmlMetaCharsetAndDefaultUserAgent(): Unit = runBlocking {
        val html = "<html><meta charset=windows-1252><p>café</p></html>"
        Fixture {
            Reply(
                body = "",
                contentType = "text/html",
                compressed = html.toByteArray(charset("windows-1252"))
            )
        }.use { server ->
            val result = engine().execute(
                config = HttpToolConnection(server.publicUrl),
                query = emptyMap(),
                body = null,
                readUrl = true
            )
            assertEquals(html, result.text)
            assertTrue(
                server.requests.single().second.getValue("user-agent").startsWith("RPClient/")
            )
        }
    }

    @Test
    fun unsuccessfulResponseRetainsStatusAndMappedError(): Unit = runBlocking {
        Fixture {
            Reply(
                body = """{"error":{"message":"Retry after reset"}}""",
                contentType = "application/json",
                status = 429
            )
        }.use { server ->
            val payload = engine().execute(
                config = HttpToolConnection(server.publicUrl),
                query = emptyMap(),
                body = null
            )
            assertEquals(429, payload.status)
            val result =
                HttpToolResultCodec.map(payload, HttpToolMapping(errorPath = "/error/message"), 0)
            assertEquals(
                ToolResult.RecoverableError(
                    code = ToolErrorCode.HTTP_REMOTE_ERROR,
                    hint = "Retry after reset",
                    httpStatus = 429
                ), result
            )
        }
    }

    @Test
    fun privateLiteralAndInjectedSocketsBypassSystemProxy(): Unit = runBlocking {
        var selections = 0
        val selector = object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                selections++
                throw IllegalStateException("Unexpected proxy lookup")
            }

            override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) = Unit
        }
        Fixture { Reply("ok") }.use { server ->
            val local = ToolHttpEngine(mProxySelector = selector)
            assertEquals(
                "ok",
                local.execute(
                    config = HttpToolConnection(server.localUrl),
                    query = emptyMap(),
                    body = null
                ).text
            )
            val injected = engine(selector)
            assertEquals(
                "ok",
                injected.execute(
                    config = HttpToolConnection(server.publicUrl),
                    query = emptyMap(),
                    body = null
                ).text
            )
            assertEquals(0, selections)
        }
    }

    private suspend fun expect(code: String, block: suspend () -> Unit) {
        try {
            block()
            throw AssertionError("Expected $code")
        } catch (error: ToolHttpException) {
            assertEquals(code, error.code)
        }
    }

    private fun engine(proxySelector: ProxySelector? = ProxySelector.getDefault()): ToolHttpEngine =
        ToolHttpEngine(
            mDns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    listOf(InetAddress.getByName(if (hostname == "private.fixture") "127.0.0.1" else "8.8.8.8"))
            },
            mSocketFactory = FixtureSocketFactory(), mProxySelector = proxySelector,
        )

    private data class Reply(
        val body: String,
        val contentType: String = "text/plain",
        val status: Int = 200,
        val location: String? = null,
        val compressed: ByteArray? = null,
        val encoding: String? = null,
        val hold: Boolean = false,
        val retryAfter: Int? = null,
    )

    private class Fixture(private val respond: (Int) -> Reply) : AutoCloseable {
        private val mListener = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        private val mClients = CopyOnWriteArrayList<Socket>()
        val requests = CopyOnWriteArrayList<Pair<String, Map<String, String>>>()

        @Volatile
        var disconnected = false
        val localUrl get() = "http://127.0.0.1:${mListener.localPort}/"
        val publicUrl get() = "http://public.fixture:${mListener.localPort}/"
        private val mWorker = thread(isDaemon = true) {
            while (!mListener.isClosed) runCatching {
                mListener.accept().use { socket ->
                    mClients.add(socket)
                    socket.soTimeout = 5000
                    val input = socket.getInputStream().bufferedReader()
                    // 无正文写入可能在建连后被拦截，空连接不算服务端收到的请求。
                    val first = input.readLine()?.takeIf { it.isNotBlank() } ?: return@use
                    val headers = mutableMapOf<String, String>()
                    while (true) {
                        val line = input.readLine() ?: break
                        if (line.isEmpty()) break
                        headers[line.substringBefore(':').lowercase()] =
                            line.substringAfter(':').trim()
                    }
                    repeat(headers["content-length"]?.toIntOrNull() ?: 0) { input.read() }
                    requests.add(first to headers)
                    val reply = respond(requests.size)
                    val bytes = reply.compressed ?: reply.body.toByteArray()
                    val response = buildString {
                        append("HTTP/1.1 ${reply.status} Fixture\r\nContent-Type: ${reply.contentType}\r\nConnection: close\r\n")
                        reply.location?.let { append("Location: $it\r\n") }
                        reply.retryAfter?.let { append("Retry-After: $it\r\n") }
                        reply.encoding?.let { append("Content-Encoding: $it\r\n") }
                        append("Content-Length: ${if (reply.hold) 100 else bytes.size}\r\n\r\n")
                    }
                    socket.getOutputStream()
                        .apply { write(response.toByteArray()); write(bytes); flush() }
                    if (reply.hold) disconnected = input.read() == -1
                    mClients.remove(socket)
                }
            }
        }

        override fun close() {
            mListener.close()
            mClients.forEach { runCatching { it.close() } }
            mWorker.join(1000)
        }
    }

    /** 只在测试中把已通过 DNS 检查的公网路由接到本地合成服务。 */
    private class FixtureSocketFactory(
        private val mBeforeConnect: (InetSocketAddress) -> Unit = {},
    ) : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress, timeout: Int) {
                endpoint as InetSocketAddress
                mBeforeConnect(endpoint)
                super.connect(InetSocketAddress("127.0.0.1", endpoint.port), timeout)
            }
        }

        override fun createSocket(host: String, port: Int): Socket = error("Unused socket overload")
        override fun createSocket(
            host: String,
            port: Int,
            localHost: InetAddress,
            localPort: Int
        ): Socket = error("Unused socket overload")

        override fun createSocket(host: InetAddress, port: Int): Socket =
            error("Unused socket overload")

        override fun createSocket(
            address: InetAddress,
            port: Int,
            localAddress: InetAddress,
            localPort: Int
        ): Socket = error("Unused socket overload")
    }
}
