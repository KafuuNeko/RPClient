package me.kafuuneko.rpclient.feature.contextbehavior

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.contextbehavior.presentation.ContextBehaviorUiIntent
import me.kafuuneko.rpclient.feature.contextbehavior.presentation.ContextBehaviorUiState
import me.kafuuneko.rpclient.feature.contextbehavior.ui.ContextBehaviorLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent

/** 上下文与提示词行为设置页宿主，负责状态收集与页面结束。 */
class ContextBehaviorActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<ContextBehaviorViewModel>()

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is ContextBehaviorUiState.Finished) finish()
        }

        ContextBehaviorLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(ContextBehaviorUiIntent.Init)
    }

    override fun onResume() {
        super.onResume()
        mViewModel.emit(ContextBehaviorUiIntent.Resume)
    }
}
