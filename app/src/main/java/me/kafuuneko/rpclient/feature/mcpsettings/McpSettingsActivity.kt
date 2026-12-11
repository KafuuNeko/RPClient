package me.kafuuneko.rpclient.feature.mcpsettings

import android.os.Bundle
import android.widget.Toast
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsViewEvent
import me.kafuuneko.rpclient.feature.mcpsettings.ui.McpSettingsLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent

/**
 * MCP 服务器管理页宿主 Activity。
 * - 只负责收集状态、触发初始化、处理一次性 ViewEvent 与结束页面。
 * - 业务数据与在途网络任务统一托管于 [McpSettingsViewModel]。
 */
class McpSettingsActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<McpSettingsViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(McpSettingsUiIntent.Init)
    }

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
            is McpSettingsViewEvent.ShowFormattedToast -> {
                val message = getString(viewEvent.messageRes, viewEvent.arg)
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is McpSettingsUiState.Finished) finish()
        }

        McpSettingsLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }
}
