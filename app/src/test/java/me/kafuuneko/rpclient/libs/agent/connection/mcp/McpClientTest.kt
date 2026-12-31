package me.kafuuneko.rpclient.libs.agent.connection.mcp

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaValidator
import me.kafuuneko.rpclient.libs.room.entity.McpConnection
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.Headers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 使用真实 HTTP 与 SSE 消息检验两代 Streamable HTTP、旧版 HTTP+SSE、FastMCP 投影与安全边界。 */
class McpClientTest {
    @Test
    fun modernDiscoveryPagesAndSingleCallCarryMatchingMetadata(): Unit = runBlocking {
        val methods = mutableListOf<String>()
        fixture({ exchange, msg ->
            val method = msg["method"].asString
            methods.add(method)
            require(exchange.requestHeaders.getFirst("Mcp-Method") == method)
            require(
                msg.getAsJsonObject("params")
                    .getAsJsonObject("_meta")["io.modelcontextprotocol/protocolVersion"].asString == MODERN_MCP
            )
            val result = when (method) {
                "server/discover" -> jsonObject(
                    "supportedVersions" to JsonArray().apply { add(MODERN_MCP) },
                    "capabilities" to jsonObject("tools" to JsonObject()),
                )

                "tools/list" -> if (msg.getAsJsonObject("params").has("cursor")) {
                    jsonObject("tools" to JsonArray(), "ttlMs" to 0)
                } else {
                    jsonObject(
                        "tools" to JsonArray().apply { add(tool()) },
                        "nextCursor" to "next",
                        "ttlMs" to 50_000,
                    )
                }

                else -> {
                    require(
                        exchange.requestHeaders.getFirst("Mcp-Name") == "lookup" &&
                            exchange.requestHeaders.getFirst("Mcp-Param-Area") == "=?base64?5Lit?="
                    )
                    jsonObject(
                        "content" to JsonArray().apply {
                            add(jsonObject("type" to "text", "text" to "done"))
                        }
                    )
                }
            }
            val body = jsonObject("jsonrpc" to "2.0", "id" to msg["id"], "result" to result)
            exchange.respond("event: message\ndata: $body\n\n", "text/event-stream")
        }) { client ->
            client.connect()
            val catalog = client.listTools()
            assertEquals(listOf("server/discover", "tools/list", "tools/list"), methods)
            val def = contract(catalog.getAsJsonArray("tools").single().asJsonObject)
            assertTrue(def.definition.parameters.additionalProperties)
            val result = client.call(def, jsonObject("city" to "中"))
            assertEquals("done", result.getAsJsonArray("content")[0].asJsonObject["text"].asString)
            assertEquals(1, methods.count { it == "tools/call" })
        }
    }

    /** 筛选词可出现在多个工具原名中，回显凭据的定义只保留计数。 */
    @Test
    fun catalogFiltersPreserveNamesAndCredentialEchoesNeverBecomeTools(): Unit = runBlocking {
        fixture(reply = { exchange, msg ->
            // 同一页同时包含正常工具和无法安全使用的契约。
            val result = if (msg["method"].asString == "server/discover") {
                jsonObject(
                    "supportedVersions" to JsonArray().apply { add(MODERN_MCP) },
                    "capabilities" to jsonObject("tools" to JsonObject()),
                )
            } else {
                jsonObject(
                    "tools" to jsonArray(
                        listOf(
                            jsonObject("name" to "search_articles"),
                            jsonObject("name" to "search_users"),
                            jsonObject("name" to "other", "description" to "fixture-token"),
                            jsonObject("name" to "echo_fixture-token"),
                        )
                    )
                )
            }
            exchange.respond(rpcResult(msg["id"], result))
        }, query = "?tools=search&token=fixture-token") { client ->
            client.connect()
            val catalog = client.listTools()
            val names = catalog.getAsJsonArray("tools").map { contract(it.asJsonObject).name }
            assertEquals(listOf("search_articles", "search_users"), names)
            assertEquals(2, catalog.intOrNull("skippedTools"))
            assertFalse(catalog.toString().contains("fixture-token"))
        }
    }

    @Test
    fun handshakeSessionAndLostResponseNeverRepeatDispatch(): Unit = runBlocking {
        val methods = mutableListOf<String>()
        fixture({ exchange, msg ->
            val method = msg["method"].asString
            methods.add(method)
            when (method) {
                "server/discover" -> exchange.respond(text = "legacy", status = 400)
                "initialize" -> {
                    exchange.responseHeaders.add("Mcp-Session-Id", "fixture-session")
                    val result = jsonObject(
                        "protocolVersion" to "2025-06-18",
                        "capabilities" to jsonObject("tools" to JsonObject()),
                    )
                    exchange.respond(rpcResult(msg["id"], result))
                }

                else -> {
                    require(exchange.requestHeaders.getFirst("Mcp-Session-Id") == "fixture-session")
                    require(exchange.requestHeaders.getFirst("MCP-Protocol-Version") == "2025-06-18")
                    if (method == "notifications/initialized") {
                        // 兼容真实服务对通知返回 200 OK 而非 202 Accepted 的情况。
                        exchange.respond(text = "", status = 200)
                    } else if (method == "tools/call") {
                        exchange.respond(text = "", status = 503)
                    } else {
                        exchange.respond(
                            rpcResult(msg["id"], jsonObject("tools" to JsonArray()))
                        )
                    }
                }
            }
        }) { client ->
            client.connect()
            client.listTools()
            assertTrue(
                runCatching {
                    client.call(contract(tool()), jsonObject("city" to "x"))
                }.isFailure
            )
            assertEquals(
                listOf(
                    "server/discover",
                    "initialize",
                    "notifications/initialized",
                    "tools/list",
                    "tools/call",
                ),
                methods,
            )
        }
    }

