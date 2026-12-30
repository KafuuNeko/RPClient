package me.kafuuneko.rpclient.feature.regexscript

import android.content.Context
import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.model.RegexPatternFormat
import me.kafuuneko.rpclient.feature.regexscript.model.RegexScriptDraft
import me.kafuuneko.rpclient.feature.regexscript.presentation.GroupAction
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebugResult
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebugStep
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebugStepStatus
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDebuggerState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexDraftValidation
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexGroupPickerState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexImportStats
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptEditorState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptFilter
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptViewEvent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexSingleTestState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexSingleTestStatus
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexTestOptions
import me.kafuuneko.rpclient.feature.regexscript.presentation.scriptTarget
import me.kafuuneko.rpclient.feature.regexscript.presentation.targetOrNull
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.regex.RegexConflictException
import me.kafuuneko.rpclient.libs.regex.RegexExecutionContext
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexFindMacroMode
import me.kafuuneko.rpclient.libs.regex.RegexImportResult
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptEngine
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import me.kafuuneko.rpclient.libs.story.StoryCharacterActivator
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.UUID

/**
 * 正则表达式脚本与正则组管理、宿主绑定、全屏编辑及链路调试状态持有者。
 *
 * 核心职责：
 * - 统一调度全局资产库、角色/预设单选绑定、对话/群聊/故事生效链配置与组内脚本管理；
 * - 维护全屏脚本编辑草稿、按字段精准内联校验以及防抖单规则实时测试沙盒；
 * - 提供按需唤起的整组与草稿级生效链调试器，输出结构化结果与逐条追踪日志；
 * - 管理组内搜索筛选、长按批量选择（启停、移动、复制、导出、删除）与 JSON 导入导出。
 */
