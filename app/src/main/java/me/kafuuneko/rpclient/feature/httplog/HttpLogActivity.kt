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

/** HTTP 调试日志宿主，原始数据不经过 Intent 或系统状态保存。 */
class HttpLogActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<HttpLogViewModel>()

    /** 收集页面的一次性复制、跳转与错误提示事件。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 初始化历史列表。 */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(HttpLogUiIntent.Init)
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

    /** 处理剪贴板复制与 JSON 分层查看器导航，不把原始数据写入系统状态。 */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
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
}
