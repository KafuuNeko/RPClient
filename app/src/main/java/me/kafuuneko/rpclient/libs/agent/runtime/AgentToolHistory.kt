package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.prompt.preset.renderReference
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.entity.ToolInvocation

/** 用户拒绝授权也会以完成态回传结果，普通问答不需要授权。 */
internal val ToolInvocation.isDeclinedConfirmation: Boolean
    get() = state == ToolInvocationState.Completed && awaitingKind != null &&
        awaitingKind != ToolUserRequestKind.Input.name && !confirmationGranted

/** 将审计元数据投影成最先可裁剪的提示块，结果正文及协议签名没有跨轮用途。 */
internal object AgentToolHistory {
    private const val MAX_TOKENS = 384

    /**
     * 只召回本轮可见的消息，重生成时不能把要替换的回复当成前情。
     *
     * @param input 本轮已冻结的历史和替换目标。
     * @return 允许回填工具历史的回复标识。
     */
    fun visibleReplyIds(input: AgentTurnInput): List<Long> =
        input.drafts.asReversed().asSequence()
            .filter { it.role == LLMMessageRole.Assistant }
            .flatMap { it.sources.asSequence() }
            .filter { it.kind == PromptSourceKind.ChatHistory }
            .mapNotNull { it.referenceId }
            .filter { it != input.replacingMessageId }
            .distinct().take(4).toList()

    /**
     * 在固定预算内保留最近的可读结果，骰点和计算只回填经过校验的数值。
     *
     * @param invocations 候选消息关联的工具调用记录。
     * @param templates 本轮冻结的提示词预设。
     * @param scope 本轮角色、人设与群聊宏。
     * @param countTokens 按当前模型估算文本成本的函数。
     * @return 预算内的历史草稿，没有可用记录时为空。
     */
    fun draft(
        invocations: List<ToolInvocation>,
        templates: PromptTemplateSnapshot,
        scope: MacroScope,
        countTokens: (String) -> Int,
    ): PromptMessageDraft? {
        if (invocations.isEmpty()) return null
        // 按最近优先取舍，实际展示仍按时间顺序排列。
        val lines = mutableListOf<String>()
        var content: String? = null
        for (invocation in invocations) {
            lines += outcome(invocation)
            val candidate = templates.renderReference(
                PromptType.AgentToolOutcomes, scope, lines.asReversed().joinToString("\n")
            )
            // 自定义模板的固定文本、宏和重复引用均占用同一份预算。
            if (candidate.isBlank() || countTokens(candidate) > MAX_TOKENS) break
            content = candidate
        }
        if (content == null) return null
        return PromptMessageDraft(
            role = LLMMessageRole.System,
            content = content,
            source = PromptSource(PromptSourceKind.Other),
            retentionPriority = Int.MIN_VALUE,
            canDrop = true,
        )
    }

    private fun outcome(invocation: ToolInvocation): String {
        if (invocation.isDeclinedConfirmation) return "- ${invocation.toolId}: Declined"
        // 摘要的自由文本可能包含骰子理由等敏感信息，仅读取工具计算出的最终数值。
        val summary = invocation.displaySummary?.takeIf { it.length < 240 }
            ?.substringAfterLast(" = ", "").orEmpty()
        val number = when (invocation.toolId) {
            "roll_dice" -> summary.toIntOrNull()?.toString()
            "calculate" -> summary.toDoubleOrNull()?.takeIf(Double::isFinite)?.let { summary }
            else -> null
        }
        val proposal = ProposalOutcome.entries.firstOrNull { it.name == invocation.proposalOutcome }
        val write =
            ToolWriteDisposition.entries.firstOrNull { it.name == invocation.writeDisposition }
        val result = number ?: proposal?.name ?: write?.name ?: "Completed"
        return "- ${invocation.toolId}: $result"
    }
}
