package me.kafuuneko.rpclient.libs.agent.runtime

import androidx.annotation.Keep
import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolExchange
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookMatch
import me.kafuuneko.rpclient.libs.regex.RegexExecutionError
import me.kafuuneko.rpclient.libs.regex.RegexExecutionHit
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.vector.VectorRecall

/** 页面交给领域运行层的只读输入，页面生命周期不参与后续持久化。 */
data class AgentTurnInput(
    val conversation: ConversationRef,
    val characterId: Long,
    val personaId: Long,
    val provider: LLMProvider,
    val request: LLMGenerationRequest,
    val drafts: List<PromptMessageDraft>,
    val templates: PromptTemplateSnapshot,
    val scripts: List<ScopedRegexScript>,
    val macros: Map<String, String>,
    val worldInfoStateJson: String,
    val replacingMessageId: Long? = null,
    val speakerName: String = "",
    val otherSpeakerNames: List<String> = emptyList(),
    val trimOtherSpeakers: Boolean = true,
    val batchId: String? = null,
    val remainingSpeakers: List<Long> = emptyList(),
    val streaming: Boolean = true,
    val groupSchedule: GroupChatReplySchedule = GroupChatReplySchedule(),
    val omittedItems: List<PromptOmittedItem> = emptyList(),
    val vectorRecall: VectorRecall = VectorRecall(),
    val worldBookMatches: Map<Long, WorldBookMatch> = emptyMap(),
    val worldBookNames: Map<Long, String> = emptyMap(),
    /** 与请求消息同序的来源，避免从短句或重复正文反推身份。 */
    val messageSources: List<List<PromptSource>> = emptyList(),
    /** 保留基础请求的诊断，续跑时不能用已经处理过的正文再次执行脚本。 */
    val regexExecutions: List<RegexExecutionHit> = emptyList(),
    val regexErrors: List<RegexExecutionError> = emptyList(),
    /** 等待恢复和断流重试仍须沿用续写规则，覆盖片段时也不能按重生成处理。 */
    val isContinuation: Boolean = false,
) {
    /** 让能力探测、预算计量和协议发送使用同一个请求模型，并将其写入待恢复请求。 */
    internal fun withEffectiveModel(): AgentTurnInput {
        val model = request.model ?: provider.model
        return copy(provider = provider.copy(model = model), request = request.copy(model = model))
    }
}

/** 运行冻结快照不保存 Provider 密钥，恢复时以配置指纹复核模型身份。 */
data class AgentTurnPlan(
    val input: AgentTurnInput,
    val toolDigests: Map<String, String>,
    val finalizeInstruction: String,
    val errorInstruction: String,
    val compactionInstruction: String,
    val prefixMessageCount: Int = 0,
    val omittedItems: List<PromptOmittedItem> = input.omittedItems,
    val toolNames: Map<String, String> = emptyMap(),
    val externalCandidates: Map<String, String>? = null,
    val search: WebSearchPlan? = null,
    /** 只用于本次声明，恢复时按最新权限重算。 */
    val builtinIndex: String = "",
    val memory: AgentMemoryBlock? = null,
    /** 重生成开始时的修订主键上限，预注入关闭时工具也可能先读后写。 */
    val rollbackRevisionLimit: Long? = null,
    /** 仅恢复群聊提问时使用，和角色宏从同一份成员与人设快照构造。 */
    val publicAnswerMacros: Map<String, String>? = null,
)

/** 冻结已授权、已转义的记忆项和外层模板，缩减时仅移除低排名项。 */
@Keep
data class AgentMemoryBlock(val frame: String, val slot: String, val items: List<String>) {
    val content: String get() = frame.replace(slot, items.joinToString("\n"))
}

/** 执行性质与原生交换一起冻结，工具目录变化后仍可安全判断哪些结果能回收。 */
@Keep
data class AgentToolBatch(
    val exchange: LLMToolExchange,
    val effects: List<ToolEffect?>,
)

/** 每轮模型和工具完成后发布一次检查点，流式 Token 不写 Room。 */
data class AgentRuntimeCheckpoint(
    val plan: AgentTurnPlan,
    val batches: List<AgentToolBatch> = emptyList(),
    val pending: LLMToolTurn? = null,
    val pendingStepId: Long = 0,
    val pendingInstruction: String = "",
) {
    val exchanges: List<LLMToolExchange> get() = batches.map { it.exchange }
}

/** 挂起属于正常运行结果，外层群聊必须暂停剩余队列。 */
class AgentWaitingForUser : IllegalStateException("Agent is waiting for user input")

/** 回答编辑器与公开回答的 Source 处理共用长度限制。 */
internal const val MAX_AGENT_ANSWER_LENGTH = 4000

/** 正则处理后的公开回答无法提交，允许玩家在原等待卡中重新编辑。 */
internal class InvalidPublicAnswer : IllegalArgumentException("Invalid public answer after regex")

/** 稳定运行失败分类由页面映射为本地化提示，不展示内部错误原文。 */
class AgentRuntimeException(val code: String) : IllegalStateException("Agent runtime: $code")

/** 正文阶段断流且已挽救片段时，重试应覆盖原消息，仍按真实异常分类。 */
internal class AgentPartialFailure(
    val messageId: Long,
    val input: AgentTurnInput,
    val failure: Exception,
) : IllegalStateException("Agent reply interrupted after saving partial text", failure)
