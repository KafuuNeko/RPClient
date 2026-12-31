package me.kafuuneko.rpclient.feature.agentpolicy.presentation

import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup

/** 策略详情页的初始化、页内直接编辑、复制自定义与保存动作。 */
sealed interface AgentPolicyUiIntent {
    data class Init(val id: Long, val createCopy: Boolean) : AgentPolicyUiIntent
    data object Back : AgentPolicyUiIntent
    data object Save : AgentPolicyUiIntent
    data object DuplicateToCustom : AgentPolicyUiIntent
    data class SelectTab(val tab: AgentPolicyTab) : AgentPolicyUiIntent
    data object ConfirmDiscard : AgentPolicyUiIntent
    data object DismissDialog : AgentPolicyUiIntent
    data class ChangeName(val name: String) : AgentPolicyUiIntent
    data class ToggleMemoryReadOnly(val enabled: Boolean) : AgentPolicyUiIntent
    data class ToggleAutoPromote(val enabled: Boolean) : AgentPolicyUiIntent
    data class ToggleProactiveSceneState(val enabled: Boolean) : AgentPolicyUiIntent
    data class ToggleProactiveMemory(val enabled: Boolean) : AgentPolicyUiIntent
    data class ToggleSkipExternalConfirmation(val enabled: Boolean) : AgentPolicyUiIntent
    data class TogglePrivateNetworkAccess(val enabled: Boolean) : AgentPolicyUiIntent
    data class ToggleTool(val id: String) : AgentPolicyUiIntent
    data class SetGroupTools(val group: ToolGroup, val enabled: Boolean) : AgentPolicyUiIntent
    data class SetAllTools(val enabled: Boolean) : AgentPolicyUiIntent
    data class ChangeLimit(val field: AgentLimitField, val value: String) : AgentPolicyUiIntent
    data object ResetDefaultLimits : AgentPolicyUiIntent
}
