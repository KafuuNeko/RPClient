package me.kafuuneko.rpclient.feature.vectorsettings

import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiIntent
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState
import me.kafuuneko.rpclient.feature.vectorsettings.ui.VectorSettingsLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent

/** 承载本机向量设置与授权页。 */
class VectorSettingsActivity : CoreActivityWithEvent() {
    companion object {
        const val EXTRA_MANAGE = "manage_vector_profiles"
    }

    private val mViewModel by viewModels<VectorSettingsViewModel>()

    /** 复用页面宿主处理保存提示。 */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 旋转后继续观察同一份配置草稿。 */
    @Composable
    override fun ViewContent() {
        val state by mViewModel.uiStateFlow.collectAsState()
        LaunchedEffect(Unit) {
            mViewModel.emit(
                VectorSettingsUiIntent.Init(
                    intent.getBooleanExtra(
                        EXTRA_MANAGE,
                        false
                    )
                )
            )
        }
        LaunchedEffect(state) { if (state is VectorSettingsUiState.Finished) finish() }
        VectorSettingsLayout(uiState = state, emit = { mViewModel.emit(this) })
    }
}
