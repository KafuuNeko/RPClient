package me.kafuuneko.rpclient.feature.promptpreset

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.promptpreset.presentation.PromptPresetUiIntent
import me.kafuuneko.rpclient.feature.promptpreset.presentation.PromptPresetUiState
import me.kafuuneko.rpclient.feature.promptpreset.presentation.PromptPresetViewEvent
import me.kafuuneko.rpclient.feature.promptpreset.ui.PromptPresetLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent

/** Prompt 预设管理页面宿主。 */
class PromptPresetActivity : CoreActivityWithEvent() {
    companion object {
        const val EXTRA_PRESET_ID = "preset_id"
    }

    private val mViewModel by viewModels<PromptPresetViewModel>()

    /** 从正则设置页返回时通知预设编辑器刷新绑定版本，避免后续保存沿用旧版本。 */
    override fun onResume() {
        super.onResume()
        mViewModel.emit(PromptPresetUiIntent.Resume)
    }

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is PromptPresetUiState.Finished) finish()
        }

        PromptPresetLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(
            PromptPresetUiIntent.Init(
                intent.getLongExtra(EXTRA_PRESET_ID, -1L)
            )
        )
    }

    /**
     * 分发剪贴板动作及需要动态占位符的本地化提示。
     * @param viewEvent 已由 ViewModel 校验的一次性宿主动作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        // 预设校验事件在宿主解析本地化占位符，复制操作也由宿主访问系统剪贴板。
        when (viewEvent) {
            is PromptPresetViewEvent.ShowInvalidSummaryFormat -> Toast.makeText(
                this,
                getString(
                    R.string.prompt_raw_summary_format_requires_macro,
                    viewEvent.requiredMacro
                ),
                Toast.LENGTH_SHORT,
            ).show()

            is PromptPresetViewEvent.CopyText -> {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(
                    ClipData.newPlainText(
                        getString(R.string.prompt_preset_title),
                        viewEvent.text
                    )
                )
                Toast.makeText(this, R.string.copied_to_clipboard, Toast.LENGTH_SHORT).show()
            }

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }
}
