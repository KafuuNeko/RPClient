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

    override fun getViewEventFlow() = mViewModel.viewEventFlow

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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(SummarySettingsUiIntent.Init)
    }

    override fun onResume() {
        super.onResume()
        mViewModel.emit(SummarySettingsUiIntent.Resume)
    }
}
