package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.llm.adapter.GeminiInteractionsResponseCodec
import me.kafuuneko.rpclient.libs.llm.adapter.arrayOrNull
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
 * 适配 Interactions 的无存储工具调用流程。
 * - 在本机保留有序步骤及签名，续接时回放原始内容。
 * - 按步骤编号合并参数增量并核对步骤是否完整结束。
 */
internal class GeminiInteractionsToolCodec : ToolProtocolCodec {
    /** 直接复用发送时的字段顺序和参数约束。 */
    override fun declarations(tools: List<AgentToolDefinition>): JsonArray =
        jsonArray(tools.map {
            jsonObject(
                "type" to "function",
                "name" to it.name,
                "description" to it.description,
                "parameters" to wireSchema(it.parameters)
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
        val input = payload.history("input")
        request.exchanges.forEach { exchange ->
            if (exchange.instructionBefore.isNotEmpty()) input.add(
                jsonObject(
                    "type" to "user_input",
                    "content" to jsonArray(
                        listOf(
                            jsonObject(
                                "type" to "text",
                                "text" to exchange.instructionBefore
                            )
                        )
                    )
                )
            )
            exchange.turn.continuation.forEach { input.add(it.deepCopy()) }
            exchange.turn.calls.forEachIndexed { index, call ->
                input.add(
                    jsonObject(
                        "type" to "function_result",
                        "name" to call.name,
                        "call_id" to requireNotNull(call.remoteId),
                        "result" to exchange.resultContent(
                            index = index,
                            image = image,
                            alwaysArray = true
                        )
                    )
                )
            }
        }
        if (request.tailInstruction.isNotEmpty()) input.add(
            jsonObject(
                "type" to "user_input",
                "content" to jsonArray(
                    listOf(
                        jsonObject(
                            "type" to "text",
                            "text" to request.tailInstruction
                        )
                    )
                )
            )
        )
        payload.add("tools", declarations(request.tools))
        val config = payload.objectOrNull("generation_config")
            ?: JsonObject().also { payload.add("generation_config", it) }
        config.add(
            "tool_choice", when (val choice = request.choice) {
                LLMToolChoice.Auto -> JsonPrimitive("auto")
                LLMToolChoice.None -> JsonPrimitive("none")
                is LLMToolChoice.Named -> jsonObject(
                    "allowed_tools" to jsonObject(
                        "mode" to "any",
                        "tools" to JsonArray().apply { add(choice.name) })
                )
            }
        )
    }

    /**
     * 解析完整响应并保留原生续接载荷，终态由公共校验器复核。
     *
     * @param response 服务端返回的完整响应对象。
     * @param model 请求使用的模型标识。
     * @return 保留原生续接信息的工具回合。
     */
    override fun decode(response: JsonObject, model: String): LLMToolTurn {
        // 续接保留原生块，不能从可展示文本反向重建签名或函数调用。
        response.checkError()
        val steps = response.objects("steps")
        val calls = steps.filter { it.cleanString("type") == "function_call" }.map {
            LLMToolCall(it.required("name"), it.callArguments("arguments"), it.required("id"))
        }
        val status = response.required("status")
        if ((calls.isNotEmpty() && status != "requires_action") || (calls.isEmpty() && status !in setOf(
                "completed",
                "incomplete"
            ))
        ) throw LLMToolProtocolException(
            "invalid_interaction_status"
        )
        return LLMToolTurn(
            text(steps, "model_output", "content"),
            calls,
            jsonArray(steps),
            status,
            response.cleanString("model").ifEmpty { model },
            GeminiInteractionsResponseCodec.usage(response),
            text(steps, "thought", "summary")
        )
    }

    private fun text(steps: List<JsonObject>, type: String, field: String) =
        steps.filter { it.cleanString("type") == type }
            .flatMap { it.objects(field) }.filter { it.cleanString("type") == "text" }
            .joinToString("") { it.stringFragment("text") }

    /**
     * 为本次响应创建隔离的增量聚合器。
     *
     * @return 仅供当前响应使用的事件聚合器。
     */
    override fun stream(): ToolStreamAccumulator = Stream(this)

    private class Stream(private val mCodec: GeminiInteractionsToolCodec) : ToolStreamAccumulator {
        private val mSteps = sortedMapOf<Int, JsonObject>()
        private val mOpen = mutableSetOf<Int>()
        private val mArguments = mutableMapOf<Int, StringBuilder>()
        private var mTerminal: JsonObject? = null
        override val isTerminal: Boolean get() = mTerminal != null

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
                delta?.takeIf { it.cleanString("type") == "text" }?.stringFragment("text")
                    .orEmpty(),
                delta?.takeIf { it.cleanString("type") == "thought_summary" }
                    ?.objectOrNull("content")?.stringFragment("text").orEmpty(),
                data.objectOrNull("step")
                    ?.cleanString("type") == "function_call" || delta?.cleanString("type") in setOf(
                    "arguments",
                    "function_call_arguments",
                    "arguments_delta",
                )
            )
        }

        /**
         * 将当前协议帧并入本轮累积结果。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         */
        override fun accept(type: String, data: JsonObject) {
            // 工具参数增量按步骤编号归并，终态前保留步骤的开闭状态。
            data.checkError()
            when (type) {
                "step.start" -> startStep(data)
                "step.delta" -> delta(data)
                "step.stop" -> stopStep(data)

                "interaction.completed", "interaction.requires_action", "interaction.incomplete" -> mTerminal =
                    data.objectOrNull("interaction")?.deepCopy()
                        ?: throw LLMToolProtocolException("missing_interaction")

                "interaction.status_update" -> when (data.cleanString("status")) {
                    "requires_action", "completed", "incomplete" -> mTerminal = data.deepCopy()
                    "failed", "cancelled" -> throw LLMToolProtocolException("provider_error")
                }

                "error", "interaction.failed", "interaction.cancelled" -> throw LLMToolProtocolException(
                    "provider_error"
                )
            }
        }

        private fun startStep(data: JsonObject) {
            val index = index(data)
            if (mSteps.containsKey(index)) throw LLMToolProtocolException("duplicate_step")
            val step = data.objectOrNull("step")?.deepCopy()
                ?: throw LLMToolProtocolException("missing_step")
            mSteps[index] = step
            mOpen.add(index)
            if (step.cleanString("type") == "function_call") mArguments[index] =
                StringBuilder()
        }

        private fun stopStep(data: JsonObject) {
            val index = index(data)
            if (!mOpen.remove(index)) throw LLMToolProtocolException("step_not_open")
            val stopped = data.objectOrNull("step")
            val step = mSteps.getValue(index)
            stopped?.entrySet()?.forEach { (key, value) -> step.add(key, value.deepCopy()) }
            if (stopped?.objectOrNull("arguments") != null) mArguments.remove(index)
        }

        private fun index(data: JsonObject) = data.intOrNull("index")?.takeIf { it in 0..99 }
            ?: throw LLMToolProtocolException("invalid_step_index")

        private fun delta(data: JsonObject) {
            val index = index(data)
            if (index !in mOpen) throw LLMToolProtocolException("step_not_open")
            val step = mSteps.getValue(index)
            val delta =
                data.objectOrNull("delta") ?: throw LLMToolProtocolException("missing_delta")
            // 签名属于步骤自身，不能合并到别的步骤或展示文本中。
            delta.get("signature")?.let { step.add("signature", it.deepCopy()) }
            when (delta.cleanString("type")) {
                "function_call", "function_call_arguments", "arguments_delta", "arguments" -> {
                    val buffer =
                        mArguments[index] ?: throw LLMToolProtocolException("unexpected_arguments")
                    if (delta.get("arguments")?.isJsonObject == true) {
                        step.add("arguments", delta.getAsJsonObject("arguments").deepCopy())
                        buffer.clear()
                    } else {
                        val fragment = delta.get("arguments_delta") ?: delta.get("arguments")
                        if (fragment?.isJsonPrimitive == true) buffer.append(fragment.asString)
                    }
                    if (buffer.length > 65_536) throw LLMToolProtocolException("arguments_too_large")
                    delta.cleanString("name").takeIf { it.isNotEmpty() }
                        ?.let { step.addProperty("name", it) }
                    delta.cleanString("id").takeIf { it.isNotEmpty() }
                        ?.let { step.addProperty("id", it) }
                }

                "text" -> appendText(step, "content", delta.stringFragment("text"))
                "thought_summary" -> delta.objectOrNull("content")
                    ?.let { appendText(step, "summary", it.stringFragment("text")) }

                "thought" -> delta.get("signature")?.let { step.add("signature", it.deepCopy()) }
            }
        }

        private fun appendText(step: JsonObject, field: String, text: String) {
            val content = step.arrayOrNull(field) ?: JsonArray().also { step.add(field, it) }
            content.add(jsonObject("type" to "text", "text" to text))
        }

        /**
         * 校验终态及未闭合块后生成可执行轮次。
         *
         * @param model 本次请求的模型标识。
         * @return 按协议终态还原的完整工具回合。
         */
        override fun finish(model: String): LLMToolTurn {
            val response = mTerminal ?: throw LLMToolProtocolException("stream_interrupted")
            if (mOpen.isNotEmpty()) throw LLMToolProtocolException("unfinished_step")
            // 没有完整终帧时使用本轮有序步骤；完整终帧的原生对象始终优先。
            val nativeSteps = response.has("steps")
            if (!nativeSteps) response.add("steps", jsonArray(mSteps.values))
            val byId = mSteps.entries.associateBy { it.value.cleanString("id") }
            val rawById = mutableMapOf<String, String>()
            response.objects("steps").forEachIndexed { position, step ->
                val hasNativeArgs = step.get("arguments")?.let { !it.isJsonNull } == true
                if (step.cleanString("type") != "function_call" || (nativeSteps && hasNativeArgs)) return@forEachIndexed
                val id = step.required("id")
                // 完整终帧可重排调用，只有增量从未提供 ID 时才按同一位置匹配。
                val index = byId[id]?.key ?: position
                val source = mSteps[index] ?: return@forEachIndexed
                val sourceId = source.cleanString("id")
                if (source.cleanString("type") != "function_call" || source.cleanString("name") != step.required(
                        "name"
                    ) ||
                    (sourceId.isNotEmpty() && sourceId != id)
                ) return@forEachIndexed
                val raw = mArguments[index]?.toString().orEmpty()
                if (raw.isEmpty()) {
                    source.get("arguments")?.let { step.add("arguments", it.deepCopy()) }
                } else {
                    // 续接保存合法对象，独立保留原串让统一参数解析器处理坏 JSON。
                    rawById[id] = raw
                    step.add(
                        "arguments", try {
                            parseProtocolObject(raw)
                        } catch (_: LLMToolProtocolException) {
                            JsonObject()
                        }
                    )
                }
            }
            val turn = mCodec.decode(response, model)
            return turn.copy(calls = turn.calls.map { call ->
                rawById[call.remoteId]?.let { call.copy(arguments = it) } ?: call
            })
        }
    }
}
