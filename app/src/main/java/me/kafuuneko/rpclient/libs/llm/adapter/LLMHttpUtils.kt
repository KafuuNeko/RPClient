package me.kafuuneko.rpclient.libs.llm.adapter

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.LLMResponseException
import me.kafuuneko.rpclient.libs.llm.knownProtocolFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMReasoningKind
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMUsage
import me.kafuuneko.rpclient.libs.llm.model.mergeContentBlocks
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

internal val JsonMediaType = "application/json; charset=utf-8".toMediaType()

/** 已序列化的协议请求，用于同时发起网络调用和记录原始请求日志。 */
internal data class LLMHttpRequest(
    val request: Request,
    val payloadJson: String,
    val temporaryFile: File? = null
)

/** 非流式响应体超出调用方指定的字节上限，区别于普通传输断流以便上层正确归类。 */
internal class LLMResponseTooLargeException : IOException("Model response exceeds size limit")

/**
 * 执行普通 HTTP 请求并读取完整响应体。
 */
internal suspend fun OkHttpClient.await(
    request: Request,
    maxBytes: Int? = null,
    includeErrorBody: Boolean = true
): String {
    val call = newCall(request)
    return suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(
            responseCallback = object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!continuation.isCancelled) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    // 读取响应期间的断流或取消也必须恢复挂起调用，不能逸出 OkHttp 回调线程。
                    val result = runCatching {
                        response.use { response ->
                            // 独立向量服务的错误响应可能回显私密正文，连诊断异常也不携带原文。
                            if (!response.isSuccessful && !includeErrorBody) {
                                throw LLMHttpStatusException(response.code)
                            }
                            val body = if (maxBytes == null) response.body?.string()
                                .orEmpty() else response.body?.byteStream()?.use { input ->
                                val buffer = ByteArrayOutputStream()
                                val chunk = ByteArray(8192)
                                while (buffer.size() <= maxBytes) {
                                    val count = input.read(
                                        chunk,
                                        0,
                                        minOf(chunk.size, maxBytes + 1 - buffer.size())
                                    )
                                    if (count < 0) break
                                    buffer.write(chunk, 0, count)
                                }
                                if (buffer.size() > maxBytes) throw LLMResponseTooLargeException()
                                buffer.toString("UTF-8")
                            }.orEmpty()
                            if (!response.isSuccessful) {
                                throw LLMHttpStatusException(
                                    statusCode = response.code,
                                    responseDetail = ImageLogSanitizer.sanitize(body.ifBlank { response.message }),
                                )
                            }
                            body
                        }
                    }
                    if (!continuation.isCancelled) result.fold(
                        onSuccess = { text -> continuation.resume(text) },
                        onFailure = { error -> continuation.resumeWithException(error) },
                    )
                }
            },
        )
    }
}

/**
 * 按行读取 SSE/行流响应。调用方负责解析各模型服务的 data 内容。
 */
internal fun OkHttpClient.streamLines(
    request: Request,
    onConnected: suspend () -> Unit = {},
): Flow<String> = flow {
    coroutineScope {
        val call = newCall(request)
        // 停止生成必须取消正在等待头部或 SSE 下一行的网络调用，随后才能释放请求临时文件。
        val cancellation = launch {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        try {
            val response = withCancellableNetworkIo { call.execute() }
            try {
                val body = response.body ?: throw LLMEmptyResponseException()
                if (!response.isSuccessful) {
                    val errorBody = withCancellableNetworkIo { body.string() }
                    throw LLMHttpStatusException(
                        statusCode = response.code,
                        responseDetail = ImageLogSanitizer.sanitize(errorBody.ifBlank { response.message }),
                    )
                }
                onConnected()
                while (true) {
                    val line = withCancellableNetworkIo { body.source().readUtf8Line() } ?: break
                    emit(line)
                }
            } finally {
                // 收集方可能在主线程提前停止。只保护关闭和日志落盘，网络读取仍可随时取消。
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) { response.close() }
                }
            }
        } finally {
            cancellation.cancel()
        }
    }
}

