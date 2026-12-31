package me.kafuuneko.rpclient.feature.agentpolicy.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.agent.model.AgentMaintenanceAccess
import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyLimits
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup

/** 策略详情状态树，草稿在页面内直接修改并由保存动作统一提交。 */
sealed interface AgentPolicyUiState {
    data object Loading : AgentPolicyUiState
    data object Failed : AgentPolicyUiState

    data class Normal(
        val form: AgentPolicyForm,
        val builtin: Boolean,
        val creating: Boolean,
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
    val proactiveSceneState: Boolean = false,
    val proactiveMemory: Boolean = false,
    val skipExternalConfirmation: Boolean = true,
    val allowPrivateNetworkAccess: Boolean = false,
    val limits: AgentLimitDraft = AgentLimitDraft(),
) {
    internal val maintenanceAccess = AgentMaintenanceAccess(enabledToolIds, memoryReadOnly)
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
    val mcpDigest: String? = null,
    val contractPreview: String? = null,
    val reviewRequired: Boolean = false,
)

/** 单次运行成本与压缩水位的可编辑草稿。 */
data class AgentLimitDraft(
    val rounds: String = AgentPolicyLimits.Rounds.default.toString(),
    val calls: String = AgentPolicyLimits.Calls.default.toString(),
    val requests: String = AgentPolicyLimits.Requests.default.toString(),
    val tokens: String = AgentPolicyLimits.Tokens.default.toString(),
    val seconds: String = AgentPolicyLimits.Seconds.default.toString(),
    val toolSeconds: String = AgentPolicyLimits.ToolSeconds.default.toString(),
    val groupRequests: String = AgentPolicyLimits.GroupRequests.default.toString(),
    val groupTokens: String = AgentPolicyLimits.GroupTokens.default.toString(),
    val autoBatches: String = AgentPolicyLimits.AutoBatches.default.toString(),
    val groupSeconds: String = AgentPolicyLimits.GroupSeconds.default.toString(),
    val watermark: String = AgentPolicyLimits.Watermark.default.toString(),
)

/** 运行限额编辑器中的可编辑字段。 */
enum class AgentLimitField {
    Rounds, Calls, Requests, Tokens, Seconds, ToolSeconds, GroupRequests, GroupTokens,
    AutoBatches, GroupSeconds, Watermark
}
