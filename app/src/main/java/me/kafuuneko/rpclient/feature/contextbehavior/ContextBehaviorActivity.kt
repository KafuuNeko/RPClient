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
            if (uiState is ContextBehaviorUiState.Finished) finish()
        }

        ContextBehaviorLayout(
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
        mViewModel.emit(ContextBehaviorUiIntent.Init)
    }

    /** 返回前台时重新同步其他页面可能修改的配置。 */
    override fun onResume() {
        super.onResume()
        mViewModel.emit(ContextBehaviorUiIntent.Resume)
    }
}
