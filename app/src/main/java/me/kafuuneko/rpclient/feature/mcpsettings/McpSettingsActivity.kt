package me.kafuuneko.rpclient.feature.mcpsettings

import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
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
import me.kafuuneko.rpclient.ui.permission.launchLocalNetworkAccessRequest
import me.kafuuneko.rpclient.ui.permission.shouldShowLocalNetworkPermissionRationale

/**
 * MCP 服务器管理页宿主 Activity。
 * - 只负责收集状态、触发初始化、处理一次性 ViewEvent 与结束页面。
 * - 业务数据与在途网络任务统一托管于 [McpSettingsViewModel]。
 */
class McpSettingsActivity : CoreActivityWithEvent() {
    private val mLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            publishLocalNetworkPermission()
        }

    /** 弹窗结束和从系统设置返回后使用实时授权状态。 */
    private fun publishLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        mViewModel.emit(
            McpSettingsUiIntent.LocalNetworkPermissionChanged(
                showRationale = shouldShowLocalNetworkPermissionRationale(),
            )
        )
    }

    private val mViewModel by viewModels<McpSettingsViewModel>()

    /** 从设置返回时同步系统授权，不主动发起网络请求。 */
    override fun onResume() {
        super.onResume()
        publishLocalNetworkPermission()
    }

    /**
     * 初始化服务器管理页面，已有页面状态由 ViewModel 复用。
     *
     * @param savedInstanceState 系统保留的宿主恢复状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(McpSettingsUiIntent.Init)
    }

    /**
     * 将一次性操作交给当前宿主收集。
     *
     * @return 当前页面的一次性事件流。
     */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /**
     * 处理局域网授权和含状态码的提示，其余操作交由基类分发。
     *
     * @param viewEvent 需要由宿主执行的一次性操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        // 系统授权交由宿主处理，结果由同一入口同步回当前列表或详情。
        if (viewEvent is McpSettingsViewEvent.RequestLocalNetworkAccess) {
            launchLocalNetworkAccessRequest(
                openSettings = viewEvent.openSettings,
                launcher = mLocalNetworkPermission,
            )
            return
        }
        when (viewEvent) {
            is McpSettingsViewEvent.ShowFormattedToast -> {
                val message = getString(viewEvent.messageRes, viewEvent.arg)
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    /** 渲染服务器列表或子页面，收到结束状态后关闭宿主。 */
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
