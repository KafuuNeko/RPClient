package me.kafuuneko.rpclient.feature.regexscript.presentation

import android.net.Uri
import me.kafuuneko.rpclient.feature.regexscript.model.RegexPatternTemplate
import me.kafuuneko.rpclient.feature.regexscript.model.RegexScriptDraft
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import me.kafuuneko.rpclient.libs.regex.RegexPlacement

/**
 * Regex 管理、宿主绑定、全屏编辑与链路调试的全部用户意图。
 *
 * 文件选择与剪贴板复制只发出点击意图，系统交互由 Activity 通过 ViewEvent 承载，
 * 保持 Compose 与 Android 平台 API 解耦。
 */
sealed class RegexScriptUiIntent {
    data class Init(val target: RegexDestination?) : RegexScriptUiIntent()

    data object Back : RegexScriptUiIntent()

    data object ConfirmDiscardSettings : RegexScriptUiIntent()

    data class OpenGroup(val id: Long) : RegexScriptUiIntent()

    data class Search(val query: String) : RegexScriptUiIntent()

    data class Manage(
        val action: GroupAction,
        val group: RegexGroupInfo? = null,
        val bindAfterConfirm: Boolean = false,
    ) : RegexScriptUiIntent()

    data class ChangeGroupForm(val form: RegexScriptDialogState.GroupForm) : RegexScriptUiIntent()

    data object ConfirmGroup : RegexScriptUiIntent()

    data class ShiftGroup(val id: Long, val offset: Int) : RegexScriptUiIntent()

    data class ToggleGroup(val id: Long) : RegexScriptUiIntent()

    data object ClearSingleBinding : RegexScriptUiIntent()

    data class SetEnabled(val enabled: Boolean) : RegexScriptUiIntent()

    data object SaveSelection : RegexScriptUiIntent()

    // 会话设置页“添加正则组”弹窗意图
    data object OpenGroupPicker : RegexScriptUiIntent()

    data class ChangeGroupPickerQuery(val query: String) : RegexScriptUiIntent()

    data class ToggleGroupPickerSelectedOnly(val selectedOnly: Boolean) : RegexScriptUiIntent()

    data class ToggleGroupPickerItem(val groupId: Long) : RegexScriptUiIntent()

    data object ConfirmGroupPicker : RegexScriptUiIntent()

    // 组内脚本列表搜索、筛选与批量选择意图
    data class ChangeScriptQuery(val query: String) : RegexScriptUiIntent()

    data class SelectScriptFilter(val filter: RegexScriptFilter) : RegexScriptUiIntent()

    data object EnterScriptSelectionMode : RegexScriptUiIntent()

    data object ClearScriptSelection : RegexScriptUiIntent()

    data class ToggleScriptSelection(val id: Long) : RegexScriptUiIntent()

    data object ToggleSelectAllScripts : RegexScriptUiIntent()

    data object BatchToggleScriptsEnabled : RegexScriptUiIntent()

    data object BatchDeleteScriptsClick : RegexScriptUiIntent()

    data object ConfirmBatchDeleteScripts : RegexScriptUiIntent()

    data object CreateScript : RegexScriptUiIntent()

    data class EditScript(val scriptId: Long) : RegexScriptUiIntent()

    data class CopyScript(val scriptId: Long) : RegexScriptUiIntent()

    data class DeleteScriptClick(val scriptId: Long) : RegexScriptUiIntent()

    data object ConfirmDeleteScript : RegexScriptUiIntent()

    data class ReorderScript(val fromIndex: Int, val toIndex: Int) : RegexScriptUiIntent()

    data object CommitScriptOrder : RegexScriptUiIntent()

    data class ToggleScriptEnabled(val scriptId: Long) : RegexScriptUiIntent()

    // 全屏脚本编辑器与内嵌单规则实时测试意图
    data class UpdateDraft(val draft: RegexScriptDraft) : RegexScriptUiIntent()

    data class ToggleDraftFlag(val flag: Char) : RegexScriptUiIntent()

    data object OpenTemplatePicker : RegexScriptUiIntent()

    data class ApplyTemplate(val template: RegexPatternTemplate) : RegexScriptUiIntent()

    data object ToggleEditorTest : RegexScriptUiIntent()

    data class ChangeEditorTestInput(val value: String) : RegexScriptUiIntent()

    data object ToggleEditorTestMacros : RegexScriptUiIntent()

    data class ChangeEditorTestMacros(
        val user: String,
        val character: String,
        val group: String,
    ) : RegexScriptUiIntent()

    data object SaveDraft : RegexScriptUiIntent()

    data object ConfirmDiscardEditor : RegexScriptUiIntent()

    // 独立链路调试器意图
    data object OpenDebugger : RegexScriptUiIntent()

    data object CloseDebugger : RegexScriptUiIntent()

    data class ChangeDebuggerInput(val value: String) : RegexScriptUiIntent()

    data class SelectDebuggerPlacement(val placement: RegexPlacement) : RegexScriptUiIntent()

    data class SelectDebuggerMode(val mode: RegexExecutionMode) : RegexScriptUiIntent()

    data class ChangeDebuggerOptions(val options: RegexTestOptions) : RegexScriptUiIntent()

    data object ToggleDebuggerAdvanced : RegexScriptUiIntent()

    data object RunDebugger : RegexScriptUiIntent()

    data object CopyDebuggerOutput : RegexScriptUiIntent()

    data object DismissDialog : RegexScriptUiIntent()

    data object ImportClick : RegexScriptUiIntent()

    data class ImportJson(val uri: Uri) : RegexScriptUiIntent()

    data object ExportClick : RegexScriptUiIntent()

    data class ExportJson(val uri: Uri?) : RegexScriptUiIntent()
}
