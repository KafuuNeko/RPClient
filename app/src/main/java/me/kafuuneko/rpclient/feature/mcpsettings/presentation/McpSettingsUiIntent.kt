package me.kafuuneko.rpclient.feature.mcpsettings.presentation

import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpSecretEditMode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpTransportType

/**
 * MCP 管理页可接收的全部用户交互意图。
 */
sealed interface McpSettingsUiIntent {
    data class LocalNetworkPermissionChanged(val showRationale: Boolean) : McpSettingsUiIntent
    data class AllowLocalNetwork(val openSettings: Boolean = false) : McpSettingsUiIntent

    data object Init : McpSettingsUiIntent
    data object Back : McpSettingsUiIntent
    data object DismissDialog : McpSettingsUiIntent

    data class OpenServerDetail(val serverId: String) : McpSettingsUiIntent
    data class SelectDetailTab(val tab: McpDetailTab) : McpSettingsUiIntent
    data class ToggleToolExpanded(val toolName: String) : McpSettingsUiIntent

    data object CreateServer : McpSettingsUiIntent
    data class EditServer(val serverId: String) : McpSettingsUiIntent
    data class ChangeEditorName(val value: String) : McpSettingsUiIntent
    class ChangeEditorUrl(val value: String) : McpSettingsUiIntent
    data class ChangeQueryMode(val mode: McpSecretEditMode) : McpSettingsUiIntent
    data class SelectEditorTransport(val transport: McpTransportType) : McpSettingsUiIntent
    data object StartReplaceBearer : McpSettingsUiIntent
    data object ClearBearer : McpSettingsUiIntent
    data object KeepExistingBearer : McpSettingsUiIntent
    data object StartReplaceHeaders : McpSettingsUiIntent
    data object ClearHeaders : McpSettingsUiIntent
    data object KeepExistingHeaders : McpSettingsUiIntent
    class SaveEditor(
        val url: String,
        val bearerValue: String,
        val customHeaders: List<Pair<String, String>>,
    ) : McpSettingsUiIntent

    data class RefreshServer(val serverId: String) : McpSettingsUiIntent
    data class ApproveServerCatalog(val serverId: String) : McpSettingsUiIntent
    data class ToggleServerEnabled(val serverId: String, val enabled: Boolean) : McpSettingsUiIntent
    data class ShowDeleteDialog(val serverId: String, val serverName: String) : McpSettingsUiIntent
    data object ConfirmDeleteServer : McpSettingsUiIntent
}
