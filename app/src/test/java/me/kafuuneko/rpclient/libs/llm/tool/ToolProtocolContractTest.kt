package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.math.BigDecimal
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.runtime.applyPrefixPostProcessing
import me.kafuuneko.rpclient.libs.agent.runtime.fitToolExchange
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolInputParser
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolResultCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.llm.adapter.collectToolStream
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.llm.model.LLMToolCall
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.llm.model.requireValidToolTurn
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 协议边界纯算法测试，HTTP 及取消释放在仪器矩阵验证。 */
class ToolProtocolContractTest {
    private val mDefinition = AgentToolDefinition(
        "test", "lookup", 1, "Lookup", ToolSchema(
            ToolSchema.Type.Object,
            properties = linkedMapOf(
                "query" to ToolSchema(ToolSchema.Type.String),
                "optional" to ToolSchema(ToolSchema.Type.Integer, nullable = true)
            ), required = setOf("query")
        ), ToolEffect.ReadOnly
    )
    private val mRequest = LLMToolGenerationRequest(
        LLMGenerationRequest(
            listOf(
                LLMMessage(
                    LLMMessageRole.User,
                    "hello"
                )
            )
        ), listOf(mDefinition)
    )

    /** 工具流中 JSON null 不贡献内容，字面量与空白帧在预览和最终续接中均不能丢失。 */
    @Test
    fun toolStreamPreservesLiteralNullAndWhitespace() {
        val stream = OpenAICompatibleToolCodec().stream()
        val previews = mutableListOf<LLMToolStreamEvent>()
        // 同一轮分别发送字符串、空白和 JSON 空值。
        for (part in listOf("\"null\"", "\" \\n\"", "null")) {
            val frame =
                parseObject("""{"choices":[{"delta":{"content":$part,"reasoning_content":$part}}]}""")
            previews += stream.preview("", frame)
            stream.accept("", frame)
        }
        stream.accept("", parseObject("""{"choices":[{"finish_reason":"stop"}]}"""))
        val turn = stream.finish("model")
        // 预览和终态需逐字一致，避免预览正常而实际续接丢字。
        assertEquals("null \n", turn.content)
        assertEquals(turn.content, turn.reasoning)
        val fragments = previews.filterIsInstance<LLMToolStreamEvent.Preview>()
        for (reasoning in listOf(false, true)) {
            assertEquals(
                turn.content,
                fragments.filter { it.reasoning == reasoning }.joinToString("") { it.text })
        }
    }

    @Test
    fun optionalAndNullableRemainDistinctAcrossProtocols() {
        val schema = wireSchema(mDefinition.parameters)
        assertFalse(functionDefinition(mDefinition).has("strict"))
        assertEquals(listOf("query"), schema.getAsJsonArray("required").map { it.asString })
        assertEquals(
            listOf("integer", "null"),
            schema.getAsJsonObject("properties").getAsJsonObject("optional").getAsJsonArray("type")
                .map { it.asString })
        LLMProviderProtocol.entries.forEach { protocol ->
            val encoded = ToolWireRequest.encode(provider(protocol), mRequest, false) { it.uuid }
            // 设置页的估算必须覆盖真实协议中的整个工具数组。
            assertEquals(
                jsonObject("tools" to parseObject(encoded).getAsJsonArray("tools")).toString(),
                ToolWireRequest.declarationText(protocol, mRequest.tools)
            )
            assertTrue(encoded.contains("lookup"))
            assertTrue(encoded.contains("required"))
        }
    }

    /** 本地校验关键字不会扩展供应商共用的请求格式。 */
    @Test
    fun localSchemaConstraintsAreOmittedFromProviderProjection() {
        val definition = mDefinition.copy(
            parameters = mDefinition.parameters.copy(
                properties = mapOf(
                    "query" to ToolSchema(ToolSchema.Type.String, pattern = "abc"),
                    "optional" to ToolSchema(
                        ToolSchema.Type.Integer,
                        nullable = true,
                        exclusiveMinimum = BigDecimal.ZERO,
                    ),
                ),
            ),
        )
        // 供应商声明保留参数类型与可空语义，参数解析仍按完整定义拒绝非法输入。
        val remote = wireSchema(definition.parameters).getAsJsonObject("properties")
        assertEquals("string", remote.getAsJsonObject("query")["type"].asString)
        assertFalse(remote.getAsJsonObject("query").has("pattern"))
        assertFalse(remote.getAsJsonObject("optional").has("exclusiveMinimum"))
        assertEquals("null", remote.getAsJsonObject("optional").getAsJsonArray("type")[1].asString)
        assertThrows(ToolPreparationException::class.java) {
            ToolInputParser.parse("""{"query":"abc","optional":0}""", definition.parameters)
        }
    }

    /** 禁用工具时不再发送目录；只有历史续接确需的声明可以留下。 */
    @Test
    fun finalRequestsReleaseClientAndHostedDefinitions() {
        for (protocol in LLMProviderProtocol.entries) {
            val config = provider(protocol)
            val request = mRequest.copy(choice = LLMToolChoice.None)
            val payload = parseObject(ToolWireRequest.encode(config, request, false) { it.uuid })
            assertFalse(protocol.name, payload.has("tools"))
            assertFalse(protocol.name, payload.has("tool_choice"))
            assertFalse(protocol.name, payload.has("toolConfig"))
            assertFalse(payload.toString().contains("lookup"))
        }
        // 仅有托管工具的请求也必须支持独立收尾，不复用打开工具时的补丁。
        val hosted = provider(LLMProviderProtocol.OpenAIResponses).copy(
            requestBodyPatchJson = """{"tools":[{"type":"web_search"}]}"""
        )
        val hostedRequest = mRequest.copy(tools = emptyList())
        assertTrue(ToolWireRequest.encode(hosted, hostedRequest, false) { it.uuid }
            .contains("web_search"))
        assertFalse(
            ToolWireRequest.encode(
                hosted,
                hostedRequest.copy(choice = LLMToolChoice.None),
                false
            ) { it.uuid }.contains("web_search")
        )
    }

