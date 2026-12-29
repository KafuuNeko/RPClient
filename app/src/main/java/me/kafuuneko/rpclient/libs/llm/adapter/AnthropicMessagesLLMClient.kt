package me.kafuuneko.rpclient.libs.llm.adapter

import com.google.gson.JsonObject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.LLMClient
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationResponse
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.llm.model.LLMUsage
import me.kafuuneko.rpclient.libs.llm.model.resolveFor
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * Anthropic Messages API 适配器。
 *
 * Anthropic 仅允许独立的前置 system 字段，因此开头连续 system 消息会被提取，
 * 历史中的 system 消息则以带标签的 user 内容保留其语义。
 */
class AnthropicMessagesLLMClient(
    private val mOkHttpClient: OkHttpClient,
    private val mLLMRequestLogRepository: LLMRequestLogRepository,
    private val mProvider: LLMProviderConfig,
    private val mImageRuntime: MessageImageRuntime? = null,
    private val mImageCapabilities: ImageInputCapabilityResolver = ImageInputCapabilityResolver()
) : LLMClient {
    private val mToolClient by lazy {
        NativeToolTurnClient(
            mOkHttpClient,
            mLLMRequestLogRepository,
            mProvider,
            mImageRuntime,
            mImageCapabilities
        )
    }

    /**
     * 原生工具请求与普通文本生成分别编码。
     *
     * @param request 本轮需要发送的工具请求。
     * @return 含正文或工具调用的完整模型轮次。
     */
    override suspend fun generateToolTurn(request: LLMToolGenerationRequest): LLMToolTurn =
        mToolClient.generate(request)

    /**
     * 仅完整工具轮次可交给运行引擎执行。
     *
     * @param request 本轮需要发送的工具请求。
     * @return 按协议顺序发布的工具调用和正文事件流。
     */
    override fun streamToolTurn(request: LLMToolGenerationRequest): Flow<LLMToolStreamEvent> =
        mToolClient.stream(request)

    /**
     * Anthropic Messages 非流式调用，适用于 Claude 官方接口。
     */
    override suspend fun generate(request: LLMGenerationRequest): LLMGenerationResponse {
        val model = request.model ?: mProvider.model
        val httpRequest = buildRequest(request = request, model = model, stream = false)
        try {
            val raw = runCatching {
                mOkHttpClient.await(httpRequest.request)
            }.onSuccess { text ->
                mLLMRequestLogRepository.trySaveLog(
                    provider = mProvider,
                    model = model,
                    isStreaming = false,
                    requestJson = httpRequest.payloadJson,
                    responseJson = { text },
                )
            }.onFailure { error ->
                mLLMRequestLogRepository.trySaveLog(
                    provider = mProvider,
                    model = model,
                    isStreaming = false,
                    requestJson = httpRequest.payloadJson,
                    responseJson = { error.toErrorJson() },
                )
            }.getOrElse { error ->
                throw if (request.messages.any { message -> message.images.isNotEmpty() }) mImageCapabilities.recordFailure(
                    provider = mProvider.copy(model = model),
                    error = error,
                ) else error
            }
            return raw.toAnthropicResponse(
                fallbackModel = model,
                includeReasoningInContent = request.includeReasoningInContent,
            )
        } finally {
            httpRequest.temporaryFile?.delete()
        }
    }

    /**
     * Anthropic Messages 流式调用，解析 content_block_delta 事件中的 text。
     */
    override fun streamGenerate(request: LLMGenerationRequest): Flow<LLMStreamEvent> {
        val model = request.model ?: mProvider.model
        return flow {
            val httpRequest = buildRequest(request = request, model = model, stream = true)
            try {
                // 请求开始时决定是否采集，普通模式不创建日志缓冲或补录中途开启前的内容。
                val rawChunks = if (AppModel.debugModeEnabled) LLMStreamLog() else null
                val partMapper = LLMStreamPartMapper(
                    includeReasoningInContent = request.includeReasoningInContent,
                    captureReasoning = request.captureReasoning,
                )
                runCatching {
                    // 收到协议明确终态后立即结束收集，不继续等待服务端关闭响应体。
                    mOkHttpClient.streamLines(
                        request = httpRequest.request,
                        onConnected = { emit(LLMStreamEvent.Connected) },
                    ).takeWhile { line ->
                        // 限制流式响应日志大小，并清除图片 Base64 等内容
                        rawChunks?.append(line)
                        val parts = parseAnthropicStreamParts(line)
                        parts.forEach { part ->
                            partMapper.map(part).forEach { event -> emit(event) }
                        }
                        parts.none { part -> part is LLMProviderStreamPart.Finished && part.terminal }
                    }.collect {}
                    // 兼容未发送 message_stop 便关闭连接的代理服务
                    partMapper.finish().forEach { event -> emit(event) }
                }.onSuccess {
                    mLLMRequestLogRepository.trySaveLog(
                        provider = mProvider,
                        model = model,
                        isStreaming = true,
                        requestJson = httpRequest.payloadJson,
                        responseJson = { rawChunks?.toJson() },
                    )
                }.onFailure { error ->
                    mLLMRequestLogRepository.trySaveLog(
                        provider = mProvider,
                        model = model,
                        isStreaming = true,
                        requestJson = httpRequest.payloadJson,
                        responseJson = { rawChunks?.apply { addError(error.message) }?.toJson() },
                    )
                    throw if (request.messages.any { message -> message.images.isNotEmpty() }) mImageCapabilities.recordFailure(
                        provider = mProvider.copy(model = model),
                        error = error,
                    ) else error
                }
            } finally {
                httpRequest.temporaryFile?.delete()
            }
        }
    }

    /**
     * 构建 Anthropic Messages 请求体。stream 参数控制是否返回 SSE。
     */
    private suspend fun buildRequest(
        request: LLMGenerationRequest,
        model: String,
        stream: Boolean,
    ): LLMHttpRequest {
        if (request.messages.any { it.images.isNotEmpty() }) mImageCapabilities.requireImages(
            mProvider.copy(model = model)
        )
        val codec = MultimodalWireCodec(mProvider.copy(model = model))
        val options = request.options.resolveFor(mProvider)
        val payload = JSONObject()
            .put("model", model)
            .put("max_tokens", options.maxTokens)
            .put("messages", request.messages.toAnthropicMessages(codec, request.isPromptFinalized))
            .put("stream", stream)
        options.temperature?.let { payload.put("temperature", it) }
        options.topP?.let { payload.put("top_p", it) }
        val systemPrompt = request.messages.leadingSystemPrompt()
        if (systemPrompt.isNotBlank()) payload.put("system", systemPrompt)
        if (options.stop.isNotEmpty()) payload.put("stop_sequences", options.stop.toJsonArray())
        val finalPayload = payload.withRequestBodyExtensions(mProvider, request)
        val prepared = codec.prepare(finalPayload, request, mImageRuntime)

        return prepared.toHttpRequest {
            Request.Builder()
                .url("${mProvider.normalizedBaseUrl()}/v1/messages")
                .post(prepared.body)
                .header("x-api-key", mProvider.apiKey)
                .header("anthropic-version", "2023-06-01")
                .header("Content-Type", "application/json")
                .applyProviderHeaders(mProvider)
                .build()
        }
    }

    /**
     * 转换通用消息为 Anthropic messages 数组。
     */
    private fun List<LLMMessage>.toAnthropicMessages(
        codec: MultimodalWireCodec,
        finalized: Boolean
    ): JSONArray {
        return JSONArray().also { array ->
            (if (finalized) dropWhile { message -> message.role == LLMMessageRole.System } else toAlternatingConversationMessages()).forEach { message ->
                array.put(
                    JSONObject()
                        .put("role", message.toAnthropicRole())
                        .put("content", codec.content(message)),
                )
            }
        }
    }

    /**
     * 解析 Anthropic 非流式完整响应。
     */
    private fun String.toAnthropicResponse(
        fallbackModel: String,
        includeReasoningInContent: Boolean,
    ): LLMGenerationResponse {
        val json = JSONObject(this)
        val blocks = json.optJSONArray("content")
        val content = blocks?.joinTextFields(type = "text").orEmpty()
        val reasoningContent = blocks
            ?.joinStringFields(field = "thinking", type = "thinking")
            .orEmpty()
        return LLMGenerationResponse(
            content = if (includeReasoningInContent) {
                mergeReasoningContent(reasoningContent, content)
            } else {
                content
            },
            model = json.optString("model", fallbackModel),
            provider = mProvider.providerType,
            usage = parseAnthropicUsage(this),
            reasoningContent = reasoningContent,
            finishReason = json.optString("stop_reason").takeIf { it.isNotBlank() },
            rawResponse = this,
        )
    }

}

