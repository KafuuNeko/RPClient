package me.kafuuneko.rpclient.feature.summarysettings

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsUiIntent
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsUiState
import me.kafuuneko.rpclient.feature.summarysettings.ui.SummarySettingsLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent

/** 摘要记忆设置页宿主，负责状态收集、恢复刷新与退出。 */
class SummarySettingsActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<SummarySettingsViewModel>()

    /**
     * 将页面的一次性事件交给宿主处理。
     *
     * @return 页面事件流。
     */
    override fun getViewEventFlow() = mViewModel.viewEventFlow

    /** 订阅页面状态，在退出状态下结束宿主。 */
    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is SummarySettingsUiState.Finished) finish()
        }

        SummarySettingsLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    /**
     * 通知页面初始化已有设置。
     *
     * @param savedInstanceState 系统保留的宿主状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(SummarySettingsUiIntent.Init)
    }

    /** 返回前台时重新同步其他页面可能修改的配置。 */
    override fun onResume() {
        super.onResume()
        mViewModel.emit(SummarySettingsUiIntent.Resume)
    }
}
