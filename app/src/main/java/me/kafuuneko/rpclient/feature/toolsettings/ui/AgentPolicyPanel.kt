package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.AgentPolicyUiState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsValueTile
import me.kafuuneko.rpclient.ui.widgets.SettingsSection

/** 展示所有启用 Agent 的会话共用的设置。 */
@Composable
internal fun AgentPolicyPanel(
    state: AgentPolicyUiState,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 只读时保留已选的提升偏好，解除只读后继续使用它。
    SettingsSection(title = stringResource(R.string.agent_title)) {
        RpSettingsSwitchTile(
            title = stringResource(R.string.agent_memory_read_only),
            subtitle = stringResource(R.string.agent_memory_read_only_desc),
            checked = state.memoryReadOnly,
            enabled = enabled,
            onCheckedChange = { ToolSettingsUiIntent.ToggleMemoryReadOnly(it).emit() },
        )
        RpSettingsDivider()
        RpSettingsSwitchTile(
            title = stringResource(R.string.agent_auto_promote),
            subtitle = stringResource(R.string.agent_auto_promote_desc),
            checked = state.autoPromoteMemory,
            enabled = enabled && !state.memoryReadOnly,
            onCheckedChange = { ToolSettingsUiIntent.ToggleAutoPromote(it).emit() },
        )
        RpSettingsDivider()
        // 数量只统计配置页当前可展示的工具，删除工具后不会显示历史 ID。
        RpSettingsValueTile(
            title = stringResource(R.string.agent_select_tools),
            value = stringResource(
                R.string.agent_tools_enabled_count,
                state.tools.count { it.id in state.enabledToolIds },
                state.tools.size,
            ),
            enabled = enabled,
            onClick = { ToolSettingsUiIntent.OpenToolsDialog.emit() },
        )
        RpSettingsDivider()
        RpSettingsValueTile(
            title = stringResource(R.string.agent_limits_title),
            value = stringResource(
                R.string.agent_limits_summary,
                state.limits.rounds.toInt(),
                state.limits.calls.toInt(),
                state.limits.watermark.toInt(),
            ),
            enabled = enabled,
            onClick = { ToolSettingsUiIntent.OpenLimitsDialog.emit() },
        )
    }
}
