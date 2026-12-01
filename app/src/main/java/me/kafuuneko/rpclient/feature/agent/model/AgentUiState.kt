package me.kafuuneko.rpclient.feature.agent.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.R

/**
 * 单聊与群聊共用的 Agent 面板状态树。
 * - 不包含原始工具参数、工具原始返回或协议续接载荷。
 * - 会话设置包含 Agent 开关和剧情状态。
 */
data class AgentUiState(
    val enabled: Boolean = false,
    val policyName: String = "",
    @param:StringRes val policyNameRes: Int? = null,
    val settingsLoaded: Boolean = false,
    val showScene: Boolean = false,
    val sceneSections: List<AgentSceneSection> = emptyList(),
    val sceneFormatted: String = "",
    val sceneRevision: Long = 0,
    val sceneHistory: List<AgentSceneRevisionItem> = emptyList(),
    val canUndoScene: Boolean = false,
    val tasks: List<AgentTaskItem> = emptyList(),
    val expandedRunIds: Set<String> = emptySet(),
    val question: AgentQuestionItem? = null,
    val answerDraft: String = "",
    @param:StringRes val errorRes: Int? = null,
)

/** 最近修订的可读差异，不把工具原始参数作为界面数据。 */
data class AgentSceneRevisionItem(
    val revision: Long,
    val changes: List<AgentSceneChange> = emptyList()
)

/** 按玩家可识别的栏目组织剧情属性，标记保存物品数量或目标状态。 */
data class AgentSceneSection(@param:StringRes val titleRes: Int, val rows: List<AgentSceneRow>)
data class AgentSceneRow(
    val key: String,
    val title: String,
    val badge: String = "",
    val notes: String = ""
)

data class AgentSceneChange(
    @param:StringRes val domain: Int,
    val before: AgentSceneRow?,
    val after: AgentSceneRow?
)

/** 单次 Agent 运行摘要，区分流式正文预览与可折叠思考过程。 */
data class AgentTaskItem(
    val id: String,
    val messageId: Long?,
    @param:StringRes val statusRes: Int,
    val active: Boolean,
    val waiting: Boolean,
    val modelRequests: Int,
    val toolCalls: Int,
    val tokens: Long,
    val steps: List<AgentStepItem>,
    val replacingMessageId: Long? = null,
    val liveText: String = "",
    val reasoning: String = "",
    @param:StringRes val reasonRes: Int? = null,
    val characterId: Long? = null,
    val runState: AgentRunState = AgentRunState.Preparing,
)

/** 运行步骤类型。 */
enum class AgentStepKind {
    Model,

    Tools,

    Compaction,
}

/** 运行中的单个步骤摘要及该步内的工具调用明细。 */
data class AgentStepItem(
    @param:StringRes val kindRes: Int,
    val completed: Boolean,
    val kind: AgentStepKind = AgentStepKind.Model,
    val tokens: Long? = null,
    val toolCalls: List<AgentToolCallItem> = emptyList(),
)

/** 单次工具调用的脱敏展示状态，不包含参数或原始返回。 */
data class AgentToolCallItem(
    val id: String,
    val toolId: String,
    @param:StringRes val labelRes: Int,
    val status: AgentToolCallStatus,
    val writeDisposition: AgentWriteDisposition? = null,
    val label: String? = null,
    val summary: String? = null,
)

/** 工具调用的可视化执行状态。 */
enum class AgentToolCallStatus {
    Running,

    Completed,

    Failed,

    WaitingForUser,

    Unknown,
}

/** 本地写入工具的提案或提交状态。 */
enum class AgentWriteDisposition {
    Committed,

    Proposed,
    EvidenceRejected,
    PolicyRejected,
    Conflict,
    Discarded,
}

/** 等待用户处理的具体场景类型，避免把外部联网确认误显为记忆范围变更。 */
enum class AgentQuestionKind {
    Input,

    LocalWriteConfirmation,

    ExternalWriteConfirmation,

    ExternalReadConfirmation,
}

/** 等待用户输入或写入/外发确认时的交互数据。 */
data class AgentQuestionItem(
    val runId: String,
    val question: String,
    val options: List<String>,
    val confirmation: Boolean,
    val details: String,
    val kind: AgentQuestionKind = if (confirmation) {
        AgentQuestionKind.LocalWriteConfirmation
    } else {
        AgentQuestionKind.Input
    },
    val toolName: String? = null,
    val destinationHost: String? = null,
    val parameterLines: List<Pair<String, String>> = emptyList(),
)

/** Agent 控件只发送用户行为，持久化和权限收紧由协调器完成。 */
sealed interface AgentUiAction {
    data class ToggleEnabled(val enabled: Boolean) : AgentUiAction
    data object ManagePolicy : AgentUiAction
    data object OpenSceneDialog : AgentUiAction
    data object UndoScene : AgentUiAction
    data object DismissSettingsDialog : AgentUiAction
    data class ToggleTask(val runId: String) : AgentUiAction
    data class ChangeAnswer(val value: String) : AgentUiAction
    data class SubmitAnswer(val confirmed: Boolean, val publishToGroup: Boolean = false) :
        AgentUiAction

    data object Cancel : AgentUiAction
}

/** 内置策略在列表、详情与会话设置中共用同一套本地化名称和说明。 */
internal fun builtinPolicyTitle(id: Long): Int = when (id) {
    AgentPolicy.BUILTIN_NARRATIVE_ID -> R.string.agent_policy_narrative
    AgentPolicy.BUILTIN_TRPG_ID -> R.string.agent_policy_trpg
    else -> R.string.agent_policy_default
}

internal fun builtinPolicyDescription(id: Long): Int = when (id) {
    AgentPolicy.BUILTIN_NARRATIVE_ID -> R.string.agent_narrative_desc
    AgentPolicy.BUILTIN_TRPG_ID -> R.string.agent_trpg_desc
    else -> R.string.agent_balanced_desc
}
