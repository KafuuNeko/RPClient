package me.kafuuneko.rpclient.feature.regexscript

import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexSkip
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.story.StoryCharacterActivator
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import me.kafuuneko.rpclient.feature.regexscript.presentation.GroupAction
import me.kafuuneko.rpclient.feature.regexscript.presentation.scriptTarget
import android.content.Context
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.regexscript.model.RegexScriptDraft
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptDialogState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiIntent
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptUiState
import me.kafuuneko.rpclient.feature.regexscript.presentation.RegexScriptViewEvent
import me.kafuuneko.rpclient.feature.regexscript.presentation.targetOrNull
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.regex.RegexExecutionContext
import me.kafuuneko.rpclient.libs.regex.RegexImportResult
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptEngine
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.util.UUID

/**
 * 正则表达式脚本（Regex Script）管理页状态持有者。
 *
 * 核心职责：
 * - 管理全局条目、普通组和选择草稿；
 * - 维护角色脚本执行授权开关；
 * - 提供正则脚本的增删改查、克隆复制、启用/停用与零延迟内存拖拽重排；
 * - 提供正则表达式实时编译校验与即时沙盒测试执行；
 * - 调度正则脚本的 JSON 格式批量导入导出与 ID 冲突自动修正。
 */
class RegexScriptViewModel :
    CoreViewModelWithEvent<RegexScriptUiIntent, RegexScriptUiState>(
        RegexScriptUiState.None
    ), KoinComponent {


    /** Regex 持久化、角色扩展字段及授权状态的统一入口。 */
    private val mRepository by inject<RegexScriptRepository>()

    /** 编辑校验和测试模式共用的纯执行引擎。 */
    private val mEngine by inject<RegexScriptEngine>()

    /** 仅用于 ContentResolver 和本地化错误文案。 */
    private val mContext by inject<Context>()
    private var mTransferJob: Job? = null
    private var mTransferToken: Any? = null

    private val mStories by inject<StoryRepository>()
    private val mActivator by inject<StoryCharacterActivator>()
    private var mExpected = emptyList<RegexScript>()
    private var mImport = emptyList<RegexScript>()

    /** 加载管理页或来自编辑页的选择草稿，缺失目标不能转为全局。 */
    @UiIntentObserver(RegexScriptUiIntent.Init::class)
    private suspend fun onInit(intent: RegexScriptUiIntent.Init) {
        if (!isStateOf<RegexScriptUiState.None>()) return
        transaction {
            val settings = intent.target?.let { mRepository.settings(it) }
            val state = RegexScriptUiState.Normal(
                settings = settings, chosen = settings?.ids.orEmpty(),
                enabled = settings?.enabled ?: AppModel.streamRegexEnabled,
                testMode = if (settings?.target?.type == RegexOwnerType.Story) RegexExecutionMode.Prompt else RegexExecutionMode.Source
            )
            state.refresh(null).setup()
        }
    }

    /** 返回列表保留选择草稿，退出页面放弃尚未保存的绑定改动。 */
    @UiIntentObserver(RegexScriptUiIntent.Back::class)
    private suspend fun onBack() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.group != null) transaction { state.refresh(null).setup() }
        else {
            mTransferJob?.cancel()
            RegexScriptUiState.finished(state).setup()
        }
    }

    /** 打开明确选择的组。 */
    @UiIntentObserver(RegexScriptUiIntent.OpenGroup::class)
    private suspend fun onOpenGroup(intent: RegexScriptUiIntent.OpenGroup) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        transaction { state.refresh(intent.id).setup() }
    }

    /** 过滤普通组，保留全局入口。 */
    @UiIntentObserver(RegexScriptUiIntent.Search::class)
    private fun onSearch(intent: RegexScriptUiIntent.Search) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(query = intent.query).filterGroups().setup()
    }

    private fun RegexScriptUiState.Normal.filterGroups() = copy(
        visibleGroups = groups.filter {
            it.id == 0L || it.name.contains(
                query.trim(),
                ignoreCase = true
            ) || it.id.toString() == query.trim()
        }
    )

    private suspend fun RegexScriptUiState.Normal.refresh(id: Long?): RegexScriptUiState.Normal {
        val items = mRepository.catalog()
        val info = id?.let { key -> items.single { it.id == key } }
        mExpected = id?.let { mRepository.getScripts(scriptTarget(it)) }.orEmpty()
        return copy(
            groups = items, group = info, scripts = mExpected, selected = emptySet(),
            chosen = chosen.filter { key -> items.any { it.id == key } },
            testOutput = "", dialogState = RegexScriptDialogState.None
        ).filterGroups()
    }

    /** 管理动作先显示目标和影响范围。 */
    @UiIntentObserver(RegexScriptUiIntent.Manage::class)
    private fun onManage(intent: RegexScriptUiIntent.Manage) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(
            dialogState = RegexScriptDialogState.GroupForm(
                intent.action,
                intent.group,
                intent.group?.name.orEmpty()
            )
        ).setup()
    }

    /** 目标和名称在确认前只保存在弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.ChangeGroupForm::class)
    private fun onChangeGroupForm(intent: RegexScriptUiIntent.ChangeGroupForm) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(dialogState = intent.form).setup()
    }

    /** 确认建组、删除、跨组移动和导入，成功后重新读取列表。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmGroup::class)
    private suspend fun onConfirmGroup() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val form = state.dialogState as? RegexScriptDialogState.GroupForm ?: return
        transaction {
            val group = form.group
            var next = state.group?.id
            when (form.action) {
                GroupAction.Create -> next = mRepository.create(form.name)
                GroupAction.Rename -> mRepository.rename(requireNotNull(group), form.name)
                GroupAction.Copy -> next =
                    mRepository.duplicate(requireNotNull(group).id, form.name)

                GroupAction.Delete -> mRepository.delete(requireNotNull(group))
                GroupAction.Import -> {
                    // 没有明确指定作用域时始终导入新组。
                    val id = form.destination
                    if (id == null) next = mRepository.create(form.name, mImport)
                    else {
                        mRepository.updateScripts(scriptTarget(id)) { it + mImport }
                        next = id
                    }
                    mImport = emptyList()
                }

                GroupAction.Move, GroupAction.CopyEntries -> {
                    val target = scriptTarget(requireNotNull(form.destination))
                    mRepository.transfer(
                        requireNotNull(state.targetOrNull()), target, mExpected, state.selected,
                        move = form.action == GroupAction.Move
                    )
                }
            }
            state.refresh(next).setup()
        }
    }

    /** 单选换绑撤销勾选，附加组按用户选择次序追加。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleGroup::class)
    private fun onToggleGroup(intent: RegexScriptUiIntent.ToggleGroup) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val type = state.settings?.target?.type ?: return
        val single = type == RegexOwnerType.Character || type == RegexOwnerType.Preset
        val chosen = when {
            intent.id in state.chosen -> state.chosen - intent.id
            single -> listOf(intent.id)
            else -> state.chosen + intent.id
        }
        state.copy(chosen = chosen, enabled = type != RegexOwnerType.Character && state.enabled)
            .setup()
    }

    /** 管理页调整目录顺序，选择页仅调整草稿执行顺序。 */
    @UiIntentObserver(RegexScriptUiIntent.ShiftGroup::class)
    private suspend fun onShiftGroup(intent: RegexScriptUiIntent.ShiftGroup) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val ids = (if (state.settings == null) state.groups.drop(1)
            .map { it.id } else state.chosen).toMutableList()
        val from = ids.indexOf(intent.id)
        val to = from + intent.offset
        if (from < 0 || to !in ids.indices) return
        ids.add(to, ids.removeAt(from))
        if (state.settings != null) state.copy(chosen = ids).setup()
        else transaction {
            mRepository.reorder(ids)
            state.refresh(null).setup()
        }
    }

    /** 跨组操作和导出统一使用本地行号。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleScriptSelection::class)
    private fun onToggleScriptSelection(intent: RegexScriptUiIntent.ToggleScriptSelection) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val ids = state.selected
        state.copy(selected = if (intent.id in ids) ids - intent.id else ids + intent.id).setup()
    }

    /** 首页开关是显示偏好；设置页开关属于待确认的故事或角色草稿。 */
    @UiIntentObserver(RegexScriptUiIntent.SetEnabled::class)
    private fun onSetEnabled(intent: RegexScriptUiIntent.SetEnabled) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.settings == null) AppModel.streamRegexEnabled = intent.enabled
        state.copy(enabled = intent.enabled).setup()
    }

    /** 确认保存当前对象的绑定或有序附加组。 */
    @UiIntentObserver(RegexScriptUiIntent.SaveSelection::class)
    private suspend fun onSaveSelection() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val settings = state.settings ?: return
        transaction {
            mRepository.save(settings, state.chosen, state.enabled)
            RegexScriptUiState.finished(state).setup()
        }
    }

    /** 并发编辑冲突不覆盖数据库，再次进入时读取最新值。 */
    private suspend fun transaction(action: suspend () -> Unit) {
        try {
            action()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            AppViewEvent.PopupToastMessageByResId(R.string.regex_conflict).tryEmit()
            RegexScriptUiState.finished(uiStateFlow.value).setup()
        }
    }

    /** 创建带即时校验结果的空白脚本草稿并弹出编辑器。 */
    @UiIntentObserver(RegexScriptUiIntent.CreateScript::class)
    private fun onCreateScript() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.targetOrNull() == null) return
        val draft = RegexScriptDraft(id = UUID.randomUUID().toString())
        state.copy(
            dialogState = RegexScriptDialogState.Editor(
                draft = draft,
                validationError = validate(draft),
            ),
        ).setup()
    }

    /** 打开指定脚本的编辑弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.EditScript::class)
    private fun onEditScript(intent: RegexScriptUiIntent.EditScript) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val script = state.scripts.firstOrNull { it.rowId == intent.scriptId } ?: return
        state.copy(dialogState = RegexScriptDialogState.Editor(RegexScriptDraft.from(script)))
            .setup()
    }

    /** 复制脚本并生成新 ID，同时保留未知 JSON 扩展字段。 */
    @UiIntentObserver(RegexScriptUiIntent.CopyScript::class)
    private suspend fun onCopyScript(intent: RegexScriptUiIntent.CopyScript) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        mutateScripts(target) { current ->
            val source = current.firstOrNull { regexScript -> regexScript.rowId == intent.scriptId }
                ?: return@mutateScripts current
            current + source.copy(
                rowId = 0,
                id = UUID.randomUUID().toString(),
                scriptName = source.scriptName + " " + mContext.getString(R.string.copy),
            )
        }
    }

    /** 点击删除脚本，弹出二次确认弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.DeleteScriptClick::class)
    private fun onDeleteScriptClick(intent: RegexScriptUiIntent.DeleteScriptClick) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val script = state.scripts.firstOrNull { it.rowId == intent.scriptId } ?: return
        state.copy(
            dialogState = RegexScriptDialogState.DeleteConfirm(
                script.rowId,
                script.scriptName
            )
        )
            .setup()
    }

    /** 用户确认删除脚本，从存储库中移除。 */
    @UiIntentObserver(RegexScriptUiIntent.ConfirmDeleteScript::class)
    private suspend fun onConfirmDeleteScript() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.DeleteConfirm ?: return
        val target = state.targetOrNull() ?: return
        mutateScripts(target) { current -> current.filterNot { regexScript -> regexScript.rowId == dialog.scriptId } }
        getOrNull<RegexScriptUiState.Normal>()
            ?.takeIf { it.targetOrNull() == target }
            ?.copy(dialogState = RegexScriptDialogState.None)
            ?.setup()
    }

    /** 在内存中即时重排脚本顺序（0ms 交互，无磁盘 I/O 阻塞）。 */
    @UiIntentObserver(RegexScriptUiIntent.ReorderScript::class)
    private fun onReorderScript(intent: RegexScriptUiIntent.ReorderScript) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (intent.fromIndex !in state.scripts.indices || intent.toIndex !in state.scripts.indices) return
        if (intent.fromIndex == intent.toIndex) return
        val updatedList = state.scripts.toMutableList().apply {
            add(intent.toIndex, removeAt(intent.fromIndex))
        }
        state.copy(scripts = updatedList).setup()
    }

    /** 拖拽结束松手时，将最终的内存脚本顺序批量写入存储库。 */
    @UiIntentObserver(RegexScriptUiIntent.CommitScriptOrder::class)
    private suspend fun onCommitScriptOrder() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        val finalScripts = state.scripts
        mutateScripts(target) { finalScripts }
    }

    /** 每次表单变化都重新编译 Find Regex，向 UI 返回即时错误提示。 */
    @UiIntentObserver(RegexScriptUiIntent.UpdateDraft::class)
    private fun onUpdateDraft(intent: RegexScriptUiIntent.UpdateDraft) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.dialogState !is RegexScriptDialogState.Editor) return
        state.copy(
            dialogState = RegexScriptDialogState.Editor(
                draft = intent.draft,
                validationError = validate(intent.draft),
            ),
        ).setup()
    }

    /** 校验并保存草稿；已有 ID 原位覆盖，新 ID 追加到列表末尾。 */
    @UiIntentObserver(RegexScriptUiIntent.SaveDraft::class)
    private suspend fun onSaveDraft() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val dialog = state.dialogState as? RegexScriptDialogState.Editor ?: return
        // 校验草稿合法性
        val error = validate(dialog.draft)
        if (error != null) {
            state.copy(dialogState = dialog.copy(validationError = error)).setup()
            return
        }
        val script = dialog.draft.toScript()
        val target = state.targetOrNull() ?: return
        // 写入存储库并更新 UI
        mutateScripts(target) { current ->
            current.toMutableList().apply {
                val index = indexOfFirst { regexScript -> regexScript.rowId == script.rowId }
                if (index < 0) add(script) else this[index] = script
            }
        }
        getOrNull<RegexScriptUiState.Normal>()
            ?.takeIf { it.targetOrNull() == target }
            ?.copy(dialogState = RegexScriptDialogState.None)
            ?.setup()
    }

    /** 关闭当前弹窗。 */
    @UiIntentObserver(RegexScriptUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(dialogState = RegexScriptDialogState.None).setup()
    }

    /** 切换指定脚本的启用/禁用状态。 */
    @UiIntentObserver(RegexScriptUiIntent.ToggleScriptEnabled::class)
    private suspend fun onToggleScriptEnabled(intent: RegexScriptUiIntent.ToggleScriptEnabled) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val target = state.targetOrNull() ?: return
        mutateScripts(target) { current ->
            current.map { regexScript ->
                if (regexScript.rowId == intent.scriptId) regexScript.copy(disabled = !regexScript.disabled) else regexScript
            }
        }
    }

    /** 修改沙盒测试输入文本。 */
    @UiIntentObserver(RegexScriptUiIntent.ChangeTestInput::class)
    private fun onChangeTestInput(intent: RegexScriptUiIntent.ChangeTestInput) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(testInput = intent.value).setup()
    }

    /** 选择试跑所用的内容位置。 */
    @UiIntentObserver(RegexScriptUiIntent.SelectTestPlacement::class)
    private fun onSelectTestPlacement(intent: RegexScriptUiIntent.SelectTestPlacement) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(testPlacement = intent.placement).setup()
    }

    /** 选择试跑使用的执行阶段。 */
    @UiIntentObserver(RegexScriptUiIntent.SelectTestMode::class)
    private fun onSelectTestMode(intent: RegexScriptUiIntent.SelectTestMode) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(testMode = intent.mode).setup()
    }

    /** 修改试跑上下文不会改变实际授权。 */
    @UiIntentObserver(RegexScriptUiIntent.ChangeTest::class)
    private fun onChangeTest(intent: RegexScriptUiIntent.ChangeTest) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        state.copy(options = intent.options).setup()
    }

    /** 组内使用当前顺序，设置页从已保存的实际来源重新解析。 */
    @UiIntentObserver(RegexScriptUiIntent.RunTest::class)
    private suspend fun onRunTest() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        val options = state.options
        if (options.depth.isNotBlank() && options.depth.toIntOrNull() == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.regex_depth_invalid).tryEmit()
            return
        }
        transaction {
            val output = withContext(Dispatchers.Default) {
                if (state.group == null && state.settings?.target?.type == RegexOwnerType.Story) {
                    val supported = when (state.testPlacement) {
                        RegexPlacement.AiResponse -> state.testMode != RegexExecutionMode.Prompt
                        RegexPlacement.UserInput, RegexPlacement.WorldInfo -> state.testMode == RegexExecutionMode.Prompt
                        else -> false
                    }
                    if (options.editing || !supported) return@withContext mContext.getString(R.string.regex_story_test)
                }
                val scripts = testScripts(state)
                val context = RegexExecutionContext(
                    state.testPlacement, state.testMode, options.editing,
                    options.depth.toIntOrNull(), RegexScriptRuntime.macros(
                        userName = options.user,
                        characterName = options.character, groupNames = options.group
                    )
                )
                diagnose(state.testInput, scripts, context)
            }
            state.copy(testOutput = output).setup()
        }
    }

    private suspend fun testScripts(state: RegexScriptUiState.Normal): List<ScopedRegexScript> {
        val group = state.group
        if (group != null) return state.scripts.map {
            ScopedRegexScript(
                it,
                requireNotNull(state.targetOrNull()).scope,
                groupId = group.id,
                ownerName = group.name
            )
        }
        val target = requireNotNull(state.settings).target
        val snapshot = mRepository.snapshot(target.type, target.id)
        return when (target.type) {
            RegexOwnerType.Chat -> snapshot.forSpeaker(snapshot.characters.keys.singleOrNull())
            RegexOwnerType.Group -> snapshot.forSpeaker(state.options.speaker)
            RegexOwnerType.Story -> {
                val candidates = mStories.getStoryCharacterCandidates(target.id)
                snapshot.resolve(
                    mActivator.activate(candidates, state.testInput)
                        .map { it.candidate.character.id })
            }

            else -> emptyList()
        }
    }

    /** 仅试跑计时，逐条传递前一条的输出，避免记录捕获值。 */
    private fun diagnose(
        input: String,
        scripts: List<ScopedRegexScript>,
        context: RegexExecutionContext
    ): String {
        var text = input
        val lines = scripts.map { scoped ->
            val script = scoped.script
            val started = System.nanoTime()
            val skip = mEngine.skipped(script, context)
            val result = mEngine.execute(text, listOf(scoped), context)
            val elapsed = (System.nanoTime() - started) / 1000
            text = result.text
            // 区分没有匹配、匹配未改变以及阶段不适用。
            val label = when (skip) {
                RegexSkip.Disabled -> R.string.disabled
                RegexSkip.Pattern -> R.string.regex_pattern_invalid
                RegexSkip.Placement -> R.string.regex_placements
                RegexSkip.Depth -> R.string.entry_depth
                RegexSkip.Edit -> R.string.regex_run_on_edit
                RegexSkip.Stage -> R.string.regex_execution_mode
                null -> when {
                    result.errors.isNotEmpty() -> R.string.regex_execution_invalid
                    result.hits.isEmpty() -> R.string.regex_no_match
                    result.hits.first().changed -> R.string.regex_changed
                    else -> R.string.regex_matched
                }
            }
            val name = scoped.ownerName.ifBlank { mContext.getString(R.string.regex_scope_global) }
            val status = if (skip == null) "" else "↷ "
            val origin = scoped.sources.joinToString(" + ") { source ->
                when (source.scope) {
                    RegexScriptScope.Global -> ""
                    RegexScriptScope.Preset -> mContext.getString(R.string.preset)
                    RegexScriptScope.Character -> mContext.getString(R.string.regex_scope_character) + " #" + source.ownerId
                    RegexScriptScope.Manual -> mContext.getString(R.string.regex_manual)
                }
            }
            listOf(
                "#" + scoped.groupId + " " + name,
                origin,
                script.scriptName
            ).filter { it.isNotBlank() }.joinToString(" · ") + " · " + status + mContext.getString(
                label
            ) + " · " + elapsed + " µs"
        }
        return (listOf(text) + lines).joinToString("\n")
    }

    /** 触发系统文件选择器导入正则脚本 JSON 文件。 */
    @UiIntentObserver(RegexScriptUiIntent.ImportClick::class)
    private fun onImportClick() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress) return
        RegexScriptViewEvent.OpenImporter.tryEmit()
    }

    /** 读取外部 JSON，修复空 ID 或冲突 ID 后追加到当前作用域。 */
    @UiIntentObserver(RegexScriptUiIntent.ImportJson::class)
    private fun onImportJson(intent: RegexScriptUiIntent.ImportJson) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress || mTransferJob?.isActive == true) return
        val token = Any()
        mTransferToken = token
        state.copy(transferInProgress = true).setup()
        mTransferJob = viewModelScope.launch {
            try {
                // 在 IO 线程解析 URI 对应的 JSON
                val result = withContext(Dispatchers.IO) {
                    mRepository.importResultFromUri(intent.uri)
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
                // 默认新建组，不因打开文件时所在页面而扩大作用域。
                mImport = imported
                val summary = withContext(Dispatchers.Default) { summarize(result) }
                getOrNull<RegexScriptUiState.Normal>()?.copy(
                    dialogState = RegexScriptDialogState.GroupForm(
                        GroupAction.Import,
                        name = mContext.getString(R.string.regex_new_group),
                        summary = summary
                    )
                )?.setup()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                AppViewEvent.PopupToastMessageByResId(R.string.regex_import_failed).tryEmit()
            } finally {
                finishTransfer(token)
            }
        }
    }

    /** 准备导出当前作用域脚本，触发文件创建器。 */
    @UiIntentObserver(RegexScriptUiIntent.ExportClick::class)
    private fun onExportClick() {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress) return
        RegexScriptViewEvent.OpenExporter("regex.json").tryEmit()
    }

    /** 将当前作用域脚本写入用户选择的 JSON 文档。 */
    @UiIntentObserver(RegexScriptUiIntent.ExportJson::class)
    private fun onExportJson(intent: RegexScriptUiIntent.ExportJson) {
        val state = getOrNull<RegexScriptUiState.Normal>() ?: return
        if (state.transferInProgress || mTransferJob?.isActive == true) return
        val token = Any()
        mTransferToken = token
        state.copy(transferInProgress = true).setup()
        mTransferJob = viewModelScope.launch {
            try {
                // 在 IO 线程序列化为 JSON 并写入目标 URI
                withContext(Dispatchers.IO) {
                    val selected = state.selected
                    val scripts =
                        state.scripts.filter { selected.isEmpty() || it.rowId in selected }
                    mRepository.exportToUri(intent.uri, scripts, single = selected.size == 1)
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

    /** 校验必填字段、深度区间以及 Regex 编译结果。 */
    private fun validate(draft: RegexScriptDraft): String? {
        // 校验名称与匹配阶段非空
        if (draft.scriptName.isBlank()) return mContext.getString(R.string.regex_name_required)
        if (draft.placements.isEmpty()) return mContext.getString(R.string.regex_placement_required)
        // 校验最小与最大深度为整数
        if (draft.minDepth.isNotBlank() && draft.minDepth.toIntOrNull() == null) {
            return mContext.getString(R.string.regex_depth_invalid)
        }
        if (draft.maxDepth.isNotBlank() && draft.maxDepth.toIntOrNull() == null) {
            return mContext.getString(R.string.regex_depth_invalid)
        }
        val minDepth = draft.minDepth.toIntOrNull()
        val maxDepth = draft.maxDepth.toIntOrNull()
        if (minDepth != null && maxDepth != null && minDepth > maxDepth) {
            return mContext.getString(R.string.regex_depth_invalid)
        }
        // 校验正则表达式非空并使用引擎进行语法编译校验
        if (draft.findRegex.isBlank()) return mContext.getString(R.string.regex_find_required)
        return mEngine.validate(draft.toScript())?.let {
            mContext.getString(R.string.regex_pattern_invalid)
        }
    }

    private fun summarize(result: RegexImportResult.Success): String {
        val counts = result.scripts.groupingBy { script ->
            when {
                script.disabled -> R.string.disabled
                script.placement.none { it > 0 && RegexPlacement.fromValue(it) != null } -> R.string.regex_inactive
                script.substituteRegex != 0 && "{{" in script.findRegex -> R.string.regex_find_macro_mode
                mEngine.validate(script) != null -> R.string.regex_pattern_invalid
                else -> R.string.enabled
            }
        }.eachCount()
        return (counts + (R.string.regex_invalid to result.invalid)).entries.joinToString("\n") {
            mContext.getString(it.key) + "  " + it.value
        }
    }

    /** 提交之前验证行内容与顺序，防止拖拽和旧窗口覆盖其他页面的保存。 */
    private suspend fun mutateScripts(
        target: RegexScriptTarget,
        transform: (List<RegexScript>) -> List<RegexScript>
    ) {
        transaction {
            val scripts = mRepository.updateScripts(target, mExpected, transform)
            val state = getOrNull<RegexScriptUiState.Normal>() ?: return@transaction
            if (state.targetOrNull() == target) {
                mExpected = scripts
                state.copy(
                    scripts = scripts,
                    selected = state.selected.intersect(scripts.map { it.rowId }.toSet()),
                    testOutput = ""
                ).setup()
            }
        }
    }

    /** 仅由当前传输任务清理进度，页面结束后不再发布普通状态。 */
    private fun finishTransfer(token: Any) {
        if (mTransferToken !== token) return
        mTransferToken = null
        mTransferJob = null
        getOrNull<RegexScriptUiState.Normal>()
            ?.copy(transferInProgress = false)
            ?.setup()
    }
}
