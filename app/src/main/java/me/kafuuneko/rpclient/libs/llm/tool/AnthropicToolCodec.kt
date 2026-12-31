package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.llm.adapter.anthropicUsage
import me.kafuuneko.rpclient.libs.llm.adapter.cleanString
import me.kafuuneko.rpclient.libs.llm.adapter.intOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.objectOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.stringFragment
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMToolCall
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 适配 Messages 的内容块与工具轮次。
 * - 保留思考签名，将工具结果放在后续 user 消息的内容数组首部。
 * - 按内容块索引拼接参数，区分客户端工具与服务端托管工具。
 */
internal class AnthropicToolCodec : ToolProtocolCodec {
    /** 直接复用发送时的字段顺序和参数约束。 */
    override fun declarations(tools: List<AgentToolDefinition>): JsonArray =
        jsonArray(tools.map {
            jsonObject(
                "name" to it.name,
                "description" to it.description,
                "input_schema" to wireSchema(it.parameters)
            )
        })

    /**
     * 将冻结工具和已完成交换按协议原序编码。
     *
     * @param payload 待补充协议字段的请求对象。
     * @param request 冻结工具目录与历史交换的请求。
     * @param image 按当前协议生成图片节点的编码函数。
     */
    override fun extend(
        payload: JsonObject,
        request: LLMToolGenerationRequest,
        image: (LLMImageReference) -> JsonObject
    ) {
        // 工具结果必须保持调用位置，不能改变已经发送的前缀。
        request.checkExchanges()
        val messages = payload.history("messages")
        request.exchanges.forEach { exchange ->
            appendInstruction(messages, exchange.instructionBefore)
            messages.add(jsonObject("role" to "assistant", "content" to exchange.turn.continuation))
            messages.add(
                jsonObject(
                    "role" to "user",
                    "content" to jsonArray(
                        exchange.turn.calls.mapIndexed { index, call ->
                            jsonObject(
                                "type" to "tool_result",
                                "tool_use_id" to requireNotNull(call.remoteId),
                                "content" to exchange.resultContent(index = index, image = image),
                                "is_error" to (exchange.results[index].cleanString("kind") in setOf(
                                    "recoverable_error",
                                    "fatal_error"
                                ))
                            )
                        })
                )
            )
        }
        appendInstruction(messages, request.tailInstruction)
        payload.add("tools", declarations(request.tools))
        payload.add(
            "tool_choice", when (val choice = request.choice) {
                LLMToolChoice.Auto -> jsonObject("type" to "auto")
                LLMToolChoice.None -> jsonObject("type" to "none")
                is LLMToolChoice.Named -> jsonObject("type" to "tool", "name" to choice.name)
            }
        )
    }

    private fun appendInstruction(messages: JsonArray, text: String) {
        // 保留已有消息内容及块顺序，追加指令不能覆盖工具结果。
        if (text.isBlank()) return
        val last = messages.lastOrNull()?.asJsonObject
        if (last?.cleanString("role") != "user") {
            messages.add(jsonObject("role" to "user", "content" to text))
            return
        }
        val content = last["content"]
        val blocks = if (content?.isJsonArray == true) content.asJsonArray else {
            JsonArray().apply {
                if (content?.isJsonPrimitive == true && content.asString.isNotBlank()) add(
                    jsonObject("type" to "text", "text" to content.asString)
                )
            }.also {
                last.add("content", it)
            }
        }
        blocks.add(jsonObject("type" to "text", "text" to text))
    }

    /**
     * 解析完整响应并保留原生续接载荷，终态由公共校验器复核。
     *
     * @param response 服务端返回的完整响应对象。
     * @param model 请求使用的模型标识。
     * @return 保留原生续接信息的工具回合。
     */
    override fun decode(response: JsonObject, model: String): LLMToolTurn {
        response.checkError()
        val blocks = response.objects("content")
        val calls = blocks.filter { it.cleanString("type") == "tool_use" }.map {
            LLMToolCall(it.required("name"), it.callArguments("input"), it.required("id"))
        }
        // 不能用可展示思考摘要代替模型要求原样回传的签名块。
        if (calls.isNotEmpty() && blocks.any {
                it.cleanString("type") == "thinking" && it.stringFragment("signature").isEmpty()
            }) throw LLMToolProtocolException("missing_signature")
        return LLMToolTurn(
            blocks.filter { it.cleanString("type") == "text" }
                .joinToString("") { it.stringFragment("text") },
            calls,
            jsonArray(blocks),
            response.required("stop_reason"),
            response.cleanString("model").ifEmpty { model },
            response.anthropicUsage(),
            blocks.filter { it.cleanString("type") == "thinking" }
                .joinToString("") { it.stringFragment("thinking") }
        )
    }

    /**
     * 为本次响应创建隔离的增量聚合器。
     *
     * @return 仅供当前响应使用的事件聚合器。
     */
    override fun stream(): ToolStreamAccumulator = Stream(this)

