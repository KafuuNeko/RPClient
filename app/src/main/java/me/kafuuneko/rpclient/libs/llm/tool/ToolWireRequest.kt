package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.llm.adapter.GeminiInteractionsRequestCodec
import me.kafuuneko.rpclient.libs.llm.adapter.ImageContentCodec
import me.kafuuneko.rpclient.libs.llm.adapter.OpenAIResponsesRequestCodec
import me.kafuuneko.rpclient.libs.llm.adapter.applyLegacyGeminiImageOptions
import me.kafuuneko.rpclient.libs.llm.adapter.cleanString
import me.kafuuneko.rpclient.libs.llm.adapter.leadingSystemPrompt
import me.kafuuneko.rpclient.libs.llm.adapter.mergeRequestBodyExtensionsJson
import me.kafuuneko.rpclient.libs.llm.adapter.openAICompatibleTokenLimitField
import me.kafuuneko.rpclient.libs.llm.adapter.protectedRequestBodyPaths
import me.kafuuneko.rpclient.libs.llm.adapter.toAlternatingConversationMessages
import me.kafuuneko.rpclient.libs.llm.adapter.toAnthropicRole
import me.kafuuneko.rpclient.libs.llm.adapter.toGeminiRole
import me.kafuuneko.rpclient.libs.llm.adapter.toOpenAIRole
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.ResolvedLLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.resolveFor
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/** Agent 请求投影与真实发送共用编码器，预算包含工具、系统指令及原生续接。 */
internal object ToolWireRequest {
    /**
     * 仅计量客户端声明，排除本机契约指纹、托管工具和请求正文。
     * @param protocol 模型使用的请求协议。
     * @param tools 本轮工具声明，包含动态补充的发现器说明。
     * @return 用于本地分词的工具字段，未声明工具时返回空字符串。
     */
    fun declarationText(protocol: LLMProviderProtocol, tools: List<AgentToolDefinition>): String =
        if (tools.isEmpty()) "" else jsonObject("tools" to codec(protocol).declarations(tools)).toString()

    /**
     * 补丁中存在待验证的托管工具时，模型可能在本轮调用工具。
     *
     * @param provider 包含请求扩展的模型配置。
     * @return 本次请求是否可能使用服务端托管工具。
     */
    fun hasHostedTools(provider: LLMProviderConfig): Boolean {
        val tools = parseProtocolObject(provider.requestBodyPatchJson.ifBlank { "{}" }).get("tools")
        return tools != null && (!tools.isJsonArray || !tools.asJsonArray.isEmpty)
    }

    /**
     * 返回托管工具占用的名称，为客户端生成的统一搜索入口避让。
     *
     * @param provider 包含请求扩展的模型配置。
     * @return 客户端注册工具时需要避让的名称。
     */
    fun hostedToolNames(provider: LLMProviderConfig): Set<String> {
        if (provider.requestBodyPatchJson.isBlank()) return emptySet()
        val tools = parseProtocolObject(provider.requestBodyPatchJson).get("tools")
        if (tools == null || !tools.isJsonArray) return emptySet()
        return tools.asJsonArray.mapNotNullTo(hashSetOf()) { value ->
            if (value.isJsonObject) hostedName(value.asJsonObject) else null
        }
    }

    private fun hostedName(tool: JsonObject): String =
        tool.cleanString("name").ifEmpty { tool.cleanString("type") }

    /**
     * 按协议选择无状态工具编解码器。
     *
     * @param protocol 当前供应商的请求协议。
     * @return 对应协议的工具编解码器。
     */
    fun codec(protocol: LLMProviderProtocol): ToolProtocolCodec = when (protocol) {
        LLMProviderProtocol.OpenAICompatible -> OpenAICompatibleToolCodec()
        LLMProviderProtocol.OpenAIResponses -> OpenAIResponsesToolCodec()
        LLMProviderProtocol.AnthropicMessages -> AnthropicToolCodec()
        LLMProviderProtocol.Gemini -> GeminiToolCodec()
        LLMProviderProtocol.GeminiInteractions -> GeminiInteractionsToolCodec()
    }