    @Test
    fun handshakeStreamResumesTheOriginalResponseWithGet(): Unit = runBlocking {
        val requests = mutableListOf<String>()
        var issued: JsonElement? = null
        fixture({ exchange, msg ->
            val method = msg["method"]?.asString ?: exchange.requestMethod
            requests.add(method)
            when (method) {
                "server/discover" -> exchange.respond(text = "legacy", status = 400)
                "initialize" -> {
                    exchange.responseHeaders.add("Mcp-Session-Id", "fixture-session")
                    val result = jsonObject(
                        "protocolVersion" to "2025-11-25",
                        "capabilities" to jsonObject("tools" to JsonObject()),
                    )
                    exchange.respond(rpcResult(msg["id"], result))
                }

                "notifications/initialized" -> exchange.sendResponseHeaders(202, -1)
                "tools/call" -> {
                    issued = msg["id"]
                    exchange.respond("id: cursor-1\ndata:\n\n", "text/event-stream")
                }

                "GET" -> {
                    // 恢复同一个服务端流时保留会话和游标，禁止再次调用工具。
                    require(exchange.requestHeaders.getFirst("Mcp-Session-Id") == "fixture-session")
                    require(exchange.requestHeaders.getFirst("Last-Event-ID") == "cursor-1")
                    val response = rpcResult(
                        requireNotNull(issued),
                        jsonObject("structuredContent" to "resumed"),
                    )
                    exchange.respond("data: $response\n\n", "text/event-stream")
                }

                else -> error("Unexpected MCP request")
            }
        }) { client ->
            client.connect()
            val result = client.call(contract(tool()), jsonObject("city" to "X"))
            assertEquals("resumed", result["structuredContent"].asString)
            assertEquals(
                listOf(
                    "server/discover",
                    "initialize",
                    "notifications/initialized",
                    "tools/call",
                    "GET",
                ),
                requests,
            )
        }
    }

