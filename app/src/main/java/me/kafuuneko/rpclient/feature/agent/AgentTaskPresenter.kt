package me.kafuuneko.rpclient.feature.agent

import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentPromotionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentQuestionItem
import me.kafuuneko.rpclient.feature.agent.model.AgentQuestionKind
import me.kafuuneko.rpclient.feature.agent.model.AgentStepItem
import me.kafuuneko.rpclient.feature.agent.model.AgentStepKind
import me.kafuuneko.rpclient.feature.agent.model.AgentStepStatus
import me.kafuuneko.rpclient.feature.agent.model.AgentTaskItem
import me.kafuuneko.rpclient.feature.agent.model.AgentToolCallItem
import me.kafuuneko.rpclient.feature.agent.model.AgentToolCallStatus
import me.kafuuneko.rpclient.feature.agent.model.AgentWriteDisposition
import me.kafuuneko.rpclient.libs.agent.model.AgentRunOutcome
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.AgentStepType
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.isDeclinedConfirmation
import me.kafuuneko.rpclient.libs.agent.tool.builtin.memory.MemoryOperation
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.room.entity.AgentRun
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.entity.ToolInvocation
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository

/** 任务与确认卡的脱敏展示投影，不把参数和原始工具结果放入页面状态。 */
class AgentTaskPresenter(
    private val mRuns: AgentRunRepository,
    private val mProgress: AgentProgressStore,
    private val mCatalog: ToolCatalog
) {
    /**
     * 依据持久化记录构建面板，避免把已提交正文重复展示为流式预览。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runs 当前会话的运行摘要。
     * @param customToolLabels 工具标识对应的自定义展示名称。
     * @return 对齐步骤和调用记录的任务列表，正文预览只用于活动运行。
     */
    suspend fun tasks(
        conversation: ConversationRef,
        runs: List<AgentRun>,
        customToolLabels: Map<String, String>
    ): List<AgentTaskItem> {
        // 步骤主键跨运行唯一，批量读取后可直接关联调用。
        val runIds = runs.map { it.id }
        val stepsByRun = mRuns.stepsForRuns(runIds).groupBy { it.runId }
        val invocationsByStep = mRuns.invocationsForRuns(runIds).groupBy { it.stepId }
        return runs.map { run ->
            val steps = stepsByRun[run.id].orEmpty().map { step ->
                val kind = when (step.kind) {
                    AgentStepType.Tools -> AgentStepKind.Tools
                    AgentStepType.Compaction -> AgentStepKind.Compaction
                    else -> AgentStepKind.Model
                }
                val kindRes = when (kind) {
                    AgentStepKind.Tools -> R.string.agent_step_tools
                    AgentStepKind.Compaction -> R.string.agent_step_compaction
                    AgentStepKind.Model -> R.string.agent_step_model
                }
                val stepTools = invocationsByStep[step.id].orEmpty().map { invocation ->
                    toToolCallItem(invocation, customToolLabels, run.state)
                }
                AgentStepItem(
                    kindRes = kindRes,
                    status = resolveAgentStepStatus(
                        completedAt = step.completedAt,
                        runState = run.state,
                    ),
                    kind = kind,
                    tokens = step.actualTokens,
                    toolCalls = stepTools,
                )
            }
            // 仅对活动中的运行合并实时流式预览，避免已完成任务重复展示正文。
            val progress = mProgress.get(conversation, run.id)
            val isActive = !run.state.isTerminal
            AgentTaskItem(
                id = run.id,
                messageId = run.messageId,
                statusRes = status(run.state),
                active = isActive,
                waiting = run.state == AgentRunState.WaitingForUser,
                modelRequests = run.modelRequests,
                toolCalls = run.toolCalls,
                tokens = run.totalTokens,
                steps = steps,
                replacingMessageId = progress?.replacingMessageId,
                reasoning = progress?.reasoning.orEmpty(),
                reasonRes = when (run.outcomeCode) {
                    AgentRunOutcome.ACTIVE_TIME_LIMIT -> R.string.agent_active_time_limit.takeIf { run.state == AgentRunState.Completed }
                    AgentRunOutcome.REPEATED_READS -> R.string.agent_repeated_reads
                    else -> null
                },
                characterId = run.characterId,
                runState = run.state,
            )
        }
    }

    /**
     * 将挂起的用户提问或确认载荷转换为结构化卡片模型。
     *
     * @param runId 所属运行的唯一标识。
     * @param invocationId 本次工具调用的唯一标识。
     * @param result 当前调用的结构化结果。
     * @param allowPublishToGroup 是否允许将回答发布到群聊。
     * @return 可直接展示的提问或授权卡片。
     */
    fun toQuestionItem(
        runId: String,
        invocationId: String,
        result: ToolResult.AwaitingUser,
        allowPublishToGroup: Boolean,
    ): AgentQuestionItem {
        val kind = when (result.kind) {
            ToolUserRequestKind.Input -> AgentQuestionKind.Input
            ToolUserRequestKind.LocalWriteConfirmation -> AgentQuestionKind.LocalWriteConfirmation
            ToolUserRequestKind.ExternalWriteConfirmation -> AgentQuestionKind.ExternalWriteConfirmation
            ToolUserRequestKind.ExternalReadConfirmation -> AgentQuestionKind.ExternalReadConfirmation
        }
        // 外部联网确认提取工具名、目标主机和脱敏参数键值，本地确认保留原摘录文本。
        val toolName = result.details["toolName"]?.takeIf { it.isJsonPrimitive }?.asString
            ?.takeIf(String::isNotBlank)
        val host = result.details["destinationHost"]?.takeIf { it.isJsonPrimitive }?.asString
            ?.takeIf(String::isNotBlank)
        val parameters = result.details["parameters"]?.takeIf { it.isJsonObject }?.asJsonObject
            ?.entrySet()
            ?.map { (key, value) ->
                val text = if (value.isJsonPrimitive) value.asString else value.toString()
                key to text
            }
            .orEmpty()
        val promotion = result.promotionItem()
        val reserved = setOf(
            "operation", "toolName", "destinationHost", "parameters",
            "targetName", "targetId", "personaName", "personaId", "totalLength", "truncated"
        )
        val details = result.details.entrySet()
            .filter { it.key !in reserved && (promotion == null || it.key != "excerpt") }
            .joinToString("\n") { entry ->
                val value = entry.value
                if (value.isJsonPrimitive) value.asString else value.toString()
            }
        return AgentQuestionItem(
            runId = runId,
            invocationId = invocationId,
            question = result.question,
            options = result.options,
            confirmation = kind != AgentQuestionKind.Input,
            promotion = promotion,
            details = details,
            kind = kind,
            toolName = toolName,
            destinationHost = host,
            parameterLines = parameters,
            allowPublishToGroup = allowPublishToGroup,
        )
    }

    /** 受众单独展示，仅在需要区分同名或缺失名称时附上标识。 */
    private fun ToolResult.AwaitingUser.promotionItem(): AgentPromotionItem? {
        fun field(key: String) = details[key]?.takeIf { it.isJsonPrimitive }?.asString
        if (kind != ToolUserRequestKind.LocalWriteConfirmation ||
            field("operation") != MemoryOperation.Promote.id
        ) return null

        fun audience(name: String, id: String): String? {
            val label = field(name).orEmpty()
            val suffix = field(id)?.toLongOrNull()?.let { " #$it" }.orEmpty()
            return (label + suffix).trim().ifEmpty { null }
        }
        // 缺少受众信息时仍展示原确认摘录。
        return AgentPromotionItem(
            target = audience("targetName", "targetId") ?: return null,
            persona = audience("personaName", "personaId"),
            excerpt = field("excerpt").orEmpty(),
            truncatedLength = field("totalLength")?.toIntOrNull()
                ?.takeIf { field("truncated").toBoolean() },
        )
    }

    /** 将持久化工具调用映射为脱敏展示模型，优先呈现自定义名称与 HTTP 工具函数名。 */
    private fun toToolCallItem(
        invocation: ToolInvocation,
        customLabels: Map<String, String>,
        runState: AgentRunState,
    ): AgentToolCallItem {
        // 优先从目录或当前 HTTP 配置取展示名，已删除外部工具统一回退中性标签。
        val labelRes = mCatalog.find(invocation.toolId)?.labelRes
            ?: if ((invocation.toolId.startsWith("http.") || invocation.toolId.startsWith("mcp.")) && invocation.toolId !in customLabels) {
                R.string.tool_settings_deleted_external_tool
            } else R.string.agent_step_tools
        val label = customLabels[invocation.toolId]
        // 映射调用状态与写入处置标记，终态下不再将未派发或等待态展示为活跃状态。
        val status = if (invocation.isDeclinedConfirmation) AgentToolCallStatus.Cancelled
        else resolveAgentToolCallStatus(
            invocationState = invocation.state,
            runState = runState,
        )
        val disposition = when (invocation.writeDisposition) {
            ToolWriteDisposition.Committed.name -> AgentWriteDisposition.Committed
            ToolWriteDisposition.Proposed.name -> when (invocation.proposalOutcome) {
                ProposalOutcome.Applied.name -> AgentWriteDisposition.Committed
                ProposalOutcome.EvidenceRejected.name -> AgentWriteDisposition.EvidenceRejected
                ProposalOutcome.PolicyRejected.name -> AgentWriteDisposition.PolicyRejected
                ProposalOutcome.Conflict.name -> AgentWriteDisposition.Conflict
                else -> when {
                    runState.isTerminal -> AgentWriteDisposition.Discarded
                    else -> AgentWriteDisposition.Proposed
                }
            }

            else -> null
        }
        return AgentToolCallItem(
            id = invocation.id,
            toolId = invocation.toolId,
            isDiceRoll = invocation.toolId == "roll_dice",
            labelRes = labelRes,
            status = status,
            writeDisposition = disposition,
            label = label,
            summary = invocation.displaySummary,
        )
    }

    private fun status(state: AgentRunState): Int = when (state) {
        AgentRunState.WaitingForUser -> R.string.agent_state_waiting
        AgentRunState.Completed -> R.string.agent_state_completed
        AgentRunState.Cancelled -> R.string.agent_state_cancelled
        AgentRunState.Interrupted -> R.string.agent_state_interrupted
        AgentRunState.Expired -> R.string.agent_state_expired
        AgentRunState.Failed -> R.string.agent_state_failed
        else -> R.string.agent_state_running
    }

}