    /**
     * 先合并受保护的扩展，再合入已校验的服务端工具；授权字段不能被补丁覆盖。
     *
     * @param provider 本轮使用的模型服务配置。
     * @param request 本轮需要发送的工具请求。
     * @param stream 是否使用流式响应协议。
     * @param image 将图片引用转换为请求所需内容的回调。
     * @return 可发送给目标模型服务的请求 JSON。
     */
    fun encode(
        provider: LLMProviderConfig,
        request: LLMToolGenerationRequest,
        stream: Boolean,
        image: (LLMImageReference) -> String
    ): String {
        // 先应用服务端配置，再合并本轮允许的工具声明和协议字段。
        val effective = provider.copy(model = request.base.model ?: provider.model)
        val patch = parseProtocolObject(provider.requestBodyPatchJson.ifBlank { "{}" })
        val hosted = patch.remove("tools")?.takeUnless { request.choice == LLMToolChoice.None }
        val protected = protectedRequestBodyPaths(provider.protocol) + setOf(
            "tools",
            "tool_choice",
            "toolChoice",
            "toolConfig",
            "tool_config",
            "functions",
            "function_call",
            "generation_config.tool_choice",
            "generationConfig.toolChoice",
            "stream_function_call_arguments",
            "streamFunctionCallArguments"
        )
        // 收尾仅保留协议续接必需的占位声明，不让客户端目录继续占用窗口。
        val projected =
            if (request.choice == LLMToolChoice.None) request.copy(tools = emptyList()) else request
        val payload = base(effective, projected, stream, image)
        val imageCodec = ImageContentCodec(effective)
        codec(provider.protocol).extend(payload = payload, request = projected) { reference ->
            imageCodec.encode(image = reference, marker = image(reference))
        }
        val merged = parseObject(
            mergeRequestBodyExtensionsJson(
                payload.toString(),
                patch.toString(),
                protected,
                request.base.routingSessionId,
                provider.protocol
            )
        )
        addHostedTools(merged, provider.protocol, projected, hosted)
        removeUnusedTools(merged, provider.protocol, projected)
        when (provider.protocol) {
            LLMProviderProtocol.OpenAIResponses -> OpenAIResponsesRequestCodec.applyReasoningOptions(
                merged, effective.model, toolTurn = true,
            )

            LLMProviderProtocol.Gemini -> if (request.images.isNotEmpty()) {
                merged.applyLegacyGeminiImageOptions(effective)
            }

            else -> Unit
        }
        return merged.toString()
    }

    /**
     * 按发送协议估算输入。签名与密文只计包装，绝不修改检查点或待发的原生块。
     * @param provider 本轮服务配置。
     * @param request 已选定目录和交换的请求。
     * @param stream 实际流式设置。
     * @return 以资源标识代替图片数据的计量文本。
     */
    fun forTokenCount(
        provider: LLMProviderConfig,
        request: LLMToolGenerationRequest,
        stream: Boolean
    ): String {
        val opaqueKey = when (provider.protocol) {
            LLMProviderProtocol.OpenAICompatible -> null
            LLMProviderProtocol.OpenAIResponses -> "encrypted_content"
            LLMProviderProtocol.Gemini -> "thoughtSignature"
            LLMProviderProtocol.AnthropicMessages, LLMProviderProtocol.GeminiInteractions -> "signature"
        }
        // 只处理协议块的顶层字段，同名工具参数和结果正文仍按原文计量。
        val measured =
            if (opaqueKey == null || request.exchanges.isEmpty()) request else request.copy(
                exchanges = request.exchanges.map { exchange ->
                    val blocks = jsonArray(exchange.turn.continuation.map { block ->
                        if (block.isJsonObject && block.asJsonObject.has(opaqueKey)) {
                            block.asJsonObject.deepCopy().apply { addProperty(opaqueKey, "") }
                        } else block
                    })
                    exchange.copy(turn = exchange.turn.copy(continuation = blocks))
                }
            )
        return encode(provider, measured, stream) { it.uuid }
    }

