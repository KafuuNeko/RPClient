package me.kafuuneko.rpclient.feature.worldbooklist.presentation

import me.kafuuneko.rpclient.feature.worldbooklist.model.WorldBookListItem
import me.kafuuneko.rpclient.libs.vector.VectorIndexStatus

/** 世界书列表页状态。 */
sealed class WorldBookListUiState {
    data object None : WorldBookListUiState()

    data class Normal(
        /** 当前页面数据库或资源操作的加载状态。 */
        val loadState: WorldBookListLoadState = WorldBookListLoadState.None,
        /** 当前页面或流程可使用的世界书列表。 */
        val lorebooks: List<WorldBookListItem> = emptyList(),
        val vectorIndexes: Map<Long, VectorIndexStatus> = emptyMap(),
        /** 当前批量操作的世界书 ID 集合。 */
        val selectedLorebookIds: Set<Long> = emptySet(),
        /** 当前页面互斥展示的对话框状态。 */
        val dialogState: WorldBookListDialogState = WorldBookListDialogState.None
    ) : WorldBookListUiState() {
        val hasSelectedVectorBooks: Boolean
            get() = selectedLorebookIds.any { it in vectorIndexes }

        val canRebuildSelection: Boolean
            get() = selectedLorebookIds.any { vectorIndexes[it]?.canStart == true }
    }

    data class Finished(val previous: WorldBookListUiState) : WorldBookListUiState()

    companion object {
        fun finished(previous: WorldBookListUiState): WorldBookListUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 世界书列表页对话框状态。 */
sealed class WorldBookListDialogState {
    data object None : WorldBookListDialogState()

    data class IndexConfirm(val destination: String, val count: Int) :
        WorldBookListDialogState()

    data class LowTokenBudgetConfirm(
        val importedTokenBudget: Int,
        val affectedBookCount: Int
    ) : WorldBookListDialogState()

    data class BatchImportResult(val successCount: Int, val failureCount: Int) :
        WorldBookListDialogState()

    data class DeleteSelectedConfirm(val lorebookIds: Set<Long>) : WorldBookListDialogState()
}

/** 世界书列表读取或导入期间的加载状态。 */
sealed class WorldBookListLoadState {
    data object None : WorldBookListLoadState()

    data object Loading : WorldBookListLoadState()

    data class Importing(val saving: Boolean, val completedCount: Int, val totalCount: Int) :
        WorldBookListLoadState()
}
