package me.kafuuneko.rpclient.feature.worldbookedit

import android.os.Bundle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.worldbookedit.model.WorldBookEditForm
import me.kafuuneko.rpclient.feature.worldbookedit.model.hasUnsavedChangesFrom
import me.kafuuneko.rpclient.feature.worldbookedit.model.toComparableForm
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditDialogState
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditLoadState
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditMode
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditUiIntent
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.WorldBookEditUiState
import me.kafuuneko.rpclient.feature.worldbookedit.presentation.withPersistedEntryDisabled
import me.kafuuneko.rpclient.feature.worldbookentryedit.WorldBookEntryEditActivity
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.llm.embedding.VectorException
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.vector.VectorIndexManager
import me.kafuuneko.rpclient.libs.vector.VectorIndexRequest
import me.kafuuneko.rpclient.libs.vector.VectorIndexStatus
import me.kafuuneko.rpclient.libs.vector.VectorRepository
import me.kafuuneko.rpclient.model.WorldBookStrategy
import me.kafuuneko.rpclient.ui.widgets.vectorFailureLabel
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 世界书元数据编辑页状态持有者。
 *
 * 核心职责：
 * - 管理世界书名称、Token 预算模式（跟随全局 / 固定数值 / 无限制）及条目列表元数据；
 * - 协调条目搜索与状态过滤（全部 / 已启用 / 已禁用 / 常驻 / 递归等）；
 * - 驱动快速启用/禁用条目并在数据库中就地持久化；
 * - 跳转条目新建与编辑页面时自动预存世界书实体；
 * - 支持未保存修改防误退脏检查弹窗与世界书级联删除确认。
 */