    /** 签名只在计量副本中移除，真实续接和同名业务字段仍保持原值。 */
    @Test
    fun finalHistoryCountsWrappedResultsAndRetainsOnlyNecessaryDeclarations() {
        val provider = provider(LLMProviderProtocol.AnthropicMessages)
        val turn = LLMToolTurn(
            "", listOf(LLMToolCall("lookup", "{}", "first")),
            jsonArray(
                listOf(
                    jsonObject(
                        "type" to "thinking",
                        "thinking" to "x",
                        "signature" to "opaque-content"
                    ),
                    jsonObject(
                        "type" to "tool_use",
                        "name" to "lookup",
                        "id" to "first",
                        "input" to JsonObject()
                    )
                )
            ), "tool_use", "fixture"
        )
        val result =
            jsonObject("kind" to "success", "data" to jsonObject("signature" to "actual-result"))
        val request = mRequest.copy(
            exchanges = listOf(LLMToolExchange(turn, listOf(result))), choice = LLMToolChoice.None
        )
        // 连续计量不应改写后续实际请求中的原生签名。
        val counted = ToolWireRequest.forTokenCount(provider, request, false)
        assertFalse(counted.contains("opaque-content"))
        assertTrue(counted.contains("actual-result"))
        val wire = parseObject(ToolWireRequest.encode(provider, request, false) { it.uuid })
        assertTrue(wire.toString().contains("opaque-content"))
        val placeholder = wire.getAsJsonArray("tools").single().asJsonObject
        assertEquals("lookup", placeholder["name"].asString)
        assertFalse(placeholder.has("description"))
        assertFalse(placeholder.toString().contains("query"))
        assertEquals("none", wire.getAsJsonObject("tool_choice")["type"].asString)
    }

    @Test
    fun patchesCannotOverrideToolChoiceOrContinuation() {
        val patches = mapOf(
            LLMProviderProtocol.OpenAICompatible to "{\"tool_choice\":\"auto\"}",
            LLMProviderProtocol.OpenAIResponses to "{\"previous_response_id\":\"old\"}",
            LLMProviderProtocol.AnthropicMessages to "{\"messages\":[]}",
            LLMProviderProtocol.Gemini to "{\"tool_config\":{}}",
            LLMProviderProtocol.GeminiInteractions to "{\"generation_config\":{\"tool_choice\":{\"type\":\"auto\"}}}"
        )
        patches.forEach { (protocol, patch) ->
            assertThrows(IllegalArgumentException::class.java) {
                ToolWireRequest.encode(
                    provider(protocol).copy(requestBodyPatchJson = patch),
                    mRequest.copy(choice = LLMToolChoice.None),
                    false
                ) { it.uuid }
            }
        }
    }

    @Test
    fun unknownClientToolsAndDuplicateHostedNamesAreRejected() {
        val patches = listOf(
            "{\"tools\":[{\"type\":\"function\",\"name\":\"evil\"}]}",
            "{\"tools\":[{\"type\":\"web_search\",\"name\":\"lookup\"}]}"
        )
        patches.forEach { patch ->
            assertThrows(LLMToolProtocolException::class.java) {
                ToolWireRequest.encode(
                    provider(LLMProviderProtocol.OpenAIResponses).copy(requestBodyPatchJson = patch),
                    mRequest,
                    false
                ) { it.uuid }
            }
        }
    }

    /** Responses 的成功终帧可显式携带空错误，非空错误不能被完成状态掩盖。 */
    @Test
    fun responsesAcceptsNullErrorButRejectsProviderErrors() {
        val codec = OpenAIResponsesToolCodec()
        val response = parseObject(
            """{"status":"completed","error":null,"output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"Ready"}]}]}"""
        )

        fun streamed() = codec.stream().apply {
            accept("response.completed", jsonObject("response" to response))
        }.finish("model")

        // 普通响应与嵌在 SSE 终帧中的完整快照都必须校验错误字段的值。
        assertEquals("Ready", codec.decode(response, "model").requireValidToolTurn().content)
        assertEquals("Ready", streamed().requireValidToolTurn().content)
        response.add("error", jsonObject("code" to "server_error"))
        assertThrows(LLMToolProtocolException::class.java) { codec.decode(response, "model") }
        assertThrows(LLMToolProtocolException::class.java) { streamed() }
    }

    /** 兼容网关的可空调用列表不影响正文预览，格式错误的调用仍会阻断执行。 */
    @Test
    fun compatibleOptionalCallsAcceptNullButRejectNonArrays() {
        val codec = OpenAICompatibleToolCodec()
        val response = parseObject(
            """{"choices":[{"finish_reason":"stop","message":{"content":"Ready","tool_calls":null}}]}"""
        )
        assertEquals("Ready", codec.decode(response, "model").requireValidToolTurn().content)

        // 使用同一个消息对象构造增量，检查预览和最终聚合路径。
        val choice = response.getAsJsonArray("choices").single().asJsonObject
        val delta = choice.remove("message").asJsonObject
        choice.add("delta", delta)
        val stream = codec.stream()
        assertEquals(listOf(LLMToolStreamEvent.Preview("Ready")), stream.preview("", response))
        stream.accept("", response)
        assertEquals("Ready", stream.finish("model").requireValidToolTurn().content)
        delta.add("tool_calls", JsonObject())
        assertThrows(LLMToolProtocolException::class.java) { codec.stream().accept("", response) }
    }

    /** 同一串参数中的字符串和 JSON 空值都能被独立切成 null 分片。 */
    @Test
    fun toolArgumentFragmentsPreserveLiteralNullAndNullableFields() {
        val compatible = OpenAICompatibleToolCodec().stream()
        val anthropic = AnthropicToolCodec().stream()
        anthropic.accept(
            "content_block_start",
            parseObject("""{"index":0,"content_block":{"type":"tool_use","name":"lookup","id":"a","input":{}}}""")
        )
        // 以同样的分片边界分别走函数增量和内容块增量。
        val fragments = listOf("{\"query\":\"", "null", "\",\"optional\":", "null", "}")
        for (fragment in fragments) {
            val call = jsonObject(
                "index" to 0, "id" to "a",
                "function" to jsonObject("name" to "lookup", "arguments" to fragment)
            )
            val delta = jsonObject("tool_calls" to jsonArray(listOf(call)))
            compatible.accept(
                "",
                jsonObject("choices" to jsonArray(listOf(jsonObject("delta" to delta))))
            )
            anthropic.accept(
                "content_block_delta",
                jsonObject(
                    "index" to 0,
                    "delta" to jsonObject("type" to "input_json_delta", "partial_json" to fragment)
                )
            )
        }
        compatible.accept("", parseObject("""{"choices":[{"finish_reason":"tool_calls"}]}"""))
        anthropic.accept("content_block_stop", jsonObject("index" to 0))
        anthropic.accept(
            "message_delta",
            jsonObject("delta" to jsonObject("stop_reason" to "tool_use"))
        )
        anthropic.accept("message_stop", JsonObject())

        // 续接所需的原生对象和交给工具的原串都要保留相同语义。
        val expected = fragments.joinToString("")
        val messages = anthropic.finish("model").requireValidToolTurn()
        assertEquals(parseObject(expected), messages.continuation.single().asJsonObject["input"])
        assertEquals(expected, messages.calls.single().arguments)
        assertEquals(
            expected,
            compatible.finish("model").requireValidToolTurn().calls.single().arguments
        )
    }

