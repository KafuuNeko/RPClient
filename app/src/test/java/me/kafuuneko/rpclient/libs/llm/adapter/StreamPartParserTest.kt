package me.kafuuneko.rpclient.libs.llm.adapter

import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.LLMResponseException
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.requireNonEmptyContent
import me.kafuuneko.rpclient.model.GenerationFailureAction
import me.kafuuneko.rpclient.model.toFailureAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证 OpenAI Compatible、Anthropic 与 Gemini 旧流式解析器保留纯换行与纯空白增量。 */
class StreamPartParserTest {
    /** 有意义的字符串分片与合帧发送应产生同一段内容。 */
    @Test
    fun plainStreamPreservesLiteralNullAcrossFrameBoundaries() {
        // 使用同一份正文和三个实际的普通流解析器。
        val cases = listOf(
            ::parseOpenAIStreamParts to """data: {"choices":[{"delta":{"content":"VALUE"}}]}""",
            ::parseAnthropicStreamParts to """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"VALUE"}}""",
            ::parseGeminiStreamParts to """data: {"candidates":[{"content":{"parts":[{"text":"VALUE"}]}}]}""",
        )

        fun render(parts: List<String>) = cases.map { (parser, pattern) ->
            val mapper =
                LLMStreamPartMapper(includeReasoningInContent = false, captureReasoning = false)
            val lines = parts.map { pattern.replace("VALUE", it) }
            collectEvents(lines, parser, mapper).filterIsInstance<LLMStreamEvent.Delta>()
                .joinToString(separator = "") { it.content }
        }
        // 单帧和独立字面量都应完整保留大小写，真实空值和非文本字段不生成正文。
        for (literal in listOf("null", "NULL")) {
            val expected = List(cases.size) { "a=$literal." }
            assertEquals(expected, render(listOf("a=$literal.")))
            assertEquals(expected, render(listOf("a=", literal, ".")))
        }
        for ((parser, pattern) in cases) {
            for (value in listOf("null", "false", "42")) {
                val parts = parser(pattern.replace("\"VALUE\"", value))
                assertTrue(parts.none { it is LLMProviderStreamPart.Text })
            }
        }
    }

    /** 推理片段与正文遵循同一字符串规则，完成原因仍需忽略网关的伪空值。 */
    @Test
    fun literalNullReasoningDoesNotFinishTheStream() {
        val openAI = parseOpenAIStreamParts(
            """data: {"choices":[{"delta":{"reasoning_content":"null"},"finish_reason":"null"}]}"""
        )
        val anthropic = parseAnthropicStreamParts(
            """data: {"delta":{"type":"thinking_delta","thinking":"null","stop_reason":"null"}}"""
        )
        val gemini = parseGeminiStreamParts(
            """data: {"candidates":[{"content":{"parts":[{"text":"null","thought":true}]},"finishReason":"null"}]}"""
        )
        for (parts in listOf(openAI, anthropic, gemini)) {
            assertEquals("null", (parts.single() as LLMProviderStreamPart.Reasoning).content)
        }
    }

    /** 流内策略或权限拒绝不可重试，未知错误不泄漏服务端明文。 */
    @Test
    fun rejectionCodesSurviveStreamParsing() {
        val cases = mapOf(
            """{"error":{"code":"content_policy_violation"}}""" to GenerationFailure.ContentPolicy,
            """{"error":{"type":"authentication_error"}}""" to GenerationFailure.Unauthorized,
            """{"error":{"code":403,"status":"PERMISSION_DENIED"}}""" to GenerationFailure.Forbidden,
            """{"error":{"status":"UNAUTHENTICATED"}}""" to GenerationFailure.Unauthorized,
            """{"type":"error","code":"content_filter"}""" to GenerationFailure.ContentPolicy,
        )
        // 分类和页面提供的动作都必须匹配拒绝语义。
        for ((frame, expected) in cases) {
            val error =
                assertThrows(LLMResponseException::class.java) { parseContentStreamEvent(frame) }
            val failure = requireNotNull(classifyGenerationFailure(error))
            assertEquals(expected, failure)
            assertTrue(failure.toFailureAction() != GenerationFailureAction.Retry)
        }
        // 配额耗尽仍走已有的限流分类。
        val limited = assertThrows(LLMResponseException::class.java) {
            parseContentStreamEvent("""{"error":{"code":429,"status":"RESOURCE_EXHAUSTED"}}""")
        }
        assertEquals(GenerationFailure.RateLimited, classifyGenerationFailure(limited))
        // 未知错误码与可能包含敏感信息的原始消息均不应透传。
        val unknown = assertThrows(LLMResponseException::class.java) {
            parseContentStreamEvent("""{"error":{"code":"vendor_detail","message":"Private fixture token"}}""")
        }
        assertEquals("stream_error", unknown.code)
        assertFalse(unknown.message.orEmpty().contains("Private fixture token"))
    }