class WorldBookEditViewModel : CoreViewModelWithEvent<WorldBookEditUiIntent, WorldBookEditUiState>(
    WorldBookEditUiState.None
), KoinComponent {
    private val mIndex by inject<VectorIndexManager>()
    private val mVectors by inject<VectorRepository>()
    private val mLorebookRepository by inject<LorebookRepository>()
    private var mIndexStatuses: Map<Long, VectorIndexStatus> = emptyMap()
    private var mGlobalVectorRecallEnabled: Boolean = false
    private var mPendingIndex: VectorIndexRequest? = null

    /** 初始化编辑页，依据是否传入世界书 ID 加载已有数据或开启新建表单，并订阅向量索引与全局召回开关状态。 */
    @UiIntentObserver(WorldBookEditUiIntent.Init::class)
    private suspend fun onInit(intent: WorldBookEditUiIntent.Init) {
        if (!isStateOf<WorldBookEditUiState.None>()) return
        // 初始进入加载中状态，并持续观察向量索引进度与全局语义召回总开关。
        WorldBookEditUiState.Normal(
            mode = if (intent.lorebookId == null) WorldBookEditMode.Create else WorldBookEditMode.Edit,
            form = WorldBookEditForm(),
            loadState = WorldBookEditLoadState.Loading,
        ).setup()
        viewModelScope.launch {
            mIndex.statuses().catch {
                AppViewEvent.PopupToastMessageByResId(R.string.vector_storage).tryEmit()
            }.collect { statuses ->
                mIndexStatuses = statuses
                syncVectorIndexStatus()
            }
        }
        viewModelScope.launch {
            mVectors.changes.catch {
                // 全局设置流异常时维持当前缓存，避免干扰世界书编辑流程。
            }.collect { settings ->
                mGlobalVectorRecallEnabled = settings?.preferences?.enabled == true
                syncGlobalVectorRecallState()
            }
        }
        // 在 IO 线程拉取指定世界书及其条目，并同步读取当前全局语义召回开关避免首帧闪烁。
        val (form, globalRecallEnabled) = withContext(Dispatchers.IO) {
            val loadedForm = intent.lorebookId?.let { lorebookId ->
                val lorebook =
                    mLorebookRepository.getLorebookById(lorebookId) ?: return@let null
                val entries = mLorebookRepository.getEntriesByLorebookId(lorebookId)
                WorldBookEditForm.from(lorebook, entries)
            } ?: WorldBookEditForm()
            val recallEnabled =
                runCatching { mVectors.settings().preferences.enabled }.getOrDefault(false)
            loadedForm to recallEnabled
        }
        mGlobalVectorRecallEnabled = globalRecallEnabled
        // 构建正常编辑态并记录初始对比基准，同时关联本书的实时索引快照与全局召回状态。
        WorldBookEditUiState.Normal(
            mode = if (form.isNew) WorldBookEditMode.Create else WorldBookEditMode.Edit,
            form = form,
            vectorIndex = currentVectorIndex(form.id),
            globalVectorRecallEnabled = mGlobalVectorRecallEnabled,
        ).setup()
    }

    /** 页面从条目编辑返回时，若表单无未保存修改则重新拉取最新条目列表。 */
    @UiIntentObserver(WorldBookEditUiIntent.Resume::class)
    private suspend fun onResume() {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (uiState.form.isNew) return
        if (uiState.form.hasUnsavedChangesFrom(uiState.initialForm)) return
        refreshEntries(uiState)
    }

    /** 处理返回操作，若有未保存修改则弹出二次确认弹窗。 */
    @UiIntentObserver(WorldBookEditUiIntent.Back::class)
    private fun onBack() {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (uiState.loadState != WorldBookEditLoadState.None) return
        if (uiState.entryListState.selectedEntryIds.isNotEmpty()) {
            onClearEntrySelection()
            return
        }
        if (uiState.form.hasUnsavedChangesFrom(uiState.initialForm)) {
            uiState.copy(dialogState = WorldBookEditDialogState.UnsavedChangesConfirm).setup()
            return
        }
        WorldBookEditUiState.finished(uiStateFlow.value).setup()
    }

    /** 更新表单中的世界书名称。 */
    @UiIntentObserver(WorldBookEditUiIntent.ChangeName::class)
    private fun onChangeName(intent: WorldBookEditUiIntent.ChangeName) =
        updateForm { copy(name = intent.value) }

    /**
     * 仅更新本书的覆盖策略，不改变设备授权。
     *
     * @param intent 当前世界书的向量召回策略。
     */
    @UiIntentObserver(WorldBookEditUiIntent.SelectVectorMode::class)
    private fun onSelectVectorMode(intent: WorldBookEditUiIntent.SelectVectorMode) =
        updateForm { copy(vectorEnabled = intent.enabled) }

    /**
     * 保留输入中的小数，保存前再核对范围。
     *
     * @param intent 待校验的相似度阈值。
     */
    @UiIntentObserver(WorldBookEditUiIntent.ChangeVectorThreshold::class)
    private fun onChangeVectorThreshold(intent: WorldBookEditUiIntent.ChangeVectorThreshold) =
        updateForm { copy(vectorThreshold = intent.value) }

    /**
     * 更新本书参与全局排名的候选上限。
     *
     * @param intent 当前世界书的候选数量上限。
     */
    @UiIntentObserver(WorldBookEditUiIntent.ChangeVectorLimit::class)
    private fun onChangeVectorLimit(intent: WorldBookEditUiIntent.ChangeVectorLimit) =
        updateForm { copy(vectorLimit = intent.value) }

    /**
     * 为当前世界书准备增量更新或全量重建索引请求，弹窗确认实际上传目的地后再提交任务。
     *
     * @param intent 指示增量更新或全量重建的索引操作意图。
     */
    @UiIntentObserver(WorldBookEditUiIntent.UpdateVectorIndex::class)
    private suspend fun onUpdateVectorIndex(intent: WorldBookEditUiIntent.UpdateVectorIndex) {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        val canRun = state.loadState == WorldBookEditLoadState.None &&
            state.dialogState == WorldBookEditDialogState.None &&
            state.entryListState.selectedEntryIds.isEmpty() &&
            !state.form.isNew &&
            state.vectorIndex?.canStart == true
        if (!canRun) return
        val bookId = state.form.id
        try {
            // 在确认弹窗前固定当前书籍的条目内容指纹与实际上传地址。
            val request = mIndex.prepare(setOf(bookId), intent.rebuild)
            val latest = getOrNull<WorldBookEditUiState.Normal>() ?: return
            val stillReady = latest.loadState == WorldBookEditLoadState.None &&
                latest.dialogState == WorldBookEditDialogState.None &&
                latest.form.id == bookId
            if (!stillReady || request.entries.isEmpty()) return
            mPendingIndex = request
            latest.copy(
                dialogState = WorldBookEditDialogState.IndexConfirm(
                    destination = request.destination,
                    rebuild = intent.rebuild,
                ),
            ).setup()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // 连接变化或存储异常都不能隐式触发上传，统一映射为脱敏提示。
            val label = (error as? VectorException)?.failure?.vectorFailureLabel()
                ?: R.string.vector_storage
            AppViewEvent.PopupToastMessageByResId(label).tryEmit()
        }
    }

    /** 用户确认上传目的地后，将已冻结指纹的索引请求提交给应用级任务队列。 */
    @UiIntentObserver(WorldBookEditUiIntent.ConfirmVectorIndex::class)
    private fun onConfirmVectorIndex() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.dialogState !is WorldBookEditDialogState.IndexConfirm) return
        val request = mPendingIndex ?: return
        mPendingIndex = null
        state.copy(dialogState = WorldBookEditDialogState.None).setup()
        mIndex.start(request)
    }

    /** 取消当前世界书尚未提交的索引批次，已落库向量保持可用。 */
    @UiIntentObserver(WorldBookEditUiIntent.CancelVectorIndex::class)
    private fun onCancelVectorIndex() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.form.isNew) return
        mIndex.cancel(state.form.id)
    }

    /** 选择 Token 预算模式（全局/固定/无限制）。 */
    @UiIntentObserver(WorldBookEditUiIntent.SelectTokenBudgetMode::class)
    private fun onSelectTokenBudgetMode(intent: WorldBookEditUiIntent.SelectTokenBudgetMode) =
        updateForm {
            if (tokenBudgetMode == intent.mode) return@updateForm this
            copy(
                tokenBudgetMode = intent.mode,
                tokenBudgetInput = tokenBudgetInput.ifBlank {
                    DEFAULT_FIXED_TOKEN_BUDGET.toString()
                },
            )
        }

    /** 修改固定模式下的 Token 预算数值（过滤非数字字符）。 */
    @UiIntentObserver(WorldBookEditUiIntent.ChangeTokenBudgetTokens::class)
    private fun onChangeTokenBudgetTokens(intent: WorldBookEditUiIntent.ChangeTokenBudgetTokens) {
        updateForm { copy(tokenBudgetInput = intent.value.filter { char -> char in '0'..'9' }) }
    }

    /** 更改条目搜索关键词并触发条目列表就地重构。 */
    @UiIntentObserver(WorldBookEditUiIntent.ChangeEntrySearchQuery::class)
    private fun onChangeEntrySearchQuery(intent: WorldBookEditUiIntent.ChangeEntrySearchQuery) {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        uiState.copy(
            entryListState = uiState.entryListState
                .copy(query = intent.value)
                .rebuild(uiState.form.entries),
        ).setup()
    }

    /** 更改条目分类过滤项并重新计算可见列表。 */
    @UiIntentObserver(WorldBookEditUiIntent.SelectEntryFilter::class)
    private fun onSelectEntryFilter(intent: WorldBookEditUiIntent.SelectEntryFilter) {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        uiState.copy(
            entryListState = uiState.entryListState
                .copy(filter = intent.filter)
                .rebuild(uiState.form.entries),
        ).setup()
    }

    /** 预保存世界书并打开新建条目编辑页面。 */
    @UiIntentObserver(WorldBookEditUiIntent.AddEntry::class)
    private suspend fun onAddEntry() {
        val lorebookId = saveWorldBookForEntryNavigation() ?: return
        AppViewEvent.StartActivity(
            activity = WorldBookEntryEditActivity::class.java,
            extras = Bundle().apply {
                putLong(WorldBookEntryEditActivity.EXTRA_LOREBOOK_ID, lorebookId)
            },
        ).tryEmit()
    }

    /** 预保存世界书并打开指定条目的编辑页面。 */
    @UiIntentObserver(WorldBookEditUiIntent.EditEntry::class)
    private suspend fun onEditEntry(intent: WorldBookEditUiIntent.EditEntry) {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.entryListState.selectedEntryIds.isNotEmpty()) {
            onToggleEntrySelection(WorldBookEditUiIntent.ToggleEntrySelection(intent.entryId))
            return
        }
        if (state.form.entries.none { it.id == intent.entryId }) return
        val lorebookId = saveWorldBookForEntryNavigation() ?: return
        AppViewEvent.StartActivity(
            activity = WorldBookEntryEditActivity::class.java,
            extras = Bundle().apply {
                putLong(WorldBookEntryEditActivity.EXTRA_LOREBOOK_ID, lorebookId)
                putLong(WorldBookEntryEditActivity.EXTRA_ENTRY_ID, intent.entryId)
            },
        ).tryEmit()
    }

    /** 切换指定条目的禁用状态，并直接异步写入数据库。 */
    @UiIntentObserver(WorldBookEditUiIntent.ToggleEntryDisabled::class)
    private suspend fun onToggleEntryDisabled(intent: WorldBookEditUiIntent.ToggleEntryDisabled) {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (uiState.loadState != WorldBookEditLoadState.None || uiState.entryListState.selectedEntryIds.isNotEmpty()) return
        val entry = uiState.form.entries.firstOrNull { it.id == intent.entryId } ?: return
        if (entry.disabled == intent.disabled) return

        // 异步更新数据库中条目的禁用状态
        val persisted = runCatching {
            withContext(Dispatchers.IO) {
                if (!mLorebookRepository.updateEntryDisabled(intent.entryId, intent.disabled)) {
                    return@withContext false
                }
                if (!intent.disabled && entry.strategy == WorldBookStrategy.Vector) {
                    mIndex.afterSave(book = uiState.form.id, entry = entry.id)
                }
                true
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
        }.getOrDefault(defaultValue = false)
        if (!persisted) {
            AppViewEvent.PopupToastMessageByResId(R.string.world_book_entry_update_failed).tryEmit()
            return
        }

        // 同步更新内存状态并重构列表展示
        val latestState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        latestState.withPersistedEntryDisabled(intent.entryId, intent.disabled).setup()
    }

    /** 长按有效条目进入多选，不触发自动保存或页面跳转。 */
    @UiIntentObserver(WorldBookEditUiIntent.BeginEntrySelection::class)
    private fun onBeginEntrySelection(intent: WorldBookEditUiIntent.BeginEntrySelection) {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.loadState != WorldBookEditLoadState.None) return
        if (state.form.entries.none { it.id == intent.entryId }) return
        state.copy(entryListState = state.entryListState.copy(selectedEntryIds = setOf(intent.entryId)))
            .setup()
    }

    /** 切换条目选中状态，搜索和筛选之外的选择继续保留。 */
    @UiIntentObserver(WorldBookEditUiIntent.ToggleEntrySelection::class)
    private fun onToggleEntrySelection(intent: WorldBookEditUiIntent.ToggleEntrySelection) {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.loadState != WorldBookEditLoadState.None) return
        if (state.form.entries.none { it.id == intent.entryId }) return
        val selected = state.entryListState.selectedEntryIds
        val updated =
            if (intent.entryId in selected) selected - intent.entryId else selected + intent.entryId
        state.copy(entryListState = state.entryListState.copy(selectedEntryIds = updated)).setup()
    }

    /** 全选或取消选择当前过滤结果，保留被筛选隐藏的选择。 */
    @UiIntentObserver(WorldBookEditUiIntent.ToggleVisibleEntrySelection::class)
    private fun onToggleVisibleEntrySelection() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.loadState != WorldBookEditLoadState.None) return
        val visible = state.entryListState.visibleEntries.mapTo(mutableSetOf()) { it.id }
        val selected = state.entryListState.selectedEntryIds
        val updated = if (selected.containsAll(visible)) selected - visible else selected + visible
        state.copy(entryListState = state.entryListState.copy(selectedEntryIds = updated)).setup()
    }

    /** 返回时优先退出条目多选，保留未保存的元数据修改。 */
    @UiIntentObserver(WorldBookEditUiIntent.ClearEntrySelection::class)
    private fun onClearEntrySelection() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.loadState != WorldBookEditLoadState.None) return
        state.copy(entryListState = state.entryListState.copy(selectedEntryIds = emptySet()))
            .setup()
    }

    /** 冻结条目删除集合，防止确认时误用后来发生变化的选择。 */
    @UiIntentObserver(WorldBookEditUiIntent.DeleteSelectedEntriesClick::class)
    private fun onDeleteSelectedEntriesClick() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.loadState != WorldBookEditLoadState.None || state.entryListState.selectedEntryIds.isEmpty()) return
        state.copy(dialogState = WorldBookEditDialogState.DeleteEntriesConfirm(state.entryListState.selectedEntryIds))
            .setup()
    }

    /** 删除条目后同步更新表单和基线，名称与预算草稿仍保持未保存状态。 */
    @UiIntentObserver(WorldBookEditUiIntent.ConfirmDeleteSelectedEntries::class)
    private suspend fun onConfirmDeleteSelectedEntries() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        val dialog = state.dialogState as? WorldBookEditDialogState.DeleteEntriesConfirm ?: return
        if (state.loadState != WorldBookEditLoadState.None) return
        state.copy(
            loadState = WorldBookEditLoadState.Deleting,
            dialogState = WorldBookEditDialogState.None
        ).setup()
        try {
            // 删除只限定当前世界书，事务失败时保留原条目与选择。
            withContext(Dispatchers.IO) {
                mLorebookRepository.deleteEntries(
                    state.form.id,
                    dialog.entryIds.toList()
                )
            }
            val latest = getOrNull<WorldBookEditUiState.Normal>() ?: return
            val form =
                latest.form.copy(entries = latest.form.entries.filterNot { it.id in dialog.entryIds })
            val initial =
                latest.initialForm.copy(entries = latest.initialForm.entries.filterNot { it.id in dialog.entryIds })
            latest.copy(
                form = form,
                initialForm = initial,
                entryListState = latest.entryListState.rebuild(form.entries)
            ).setup()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (_: Exception) {
            AppViewEvent.PopupToastMessageByResId(R.string.delete_selected_items_failed).tryEmit()
        } finally {
            getOrNull<WorldBookEditUiState.Normal>()?.copy(loadState = WorldBookEditLoadState.None)
                ?.setup()
        }
    }

    /** 校验并保存世界书元数据，成功后关闭页面。 */
    @UiIntentObserver(WorldBookEditUiIntent.SaveWorldBook::class)
    private suspend fun onSaveWorldBook() {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        val form = uiState.form
        if (!validate(form)) return
        // 进入保存中状态并在 IO 线程执行持久化
        uiState.copy(loadState = WorldBookEditLoadState.Saving).setup()
        withContext(Dispatchers.IO) {
            mLorebookRepository.saveLorebook(form.toLorebook())
        }
        // 弹出成功提示并结束页面
        AppViewEvent.PopupToastMessageByResId(
            message = if (uiState.mode == WorldBookEditMode.Create) R.string.world_book_created else R.string.world_book_saved,
        ).tryEmit()
        WorldBookEditUiState.finished(uiStateFlow.value).setup()
    }

    /** 点击删除按钮，新建状态直接退出，已有世界书弹出确认弹窗。 */
    @UiIntentObserver(WorldBookEditUiIntent.DeleteWorldBookClick::class)
    private fun onDeleteWorldBookClick() {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (uiState.form.isNew) {
            WorldBookEditUiState.finished(uiStateFlow.value).setup()
            return
        }
        uiState.copy(dialogState = WorldBookEditDialogState.DeleteConfirm(worldBookName = uiState.form.name))
            .setup()
    }

    /** 用户确认删除世界书，级联删除所有条目并结束页面。 */
    @UiIntentObserver(WorldBookEditUiIntent.ConfirmDeleteWorldBook::class)
    private suspend fun onConfirmDeleteWorldBook() {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (uiState.form.isNew) return
        uiState.copy(
            loadState = WorldBookEditLoadState.Deleting,
            dialogState = WorldBookEditDialogState.None,
        ).setup()
        withContext(Dispatchers.IO) {
            mLorebookRepository.deleteLorebook(uiState.form.id)
        }
        AppViewEvent.PopupToastMessageByResId(R.string.world_book_deleted).tryEmit()
        WorldBookEditUiState.finished(uiStateFlow.value).setup()
    }

    /** 用户确认放弃未保存的修改，直接退出页面。 */
    @UiIntentObserver(WorldBookEditUiIntent.ConfirmDiscardChanges::class)
    private fun onConfirmDiscardChanges() {
        WorldBookEditUiState.finished(uiStateFlow.value).setup()
    }

    /** 关闭当前显示的任何弹窗，并丢弃未确认的索引上传请求。 */
    @UiIntentObserver(WorldBookEditUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        mPendingIndex = null
        uiState.copy(dialogState = WorldBookEditDialogState.None).setup()
    }

    /** 辅助方法：以不可变方式更新当前表单数据。 */
    private fun updateForm(block: WorldBookEditForm.() -> WorldBookEditForm) {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return
        uiState.copy(form = uiState.form.block()).setup()
    }

    /** 显式保存与进入条目前的自动保存使用同一组表单约束。 */
    private fun validate(form: WorldBookEditForm): Boolean {
        val error = when {
            form.name.isBlank() -> R.string.world_book_name_empty
            form.resolvedTokenBudget == null -> R.string.world_book_budget_tokens_helper
            !form.vectorValid -> R.string.vector_invalid
            else -> return true
        }
        AppViewEvent.PopupToastMessageByResId(error).tryEmit()
        return false
    }

    /** 跳转条目页面前预存当前世界书，确保新建世界书具有数据库自增主键。 */
    private suspend fun saveWorldBookForEntryNavigation(): Long? {
        val uiState = getOrNull<WorldBookEditUiState.Normal>() ?: return null
        if (!validate(uiState.form)) return null
        // 持久化世界书实体并获取最新主键 ID
        val lorebookId = withContext(Dispatchers.IO) {
            mLorebookRepository.saveLorebook(uiState.form.toLorebook())
        }
        val latestForm = uiState.form.copy(id = lorebookId)
        // 切换为编辑模式并更新对比基准，同时关联新分配主键对应的索引状态。
        uiState.copy(
            mode = WorldBookEditMode.Edit,
            form = latestForm,
            initialForm = latestForm.toComparableForm(),
            vectorIndex = currentVectorIndex(latestForm.id),
        ).setup()
        return lorebookId
    }

    /** 重新拉取世界书最新数据及其条目列表，并重构搜索过滤结果。 */
    private suspend fun refreshEntries(uiState: WorldBookEditUiState.Normal) {
        val form = withContext(Dispatchers.IO) {
            val lorebook =
                mLorebookRepository.getLorebookById(uiState.form.id) ?: return@withContext null
            val entries = mLorebookRepository.getEntriesByLorebookId(uiState.form.id)
            WorldBookEditForm.from(lorebook, entries)
        } ?: return
        getOrNull<WorldBookEditUiState.Normal>()?.copy(
            form = form,
            initialForm = form,
            entryListState = uiState.entryListState.rebuild(form.entries),
            vectorIndex = currentVectorIndex(form.id),
        )?.setup()
    }

    /** 将最新的应用级向量索引快照同步到当前世界书编辑态。 */
    private fun syncVectorIndexStatus() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        val next = currentVectorIndex(state.form.id)
        if (state.vectorIndex != next) {
            state.copy(vectorIndex = next).setup()
        }
    }

    /** 将最新的全局语义召回总开关同步到当前世界书编辑态。 */
    private fun syncGlobalVectorRecallState() {
        val state = getOrNull<WorldBookEditUiState.Normal>() ?: return
        if (state.globalVectorRecallEnabled != mGlobalVectorRecallEnabled) {
            state.copy(globalVectorRecallEnabled = mGlobalVectorRecallEnabled).setup()
        }
    }

    private fun currentVectorIndex(lorebookId: Long): VectorIndexStatus? {
        return if (lorebookId > 0L) mIndexStatuses[lorebookId] else null
    }

}

/** 固定 Token 预算模式下的缺省值（1024 Tokens）。 */
private const val DEFAULT_FIXED_TOKEN_BUDGET = 1024