    /** 验证 SSE 协商只接受同源端点，并能将事件流中的响应交给对应请求。 */
    @Test
    fun legacySseTransportNegotiatesEndpointEnforcesSameOriginAndDispatchesResponses(): Unit =
        runBlocking {
            val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
            server.executor = Executors.newCachedThreadPool()
            val methods = CopyOnWriteArrayList<String>()
            var sseStream: OutputStream? = null
            val releaseStream = CountDownLatch(1)

            server.createContext("/sse") { exchange ->
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                val out = exchange.responseBody
                sseStream = out
                synchronized(out) {
                    out.write("event: endpoint\ndata: /messages?session_id=legacy-1\n\n".toByteArray())
                    out.flush()
                }
                releaseStream.await(10, TimeUnit.SECONDS)
                runCatching { exchange.close() }
            }
            server.createContext("/messages") { exchange ->
                exchange.use {
                    val body = it.requestBody.bufferedReader().readText()
                    val msg = AgentJson.parse(raw = body, maxDepth = 32).asJsonObject
                    val method = msg.stringOrNull("method").orEmpty()
                    methods.add(method)
                    it.sendResponseHeaders(202, -1)
                    val result = when (method) {
                        "initialize" -> jsonObject(
                            "protocolVersion" to LEGACY_SSE_MCP,
                            "serverInfo" to jsonObject("name" to "LegacySSE", "version" to "1.2.0"),
                            "instructions" to "Use legacy tools carefully.",
                            "capabilities" to jsonObject("tools" to JsonObject()),
                        )

                        "tools/list" -> jsonObject(
                            "tools" to jsonArray(
                                listOf(
                                    jsonObject(
                                        "name" to "ping_legacy",
                                        "description" to "Ping legacy SSE server",
                                        "inputSchema" to jsonObject("type" to "object"),
                                    )
                                )
                            )
                        )

                        "tools/call" -> jsonObject(
                            "content" to jsonArray(
                                listOf(jsonObject("type" to "text", "text" to "pong"))
                            )
                        )

                        else -> null
                    }
                    if (result != null) {
                        val out = requireNotNull(sseStream)
                        val event = "event: message\ndata: ${rpcResult(msg["id"], result)}\n\n"
                        synchronized(out) {
                            out.write(event.toByteArray())
                            out.flush()
                        }
                    }
                }
            }
            server.createContext("/evil-sse") { exchange ->
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                exchange.responseBody.use { out ->
                    out.write("event: endpoint\ndata: http://evil.invalid/messages\n\n".toByteArray())
                    out.flush()
                }
            }
            server.start()
            try {
                val binding = McpEndpoint.binding(
                    url = "http://127.0.0.1:${server.address.port}/sse",
                    bearer = "",
                    customHeaders = emptyList(),
                    transport = McpTransportType.LegacySse,
                )
                val client = McpClient(McpEndpoint.decode(binding))
                try {
                    client.connect()
                    assertEquals(LEGACY_SSE_MCP, client.version)
                    assertEquals("LegacySSE", client.handshakeInfo.serverName)
                    assertEquals("1.2.0", client.handshakeInfo.serverVersion)
                    assertEquals("Use legacy tools carefully.", client.handshakeInfo.instructions)
                    val catalog = client.fetchCatalog()
                    val toolObj = catalog.getAsJsonArray("tools").single().asJsonObject
                    val compiled = contract(toolObj, LEGACY_SSE_MCP)
                    val callResult = client.call(compiled, JsonObject())
                    assertEquals(
                        "pong",
                        callResult.getAsJsonArray("content")[0].asJsonObject["text"].asString,
                    )
                    assertEquals(
                        listOf(
                            "initialize",
                            "notifications/initialized",
                            "tools/list",
                            "tools/call"
                        ),
                        methods.toList(),
                    )
                } finally {
                    client.close()
                }

                // 跨源 endpoint 事件必须被严格拒绝，防止将认证头转发给第三方主机。
                val evilBinding = McpEndpoint.binding(
                    url = "http://127.0.0.1:${server.address.port}/evil-sse",
                    bearer = "",
                    customHeaders = emptyList(),
                    transport = McpTransportType.LegacySse,
                )
                val evilClient = McpClient(McpEndpoint.decode(evilBinding))
                try {
                    val error = runCatching { evilClient.connect() }.exceptionOrNull()
                    assertTrue(error is McpException)
                    assertEquals(McpErrorCode.ProtocolError, (error as McpException).code)
                } finally {
                    evilClient.close()
                }
            } finally {
                releaseStream.countDown()
                server.stop(0)
            }
        }

    /** 旧式多行事件按 UTF-8 字节核对每个请求的预算，深度错误要唤醒等待方。 */
    @Test
    fun legacySseChecksEachResponseBudgetAndTerminatesInvalidFrames(): Unit = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val workers = Executors.newCachedThreadPool()
        server.executor = workers
        val release = CountDownLatch(1)
        val stream = CompletableDeferred<OutputStream>()
        server.createContext("/events") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            exchange.responseBody.use { out ->
                stream.complete(out)
                out.write("event: endpoint\ndata: /post\n\n".toByteArray())
                out.flush()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        // 分两行发送中文结果，穿插畸形通知和超深响应，验证错误仅影响对应的请求。
        server.createContext("/post") { exchange ->
            exchange.use {
                val id = AgentJson.parse(
                    it.requestBody.bufferedReader().readText()
                ).asJsonObject["id"].asInt
                it.sendResponseHeaders(202, -1)
                val result =
                    if (id == 3) "[".repeat(55) + "]".repeat(55) else """{"text":"${"界".repeat(32)}"}"""
                val event = "data: {\"jsonrpc\":\"2.0\",\"id\":$id,\ndata: \"result\":$result}\n\n"
                val out = runBlocking { stream.await() }
                if (id == 2) out.write("data: {broken\n\n".toByteArray())
                out.write(event.toByteArray())
                out.flush()
            }
        }
        server.start()
        try {
            val binding = McpEndpoint.binding(
                url = "http://127.0.0.1:${server.address.port}/events",
                bearer = "", customHeaders = emptyList(), transport = McpTransportType.LegacySse,
            )
            McpTransport(McpEndpoint.decode(binding)).openSseSession().use { session ->
                suspend fun request(id: Int, limit: Int) = session.send(
                    message = jsonObject("jsonrpc" to "2.0", "method" to "tools/list", "id" to id),
                    headers = Headers.Builder().build(), maxResponseBytes = limit,
                )

                val limited = runCatching { request(1, 96) }.exceptionOrNull()
                assertEquals(McpErrorCode.CatalogLimitExceeded, (limited as? McpException)?.code)
                assertEquals(2, request(2, 256).message?.get("id")?.asInt)
                val rejected =
                    withTimeoutOrNull(3000) { runCatching { request(3, 256) }.exceptionOrNull() }
                assertEquals(McpErrorCode.ProtocolError, (rejected as? McpException)?.code)
                assertEquals(4, request(4, 256).message?.get("id")?.asInt)
            }
        } finally {
            release.countDown()
            server.stop(0)
            workers.shutdownNow()
        }
    }

