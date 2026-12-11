package me.kafuuneko.rpclient.feature.backuprestore

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.backuprestore.presentation.BackupRestoreUiIntent
import me.kafuuneko.rpclient.feature.backuprestore.presentation.BackupRestoreUiState
import me.kafuuneko.rpclient.feature.backuprestore.presentation.BackupRestoreViewEvent
import me.kafuuneko.rpclient.feature.backuprestore.ui.BackupRestoreLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent

/** 备份页面宿主，处理状态绑定、系统文件选择、摘要复制和进程重启。 */
class BackupRestoreActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<BackupRestoreViewModel>()
    private val mExportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            mViewModel.emit(BackupRestoreUiIntent.ExportResult(uri))
        }
    private val mImportLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            mViewModel.emit(BackupRestoreUiIntent.RestoreResult(uri))
        }

    /** 提供文件选择与重启事件流。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 绑定页面状态，完成退出时保留最后一个可渲染状态。 */
    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(state) { if (state is BackupRestoreUiState.Finished) finish() }
        BackupRestoreLayout(state, mViewModel::emit)
    }

    /** 分发只能由 Activity 执行的系统动作。 */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        // 文件选择和剪贴板都属于宿主能力，只消费 ViewModel 发出的事件。
        when (viewEvent) {
            BackupRestoreViewEvent.CreateArchive -> mExportLauncher.launch("RPClient-Portable-Data.zip")
            BackupRestoreViewEvent.OpenArchive -> mImportLauncher.launch(
                input = arrayOf(
                    "application/zip",
                    "application/octet-stream",
                ),
            )

            BackupRestoreViewEvent.RestartApp -> restartApp()
            is BackupRestoreViewEvent.CopyDetails -> copyDetails(viewEvent.detail)
            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    /** 执行剪贴板写入，成功后展示本地化的一次性提示。 */
    private fun copyDetails(detail: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(
            ClipData.newPlainText(
                getString(R.string.backup_details_title),
                detail
            )
        )
        Toast.makeText(this, R.string.backup_details_copied, Toast.LENGTH_SHORT).show()
    }

    /** 先将任务交给前台重启页，再结束持有旧数据库和偏好的主进程。 */
    private fun restartApp() {
        val restart =
            Intent.makeRestartActivityTask(ComponentName(this, RestoreRestartActivity::class.java))
        restart.putExtras(Bundle().apply {
            putBinder(
                RestoreRestartActivity.EXTRA_OLD_PROCESS,
                Binder()
            )
        })
        startActivity(restart)
        Process.killProcess(Process.myPid())
    }
}
