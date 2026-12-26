package me.kafuuneko.rpclient.feature.regexscript.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.feature.regexscript.model.RegexScriptDraft
import me.kafuuneko.rpclient.libs.regex.RegexBinding
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexGroupInfo
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.regex.RegexSettings
import me.kafuuneko.rpclient.libs.regex.RegexSkip
import me.kafuuneko.rpclient.libs.regex.RegexSource

/** Regex 管理页、配置页、全屏编辑器与链路调试器的完整状态树。 */
sealed class RegexScriptUiState {
    /** 页面尚未完成首次加载。 */
    data object None : RegexScriptUiState()

    /**
     * 可交互页面状态。
     *
     * - [settings] 为空时处于全局正则组库管理模式；非空时处于宿主绑定或会话生效链配置模式。
     * - [group] 非空时进入该组的脚本列表页；[editor] 非空时进入全屏脚本编辑器。
     * - [debugger] 非空时覆盖展示按需打开的链路调试器弹窗，不常驻占据列表底部。
     */
    data class Normal(
        val groups: List<RegexGroupInfo> = emptyList(),
        val visibleGroups: List<RegexGroupInfo> = emptyList(),
        /** 存在重名的普通组名称集合，仅重名组在界面上补充显示主键消歧。 */
        val duplicateGroupNames: Set<String> = emptySet(),
        val group: RegexGroupInfo? = null,
        val query: String = "",
        val settings: RegexSettings? = null,
        val chosen: List<Long> = emptyList(),
        val enabled: Boolean = true,
        /** 角色换绑组后已自动撤销旧授权时的界面提示标记。 */
        val authResetNotice: Boolean = false,
        /** 当前组内持久化脚本全集（按执行顺序）。 */
        val scripts: List<RegexScript> = emptyList(),
        /** 经搜索与状态筛选后展示的脚本列表。 */
        val visibleScripts: List<RegexScript> = emptyList(),
        val scriptQuery: String = "",
        val scriptFilter: RegexScriptFilter = RegexScriptFilter.All,
        val selected: Set<Long> = emptySet(),
        val selectionMode: Boolean = false,
        val transferInProgress: Boolean = false,
        /** 全屏单条脚本编辑器状态；非空时独占主页面内容区。 */
        val editor: RegexScriptEditorState? = null,
        /** 按需打开的整组/生效链调试器弹窗状态。 */
        val debugger: RegexDebuggerState? = null,
        /** 当前页面互斥展示的业务对话框状态。 */
        val dialogState: RegexScriptDialogState = RegexScriptDialogState.None,
    ) : RegexScriptUiState() {
        /** 全局规则始终生效，不能手选或绑定。 */
        val globalGroup: RegexGroupInfo? get() = groups.firstOrNull { it.id == 0L }
        val manualGroups by lazy { groups.filter { it.id > 0 } }
        val bindingOptions by lazy { visibleGroups.filter { it.id > 0 } }

        /** 搜索结果缺少完整相邻关系，只有未筛选时可以调整分组顺序。 */
        private val mCanReorderGroups: Boolean get() = query.isBlank() && manualGroups.size > 1

        /** 判断普通组在完整目录中是否还有可交换的前一项。 */
        internal fun canMoveGroupUp(id: Long): Boolean =
            mCanReorderGroups && id != manualGroups.first().id

        /** 判断普通组在完整目录中是否还有可交换的后一项。 */
        internal fun canMoveGroupDown(id: Long): Boolean =
            mCanReorderGroups && id != manualGroups.last().id

        val boundGroup: RegexGroupInfo?
            get() = chosen.singleOrNull()?.let { id -> groups.firstOrNull { it.id == id } }

        /** 已绑定但未授权的角色也需要展示，方便用户检查未生效的原因。 */
        val boundActors: List<RegexBinding>
            get() = settings?.characters.orEmpty().filter { it.groupId != null }

        /** 当前组不能同时作为跨组操作的目标。 */
        val transferDestinations: List<RegexGroupInfo> get() = groups.filterNot { it.id == group?.id }

        /** 当前是否处于角色或预设的单选绑定模式。 */
        val isSingleBinding: Boolean
            get() = settings?.target?.type == RegexOwnerType.Character ||
                settings?.target?.type == RegexOwnerType.Preset

        /** 当前是否处于单聊、群聊或故事的生效链与附加组配置模式。 */
        val isSessionSettings: Boolean
            get() = settings?.target?.type == RegexOwnerType.Chat ||
                settings?.target?.type == RegexOwnerType.Group ||
                settings?.target?.type == RegexOwnerType.Story

        /** 当前宿主绑定或开关草稿相对持久化值是否存在未保存改动。 */
        val hasUnsavedSettingsChanges: Boolean
            get() {
                val baseline = settings ?: return false
                return chosen != baseline.ids || enabled != baseline.enabled
            }

        /** 组内仅在未过滤且未处于批量多选态时允许长按拖拽重排。 */
        val canDragScripts: Boolean
            get() = scriptQuery.isBlank() &&
                scriptFilter == RegexScriptFilter.All &&
                !selectionMode &&
                selected.isEmpty()

        /** 当前是否处于组内脚本批量选择态。 */
        val isScriptSelectionActive: Boolean
            get() = selectionMode || selected.isNotEmpty()
    }

