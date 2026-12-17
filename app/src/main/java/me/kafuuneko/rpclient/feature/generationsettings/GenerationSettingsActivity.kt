package me.kafuuneko.rpclient.feature.generationsettings

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsUiIntent
import me.kafuuneko.rpclient.feature.generationsettings.presentation.GenerationSettingsUiState
import me.kafuuneko.rpclient.feature.generationsettings.ui.GenerationSettingsLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent

/** 生成参数设置页宿主，仅负责状态收集、恢复刷新与页面结束。 */
class GenerationSettingsActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<GenerationSettingsViewModel>()

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is GenerationSettingsUiState.Finished) finish()
        }

        GenerationSettingsLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(GenerationSettingsUiIntent.Init)
    }

    override fun onResume() {
        super.onResume()
        mViewModel.emit(GenerationSettingsUiIntent.Resume)
    }
}
