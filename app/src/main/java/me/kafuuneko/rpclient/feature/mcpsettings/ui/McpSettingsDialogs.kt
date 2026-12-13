package me.kafuuneko.rpclient.feature.mcpsettings.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsDialogState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiState
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog

/**
 * 统一分发 MCP 管理页的互斥业务弹窗，复用项目公共危险确认组件。
 *
 * @param state 当前正常页面状态。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun DialogSwitch(
    state: McpSettingsUiState.Normal,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 确认操作沿用弹窗关联的服务器，避免列表刷新后按位置误删。
    when (val dialog = state.dialog) {
        McpSettingsDialogState.None -> Unit
        is McpSettingsDialogState.DeleteServer -> {
            AppDangerDialog(
                onDismissRequest = { McpSettingsUiIntent.DismissDialog.emit() },
                title = stringResource(R.string.mcp_delete_server_title),
                message = stringResource(R.string.mcp_delete_server_message, dialog.serverName),
                confirmText = stringResource(R.string.delete),
                dismissText = stringResource(R.string.cancel),
                confirmEnabled = !state.busy,
                isConfirmLoading = state.busy,
                onConfirm = { McpSettingsUiIntent.ConfirmDeleteServer.emit() },
            )
        }
    }
}