/**
 * 结合运行状态推导步骤的可视化执行状态，确保终态运行中的未完成步骤不再显示为加载中。
 *
 * @param completedAt 步骤完成时间戳，为空表示步骤未正常结束。
 * @param runState 所属运行的当前状态。
 * @return 可直接用于渲染的步骤状态。
 */
internal fun resolveAgentStepStatus(
    completedAt: Long?,
    runState: AgentRunState,
): AgentStepStatus {
    if (completedAt != null) return AgentStepStatus.Completed
    if (!runState.isTerminal && runState != AgentRunState.WaitingForUser) {
        return AgentStepStatus.Running
    }
    return when (runState) {
        AgentRunState.Failed -> AgentStepStatus.Failed
        AgentRunState.Cancelled -> AgentStepStatus.Cancelled
        else -> AgentStepStatus.Interrupted
    }
}

/**
 * 结合运行状态推导工具调用的展示状态，防止终态运行中残余的未派发或等待态继续呈现活跃状态。
 *
 * @param invocationState 持久化的工具调用状态。
 * @param runState 所属运行的当前状态。
 * @return 可直接用于渲染的工具调用状态。
 */
internal fun resolveAgentToolCallStatus(
    invocationState: ToolInvocationState,
    runState: AgentRunState,
): AgentToolCallStatus = when (invocationState) {
    ToolInvocationState.Completed -> AgentToolCallStatus.Completed
    ToolInvocationState.Failed -> AgentToolCallStatus.Failed
    ToolInvocationState.UnknownOutcome -> AgentToolCallStatus.Unknown
    // 尚未派发的调用随运行结束收口，失败与主动取消分别展示。
    ToolInvocationState.Prepared -> if (!runState.isTerminal) {
        AgentToolCallStatus.Running
    } else if (runState == AgentRunState.Failed) {
        AgentToolCallStatus.Failed
    } else {
        AgentToolCallStatus.Cancelled
    }

    // 派发后失去终态时无法确认执行结果，不能显示为已取消。
    ToolInvocationState.Dispatching -> if (runState.isTerminal) {
        AgentToolCallStatus.Unknown
    } else {
        AgentToolCallStatus.Running
    }

    // 等待用户的请求需要保留过期原因，便于解释确认入口消失。
    ToolInvocationState.AwaitingUser -> if (!runState.isTerminal) {
        AgentToolCallStatus.WaitingForUser
    } else if (runState == AgentRunState.Expired) {
        AgentToolCallStatus.Expired
    } else {
        AgentToolCallStatus.Cancelled
    }
}
