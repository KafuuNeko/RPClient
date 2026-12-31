package me.kafuuneko.rpclient.libs.agent

import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.SocketAddress
import java.net.URI
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolMapping
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.ResponseFormat
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpEngine
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpException
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpMethod
import me.kafuuneko.rpclient.libs.agent.connection.WebToolSession
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpPayload
import me.kafuuneko.rpclient.libs.agent.connection.ToolJsonPointer
import me.kafuuneko.rpclient.libs.agent.connection.ToolNetworkPolicy
import me.kafuuneko.rpclient.libs.agent.connection.ToolSafeDns
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractAgentTool
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailability
import me.kafuuneko.rpclient.libs.agent.tool.base.ToolAvailabilityState
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideCodec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideData
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.Dns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 公网地址、结构化映射与分页边界的算法回归，不验证简单字段传递。 */
class HttpToolBoundaryTest {
    /** 解码后才出现的凭据不能进入预览、模型或截断错误提示。 */
    @Test
    fun rejectsDecodedSecretsOnlyInProjectedOutput() {
        val mapping =
            HttpToolMapping(responsePath = "/rows", nextCursorPath = "/next", errorPath = "/error")

        fun mapped(json: String, secret: String = "a/b") = HttpToolResultCodec.map(
            payload = ToolHttpPayload(json, "application/json"),
            mapping = mapping,
            offset = 0,
            secret = secret,
        )
        // 错误正文故意让凭据跨过截断边界。
        for (json in listOf(
            """{"rows":[{"value":["a\/b"]}]}""",
            """{"rows":[{"a\/b":1}]}""",
            """{"rows":[],"next":"a\/b"}""",
            """{"rows":[],"next":{"a\/b":1}}""",
            """{"error":"${"x".repeat(199)}a\/b"}""",
        )) {
            val result = mapped(json) as ToolResult.RecoverableError
            assertEquals(ToolErrorCode.HTTP_INVALID_RESPONSE, result.code)
            assertEquals(null, result.hint)
        }
        // 未投影字段和本地固定键不参与匹配。
        assertTrue(mapped("""{"rows":[],"ignored":"a\/b"}""") is ToolResult.Success)
        assertTrue(mapped("""{"rows":[]}""", "untrusted") is ToolResult.Success)
    }

    /** 投影键和本地偏移不来自远端，嵌套的远端对象键仍可能回显凭据。 */
    @Test
    fun checksRemoteKeysBelowProjectionWithoutMatchingLocalPagination() {
        fun projected(rows: String) = HttpToolResultCodec.map(
            payload = ToolHttpPayload(rows, "application/json"),
            mapping = HttpToolMapping(fields = mapOf("field20" to "/data")),
            offset = 0,
            secret = "20",
        )
        // 本地投影名与下一页偏移都包含短数字凭据。
        val rows = List(21) { """{"data":"safe"}""" }.joinToString(prefix = "[", postfix = "]")
        val page = projected(rows) as ToolResult.Success
        assertEquals("20", page.nextCursor)
        val nested = projected("""[{"data":[{"\u0032\u0030":1}]}]""") as ToolResult.RecoverableError
        assertEquals(ToolErrorCode.HTTP_INVALID_RESPONSE, nested.code)
        assertEquals(null, nested.hint)
    }

    /** 显式 JSON 空值在编辑和导出时均须保留，未设置的可选配置仍然省略。 */
    @Test
    fun literalNullSurvivesConfigurationRoundTrip() {
        val body = ToolConfigCodec.parse("""{"optional":null}""")
        val tool = ToolDefinition(
            id = UUID.randomUUID().toString(), name = "fixture", description = "test",
            parametersJson = """{"type":"object"}""",
            mappingJson = HttpToolConfigCodec.encode(HttpToolMapping(body = body)),
        )
        val export = ToolConfigCodec.export(emptyList(), listOf(tool), emptyMap())
        val row = ToolConfigCodec.parse(export).getAsJsonArray("tools").single().asJsonObject
        assertFalse(row.has("connectionId"))
        assertEquals(body, row.getAsJsonObject("mapping").getAsJsonObject("body"))
        assertEquals(body, ToolConfigCodec.parse(ToolConfigCodec.pretty(body)))
    }