    /** 补丁只允许显式托管的服务端工具，不得借此注册客户端函数。 */
    private fun addHostedTools(
        payload: JsonObject, protocol: LLMProviderProtocol, request: LLMToolGenerationRequest,
        hosted: JsonElement?,
    ) {
        if (hosted == null) return
        if (!hosted.isJsonArray) throw LLMToolProtocolException("invalid_hosted_tools")
        val allowed = when (protocol) {
            LLMProviderProtocol.OpenAIResponses -> setOf(
                "web_search",
                "web_search_preview",
                "file_search",
                "code_interpreter"
            )

            LLMProviderProtocol.AnthropicMessages -> setOf(
                "web_search_20250305",
                "web_search_20260209",
                "web_fetch_20250910",
                "web_fetch_20260209"
            )

            LLMProviderProtocol.GeminiInteractions -> setOf(
                "google_search",
                "url_context",
                "code_execution"
            )

            else -> emptySet()
        }
        // 函数名贯穿两类工具，不能让重名项遮蔽客户端契约。
        val names = request.tools.map { it.name }.toMutableSet()
        hosted.asJsonArray.forEach { value ->
            if (!value.isJsonObject || value.asJsonObject.cleanString("type") !in allowed) {
                throw LLMToolProtocolException("unsupported_hosted_tool")
            }
            val name = hostedName(value.asJsonObject)
            if (!names.add(name)) throw LLMToolProtocolException("duplicate_tool_name")
            payload.getAsJsonArray("tools").add(value.deepCopy())
        }
    }

    private fun removeUnusedTools(
        payload: JsonObject,
        protocol: LLMProviderProtocol,
        request: LLMToolGenerationRequest
    ) {
        if (request.tools.isNotEmpty()) return
        val tools = payload.getAsJsonArray("tools")
        val historyNames = if (protocol == LLMProviderProtocol.AnthropicMessages && tools.isEmpty)
            request.exchanges.flatMap { exchange -> exchange.turn.calls.map { it.name } }
                .distinct() else emptyList()
        if (historyNames.isNotEmpty()) {
            // Anthropic 的原生 tool_use 历史需要声明，none 禁止为这些占位契约创建新调用。
            historyNames.forEach { name ->
                tools.add(
                    jsonObject(
                        "name" to name,
                        "input_schema" to jsonObject("type" to "object")
                    )
                )
            }
            payload.add("tool_choice", jsonObject("type" to "none"))
        } else if (tools.isEmpty) {
            payload.remove("tools")
            payload.remove("tool_choice")
            payload.remove("toolConfig")
            payload.getAsJsonObject("generation_config")?.remove("tool_choice")
        }
    }

    private fun base(
        provider: LLMProviderConfig,
        request: LLMToolGenerationRequest,
        stream: Boolean,
        image: (LLMImageReference) -> String
    ): JsonObject {
        // 按协议选择原生消息结构，工具轮不能复用其他协议的字段名称。
        val base = request.base
        val options = base.options.resolveFor(provider)
        return when (provider.protocol) {
            LLMProviderProtocol.OpenAIResponses -> parseObject(
                OpenAIResponsesRequestCodec.encode(
                    provider, base, provider.model, stream, applyOptions = false, imageUrl = image,
                )
            )

            LLMProviderProtocol.GeminiInteractions -> parseObject(
                GeminiInteractionsRequestCodec.encode(
                    provider, base, stream, applyOptions = false, registerImage = image,
                )
            )

            LLMProviderProtocol.Gemini -> geminiBase(provider, request, options, image)
            else -> chatBase(provider, request, options, stream, image)
        }
    }

