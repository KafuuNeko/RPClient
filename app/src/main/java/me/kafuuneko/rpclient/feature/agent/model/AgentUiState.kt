package me.kafuuneko.rpclient.feature.agent.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.SceneHistoryAction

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
    val dialog: AgentDialogState = AgentDialogState.None,
    val sceneSections: List<AgentSceneSection> = emptyList(),
    val sceneFormatted: String = "",
    val sceneRevision: Long = 0,
    val sceneHistory: List<AgentSceneRevisionItem> = emptyList(),
    val canUndoScene: Boolean = false,
    val canRedoScene: Boolean = false,
    val hasMoreSceneHistory: Boolean = false,
    val tasks: List<AgentTaskItem> = emptyList(),
    val running: Boolean = false,
    val expandedRunIds: Set<String> = emptySet(),
    val dismissedRunIds: Set<String> = emptySet(),
    val question: AgentQuestionItem? = null,
    val answerDraft: String = "",
    val publishAnswer: Boolean = false,
    @param:StringRes val errorRes: Int? = null,
) {
    /** 同一帧的气泡共享消息索引，保留任务原始顺序；未绑定的任务由面板单独选择。 */
    internal val tasksByMessage by lazy { tasks.groupBy { it.messageId } }

    /** 应用任务结束后，Room 的运行记录可能仍在刷新，旧任务不能继续占用顶栏和预览气泡。 */
    val liveTask: AgentTaskItem?
        get() = if (running) {
            tasks.firstOrNull { it.messageId == null && it.active && !it.waiting }
        } else null
}

/**
 * 筛选需要展示在输入栏上方的待处理任务。
 * - 优先展示等待用户输入或确认的活动任务，不与历史错误卡混排。
 * - 无等待任务时仅检查最近一次运行，避免历史旧错误反复堆叠。
 * - 无工具调用的手动取消不再弹出独立卡片，生成中及前台失败弹窗展示期间暂不浮现失败卡。
 *
 * @param state 按创建时间倒序排列的 Agent 面板状态。
 * @param suppressFailedCard 是否暂时抑制未绑定的失败卡片。
 * @return 待在输入栏上方展示的任务列表。
 */
internal fun selectPendingAgentTasks(
    state: AgentUiState,
    suppressFailedCard: Boolean = false,
): List<AgentTaskItem> {
    val waitingTasks = state.tasks.filter { task -> task.messageId == null && task.waiting }
    if (waitingTasks.isNotEmpty()) return waitingTasks
    val latest = state.tasks.firstOrNull() ?: return emptyList()
    if (!latest.canDismiss || latest.id in state.dismissedRunIds) return emptyList()
    if (latest.runState == AgentRunState.Cancelled && latest.toolCalls == 0) return emptyList()
    if (suppressFailedCard && latest.runState == AgentRunState.Failed) return emptyList()
    return listOf(latest)
}

sealed interface AgentDialogState {
    data object None : AgentDialogState
    data class Scene(
        @param:StringRes val error: Int? = null,
        val confirmation: AgentSceneConfirmation? = null,
    ) : AgentDialogState
}

/** 锁定用户预览时的修订与等待任务，后台刷新不得改变确认操作的含义。 */
data class AgentSceneConfirmation(
    val action: SceneHistoryAction,
    val expectedRevision: Long,
    val waitingInvocationId: String?,
    val changes: List<AgentSceneChange>,
)

/** 剧情状态固定领域的语义分类，用于驱动结构化排版、图标与差异展示。 */
enum class AgentSceneDomain {
    Location,

    Time,

    PresentCharacters,

    Relationships,

    Inventory,

    Goals,

    Attributes,

    Custom,
}

/** 最近修订的可读差异，不把工具原始参数作为界面数据。 */
data class AgentSceneRevisionItem(
    val revision: Long,
    val changes: List<AgentSceneChange> = emptyList(),
    val canRestore: Boolean = false,
)

