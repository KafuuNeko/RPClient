package me.kafuuneko.rpclient.feature.backuprestore.presentation

import android.net.Uri

/** 备份页面的用户操作与系统文件选择结果。 */
sealed interface BackupRestoreUiIntent {
    data object ExportClick : BackupRestoreUiIntent

    data object ConfirmExport : BackupRestoreUiIntent

    data class ExportResult(val uri: Uri?) : BackupRestoreUiIntent

    data object RestoreClick : BackupRestoreUiIntent

    data class RestoreResult(val uri: Uri?) : BackupRestoreUiIntent

    data object ConfirmRestore : BackupRestoreUiIntent

    data object DismissDialog : BackupRestoreUiIntent

    data object Back : BackupRestoreUiIntent

    /** 用户查看详情后手动重启应用。 */
    data object RestartClick : BackupRestoreUiIntent

    /** 复制当前操作的安全技术摘要。 */
    data object CopyDetailsClick : BackupRestoreUiIntent
}
