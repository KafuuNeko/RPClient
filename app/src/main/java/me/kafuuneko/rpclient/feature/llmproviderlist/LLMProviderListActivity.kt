package me.kafuuneko.rpclient.feature.llmproviderlist

import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.llmproviderlist.presentation.LLMProviderListUiIntent
import me.kafuuneko.rpclient.feature.llmproviderlist.presentation.LLMProviderListUiState
import me.kafuuneko.rpclient.feature.llmproviderlist.presentation.LLMProviderListViewEvent
import me.kafuuneko.rpclient.feature.llmproviderlist.ui.LLMProviderListLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.ui.permission.launchLocalNetworkAccessRequest
import me.kafuuneko.rpclient.ui.permission.shouldShowLocalNetworkPermissionRationale

/** 模型配置列表页面宿主。 */
class LLMProviderListActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<LLMProviderListViewModel>()
    private val mLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            publishLocalNetworkPermission()
        }

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is LLMProviderListUiState.Finished) finish()
        }

        LLMProviderListLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(LLMProviderListUiIntent.Init)
    }

    override fun onResume() {
        super.onResume()
        publishLocalNetworkPermission()
        mViewModel.emit(LLMProviderListUiIntent.Resume)
    }

    /** 在授权弹窗结束或从设置返回时读取系统的权限说明标记。 */
    private fun publishLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        mViewModel.emit(
            LLMProviderListUiIntent.LocalNetworkPermissionChanged(
                showRationale = shouldShowLocalNetworkPermissionRationale(),
            ),
        )
    }

    /**
     * 处理模型配置列表页发起的系统授权操作。
     * @param viewEvent 当前需要执行的宿主操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        if (viewEvent !is LLMProviderListViewEvent.RequestLocalNetworkAccess) {
            super.onReceivedViewEvent(viewEvent)
            return
        }
        launchLocalNetworkAccessRequest(
            openSettings = viewEvent.openSettings,
            launcher = mLocalNetworkPermission,
        )
    }
}
