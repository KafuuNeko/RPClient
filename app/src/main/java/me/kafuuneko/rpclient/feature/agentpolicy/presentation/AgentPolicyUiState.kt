package me.kafuuneko.rpclient.feature.agentpolicy.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup

/** 策略详情状态树，草稿在页面内直接修改并由保存动作统一提交。 */
sealed interface AgentPolicyUiState {
    data object Loading : AgentPolicyUiState
    data object Failed : AgentPolicyUiState

    data class Normal(
        val form: AgentPolicyForm,
        val builtin: Boolean,
        val creating: Boolean,
        val sourceId: Long = -1L,
        val selectedTab: AgentPolicyTab = AgentPolicyTab.Permissions,
        val saving: Boolean = false,
        @param:StringRes val limitsErrorRes: Int? = null,
        val dialog: AgentPolicyDialogState = AgentPolicyDialogState.None,
    ) : AgentPolicyUiState

    data class Finished(val previous: AgentPolicyUiState) : AgentPolicyUiState
}

/** 策略详情页分段编辑区域。 */
enum class AgentPolicyTab { Permissions, Limits }

/** 当前策略的名称、工具授权、记忆权限及运行限额草稿。 */
data class AgentPolicyForm(
    val name: String,
    val tools: List<AgentToolItem> = emptyList(),
    val enabledToolIds: Set<String> = emptySet(),
    val memoryReadOnly: Boolean = false,
    val autoPromoteMemory: Boolean = false,
    val limits: AgentLimitDraft = AgentLimitDraft(),
) {
    val enabledVisibleCount: Int = tools.count { it.id in enabledToolIds }
    val allToolsSelected: Boolean = tools.isNotEmpty() && enabledVisibleCount == tools.size
    val toolGroups: Map<ToolGroup, AgentPolicyToolGroup> =
        tools.groupBy { it.group }.toSortedMap().mapValues { (_, items) ->
            AgentPolicyToolGroup(
                rows = items.map { item ->
                    AgentPolicyToolRowState(
                        item = item,
                        selected = item.id in enabledToolIds,
                        blockedByReadOnly = memoryReadOnly && item.writesMemory,
                    )
                }
            )
        }
}

/** 工具组的展示行及其授权统计，供批量操作使用。 */
data class AgentPolicyToolGroup(val rows: List<AgentPolicyToolRowState>) {
    val enabledCount: Int = rows.count { it.selected }
    val allSelected: Boolean = rows.isNotEmpty() && enabledCount == rows.size
}

/** 一行工具的权限与只读约束。 */
data class AgentPolicyToolRowState(
    val item: AgentToolItem,
    val selected: Boolean,
    val blockedByReadOnly: Boolean,
)

/** 详情页互斥弹窗，仅保留离开前未保存更改确认。 */
sealed interface AgentPolicyDialogState {
    data object None : AgentPolicyDialogState
    data object Discard : AgentPolicyDialogState
}

/** 单个可选工具的展示元数据。 */
data class AgentToolItem(
    val id: String,
    @param:StringRes val labelRes: Int,
    val group: ToolGroup,
    val writesMemory: Boolean = false,
    val label: String? = null,
    val needsConfiguration: Boolean = false,
    val globallyDisabled: Boolean = false,
)

/** 单次运行成本与压缩水位的可编辑草稿。 */
data class AgentLimitDraft(
    val rounds: String = DEFAULT_ROUNDS.toString(),
    val calls: String = DEFAULT_CALLS.toString(),
    val requests: String = DEFAULT_REQUESTS.toString(),
    val tokens: String = DEFAULT_TOKENS.toString(),
    val seconds: String = DEFAULT_SECONDS.toString(),
    val toolSeconds: String = "30",
    val groupRequests: String = "32",
    val groupTokens: String = "256000",
    val autoBatches: String = "3",
    val groupSeconds: String = "900",
    val watermark: String = DEFAULT_WATERMARK.toString(),
) {
    companion object {
        const val DEFAULT_ROUNDS = 5
        const val DEFAULT_CALLS = 20
        const val DEFAULT_REQUESTS = 8
        const val DEFAULT_TOKENS = 64_000
        const val DEFAULT_SECONDS = 180
        const val DEFAULT_WATERMARK = 80
    }
}

/** 运行限额编辑器中的可编辑字段。 */
enum class AgentLimitField {
    Rounds, Calls, Requests, Tokens, Seconds, ToolSeconds, GroupRequests, GroupTokens,
    AutoBatches, GroupSeconds, Watermark
}