/** 解析 Anthropic Messages SSE 行中的 thinking、text 与完成事件。 */
internal fun parseAnthropicStreamParts(line: String): List<LLMProviderStreamPart> {
    if (!line.startsWith("data:")) return emptyList()
    val data = line.removePrefix("data:").trim()
    val json = parseContentStreamEvent(data) ?: return emptyList()
    if (json.cleanString("type") == "message_stop") {
        return listOf(LLMProviderStreamPart.Finished(rawChunk = data))
    }
    val delta = json.objectOrNull("delta")
    val contentBlock = json.objectOrNull("content_block")
    val message = json.objectOrNull("message")
    val usage = json.anthropicUsage()
        ?: message?.anthropicUsage()
    val model = message?.cleanString("model")
    return buildList {
        usage?.let { llmUsage -> add(LLMProviderStreamPart.Usage(llmUsage, model)) }
        // content_block_start 可能携带首段内容，不能只等待后续 delta
        contentBlock?.toAnthropicProviderPart(data)?.let(::add)
        delta?.toAnthropicProviderPart(data)?.let(::add)
        delta?.cleanString("stop_reason")?.takeIf { text -> text.isNotBlank() }?.let { text ->
            add(
                element = LLMProviderStreamPart.Finished(
                    rawChunk = data,
                    finishReason = text,
                    terminal = false,
                ),
            )
        }
    }
}

