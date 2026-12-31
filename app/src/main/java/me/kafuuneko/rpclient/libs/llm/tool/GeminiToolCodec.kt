package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.llm.adapter.booleanOrFalse
import me.kafuuneko.rpclient.libs.llm.adapter.cleanString
import me.kafuuneko.rpclient.libs.llm.adapter.geminiUsage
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
 * 适配 GenerateContent 的函数调用与多段回复。
 * - 保留原始 Part 顺序及 thoughtSignature，避免续接时丢失签名。
 * - 按到达顺序合并流式内容，无调用 ID 时按出现顺序回传结果。
 */
internal class GeminiToolCodec : ToolProtocolCodec {
    /** 直接复用发送时的字段顺序和参数约束。 */
    override fun declarations(tools: List<AgentToolDefinition>): JsonArray =
        if (tools.isEmpty()) JsonArray() else jsonArray(
            listOf(
                jsonObject(
                    "functionDeclarations" to jsonArray(
                        tools.map {
                            jsonObject(
                                "name" to it.name,
                                "description" to it.description,
                                "parametersJsonSchema" to wireSchema(it.parameters)
                            )
                        })
                )
            )
        )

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
        val contents = payload.history("contents")
        request.exchanges.forEach { exchange ->
            appendUserText(contents, exchange.instructionBefore)
            contents.add(jsonObject("role" to "model", "parts" to exchange.turn.continuation))
            contents.add(
                jsonObject(
                    "role" to "user",
                    "parts" to jsonArray(
                        exchange.turn.calls.zip(exchange.results).map { (call, result) ->
                            jsonObject(
                                "functionResponse" to jsonObject(
                                    "name" to call.name,
                                    "id" to call.remoteId,
                                    "response" to result
                                )
                            )
                        }).apply {
                        exchange.appendImages(parts = this, image = image, gemini = true)
                    }
                )
            )
        }
        appendUserText(contents, request.tailInstruction)
        payload.add("tools", declarations(request.tools))
        val config = when (val choice = request.choice) {
            LLMToolChoice.Auto -> jsonObject("mode" to "AUTO")
            LLMToolChoice.None -> jsonObject("mode" to "NONE")
            is LLMToolChoice.Named -> jsonObject(
                "mode" to "ANY",
                "allowedFunctionNames" to JsonArray().apply { add(choice.name) })
        }
        payload.add("toolConfig", jsonObject("functionCallingConfig" to config))
    }

    /** 同一用户轮内追加引导，保留工具响应块在前的顺序。 */
    private fun appendUserText(contents: JsonArray, text: String) {
        if (text.isEmpty()) return
        val part = jsonObject("text" to text)
        val last = contents.lastOrNull()?.asJsonObject
        if (last?.cleanString("role") == "user") last.getAsJsonArray("parts").add(part)
        else contents.add(jsonObject("role" to "user", "parts" to jsonArray(listOf(part))))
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
        val candidate = response.objects("candidates").singleOrNull()
            ?: throw LLMToolProtocolException("invalid_candidates")
        val content =
            candidate.objectOrNull("content") ?: throw LLMToolProtocolException("missing_content")
        val parts = content.objects("parts")
        val calls = parts.mapNotNull { part ->
            part.objectOrNull("functionCall")?.let {
                val hasPartialArgs =
                    it.get("partialArgs")?.let { value -> !value.isJsonNull } == true
                if (hasPartialArgs || it.booleanOrFalse("willContinue")) {
                    throw LLMToolProtocolException("unfinished_call")
                }
                LLMToolCall(
                    it.required("name"),
                    it.callArguments("args"),
                    it.cleanString("id").ifEmpty { null })
            }
        }
        val reason = candidate.required("finishReason")
        return LLMToolTurn(
            parts.filter { !it.booleanOrFalse("thought") }
                .joinToString("") { it.stringFragment("text") },
            calls,
            jsonArray(parts),
            if (reason == "STOP") "stop" else reason,
            response.cleanString("modelVersion").ifEmpty { model },
            response.geminiUsage(),
            parts.filter { it.booleanOrFalse("thought") }
                .joinToString("") { it.stringFragment("text") }
        )
    }

    /**
     * 未启用参数增量模式，每个完整函数 Part 独立保留，文本可分片。
     *
     * @return 仅供当前响应使用的事件聚合器。
     */
    override fun stream(): ToolStreamAccumulator = object : ToolStreamAccumulator {
        // GenerateContent 的各分片共同构成一个候选内容，按到达顺序保留全部 Part。
        private val mParts = mutableListOf<JsonObject>()
        private val mRoot = JsonObject()
        private var mReason = ""

        /**
         * 消费一帧协议事件，未完成字段只保存在当前缓冲。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         * @return 本帧可展示的增量事件。
         */
        override fun preview(type: String, data: JsonObject): List<LLMToolStreamEvent> {
            val parts =
                data.objects("candidates").firstOrNull()?.objectOrNull("content")?.objects("parts")
                    .orEmpty()
            val (thoughts, visible) = parts.partition { it.booleanOrFalse("thought") }
            return previews(
                visible.joinToString("") { it.stringFragment("text") },
                thoughts.joinToString("") { it.stringFragment("text") },
                parts.any { it.has("functionCall") })
        }

        /**
         * 将当前协议帧并入本轮累积结果。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         */
        override fun accept(type: String, data: JsonObject) {
            data.checkError()
            data.get("usageMetadata")?.let { mRoot.add("usageMetadata", it) }
            data.get("modelVersion")?.let { mRoot.add("modelVersion", it) }
            val candidates = data.objects("candidates")
            if (candidates.size > 1) throw LLMToolProtocolException("multiple_candidates")
            val candidate = candidates.firstOrNull() ?: return
            val incoming = candidate.objectOrNull("content")?.objects("parts").orEmpty()
            val finish = candidate.cleanString("finishReason")
            if (mReason.isNotEmpty() && (incoming.isNotEmpty() || finish.isNotEmpty() && finish != mReason)) {
                throw LLMToolProtocolException("delta_after_finish")
            }
            incoming.forEach { mParts.add(it.deepCopy()) }
            if (finish.isNotEmpty()) mReason = finish
        }

        /**
         * 校验终态及未闭合块后生成可执行轮次。
         *
         * @param model 当前响应对应的模型标识。
         * @return 经过完整性检查的模型工具轮次。
         */
        override fun finish(model: String): LLMToolTurn {
            // 模型原始内容块需随工具结果回放，避免丢失协议要求的上下文。
            if (mReason.isEmpty()) throw LLMToolProtocolException("stream_interrupted")
            mRoot.add(
                "candidates",
                jsonArray(
                    listOf(
                        jsonObject(
                            "content" to jsonObject(
                                "role" to "model",
                                "parts" to jsonArray(mParts)
                            ), "finishReason" to mReason
                        )
                    )
                )
            )
            return decode(mRoot, model)
        }
    }
}