/** 主动取消 socket 会产生 IOException，必须在 IO 子协程内还原取消，避免其作为失败影响父任务。 */
private suspend fun <T> withCancellableNetworkIo(block: () -> T): T = withContext(Dispatchers.IO) {
    try {
        block()
    } catch (error: IOException) {
        currentCoroutineContext().ensureActive()
        throw error
    }
}

/**
 * 只在值不为空时写入 JSON 字段。
 */
internal fun JSONObject.putIfNotNull(name: String, value: Any?) {
    if (value != null) put(name, value)
}

/**
 * 将字符串列表转换为 JSONArray。
 */
internal fun List<String>.toJsonArray(): JSONArray {
    return JSONArray().also { array -> forEach { text -> array.put(text) } }
}

/**
 * 拼接响应块中的 text 字段。
 *
 * Gemini 的 parts 与 Anthropic 的 content 都使用对象数组承载文本，因此在此统一读取。
 */
internal fun JSONArray.joinTextFields(type: String? = null): String {
    return joinStringFields(field = "text", type = type)
}

/** 按可选类型拼接响应对象数组中的指定字符串字段。 */
internal fun JSONArray.joinStringFields(field: String, type: String? = null): String {
    return buildString {
        for (index in 0 until length()) {
            val block = optJSONObject(index) ?: continue
            if (type == null || block.optString("type") == type) {
                append(block.optContentString(field))
            }
        }
    }
}

/** 按聊天兼容格式合并推理和正文，推理为空时保持原正文不变。 */
internal fun mergeReasoningContent(reasoningContent: String, content: String): String {
    if (reasoningContent.isBlank()) return content
    return "<think>\n$reasoningContent\n</think>\n\n$content".trim()
}

/**
 * 普通增量协议允许省略结束标记，但显式错误必须交给上层中断流程处理。
 * @param value 去掉 SSE 前缀的单帧载荷。
 * @return 正常事件，空行或非对象帧返回空。
 * @throws LLMResponseException 服务端报告错误，异常不携带原始载荷。
 */
internal fun parseContentStreamEvent(value: String): JsonObject? {
    val json = parseStreamJsonObject(value) ?: return null
    val error = json.objectOrNull("error")
    if (error != null || json.cleanString("type") == "error") {
        // Gemini 的数字 code 可能先于可识别的 status，逐个匹配且不读取 message。
        val code = listOfNotNull(
            error?.cleanString("code"), error?.cleanString("type"),
            error?.cleanString("status"), json.cleanString("code"),
        ).map { it.trim().lowercase() }.firstOrNull { knownProtocolFailure(it) != null }
        throw LLMResponseException(code ?: "stream_error")
    }
    return json
}

/** 使用纯 JVM 可测试的 Gson 解析模型服务流式 JSON 对象。 */
internal fun parseStreamJsonObject(value: String): JsonObject? {
    return runCatching { JsonParser.parseString(value).asJsonObject }.getOrNull()
}

/** 安全读取 Gson 对象中的子对象。 */
internal fun JsonObject.objectOrNull(name: String): JsonObject? {
    val element = get(name) ?: return null
    return element.takeIf { it.isJsonObject }?.asJsonObject
}

/** 安全读取 Gson 对象中的数组。 */
internal fun JsonObject.arrayOrNull(name: String): JsonArray? {
    val element = get(name) ?: return null
    return element.takeIf { it.isJsonArray }?.asJsonArray
}

/** 元数据兼容部分网关的伪空值，不用于正文、推理或工具参数。 */
internal fun JsonObject.cleanString(name: String): String {
    val element = get(name) ?: return ""
    if (!element.isJsonPrimitive) return ""
    val value = element.asString
    return if (value.equals(other = "null", ignoreCase = true)) "" else value
}

/** 正文和参数按 JSON 类型读取，分帧可能恰好截出字面量 null 或纯空白。 */
internal fun JsonObject.stringFragment(key: String): String = get(key)
    ?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()

/** 完整响应与增量使用相同的文本语义，避免把 JSON 空值转换为正文。 */
internal fun JSONObject.optContentString(name: String): String = (opt(name) as? String).orEmpty()

/** 安全读取 Gson 对象中的布尔值。 */
internal fun JsonObject.booleanOrFalse(name: String): Boolean {
    val element = get(name) ?: return false
    if (!element.isJsonPrimitive) return false
    return element.asBoolean
}