/** 解析 Anthropic 用量，并把缓存创建与命中 Token 纳入输入总量。 */
internal fun parseAnthropicUsage(value: String): LLMUsage? {
    return parseStreamJsonObject(value)?.anthropicUsage()
}

internal fun JsonObject.anthropicUsage(): LLMUsage? {
    return objectOrNull("usage")?.anthropicUsageFromContainer()
}

private fun JsonObject.anthropicUsageFromContainer(): LLMUsage? {
    val directInput = intOrNull("input_tokens")
    val cacheCreation = intOrNull("cache_creation_input_tokens")
    val cacheRead = intOrNull("cache_read_input_tokens")
    val output = intOrNull("output_tokens")
    val hasNoUsageCounts = directInput == null
        && cacheCreation == null
        && cacheRead == null
        && output == null
    if (hasNoUsageCounts) {
        return null
    }
    // 输入总量包含未缓存、缓存写入与缓存读取；明细保留读写各自的数值。
    val input = if (directInput != null || cacheCreation != null || cacheRead != null) {
        (directInput ?: 0) + (cacheCreation ?: 0) + (cacheRead ?: 0)
    } else {
        null
    }
    return LLMUsage(
        promptTokens = input,
        completionTokens = output,
        totalTokens = if (input != null && output != null) input + output else null,
        cachedPromptTokens = cacheRead,
        cacheCreationPromptTokens = cacheCreation,
    )
}

private fun JsonObject.toAnthropicProviderPart(rawChunk: String): LLMProviderStreamPart? {
    // 纯换行与空白增量属于有效排版，仅过滤空字符串而非 isNotBlank
    return when (cleanString("type")) {
        "thinking", "thinking_delta" -> cleanString("thinking")
            .takeIf { text -> text.isNotEmpty() }
            ?.let { text -> LLMProviderStreamPart.Reasoning(text, rawChunk) }

        "text", "text_delta" -> cleanString("text")
            .takeIf { text -> text.isNotEmpty() }
            ?.let { text -> LLMProviderStreamPart.Text(text, rawChunk) }

        else -> cleanString("text")
            .takeIf { text -> text.isNotEmpty() }
            ?.let { text -> LLMProviderStreamPart.Text(text, rawChunk) }
    }
}