    /** Completions 和 Messages 共用采样字段，系统及停止词按协议编码。 */
    private fun chatBase(
        provider: LLMProviderConfig,
        request: LLMToolGenerationRequest,
        options: ResolvedLLMGenerationOptions,
        stream: Boolean,
        image: (LLMImageReference) -> String,
    ): JsonObject = jsonObject("model" to provider.model, "stream" to stream).apply {
        // 已最终化的草稿保持原顺序；Anthropic 单独提升前置系统提示。
        val anthropic = provider.protocol == LLMProviderProtocol.AnthropicMessages
        val messages = if (anthropic) conversationMessages(request) else request.base.messages
        if (anthropic) request.base.messages.leadingSystemPrompt().takeIf(String::isNotBlank)
            ?.let { addProperty("system", it) }
        add("messages", jsonArray(messages.map { message ->
            val role = if (anthropic) message.toAnthropicRole() else message.toOpenAIRole()
            jsonObject("role" to role, "content" to content(message, provider, image))
        }))
        val limitField =
            if (anthropic) "max_tokens" else openAICompatibleTokenLimitField(provider.providerType)
        addProperty(limitField, options.maxTokens)
        if (!anthropic && stream && provider.useServerReportedUsage) add(
            "stream_options",
            jsonObject("include_usage" to true)
        )
        options.temperature?.let { addProperty("temperature", it) }
        options.topP?.let { addProperty("top_p", it) }
        if (options.stop.isNotEmpty()) add(
            if (anthropic) "stop_sequences" else "stop",
            JsonArray().apply { options.stop.forEach(::add) })
    }

    private fun geminiBase(
        provider: LLMProviderConfig,
        request: LLMToolGenerationRequest,
        options: ResolvedLLMGenerationOptions,
        image: (LLMImageReference) -> String,
    ): JsonObject = JsonObject().apply {
        // Gemini 通过 endpoint 指定模型，内容和采样参数各自进入协议对象。
        request.base.messages.leadingSystemPrompt().takeIf(String::isNotBlank)?.let { system ->
            add(
                "systemInstruction",
                jsonObject("parts" to jsonArray(listOf(jsonObject("text" to system))))
            )
        }
        add("contents", jsonArray(conversationMessages(request).map {
            jsonObject("role" to it.toGeminiRole(), "parts" to content(it, provider, image))
        }))
        add("generationConfig", jsonObject("maxOutputTokens" to options.maxTokens).apply {
            options.temperature?.let { addProperty("temperature", it) }
            options.topP?.let { addProperty("topP", it) }
            if (request.base.captureReasoning) add(
                "thinkingConfig",
                jsonObject("includeThoughts" to true)
            )
            if (options.stop.isNotEmpty()) add(
                "stopSequences",
                JsonArray().apply { options.stop.forEach(::add) })
        })
    }

    private fun conversationMessages(request: LLMToolGenerationRequest): List<LLMMessage> =
        if (request.base.isPromptFinalized) request.base.messages.dropWhile { it.role == LLMMessageRole.System }
        else request.base.messages.toAlternatingConversationMessages()

    private fun content(
        message: LLMMessage,
        provider: LLMProviderConfig,
        image: (LLMImageReference) -> String
    ): JsonElement {
        // 多模态内容按原始块顺序编码，图片与调用结果不能相互替换。
        if (message.images.isEmpty() && provider.protocol != LLMProviderProtocol.Gemini) return JsonPrimitive(
            message.content
        )
        val codec = ImageContentCodec(provider)
        return jsonArray(message.contentBlocks.filterNot { it is LLMContentBlock.Text && it.text.isBlank() }
            .map { block ->
                when (block) {
                    is LLMContentBlock.Text -> if (provider.protocol == LLMProviderProtocol.Gemini) jsonObject(
                        "text" to block.text
                    ) else jsonObject("type" to "text", "text" to block.text)

                    is LLMContentBlock.Image -> codec.encode(
                        block.reference,
                        image(block.reference)
                    )
                }
            })
    }
}
