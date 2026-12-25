package me.kafuuneko.rpclient.libs.llm.model

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition

/** 工具选择独立于普通文本生成，收尾时强制禁用客户端及服务端工具。 */
sealed interface LLMToolChoice {
    data object Auto : LLMToolChoice
    data object None : LLMToolChoice
    data class Named(val name: String) : LLMToolChoice
}

/** 远程 ID 只用于协议关联，执行幂等键由运行层另行分配。 */
data class LLMToolCall(val name: String, val arguments: String, val remoteId: String? = null)

/** 有序原生轮次快照只写入本机检查点，不能放入聊天正文或 UI 状态。 */
data class LLMToolTurn(
    val content: String,
    val calls: List<LLMToolCall>,
    val continuation: JsonArray,
    val finishReason: String,
    val model: String,
    val usage: LLMUsage? = null,
    val reasoning: String = "",
)

/**
 * 运行预算和用量统计按同一份模型输出估算，忽略续接用的协议字段和签名。
 * @return 正文、推理与实际工具调用的名称和参数。
 */
internal fun LLMToolTurn.outputForEstimate(): String =
    content + reasoning + calls.joinToString { it.name + it.arguments }

/** 每条结果按调用出现顺序回传，避免无 ID 协议及同名多调用发生串配。 */
data class LLMToolExchange(
    val turn: LLMToolTurn,
    val results: List<JsonObject>,
    val instructionBefore: String = "",
    /** 按调用下标关联临时附件，恢复检查点时仅保留原有 JSON 元数据。 */
    @Transient val resultImages: Map<Int, List<LLMImageReference>>? = null,
) {
    val images: List<LLMImageReference> get() = resultImages.orEmpty().values.flatten()
}

/** 基础请求沿用图文消息；工具交换不引入新的持久化消息角色。 */
data class LLMToolGenerationRequest(
    val base: LLMGenerationRequest,
    val tools: List<AgentToolDefinition>,
    val exchanges: List<LLMToolExchange> = emptyList(),
    val choice: LLMToolChoice = LLMToolChoice.Auto,
    val systemPromptApplied: Boolean = false,
    val runId: String? = null,
    val tailInstruction: String = "",
) {
    val images: List<LLMImageReference> get() = base.messages.flatMap { it.images } + exchanges.flatMap { it.images }
}

/** 高频预览不承诺最终正文；只有 Finished 内的完整轮次可以交给执行器。 */
sealed interface LLMToolStreamEvent {
    data object ToolCallStarted : LLMToolStreamEvent
    data object Connected : LLMToolStreamEvent
    data class Preview(val text: String, val reasoning: Boolean = false) : LLMToolStreamEvent
    data class Finished(val turn: LLMToolTurn) : LLMToolStreamEvent
}

/** 工具轮次校验不会放松普通文本响应的非空约束。 */
class LLMToolProtocolException(val code: String) :
    IllegalStateException("Invalid tool protocol: $code")

/** 缺失实现必须明确报错，不能悄悄退化为文本调用。 */
class UnsupportedToolCalling(val models: List<String> = emptyList()) :
    IllegalStateException("Native tool calling is unavailable")

/** 长度截断仅能保留已有正文，不能用于执行工具或替换历史摘要。 */
internal val LLMToolTurn.isTruncated: Boolean
    get() = finishReason.lowercase() in setOf("length", "max_tokens", "incomplete")

/**
 * 协议层校验调用信封，参数错误由执行器反馈给模型修正。
 *
 * @return 通过协议完整性校验的模型轮次。
 */
fun LLMToolTurn.requireValidToolTurn(): LLMToolTurn {
    // 文本和调用都必须有供应商认可的终态，未完成参数不得进入执行器。
    val complete = finishReason.lowercase() in setOf(
        "stop",
        "tool_calls",
        "end_turn",
        "stop_sequence",
        "pause_turn",
        "tool_use",
        "completed",
        "requires_action"
    )
    val partialText = calls.isEmpty() && content.isNotBlank() && isTruncated
    if (!complete && !partialText) {
        throw LLMToolProtocolException("incomplete_or_rejected")
    }
    if (calls.size > 20 || (calls.isEmpty() && content.isBlank())) throw LLMToolProtocolException("empty_or_excessive_calls")
    val ids = calls.mapNotNull { it.remoteId }
    if (ids.distinct().size != ids.size) throw LLMToolProtocolException("duplicate_call_id")
    calls.forEach { call ->
        if (call.name.isBlank() || call.name.length > 256 || call.name.any(Char::isISOControl)) throw LLMToolProtocolException(
            "invalid_name"
        )
    }
    return this
}