class RegexScriptViewModel :
    CoreViewModelWithEvent<RegexScriptUiIntent, RegexScriptUiState>(
        RegexScriptUiState.None,
    ),
    KoinComponent {

    /** Regex 持久化、绑定快照及角色授权状态的统一入口。 */
    private val mRepository by inject<RegexScriptRepository>()

    /** 编辑校验、实时测试与链路调试共用的纯执行引擎。 */
    private val mEngine by inject<RegexScriptEngine>()
    private val mRuntime by inject<RegexScriptRuntime>()

    /** 仅用于 ContentResolver 和本地化文案解析。 */
    private val mContext by inject<Context>()
    private val mStories by inject<StoryRepository>()
    private val mActivator by inject<StoryCharacterActivator>()

    /** 系统选择器返回前冻结导出范围，单选输出对象，整组输出数组。 */
    private data class PendingExport(val scripts: List<RegexScript>, val single: Boolean)

    private var mPendingExport: PendingExport? = null
    private var mTransferJob: Job? = null
    private var mTransferToken: Any? = null
    private var mSingleTestJob: Job? = null
    private var mExpected: List<RegexScript> = emptyList()
    private var mImport: List<RegexScript> = emptyList()
    private var mLastEditorTestInput: String = ""
    private var mLastDebuggerInput: String = ""

    /**
     * 加载管理页或宿主绑定草稿，目标缺失时绝不回退为全局。
     *
     * @param intent 待加载的绑定对象，未指定时进入组管理页。
     */
    @UiIntentObserver(RegexScriptUiIntent.Init::class)
    private suspend fun onInit(intent: RegexScriptUiIntent.Init) {
        if (!isStateOf<RegexScriptUiState.None>()) return
        runOperation {
            val settings = intent.target?.let { destination -> mRepository.settings(destination) }
            val initial = RegexScriptUiState.Normal(
                settings = settings,
                chosen = settings?.ids.orEmpty(),
                enabled = settings?.enabled ?: AppModel.streamRegexEnabled,
            )
            initial.refresh(groupId = null).setup()
        }
    }

    /** 按层级逐级退回：弹窗 → 调试器 → 编辑器 → 多选态 → 组内页 → 宿主未保存确认 → 关闭页面。 */
    @UiIntentObserver(RegexScriptUiIntent.Back::class)
    private suspend fun onBack() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        // 存在业务弹窗时优先关闭弹窗，避免直接退出底层视图。
        if (state.dialogState != RegexScriptDialogState.None) {
            state.copy(dialogState = RegexScriptDialogState.None).setup()
            return
        }
        if (state.debugger != null) {
            state.copy(debugger = null).setup()
            return
        }
        // 全屏脚本编辑器存在未保存改动时先二次确认，避免误触返回丢稿。
        val editor = state.editor
        if (editor != null) {
            if (editor.hasChanges) {
                state.copy(dialogState = RegexScriptDialogState.DiscardEditorConfirm).setup()
            } else {
                mSingleTestJob?.cancel()
                state.copy(editor = null).setup()
            }
            return
        }
        if (state.group != null && state.isScriptSelectionActive) {
            state.copy(selected = emptySet(), selectionMode = false).setup()
            return
        }
        if (state.group != null) {
            runOperation {
                state.copy(
                    scriptQuery = "",
                    scriptFilter = RegexScriptFilter.All,
                    selected = emptySet(),
                    selectionMode = false,
                ).refresh(groupId = null).setup()
            }
            return
        }
        // 宿主配置草稿有未保存改动时弹出放弃确认，保护用户勾选与排序结果。
        if (state.hasUnsavedSettingsChanges) {
            state.copy(dialogState = RegexScriptDialogState.DiscardSettingsConfirm).setup()
            return
        }
        finishPage(state)
    }

    /** 确认放弃未保存的宿主绑定或附加组草稿并关闭页面。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmDiscardSettings::class)
    private fun onConfirmDiscardSettings() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        finishPage(state.copy(dialogState = RegexScriptDialogState.None))
    }

    /**
     * 打开指定正则组查看或管理内部脚本。
     *
     * @param intent 要打开的正则组主键。
     */
    @UiIntentObserver(RegexScriptUiIntent.OpenGroup::class)
    private suspend fun onOpenGroup(intent: RegexScriptUiIntent.OpenGroup) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        runOperation {
            state.copy(
                scriptQuery = "",
                scriptFilter = RegexScriptFilter.All,
                selected = emptySet(),
                selectionMode = false,
            ).refresh(groupId = intent.id).setup()
        }
    }

    /**
     * 按组名或主键过滤普通组列表，保留全局入口。
     *
     * @param intent 用于匹配组名或主键的查询文本。
     */
    @UiIntentObserver(RegexScriptUiIntent.Search::class)
    private fun onSearch(intent: RegexScriptUiIntent.Search) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(query = intent.query).applyGroupFilter().setup()
    }

    /**
     * 打开建组、改名、复制、删除或跨组操作弹窗。
     *
     * @param intent 操作类型及操作涉及的正则组。
     */
    @UiIntentObserver(RegexScriptUiIntent.Manage::class)
    private fun onManage(intent: RegexScriptUiIntent.Manage) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        // 复制时提供可编辑的新名称，重命名则沿用原名。
        val defaultName = when (intent.action) {
            GroupAction.Copy -> intent.group?.name
                ?.takeIf { it.isNotBlank() }
                ?.let { base -> "$base ${mContext.getString(R.string.copy)}" }
                .orEmpty()

            else -> intent.group?.name.orEmpty()
        }
        // 先保留操作目标和名称草稿，等待用户确认后再修改组。
        state.copy(
            dialogState = RegexScriptDialogState.GroupForm(
                action = intent.action,
                group = intent.group,
                name = defaultName,
                bindAfterConfirm = intent.bindAfterConfirm,
            ),
        ).setup()
    }

    /**
     * 更新组表单弹窗内的输入与目标选择。
     *
     * @param intent 包含最新名称和目标组的表单状态。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeGroupForm::class)
    private fun onChangeGroupForm(intent: RegexScriptUiIntent.ChangeGroupForm) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(dialogState = intent.form).setup()
    }

    /** 提交建组、重命名、复制、删除、导入或跨组移动复制事务。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmGroup::class)
    private suspend fun onConfirmGroup() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val form = state.dialogState as? RegexScriptDialogState.GroupForm ?: return
        runOperation {
            val group = form.group
            var nextGroupId = state.group?.id
            var nextChosen = state.chosen
            var nextEnabled = state.enabled
            var nextAuthReset = state.authResetNotice
            when (form.action) {
                GroupAction.Create -> {
                    val createdId = mRepository.create(form.name)
                    if (form.bindAfterConfirm && state.settings != null) {
                        nextChosen = applyNewGroupSelection(state, createdId)
                        if (state.settings.target.type == RegexOwnerType.Character) {
                            nextEnabled = false
                            nextAuthReset = true
                        }
                    } else {
                        nextGroupId = createdId
                    }
                }

                GroupAction.Rename -> mRepository.rename(requireNotNull(group), form.name)

                GroupAction.Copy -> {
                    val copiedId = mRepository.duplicate(requireNotNull(group).id, form.name)
                    if (form.bindAfterConfirm && state.settings != null) {
                        nextChosen = applyNewGroupSelection(state, copiedId)
                        if (state.settings.target.type == RegexOwnerType.Character) {
                            nextEnabled = false
                            nextAuthReset = true
                        }
                    } else {
                        nextGroupId = copiedId
                    }
                }

                GroupAction.Delete -> mRepository.delete(requireNotNull(group))

                GroupAction.Import -> {
                    val importedCount = mImport.size
                    val destinationId = form.destination
                    if (destinationId == null) {
                        val createdId = mRepository.create(form.name, mImport)
                        if (form.bindAfterConfirm && state.settings != null) {
                            nextChosen = applyNewGroupSelection(state, createdId)
                            if (state.settings.target.type == RegexOwnerType.Character) {
                                nextEnabled = false
                                nextAuthReset = true
                            }
                        } else {
                            nextGroupId = createdId
                        }
                    } else {
                        mRepository.updateScripts(scriptTarget(destinationId)) { current ->
                            current + mImport
                        }
                        nextGroupId = destinationId
                    }
                    mImport = emptyList()
                    val toastText = mContext.resources.getQuantityString(
                        R.plurals.regex_import_count,
                        importedCount,
                        importedCount,
                    )
                    AppViewEvent.PopupToastMessage(toastText).tryEmit()
                }

                GroupAction.Move, GroupAction.CopyEntries -> {
                    val destination = scriptTarget(requireNotNull(form.destination))
                    val isMove = form.action == GroupAction.Move
                    mRepository.transfer(
                        source = requireNotNull(state.targetOrNull()),
                        destination = destination,
                        expected = mExpected,
                        selected = state.selected,
                        move = isMove,
                    )
                    val messageRes = if (isMove) {
                        R.string.regex_moved_success
                    } else {
                        R.string.regex_copied_success
                    }
                    AppViewEvent.PopupToastMessageByResId(messageRes).tryEmit()
                }
            }
            // 写入已提交，先收起表单，避免目录刷新失败后重复创建或导入。
            val committed = state.copy(
                dialogState = RegexScriptDialogState.None,
                chosen = nextChosen,
                enabled = nextEnabled,
                authResetNotice = nextAuthReset,
                selectionMode = false,
                selected = emptySet(),
            )
            committed.setup()
            committed.refresh(groupId = nextGroupId).setup()
        }
    }

    /**
     * 切换单选绑定目标或在会话列表中移除/追加附加组。
     *
     * @param intent 要切换绑定状态的组主键。
     */
    @UiIntentObserver(RegexScriptUiIntent.ToggleGroup::class)
    private fun onToggleGroup(intent: RegexScriptUiIntent.ToggleGroup) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val type = state.settings?.target?.type ?: return
        val single = state.isSingleBinding
        val previouslyChosen = state.chosen
        // 单绑定允许取消选择，多选则按用户添加顺序保留执行顺序。
        val chosen = when {
            single && intent.id in previouslyChosen -> previouslyChosen
            single -> listOf(intent.id)
            intent.id in previouslyChosen -> previouslyChosen - intent.id
            else -> previouslyChosen + intent.id
        }
        // 角色更换绑定时不能把旧组的执行授权带给新组。
        val switchedCharacterBinding =
            type == RegexOwnerType.Character && chosen != previouslyChosen
        val nextEnabled = if (switchedCharacterBinding) false else state.enabled
        state.copy(
            chosen = chosen,
            enabled = nextEnabled,
            authResetNotice = if (switchedCharacterBinding) chosen.isNotEmpty() else state.authResetNotice,
        ).setup()
    }

    /** 在角色或预设单选绑定页显式清除绑定关系。 */
    @UiIntentObserver(RegexScriptUiIntent.ClearSingleBinding::class)
    private fun onClearSingleBinding() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (!state.isSingleBinding) return
        val type = state.settings?.target?.type ?: return
        state.copy(
            chosen = emptyList(),
            enabled = if (type == RegexOwnerType.Character) false else state.enabled,
            authResetNotice = false,
        ).setup()
    }

    /**
     * 管理页调整目录展示顺序，会话设置页调整附加组执行顺序。
     *
     * @param intent 要移动的组主键及相对位移。
     */
    @UiIntentObserver(RegexScriptUiIntent.ShiftGroup::class)
    private suspend fun onShiftGroup(intent: RegexScriptUiIntent.ShiftGroup) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        // 全局组固定在首位，宿主页仅调整手选组的相对顺序。
        val ids = (if (state.settings == null) {
            state.groups.drop(1).map { it.id }
        } else {
            state.chosen
        }).toMutableList()
        val from = ids.indexOf(intent.id)
        val to = from + intent.offset
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        // 宿主排序留在草稿中，组库排序需要立即保存并刷新列表。
        if (state.settings != null) {
            state.copy(chosen = ids).setup()
        } else {
            runOperation {
                mRepository.reorder(ids)
                state.refresh(groupId = null).setup()
            }
        }
    }

    /**
     * 切换流式正则全局偏好、角色执行授权或故事正则总开关。
     *
     * @param intent 当前页面对应开关的新值。
     */
    @UiIntentObserver(RegexScriptUiIntent.SetEnabled::class)
    private fun onSetEnabled(intent: RegexScriptUiIntent.SetEnabled) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.settings == null) {
            AppModel.streamRegexEnabled = intent.enabled
        }
        state.copy(
            enabled = intent.enabled,
            authResetNotice = if (intent.enabled) false else state.authResetNotice,
        ).setup()
    }

    /** 提交当前宿主的绑定、角色授权、附加组顺序或故事开关，然后关闭页面。 */
    @UiIntentObserver(RegexScriptUiIntent.SaveSelection::class)
    private suspend fun onSaveSelection() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val settings = state.settings ?: return
        runOperation(R.string.regex_save_failed) {
            mRepository.save(settings, state.chosen, state.enabled)
            AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_saved).tryEmit()
            finishPage(state)
        }
    }

    /** 打开会话设置页“添加正则组”检索弹窗，初始化为当前已选草稿。 */
    @UiIntentObserver(RegexScriptUiIntent.OpenGroupPicker::class)
    private fun onOpenGroupPicker() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (!state.isSessionSettings) return
        state.copy(
            dialogState = RegexScriptDialogState.GroupPicker(
                RegexGroupPickerState(draftIds = state.chosen, groups = state.manualGroups),
            ),
        ).setup()
    }

    /**
     * 更新添加正则组弹窗内的搜索关键词。
     *
     * @param intent 组选择弹窗中的搜索文本。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeGroupPickerQuery::class)
    private fun onChangeGroupPickerQuery(intent: RegexScriptUiIntent.ChangeGroupPickerQuery) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.GroupPicker ?: return
        state.copy(
            dialogState = dialog.copy(picker = dialog.picker.copy(query = intent.query)),
        ).setup()
    }

    /**
     * 切换添加正则组弹窗内“全部 / 已选”过滤条件。
     *
     * @param intent 是否仅展示本次草稿已选的组。
     */
    @UiIntentObserver(RegexScriptUiIntent.ToggleGroupPickerSelectedOnly::class)
    private fun onToggleGroupPickerSelectedOnly(
        intent: RegexScriptUiIntent.ToggleGroupPickerSelectedOnly,
    ) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.GroupPicker ?: return
        state.copy(
            dialogState = dialog.copy(
                picker = dialog.picker.copy(showSelectedOnly = intent.selectedOnly),
            ),
        ).setup()
    }

    /**
     * 在添加正则组弹窗草稿中勾选或取消勾选一个普通组，保留原有先后次序。
     *
     * @param intent 要在选择草稿中切换的组主键。
     */
    @UiIntentObserver(RegexScriptUiIntent.ToggleGroupPickerItem::class)
    private fun onToggleGroupPickerItem(intent: RegexScriptUiIntent.ToggleGroupPickerItem) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.GroupPicker ?: return
        if (dialog.picker.groups.none { it.id == intent.groupId }) return
        val current = dialog.picker.draftIds
        val updated = if (intent.groupId in current) {
            current - intent.groupId
        } else {
            current + intent.groupId
        }
        state.copy(
            dialogState = dialog.copy(picker = dialog.picker.copy(draftIds = updated)),
        ).setup()
    }

    /** 将弹窗中确认的多选结果写回当前会话设置草稿。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmGroupPicker::class)
    private fun onConfirmGroupPicker() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.GroupPicker ?: return
        state.copy(
            chosen = dialog.picker.draftIds,
            dialogState = RegexScriptDialogState.None,
        ).setup()
    }

    /**
     * 按关键词过滤当前组内的脚本列表。
     *
     * @param intent 当前组内的脚本搜索文本。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeScriptQuery::class)
    private fun onChangeScriptQuery(intent: RegexScriptUiIntent.ChangeScriptQuery) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(scriptQuery = intent.query).applyScriptFilter().setup()
    }

    /**
     * 按全部/已启用/已禁用状态过滤当前组内脚本。
     *
     * @param intent 脚本启用状态的筛选条件。
     */
    @UiIntentObserver(RegexScriptUiIntent.SelectScriptFilter::class)
    private fun onSelectScriptFilter(intent: RegexScriptUiIntent.SelectScriptFilter) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(scriptFilter = intent.filter).applyScriptFilter().setup()
    }

    /** 显式进入组内批量选择态。 */
    @UiIntentObserver(RegexScriptUiIntent.EnterScriptSelectionMode::class)
    private fun onEnterScriptSelectionMode() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.scripts.isEmpty()) return
        state.copy(selectionMode = true).setup()
    }

    /** 退出组内批量选择态并清空已选行号。 */
    @UiIntentObserver(RegexScriptUiIntent.ClearScriptSelection::class)
    private fun onClearScriptSelection() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(selected = emptySet(), selectionMode = false).setup()
    }

    /**
     * 勾选或取消勾选单条脚本，并自动维护批量选择态。
     *
     * @param intent 要切换批量选择状态的脚本主键。
     */
    @UiIntentObserver(RegexScriptUiIntent.ToggleScriptSelection::class)
    private fun onToggleScriptSelection(intent: RegexScriptUiIntent.ToggleScriptSelection) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val ids = state.selected
        val next = if (intent.id in ids) ids - intent.id else ids + intent.id
        state.copy(
            selected = next,
            selectionMode = next.isNotEmpty() || state.selectionMode,
        ).setup()
    }

    /** 全选或取消全选当前筛选可见的脚本。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleSelectAllScripts::class)
    private fun onToggleSelectAllScripts() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val visibleIds = state.visibleScripts.mapTo(mutableSetOf()) { it.rowId }
        if (visibleIds.isEmpty()) return
        val allVisibleSelected = visibleIds.all { it in state.selected }
        val next = if (allVisibleSelected) {
            state.selected - visibleIds
        } else {
            state.selected + visibleIds
        }
        state.copy(selected = next, selectionMode = true).setup()
    }

    /** 批量启用或禁用已选脚本：若存在禁用项则全部启用，否则全部禁用。 */
    @UiIntentObserver(RegexScriptUiIntent.BatchToggleScriptsEnabled::class)
    private suspend fun onBatchToggleScriptsEnabled() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        if (state.selected.isEmpty()) return
        val selectedScripts = state.scripts.filter { it.rowId in state.selected }
        val shouldEnable = selectedScripts.any { it.disabled }
        mutateScripts(target) { current ->
            current.map { script ->
                if (script.rowId in state.selected) {
                    script.copy(disabled = !shouldEnable)
                } else {
                    script
                }
            }
        }
    }

    /** 点击批量删除已选脚本，弹出确认弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.BatchDeleteScriptsClick::class)
    private fun onBatchDeleteScriptsClick() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.selected.isEmpty()) return
        state.copy(dialogState = RegexScriptDialogState.BatchDeleteConfirm(state.selected.size))
            .setup()
    }

    /** 确认批量删除所有已选脚本并退出多选态。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmBatchDeleteScripts::class)
    private suspend fun onConfirmBatchDeleteScripts() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        // 固定确认时的行号集合，避免同名条目被误删。
        val idsToDelete = state.selected
        if (idsToDelete.isEmpty()) return
        val deleted =
            mutateScripts(target) { current -> current.filterNot { it.rowId in idsToDelete } }
        if (!deleted) return
        // 写入期间若已离开目标组，不清空新页面的选择。
        getOrNull<RegexScriptUiState.Normal>()
            ?.takeIf { it.targetOrNull() == target }
            ?.copy(
                selected = emptySet(),
                selectionMode = false,
                dialogState = RegexScriptDialogState.None,
            )
            ?.setup()
    }

    /** 创建空白脚本草稿并进入全屏编辑器。 */
    @UiIntentObserver(RegexScriptUiIntent.CreateScript::class)
    private fun onCreateScript() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.targetOrNull() == null) return
        val draft = RegexScriptDraft(
            id = UUID.randomUUID().toString(),
            placements = setOf(RegexPlacement.AiResponse.value),
            markdownOnly = true,
        )
        openEditor(state = state, draft = draft, isCreate = true)
    }

    /** 打开指定脚本的全屏编辑器。 */
    @UiIntentObserver(RegexScriptUiIntent.EditScript::class)
    private fun onEditScript(intent: RegexScriptUiIntent.EditScript) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val script = state.scripts.firstOrNull { it.rowId == intent.scriptId } ?: return
        openEditor(state = state, draft = RegexScriptDraft.from(script), isCreate = false)
    }

    /** 复制脚本并生成新外部 ID，同时保留未知 JSON 扩展字段。 */
    @UiIntentObserver(RegexScriptUiIntent.CopyScript::class)
    private suspend fun onCopyScript(intent: RegexScriptUiIntent.CopyScript) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        mutateScripts(target) { current ->
            val source = current.firstOrNull { regexScript -> regexScript.rowId == intent.scriptId }
                ?: return@mutateScripts current
            current + source.copy(
                rowId = 0L,
                id = UUID.randomUUID().toString(),
                scriptName = source.scriptName + " " + mContext.getString(R.string.copy),
            )
        }
    }

    /** 点击删除单条脚本，弹出二次确认弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.DeleteScriptClick::class)
    private fun onDeleteScriptClick(intent: RegexScriptUiIntent.DeleteScriptClick) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val script = state.scripts.firstOrNull { it.rowId == intent.scriptId } ?: return
        state.copy(
            dialogState = RegexScriptDialogState.DeleteConfirm(
                scriptId = script.rowId,
                scriptName = script.scriptName,
            ),
        ).setup()
    }

    /** 确认删除单条脚本并从存储库中移除。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmDeleteScript::class)
    private suspend fun onConfirmDeleteScript() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.DeleteConfirm ?: return
        val target = state.targetOrNull() ?: return
        val deleted = mutateScripts(target) { current ->
            current.filterNot { regexScript -> regexScript.rowId == dialog.scriptId }
        }
        if (!deleted) return
        getOrNull<RegexScriptUiState.Normal>()
            ?.takeIf { it.targetOrNull() == target }
            ?.copy(dialogState = RegexScriptDialogState.None)
            ?.setup()
    }

    /** 在内存中即时重排脚本顺序，松手后再批量持久化。 */
    @UiIntentObserver(RegexScriptUiIntent.ReorderScript::class)
    private fun onReorderScript(intent: RegexScriptUiIntent.ReorderScript) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (!state.canDragScripts) return
        if (intent.fromIndex !in state.scripts.indices || intent.toIndex !in state.scripts.indices) return
        if (intent.fromIndex == intent.toIndex) return
        val updatedList = state.scripts.toMutableList().apply {
            add(intent.toIndex, removeAt(intent.fromIndex))
        }
        state.copy(scripts = updatedList).applyScriptFilter().setup()
    }

    /** 拖拽结束后将最终脚本顺序提交写入存储库。 */
    @UiIntentObserver(RegexScriptUiIntent.CommitScriptOrder::class)
    private suspend fun onCommitScriptOrder() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        val committed = mutateScripts(target) { state.scripts }
        if (!committed) {
            // 拖拽时已乐观更新列表，提交失败后恢复最近一次成功的顺序。
            state.copy(scripts = mExpected).applyScriptFilter().setup()
        }
    }

    /**
     * 切换单条脚本的启用/禁用状态。
     *
     * @param intent 要切换启用状态的脚本主键。
     */
    @UiIntentObserver(RegexScriptUiIntent.ToggleScriptEnabled::class)
    private suspend fun onToggleScriptEnabled(intent: RegexScriptUiIntent.ToggleScriptEnabled) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        mutateScripts(target) { current ->
            current.map { regexScript ->
                if (regexScript.rowId == intent.scriptId) {
                    regexScript.copy(disabled = !regexScript.disabled)
                } else {
                    regexScript
                }
            }
        }
    }

    /** 更新全屏脚本编辑器草稿，实时校验并在展开测试面板时触发防抖重算。 */
    @UiIntentObserver(RegexScriptUiIntent.UpdateDraft::class)
    private fun onUpdateDraft(intent: RegexScriptUiIntent.UpdateDraft) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val updatedEditor = editor.copy(
            draft = intent.draft,
            validation = validateDraft(intent.draft),
        )
        state.copy(editor = updatedEditor).setup()
        if (updatedEditor.test.expanded) {
            scheduleSingleScriptTest(updatedEditor.draft, updatedEditor.test)
        }
    }

    /**
     * 在全屏编辑器中一键切换查找正则的修饰标志（g / i / m / s）。
     *
     * @param intent 要添加或移除的正则修饰符。
     */
    @UiIntentObserver(RegexScriptUiIntent.ToggleDraftFlag::class)
    private fun onToggleDraftFlag(intent: RegexScriptUiIntent.ToggleDraftFlag) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val nextFind = RegexPatternFormat.toggleFlag(editor.draft.findRegex, intent.flag)
        if (nextFind == editor.draft.findRegex) return
        val nextDraft = editor.draft.copy(findRegex = nextFind)
        val updatedEditor = editor.copy(
            draft = nextDraft,
            validation = validateDraft(nextDraft),
        )
        state.copy(editor = updatedEditor).setup()
        if (updatedEditor.test.expanded) {
            scheduleSingleScriptTest(updatedEditor.draft, updatedEditor.test)
        }
    }

    /** 打开内置常用正则助手模板列表弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.OpenTemplatePicker::class)
    private fun onOpenTemplatePicker() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.editor == null) return
        state.copy(dialogState = RegexScriptDialogState.TemplatePicker).setup()
    }

    /**
     * 应用内置正则模板填充当前草稿（保留已有名称或按模板补全）。
     *
     * @param intent 用于填充脚本草稿的内置模板。
     */
    @UiIntentObserver(RegexScriptUiIntent.ApplyTemplate::class)
    private fun onApplyTemplate(intent: RegexScriptUiIntent.ApplyTemplate) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val template = intent.template
        // 折叠标题在套用时按当前语言写入草稿，后续保存和导出保留用户的编辑。
        val replacement = template.summaryRes?.let { title ->
            template.replaceString.format(mContext.getString(title))
        } ?: template.replaceString
        val nextDraft = editor.draft.copy(
            scriptName = editor.draft.scriptName.ifBlank { mContext.getString(template.scriptNameRes) },
            findRegex = template.findRegex,
            replaceString = replacement,
            placements = template.placements,
            markdownOnly = template.markdownOnly,
            promptOnly = template.promptOnly,
        )
        val updatedEditor = editor.copy(
            draft = nextDraft,
            validation = validateDraft(nextDraft),
        )
        state.copy(
            editor = updatedEditor,
            dialogState = RegexScriptDialogState.None,
        ).setup()
        if (updatedEditor.test.expanded) {
            scheduleSingleScriptTest(updatedEditor.draft, updatedEditor.test)
        }
    }

    /** 展开或收起全屏编辑器顶部的单条规则实时测试面板。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleEditorTest::class)
    private fun onToggleEditorTest() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val nextExpanded = !editor.test.expanded
        val nextTest = editor.test.copy(expanded = nextExpanded)
        val updatedEditor = editor.copy(test = nextTest)
        state.copy(editor = updatedEditor).setup()
        if (nextExpanded) {
            scheduleSingleScriptTest(updatedEditor.draft, nextTest, immediate = true)
        } else {
            mSingleTestJob?.cancel()
        }
    }

    /**
     * 更新编辑器内实时测试输入文本并触发防抖计算。
     *
     * @param intent 单条脚本实时预览的原始文本。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeEditorTestInput::class)
    private fun onChangeEditorTestInput(intent: RegexScriptUiIntent.ChangeEditorTestInput) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        mLastEditorTestInput = intent.value
        val nextTest = editor.test.copy(input = intent.value)
        val updatedEditor = editor.copy(test = nextTest)
        state.copy(editor = updatedEditor).setup()
        scheduleSingleScriptTest(updatedEditor.draft, nextTest)
    }

    /** 展开或收起单规则实时测试中的示例宏字段。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleEditorTestMacros::class)
    private fun onToggleEditorTestMacros() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val nextTest = editor.test.copy(showMacros = !editor.test.showMacros)
        state.copy(editor = editor.copy(test = nextTest)).setup()
    }

    /**
     * 更新单规则实时测试中的模拟宏变量并重算结果。
     *
     * @param intent 单条脚本测试时使用的宏变量值。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeEditorTestMacros::class)
    private fun onChangeEditorTestMacros(intent: RegexScriptUiIntent.ChangeEditorTestMacros) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val nextTest = editor.test.copy(
            userMacro = intent.user,
            charMacro = intent.character,
            groupMacro = intent.group,
        )
        val updatedEditor = editor.copy(test = nextTest)
        state.copy(editor = updatedEditor).setup()
        scheduleSingleScriptTest(updatedEditor.draft, nextTest)
    }

    /** 校验并保存脚本草稿；若字段不合法则就地标红提示，不关闭编辑器。 */
    @UiIntentObserver(RegexScriptUiIntent.SaveDraft::class)
    private suspend fun onSaveDraft() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val editor = state.editor ?: return
        val validation = validateDraft(editor.draft)
        if (validation.hasError) {
            state.copy(
                editor = editor.copy(validation = validation, showRequiredErrors = true),
            ).setup()
            return
        }
        val script = editor.draft.toScript()
        val target = state.targetOrNull() ?: return
        // 旧条目通过本地行号定位，外部脚本 ID 允许重复。
        val saved = mutateScripts(target) { current ->
            current.toMutableList().apply {
                val index = indexOfFirst { regexScript -> regexScript.rowId == script.rowId }
                if (index < 0) add(script) else this[index] = script
            }
        }
        // 提交失败时保留草稿、校验结果和实时测试，用户可以继续编辑或重试。
        if (!saved) return
        mSingleTestJob?.cancel()
        getOrNull<RegexScriptUiState.Normal>()
            ?.takeIf { it.targetOrNull() == target }
            ?.copy(editor = null, dialogState = RegexScriptDialogState.None)
            ?.setup()
    }

    /** 确认放弃全屏编辑器内尚未保存的脚本草稿。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmDiscardEditor::class)
    private fun onConfirmDiscardEditor() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        mSingleTestJob?.cancel()
        state.copy(editor = null, dialogState = RegexScriptDialogState.None).setup()
    }

    /** 打开整组或当前草稿生效链的独立链路调试器。 */
    @UiIntentObserver(RegexScriptUiIntent.OpenDebugger::class)
    private fun onOpenDebugger() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        // 群聊默认预选首位已授权带组的成员作为发言者，减少打开后直接运行却未命中角色规则的困惑。
        val defaultSpeaker = if (state.group == null &&
            state.settings?.target?.type == RegexOwnerType.Group
        ) {
            state.settings.characters
                .firstOrNull { it.authorized && it.groupId != null }
                ?.id
                ?: state.settings.characters.firstOrNull()?.id
        } else {
            null
        }
        state.copy(
            debugger = RegexDebuggerState(
                input = mLastDebuggerInput,
                placement = RegexPlacement.AiResponse,
                mode = RegexExecutionMode.Markdown,
                options = RegexTestOptions(speaker = defaultSpeaker),
            ),
        ).setup()
    }

    /** 关闭独立链路调试器。 */
    @UiIntentObserver(RegexScriptUiIntent.CloseDebugger::class)
    private fun onCloseDebugger() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(debugger = null).setup()
    }

    /**
     * 更新链路调试器测试输入文本。
     *
     * @param intent 供完整脚本链处理的原始文本。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeDebuggerInput::class)
    private fun onChangeDebuggerInput(intent: RegexScriptUiIntent.ChangeDebuggerInput) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val debugger = state.debugger ?: return
        if (debugger.input == intent.value) return
        mLastDebuggerInput = intent.value
        state.copy(debugger = debugger.copy(input = intent.value, result = null)).setup()
    }

    /**
     * 切换链路调试器模拟的作用位置。
     *
     * @param intent 本次模拟的消息作用位置。
     */
    @UiIntentObserver(RegexScriptUiIntent.SelectDebuggerPlacement::class)
    private fun onSelectDebuggerPlacement(intent: RegexScriptUiIntent.SelectDebuggerPlacement) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val debugger = state.debugger ?: return
        if (debugger.placement == intent.placement) return
        state.copy(debugger = debugger.copy(placement = intent.placement, result = null)).setup()
    }

    /**
     * 切换链路调试器模拟的执行阶段。
     *
     * @param intent 本次模拟的正则执行阶段。
     */
    @UiIntentObserver(RegexScriptUiIntent.SelectDebuggerMode::class)
    private fun onSelectDebuggerMode(intent: RegexScriptUiIntent.SelectDebuggerMode) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val debugger = state.debugger ?: return
        if (debugger.mode == intent.mode) return
        state.copy(debugger = debugger.copy(mode = intent.mode, result = null)).setup()
    }

    /**
     * 更新链路调试器的深度、发言者与宏上下文参数。
     *
     * @param intent 本次调试使用的消息深度、发言者与宏参数。
     */
    @UiIntentObserver(RegexScriptUiIntent.ChangeDebuggerOptions::class)
    private fun onChangeDebuggerOptions(intent: RegexScriptUiIntent.ChangeDebuggerOptions) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val debugger = state.debugger ?: return
        if (debugger.options == intent.options) return
        state.copy(debugger = debugger.copy(options = intent.options, result = null)).setup()
    }

    /** 折叠或展开链路调试器的高级上下文参数区。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleDebuggerAdvanced::class)
    private fun onToggleDebuggerAdvanced() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val debugger = state.debugger ?: return
        state.copy(
            debugger = debugger.copy(advancedExpanded = !debugger.advancedExpanded),
        ).setup()
    }

    /** 按当前组脚本或当前会话未保存草稿执行链路调试并生成结构化追踪报告。 */
    @UiIntentObserver(RegexScriptUiIntent.RunDebugger::class)
    private suspend fun onRunDebugger() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val debugger = state.debugger ?: return
        if (debugger.isRunning) return
        val options = debugger.options
        // 校验深度输入必须为空或合法整数。
        if (options.depth.isNotBlank() && options.depth.toIntOrNull() == null) {
            state.copy(debugger = debugger.copy(result = null)).setup()
            AppViewEvent.PopupToastMessageByResId(R.string.regex_depth_invalid).tryEmit()
            return
        }
        state.copy(debugger = debugger.copy(isRunning = true, result = null)).setup()
        // 读取生效链失败或请求条件改变时，不展示旧结果。
        val result = runOperation {
            withContext(Dispatchers.Default) { executeDebuggerChain(state, debugger) }
        }
        val latest = getOrNull<RegexScriptUiState.Normal>() ?: return
        val current = latest.debugger ?: return
        if (!current.isRunning) return
        val sameRequest =
            current.input == debugger.input && current.placement == debugger.placement &&
                current.mode == debugger.mode && current.options == options && latest.group == state.group &&
                latest.scripts == state.scripts && latest.chosen == state.chosen
        latest.copy(
            debugger = current.copy(result = result.takeIf { sameRequest }, isRunning = false),
        ).setup()
    }

    /** 复制链路调试器最终输出文本到系统剪贴板。 */
    @UiIntentObserver(RegexScriptUiIntent.CopyDebuggerOutput::class)
    private fun onCopyDebuggerOutput() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val text = state.debugger?.result?.finalText ?: return
        RegexScriptViewEvent.CopyText(text).tryEmit()
    }

    /** 关闭当前弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(dialogState = RegexScriptDialogState.None).setup()
    }

    /** 触发系统文件选择器导入正则脚本 JSON 文件。 */
    @UiIntentObserver(RegexScriptUiIntent.ImportClick::class)
    private fun onImportClick() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress) return
        RegexScriptViewEvent.OpenImporter.tryEmit()
    }

    /** 解析外部 JSON 文件并展示预检统计与导入目标弹窗，自动按文件名预填新组名。 */
    @UiIntentObserver(RegexScriptUiIntent.ImportJson::class)
    private fun onImportJson(intent: RegexScriptUiIntent.ImportJson) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress || mTransferJob?.isActive == true) return
        val token = Any()
        mTransferToken = token
        state.copy(transferInProgress = true).setup()
        mTransferJob = viewModelScope.launch {
            try {
                // 在 IO 线程解析 URI 对应的 JSON 并提取文件名作为默认组名。
                val (result, displayName) = withContext(Dispatchers.IO) {
                    mRepository.importResultFromUri(intent.uri) to
                        mRepository.readImportDisplayName(intent.uri)
                }
                val imported = when (result) {
                    is RegexImportResult.Success -> result.scripts
                    RegexImportResult.SillyTavernPresetDetected -> {
                        AppViewEvent.PopupToastMessageByResId(R.string.regex_preset_detected)
                            .tryEmit()
                        return@launch
                    }

                    RegexImportResult.InvalidFormat -> {
                        AppViewEvent.PopupToastMessageByResId(R.string.regex_import_failed)
                            .tryEmit()
                        return@launch
                    }
                }
                // 默认新建独立组，不因当前页面自动扩大作用域到全局。
                mImport = imported
                val stats = withContext(Dispatchers.Default) { computeImportStats(result) }
                val latest = getOrNull<RegexScriptUiState.Normal>() ?: return@launch
                latest.copy(
                    dialogState = RegexScriptDialogState.GroupForm(
                        action = GroupAction.Import,
                        name = displayName ?: mContext.getString(R.string.regex_new_group),
                        stats = stats,
                        bindAfterConfirm = latest.group == null && latest.settings != null,
                    ),
                ).setup()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                AppViewEvent.PopupToastMessageByResId(R.string.regex_import_failed).tryEmit()
            } finally {
                finishTransfer(token)
            }
        }
    }

    /** 触发系统文档创建器导出当前组或已勾选脚本。 */
    @UiIntentObserver(RegexScriptUiIntent.ExportClick::class)
    private fun onExportClick() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress || mPendingExport != null) return
        val selected = state.selected
        val scripts = state.scripts.filter { selected.isEmpty() || it.rowId in selected }
        if (selected.isNotEmpty() && scripts.size != selected.size) {
            AppViewEvent.PopupToastMessageByResId(R.string.regex_export_failed).tryEmit()
            return
        }
        mPendingExport = PendingExport(scripts = scripts, single = selected.size == 1)
        val rawName = state.group?.name?.trim()?.takeIf { it.isNotBlank() } ?: "regex"
        val safeName = rawName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        // 选择器事件未入队时不会有回调，释放快照以允许再次点击。
        if (!RegexScriptViewEvent.OpenExporter("$safeName.json").tryEmit()) {
            mPendingExport = null
        }
    }

    /** 将当前组或选中脚本序列化为酒馆兼容 JSON 并写入目标 URI。 */
    @UiIntentObserver(RegexScriptUiIntent.ExportJson::class)
    private fun onExportJson(intent: RegexScriptUiIntent.ExportJson) {
        // 取消也要消费快照，进程重建后不能用尚未加载的列表代替原选择。
        val pending = mPendingExport
        mPendingExport = null
        val uri = intent.uri ?: return
        if (pending == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.regex_export_failed).tryEmit()
            return
        }
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress || mTransferJob?.isActive == true) return
        val token = Any()
        mTransferToken = token
        state.copy(transferInProgress = true).setup()
        mTransferJob = viewModelScope.launch {
            try {
                // 单选导出单个酒馆对象，整组或多选导出有序数组。
                withContext(Dispatchers.IO) {
                    mRepository.exportToUri(uri, pending.scripts, single = pending.single)
                }
                AppViewEvent.PopupToastMessageByResId(R.string.regex_export_success).tryEmit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                AppViewEvent.PopupToastMessageByResId(R.string.regex_export_failed).tryEmit()
            } finally {
                finishTransfer(token)
            }
        }
    }

    /** 打开全屏编辑器并初始化草稿校验与历史测试样例。 */
    private fun openEditor(
        state: RegexScriptUiState.Normal,
        draft: RegexScriptDraft,
        isCreate: Boolean,
    ) {
        // 切换脚本前取消旧草稿的试跑，避免迟到的结果写入新编辑器。
        mSingleTestJob?.cancel()
        val editorState = RegexScriptEditorState(
            draft = draft,
            originalDraft = draft,
            isCreate = isCreate,
            validation = validateDraft(draft),
            showRequiredErrors = false,
            test = RegexSingleTestState(
                expanded = false,
                input = mLastEditorTestInput,
            ),
        )
        // 编辑器与操作弹窗互斥，切换时一起收起弹窗。
        state.copy(
            editor = editorState,
            dialogState = RegexScriptDialogState.None,
        ).setup()
    }

    /** 防抖执行编辑器内单条脚本实时试跑，不落库且不受禁用或阶段限制干扰。 */
    private fun scheduleSingleScriptTest(
        draft: RegexScriptDraft,
        test: RegexSingleTestState,
        immediate: Boolean = false,
    ) {
        // 连续输入只保留最后一次试跑，手动测试跳过等待。
        mSingleTestJob?.cancel()
        mSingleTestJob = viewModelScope.launch {
            if (!immediate) delay(SINGLE_TEST_DEBOUNCE_MS)
            // 在后台执行匹配和替换，避免长输入阻塞编辑。
            val evaluated = withContext(Dispatchers.Default) {
                evaluateSingleScript(draft, test)
            }
            // 只向仍在展开且草稿未变的测试区回写。
            val latest = getOrNull<RegexScriptUiState.Normal>() ?: return@launch
            val editor = latest.editor ?: return@launch
            if (editor.draft != draft || !editor.test.expanded) return@launch
            latest.copy(
                editor = editor.copy(
                    test = editor.test.copy(
                        output = evaluated.first,
                        status = evaluated.second,
                    ),
                ),
            ).setup()
        }
    }

    /** 在沙盒中单独试跑正在编辑的脚本表达式，即时反馈匹配、替换和错误状态。 */
    private fun evaluateSingleScript(
        draft: RegexScriptDraft,
        test: RegexSingleTestState,
    ): Pair<String, RegexSingleTestStatus> {
        if (test.input.isEmpty() || draft.findRegex.isBlank()) {
            return "" to RegexSingleTestStatus.Idle
        }
        val macros = RegexScriptRuntime.macros(
            userName = test.userMacro,
            characterName = test.charMacro,
            groupNames = test.groupMacro,
        )
        // 推理规则即使面对没有思考块的输入也要按分区执行，避免误匹配正文。
        val split = draft.placements.any {
            it == RegexPlacement.AiResponse.value || it == RegexPlacement.Reasoning.value
        }
        val bodyPlacement = if (RegexPlacement.UserInput.value in draft.placements &&
            RegexPlacement.AiResponse.value !in draft.placements
        ) RegexPlacement.UserInput else RegexPlacement.AiResponse
        val sandboxScript = draft.toScript().copy(
            disabled = false,
            placement = if (split) draft.placements.toList() else listOf(RegexPlacement.AiResponse.value),
            markdownOnly = true,
            promptOnly = false,
            minDepth = null,
            maxDepth = null,
        )
        if (mEngine.validate(sandboxScript, macros) != null) {
            return "" to RegexSingleTestStatus.InvalidPattern
        }
        // 沙盒只使用样例宏，不读写宿主消息。
        val scripts = listOf(ScopedRegexScript(sandboxScript, RegexScriptScope.Global))
        val result = if (split) {
            mRuntime.executeDisplayMessage(
                input = test.input,
                scripts = scripts,
                macros = macros,
                bodyPlacement = bodyPlacement,
            )
        } else {
            mRuntime.execute(
                input = test.input, scripts = scripts, placement = RegexPlacement.AiResponse,
                mode = RegexExecutionMode.Markdown, macros = macros,
            )
        }
        return when {
            result.errors.isNotEmpty() -> "" to RegexSingleTestStatus.InvalidPattern
            result.hits.isEmpty() -> result.text to RegexSingleTestStatus.NoMatch
            result.text.isEmpty() -> "" to RegexSingleTestStatus.EmptyResult
            result.hits.any { it.changed } -> result.text to RegexSingleTestStatus.Changed
            else -> result.text to RegexSingleTestStatus.MatchedUnchanged
        }
    }

    /** 执行整组或会话草稿生效链的逐步调试并收集耗时与变更信息。 */
    private suspend fun executeDebuggerChain(
        state: RegexScriptUiState.Normal,
        debugger: RegexDebuggerState,
    ): RegexDebugResult {
        val story = state.group == null && state.settings?.target?.type == RegexOwnerType.Story
        // 故事关闭总开关或选择不支持的事件阶段时直接返回明确说明。
        if (story) {
            if (!state.enabled) {
                return RegexDebugResult(
                    finalText = debugger.input,
                    changed = false,
                    steps = emptyList(),
                    noticeResId = R.string.regex_story_disabled_notice,
                )
            }
            val supported = when (debugger.placement) {
                RegexPlacement.AiResponse -> debugger.mode != RegexExecutionMode.Prompt
                RegexPlacement.UserInput, RegexPlacement.WorldInfo ->
                    debugger.mode == RegexExecutionMode.Prompt

                else -> false
            }
            if (debugger.options.editing || !supported) {
                return RegexDebugResult(
                    finalText = debugger.input,
                    changed = false,
                    steps = emptyList(),
                    noticeResId = R.string.regex_story_test,
                )
            }
        }
        val scripts = resolveDebuggerScripts(state, debugger)
        val context = RegexExecutionContext(
            placement = debugger.placement,
            mode = debugger.mode,
            isEdit = debugger.options.editing,
            depth = debugger.options.depth.toIntOrNull(),
            macros = RegexScriptRuntime.macros(
                userName = debugger.options.user,
                characterName = debugger.options.character,
                groupNames = debugger.options.group,
            ),
        )
        // 故事续写使用已清洗的正文，聊天展示中的用户输入和 AI 回复才共享推理分区。
        val chatMessage = context.placement == RegexPlacement.AiResponse ||
            (context.placement == RegexPlacement.UserInput && context.mode == RegexExecutionMode.Markdown)
        val trace = mRuntime.trace(
            input = debugger.input, scripts = scripts, context = context,
            splitReasoning = !story && chatMessage,
        )
        // 多个分区的结果合并成一行，任一分区发生修改都需要提示。
        val steps = trace.map { step ->
            val status = when {
                step.skip != null -> RegexDebugStepStatus.Skipped
                step.result.errors.isNotEmpty() -> RegexDebugStepStatus.Error
                step.result.hits.isEmpty() -> RegexDebugStepStatus.NoMatch
                step.result.hits.any { it.changed } -> RegexDebugStepStatus.Changed
                else -> RegexDebugStepStatus.Matched
            }
            RegexDebugStep(
                groupId = step.scoped.groupId,
                groupName = step.scoped.ownerName,
                sources = step.scoped.sources,
                scriptName = step.scoped.script.scriptName,
                status = status,
                skipReason = step.skip,
                elapsedMicros = step.elapsedMicros,
                outputAfter = step.result.text,
            )
        }
        val currentText = steps.lastOrNull()?.outputAfter ?: debugger.input
        return RegexDebugResult(
            finalText = currentText,
            changed = currentText != debugger.input,
            steps = steps,
        )
    }

    /** 解析链路调试器要运行的脚本链；会话设置页直接预览当前草稿而非旧库值。 */
    private suspend fun resolveDebuggerScripts(
        state: RegexScriptUiState.Normal,
        debugger: RegexDebuggerState,
    ): List<ScopedRegexScript> {
        // 单组调试按编辑列表的当前顺序运行，不附加宿主的自动来源。
        val group = state.group
        if (group != null) {
            return state.scripts.map { script ->
                ScopedRegexScript(
                    script = script,
                    scope = requireNotNull(state.targetOrNull()).scope,
                    groupId = group.id,
                    ownerName = group.name,
                )
            }
        }
        // 宿主调试采用未保存的选择和开关，与当前设置预览保持一致。
        val settings = state.settings ?: return emptyList()
        val snapshot = mRepository.previewSnapshot(settings, state.chosen, state.enabled)
        return when (settings.target.type) {
            RegexOwnerType.Chat -> snapshot.forSpeaker(snapshot.characters.keys.singleOrNull())
            RegexOwnerType.Group -> snapshot.forSpeaker(
                debugger.options.speaker.takeIf { debugger.usesGroupSpeaker },
            )

            RegexOwnerType.Story -> {
                // 故事根据原始测试文本激活角色，替换后的内容不参与选人。
                val candidates = mStories.getStoryCharacterCandidates(settings.target.id)
                val activeCharacterIds = mActivator.activate(candidates, debugger.input)
                    .map { activated -> activated.candidate.character.id }
                snapshot.resolve(activeCharacterIds)
            }

            else -> emptyList()
        }
    }

    /** 校验各必填字段、深度范围和正则语法，精确映射到对应字段错误槽。 */
    private fun validateDraft(draft: RegexScriptDraft): RegexDraftValidation {
        // 独立收集各字段的错误，便于编辑器同时标注多处输入问题。
        val nameError = if (draft.scriptName.isBlank()) {
            mContext.getString(R.string.regex_name_required)
        } else {
            null
        }
        val placementError = if (draft.placements.isEmpty()) {
            mContext.getString(R.string.regex_placement_required)
        } else {
            null
        }
        // 空白深度表示不限制，非空值需能解析且上下界顺序有效。
        val minDepth = draft.minDepth.trim().takeIf { it.isNotEmpty() }
        val maxDepth = draft.maxDepth.trim().takeIf { it.isNotEmpty() }
        val minInt = minDepth?.toIntOrNull()
        val maxInt = maxDepth?.toIntOrNull()
        val depthInvalid = (minDepth != null && minInt == null) ||
            (maxDepth != null && maxInt == null) ||
            (minInt != null && maxInt != null && minInt > maxInt)
        val depthError = if (depthInvalid) {
            mContext.getString(R.string.regex_depth_invalid)
        } else {
            null
        }
        // 与正式执行复用同一个编译器，避免编辑器接受无法执行的表达式。
        // 非空字母样本使紧跟宏的量词仍有匹配对象，禁用宏时按原文校验。
        val validationMacros = if (draft.substituteRegex == RegexFindMacroMode.Disabled.value) {
            emptyMap()
        } else RegexScriptRuntime.macros(
            userName = "User", characterName = "Char", userDescription = "Persona",
            scenario = "Scenario", groupNames = "Group",
        )
        val findRegexError = when {
            draft.findRegex.isBlank() -> mContext.getString(R.string.regex_find_required)
            mEngine.validate(draft.toScript(), validationMacros) != null ->
                mContext.getString(R.string.regex_pattern_invalid)

            else -> null
        }
        return RegexDraftValidation(
            nameError = nameError,
            findRegexError = findRegexError,
            placementError = placementError,
            depthError = depthError,
        )
    }

    /** 计算导入文件预检的结构化分类数量。 */
    private fun computeImportStats(result: RegexImportResult.Success): RegexImportStats {
        var enabledCount = 0
        var disabledCount = 0
        var inactiveCount = 0
        var macroCount = 0
        var invalidPatternCount = 0
        // 各项互斥统计，含查找宏的规则等到实际上下文可用时再校验。
        result.scripts.forEach { script ->
            when {
                script.disabled -> disabledCount += 1
                script.placement.none { it > 0 && RegexPlacement.fromValue(it) != null } ->
                    inactiveCount += 1

                script.substituteRegex != 0 && "{{" in script.findRegex -> macroCount += 1
                mEngine.validate(script) != null -> invalidPatternCount += 1
                else -> enabledCount += 1
            }
        }
        // 把无法解码的条目与已导入但暂时不能运行的规则分开提示。
        return RegexImportStats(
            enabledCount = enabledCount,
            disabledCount = disabledCount,
            inactiveCount = inactiveCount,
            macroCount = macroCount,
            invalidPatternCount = invalidPatternCount,
            invalidEntryCount = result.invalid,
        )
    }

    /** 在宿主配置模式新建或复制组后更新本地选中草稿。 */
    private fun applyNewGroupSelection(
        state: RegexScriptUiState.Normal,
        groupId: Long,
    ): List<Long> = if (state.isSingleBinding) {
        listOf(groupId)
    } else {
        (state.chosen + groupId).distinct()
    }

    /** 重新读取目录与目标组脚本，计算重名消歧集合并同步筛选列表。 */
    private suspend fun RegexScriptUiState.Normal.refresh(
        groupId: Long?,
    ): RegexScriptUiState.Normal {
        // 目标可能被其他窗口删除，必须先核对目录再替换编辑基线。
        val items = mRepository.catalog()
        val info = groupId?.let { key ->
            items.singleOrNull { it.id == key } ?: throw RegexConflictException()
        }
        mExpected = groupId?.let { mRepository.getScripts(scriptTarget(it)) }.orEmpty()
        // 同名消歧只针对普通组，保持全局入口独立。
        val duplicateNames = items.drop(1)
            .groupingBy { it.name }
            .eachCount()
            .filterValues { count -> count > 1 }
            .keys
        return copy(
            groups = items,
            duplicateGroupNames = duplicateNames,
            group = info,
            scripts = mExpected,
            selected = emptySet(),
            selectionMode = false,
            chosen = chosen.filter { key -> items.any { it.id == key } },
            dialogState = RegexScriptDialogState.None,
        ).applyGroupFilter().applyScriptFilter()
    }

    /** 按搜索关键词过滤目录列表，全局组始终保留。 */
    private fun RegexScriptUiState.Normal.applyGroupFilter(): RegexScriptUiState.Normal {
        val keyword = query.trim()
        val filtered = if (keyword.isEmpty()) {
            groups
        } else {
            groups.filter { item ->
                item.id == 0L ||
                    item.name.contains(keyword, ignoreCase = true) ||
                    item.id.toString() == keyword
            }
        }
        return copy(visibleGroups = filtered)
    }

    /** 按搜索词与启停状态筛选组内脚本。 */
    private fun RegexScriptUiState.Normal.applyScriptFilter(): RegexScriptUiState.Normal {
        val keyword = scriptQuery.trim()
        val filtered = scripts.filter { script ->
            val matchesFilter = when (scriptFilter) {
                RegexScriptFilter.All -> true
                RegexScriptFilter.Enabled -> !script.disabled
                RegexScriptFilter.Disabled -> script.disabled
            }
            val matchesKeyword = keyword.isEmpty() ||
                script.scriptName.contains(keyword, ignoreCase = true) ||
                script.findRegex.contains(keyword, ignoreCase = true) ||
                script.replaceString.contains(keyword, ignoreCase = true)
            matchesFilter && matchesKeyword
        }
        return copy(visibleScripts = filtered)
    }

    /**
     * 按当前快照提交改动，成功后同步已保存列表和筛选状态。
     *
     * @param target 当前编辑的组。
     * @param transform 在事务内应用的脚本变换。
     * @return 写入是否成功，只有成功时才可清除草稿或选择。
     */
    private suspend fun mutateScripts(
        target: RegexScriptTarget,
        transform: (List<RegexScript>) -> List<RegexScript>,
    ): Boolean {
        val scripts = runOperation(R.string.regex_save_failed) {
            mRepository.updateScripts(target, mExpected, transform)
        } ?: return false
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return false
        if (state.targetOrNull() != target) return false
        mExpected = scripts
        state.copy(
            scripts = scripts,
            selected = state.selected.intersect(scripts.map { it.rowId }.toSet()),
        ).applyScriptFilter().setup()
        return true
    }

    /**
     * 区分需要重新加载的快照冲突和可重试的操作失败，不丢弃正在编辑的内容。
     *
     * @param failureRes 非冲突异常的本地化提示。
     * @param action 当前页面操作。
     * @return 成功时返回操作结果，失败并提示后返回空值。
     */
    private suspend fun <T : Any> runOperation(
        @StringRes failureRes: Int = R.string.regex_operation_failed,
        action: suspend () -> T,
    ): T? {
        // 取消由上层协程处理，只有明确的并发冲突需要用户重新打开页面。
        val message = try {
            return action()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: RegexConflictException) {
            R.string.regex_conflict
        } catch (_: Exception) {
            failureRes
        }
        AppViewEvent.PopupToastMessageByResId(message).tryEmit()
        // 只有首次加载失败时没有可恢复的页面，已打开的编辑器由用户决定是否放弃。
        if (isStateOf<RegexScriptUiState.None>()) finishPage(uiStateFlow.value)
        return null
    }

    /** 取消挂起任务并发布终态，保持关闭前最后一帧画面。 */
    private fun finishPage(previous: RegexScriptUiState) {
        mTransferJob?.cancel()
        mSingleTestJob?.cancel()
        RegexScriptUiState.finished(previous).setup()
    }

    /** 仅由当前传输任务清理进度，避免覆盖已结束页面状态。 */
    private fun finishTransfer(token: Any) {
        if (mTransferToken !== token) return
        mTransferToken = null
        mTransferJob = null
        getOrNull<RegexScriptUiState.Normal>()
            ?.copy(transferInProgress = false)
            ?.setup()
    }

    private companion object {
        const val SINGLE_TEST_DEBOUNCE_MS = 120L
    }
}