    /** 页面业务已结束，Activity 收到后关闭。 */
    data class Finished(val previous: RegexScriptUiState) : RegexScriptUiState()

    companion object {
        fun finished(previous: RegexScriptUiState): RegexScriptUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 组内脚本列表的状态筛选条件。 */
enum class RegexScriptFilter { All, Enabled, Disabled }

/** 正则组管理与跨组操作类型。 */
enum class GroupAction { Create, Rename, Copy, Delete, Import, Move, CopyEntries }

/** 调试器与实时测试共用的上下文模拟参数。 */
data class RegexTestOptions(
    val depth: String = "",
    val editing: Boolean = false,
    val user: String = "",
    val character: String = "",
    val speaker: Long? = null,
    val group: String = "",
)

/** 脚本编辑器各字段的精准内联校验错误。 */
data class RegexDraftValidation(
    val nameError: String? = null,
    val findRegexError: String? = null,
    val placementError: String? = null,
    val depthError: String? = null,
) {
    /** 当前是否存在阻止保存的字段错误。 */
    val hasError: Boolean
        get() = nameError != null ||
            findRegexError != null ||
            placementError != null ||
            depthError != null
}

/** 单条脚本实时测试的执行结果状态。 */
enum class RegexSingleTestStatus {
    Idle,
    Changed,
    MatchedUnchanged,
    NoMatch,
    InvalidPattern,
    EmptyResult,
}

/** 全屏脚本编辑器内嵌的单条规则实时测试状态。 */
data class RegexSingleTestState(
    val expanded: Boolean = false,
    val input: String = "",
    val output: String = "",
    val status: RegexSingleTestStatus = RegexSingleTestStatus.Idle,
    val showMacros: Boolean = false,
    val userMacro: String = "",
    val charMacro: String = "",
    val groupMacro: String = "",
)

/** 全屏正则脚本编辑器状态。 */
data class RegexScriptEditorState(
    val draft: RegexScriptDraft,
    val originalDraft: RegexScriptDraft,
    val isCreate: Boolean,
    val validation: RegexDraftValidation = RegexDraftValidation(),
    /** 用户尚未点击保存前不急于标红未填写的空白必填框，但语法错误始终即时提示。 */
    val showRequiredErrors: Boolean = false,
    val test: RegexSingleTestState = RegexSingleTestState(),
) {
    /** 当前表单是否相对打开时已发生变化。 */
    val hasChanges: Boolean
        get() = draft != originalDraft
}

/** 链路调试器中单条规则的执行状态。 */
enum class RegexDebugStepStatus { Changed, Matched, NoMatch, Skipped, Error }

/** 链路调试器中单条规则的结构化诊断记录。 */
data class RegexDebugStep(
    val groupId: Long,
    val groupName: String,
    val sources: List<RegexSource>,
    val scriptName: String,
    val status: RegexDebugStepStatus,
    val skipReason: RegexSkip? = null,
    val elapsedMicros: Long = 0L,
    val outputAfter: String = "",
)

/** 链路调试器的结构化输出与逐条追踪结果。 */
data class RegexDebugResult(
    val finalText: String,
    val changed: Boolean,
    val steps: List<RegexDebugStep>,
    @param:StringRes val noticeResId: Int? = null,
)

/** 按需唤起的整组或会话生效链调试器状态。 */
data class RegexDebuggerState(
    val input: String = "",
    val placement: RegexPlacement = RegexPlacement.AiResponse,
    val mode: RegexExecutionMode = RegexExecutionMode.Markdown,
    val options: RegexTestOptions = RegexTestOptions(),
    val advancedExpanded: Boolean = false,
    val result: RegexDebugResult? = null,
    val isRunning: Boolean = false,
) {
    /** 用户发送、编辑和展示只走公共链。生成 Prompt 时，用户历史仍随发言者选择角色组。 */
    val usesGroupSpeaker: Boolean
        get() = when (placement) {
            RegexPlacement.SlashCommand -> false
            RegexPlacement.UserInput -> mode == RegexExecutionMode.Prompt
            else -> true
        }
}

/** 导入文件预检后的结构化分类计数。 */
data class RegexImportStats(
    val enabledCount: Int = 0,
    val disabledCount: Int = 0,
    val inactiveCount: Int = 0,
    val macroCount: Int = 0,
    val invalidPatternCount: Int = 0,
    val invalidEntryCount: Int = 0,
) {
    /** 可成功导入的脚本总数。 */
    val totalValidCount: Int
        get() = enabledCount + disabledCount + inactiveCount + macroCount + invalidPatternCount
}

/** 会话设置页“添加正则组”检索弹窗草稿状态。 */
data class RegexGroupPickerState(
    val query: String = "",
    val showSelectedOnly: Boolean = false,
    val draftIds: List<Long> = emptyList(),
    val groups: List<RegexGroupInfo> = emptyList(),
) {
    val selectedIds = draftIds.toSet()

    /** 只筛选可见条目，不改写用户已选组的顺序。 */
    val visibleGroups = query.trim().let { keyword ->
        groups.filter { group ->
            val matchesSelected = !showSelectedOnly || group.id in selectedIds
            val matchesQuery =
                keyword.isEmpty() || group.name.contains(keyword, ignoreCase = true) ||
                    group.id.toString() == keyword
            matchesSelected && matchesQuery
        }
    }
}

/** Regex 页面互斥可见的业务对话框状态。 */
sealed class RegexScriptDialogState {
    /** 当前没有对话框。 */
    data object None : RegexScriptDialogState()

    /** 建组、改名、复制、删除、导入及跨组移动/复制弹窗。 */
    data class GroupForm(
        val action: GroupAction,
        val group: RegexGroupInfo? = null,
        val name: String = "",
        val destination: Long? = null,
        val summary: String = "",
        val stats: RegexImportStats? = null,
        /** 在角色/预设绑定页中复制当前共享组后自动换绑到副本。 */
        val bindAfterConfirm: Boolean = false,
    ) : RegexScriptDialogState()

    /** 会话设置页添加附加正则组的可检索多选弹窗。 */
    data class GroupPicker(val picker: RegexGroupPickerState) : RegexScriptDialogState()

    /** 删除单条脚本前的二次确认信息。 */
    data class DeleteConfirm(
        val scriptId: Long,
        val scriptName: String,
    ) : RegexScriptDialogState()

    /** 批量删除已选脚本前的二次确认。 */
    data class BatchDeleteConfirm(val count: Int) : RegexScriptDialogState()

    /** 脚本编辑器存在未保存修改时的退出确认。 */
    data object DiscardEditorConfirm : RegexScriptDialogState()

    /** 宿主正则绑定/附加组草稿存在未保存修改时的退出确认。 */
    data object DiscardSettingsConfirm : RegexScriptDialogState()

    /** 脚本编辑器内的内置正则模板助手弹窗。 */
    data object TemplatePicker : RegexScriptDialogState()
}

/** 只有明确进入某个组时才具备直接写入脚本的目标。 */
internal fun RegexScriptUiState.Normal.targetOrNull(): RegexScriptTarget? =
    group?.id?.let(::scriptTarget)

/** 根据组主键构造仓库写入目标，0 唯一表示虚拟全局组。 */
internal fun scriptTarget(id: Long): RegexScriptTarget = if (id == 0L) {
    RegexScriptTarget(RegexScriptScope.Global)
} else {
    RegexScriptTarget(RegexScriptScope.Manual, groupId = id)
}