    @Test
    fun nativeTruncationAndEofNeverProduceExecutableCalls() {
        val responses = mapOf(
            LLMProviderProtocol.OpenAICompatible to """{"choices":[{"finish_reason":"length","message":{"role":"assistant","tool_calls":[{"id":"c","type":"function","function":{"name":"lookup","arguments":"{}"}}]}}]}""",
            LLMProviderProtocol.OpenAIResponses to """{"status":"incomplete","output":[{"type":"function_call","name":"lookup","arguments":"{}","call_id":"c"}]}""",
            LLMProviderProtocol.AnthropicMessages to """{"stop_reason":"max_tokens","content":[{"type":"tool_use","name":"lookup","input":{},"id":"c"}]}""",
            LLMProviderProtocol.Gemini to """{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"functionCall":{"name":"lookup","args":{}}}]}}]}""",
            LLMProviderProtocol.GeminiInteractions to """{"status":"incomplete","steps":[{"type":"function_call","name":"lookup","arguments":{},"id":"c"}]}""",
        )
        responses.forEach { (protocol, response) ->
            val codec = ToolWireRequest.codec(protocol)
            assertThrows(protocol.name, LLMToolProtocolException::class.java) {
                codec.decode(
                    parseObject(response),
                    "model"
                ).requireValidToolTurn()
            }
            assertThrows(protocol.name, LLMToolProtocolException::class.java) {
                codec.stream().finish("model")
            }
        }
    }

