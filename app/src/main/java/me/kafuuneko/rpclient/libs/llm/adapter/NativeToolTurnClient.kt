package me.kafuuneko.rpclient.libs.llm.adapter

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.llm.model.requireValidToolTurn
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.llm.tool.parseProtocolObject
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * 原生工具 HTTP 传输，供五个普通客户端独立委托。
 * - 共用取消感知网络与图片租约，任何异常都关闭连接及临时文件。
 * - 流式预览与完整可执行轮次分离，EOF 不补造协议终态。
 */
internal class NativeToolTurnClient(
    private val mHttp: OkHttpClient,
    private val mLogs: LLMRequestLogRepository,
    private val mProvider: LLMProviderConfig,
    private val mImages: MessageImageRuntime?,
    private val mCapabilities: ImageInputCapabilityResolver,
) {
    /**
     * 非流式工具响应必须完整通过协议终态校验。
     *
     * @param request 带工具定义和已完成交换的生成请求。
     * @return 通过协议终态校验的完整工具回合。
     */
    suspend fun generate(request: LLMToolGenerationRequest): LLMToolTurn {
        val capture = AppModel.debugModeEnabled
        val model = request.base.model ?: mProvider.model
        val http = prepare(request, stream = false)
        var raw: String? = null
        var failure: Throwable? = null
        try {
            // 在解析与终态校验前保留原始响应，便于调试日志定位截断或协议错误。
            raw = try {
                mHttp.await(http.request, MAX_RESPONSE_BYTES)
            } catch (_: LLMResponseTooLargeException) {
                throw LLMToolProtocolException("response_too_large")
            }
            return ToolWireRequest.codec(mProvider.protocol)
                .decode(parseProtocolObject(raw), model)
                .requireValidToolTurn()
        } catch (error: Throwable) {
            failure = error
            throw if (request.images.isNotEmpty()) mCapabilities.recordFailure(
                mProvider.copy(model = model),
                error
            ) else error
        } finally {
            try {
                // 请求中途开启调试时不补录，写入时仍由日志仓库检查当前开关。
                if (capture) {
                    mLogs.trySaveLog(
                        provider = mProvider,
                        model = model,
                        isStreaming = false,
                        requestJson = http.payloadJson,
                        responseJson = { raw ?: failure?.toErrorJson() },
                    )
                }
            } finally {
                http.temporaryFile?.delete()
            }
        }
    }

    /**
     * 分片只用于预览，整轮 Finished 在协议终态确认后唯一发送。
     *
     * @param request 带工具定义和已完成交换的生成请求。
     * @return 本轮的增量预览与最终结果事件流。
     */
    fun stream(request: LLMToolGenerationRequest): Flow<LLMToolStreamEvent> = flow {
        val model = request.base.model ?: mProvider.model
        val http = prepare(request, true)
        // 请求开始时决定是否采集，普通模式不创建日志缓冲或补录中途开启前的内容。
        val log = if (AppModel.debugModeEnabled) LLMStreamLog() else null
        try {
            val lines = mHttp.streamLines(http.request) { emit(LLMToolStreamEvent.Connected) }
            val turn = collectToolStream(
                lines,
                mProvider.protocol,
                model,
                { log?.append(it) }) { emit(it) }
            emit(LLMToolStreamEvent.Finished(turn))
        } catch (error: Throwable) {
            log?.addError(error.message)
            throw if (request.images.isNotEmpty()) mCapabilities.recordFailure(
                mProvider.copy(model = model),
                error
            ) else error
        } finally {
            try {
                // 流完成、失败或取消时均尽力写入脱敏请求日志，再释放临时图片文件。
                mLogs.trySaveLog(
                    provider = mProvider,
                    model = model,
                    isStreaming = true,
                    requestJson = http.payloadJson,
                    responseJson = { log?.toJson() },
                )
            } finally {
                http.temporaryFile?.delete()
            }
        }
    }

    /**
     * 按模型协议准备工具请求，并在发送前解析多模态内容。
     * @param request 工具轮次冻结的模型、消息和工具定义。
     * @param stream 是否请求流式结果。
     * @return 已完成协议编码及请求头配置的请求。
     */
    private suspend fun prepare(
        request: LLMToolGenerationRequest,
        stream: Boolean
    ): LLMHttpRequest {
        val provider = mProvider.copy(model = request.base.model ?: mProvider.model)
        if (request.images.isNotEmpty()) mCapabilities.requireImages(
            provider
        )
        val wire = MultimodalWireCodec(provider)
        val json = ToolWireRequest.encode(provider, request, stream, wire::registerImage)
        val prepared = wire.prepare(json, request.base, mImages)
        // 自定义请求头仍沿用模型配置，工具层不另持有 Provider 凭据。
        return prepared.toHttpRequest {
            val builder =
                Request.Builder().post(prepared.body).header("Content-Type", "application/json")
            val base = provider.normalizedBaseUrl()
            when (provider.protocol) {
                LLMProviderProtocol.OpenAICompatible -> builder.url("$base/chat/completions")
                    .header("Authorization", "Bearer ${provider.apiKey}")

                LLMProviderProtocol.OpenAIResponses -> builder.url("$base/responses")
                    .header("Authorization", "Bearer ${provider.apiKey}")

                LLMProviderProtocol.AnthropicMessages -> builder.url("$base/v1/messages")
                    .header("x-api-key", provider.apiKey).header("anthropic-version", "2023-06-01")

                LLMProviderProtocol.GeminiInteractions -> {
                    builder.url("$base/interactions")
                    if (provider.apiKey.isNotBlank()) builder.header(
                        "x-goog-api-key",
                        provider.apiKey
                    )
                }

                LLMProviderProtocol.Gemini -> builder.url(
                    "$base/v1beta/models/${provider.model}:${if (stream) "streamGenerateContent" else "generateContent"}".toHttpUrl()
                        .newBuilder().apply {
                            if (stream) addQueryParameter("alt", "sse")
                            if (provider.apiKey.isNotBlank()) addQueryParameter(
                                "key",
                                provider.apiKey
                            )
                        }.build()
                )
            }
            builder.applyProviderHeaders(provider).build()
        }
    }

}


