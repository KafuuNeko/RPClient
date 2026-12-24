package me.kafuuneko.rpclient.feature.backuprestore.presentation

import androidx.annotation.StringRes

/** 备份页面状态；文件 URI 留在 ViewModel，界面只接收进度与本地化结果。 */
sealed interface BackupRestoreUiState {
    data class Normal(
        val loadState: BackupRestoreLoadState = BackupRestoreLoadState.None,
        @param:StringRes val status: Int? = null,
        val dialogState: BackupRestoreDialogState = BackupRestoreDialogState.None,
        /** 安全技术摘要；页面以可展开、可复制的区块展示。 */
        val detail: String? = null
    ) : BackupRestoreUiState {
        val busy: Boolean get() = loadState != BackupRestoreLoadState.None
    }

    data class Finished(val previous: Normal) : BackupRestoreUiState
}

/** 数据库关闭后保持重启状态，不能继续发起读写。 */
sealed class BackupRestoreLoadState {
    data object None : BackupRestoreLoadState()

    data object Exporting : BackupRestoreLoadState()

    data object Restoring : BackupRestoreLoadState()

    data object Restarting : BackupRestoreLoadState()
}

/** 页面互斥弹窗状态，明文导出与覆盖恢复均须先明确确认。 */
sealed class BackupRestoreDialogState {
    data object None : BackupRestoreDialogState()

    /** 导出未加密完整备份前的安全风险确认弹窗。 */
    data object ConfirmExport : BackupRestoreDialogState()

    data object ConfirmRestore : BackupRestoreDialogState()
}
