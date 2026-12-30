package me.kafuuneko.rpclient.feature.toolsettings.presentation

import android.net.Uri
import me.kafuuneko.rpclient.libs.agent.connection.ResponseFormat
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode

/** 工具管理用户行为，按连接、工具、内置覆写、测试及导入导出清晰拆分。 */
sealed interface ToolSettingsUiIntent {
    data class LocalNetworkPermissionChanged(val showRationale: Boolean) : ToolSettingsUiIntent
    data class AllowLocalNetwork(val openSettings: Boolean = false) : ToolSettingsUiIntent

    data class Init(val openPolicy: Boolean = false) : ToolSettingsUiIntent
    data object Back : ToolSettingsUiIntent
    data class SelectTab(val tab: ToolSettingsTab) : ToolSettingsUiIntent

    data object Resume : ToolSettingsUiIntent
    data object CreatePolicy : ToolSettingsUiIntent
    data class OpenPolicy(val id: Long) : ToolSettingsUiIntent
    data class CopyPolicy(val id: Long) : ToolSettingsUiIntent
    data class ActivatePolicy(val id: Long) : ToolSettingsUiIntent
    data class ShowDeletePolicy(val id: Long) : ToolSettingsUiIntent

    // 连接管理
    data object CreateConnection : ToolSettingsUiIntent
    data class EditConnection(val id: String) : ToolSettingsUiIntent
    data class CopyConnection(val id: String) : ToolSettingsUiIntent
    data class ToggleConnectionEnabled(val id: String, val enabled: Boolean) : ToolSettingsUiIntent
    data class ShowDeleteConnection(val id: String) : ToolSettingsUiIntent
    data class ShowCredentialDialog(val connectionId: String) : ToolSettingsUiIntent
    data class SaveCredential(val secret: String) : ToolSettingsUiIntent
    data object ClearCredential : ToolSettingsUiIntent

    // 连接表单字段
    data class ChangeConnectionName(val value: String) : ToolSettingsUiIntent
    data class ChangeConnectionUrl(val value: String) : ToolSettingsUiIntent
    data class SelectConnectionMethod(val method: String) : ToolSettingsUiIntent
    data class SelectConnectionAuthMode(val authMode: String) : ToolSettingsUiIntent
    data class ChangeConnectionAuthHeader(val value: String) : ToolSettingsUiIntent
    data class ChangeConnectionTimeout(val value: String) : ToolSettingsUiIntent
    data object AddConnectionQuery : ToolSettingsUiIntent
    data class UpdateConnectionQuery(val index: Int, val key: String, val value: String) :
        ToolSettingsUiIntent

    data class RemoveConnectionQuery(val index: Int) : ToolSettingsUiIntent
    data object UnbindConnectionCredential : ToolSettingsUiIntent

    data class ChangeHeadersMode(val mode: ToolHeadersMode) : ToolSettingsUiIntent

    /** 请求头只随本次提交传递，是否清除由独立的显式选择决定。 */
    data class SaveConnection(val headers: List<KeyValueDraft>) : ToolSettingsUiIntent

    // HTTP 工具管理
    data object CreateTool : ToolSettingsUiIntent
    data class CreateSearchPreset(val id: String) : ToolSettingsUiIntent
    data class CreateTemplate(val readUrl: Boolean) : ToolSettingsUiIntent
    data class EditTool(val id: String) : ToolSettingsUiIntent
    data class CopyTool(val id: String) : ToolSettingsUiIntent
    data class ToggleToolEnabled(val id: String, val enabled: Boolean) : ToolSettingsUiIntent
    data class ShowDeleteTool(val id: String) : ToolSettingsUiIntent

    // HTTP 工具表单字段
    data class ChangeToolName(val value: String) : ToolSettingsUiIntent
    data class ChangeToolDescription(val value: String) : ToolSettingsUiIntent
    data class SelectToolConnection(val id: String?) : ToolSettingsUiIntent
    data class SelectSearchMode(val mode: SearchMode) : ToolSettingsUiIntent
    data class SelectResponseFormat(val format: ResponseFormat) : ToolSettingsUiIntent
    data class ChangeHtmlSelectors(val item: String, val empty: String, val challenge: String) :
        ToolSettingsUiIntent

    data object AddHtmlField : ToolSettingsUiIntent
    data class UpdateHtmlField(val index: Int, val field: HtmlFieldDraft) : ToolSettingsUiIntent
    data class RemoveHtmlField(val index: Int) : ToolSettingsUiIntent
    data object PreviewTool : ToolSettingsUiIntent
    data class ChangeToolResponsePath(val value: String) : ToolSettingsUiIntent
    data class ChangeToolErrorPath(val value: String) : ToolSettingsUiIntent
    data class ChangeToolNextCursorPath(val value: String) : ToolSettingsUiIntent
    data object AddToolBinding : ToolSettingsUiIntent
    data class UpdateToolBinding(
        val index: Int,
        val argument: String,
        val target: String,
        val path: String,
    ) : ToolSettingsUiIntent

    data class RemoveToolBinding(val index: Int) : ToolSettingsUiIntent
    data object AddToolField : ToolSettingsUiIntent
    data class UpdateToolField(val index: Int, val key: String, val value: String) :
        ToolSettingsUiIntent

    data class RemoveToolField(val index: Int) : ToolSettingsUiIntent
    data class OpenCodeEditor(val target: ToolCodeEditorTarget) : ToolSettingsUiIntent
    data class ApplyCodeEditor(val target: ToolCodeEditorTarget, val value: String) :
        ToolSettingsUiIntent

    data object DismissCodeEditor : ToolSettingsUiIntent

    // 内置工具覆写
    data class EditBuiltin(val toolId: String) : ToolSettingsUiIntent
    data class ResetBuiltinOverride(val toolId: String) : ToolSettingsUiIntent
    data class ChangeBuiltinResident(val resident: Boolean) : ToolSettingsUiIntent
    data class SetAllBuiltinResidency(val resident: Boolean?) : ToolSettingsUiIntent
    data class ChangeBuiltinDisplayName(val value: String) : ToolSettingsUiIntent
    data class ChangeBuiltinDescription(val value: String) : ToolSettingsUiIntent
    data class ChangeBuiltinUsageHint(val value: String) : ToolSettingsUiIntent
    data class ChangeBuiltinParamDescription(val name: String, val value: String) :
        ToolSettingsUiIntent

    data class ChangeBuiltinDefault(val key: String, val value: String) : ToolSettingsUiIntent

    // 通用弹窗确认与关闭
    data object SaveDialog : ToolSettingsUiIntent
    data object ConfirmDelete : ToolSettingsUiIntent
    data object DismissDialog : ToolSettingsUiIntent

    // 测试与便携包
    data class OpenTestDialog(val toolId: String) : ToolSettingsUiIntent
    data class ChangeTestArguments(val value: String) : ToolSettingsUiIntent
    data object RunTest : ToolSettingsUiIntent
    data object CancelTest : ToolSettingsUiIntent
    data object ImportClick : ToolSettingsUiIntent
    data object ExportClick : ToolSettingsUiIntent
    data class ImportResult(val uri: Uri?) : ToolSettingsUiIntent
    data class ExportResult(val uri: Uri?) : ToolSettingsUiIntent
}