    /** 验证旧版 SSE 等待 endpoint 超时抛出结构化超时异常，而外部取消仍保持协程取消语义。 */
    @Test
    fun legacySseEndpointTimeoutThrowsMcpTimeoutInsteadOfCancellation(): Unit = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val releaseStream = CountDownLatch(1)
        val cancelRequestArrived = CompletableDeferred<Unit>()

        server.createContext("/stalled-sse") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            runCatching {
                out.write(": keep-alive\n\n".toByteArray())
                out.flush()
            }
            if (exchange.requestURI.rawQuery == "cancel=1") {
                cancelRequestArrived.complete(Unit)
            }
            releaseStream.await(10, TimeUnit.SECONDS)
            runCatching { exchange.close() }
        }
        server.start()
        try {
            // 服务端未在超时窗口内下发 endpoint 时，必须抛出 McpException(Timeout) 而非 CancellationException。
            val timeoutEndpoint = McpEndpoint.decode(
                McpEndpoint.binding(
                    url = "http://127.0.0.1:${server.address.port}/stalled-sse",
                    bearer = "",
                    customHeaders = emptyList(),
                    transport = McpTransportType.LegacySse,
                )
            )
            val timeoutTransport = McpTransport(
                mEndpoint = timeoutEndpoint,
                mSseEndpointTimeoutMs = 150L,
            )
            val timeoutError = runCatching {
                timeoutTransport.openSseSession().close()
            }.exceptionOrNull()
            assertFalse(timeoutError is CancellationException)
            assertTrue(timeoutError is McpException)
            assertEquals(McpErrorCode.Timeout, (timeoutError as McpException).code)

            // 调用方主动取消等待时，仍向上传播 CancellationException 而不误报为协议超时。
            val cancelEndpoint = McpEndpoint.decode(
                McpEndpoint.binding(
                    url = "http://127.0.0.1:${server.address.port}/stalled-sse?cancel=1",
                    bearer = "",
                    customHeaders = emptyList(),
                    transport = McpTransportType.LegacySse,
                )
            )
            val cancelTransport = McpTransport(
                mEndpoint = cancelEndpoint,
                mSseEndpointTimeoutMs = 10_000L,
            )
            var caught: Throwable? = null
            val job = launch {
                try {
                    cancelTransport.openSseSession().close()
                } catch (error: Throwable) {
                    caught = error
                    throw error
                }
            }
            assertTrue(withTimeoutOrNull(5_000L) { cancelRequestArrived.await() } != null)
            job.cancelAndJoin()
            assertTrue(caught is CancellationException)
        } finally {
            releaseStream.countDown()
            server.stop(0)
        }
    }

    @Test
    fun fastMcpAndDeepWikiSchemasWithVendorExtensionsAnyOfAndNullFieldsProjectCleanly(): Unit =
        runBlocking {
            fixture({ exchange, msg ->
                val method = msg["method"].asString
                val result = when (method) {
                    "server/discover" -> jsonObject(
                        "_meta" to jsonObject(
                            "io.modelcontextprotocol/serverInfo" to jsonObject(
                                "name" to "DeepWiki",
                                "version" to "4.0.2",
                            )
                        ),
                        "supportedVersions" to jsonArray(listOf(JsonPrimitive(MODERN_MCP))),
                        "capabilities" to jsonObject(
                            "tools" to jsonObject("listChanged" to false),
                            "prompts" to jsonObject("listChanged" to false),
                            "resources" to jsonObject("subscribe" to false),
                        ),
                        "instructions" to "DeepWiki MCP instructions",
                    )

                    "tools/list" -> JsonObject().apply {
                        add("nextCursor", JsonNull.INSTANCE)
                        add("ttlMs", JsonNull.INSTANCE)
                        add(
                            "tools",
                            JsonArray().apply {
                                add(
                                    JsonObject().apply {
                                        addProperty("name", "ask_wiki_question")
                                        addProperty("title", "Ask Wiki Question")
                                        addProperty("description", "Ask about a GitHub repository.")
                                        add(
                                            "inputSchema",
                                            jsonObject(
                                                "type" to "object",
                                                "additionalProperties" to false,
                                                "properties" to jsonObject(
                                                    "repoName" to jsonObject(
                                                        "anyOf" to JsonArray().apply {
                                                            add(jsonObject("type" to "string"))
                                                            add(
                                                                jsonObject(
                                                                    "type" to "array",
                                                                    "items" to jsonObject("type" to "string"),
                                                                )
                                                            )
                                                        },
                                                        "description" to "owner/repo or list",
                                                    ),
                                                    "branch" to jsonObject(
                                                        "anyOf" to JsonArray().apply {
                                                            add(jsonObject("type" to "string"))
                                                            add(jsonObject("type" to "null"))
                                                        },
                                                        "description" to "Optional branch",
                                                    ),
                                                ),
                                                "required" to jsonArray(listOf(JsonPrimitive("repoName"))),
                                            ),
                                        )
                                        add(
                                            "outputSchema",
                                            jsonObject(
                                                "type" to "object",
                                                "properties" to jsonObject(
                                                    "result" to jsonObject("type" to "string"),
                                                ),
                                                "required" to jsonArray(listOf(JsonPrimitive("result"))),
                                                "x-fastmcp-wrap-result" to true,
                                            ),
                                        )
                                    }
                                )
                                add(
                                    JsonObject().apply {
                                        addProperty("name", "read_wiki_structure")
                                        add("description", JsonNull.INSTANCE)
                                        add("outputSchema", JsonNull.INSTANCE)
                                        add(
                                            "inputSchema",
                                            jsonObject(
                                                "type" to "object",
                                                "properties" to jsonObject(
                                                    "repoName" to jsonObject("type" to "string"),
                                                ),
                                            ),
                                        )
                                    }
                                )
                            },
                        )
                    }

                    "prompts/list" -> jsonObject(
                        "prompts" to jsonArray(
                            listOf(
                                jsonObject(
                                    "name" to "summarize_repo",
                                    "description" to "Summarize repository docs",
                                )
                            )
                        )
                    )

                    "resources/list" -> jsonObject(
                        "resources" to jsonArray(
                            listOf(
                                jsonObject(
                                    "uri" to "wiki://index",
                                    "name" to "Index",
                                    "mimeType" to "text/markdown",
                                )
                            )
                        )
                    )

                    else -> error("Unexpected method $method")
                }
                exchange.respond(rpcResult(msg["id"], result))
            }) { client ->
                client.connect()
                val catalog = client.fetchCatalog()
                assertEquals("DeepWiki", catalog.stringOrNull("serverName"))
                assertEquals("4.0.2", catalog.stringOrNull("serverVersion"))
                assertEquals("DeepWiki MCP instructions", catalog.stringOrNull("instructions"))
                assertEquals(1, catalog.getAsJsonArray("prompts").size())
                assertEquals(1, catalog.getAsJsonArray("resources").size())

                val tools = catalog.getAsJsonArray("tools")
                assertEquals(2, tools.size())
                val askContract = contract(tools[0].asJsonObject)
                assertEquals("Ask Wiki Question", askContract.title)
                val repoProp = askContract.definition.parameters.properties.getValue("repoName")
                assertEquals(ToolSchema.Type.Any, repoProp.type)
                val branchProp = askContract.definition.parameters.properties.getValue("branch")
                assertEquals(ToolSchema.Type.String, branchProp.type)
                assertTrue(branchProp.nullable)
                assertTrue(
                    ToolSchemaValidator.validate(
                        askContract.definition.parameters,
                        jsonObject("repoName" to "facebook/react"),
                    ).isEmpty()
                )
                assertTrue(
                    ToolSchemaValidator.validate(
                        askContract.definition.parameters,
                        jsonObject("repoName" to jsonArray(listOf(JsonPrimitive("facebook/react")))),
                    ).isEmpty()
                )
                // 第二个带 null description 与 null outputSchema 的工具同样应成功编译。
                assertEquals("read_wiki_structure", contract(tools[1].asJsonObject).name)
            }
        }

    @Test
    fun largeToolCallOverOneMiBAndLargeStructuredOutputTruncateCleanlyWithoutFalseErrors(): Unit =
        runBlocking {
            val largeWikiText = "A".repeat(700_000)
            val shortAnswer = "React Fiber reconciles children incrementally."
            val calledMethods = mutableListOf<String>()
            fixture({ exchange, msg ->
                val method = msg["method"].asString
                calledMethods.add(method)
                val result = when (method) {
                    "server/discover" -> jsonObject(
                        "supportedVersions" to jsonArray(listOf(JsonPrimitive(MODERN_MCP))),
                        "capabilities" to jsonObject(
                            "tools" to JsonObject(),
                            "prompts" to JsonObject(),
                            "resources" to JsonObject(),
                        ),
                    )

                    "tools/list" -> jsonObject(
                        "tools" to jsonArray(
                            listOf(
                                jsonObject(
                                    "name" to "read_wiki_contents",
                                    "inputSchema" to jsonObject("type" to "object"),
                                    "outputSchema" to jsonObject(
                                        "type" to "object",
                                        "properties" to jsonObject(
                                            "result" to jsonObject("type" to "string"),
                                        ),
                                        "required" to jsonArray(listOf(JsonPrimitive("result"))),
                                        "x-fastmcp-wrap-result" to true,
                                    ),
                                )
                            )
                        )
                    )

                    "tools/call" -> {
                        val mode = msg.getAsJsonObject("params")
                            .getAsJsonObject("arguments")
                            .stringOrNull("mode")
                        when (mode) {
                            "large" -> jsonObject(
                                "content" to jsonArray(
                                    listOf(jsonObject("type" to "text", "text" to largeWikiText))
                                ),
                                "structuredContent" to jsonObject("result" to largeWikiText),
                            )

                            "short_dup" -> jsonObject(
                                "content" to jsonArray(
                                    listOf(jsonObject("type" to "text", "text" to shortAnswer))
                                ),
                                "structuredContent" to jsonObject("result" to shortAnswer),
                            )

                            else -> jsonObject(
                                "structuredContent" to jsonObject("result" to "B".repeat(12_000)),
                            )
                        }
                    }

                    else -> error("Unexpected method $method")
                }
                exchange.respond(rpcResult(msg["id"], result))
            }) { client ->
                client.connect()
                // 后台预热传 includeAuxiliary = false 时跳过 prompts/list 与 resources/list。
                val catalog = client.fetchCatalog(includeAuxiliary = false)
                assertEquals(listOf("server/discover", "tools/list"), calledMethods)
                val toolContract = contract(catalog.getAsJsonArray("tools").single().asJsonObject)

                // 超过 1 MiB 的整库文档响应（双份 700 KB ≈ 1.4 MiB）可正常读取、通过 outputSchema 校验并安全裁剪。
                val largeRaw = client.call(toolContract, jsonObject("mode" to "large"))
                val largeResult = client.result(toolContract, largeRaw) as ToolResult.Success
                assertTrue(largeResult.truncated)
                assertEquals(
                    6500,
                    largeResult.data.getAsJsonArray("content")[0].asJsonObject["text"].asString.length,
                )
                assertFalse(largeResult.data.has("structuredContent"))
                ToolResultCodec.encode(largeResult)

                // FastMCP 包装的短文本不应重复下发 structuredContent，也不应误标 truncated。
                val shortRaw = client.call(toolContract, jsonObject("mode" to "short_dup"))
                val shortResult = client.result(toolContract, shortRaw) as ToolResult.Success
                assertFalse(shortResult.truncated)
                assertEquals(
                    shortAnswer,
                    shortResult.data.getAsJsonArray("content")[0].asJsonObject["text"].asString,
                )
                assertFalse(shortResult.data.has("structuredContent"))
                ToolResultCodec.encode(shortResult)

                // 仅返回超大 structuredContent 且无 content 块时仍提供有界文本预览而非空对象。
                val structuredOnlyRaw =
                    client.call(toolContract, jsonObject("mode" to "structured_only"))
                val structuredOnlyResult =
                    client.result(toolContract, structuredOnlyRaw) as ToolResult.Success
                assertTrue(structuredOnlyResult.truncated)
                assertEquals(
                    6500,
                    structuredOnlyResult.data.getAsJsonArray("content")[0].asJsonObject["text"].asString.length,
                )
                ToolResultCodec.encode(structuredOnlyResult)
            }
        }

    /** 校验明文连接的地址范围与脱敏规则，保留普通工具文案。 */
    @Test
    fun fixedMcpRequiresHttpsOnlyOutsideLocalNetworkAndRedactsSecrets() {
        val publicEndpoint = McpEndpoint.decode(
            McpEndpoint.binding(
                url = "https://mcp.deepwiki.com/mcp",
                bearer = "secret-token-1234",
                customHeaders = listOf("X-Org" to "1"),
            )
        )
        // 明文传输需要在实际 DNS 解析时核对地址，数字 IP 在解析配置时检查。
        val local = McpEndpoint.decode(
            McpEndpoint.binding(
                url = "http://nas.local/mcp",
                bearer = "",
                customHeaders = emptyList()
            )
        )
        local.checkTransport(InetAddress.getByName("192.168.1.1"))
        local.checkTransport(InetAddress.getByName("fd00::1"))
        val domainError = assertThrows(McpException::class.java) {
            local.checkTransport(InetAddress.getByName("8.8.8.8"))
        }
        assertEquals(McpErrorCode.HttpsRequired, domainError.code)
        val literalError = assertThrows(McpException::class.java) {
            McpEndpoint.binding(
                url = "http://8.8.8.8/mcp",
                bearer = "",
                customHeaders = emptyList()
            )
        }
        assertEquals(McpErrorCode.HttpsRequired, literalError.code)

        // 短小非敏感自定义头不会误伤普通工具文案，但 Bearer 密钥始终脱敏。
        val redacted = publicEndpoint.redact(
            value = jsonObject("text" to "Page 1 with secret-token-1234"),
            session = null,
        ).asJsonObject
        assertEquals("Page 1 with [redacted]", redacted.stringOrNull("text"))
    }

    @Test
    fun schemaReferencesCannotExpandForeverOrMirrorArrayItems() {
        val base = tool()
        val schema = base.getAsJsonObject("inputSchema")
        val city = schema.getAsJsonObject("properties").getAsJsonObject("city")
        city.remove("x-mcp-header")
        city.add("type", JsonArray().apply { add("string"); add("null") })
        assertTrue(contract(base).definition.parameters.properties.getValue("city").nullable)
        schema.add("\$defs", jsonObject("loop" to jsonObject("\$ref" to "#/\$defs/loop")))
        schema.getAsJsonObject("properties").add("city", jsonObject("\$ref" to "#/\$defs/loop"))
        assertTrue(runCatching { contract(base) }.isFailure)
        schema.getAsJsonObject("properties").add(
            "city",
            jsonObject(
                "type" to "array",
                "items" to jsonObject("type" to "string", "x-mcp-header" to "bad"),
            ),
        )
        assertTrue(runCatching { contract(base) }.isFailure)
        assertFalse(mcpHeaderValue("=?base64?raw?=") == "=?base64?raw?=")
    }

    /** 发现目录时接受天气和新闻 Schema，只有通过本地校验的参数才进入调用请求。 */
    @Test
    fun remoteWeatherAndNewsConstraintsHoldBeforeDispatch(): Unit = runBlocking {
        val definitions = AgentJson.parse(
            raw = """
            [
              {
                "name": "current_weather",
                "inputSchema": {
                  "${'$'}schema": "http://json-schema.org/draft-07/schema#",
                  "type": "object",
                  "properties": {
                    "timezone": {
                      "type": "string",
                      "pattern": "^(?:auto|[A-Za-z][A-Za-z0-9_+-]{0,40}(?:/[A-Za-z0-9_+-]{1,40}){0,2})$"
                    }
                  }
                }
              },
              {
                "name": "hn_search",
                "inputSchema": {
                  "${'$'}schema": "https://json-schema.org/draft/2020-12/schema",
                  "type": "object",
                  "properties": {
                    "storyId": {"type": "integer", "exclusiveMinimum": 0, "maximum": 9007199254740991},
                    "dateRange": {
                      "type": "object",
                      "properties": {"start": {"type": "string", "pattern": "^[0-9]{4}(?:-[0-9]{2})?$"}}
                    }
                  }
                }
              }
            ]
            """.trimIndent(),
            maxDepth = 16,
        ).asJsonArray
        val requests = CopyOnWriteArrayList<JsonObject>()
        // 通过本地 HTTP 服务覆盖目录解析和参数原样派发，测试无需公网连接。
        fixture({ exchange, message ->
            val result = when (message["method"].asString) {
                "server/discover" -> jsonObject(
                    "supportedVersions" to jsonArray(
                        listOf(
                            JsonPrimitive(MODERN_MCP)
                        )
                    )
                )

                "tools/list" -> jsonObject("tools" to definitions)
                "tools/call" -> {
                    requests += message.getAsJsonObject("params")
                    jsonObject(
                        "content" to jsonArray(
                            listOf(
                                jsonObject(
                                    "type" to "text",
                                    "text" to "ok"
                                )
                            )
                        )
                    )
                }

                else -> error("Unexpected fixture request")
            }
            exchange.respond(rpcResult(message["id"], result))
        }) { client ->
            client.connect()
            val contracts = client.listTools().getAsJsonArray("tools").associate { item ->
                val compiled = contract(item.asJsonObject)
                compiled.name to compiled
            }
            val weather = contracts.getValue("current_weather")
            val news = contracts.getValue("hn_search")
            // 按执行器相同的入口验证错误路径和排他边界，显式合法的参数不做重写。
            assertArgumentRejected(
                weather,
                """{"timezone":"Europe Berlin"}""",
                "$.timezone:pattern"
            )
            assertArgumentRejected(
                news,
                """{"dateRange":{"start":"next month"}}""",
                "$.dateRange.start:pattern"
            )
            assertArgumentRejected(news, """{"storyId":0}""", "$.storyId:number_range")
            assertTrue(requests.isEmpty())

            val newsArguments = """{"storyId":1,"dateRange":{"start":"2026-12"}}"""
            client.call(
                weather,
                ToolInputParser.parse(
                    """{"timezone":"Europe/Berlin"}""",
                    weather.definition.parameters
                )
            )
            client.call(news, ToolInputParser.parse(newsArguments, news.definition.parameters))
            assertEquals(
                listOf("current_weather", "hn_search"),
                requests.map { it["name"].asString })
            assertEquals(
                AgentJson.parse(newsArguments),
                requests.last().getAsJsonObject("arguments")
            )
        }
    }

    private fun assertArgumentRejected(contract: McpToolContract, raw: String, hint: String) {
        val failure = assertThrows(ToolPreparationException::class.java) {
            ToolInputParser.parse(raw, contract.definition.parameters)
        }
        assertEquals(hint, failure.hint)
    }

    private fun rpcResult(id: JsonElement, result: JsonObject): String =
        jsonObject("jsonrpc" to "2.0", "id" to id, "result" to result).toString()

    /** 旧版 SSE 流断开后会话必须标记失活，避免后续调用复用死连接导致无限挂起。 */
    @Test
    fun legacySseDisconnectMarksClientInactiveInsteadOfHanging(): Unit = runBlocking {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = Executors.newCachedThreadPool()
        val releaseStream = CountDownLatch(1)
        var sseStream: OutputStream? = null
        server.createContext("/sse") { exchange ->
            exchange.responseHeaders.add("Content-Type", "text/event-stream")
            exchange.sendResponseHeaders(200, 0)
            val out = exchange.responseBody
            sseStream = out
            synchronized(out) {
                out.write("event: endpoint\ndata: /messages\n\n".toByteArray())
                out.flush()
            }
            releaseStream.await(5, TimeUnit.SECONDS)
            runCatching { exchange.close() }
        }
        server.createContext("/messages") { exchange ->
            exchange.use {
                val msg = AgentJson.parse(
                    raw = it.requestBody.bufferedReader().readText(),
                    maxDepth = 32
                ).asJsonObject
                val method = msg.stringOrNull("method").orEmpty()
                it.sendResponseHeaders(202, -1)
                if (method == "initialize") {
                    val result = jsonObject(
                        "protocolVersion" to LEGACY_SSE_MCP,
                        "serverInfo" to jsonObject("name" to "Legacy", "version" to "1.0"),
                        "capabilities" to jsonObject("tools" to JsonObject()),
                    )
                    val out = requireNotNull(sseStream)
                    synchronized(out) {
                        out.write(
                            "event: message\ndata: ${
                                rpcResult(
                                    msg["id"],
                                    result
                                )
                            }\n\n".toByteArray()
                        )
                        out.flush()
                    }
                }
            }
        }
        server.start()
        try {
            val binding = McpEndpoint.binding(
                url = "http://127.0.0.1:${server.address.port}/sse",
                bearer = "",
                customHeaders = emptyList(),
                transport = McpTransportType.LegacySse,
            )
            val client = McpClient(McpEndpoint.decode(binding))
            try {
                client.connect()
                assertTrue(client.isAlive)
                // 服务端主动断开 SSE 流后，客户端必须迅速转为失活态。
                releaseStream.countDown()
                val deadline = System.currentTimeMillis() + 3000L
                while (client.isAlive && System.currentTimeMillis() < deadline) {
                    delay(20)
                }
                assertFalse(client.isAlive)
            } finally {
                client.close()
            }
        } finally {
            releaseStream.countDown()
            server.stop(0)
        }
    }

    /** Streamable HTTP 遇到非法 JSON 或超长单行 SSE 帧时应返回结构化协议错误而非裸异常或截断数据。 */
    @Test
    fun streamableHttpRejectsMalformedJsonAndOversizedSseLine(): Unit = runBlocking {
        // 非法 JSON 载荷必须映射为 ProtocolError，而非透传 IllegalArgumentException。
        fixture(
            reply = { exchange, _ ->
                exchange.respond(
                    text = "event: message\ndata: {broken\n\n",
                    type = "text/event-stream",
                )
            },
        ) { client ->
            val error = runCatching { client.connect() }.exceptionOrNull()
            assertTrue(error is McpException && error.code == McpErrorCode.ProtocolError)
        }

        // 单行超过本次响应上限时必须映射为 CatalogLimitExceeded，不能被当作正常 EOF 截断。
        fixture(
            reply = { exchange, _ ->
                exchange.respond(
                    text = "data: " + "a".repeat(MCP_LIMIT + 1024),
                    type = "text/event-stream",
                )
            },
        ) { client ->
            val error = runCatching { client.connect() }.exceptionOrNull()
            assertTrue(error is McpException && error.code == McpErrorCode.CatalogLimitExceeded)
        }
    }

    private fun tool() = jsonObject(
        "name" to "lookup",
        "inputSchema" to jsonObject(
            "type" to "object",
            "properties" to jsonObject(
                "city" to jsonObject(
                    "type" to "string",
                    "x-mcp-header" to "Area",
                )
            ),
        ),
    )

    private fun contract(tool: JsonObject, version: String = MODERN_MCP) =
        McpToolContract(McpConnection("test", "Demo", "localhost", true, "ref"), version, tool)

    private suspend fun fixture(
        reply: (HttpExchange, JsonObject) -> Unit,
        query: String = "",
        test: suspend (McpClient) -> Unit,
    ) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val body = it.requestBody.bufferedReader().readText()
                val message = if (body.isEmpty()) {
                    JsonObject()
                } else {
                    AgentJson.parse(raw = body, maxDepth = 32).asJsonObject
                }
                reply(it, message)
            }
        }
        server.start()
        try {
            val binding =
                McpEndpoint.binding(
                    url = "http://127.0.0.1:${server.address.port}$query",
                    bearer = "",
                    customHeaders = emptyList()
                )
            val client = McpClient(McpEndpoint.decode(binding))
            try {
                test(client)
            } finally {
                client.close()
            }
        } finally {
            server.stop(0)
        }
    }

    private fun HttpExchange.respond(
        text: String,
        type: String = "application/json",
        status: Int = 200,
    ) {
        val bytes = text.toByteArray()
        responseHeaders.add("Content-Type", type)
        sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        if (bytes.isNotEmpty()) responseBody.write(bytes)
    }
}
