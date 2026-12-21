package me.kafuuneko.rpclient.feature.imagesend

import android.os.Bundle
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiIntent
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiState
import me.kafuuneko.rpclient.feature.imagesend.ui.ImageSendLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent

/** 图片发送设置页宿主，负责状态收集与页面结束。 */
class ImageSendActivity : CoreActivityWithEvent() {
    private val mViewModel by viewModels<ImageSendViewModel>()

    override fun getViewEventFlow() = mViewModel.viewEventFlow

    @Composable
    override fun ViewContent() {
        val uiState by mViewModel.uiStateFlow.collectAsState()

        LaunchedEffect(uiState) {
            if (uiState is ImageSendUiState.Finished) finish()
        }

        ImageSendLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    override fun onResume() {
        super.onResume()
        mViewModel.emit(ImageSendUiIntent.RefreshCaptionModels)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mViewModel.emit(ImageSendUiIntent.Init)
    }
}
