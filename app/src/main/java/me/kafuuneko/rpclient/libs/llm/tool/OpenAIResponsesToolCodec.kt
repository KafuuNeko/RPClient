package me.kafuuneko.rpclient.libs.llm.tool

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.llm.adapter.OpenAIResponsesResponseCodec
import me.kafuuneko.rpclient.libs.llm.adapter.cleanString
import me.kafuuneko.rpclient.libs.llm.adapter.intOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.objectOrNull
import me.kafuuneko.rpclient.libs.llm.adapter.responsesText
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
 * 适配 Responses 的工具调用、结果回传与流式回复。
 * - 从本地历史按原顺序续接输入，保留推理项及 encrypted_content。
 * - 增量片段仅供预览，最终工具参数以完成事件为准。
 */
internal class OpenAIResponsesToolCodec : ToolProtocolCodec {
    /** 直接复用发送时的字段顺序和参数约束。 */
    override fun declarations(tools: List<AgentToolDefinition>): JsonArray =
        jsonArray(tools.map {
            functionDefinition(it).apply {
                addProperty(
                    "type",
                    "function"
                )
            }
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
                    "role" to "user",
                    "content" to exchange.instructionBefore
                )
            )
            exchange.turn.continuation.forEach { input.add(it.deepCopy()) }
            exchange.turn.calls.forEachIndexed { index, call ->
                input.add(
                    jsonObject(
                        "type" to "function_call_output",
                        "call_id" to requireNotNull(call.remoteId),
                        "output" to exchange.resultContent(
                            index = index,
                            image = image,
                            textType = "input_text"
                        )
                    )
                )
            }
        }
        if (request.tailInstruction.isNotEmpty()) input.add(
            jsonObject(
                "role" to "user",
                "content" to request.tailInstruction
            )
        )
        payload.add("tools", declarations(request.tools))
        payload.add(
            "tool_choice", when (val choice = request.choice) {
                LLMToolChoice.Auto -> JsonPrimitive("auto")
                LLMToolChoice.None -> JsonPrimitive("none")
                is LLMToolChoice.Named -> jsonObject("type" to "function", "name" to choice.name)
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
        response.checkError()
        val output = response.objects("output")
        val calls = output.filter { it.cleanString("type") == "function_call" }.map {
            if (it.cleanString("status") !in setOf("", "completed")) throw LLMToolProtocolException(
                "unfinished_call"
            )
            LLMToolCall(it.required("name"), it.callArguments("arguments"), it.required("call_id"))
        }
        // 未实现的客户端 Item 不能忽略后继续提交剧情。
        val supportedCalls =
            setOf("function_call", "web_search_call", "file_search_call", "code_interpreter_call")
        if (output.any {
                it.cleanString("type")
                    .endsWith("_call") && it.cleanString("type") !in supportedCalls
            }) throw LLMToolProtocolException("unsupported_call")
        val parts = output.flatMapIndexed { index, item ->
            if (item.cleanString("type") in setOf(
                    "message",
                    "reasoning"
                )
            ) OpenAIResponsesResponseCodec.itemContents(item, index)
            else emptyList()
        }
        if (parts.any { it.key.type == "refusal" }) throw LLMToolProtocolException("refusal")
        val text = parts.filterNot { it.isReasoning }.joinToString("") { it.text }
        val reasoning = parts.filter { it.isReasoning }.joinToString("") { it.text }
        return LLMToolTurn(
            text,
            calls,
            jsonArray(output),
            response.required("status"),
            response.cleanString("model").ifEmpty { model },
            OpenAIResponsesResponseCodec.usage(response),
            reasoning
        )
    }

    /**
     * 终态完整快照含全部原生 Item；中途增量不能自行拼造缺失签名。
     *
     * @return 仅供当前响应使用的事件聚合器。
     */
    override fun stream(): ToolStreamAccumulator = object : ToolStreamAccumulator {
        private val mCommentary = mutableSetOf<Int>()
        private var mResult: JsonObject? = null
        override val isTerminal: Boolean get() = mResult != null

        /**
         * 从响应事件中提取可展示的增量信息。
         *
         * @param type 协议声明的事件类型。
         * @param data 当前帧的结构化数据。
         * @return 本帧可展示的增量事件。
         */
        override fun preview(type: String, data: JsonObject): List<LLMToolStreamEvent> {
            // 预览只提取可展示片段，最终调用参数仍以完成事件为准。
            val item = data.objectOrNull("item")
            val index = data.intOrNull("output_index")
            if (index != null && item?.cleanString("phase") == "commentary") mCommentary.add(index)
            val calling =
                item?.cleanString("type") == "function_call" || type.startsWith("response.function_call_arguments.")
            if (index in mCommentary || data.cleanString("phase") == "commentary") return previews(
                calling = calling
            )
            val text = data.responsesText("delta")
            return previews(
                text.takeIf { type == "response.output_text.delta" || type == "response.refusal.delta" }
                    .orEmpty(),
                text.takeIf { type == "response.reasoning_summary_text.delta" || type == "response.reasoning_text.delta" }
                    .orEmpty(), calling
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
            if (type in setOf(
                    "response.failed",
                    "error"
                )
            ) throw LLMToolProtocolException("provider_error")
            if (type in setOf("response.completed", "response.incomplete")) mResult =
                data.objectOrNull("response") ?: throw LLMToolProtocolException("missing_response")
        }

        /**
         * 校验终态及未闭合块后生成可执行轮次。
         *
         * @param model 本次请求的模型标识。
         * @return 按协议终态还原的完整工具回合。
         */
        override fun finish(model: String): LLMToolTurn =
            decode(mResult ?: throw LLMToolProtocolException("stream_interrupted"), model)
    }
}