/** 安全读取可能缺失或类型异常的整数字段。 */
internal fun JsonObject.intOrNull(name: String): Int? {
    val element = get(name) ?: return null
    if (!element.isJsonPrimitive) return null
    return runCatching { element.asInt }.getOrNull()
}

/** 合并同一流不同响应块上报的用量，较新的非空字段优先。 */
internal fun LLMUsage?.mergeWith(newer: LLMUsage?): LLMUsage? {
    if (this == null) return newer
    if (newer == null) return this
    // Anthropic 在起始事件与后续增量中分别上报输入、输出，不能保留旧输出对应的总量。
    val input = newer.promptTokens ?: promptTokens
    val output = newer.completionTokens ?: completionTokens
    val total = newer.totalTokens
        ?: if (input != null && output != null) input + output else totalTokens
    return LLMUsage(
        promptTokens = input,
        completionTokens = output,
        totalTokens = total,
        cachedPromptTokens = newer.cachedPromptTokens ?: cachedPromptTokens,
        reasoningTokens = newer.reasoningTokens ?: reasoningTokens,
        cacheCreationPromptTokens = newer.cacheCreationPromptTokens ?: cacheCreationPromptTokens,
    )
}

/** 协议解析器输出的正文、推理或完成片段。 */
internal sealed class LLMProviderStreamPart {
    data class Text(
        /** 当前对象承载的正文内容。 */
        val content: String,
        /** 流式协议返回的原始数据块，仅限受控调试流程使用。 */
        val rawChunk: String
    ) : LLMProviderStreamPart()

    data class Reasoning(
        /** 当前对象承载的正文内容。 */
        val content: String,
        /** 流式协议返回的原始数据块，仅限受控调试流程使用。 */
        val rawChunk: String,
        /** 当前 Prompt 来源或推理文本的细分类型。 */
        val kind: LLMReasoningKind = LLMReasoningKind.Detailed
    ) : LLMProviderStreamPart()

    data class Finished(
        /** 流式协议返回的原始数据块，仅限受控调试流程使用。 */
        val rawChunk: String? = null,
        /** 模型服务给出的生成停止原因。 */
        val finishReason: String? = null,
        /** 当前配置或请求使用的模型名称。 */
        val model: String? = null,
        /** 模型服务上报或本地估算的 Token 用量。 */
        val usage: LLMUsage? = null,
        /** true 表示协议已到达不可再追加用量的最终结束标记。 */
        val terminal: Boolean = true
    ) : LLMProviderStreamPart()

    data class Usage(
        /** 模型服务上报或本地估算的 Token 用量。 */
        val usage: LLMUsage,
        /** 当前配置或请求使用的模型名称。 */
        val model: String? = null
    ) : LLMProviderStreamPart()
}

/**
 * 将协议推理片段映射为结构化事件或兼容的 `<think>` 正文块。
 *
 * - 故事写作只捕获独立推理事件，避免内部构思污染稿件；
 * - 聊天继续按原有标签格式保存，保持展示、Regex 与历史上下文兼容；
 * - 流在推理阶段结束时统一补齐闭合标签。
 */
