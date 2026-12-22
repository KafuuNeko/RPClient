package me.kafuuneko.rpclient.feature.httplog

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.PersistableBundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiIntent
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogViewEvent
import me.kafuuneko.rpclient.feature.httplog.ui.HttpLogLayout
import me.kafuuneko.rpclient.feature.jsonviewer.JsonViewerActivity
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.httplog.CreateHttpLogDocumentContract

/** HTTP 调试日志宿主，原始数据不经过 Intent 或系统状态保存。 */
class HttpLogActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<HttpLogViewModel>()
    private var mPendingExportToken: String? = null
    private val mExportLauncher =
        registerForActivityResult(CreateHttpLogDocumentContract()) { uri ->
            val token = mPendingExportToken
            mPendingExportToken = null
            mViewModel.emit(HttpLogUiIntent.ExportResult(token = token, uri = uri))
        }

    /** 收集页面的一次性复制、导出、跳转与错误提示事件。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /**
     * 初始化历史列表并恢复未完成的导出任务标识。
     *
     * @param savedInstanceState 系统保留的宿主状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        mPendingExportToken = savedInstanceState?.getString(EXPORT_TOKEN)
        super.onCreate(savedInstanceState)
        mViewModel.emit(HttpLogUiIntent.Init)
    }

    /**
     * 仅保存随机导出任务标识用于承接系统回调，不保存任何原始日志内容。
     *
     * @param outState 用于恢复导出任务标识的状态容器。
     */
    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(EXPORT_TOKEN, mPendingExportToken)
        super.onSaveInstanceState(outState)
    }

    /** 仅由宿主结束页面。 */
    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(state) {
            if (state is HttpLogUiState.Finished) finish()
        }
        HttpLogLayout(
            state = state,
            emit = { mViewModel.emit(this) },
        )
    }

    /**
     * 处理剪贴板复制、系统文件导出与 JSON 分层查看器导航，不把原始数据写入系统状态。
     *
     * @param viewEvent 详情页发出的系统操作请求。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        // 系统保存器异常无法拉起时立即通知 ViewModel 清理冻结快照并恢复状态。
        when (viewEvent) {
            is HttpLogViewEvent.OpenExporter -> {
                if (!mViewModel.isExportPending(viewEvent.export.token)) return
                mPendingExportToken = viewEvent.export.token
                try {
                    mExportLauncher.launch(viewEvent.export)
                } catch (_: Exception) {
                    mPendingExportToken = null
                    mViewModel.emit(
                        HttpLogUiIntent.ExportResult(token = viewEvent.export.token, uri = null),
                    )
                    Toast.makeText(this, R.string.json_export_failed, Toast.LENGTH_SHORT).show()
                }
            }

            is HttpLogViewEvent.CopyText -> copySensitiveText(viewEvent.text)
            is HttpLogViewEvent.OpenJson -> {
                startActivity(JsonViewerActivity.newIntent(this, viewEvent.title, viewEvent.json))
            }

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    /** 写入剪贴板并在 Android 13 及以上标记敏感内容，防止明文密钥在系统浮窗中回显。 */
    private fun copySensitiveText(text: String) {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = ClipData.newPlainText(getString(R.string.http_logs), text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        clipboard.setPrimaryClip(clip)
        Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
    }

    private companion object {
        const val EXPORT_TOKEN = "http_log_export_token"
    }
}
