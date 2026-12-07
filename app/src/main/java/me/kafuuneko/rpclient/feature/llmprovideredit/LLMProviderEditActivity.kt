package me.kafuuneko.rpclient.feature.llmprovideredit

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.net.toUri
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiIntent
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditViewEvent
import me.kafuuneko.rpclient.feature.llmprovideredit.ui.LLMProviderEditLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.llm.isLocalNetworkPermissionMissing

/** 模型配置创建与编辑页面宿主。 */
class LLMProviderEditActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<LLMProviderEditViewModel>()
    private val mLocalNetworkPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                mViewModel.emit(
                    LLMProviderEditUiIntent.LocalNetworkPermissionChanged(
                        missing = !granted,
                        requiresSettings = !granted && !shouldShowRequestPermissionRationale(
                            Manifest.permission.ACCESS_LOCAL_NETWORK
                        ),
                    ),
                )
            }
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
        mViewModel.emit(LLMProviderEditUiIntent.LocalNetworkPermissionChanged(missing = isLocalNetworkPermissionMissing()))
    }

    /**
     * 处理模型配置页发起的系统授权操作。
     * @param viewEvent 当前需要执行的宿主操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        if (viewEvent !is LLMProviderEditViewEvent.RequestLocalNetworkAccess) {
            super.onReceivedViewEvent(viewEvent)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return
        // 系统拒绝再次弹出授权时，用户仍可从应用设置更改权限。
        if (viewEvent.openSettings) {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    "package:$packageName".toUri()
                )
            )
        } else {
            mLocalNetworkPermission.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
        }
    }

    companion object {
        const val EXTRA_PROVIDER_ID = "extra_provider_id"
    }
}