/** 协议终态立即取消上游读取；有尾部用量帧的协议等到结束标记或 EOF。 */
internal suspend fun collectToolStream(
    lines: Flow<String>, protocol: LLMProviderProtocol, model: String,
    onLine: (String) -> Unit, onPreview: suspend (LLMToolStreamEvent) -> Unit,
): LLMToolTurn {
    val accumulator = ToolWireRequest.codec(protocol).stream()
    val decoder = SseEventDecoder()
    var bytes = 0L
    var ended = false

    // 限制整条响应，独立于可关闭的请求日志缓冲。
    suspend fun frame(event: SseEvent) {
        if (event.data == "[DONE]") {
            ended = true
            return
        }
        if (event.data.isBlank()) return
        val data = parseProtocolObject(event.data)
        val type = data.cleanString("type")
            .ifEmpty { data.cleanString("event_type").ifEmpty { event.event } }
        accumulator.accept(type, data)
        ended = accumulator.isTerminal
        accumulator.preview(type, data).forEach { onPreview(it) }
    }
    // 按行消费 SSE 流并同步写入有界调试日志，识别完整协议终态后释放网络连接。
    lines.firstOrNull { line ->
        onLine(line)
        bytes += line.toByteArray().size + 1
        if (bytes > MAX_RESPONSE_BYTES) throw LLMToolProtocolException("response_too_large")
        decoder.accept(line)?.let { frame(it) }
        ended
    }
    if (!ended) decoder.finish()?.let { frame(it) }
    return accumulator.finish(model).requireValidToolTurn()
}

private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