    /** 先收到正文也不能把显式错误当作正常结束，缺少结束标记本身仍允许。 */
    @Test
    fun explicitErrorsAfterContentInterruptAllContentStreams() {
        val cases = listOf(
            ::parseOpenAIStreamParts to """data: {"choices":[{"delta":{"content":"partial"}}]}""",
            ::parseAnthropicStreamParts to """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"partial"}}""",
            ::parseGeminiStreamParts to """data: {"candidates":[{"content":{"parts":[{"text":"partial"}]}}]}""",
        )
        for ((parser, line) in cases) {
            val mapper =
                LLMStreamPartMapper(includeReasoningInContent = false, captureReasoning = false)
            val events = parser(line).flatMap(mapper::map)
            assertEquals(
                "partial",
                events.filterIsInstance<LLMStreamEvent.Delta>().single().content
            )
            // 校验错误对象和仅带事件类型的错误帧，均不透传服务端原文。
            val error = assertThrows(LLMResponseException::class.java) {
                parser("""data: {"error":{"message":"provider data"}}""")
            }
            assertEquals("stream_error", error.code)
            assertThrows(LLMResponseException::class.java) { parser("""data: {"type":"error"}""") }
            assertTrue(parser("""data: {"error":null}""").isEmpty())
        }
    }

