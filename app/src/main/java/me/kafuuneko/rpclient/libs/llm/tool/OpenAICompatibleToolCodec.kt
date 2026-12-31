package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.llm.adapter.cleanString
import me.kafuuneko.rpclient.libs.llm.adapter.intOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.objectOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.parseOpenAIUsage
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
 * 适配 Chat Completions 的函数调用与流式回复。
 * - 续接时保留 reasoning_content 并按调用 ID 关联工具结果。
 * - 按调用索引合并参数片段，缺少明确停止原因时拒绝执行。
 */
internal class OpenAICompatibleToolCodec : ToolProtocolCodec {
    /** 直接复用发送时的字段顺序和参数约束。 */
    override fun declarations(tools: List<AgentToolDefinition>): JsonArray =
        jsonArray(tools.map {
            jsonObject(
                "type" to "function",
                "function" to functionDefinition(it)
            )
        })

    /**
     * 将冻结工具及已完成交换按协议原序编码，assistant 后紧随对应 tool 结果。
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
            exchange.turn.continuation.forEach { messages.add(it.deepCopy()) }
            exchange.turn.calls.zip(exchange.results).forEach { (call, result) ->
                messages.add(
                    jsonObject(
                        "role" to "tool",
                        "tool_call_id" to requireNotNull(call.remoteId),
                        "content" to result.toString()
                    )
                )
            }
            if (!exchange.resultImages.isNullOrEmpty()) {
                val parts = JsonArray()
                exchange.appendImages(parts = parts, image = image)
                messages.add(jsonObject("role" to "user", "content" to parts))
            }
        }
        appendInstruction(messages, request.tailInstruction)
        payload.add("tools", declarations(request.tools))
        payload.add(
            "tool_choice", when (val choice = request.choice) {
                LLMToolChoice.Auto -> JsonPrimitive("auto")
                LLMToolChoice.None -> JsonPrimitive("none")
                is LLMToolChoice.Named -> jsonObject(
                    "type" to "function",
                    "function" to jsonObject("name" to choice.name)
                )
            }
        )
    }

    private fun appendInstruction(messages: JsonArray, text: String) {
        // 保留已有消息内容及块顺序，追加指令不能覆盖工具结果。
        if (text.isBlank()) return
        val last = messages.lastOrNull()?.asJsonObject
        if (last?.cleanString("role") != "user") messages.add(
            jsonObject(
                "role" to "user",
                "content" to text
            )
        )
        else if (last["content"]?.isJsonArray == true) last.getAsJsonArray("content")
            .add(jsonObject("type" to "text", "text" to text))
        else last.addProperty(
            "content",
            listOf(last.stringFragment("content"), text).filter { it.isNotEmpty() }
                .joinToString("\n\n")
        )
    }

    /**
     * 完整消息作为续接快照，拒绝多候选和未知客户端工具类型。
     *
     * @param response 服务端返回的完整响应对象。
     * @param model 请求使用的模型标识。
     * @return 保留原生续接信息的工具回合。
     */
    override fun decode(response: JsonObject, model: String): LLMToolTurn {
        // 先检查协议级错误、唯一候选与拒答字段。
        response.checkError()
        val choice = response.objects("choices").singleOrNull()
            ?: throw LLMToolProtocolException("invalid_choices")
        val message =
            choice.objectOrNull("message") ?: throw LLMToolProtocolException("missing_message")
        if (message.cleanString("refusal").isNotEmpty()) throw LLMToolProtocolException("refusal")
        // 仅接受 function 类型工具调用并校验必填函数名与远程调用 ID。
        val calls = message.toolCalls().map { call ->
            if (call.required("type") != "function") throw LLMToolProtocolException("unsupported_call")
            val function =
                call.objectOrNull("function") ?: throw LLMToolProtocolException("missing_function")
            LLMToolCall(
                function.required("name"),
                function.callArguments("arguments"),
                call.required("id")
            )
        }
        return LLMToolTurn(
            message.stringFragment("content"),
            calls,
            jsonArray(listOf(message)),
            choice.required("finish_reason"),
            response.cleanString("model").ifEmpty { model },
            parseOpenAIUsage(response.toString()),
            message.toolReasoningContent(),
        )
    }

    /**
     * 分片按 index 优先、远程 ID 次之关联，缺少两者且歧义时拒绝。
     *
     * @return 仅供当前响应使用的事件聚合器。
     */
    override fun stream(): ToolStreamAccumulator = Stream(this)

    private class Stream(private val mCodec: OpenAICompatibleToolCodec) : ToolStreamAccumulator {
        private val mCalls = sortedMapOf<Int, JsonObject>()
        private val mMessage = jsonObject("role" to "assistant", "content" to "")
        private val mRoot = JsonObject()
        private var mReason = ""
        private var mTerminal = false