internal class LLMStreamPartMapper(
    includeReasoningInContent: Boolean,
    captureReasoning: Boolean
) {
    private val mIncludeReasoningInContent = includeReasoningInContent
    private val mCaptureReasoning = captureReasoning
    private var mIsThinking = false
    private val mPendingBlankReasoning = StringBuilder()
    private var mUsage: LLMUsage? = null
    private var mFinishReason: String? = null
    private var mModel: String? = null
    private var mRawChunk: String? = null
    private var mHasFinished = false

    /** 将单个协议片段转换为一个或多个通用流事件。 */
    fun map(part: LLMProviderStreamPart): List<LLMStreamEvent> {
        return when (part) {
            is LLMProviderStreamPart.Text -> mapText(part)
            is LLMProviderStreamPart.Reasoning -> mapReasoning(part)
            is LLMProviderStreamPart.Finished -> mapFinished(part)
            is LLMProviderStreamPart.Usage -> {
                mUsage = mUsage.mergeWith(part.usage)
                mModel = part.model ?: mModel
                emptyList()
            }
        }
    }

    /** 在响应流正常关闭时补齐思考标签和统一完成事件。 */
    fun finish(): List<LLMStreamEvent> {
        if (mHasFinished) return listOfNotNull(closeReasoning())
        return finishEvents()
    }

    private fun mapText(
        part: LLMProviderStreamPart.Text,
    ): List<LLMStreamEvent> {
        if (part.content.isEmpty()) return emptyList()
        val prefix = closeReasoning()?.content.orEmpty()
        return listOf(
            element = LLMStreamEvent.Delta(
                content = prefix + part.content,
                rawChunk = part.rawChunk,
            ),
        )
    }

    private fun mapReasoning(
        part: LLMProviderStreamPart.Reasoning,
    ): List<LLMStreamEvent> {
        if (part.content.isEmpty()) return emptyList()
        // 合并模式遇到有效推理才打开思考块，避免仅有空白的响应通过非空校验。
        if (mIncludeReasoningInContent) {
            if (!mIsThinking && part.content.isBlank()) {
                mPendingBlankReasoning.append(part.content)
                return emptyList()
            }
            val content = if (mIsThinking) {
                part.content
            } else {
                // 有效推理出现后保留服务端已经发送的前导空白。
                val opening = "<think>\n$mPendingBlankReasoning${part.content}"
                mPendingBlankReasoning.clear()
                mIsThinking = true
                opening
            }
            return listOf(
                element = LLMStreamEvent.Delta(
                    content = content,
                    rawChunk = part.rawChunk,
                ),
            )
        }
        // 独立推理事件保留所有分片，包括结构化捕获所需的纯空白分片。
        if (!mCaptureReasoning) return emptyList()
        return listOf(
            element = LLMStreamEvent.ReasoningDelta(
                content = part.content,
                rawChunk = part.rawChunk,
                kind = part.kind,
            ),
        )
    }

    private fun mapFinished(part: LLMProviderStreamPart.Finished): List<LLMStreamEvent> {
        mUsage = mUsage.mergeWith(part.usage)
        mFinishReason = part.finishReason ?: mFinishReason
        mModel = part.model ?: mModel
        mRawChunk = part.rawChunk ?: mRawChunk
        if (!part.terminal || mHasFinished) return emptyList()
        return finishEvents()
    }

    private fun finishEvents(): List<LLMStreamEvent> = buildList {
        closeReasoning()?.let(::add)
        add(
            element = LLMStreamEvent.Finished(
                rawChunk = mRawChunk,
                finishReason = mFinishReason,
                model = mModel,
                usage = mUsage,
            ),
        )
        mHasFinished = true
    }

    private fun closeReasoning(): LLMStreamEvent.Delta? {
        // 正文到达或流结束时，没有有效内容的推理片段可以丢弃。
        mPendingBlankReasoning.clear()
        if (!mIsThinking) return null
        mIsThinking = false
        return LLMStreamEvent.Delta(
            content = "\n</think>\n\n",
            rawChunk = "reasoning_close",
        )
    }
}

/**
 * 转换为 OpenAI-compatible 协议角色。
 */
internal fun LLMMessage.toOpenAIRole(): String {
    return when (role) {
        LLMMessageRole.System -> "system"
        LLMMessageRole.User -> "user"
        LLMMessageRole.Assistant -> "assistant"
    }
}

/**
 * 转换为 Anthropic Messages 协议角色。
 */
internal fun LLMMessage.toAnthropicRole(): String {
    return when (role) {
        LLMMessageRole.Assistant -> "assistant"
        LLMMessageRole.System,
        LLMMessageRole.User -> "user"
    }
}

/**
 * 转换为 Gemini 协议角色。
 */
internal fun LLMMessage.toGeminiRole(): String {
    return when (role) {
        LLMMessageRole.Assistant -> "model"
        LLMMessageRole.System,
        LLMMessageRole.User -> "user"
    }
}

/**
 * 提取开头连续的 system 消息。
 *
 * 中途 system 消息仍保留在原始位置，由消息正文转换阶段降级为 user。
 */
