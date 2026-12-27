package me.kafuuneko.rpclient.feature.llmprovideredit

import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiIntent
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditViewEvent
import me.kafuuneko.rpclient.feature.llmprovideredit.ui.LLMProviderEditLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.ui.permission.launchLocalNetworkAccessRequest
import me.kafuuneko.rpclient.ui.permission.shouldShowLocalNetworkPermissionRationale
import me.kafuuneko.rpclient.utils.safeOpenExternalUrl

/** 模型配置创建与编辑页面宿主。 */
class LLMProviderEditActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<LLMProviderEditViewModel>()
    private val mLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            publishLocalNetworkPermission()
        }

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is LLMProviderEditUiState.Finished) finish()
        }

        LLMProviderEditLayout(
            uiState = uiState,
            editorHeaders = mViewModel::customHeadersForEditor,
            emit = { mViewModel.emit(this) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val providerId = intent.getLongExtra(EXTRA_PROVIDER_ID, 0L).takeIf { it > 0L }
        mViewModel.emit(LLMProviderEditUiIntent.Init(providerId))
    }

    /** 从系统设置返回或编辑页重建时重新读取实际权限。 */
    override fun onResume() {
        super.onResume()
        publishLocalNetworkPermission()
    }

    /** 在授权弹窗结束或从设置返回时读取系统的权限说明标记。 */
    private fun publishLocalNetworkPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        mViewModel.emit(
            LLMProviderEditUiIntent.LocalNetworkPermissionChanged(
                showRationale = shouldShowLocalNetworkPermissionRationale(),
            ),
        )
    }

    /**
     * 处理模型配置页发起的宿主操作（局域网授权与打开外部创建链接）。
     * @param viewEvent 当前需要执行的宿主操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
            is LLMProviderEditViewEvent.RequestLocalNetworkAccess -> launchLocalNetworkAccessRequest(
                openSettings = viewEvent.openSettings,
                launcher = mLocalNetworkPermission,
            )

            is LLMProviderEditViewEvent.OpenExternalUrl -> safeOpenExternalUrl(url = viewEvent.url)
            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    companion object {
        const val EXTRA_PROVIDER_ID = "extra_provider_id"
    }
}