    @Test
    fun unresolvedSystemProxyConnectsToValidatedAddressWhileKeepingOriginalHost() = runBlocking {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { listener ->
            listener.soTimeout = 5000
            val proxyAddress = InetSocketAddress.createUnresolved(
                listener.inetAddress.hostAddress,
                listener.localPort,
            )
            val proxy = Proxy(Proxy.Type.HTTP, proxyAddress)
            val selector = object : ProxySelector() {
                override fun select(uri: URI) = listOf(proxy)
                override fun connectFailed(uri: URI, address: SocketAddress, error: IOException) =
                    Unit
            }
            val endpoint = async(Dispatchers.IO) {
                listener.accept().use { socket ->
                    socket.soTimeout = 5000
                    val reader = socket.getInputStream().bufferedReader()
                    val writer = socket.getOutputStream()
                    val tunnelHeaders =
                        generateSequence(reader::readLine).takeWhile(String::isNotEmpty).toList()
                    assertEquals("CONNECT 8.8.8.8:80 HTTP/1.1", tunnelHeaders.first())
                    writer.write("HTTP/1.1 200 OK\r\n\r\n".toByteArray())
                    val headers =
                        generateSequence(reader::readLine).takeWhile(String::isNotEmpty).toList()
                    assertTrue(headers.any { it.equals("Host: fixture.invalid", true) })
                    writer.write("HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\nContent-Length: 2\r\n\r\nok".toByteArray())
                }
            }
            // 模拟 DNS 返回公网地址；测试代理仅回显本地固定正文。
            val dns = object : Dns {
                override fun lookup(hostname: String) = listOf(InetAddress.getByName("8.8.8.8"))
            }
            val http = ToolHttpEngine(mDns = dns, mProxySelector = selector)
            val result = http.execute(
                config = HttpToolConnection("http://fixture.invalid/"),
                query = emptyMap(),
                body = null,
                readUrl = true
            )
            assertEquals("ok", result.text)
            endpoint.await()
        }
    }

    @Test
    fun rejectsPrivateMappedAndReservedAddressesButAllowsGlobalUnicast() {
        // IPv4 映射、转换和隧道地址也不能把内网目标伪装成公共 IPv6。
        val blocked = listOf(
            "0.0.0.0",
            "10.1.2.3",
            "100.64.0.1",
            "127.0.0.1",
            "169.254.169.254",
            "172.16.1.1",
            "192.168.1.1",
            "192.0.2.1",
            "198.19.1.1",
            "198.51.100.1",
            "203.0.113.1",
            "224.0.0.1",
            "255.255.255.255",
            "::",
            "::1",
            "fc00::1",
            "fe80::1",
            "::ffff:127.0.0.1",
            "64:ff9b::a00:1",
            "2001:2::d5",
            "2001:db8::1",
            "2002:a00:1::1"
        )
        blocked.forEach { assertFalse(it, ToolNetworkPolicy.isPublic(InetAddress.getByName(it))) }
        listOf("8.8.8.8", "1.1.1.1", "192.30.255.112", "2606:4700:4700::1111").forEach {
            assertTrue(it, ToolNetworkPolicy.isPublic(InetAddress.getByName(it)))
        }
    }

    @Test
    fun fakeIpIsScopedToTheCurrentHttpsReaderDomain() {
        // 同时覆盖手机的 IPv4 映射和双栈代理的整组结果。
        val addresses =
            listOf("198.18.0.48", "198.19.255.255", "2001:2::d5").map(InetAddress::getByName)
        val delegate = object : Dns {
            override fun lookup(hostname: String) = addresses
        }
        val page = ToolNetworkPolicy.url("https://en.wikipedia.org/wiki/Is_the_Order_a_Rabbit%3F")
        val guarded = ToolSafeDns(mDelegate = delegate, httpsTarget = page)
        assertEquals(addresses, guarded.lookup(page.host))
        assertThrows(ToolHttpException::class.java) { guarded.lookup("other.example") }
        assertThrows(ToolHttpException::class.java) {
            ToolSafeDns(
                mDelegate = delegate
            ).lookup(page.host)
        }

        // 其他协议、字面地址与本地名称不能复用域名的代理许可。
        listOf(
            "http://en.wikipedia.org/",
            "https://198.18.0.48/",
            "https://[2001:2::d5]/",
            "https://localhost/",
            "https://printer.local./",
        ).forEach {
            val target = ToolNetworkPolicy.url(it)
            assertThrows(ToolHttpException::class.java) {
                ToolSafeDns(mDelegate = delegate, httpsTarget = target).lookup(target.host)
            }
        }
    }