internal fun List<LLMMessage>.leadingSystemPrompt(): String {
    return takeWhile { it.role == LLMMessageRole.System }
        .joinToString("\n\n") { it.content }
}

/**
 * 为仅支持 user/assistant 轮次的协议构建消息正文。
 *
 * 开头连续的 system 已由协议专用字段承载；其余 system 在原位置降级为 user，
 * 再合并连续同角色消息，确保 Anthropic 和 Gemini 收到合法的交替轮次。
 */
internal fun List<LLMMessage>.toAlternatingConversationMessages(
    emptyPlaceholder: String = "Let's get started.",
): List<LLMMessage> {
    val converted = dropWhile { it.role == LLMMessageRole.System }
        .map { message ->
            if (message.role == LLMMessageRole.System) {
                message.copy(role = LLMMessageRole.User)
            } else {
                message
            }
        }
    if (converted.isEmpty()) {
        return listOf(LLMMessage(LLMMessageRole.User, emptyPlaceholder))
    }
    return converted.fold(mutableListOf()) { merged, message ->
        val previous = merged.lastOrNull()
        if (previous?.role == message.role) {
            merged[merged.lastIndex] = previous.copy(
                content = listOf(previous.content, message.content)
                    .filter { text -> text.isNotBlank() }
                    .joinToString("\n\n"),
                blocks = if (previous.images.isNotEmpty() || message.images.isNotEmpty()) mergeContentBlocks(
                    previous.contentBlocks + message.contentBlocks
                ) else emptyList(),
            )
        } else {
            merged += message
        }
        merged
    }
}

/**
 * 标准化模型配置的 baseUrl，避免拼接路径时出现重复斜杠。
 */
internal fun LLMProviderConfig.normalizedBaseUrl(): String {
    val normalized = baseUrl.trim().trimEnd('/')
    // Anthropic 适配器统一追加 /v1，兼容旧预设与用户已保存的版本化地址。
    return if (protocol == LLMProviderProtocol.AnthropicMessages) {
        normalized.removeSuffix("/v1")
    } else {
        normalized
    }
}

/**
 * 解析用户自定义请求头 JSON。格式错误时返回空 Map，避免阻断主流程。
 */
internal fun LLMProviderConfig.customHeaders(): Map<String, String> {
    if (customHeadersJson.isBlank()) return emptyMap()
    return runCatching {
        val json = JSONObject(customHeadersJson)
        json.keys().asSequence().associateWith { key -> json.optString(key) }
    }.getOrDefault(emptyMap())
}

/**
 * 将模型配置的自定义请求头应用到当前请求。
 */
internal fun Request.Builder.applyProviderHeaders(provider: LLMProviderConfig): Request.Builder {
    provider.customHeaders().forEach { (key, value) -> header(key, value) }
    return this
}

/**
 * 尽力写入请求日志。
 *
 * 日志失败不得影响实际生成请求；停止生成时也尽力保留已收到的片段。
 * 调试关闭时直接返回，不生成日志正文，也不进入不可取消的 IO 收尾。
 *
 * @param responseJson 仅在需要保存时生成正文；未采集该请求时返回 null
 */
internal suspend fun LLMRequestLogRepository.trySaveLog(
    provider: LLMProviderConfig,
    model: String,
    isStreaming: Boolean,
    requestJson: String,
    responseJson: () -> String?,
) {
    if (!AppModel.debugModeEnabled) return
    // 只保护有界日志的收尾写入，不扩大网络请求或生成任务的不可取消范围。
    withContext(NonCancellable + Dispatchers.IO) {
        runCatching {
            val response = responseJson() ?: return@runCatching
            saveLog(
                provider = provider,
                model = model,
                isStreaming = isStreaming,
                requestJson = requestJson,
                responseJson = response,
            )
        }
    }
}

/**
 * 将 JSONObject 转为 JSON 请求体。
 */
internal fun JSONObject.toRequestBody() = toString().toRequestBody(JsonMediaType)

/** 将网络或解析异常转换为可持久化的最小 JSON 结构。 */
internal fun Throwable.toErrorJson(): String {
    return JSONObject()
        .put("error", message.orEmpty())
        .toString()
}
