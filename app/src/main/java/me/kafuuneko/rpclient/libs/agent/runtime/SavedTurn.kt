package me.kafuuneko.rpclient.libs.agent.runtime

import androidx.annotation.Keep
import me.kafuuneko.rpclient.libs.agent.connection.WebSearchPlan
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMToolTurn
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookMatch
import me.kafuuneko.rpclient.libs.regex.RegexExecutionError
import me.kafuuneko.rpclient.libs.regex.RegexExecutionHit
import me.kafuuneko.rpclient.libs.vector.VectorRecall

/** 仅记录续跑所需的动态状态。等待中的契约逐个绑定，不把完整工具目录和配置写入快照。 */
@Keep
internal data class SavedTurn(
    val regexDigest: String,
    val providerId: Long,
    val destination: String,
    val conversation: String,
    val characterId: Long,
    val personaId: Long,
    val replacingId: Long?,
    val request: LLMGenerationRequest,
    val drafts: List<PromptMessageDraft>,
    val world: String,
    val batchId: String?,
    val remaining: List<Long>,
    val streaming: Boolean,
    val schedule: GroupChatReplySchedule,
    val prefixCount: Int,
    val omissions: List<PromptOmittedItem>,
    val contracts: List<PendingContract>,
    val batches: List<AgentToolBatch>,
    val pending: LLMToolTurn?,
    val pendingStep: Long,
    val pendingInstruction: String,
    val externalCandidates: Map<String, String>?,
    val vectorRecall: VectorRecall? = null,
    val worldBookMatches: Map<Long, WorldBookMatch>? = null,
    val worldBookNames: Map<Long, String>? = null,
    /** 与请求消息同序的来源，避免从短句或重复正文反推身份。 */
    val messageSources: List<List<PromptSource>> = emptyList(),
    /** 保留基础请求的诊断，续跑时不能用已经处理过的正文再次执行脚本。 */
    val regexExecutions: List<RegexExecutionHit> = emptyList(),
    val regexErrors: List<RegexExecutionError> = emptyList(),
    val search: WebSearchPlan?,
    val memory: AgentMemoryBlock?,
    val rollbackRevisionLimit: Long?,
    val includeThinkInContext: Boolean,
    val imageLayout: Map<String, String>? = null,
)

@Keep
internal data class PendingContract(val name: String, val id: String, val digest: String)