    @Test
    fun readerRejectsFakeIpMixedWithPrivateOrOtherReservedAddresses() {
        val page = ToolNetworkPolicy.url("https://example.com/")
        listOf(
            "127.0.0.1",
            "192.168.0.1",
            "169.254.169.254",
            "::1",
            "fc00::1",
            "2001:2:1::1",
            "198.51.100.1"
        ).forEach { blocked ->
            val delegate = object : Dns {
                override fun lookup(hostname: String) =
                    listOf(
                        "198.18.0.48",
                        "2001:2::d5",
                        "8.8.8.8",
                        blocked
                    ).map(InetAddress::getByName)
            }
            val error = assertThrows(ToolHttpException::class.java) {
                ToolSafeDns(mDelegate = delegate, httpsTarget = page).lookup(page.host)
            }
            assertEquals(ToolErrorCode.HTTP_ADDRESS_BLOCKED, error.code)
        }
    }

    @Test
    fun dnsRejectsEntireMixedAnswerAndDoesNotReusePreflightResolution() {
        // 第二次解析模拟重绑定，不能复用第一次的安全结论。
        var count = 0
        val delegate = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                count++
                return if (count == 1) listOf(InetAddress.getByName("8.8.8.8"))
                else listOf(InetAddress.getByName("8.8.8.8"), InetAddress.getByName("127.0.0.1"))
            }
        }
        val guarded = ToolSafeDns(delegate)
        assertEquals(1, guarded.lookup("fixture.invalid").size)
        assertThrows(ToolHttpException::class.java) { guarded.lookup("fixture.invalid") }
    }

    @Test
    fun rejectsNonHttpSchemesEmbeddedCredentialsAndUnencryptedAuthentication() {
        // 配置和模型 URL 同时受限，认证正文只能通过加密引用注入。
        listOf(
            "file:///etc/hosts",
            "ftp://example.com",
            "https://user:secret@example.com"
        ).forEach { url ->
            assertThrows(ToolHttpException::class.java) { ToolNetworkPolicy.url(url) }
        }
        listOf(
            """{"url":"https://example.com?api_key=secret"}""",
            """{"headers":{"Authorization":"Bearer secret"}}""",
            """{"headers":{"X-Mode":"one","x-mode":"two"}}""",
            """{"headers":{"Host":"other.example"}}""",
            """{"query":{"access_token":"secret"}}""",
            """{"maxResponseBytes":2097153}""",
        ).forEach { raw -> assertThrows(Exception::class.java) { HttpToolConfigCodec.connection(raw) } }
        assertThrows(Exception::class.java) { HttpToolConfigCodec.mapping("""{"bindings":[{"argument":"/url","target":"url","path":"host"}]}""") }
    }

    @Test
    fun pointersKeepLiteralValuesNullAndEscapedKeysWithoutExpandingMacros() {
        // 路径转义和字面内容必须分别处理，不能把工具输入当作 Prompt 模板。
        val target = AgentJson.parse("""{"list":[{"a/b":0}]}""").asJsonObject
        val input = AgentJson.parse("""{"value":"{{user}}","null":null}""")
        ToolJsonPointer.assign(
            target,
            "/list/0/a~1b",
            requireNotNull(ToolJsonPointer.read(input, "/value"))
        )
        assertEquals("{{user}}", ToolJsonPointer.read(target, "/list/0/a~1b")?.asString)
        assertTrue(requireNotNull(ToolJsonPointer.read(input, "/null")).isJsonNull)
        assertEquals(null, ToolJsonPointer.read(input, "/missing"))
        assertThrows(Exception::class.java) { ToolJsonPointer.segments("/a~2b") }
        assertThrows(Exception::class.java) {
            ToolJsonPointer.assign(
                target,
                "/list/3",
                JsonObject()
            )
        }
    }

    @Test
    fun resultPaginationPreservesWholeItemsAndReportsBothCursors() {
        // 本地分页与远端游标同时存在时，两者均需保留且不泄露未投影字段。
        val source = jsonObject("results" to jsonArray((0..24).map {
            jsonObject(
                "title" to "Result $it",
                "url" to "https://example.com/$it",
                "secret" to "omit"
            )
        }), "next" to "remote")
        val mapping = HttpToolMapping(
            responsePath = "/results",
            fields = mapOf("title" to "/title", "url" to "/url"),
            nextCursorPath = "/next"
        )
        val payload = ToolHttpPayload(source.toString(), "application/json")
        val first = HttpToolResultCodec.map(payload, mapping, 0) as ToolResult.Success
        assertEquals(20, first.data.getAsJsonArray("items").size())
        assertEquals("20", first.nextCursor)
        assertEquals("remote", first.data["remoteCursor"].asString)
        assertTrue(first.data["untrusted"].asBoolean)
        assertFalse(ToolResultCodec.encode(first).toString().contains("omit"))
        val last = HttpToolResultCodec.map(payload, mapping, 20) as ToolResult.Success
        assertEquals(5, last.data.getAsJsonArray("items").size())
        assertFalse(last.truncated)
        ToolResultCodec.encode(last)
    }

    @Test
    fun oversizedItemsAndErrorPathsNeverProduceBrokenJsonOrRawErrors() {
        // 大条目和业务错误均返回固定错误码，不通过截断原始响应来容错。
        val oversized =
            ToolHttpPayload(jsonObject("value" to "x".repeat(9000)).toString(), "application/json")
        assertEquals(
            ToolResult.RecoverableError("http_item_too_large"),
            HttpToolResultCodec.map(oversized, HttpToolMapping(), 0)
        )
        val remote = ToolHttpPayload("""{"error":{"token":"private"}}""", "application/json")
        assertEquals(
            ToolResult.RecoverableError(code = "http_remote_error", httpStatus = 200),
            HttpToolResultCodec.map(remote, HttpToolMapping(errorPath = "/error"), 0)
        )
        val cursor = ToolHttpPayload(
            jsonObject(
                "results" to jsonArray(
                    listOf(
                        jsonObject(
                            "text" to "x".repeat(5000)
                        )
                    )
                ), "next" to "c".repeat(2000)
            ).toString(), "application/json"
        )
        ToolResultCodec.encode(
            HttpToolResultCodec.map(
                cursor,
                HttpToolMapping(responsePath = "/results", nextCursorPath = "/next"),
                0
            )
        )
        val session = WebToolSession()
        val text = session.text(JsonObject(), "x".repeat(20_000), offset = 0) as ToolResult.Success
        assertTrue(text.truncated)
        ToolResultCodec.encode(text)
        assertEquals(
            ToolResult.RecoverableError("http_invalid_cursor"),
            session.text(JsonObject(), "short", offset = 50)
        )
    }

    /** 工具定义不能忽略未知约束，也不能把字符串和数组转换为长度限制。 */
    @Test
    fun userSchemaCannotSilentlyWeakenTypesOrDropUnsupportedRules() {
        // 编辑器必须明确拒绝不支持的关键字，不能删除约束后继续运行。
        listOf(
            """{"type":"object","oneOf":[]}""",
            """{"type":"object","additionalProperties":"false"}""",
            """{"type":"string","minLength":1.5}""",
            """{"type":"string","maxLength":"1"}""",
            """{"type":"array","items":{"type":"string"},"minItems":[1]}""",
            """{"type":"array","items":{"type":"string"},"maxItems":4294967297}""",
            """{"type":"array"}""",
            """{"type":"object","required":["missing"]}""",
        ).forEach { raw ->
            assertThrows(raw, IllegalArgumentException::class.java) { ToolSchemaCodec.decode(raw) }
        }
    }

    @Test
    fun httpConfigurationRejectsSchemaNodeOverflowAfterAddingPagination() {
        // 原始 Schema 恰好占满节点预算，补入客户端分页参数后必须在保存前拒绝。
        val properties = JsonObject().apply {
            repeat(1023) { add("arg$it", jsonObject("type" to "string")) }
        }
        val value = jsonObject(
            "name" to "fixture_http",
            "parameters" to jsonObject("type" to "object", "properties" to properties),
        )
        ToolSchemaCodec.decode(value["parameters"].toString())
        assertThrows(Exception::class.java) {
            checkTool(value)
        }
        value.getAsJsonObject("parameters").getAsJsonObject("properties").remove("arg1022")
        checkTool(value)
    }

    @Test
    fun httpConfigurationRejectsOversizedCompleteRuntimeSnapshot() {
        // 单独 Schema 未超限，但说明与冻结元数据合并后不能超过运行时快照上限。
        val value = jsonObject(
            "name" to "fixture_http",
            "description" to "d".repeat(8000),
            "parameters" to jsonObject(
                "type" to "object",
                "properties" to jsonObject(
                    "query" to jsonObject("type" to "string", "description" to "s".repeat(58_000))
                ),
            ),
        )
        ToolSchemaCodec.decode(value["parameters"].toString())
        assertThrows(Exception::class.java) {
            checkTool(value)
        }
    }

    @Test
    fun paginationQueryTokensPassWhileCredentialsAndAuthHeadersRemainBlocked() {
        // 分页令牌参数允许放入查询与绑定，但认证密钥和保留请求头仍必须拦截。
        val connection = HttpToolConfigCodec.connection(
            """{"url":"https://example.com/search","query":{"pageToken":"p1","next_page_token":"p2"},"authMode":"Query","authHeader":"key"}"""
        )
        HttpToolConfigCodec.connection("""{"query":{"max_tokens":"100","token_count":"3","max_completion_tokens":"20","key":"sort"}}""")
        assertEquals("Query", connection.authMode)
        assertEquals("key", connection.authHeader)
        val mapping = HttpToolConfigCodec.mapping(
            """{"bindings":[{"argument":"/cursor","target":"query","path":"nextPageToken"}]}"""
        )
        assertEquals("nextPageToken", mapping.bindings.single().path)
        assertThrows(ToolConfigValidationException::class.java) {
            HttpToolConfigCodec.connection("""{"url":"https://example.com","headers":{"X-Page-Token":"secret"}}""")
        }
        assertThrows(ToolConfigValidationException::class.java) {
            HttpToolConfigCodec.connection("""{"url":"https://example.com","authMode":"Query","authHeader":""}""")
        }
    }

    @Test
    fun acceptsSymbolOnlyQueryNames() {
        val connection = HttpToolConfigCodec.connection(
            """{"url":"https://example.com/search?_=1","query":{"--":"2"}}"""
        )
        assertEquals("https://example.com/search?_=1", connection.url)
        assertEquals(mapOf("--" to "2"), connection.query)
    }

    @Test
    fun customAuthenticationFieldsCannotBeSavedOrExportedInPlainText() {
        val cases = listOf(
            """{"authMode":"Bearer","headers":{"authorization":"fixture"}}""",
            """{"authMode":"Bearer","authHeader":"X-Service-Identity","headers":{"x-service-identity":"fixture"}}""",
            """{"authMode":"ApiKey","authHeader":"X-Service-Identity","headers":{"x-service-identity":"fixture"}}""",
            """{"authMode":"Header","authHeader":"X-Service-Identity","headers":{"x-service-identity":"fixture"}}""",
            """{"authMode":"Query","authHeader":"serviceIdentity","query":{"ServiceIdentity":"fixture"}}""",
            """{"authMode":"Query","authHeader":"serviceIdentity","url":"https://example.com/?ServiceIdentity=fixture"}""",
        )
        // 静态认证字段在连接校验和便携包导出边界都必须明确失败。
        cases.forEach { raw ->
            val saveFailure = assertThrows(ToolConfigValidationException::class.java) {
                HttpToolConfigCodec.connection(raw)
            }
            assertEquals(ToolErrorCode.CREDENTIAL_IN_PLAIN_CONFIG, saveFailure.code)
            val snapshot = ToolConnection(id = "fixture", name = "Fixture", configJson = raw)
            val exportFailure = assertThrows(ToolConfigValidationException::class.java) {
                ToolConfigCodec.export(listOf(snapshot), emptyList(), emptyMap())
            }
            assertEquals(ToolErrorCode.CREDENTIAL_IN_PLAIN_CONFIG, exportFailure.code)
        }
    }

    @Test
    fun resultProjectionSkipsMissingOptionalFieldsButFailsWhenNoFieldMatches() {
        // 单条记录缺少可选字段时跳过该字段；全部字段都未命中时才判定映射失败。
        val partial = ToolHttpPayload(
            """{"items":[{"title":"Only title"}]}""",
            "application/json",
        )
        val mapping = HttpToolMapping(
            responsePath = "/items",
            fields = mapOf("title" to "/title", "snippet" to "/snippet"),
        )
        val success = HttpToolResultCodec.map(partial, mapping, 0) as ToolResult.Success
        val item = success.data.getAsJsonArray("items")[0].asJsonObject
        assertEquals("Only title", item["title"].asString)
        assertFalse(item.has("snippet"))

        val unmatched = ToolHttpPayload("""{"items":[{"other":"value"}]}""", "application/json")
        assertEquals(
            ToolResult.RecoverableError("http_mapping_missing"),
            HttpToolResultCodec.map(unmatched, mapping, 0),
        )
    }

    @Test
    fun builtinOverridePreservesAvailabilityBlankDescriptionAndValidatesSchema() = runBlocking {
        // 内置覆盖必须透传 isEnabled、保留空白说明回退并校验默认参数是否属于目标 Schema。
        val specification =
            requireNotNull(BuiltinToolRegistrations.catalog.find("roll_dice")).specification
        val rollDiceSchema = specification.prompt.parameters
        val rawOverride = BuiltinToolOverrideCodec.encode(
            BuiltinToolOverrideData(displayName = "Dice", description = "   ")
        )
        val resolved = BuiltinToolOverrideCodec.resolve(specification, rawOverride)
        val tool = object :
            AbstractAgentTool(resolved, ToolAvailability { ToolAvailabilityState.Revoked }) {
            override suspend fun createAction(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolAction =
                ToolAction.Read { ToolResult.Success(JsonObject()) }
        }
        assertEquals(specification.prompt.description, tool.definition.description)
        assertFalse(tool.isEnabled())
        assertTrue(
            BuiltinToolOverrideCodec.isEmpty(
                ToolConfigCodec.parse(BuiltinToolOverrideCodec.encode(BuiltinToolOverrideData()))
            )
        )
        assertThrows(ToolConfigValidationException::class.java) {
            BuiltinToolOverrideCodec.validateForSchema(
                "roll_dice",
                rollDiceSchema,
                ToolConfigCodec.parse(
                    BuiltinToolOverrideCodec.encode(
                        BuiltinToolOverrideData(defaults = mapOf("limit" to JsonPrimitive(10)))
                    )
                ),
            )
        }
        assertThrows(ToolConfigValidationException::class.java) {
            BuiltinToolOverrideCodec.validateForSchema(
                "roll_dice",
                rollDiceSchema,
                ToolConfigCodec.parse(
                    BuiltinToolOverrideCodec.encode(
                        BuiltinToolOverrideData(parameterDescriptions = mapOf("nonexistent" to "hint"))
                    )
                ),
            )
        }
        Unit
    }

    /** 按导入和编辑器共用的校验流程解析工具，后续绑定复用同一份契约。 */
    private fun checkTool(value: JsonObject) = ToolConfigCodec.checkedTool(
        row = ToolConfigCodec.toolDraft(value, UUID.randomUUID().toString()),
        reservedNames = BuiltinToolRegistrations.catalog.reservedNames,
    )

    @Test
    fun toolBindingValidationRejectsGetBodyBindingsAndUnknownArguments() {
        // GET/HEAD 不允许写入 body，且绑定参数名必须存在于 Schema properties 中。
        val toolWithBodyBinding = checkTool(
            jsonObject(
                "name" to "search_api",
                "parameters" to jsonObject(
                    "type" to "object",
                    "properties" to jsonObject("query" to jsonObject("type" to "string")),
                ),
                "mapping" to jsonObject(
                    "bindings" to jsonArray(
                        listOf(
                            jsonObject(
                                "argument" to "/query",
                                "target" to "body",
                                "path" to "/q",
                            )
                        )
                    )
                ),
            ),
        )
        assertThrows(ToolConfigValidationException::class.java) {
            ToolConfigCodec.validateBindings(
                toolWithBodyBinding.schema,
                toolWithBodyBinding.mapping,
                connectionMethod = "GET"
            )
        }
        ToolConfigCodec.validateBindings(
            toolWithBodyBinding.schema,
            toolWithBodyBinding.mapping,
            connectionMethod = "POST"
        )

        val unknownArgTool = checkTool(
            jsonObject(
                "name" to "unknown_arg_api",
                "parameters" to jsonObject(
                    "type" to "object",
                    "properties" to jsonObject("query" to jsonObject("type" to "string")),
                ),
                "mapping" to jsonObject(
                    "bindings" to jsonArray(
                        listOf(
                            jsonObject(
                                "argument" to "/missing",
                                "target" to "query",
                                "path" to "q",
                            )
                        )
                    )
                ),
            ),
        )
        assertThrows(ToolConfigValidationException::class.java) {
            ToolConfigCodec.validateBindings(
                unknownArgTool.schema,
                unknownArgTool.mapping,
                connectionMethod = "GET"
            )
        }
    }

    /** 默认响应映射的自定义写入端点返回空 201 时视作成功，显式映射或空 200 仍按解析失败处理。 */
    @Test
    fun empty201OnDefaultWriteMappingSucceedsWhileCustomMappingOr200Fails() {
        val defaultMapping = HttpToolMapping()
        val emptyCreated = ToolHttpPayload(text = "", contentType = "", status = 201)
        val blankCreated =
            ToolHttpPayload(text = " \n ", contentType = "application/json", status = 201)

        // 默认响应映射的 POST / PUT 返回空或纯空白 201 应返回明确成功回执。
        val postResult = HttpToolResultCodec.map(
            payload = emptyCreated,
            mapping = defaultMapping,
            offset = 0,
            method = ToolHttpMethod.Post,
        ) as ToolResult.Success
        assertEquals(201, postResult.data["httpStatus"].asInt)
        assertTrue(postResult.data["untrusted"].asBoolean)

        val putResult = HttpToolResultCodec.map(
            payload = blankCreated,
            mapping = defaultMapping,
            offset = 0,
            method = ToolHttpMethod.Put,
        ) as ToolResult.Success
        assertEquals(201, putResult.data["httpStatus"].asInt)

        // 显式指定响应路径、显式 JSON 格式、只读 GET 或空 200 仍应失败，不放宽未知结果保护。
        assertTrue(
            HttpToolResultCodec.map(
                payload = emptyCreated,
                mapping = HttpToolMapping(responsePath = "/id"),
                offset = 0,
                method = ToolHttpMethod.Post,
            ) is ToolResult.RecoverableError,
        )
        assertTrue(
            HttpToolResultCodec.map(
                payload = emptyCreated,
                mapping = HttpToolMapping(format = ResponseFormat.Json),
                offset = 0,
                method = ToolHttpMethod.Post,
            ) is ToolResult.RecoverableError,
        )
        assertTrue(
            HttpToolResultCodec.map(
                payload = emptyCreated,
                mapping = defaultMapping,
                offset = 0,
                method = ToolHttpMethod.Get,
            ) is ToolResult.RecoverableError,
        )
        assertTrue(
            HttpToolResultCodec.map(
                payload = ToolHttpPayload(
                    text = "",
                    contentType = "application/json",
                    status = 200
                ),
                mapping = defaultMapping,
                offset = 0,
                method = ToolHttpMethod.Post,
            ) is ToolResult.RecoverableError,
        )
    }
}
