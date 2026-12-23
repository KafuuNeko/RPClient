package me.kafuuneko.rpclient.feature.regexscript.presentation

import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import android.net.Uri
import me.kafuuneko.rpclient.feature.regexscript.model.RegexScriptDraft
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexPlacement

/**
 * Regex 管理页全部用户意图。
 *
 * 文件选择只发出点击意图，Activity Result 再通过 [ImportJson] 或 [ExportJson]
 * 交回 ViewModel，保持 Compose 与 Android 文件 API 解耦。
 */
sealed class RegexScriptUiIntent {
    data class Init(val target: RegexDestination?) : RegexScriptUiIntent()

    data object Back : RegexScriptUiIntent()

    data class OpenGroup(val id: Long) : RegexScriptUiIntent()
    data class Search(val query: String) : RegexScriptUiIntent()
    data class Manage(val action: GroupAction, val group: RegexGroupInfo? = null) :
        RegexScriptUiIntent()

    data class ChangeGroupForm(val form: RegexScriptDialogState.GroupForm) : RegexScriptUiIntent()
    data object ConfirmGroup : RegexScriptUiIntent()
    data class ShiftGroup(val id: Long, val offset: Int) : RegexScriptUiIntent()
    data class ToggleGroup(val id: Long) : RegexScriptUiIntent()
    data class ToggleScriptSelection(val id: Long) : RegexScriptUiIntent()
    data class SetEnabled(val enabled: Boolean) : RegexScriptUiIntent()
    data object SaveSelection : RegexScriptUiIntent()
    data class ChangeTest(val options: RegexTestOptions) : RegexScriptUiIntent()

    data object CreateScript : RegexScriptUiIntent()

    data class EditScript(val scriptId: Long) : RegexScriptUiIntent()

    data class CopyScript(val scriptId: Long) : RegexScriptUiIntent()

    data class DeleteScriptClick(val scriptId: Long) : RegexScriptUiIntent()

    data object ConfirmDeleteScript : RegexScriptUiIntent()

    data class ReorderScript(val fromIndex: Int, val toIndex: Int) : RegexScriptUiIntent()

    data object CommitScriptOrder : RegexScriptUiIntent()

    data class UpdateDraft(val draft: RegexScriptDraft) : RegexScriptUiIntent()

    data object SaveDraft : RegexScriptUiIntent()

    data object DismissDialog : RegexScriptUiIntent()

    data class ToggleScriptEnabled(val scriptId: Long) : RegexScriptUiIntent()

    data class ChangeTestInput(val value: String) : RegexScriptUiIntent()

    data class SelectTestPlacement(val placement: RegexPlacement) : RegexScriptUiIntent()

    data class SelectTestMode(val mode: RegexExecutionMode) : RegexScriptUiIntent()

    data object RunTest : RegexScriptUiIntent()

    data object ImportClick : RegexScriptUiIntent()

    data class ImportJson(val uri: Uri) : RegexScriptUiIntent()

    data object ExportClick : RegexScriptUiIntent()

    data class ExportJson(val uri: Uri) : RegexScriptUiIntent()
}