/** 按玩家可识别的栏目组织剧情属性，标记保存物品数量、目标状态或字段值。 */
data class AgentSceneSection(
    @param:StringRes val titleRes: Int,
    val rows: List<AgentSceneRow>,
    val domain: AgentSceneDomain = AgentSceneDomain.Custom,
)

data class AgentSceneRow(
    val key: String,
    val title: String,
    val badge: String = "",
    val notes: String = "",
    val owner: String? = null,
    val equipped: Boolean? = null,
)

data class AgentSceneChange(
    @param:StringRes val domain: Int,
    val before: AgentSceneRow?,
    val after: AgentSceneRow?,
    val domainKind: AgentSceneDomain = AgentSceneDomain.Custom,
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
) {
    val canDismiss: Boolean
        get() = messageId == null && when (runState) {
            AgentRunState.Failed, AgentRunState.Interrupted, AgentRunState.Expired, AgentRunState.Cancelled -> true
            else -> false
        }
}

/** 运行步骤类型。 */
enum class AgentStepKind {
    Model,

    Tools,

    Compaction,
}

/** 运行步骤的可视化执行状态，确保终态运行中的未完成步骤不再显示为加载中。 */
enum class AgentStepStatus {
    Running,

    Completed,

    Failed,

    Cancelled,

    Interrupted,
}

/** 运行中的单个步骤摘要及该步内的工具调用明细。 */
data class AgentStepItem(
    @param:StringRes val kindRes: Int,
    val status: AgentStepStatus = AgentStepStatus.Completed,
    val kind: AgentStepKind = AgentStepKind.Model,
    val tokens: Long? = null,
    val toolCalls: List<AgentToolCallItem> = emptyList(),
) {
    val completed: Boolean
        get() = status == AgentStepStatus.Completed
}

/** 单次工具调用的脱敏展示状态，不包含参数或原始返回。 */
data class AgentToolCallItem(
    val id: String,
    val toolId: String,
    @param:StringRes val labelRes: Int,
    val status: AgentToolCallStatus,
    val writeDisposition: AgentWriteDisposition? = null,
    val label: String? = null,
    val summary: String? = null,
    val isDiceRoll: Boolean = false,
)

/** 工具调用的可视化执行状态。 */
enum class AgentToolCallStatus {
    Running,

    Completed,

    Failed,

    WaitingForUser,

    Unknown,

    Cancelled,

    Expired,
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

/** 提升记忆的确认摘要，人设为空表示不限人设。 */
data class AgentPromotionItem(
    val target: String,
    val persona: String?,
    val excerpt: String,
    val truncatedLength: Int?,
)

/** 等待用户输入或写入/外发确认时的交互数据。 */
data class AgentQuestionItem(
    val runId: String,
    val question: String,
    val options: List<String>,
    val kind: AgentQuestionKind,
    val details: String,
    val toolName: String? = null,
    val destinationHost: String? = null,
    val parameterLines: List<Pair<String, String>> = emptyList(),
    val allowPublishToGroup: Boolean = false,
    val invocationId: String,
    val promotion: AgentPromotionItem? = null,
)

/** Agent 控件只发送用户行为，持久化和权限收紧由协调器完成。 */
sealed interface AgentUiAction {
    data class ToggleEnabled(val enabled: Boolean) : AgentUiAction
    data object ManagePolicy : AgentUiAction
    data object OpenSceneDialog : AgentUiAction
    data class ChangeScene(val action: SceneHistoryAction, val expectedRevision: Long) :
        AgentUiAction

    data object LoadMoreSceneHistory : AgentUiAction
    data object ConfirmSceneChange : AgentUiAction
    data object DismissSceneConfirmation : AgentUiAction
    data object DismissSettingsDialog : AgentUiAction
    data class ToggleTask(val runId: String) : AgentUiAction
    data class DismissTask(val runId: String) : AgentUiAction
    data class ChangePublish(val enabled: Boolean) : AgentUiAction
    data class ChangeAnswer(val value: String) : AgentUiAction
    data class SubmitAnswer(
        val invocationId: String,
        val confirmed: Boolean,
        val publishToGroup: Boolean = false,
    ) : AgentUiAction

    data object Cancel : AgentUiAction
}