    @Test
    fun openAIStreamPartsPreserveNewlineAndWhitespaceDeltas() {
        val mapper =
            LLMStreamPartMapper(includeReasoningInContent = true, captureReasoning = true)
        // 覆盖正文与推理中的纯换行、独立空格，以及思考期间空字符串和 JSON 空值的边界。
        val lines = listOf(
            """data: {"choices":[{"delta":{"role":"assistant","content":""}}]}""",
            """data: {"choices":[{"delta":{"reasoning_content":" \n"}}]}""",
            """data: {"choices":[{"delta":{"reasoning_content":"Step A","content":""}}]}""",
            """data: {"choices":[{"delta":{"reasoning_content":"\n\n"}}]}""",
            """data: {"choices":[{"delta":{"reasoning":"Step B","content":null}}]}""",
            """data: {"choices":[{"delta":{"content":"First line"}}]}""",
            """data: {"choices":[{"delta":{"content":"\n"}}]}""",
            """data: {"choices":[{"delta":{"content":"Second"}}]}""",
            """data: {"choices":[{"delta":{"content":" "}}]}""",
            """data: {"choices":[{"delta":{"content":"line"}}]}""",
            """data: {"choices":[{"delta":{"content":"\n\n"}}]}""",
            """data: {"choices":[{"delta":{"content":null}}]}""",
            """data: {"choices":[{"delta":{"content":"Next paragraph"}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            """data: [DONE]""",
        )

        val events = collectEvents(lines, ::parseOpenAIStreamParts, mapper)
        val combined = events.filterIsInstance<LLMStreamEvent.Delta>()
            .joinToString(separator = "") { event -> event.content }

        assertEquals(
            "<think>\n \nStep A\n\nStep B\n</think>\n\nFirst line\nSecond line\n\nNext paragraph",
            combined,
        )
    }

    @Test
    fun openAIStreamPartsPreferNonBlankReasoningAliasOverWhitespacePlaceholder() {
        // 网关在同一分片混用别名且首选字段仅为空白占位时，应回退到有效推理，同时保留纯空白分片。
        val lines = listOf(
            """data: {"choices":[{"delta":{"reasoning_content":"\n","reasoning":"Plan A"}}]}""",
            """data: {"choices":[{"delta":{"reasoning_content":"\n","reasoning":" ","reasoningContent":""}}]}""",
            """data: {"choices":[{"delta":{"reasoning_content":"\n","reasoning":" ","reasoningContent":"Plan B"}}]}""",
            """data: {"choices":[{"delta":{"content":"Reply"}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            """data: [DONE]""",
        )

        val mergedEvents = collectEvents(
            lines = lines,
            parser = ::parseOpenAIStreamParts,
            mapper = LLMStreamPartMapper(includeReasoningInContent = true, captureReasoning = true),
        )
        val combined = mergedEvents.filterIsInstance<LLMStreamEvent.Delta>()
            .joinToString(separator = "") { event -> event.content }
        assertEquals("<think>\nPlan A\nPlan B\n</think>\n\nReply", combined)

        val separatedEvents = collectEvents(
            lines = lines,
            parser = ::parseOpenAIStreamParts,
            mapper = LLMStreamPartMapper(
                includeReasoningInContent = false,
                captureReasoning = true
            ),
        )
        val reasoning = separatedEvents.filterIsInstance<LLMStreamEvent.ReasoningDelta>()
            .joinToString(separator = "") { event -> event.content }
        val body = separatedEvents.filterIsInstance<LLMStreamEvent.Delta>()
            .joinToString(separator = "") { event -> event.content }
        assertEquals("Plan A\nPlan B", reasoning)
        assertEquals("Reply", body)
    }

    @Test
    fun whitespaceOnlyReasoningDoesNotAddThinkTagsToTheReply() {
        val lines = listOf(
            """data: {"choices":[{"delta":{"reasoning_content":"\n\n"}}]}""",
            """data: {"choices":[{"delta":{"content":"Reply"}}]}""",
            """data: [DONE]""",
        )

        val events = collectEvents(
            lines = lines,
            parser = ::parseOpenAIStreamParts,
            mapper = LLMStreamPartMapper(includeReasoningInContent = true, captureReasoning = true),
        )

        assertEquals("Reply", events.filterIsInstance<LLMStreamEvent.Delta>().single().content)
    }

    @Test
    fun whitespaceOnlyMergedReasoningStillFailsEmptyResponseValidation() {
        val lines = listOf(
            """data: {"choices":[{"delta":{"reasoning_content":"\n\n"}}]}""",
            """data: {"choices":[{"delta":{"reasoning":" "}}]}""",
        )

        // 分别覆盖服务端发送结束信号和传输层直接结束的路径。
        for (ending in listOf(emptyList(), listOf("data: [DONE]"))) {
            val events = collectEvents(
                lines = lines + ending,
                parser = ::parseOpenAIStreamParts,
                mapper = LLMStreamPartMapper(
                    includeReasoningInContent = true,
                    captureReasoning = false
                ),
            )
            assertTrue(events.none { it is LLMStreamEvent.Delta })
            assertThrows(LLMEmptyResponseException::class.java) {
                runBlocking { events.asFlow().requireNonEmptyContent().toList() }
            }
        }
    }

    @Test
    fun anthropicStreamPartsPreserveNewlineAndWhitespaceDeltas() {
        val mapper =
            LLMStreamPartMapper(includeReasoningInContent = false, captureReasoning = true)
        // 覆盖 content_block_start 空块、签名增量以及正文/思考中的纯换行与空格分片。
        val lines = listOf(
            """data: {"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}""",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Plan A"}}""",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"\n\n"}}""",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Plan B"}}""",
            """data: {"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"sig"}}""",
            """data: {"type":"content_block_start","index":1,"content_block":{"type":"text","text":""}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Paragraph 1"}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"\n\n"}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"Hello"}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":" "}}""",
            """data: {"type":"content_block_delta","index":1,"delta":{"type":"text_delta","text":"world"}}""",
            """data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""",
            """data: {"type":"message_stop"}""",
        )

        val events = collectEvents(lines, ::parseAnthropicStreamParts, mapper)
        val body = events.filterIsInstance<LLMStreamEvent.Delta>()
            .joinToString(separator = "") { event -> event.content }
        val reasoning = events.filterIsInstance<LLMStreamEvent.ReasoningDelta>()
            .joinToString(separator = "") { event -> event.content }

        assertEquals("Paragraph 1\n\nHello world", body)
        assertEquals("Plan A\n\nPlan B", reasoning)
    }

    @Test
    fun geminiStreamPartsPreserveNewlineAndWhitespaceDeltas() {
        val mapper =
            LLMStreamPartMapper(includeReasoningInContent = false, captureReasoning = true)
        // 覆盖 thought 推理与普通正文中的纯换行/空格分片，同时忽略无文本字段的分片。
        val lines = listOf(
            """data: {"candidates":[{"content":{"parts":[{"text":"Idea 1","thought":true},{"text":"\n","thought":true},{"text":"Idea 2","thought":true}]}}]}""",
            """data: {"candidates":[{"content":{"parts":[{"thoughtSignature":"sig"},{"text":""}]}}]}""",
            """data: {"candidates":[{"content":{"parts":[{"text":"Line 1"},{"text":"\n\n"},{"text":"Line"},{"text":" "},{"text":"2"}]},"finishReason":"STOP"}]}""",
        )

        val events = collectEvents(lines, ::parseGeminiStreamParts, mapper)
        val body = events.filterIsInstance<LLMStreamEvent.Delta>()
            .joinToString(separator = "") { event -> event.content }
        val reasoning = events.filterIsInstance<LLMStreamEvent.ReasoningDelta>()
            .joinToString(separator = "") { event -> event.content }

        assertEquals("Line 1\n\nLine 2", body)
        assertEquals("Idea 1\nIdea 2", reasoning)
    }

    @Test
    fun whitespaceOnlyStreamsStillFailEmptyResponseValidation() {
        val mapper =
            LLMStreamPartMapper(includeReasoningInContent = false, captureReasoning = false)
        // 保留纯空白分片后，整轮输出仅含换行或空格时仍须被流式空回复校验拦截。
        val lines = listOf(
            """data: {"choices":[{"delta":{"content":"\n\n"}}]}""",
            """data: {"choices":[{"delta":{"content":"   "}}]}""",
            """data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""",
            """data: [DONE]""",
        )
        val events = collectEvents(lines, ::parseOpenAIStreamParts, mapper)

        assertTrue(events.any { event -> event is LLMStreamEvent.Delta })
        assertThrows(LLMEmptyResponseException::class.java) {
            runBlocking {
                events.asFlow()
                    .requireNonEmptyContent()
                    .toList()
            }
        }
    }

    private fun collectEvents(
        lines: List<String>,
        parser: (String) -> List<LLMProviderStreamPart>,
        mapper: LLMStreamPartMapper,
    ): List<LLMStreamEvent> {
        return lines.flatMap { line ->
            parser(line).flatMap(mapper::map)
        } + mapper.finish()
    }
}