    private class Stream(private val mCodec: AnthropicToolCodec) : ToolStreamAccumulator {
        private val mBlocks = sortedMapOf<Int, JsonObject>()
        private val mArguments = mutableMapOf<Int, StringBuilder>()
        private val mOpen = mutableSetOf<Int>()
        private var mResponse = JsonObject()
        private var mTerminal = false
        override val isTerminal: Boolean get() = mTerminal

        /**
         * 消费一帧协议事件，未完成字段只保存在当前缓冲。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         * @return 本帧可展示的增量事件。
         */
        override fun preview(type: String, data: JsonObject): List<LLMToolStreamEvent> {
            val delta = data.objectOrNull("delta")
            return previews(
                delta?.takeIf { it.cleanString("type") == "text_delta" }?.stringFragment("text")
                    .orEmpty(),
                delta?.takeIf { it.cleanString("type") == "thinking_delta" }
                    ?.stringFragment("thinking").orEmpty(),
                data.objectOrNull("content_block")
                    ?.cleanString("type") == "tool_use" || delta?.cleanString("type") == "input_json_delta"
            )
        }

        /**
         * 将当前协议帧并入本轮累积结果。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         */
        override fun accept(type: String, data: JsonObject) {
            // 保留内容块索引及开闭顺序，未闭合的参数不能提交给执行器。
            data.checkError()
            when (type) {
                "message_start" -> mResponse = data.objectOrNull("message")?.deepCopy()
                    ?: throw LLMToolProtocolException("missing_message")

                "content_block_start" -> {
                    val index = index(data)
                    if (mBlocks.containsKey(index)) throw LLMToolProtocolException("duplicate_block")
                    val block = data.objectOrNull("content_block")?.deepCopy()
                        ?: throw LLMToolProtocolException("missing_block")
                    mBlocks[index] = block
                    mOpen.add(index)
                    if (block.cleanString("type") in setOf("tool_use", "server_tool_use")) {
                        mArguments[index] = StringBuilder()
                    }
                }

                "content_block_delta" -> delta(data)
                "content_block_stop" -> {
                    val index = index(data)
                    if (!mOpen.remove(index)) throw LLMToolProtocolException("block_not_open")
                    mArguments[index]?.takeIf { it.isNotEmpty() }?.let { buffer ->
                        // 原生续接要求对象；不完整参数另由原串送执行器，不能意外执行空参数调用。
                        val input = try {
                            parseProtocolObject(buffer.toString())
                        } catch (_: LLMToolProtocolException) {
                            JsonObject()
                        }
                        mBlocks.getValue(index).add("input", input)
                    }
                }

                "message_delta" -> {
                    data.objectOrNull("delta")?.get("stop_reason")
                        ?.let { mResponse.add("stop_reason", it) }
                    data.objectOrNull("usage")?.let { usage ->
                        val merged = mResponse.objectOrNull("usage")
                            ?: JsonObject().also { mResponse.add("usage", it) }
                        usage.entrySet().forEach { (key, value) -> merged.add(key, value) }
                    }
                }

                "message_stop" -> mTerminal = true
                "error" -> throw LLMToolProtocolException("provider_error")
            }
        }

        private fun index(data: JsonObject): Int = data.intOrNull("index")?.takeIf { it in 0..99 }
            ?: throw LLMToolProtocolException("invalid_block_index")

        private fun delta(data: JsonObject) {
            // 以流式内容块索引归并参数片段，不能跨调用复用缓冲区。
            val index = index(data)
            if (index !in mOpen) throw LLMToolProtocolException("block_not_open")
            val block = mBlocks.getValue(index)
            val delta =
                data.objectOrNull("delta") ?: throw LLMToolProtocolException("missing_delta")
            when (delta.cleanString("type")) {
                "input_json_delta" -> {
                    val buffer =
                        mArguments[index] ?: throw LLMToolProtocolException("unexpected_arguments")
                    buffer.append(delta.stringFragment("partial_json"))
                    if (buffer.length > 65_536) throw LLMToolProtocolException("arguments_too_large")
                }

                "text_delta" -> block.append("text", delta.stringFragment("text"))
                "thinking_delta" -> block.append("thinking", delta.stringFragment("thinking"))
                "signature_delta" -> block.append("signature", delta.stringFragment("signature"))
            }
        }

        /**
         * 校验终态及未闭合块后生成可执行轮次。
         *
         * @param model 本次请求的模型标识。
         * @return 按协议终态还原的完整工具回合。
         */
        override fun finish(model: String): LLMToolTurn {
            if (!mTerminal || mOpen.isNotEmpty()) throw LLMToolProtocolException("stream_interrupted")
            mResponse.add("content", jsonArray(mBlocks.values))
            val turn = mCodec.decode(mResponse, model)
            // 仅将客户端 tool_use 块的参数缓冲区与 turn.calls 对齐，避免托管 server_tool_use 导致下标错位。
            val buffers = mBlocks.entries
                .filter { (index, block) -> block.cleanString("type") == "tool_use" && index in mArguments }
                .map { (index, _) -> mArguments.getValue(index) }
            return turn.copy(calls = turn.calls.mapIndexed { index, call ->
                buffers[index].takeIf { it.isNotEmpty() }
                    ?.let { call.copy(arguments = it.toString()) } ?: call
            })
        }
    }
}