        /**
         * 消费一帧协议事件，未完成字段只保存在当前缓冲。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         * @return 本帧可展示的增量事件。
         */
        override fun preview(type: String, data: JsonObject): List<LLMToolStreamEvent> {
            val delta =
                data.objects("choices").firstOrNull()?.objectOrNull("delta") ?: return emptyList()
            return previews(
                delta.stringFragment("content"),
                delta.toolReasoningContent(),
                delta.toolCalls().isNotEmpty()
            )
        }

        /**
         * 将当前协议帧并入本轮累积结果。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         */
        override fun accept(type: String, data: JsonObject) {
            data.checkError()
            data.get("model")?.let { mRoot.add("model", it) }
            data.get("usage")?.takeUnless { it.isJsonNull }?.let { mRoot.add("usage", it) }
            if (mTerminal) return
            val choices = data.objects("choices")
            if (choices.size > 1) throw LLMToolProtocolException("multiple_choices")
            val choice = choices.firstOrNull() ?: return
            val delta = choice.objectOrNull("delta") ?: JsonObject()
            // 只有明确的停止原因才结束调用聚合，[DONE] 或 EOF 不能补齐半截参数。
            delta.cleanString("refusal").takeIf { it.isNotEmpty() }
                ?.let { throw LLMToolProtocolException("refusal") }
            mMessage.append("content", delta.stringFragment("content"))
            for (field in listOf("reasoning_content", "reasoning", "reasoningContent")) {
                mMessage.append(field, delta.stringFragment(field))
            }
            delta.toolCalls().forEach { mergeCall(it) }
            choice.cleanString("finish_reason").takeIf { it.isNotEmpty() }
                ?.let {
                    mReason = it
                    mTerminal = true
                }
        }

        /**
         * 将流式工具调用分片合并到对应调用，避免并行调用的参数相互混入。
         *
         * @param delta 当前帧中单个工具调用的增量。
         * @throws LLMToolProtocolException 分片归属不明、索引越界、调用 ID 冲突或参数超限时抛出。
         */
        private fun mergeCall(delta: JsonObject) {
            val id = delta.cleanString("id")
            // 优先使用显式索引，其次按调用 ID 匹配；均缺失时仅允许单调用安全回退，多调用存在歧义则拒绝。
            val index = delta.intOrNull("index")
                ?: mCalls.entries.firstOrNull { (_, call) ->
                    id.isNotEmpty() && call.cleanString("id") == id
                }?.key
                ?: when {
                    mCalls.isEmpty() -> 0
                    mCalls.size == 1 && id.isEmpty() -> mCalls.firstKey()
                    id.isNotEmpty() -> mCalls.lastKey() + 1
                    else -> throw LLMToolProtocolException("ambiguous_call_delta")
                }
            if (index !in 0..19) throw LLMToolProtocolException("invalid_call_index")
            val call = mCalls.getOrPut(index) {
                jsonObject(
                    "type" to "function",
                    "function" to jsonObject("name" to "", "arguments" to "")
                )
            }
            if (id.isNotEmpty()) {
                if (call.cleanString("id")
                        .isNotEmpty() && call.cleanString("id") != id
                ) throw LLMToolProtocolException("call_id_changed")
                call.addProperty("id", id)
            }
            val function = call.getAsJsonObject("function")
            delta.objectOrNull("function")?.let { value ->
                val name = value.cleanString("name")
                // 网关重复发完整名字和 ID 时不重复拼接，参数依旧只按增量处理。
                if (name.isNotEmpty() && function.cleanString("name") != name) function.append(
                    "name",
                    name
                )
                function.append("arguments", value.stringFragment("arguments"))
                if (function.stringFragment("arguments").length > 65_536) throw LLMToolProtocolException(
                    "arguments_too_large"
                )
            }
        }

        /**
         * 校验终态及未闭合块后生成可执行轮次。
         *
         * @param model 本次请求的模型标识。
         * @return 按协议终态还原的完整工具回合。
         */
        override fun finish(model: String): LLMToolTurn {
            if (!mTerminal) throw LLMToolProtocolException("stream_interrupted")
            if (mCalls.isNotEmpty()) mMessage.add("tool_calls", jsonArray(mCalls.values))
            mRoot.add(
                "choices",
                jsonArray(listOf(jsonObject("message" to mMessage, "finish_reason" to mReason)))
            )
            return mCodec.decode(mRoot, model)
        }
    }
}

/** 兼容网关可用 JSON null 表示没有工具调用，非空字段仍须通过数组和元素校验。 */
private fun JsonObject.toolCalls(): List<JsonObject> =
    if (get("tool_calls")?.isJsonNull == true) emptyList() else objects("tool_calls")

/** 工具通道只跳过非字符串，别名冲突时优先有效推理，独立空白帧仍保留。 */
private fun JsonObject.toolReasoningContent(): String {
    val candidates =
        listOf("reasoning_content", "reasoning", "reasoningContent").map(::stringFragment)
    return candidates.firstOrNull { it.isNotBlank() }
        ?: candidates.firstOrNull { it.isNotEmpty() }.orEmpty()
}
