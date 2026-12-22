package me.kafuuneko.rpclient.libs.llm

import kotlinx.coroutines.flow.Flow
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationResponse
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn

/**
 * 在所有协议共用的发送入口强制前置模型级系统指令。
 *
 * - 在发送入口注入，预算构建器使用相同的系统消息计入输入。
 * - 在 Prompt 后处理之后注入，避免单条用户消息等模式改写指令角色或顺序。
 * - 位于用量统计器外层，使流式与非流式统计都包含实际发送的系统指令。
 */
internal class LLMSystemPromptClient(
    private val mDelegate: LLMClient,
    systemPrompt: String,
) : LLMClient {
    private val mInstruction = systemPrompt.modelSystemMessage()

    /**
     * Agent 在预算之前已经注入时不重复追加系统指令。
     *
     * @param request 带工具定义和已完成交换的生成请求。
     * @return 通过协议终态校验的完整工具回合。
     */
    override suspend fun generateToolTurn(request: LLMToolGenerationRequest): LLMToolTurn =
        mDelegate.generateToolTurn(request.withToolSystemPrompt())

    /**
     * 流式工具请求使用相同的系统指令标记。
     *
     * @param request 带工具定义和已完成交换的生成请求。
     * @return 本轮的增量预览与最终结果事件流。
     */
    override fun streamToolTurn(request: LLMToolGenerationRequest): Flow<LLMToolStreamEvent> =
        mDelegate.streamToolTurn(request.withToolSystemPrompt())

    private fun LLMToolGenerationRequest.withToolSystemPrompt(): LLMToolGenerationRequest =
        if (systemPromptApplied) this else copy(
            base = base.withSystemPrompt(),
            systemPromptApplied = true
        )

    /** 使用带模型系统指令的上下文执行一次性生成。 */
    override suspend fun generate(request: LLMGenerationRequest): LLMGenerationResponse {
        return mDelegate.generate(request.withSystemPrompt())
    }

    /** 使用同样的注入规则执行流式生成。 */
    override fun streamGenerate(request: LLMGenerationRequest): Flow<LLMStreamEvent> {
        return mDelegate.streamGenerate(request.withSystemPrompt())
    }

    /** 每次发送只创建请求副本，不修改调用方上下文，确保重试和复用不会累积指令。 */
    private fun LLMGenerationRequest.withSystemPrompt(): LLMGenerationRequest {
        val instruction = mInstruction ?: return this
        return copy(messages = messages.withModelSystemMessage(instruction))
    }
}

/**
 * 在发送与预算构建中使用相同的模型级系统消息，保留用户输入的原始文本。
 * @return 模型级系统消息，未配置时为空。
 */
internal fun String?.modelSystemMessage(): LLMMessage? {
    if (isNullOrBlank()) return null
    return LLMMessage(role = LLMMessageRole.System, content = this)
}

/**
 * 将模型级指令放在已经过后处理的消息之前。
 * @param instruction 当前模型的系统消息，没有配置时为空。
 * @return 发送入口使用的消息序列。
 */
internal fun List<LLMMessage>.withModelSystemMessage(instruction: LLMMessage?): List<LLMMessage> {
    if (instruction == null) return this
    return listOf(instruction) + this
}
