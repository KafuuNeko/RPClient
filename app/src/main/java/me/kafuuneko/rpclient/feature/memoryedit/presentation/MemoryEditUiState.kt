package me.kafuuneko.rpclient.feature.memoryedit.presentation

import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditEntryItem
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditImportMappingItem
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditInheritedItem
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditOwnerUiModel
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditRevisionUiModel
import me.kafuuneko.rpclient.feature.memoryedit.model.MemoryEditSettingsUiModel
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTarget

/** 编辑器状态按标题、列表、设置和互斥弹窗分层，保存失败保留原草稿。 */
sealed class MemoryEditUiState {
    data object None : MemoryEditUiState()

    data class Normal(
        val target: MemoryTarget,
        val title: String = "",
        val content: MemoryEditContentState = MemoryEditContentState(),
        val settings: MemoryEditSettingsUiModel? = null,
        val personas: List<MemoryEditOwnerUiModel> = emptyList(),
        val dialog: MemoryEditDialogState = MemoryEditDialogState.None,
        val busy: Boolean = false,
        val choosingDocument: Boolean = false,
    ) : MemoryEditUiState()

    data class Finished(val previous: MemoryEditUiState) : MemoryEditUiState()
}

/** 单聊与群聊记忆页的分段视图。 */
enum class MemoryEditTab {
    Scope,
    Inherited,
}

sealed interface MemoryEditLoadState {
    data object Loading : MemoryEditLoadState
    data object Failed : MemoryEditLoadState
    data object Loaded : MemoryEditLoadState
}

/** 筛选弹窗与快捷筛选栏使用的纯筛选条件快照，与记忆列表条目解耦。 */
data class MemoryEditFilterState(
    val query: String = "",
    val kind: MemoryKind? = null,
    val pinnedOnly: Boolean = false,
    val status: MemoryStatus? = null,
    val persona: Long = -1,
    val audience: Long = -1,
) {
    /** 已激活的高级筛选维度计数（状态、适用人设、可见范围），用于筛选入口角标展示。 */
    val advancedFilterCount: Int
        get() = listOf(
            status != null,
            persona != -1L,
            audience != -1L,
        ).count { active -> active }
}

/** 当前范围与只读继承区分别渲染，筛选条件不会改变底层授权。 */
data class MemoryEditContentState(
    val phase: MemoryEditLoadState = MemoryEditLoadState.Loading,
    val query: String = "",
    val kind: MemoryKind? = null,
    val pinnedOnly: Boolean = false,
    val totalCount: Int = 0,
    val tab: MemoryEditTab = MemoryEditTab.Scope,
    val entries: List<MemoryEditEntryItem> = emptyList(),
    val inherited: List<MemoryEditInheritedItem> = emptyList(),
    val status: MemoryStatus? = null,
    val persona: Long = -1,
    val audience: Long = -1,
) {
    /** 供快捷筛选栏与筛选弹窗直接订阅的纯筛选条件视图。 */
    val filterState: MemoryEditFilterState
        get() = MemoryEditFilterState(
            query = query,
            kind = kind,
            pinnedOnly = pinnedOnly,
            status = status,
            persona = persona,
            audience = audience,
        )

    /** 已激活的高级筛选维度计数（状态、适用人设、可见范围），用于筛选入口角标展示。 */
    val advancedFilterCount: Int
        get() = filterState.advancedFilterCount

    /** 判断当前是否启用了任意会收窄条目列表的搜索或筛选条件。 */
    val hasActiveFilters: Boolean
        get() = query.isNotBlank() || kind != null || pinnedOnly || advancedFilterCount > 0
}

/** 对正文、范围、删除、导入及筛选分别确认，避免误扩大可见范围。 */
sealed class MemoryEditDialogState {
    data object None : MemoryEditDialogState()

    /** 搜索栏旁唤起的高级筛选弹窗（状态、适用人设与可见范围）。 */
    data object Filter : MemoryEditDialogState()

    data class Edit(
        val entry: MemoryEditEntryItem?,
        val draft: MemoryDraft,
        val initial: MemoryDraft = draft,
    ) : MemoryEditDialogState()

    data class Delete(val entry: MemoryEditEntryItem) : MemoryEditDialogState()

    data class History(
        val entry: MemoryEditEntryItem,
        val revisions: List<MemoryEditRevisionUiModel>,
    ) : MemoryEditDialogState()

    data class Scope(
        val entry: MemoryEditEntryItem,
        val personaId: Long?,
        val privateId: Long?,
    ) : MemoryEditDialogState() {
        /** 群聊局部覆盖记录的受众须锁定为源角色，普通记忆与单聊覆盖仍允许调整。 */
        val canChangeAudience: Boolean
            get() = entry.target !is MemoryTarget.Group || entry.overrideCharacterMemoryId == null
    }

    data class Promote(
        val entry: MemoryEditEntryItem,
        val eligibleCharacters: List<MemoryEditOwnerUiModel>,
        val characterId: Long?,
    ) : MemoryEditDialogState()

    data class Import(
        val entryCount: Int,
        val requiredPersonas: List<MemoryEditImportMappingItem>,
        val requiredMembers: List<MemoryEditImportMappingItem>,
        val personas: Map<Long, Long> = emptyMap(),
        val members: Map<Long, Long> = emptyMap(),
        val isComplete: Boolean = false,
    ) : MemoryEditDialogState()

    data class Discard(val editor: Edit) : MemoryEditDialogState()
}