    @Test
    fun truncatedTextSurvivesWhileMalformedArgumentsRemainAvailableForCorrection() {
        val text = LLMToolTurn("Partial reply", emptyList(), JsonArray(), "length", "model")
        for (reason in listOf("length", "max_tokens", "incomplete")) {
            assertEquals(
                "Partial reply",
                text.copy(finishReason = reason).requireValidToolTurn().content
            )
            assertThrows(LLMToolProtocolException::class.java) {
                text.copy(
                    finishReason = reason,
                    content = ""
                ).requireValidToolTurn()
            }
        }
        for (bad in listOf("""{"query":""", "[1,2]")) {
            val turn = text.copy(
                calls = listOf(LLMToolCall("lookup", bad, "c")),
                finishReason = "tool_calls"
            )
            val arguments = turn.requireValidToolTurn().calls.single().arguments
            val error = assertThrows(ToolPreparationException::class.java) {
                ToolInputParser.parse(
                    arguments,
                    mDefinition.parameters
                )
            }
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, error.code)
        }
    }

    @Test
    fun multipleLongTextPagesFitTheWireBudgetWithContinuousCursors() {
        val original = "ab\\\"雪🐾\n".repeat(650)
        val starts = listOf(15, 37)
        val calls = starts.map { LLMToolCall("lookup", "{}", "c" + it) }
        val turn = LLMToolTurn("", calls, JsonArray(), "tool_calls", "model")
        val exchange = LLMToolExchange(turn, starts.map {
            ToolResultCodec.encode(
                ToolResult.Success(
                    jsonObject("text" to original),
                    textOffset = it
                )
            )
        })
        val config = provider(LLMProviderProtocol.OpenAICompatible)
        fun wireLength(value: LLMToolExchange) =
            ToolWireRequest.encode(
                config,
                mRequest.copy(exchanges = listOf(value)),
                false
            ) { it.uuid }.length.toLong()

        var encodes = 0
        val budget = 3800
        val fitted = fitToolExchange(exchange, budget, String::length) {
            encodes++
            wireLength(it)
        }
        assertTrue(wireLength(fitted) <= budget)
        assertTrue(encodes in 2..4)
        fitted.results.forEachIndexed { index, result ->
            val kept = result.getAsJsonObject("data")["text"].asString
            assertTrue(kept.isNotEmpty() && kept.length < original.length)
            assertFalse(kept.last().isHighSurrogate())
            val nextOffset = result["nextOffset"].asInt - starts[index]
            assertEquals(original, kept + original.substring(nextOffset))
        }
    }

    @Test
    fun minimumExchangeRemainsPairedWhenGuidanceAloneExceedsTheBudget() {
        val turn = LLMToolTurn(
            "",
            listOf(LLMToolCall("lookup", "{}", "c")),
            JsonArray(),
            "tool_calls",
            "model"
        )
        val exchange = LLMToolExchange(
            turn, listOf(
                ToolResultCodec.encode(
                    ToolResult.Success(jsonObject("record" to "x".repeat(3000)))
                )
            )
        )
        val fitted =
            fitToolExchange(exchange, 100, String::length) { 500L + it.results.toString().length }
        assertEquals(turn, fitted.turn)
        assertEquals(
            ToolResult.RecoverableError(ToolErrorCode.TOOL_RESULT_TOO_LARGE),
            ToolResultCodec.decode(fitted.results.single())
        )
    }

    @Test
    fun tightBudgetKeepsAllFiveTextPagesReadable() {
        val text = "🐾旅人翻开笔记。".repeat(150)
        val starts = listOf(0, 10, 20, 30, 40)
        val calls = starts.map { LLMToolCall("lookup", "{}", "c" + it) }
        val exchange =
            LLMToolExchange(LLMToolTurn("", calls, JsonArray(), "tool_calls", "model"), starts.map {
                ToolResultCodec.encode(
                    ToolResult.Success(
                        jsonObject("text" to text),
                        textOffset = it
                    )
                )
            })

        fun units(s: String) = (s.length + 3) / 4
        fun cost(value: LLMToolExchange) = units(
            ToolWireRequest.encode(
                provider(LLMProviderProtocol.OpenAICompatible),
                mRequest.copy(exchanges = listOf(value)), false
            ) { it.uuid }).toLong()

        val empty =
            ToolResultCodec.encode(ToolResult.RecoverableError(ToolErrorCode.TOOL_RESULT_TOO_LARGE))
        val budget = cost(exchange.copy(results = starts.map { empty })).toInt() + 100
        var encodes = 0
        val fitted = fitToolExchange(exchange, budget, ::units) { encodes++; cost(it) }

        // 按各页的真实游标拼回源文本，包括开头的代理对。
        assertTrue(cost(fitted) <= budget)
        assertTrue(encodes <= 6)
        fitted.results.forEachIndexed { index, result ->
            val kept = result.getAsJsonObject("data")["text"].asString
            assertTrue(kept.startsWith("🐾"))
            assertEquals(text, kept + text.substring(result["nextOffset"].asInt - starts[index]))
        }
    }

    @Test
    fun malformedStreamArgumentsReachTheParserWithoutCorruptingNativeContinuation() {
        val raw = """{"query":"""
        val gemini = GeminiInteractionsToolCodec().stream()
        fun step(id: String) = jsonObject("type" to "function_call", "id" to id, "name" to "lookup")
        fun frame(index: Int, id: String) {
            gemini.accept("step.start", jsonObject("index" to index, "step" to step(id)))
            gemini.accept(
                "step.delta", jsonObject(
                    "index" to index, "delta" to
                        jsonObject("type" to "arguments_delta", "arguments_delta" to raw)
                )
            )
        }
        // 终帧重排步骤，完整的停止帧或终帧对象各自优先于旧增量。
        val valid = jsonObject("query" to "complete")
        frame(3, "broken")
        gemini.accept("step.stop", jsonObject("index" to 3))
        frame(5, "stopped")
        gemini.accept(
            "step.stop",
            jsonObject("index" to 5, "step" to step("stopped").apply { add("arguments", valid) })
        )
        frame(8, "terminal")
        gemini.accept("step.stop", jsonObject("index" to 8))
        gemini.accept(
            "interaction.requires_action", jsonObject(
                "interaction" to jsonObject(
                    "status" to "requires_action",
                    "steps" to jsonArray(
                        listOf(
                            step("stopped"),
                            step("terminal").apply { add("arguments", valid) },
                            step("broken")
                        )
                    )
                )
            )
        )
        val interactions = gemini.finish("model").requireValidToolTurn()
        assertEquals(
            listOf(valid.toString(), valid.toString(), raw),
            interactions.calls.map { it.arguments })
        assertEquals(JsonObject(), interactions.continuation.last().asJsonObject["arguments"])

        val anthropic = AnthropicToolCodec().stream()
        anthropic.accept(
            "content_block_start", jsonObject(
                "index" to 0, "content_block" to
                    jsonObject(
                        "type" to "tool_use",
                        "id" to "broken",
                        "name" to "lookup",
                        "input" to JsonObject()
                    )
            )
        )
        anthropic.accept(
            "content_block_delta",
            jsonObject(
                "index" to 0,
                "delta" to jsonObject("type" to "input_json_delta", "partial_json" to raw)
            )
        )
        anthropic.accept("content_block_stop", jsonObject("index" to 0))
        anthropic.accept(
            "message_delta",
            jsonObject("delta" to jsonObject("stop_reason" to "tool_use"))
        )
        anthropic.accept("message_stop", JsonObject())
        val messages = anthropic.finish("model").requireValidToolTurn()
        assertEquals(JsonObject(), messages.continuation.single().asJsonObject["input"])

        // 两种协议都只把坏参数交给统一解析器，不能用占位对象执行调用。
        for (call in listOf(interactions.calls.last(), messages.calls.single())) {
            assertEquals(raw, call.arguments)
            val error = assertThrows(ToolPreparationException::class.java) {
                ToolInputParser.parse(
                    call.arguments,
                    mDefinition.parameters
                )
            }
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, error.code)
        }
    }

    @Test
    fun incompleteInteractionKeepsOnlyNonEmptyTextAcrossTerminalEvents() {
        val codec = GeminiInteractionsToolCodec()
        val output = jsonObject(
            "type" to "model_output",
            "content" to jsonArray(listOf(jsonObject("type" to "text", "text" to "Partial")))
        )
        val call = jsonObject(
            "type" to "function_call",
            "name" to "lookup",
            "id" to "c",
            "arguments" to JsonObject()
        )
        for (steps in listOf(listOf(output), emptyList(), listOf(output, call))) {
            val response = jsonObject("status" to "incomplete", "steps" to jsonArray(steps))
            val decoders: List<() -> LLMToolTurn> = listOf(
                { codec.decode(response, "model") },
                {
                    codec.stream().apply {
                        accept(
                            "interaction.incomplete",
                            jsonObject("interaction" to response)
                        )
                    }.finish("model")
                },
                {
                    codec.stream().apply { accept("interaction.status_update", response) }
                        .finish("model")
                }
            )
            for (decode in decoders) {
                if (steps == listOf(output)) assertEquals(
                    "Partial",
                    decode().requireValidToolTurn().content
                )
                else assertThrows(LLMToolProtocolException::class.java) { decode().requireValidToolTurn() }
            }
        }
    }

    @Test
    fun fragmentedCompatibleCallsUseIndexAndRepeatedIdsWithoutDuplication() {
        val stream = OpenAICompatibleToolCodec().stream()
        val frames = listOf(
            """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"a","function":{"name":"lookup","arguments":"{\"query\":"}},{"index":1,"id":"b","function":{"name":"lookup","arguments":"{\"query\":"}}]}}]}""",
            """{"choices":[{"delta":{"tool_calls":[{"id":"b","function":{"name":"lookup","arguments":"\"two\"}"}},{"id":"a","function":{"arguments":"\"one\"}"}}]}}]}""",
            """{"choices":[{"finish_reason":"tool_calls","delta":{}}]}""",
        )
        frames.forEach { stream.accept("", parseObject(it)) }
        val turn = stream.finish("model").requireValidToolTurn()
        assertEquals(listOf("a", "b"), turn.calls.map { it.remoteId })
        assertEquals(listOf("lookup", "lookup"), turn.calls.map { it.name })
        assertEquals(
            listOf("{\"query\":\"one\"}", "{\"query\":\"two\"}"),
            turn.calls.map { it.arguments })
    }

    @Test
    fun duplicateArgumentKeysAndBrokenThinkingSignaturesAreRejected() {
        assertThrows(LLMToolProtocolException::class.java) { parseProtocolObject("""{"args":{"q":1,"q":2}}""") }
        val response =
            parseObject("""{"stop_reason":"tool_use","content":[{"type":"thinking","thinking":"x"},{"type":"tool_use","id":"c","name":"lookup","input":{}}]}""")
        assertThrows(LLMToolProtocolException::class.java) {
            AnthropicToolCodec().decode(
                response,
                "model"
            )
        }
    }

    @Test
    fun tailGuidanceRemainsInTheNextRequestPrefixForEveryProtocol() {
        LLMProviderProtocol.entries.forEach { protocol ->
            val call = LLMToolCall("lookup", "{\"query\":\"one\"}", "c")
            val continuation = when (protocol) {
                LLMProviderProtocol.OpenAICompatible -> jsonObject(
                    "role" to "assistant",
                    "tool_calls" to jsonArray(
                        listOf(
                            jsonObject(
                                "id" to "c",
                                "type" to "function",
                                "function" to jsonObject(
                                    "name" to "lookup",
                                    "arguments" to call.arguments
                                )
                            )
                        )
                    )
                )

                LLMProviderProtocol.OpenAIResponses -> jsonObject(
                    "type" to "function_call",
                    "call_id" to "c",
                    "name" to "lookup",
                    "arguments" to call.arguments
                )

                LLMProviderProtocol.AnthropicMessages -> jsonObject(
                    "type" to "tool_use",
                    "id" to "c",
                    "name" to "lookup",
                    "input" to parseObject(call.arguments)
                )

                LLMProviderProtocol.Gemini -> jsonObject(
                    "functionCall" to jsonObject(
                        "name" to "lookup",
                        "args" to parseObject(call.arguments)
                    )
                )

                LLMProviderProtocol.GeminiInteractions -> jsonObject(
                    "type" to "function_call",
                    "id" to "c",
                    "name" to "lookup",
                    "arguments" to parseObject(call.arguments)
                )
            }
            val turn = LLMToolTurn(
                "",
                listOf(call),
                jsonArray(listOf(continuation)),
                "tool_calls",
                "fixture"
            )
            val first = LLMToolExchange(
                turn,
                listOf(jsonObject("kind" to "recoverable_error", "code" to "not_found"))
            )
            val guidance = "Recover from the previous tool error."
            val second = LLMToolExchange(
                turn,
                listOf(jsonObject("kind" to "success", "data" to JsonObject())),
                instructionBefore = guidance
            )
            val before = parseObject(
                ToolWireRequest.encode(
                    provider(protocol),
                    mRequest.copy(exchanges = listOf(first), tailInstruction = guidance),
                    false
                ) { it.uuid })
            val after = parseObject(
                ToolWireRequest.encode(
                    provider(protocol),
                    mRequest.copy(exchanges = listOf(first, second)),
                    false
                ) { it.uuid })
            val key = when (protocol) {
                LLMProviderProtocol.OpenAICompatible, LLMProviderProtocol.AnthropicMessages -> "messages"
                LLMProviderProtocol.Gemini -> "contents"
                else -> "input"
            }
            // 首轮引导和工具后的引导必须留在已有用户轮，避免端点拒绝连续 user。
            if (protocol == LLMProviderProtocol.Gemini || protocol == LLMProviderProtocol.AnthropicMessages) {
                val initial = parseObject(
                    ToolWireRequest.encode(
                        provider(protocol),
                        mRequest.copy(tailInstruction = guidance),
                        false
                    ) { it.uuid })
                assertEquals(1, initial.getAsJsonArray(key).size())
                for (payload in listOf(initial, before, after)) {
                    val roles = payload.getAsJsonArray(key).map { it.asJsonObject["role"].asString }
                    assertFalse(roles.zipWithNext().any { (a, b) -> a == "user" && b == "user" })
                    assertTrue(payload.getAsJsonArray(key).toString().contains(guidance))
                }
            }
            val prefix = before.getAsJsonArray(key)
            assertEquals(
                protocol.name,
                prefix,
                jsonArray(after.getAsJsonArray(key).take(prefix.size()))
            )
            if (protocol == LLMProviderProtocol.AnthropicMessages) {
                assertTrue(after.getAsJsonArray(key)[2].asJsonObject.getAsJsonArray("content")[0].asJsonObject["is_error"].asBoolean)
            }
        }
    }

    /** 同名并行调用只有后者返回图片，原生结果与兼容投影必须保持相同顺序。 */
    @Test
    fun toolImageStaysWithSecondResultAcrossProtocols() {
        val calls =
            listOf("a", "b").map { LLMToolCall(name = "lookup", arguments = "{}", remoteId = it) }
        val image = LLMImageReference(
            uuid = "fixture-pixels",
            mimeType = "image/png",
            width = 32,
            height = 24,
            byteCount = 128
        )
        val exchange = LLMToolExchange(
            turn = LLMToolTurn(
                content = "",
                calls = calls,
                continuation = JsonArray(),
                finishReason = "tool_calls",
                model = "fixture"
            ),
            results = calls.map {
                jsonObject(
                    "kind" to "success",
                    "data" to jsonObject("value" to it.remoteId)
                )
            },
            resultImages = mapOf(1 to listOf(image))
        )
        val request = mRequest.copy(exchanges = listOf(exchange), tailInstruction = "finish")
        // 计量和发送使用相同位置，尾部指令不能覆盖工具图片。
        for (protocol in LLMProviderProtocol.entries) {
            val raw = ToolWireRequest.forTokenCount(
                provider = provider(protocol),
                request = request,
                stream = false
            )
            assertEquals(protocol.name, 1, raw.split(image.uuid).size - 1)
            assertTrue(raw.indexOf(image.uuid) < raw.lastIndexOf("finish"))
            val body = parseObject(raw)
            val second = when (protocol) {
                LLMProviderProtocol.OpenAICompatible -> body.getAsJsonArray("messages").last()
                LLMProviderProtocol.Gemini -> body.getAsJsonArray("contents").last()
                LLMProviderProtocol.AnthropicMessages -> body.getAsJsonArray("messages")
                    .last().asJsonObject.getAsJsonArray("content")[1]

                else -> body.getAsJsonArray("input")[2]
            }
            assertTrue(protocol.name, second.toString().contains(image.uuid))
            if (protocol == LLMProviderProtocol.OpenAICompatible || protocol == LLMProviderProtocol.Gemini) {
                assertTrue(second.toString().contains("result #2"))
            }
        }
    }

    /** 直接核对兼容协议实际发送的角色、正文与图片块顺序。 */
    @Test
    fun openAiPrefixRespectsPostProcessingAndPreservesImageOrder() {
        val image = LLMContentBlock.Image(LLMImageReference("image", "image/png", 16, 16, 32))
        val user =
            LLMMessage(LLMMessageRole.User, "look", listOf(image, LLMContentBlock.Text("look")))
        val messages = listOf(
            LLMMessage(LLMMessageRole.System, "rules"),
            LLMMessage(LLMMessageRole.System, "scene"),
            user
        )
        for (mode in PromptPostProcessingMode.entries) {
            val projected = applyPrefixPostProcessing(messages, 2, mode)
            val request = mRequest.copy(base = mRequest.base.copy(messages = projected))
            val wire = parseObject(
                ToolWireRequest.encode(
                    provider(LLMProviderProtocol.OpenAICompatible),
                    request,
                    false
                ) { "data:image/png;base64,eA==" }).getAsJsonArray("messages")
            // 合并系统消息时不移动图片，单用户模式下只在图片前增加指令。
            val roles = wire.map { it.asJsonObject["role"].asString }
            val expected = when (mode) {
                PromptPostProcessingMode.None -> listOf("system", "system", "user")
                PromptPostProcessingMode.SingleUserMessage -> listOf("user")
                else -> listOf("system", "user")
            }
            assertEquals(expected, roles)
            val blocks = wire.last().asJsonObject.getAsJsonArray("content")
            assertEquals("image_url", blocks[blocks.size() - 2].asJsonObject["type"].asString)
            assertEquals("look", blocks.last().asJsonObject["text"].asString)
            if (mode == PromptPostProcessingMode.SingleUserMessage) assertEquals(
                "rules\n\nscene",
                blocks.first().asJsonObject["text"].asString
            )
            else if (mode != PromptPostProcessingMode.None) assertEquals(
                "rules\n\nscene",
                wire.first().asJsonObject["content"].asString
            )
        }
    }

    @Test
    fun openAiMathContractsRetainBoundsAndResponsesMergeReasoningOptions() {
        val tools = BuiltinToolRegistrations.catalog.registrations
            .map { it.specification.definition() }
            .filter { it.name in setOf("roll_dice", "calculate") }
        assertEquals(2, tools.size)
        for (protocol in listOf(
            LLMProviderProtocol.OpenAICompatible,
            LLMProviderProtocol.OpenAIResponses
        )) {
            val provider = provider(protocol).copy(
                temperature = 0.7f, topP = 0.9f, sendTemperature = true, sendTopP = true,
                requestBodyPatchJson = if (protocol == LLMProviderProtocol.OpenAIResponses)
                    """{"reasoning":{"effort":"high"},"include":["web_search_call.action.sources"]}""" else "{}",
            )
            val body = parseObject(
                ToolWireRequest.encode(
                    provider,
                    mRequest.copy(tools = tools),
                    true
                ) { it.uuid })
            val declarations = body.getAsJsonArray("tools").map {
                it.asJsonObject.getAsJsonObject("function") ?: it.asJsonObject
            }
            declarations.forEach {
                assertFalse(it.has("strict"))
                assertTrue(it["parameters"].toString().contains("maxLength"))
            }
            if (protocol == LLMProviderProtocol.OpenAIResponses) {
                assertFalse(body.has("temperature") || body.has("top_p"))
                assertEquals(
                    setOf("web_search_call.action.sources", "reasoning.encrypted_content"),
                    body.getAsJsonArray("include").map { it.asString }.toSet()
                )
            }
        }
    }

    @Test
    fun responsesTerminalReleasesOpenStreamAndFiltersCommentary() = runBlocking {
        val collected = mutableListOf<LLMToolStreamEvent>()
        val lines = flow {
            // 终态后连接保持打开，只有传输层主动停止才能在超时前返回。
            for (data in listOf(
                """{"type":"response.output_item.added","output_index":0,"item":{"type":"message","phase":"commentary"}}""",
                """{"type":"response.output_text.delta","output_index":0,"delta":"private"}""",
                """{"type":"response.output_text.delta","output_index":1,"delta":"null"}""",
                """{"type":"response.completed","response":{"status":"completed","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"hello"}]}]}}""",
            )) {
                emit("data: $data")
                emit("")
            }
            awaitCancellation()
        }
        val turn = withTimeout(2_000) {
            collectToolStream(
                lines,
                LLMProviderProtocol.OpenAIResponses,
                "model",
                {}) { collected.add(it) }
        }
        assertEquals("hello", turn.content)
        assertEquals(listOf(LLMToolStreamEvent.Preview("null")), collected)
    }

    @Test
    fun compatibleUsageAndReasoningAreOptional() {
        val provider = provider(LLMProviderProtocol.OpenAICompatible)
        for (report in listOf(false, true)) {
            val body = parseObject(
                ToolWireRequest.encode(
                    provider.copy(useServerReportedUsage = report),
                    mRequest,
                    true
                ) { it.uuid })
            assertEquals(report, body.has("stream_options"))
        }
        // 无推理模型不能回放空思考，兼容网关的两种增量字段则均可展示。
        val codec = ToolWireRequest.codec(provider.protocol)
        val frame =
            parseObject("""{"choices":[{"delta":{"content":"hi"},"finish_reason":"stop"}]}""")
        val stream = codec.stream()
        stream.accept("", frame)
        assertFalse(stream.finish("model").continuation.toString().contains("reasoning_content"))
        for (field in listOf("reasoning", "reasoning_content")) {
            val delta = parseObject("""{"choices":[{"delta":{"$field":"thinking"}}]}""")
            assertTrue(
                stream.preview("", delta).contains(LLMToolStreamEvent.Preview("thinking", true))
            )
        }
    }

    @Test
    fun geminiAcceptsTrailingUsageAndPreservesFinalizedRoles() {
        val protocol = LLMProviderProtocol.Gemini
        val request = mRequest.copy(
            base = mRequest.base.copy(
                isPromptFinalized = true, messages = listOf(
                    LLMMessage(LLMMessageRole.User, "one"), LLMMessage(LLMMessageRole.User, "two")
                )
            )
        )
        val body =
            parseObject(ToolWireRequest.encode(provider(protocol), request, false) { it.uuid })
        assertFalse(body.has("systemInstruction"))
        assertEquals(2, body.getAsJsonArray("contents").size())
        val stream = ToolWireRequest.codec(protocol).stream()
        stream.accept(
            "",
            parseObject("""{"candidates":[{"content":{"parts":[{"text":"hi"}]},"finishReason":"STOP"}]}""")
        )
        stream.accept(
            "",
            parseObject("""{"candidates":[{"content":{"parts":[]}}],"usageMetadata":{"promptTokenCount":3,"totalTokenCount":9}}""")
        )
        val turn = stream.finish("model")
        assertEquals("hi", turn.content)
        assertEquals(6, turn.usage?.completionTokens)
    }

    @Test
    fun anthropicAllowsPauseAndCountsCachedInputWithoutEmptyTextBlocks() {
        val protocol = LLMProviderProtocol.AnthropicMessages
        val image = LLMContentBlock.Image(LLMImageReference("fixture", "image/png", 8, 8, 4))
        val base = mRequest.base.copy(
            messages = listOf(
                LLMMessage(
                    LLMMessageRole.User,
                    "",
                    listOf(image)
                )
            )
        )
        val body = parseObject(
            ToolWireRequest.encode(
                provider(protocol),
                mRequest.copy(base = base),
                false
            ) { "data:image/png;base64,eA==" })
        assertFalse(body.has("system"))
        val parts = body.getAsJsonArray("messages").single().asJsonObject.getAsJsonArray("content")
        assertEquals(listOf("image"), parts.map { it.asJsonObject["type"].asString })
        for (reason in listOf("stop_sequence", "pause_turn")) {
            val reply =
                parseObject("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"$reason","usage":{"input_tokens":3,"cache_creation_input_tokens":2,"cache_read_input_tokens":5,"output_tokens":1}}""")
            val turn = ToolWireRequest.codec(protocol).decode(reply, "model").requireValidToolTurn()
            assertEquals(10, turn.usage?.promptTokens)
        }
    }

    /** Anthropic 流式保留字面量 null 文本与签名，并兼容托管工具块与客户端调用混排。 */
    @Test
    fun anthropicStreamPreservesLiteralNullFragmentsAndHostedToolBlocks() {
        val stream = ToolWireRequest.codec(LLMProviderProtocol.AnthropicMessages).stream()
        stream.accept(
            "message_start",
            parseObject("""{"message":{"model":"claude","usage":{"input_tokens":5}}}""")
        )
        // 思考与签名分片若恰好出现字面量 null 不能被过滤，否则会破坏续接校验签名。
        stream.accept(
            "content_block_start",
            parseObject("""{"index":0,"content_block":{"type":"thinking","thinking":"","signature":""}}""")
        )
        stream.accept(
            "content_block_delta",
            parseObject("""{"index":0,"delta":{"type":"thinking_delta","thinking":"null"}}""")
        )
        stream.accept(
            "content_block_delta",
            parseObject("""{"index":0,"delta":{"type":"signature_delta","signature":"null"}}""")
        )
        stream.accept("content_block_stop", parseObject("""{"index":0}"""))
        // 托管工具块在前时不应触发 unexpected_arguments，也不应与客户端 tool_use 错位。
        stream.accept(
            "content_block_start",
            parseObject("""{"index":1,"content_block":{"type":"server_tool_use","id":"srv_1","name":"web_search","input":{}}}""")
        )
        stream.accept(
            "content_block_delta",
            parseObject("""{"index":1,"delta":{"type":"input_json_delta","partial_json":"{\"q\":\"test\"}"}}""")
        )
        stream.accept("content_block_stop", parseObject("""{"index":1}"""))
        stream.accept(
            "content_block_start",
            parseObject("""{"index":2,"content_block":{"type":"tool_use","id":"call_1","name":"lookup","input":{}}}""")
        )
        stream.accept(
            "content_block_delta",
            parseObject("""{"index":2,"delta":{"type":"input_json_delta","partial_json":"{\"city\":\"Tokyo\"}"}}""")
        )
        stream.accept("content_block_stop", parseObject("""{"index":2}"""))
        stream.accept(
            "content_block_start",
            parseObject("""{"index":3,"content_block":{"type":"text","text":""}}""")
        )
        val preview = stream.preview(
            "content_block_delta",
            parseObject("""{"index":3,"delta":{"type":"text_delta","text":"null"}}""")
        )
        assertEquals(listOf(LLMToolStreamEvent.Preview("null")), preview)
        stream.accept(
            "content_block_delta",
            parseObject("""{"index":3,"delta":{"type":"text_delta","text":"null"}}""")
        )
        stream.accept("content_block_stop", parseObject("""{"index":3}"""))
        stream.accept(
            "message_delta",
            parseObject("""{"delta":{"stop_reason":"tool_use"},"usage":{"output_tokens":3}}""")
        )
        stream.accept("message_stop", parseObject("""{}"""))

        val turn = stream.finish("claude")
        assertEquals("null", turn.content)
        assertEquals("null", turn.reasoning)
        assertEquals(1, turn.calls.size)
        assertEquals("""{"city":"Tokyo"}""", turn.calls.single().arguments)
        assertEquals("null", turn.continuation[0].asJsonObject["signature"].asString)
    }

    /** Gemini 代理返回显式 JSON null 布尔标记时安全按 false 处理，不抛出类型异常。 */
    @Test
    fun geminiToleratesExplicitNullThoughtAndContinuationFlags() {
        val codec = ToolWireRequest.codec(LLMProviderProtocol.Gemini)
        val reply = parseObject(
            """{"candidates":[{"content":{"parts":[{"text":"hello","thought":null},{"functionCall":{"name":"lookup","args":null,"willContinue":null,"partialArgs":null}}]},"finishReason":"STOP"}]}"""
        )
        val turn = codec.decode(reply, "gemini")
        assertEquals("hello", turn.content)
        assertEquals("{}", turn.calls.single().arguments)
        val events = codec.stream().preview(
            "",
            parseObject("""{"candidates":[{"content":{"parts":[{"text":"null","thought":null}]}}]}""")
        )
        assertEquals(listOf(LLMToolStreamEvent.Preview("null")), events)
    }

    /** Gemini Interactions 兼容 arguments 增量、终帧 null 参数回填以及失败状态中止。 */
    @Test
    fun geminiInteractionsHandlesArgumentsDeltaNullTerminalArgsAndFailureStatus() {
        val codec = ToolWireRequest.codec(LLMProviderProtocol.GeminiInteractions)
        val stream = codec.stream()
        stream.accept(
            "step.start",
            parseObject("""{"index":0,"step":{"type":"function_call","id":"c1","name":"lookup"}}""")
        )
        stream.accept(
            "step.delta",
            parseObject("""{"index":0,"delta":{"type":"arguments","arguments_delta":"{\"city\":\"Kyoto\"}"}}""")
        )
        stream.accept("step.stop", parseObject("""{"index":0}"""))
        stream.accept(
            "interaction.requires_action",
            parseObject("""{"interaction":{"status":"requires_action","steps":[{"type":"function_call","id":"c1","name":"lookup","arguments":null}]}}""")
        )
        val turn = stream.finish("gemini")
        assertEquals("""{"city":"Kyoto"}""", turn.calls.single().arguments)

        // status_update 上报 failed 或 cancelled 时必须立刻抛协议错误。
        val failed = codec.stream()
        val error = runCatching {
            failed.accept(
                "interaction.status_update",
                parseObject("""{"status":"failed"}""")
            )
        }.exceptionOrNull()
        assertTrue(error is LLMToolProtocolException && error.code == "provider_error")
    }

    /** 兼容网关同帧空白推理占位应回退至非空白别名，分片缺少 index 时须按既定顺序匹配并拒绝多调用歧义。 */
    @Test
    fun compatibleReasoningAliasAndFallbackIndexOrderingMatchProtocolRules() {
        val codec = OpenAICompatibleToolCodec()
        // 非流式与流式均应跳过纯空白 reasoning_content 并读取 reasoning 别名。
        val reply = parseObject(
            """{"choices":[{"finish_reason":"stop","message":{"content":"Answer","reasoning_content":" ","reasoning":"Actual thought"}}]}"""
        )
        assertEquals("Actual thought", codec.decode(reply, "model").reasoning)

        val frame = parseObject(
            """{"choices":[{"finish_reason":"stop","delta":{"content":"Answer","reasoning_content":" ","reasoning":"Actual thought"}}]}"""
        )
        val reasoningStream = codec.stream()
        val previewEvents = reasoningStream.preview("", frame)
        assertTrue(
            previewEvents.contains(
                LLMToolStreamEvent.Preview(text = "Actual thought", reasoning = true),
            ),
        )
        reasoningStream.accept("", frame)
        assertEquals("Actual thought", reasoningStream.finish("model").reasoning)

        // 兼容驼峰 reasoningContent 字段的流式预览与聚合。
        val camelFrame = parseObject(
            """{"choices":[{"finish_reason":"stop","delta":{"content":"Done","reasoningContent":"Camel thought"}}]}"""
        )
        val camelStream = codec.stream()
        assertTrue(
            camelStream.preview("", camelFrame).contains(
                LLMToolStreamEvent.Preview(text = "Camel thought", reasoning = true),
            ),
        )
        camelStream.accept("", camelFrame)
        assertEquals("Camel thought", camelStream.finish("model").reasoning)

        // 流式分片缺 index 时：单调用可安全续接，新增 ID 追加新槽位，按 ID 可回填已有调用，多调用缺 ID 必须报歧义。
        val callStream = codec.stream()
        callStream.accept(
            "",
            parseObject("""{"choices":[{"delta":{"tool_calls":[{"id":"c1","function":{"name":"lookup","arguments":"{\"q\":"}}]}}]}""")
        )
        callStream.accept(
            "",
            parseObject("""{"choices":[{"delta":{"tool_calls":[{"function":{"arguments":"\"a\"}"}}]}}]}""")
        )
        callStream.accept(
            "",
            parseObject("""{"choices":[{"delta":{"tool_calls":[{"id":"c2","function":{"name":"lookup","arguments":"{\"q\":"}}]}}]}""")
        )
        callStream.accept(
            "",
            parseObject("""{"choices":[{"delta":{"tool_calls":[{"id":"c2","function":{"arguments":"\"b\"}"}}]}}]}""")
        )
        val ambiguousError = runCatching {
            callStream.accept(
                "",
                parseObject("""{"choices":[{"delta":{"tool_calls":[{"function":{"arguments":"x"}}]}}]}""")
            )
        }.exceptionOrNull()
        assertTrue(ambiguousError is LLMToolProtocolException && ambiguousError.code == "ambiguous_call_delta")
        callStream.accept(
            "",
            parseObject("""{"choices":[{"finish_reason":"tool_calls","delta":{}}]}""")
        )
        val turn = callStream.finish("model").requireValidToolTurn()
        assertEquals(listOf("c1", "c2"), turn.calls.map { call -> call.remoteId })
        assertEquals(
            listOf("""{"q":"a"}""", """{"q":"b"}"""),
            turn.calls.map { call -> call.arguments },
        )
    }

    private fun provider(protocol: LLMProviderProtocol) = LLMProviderConfig(
        "Fixture",
        LLMProviderType.Custom,
        protocol,
        "https://example.invalid",
        model = "fixture"
    )
}
