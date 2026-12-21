package me.kafuuneko.rpclient.feature.imagesend.presentation

import me.kafuuneko.rpclient.feature.imagesend.model.ImageSendField
import me.kafuuneko.rpclient.libs.media.ImageSendMode

/** 图片发送设置页可接收的全部用户意图。 */
sealed class ImageSendUiIntent {
    data object Init : ImageSendUiIntent()

    data object Back : ImageSendUiIntent()

    data class SelectMode(val mode: ImageSendMode) : ImageSendUiIntent()

    data class ChangeLimit(
        val field: ImageSendField,
        val value: String,
    ) : ImageSendUiIntent()

    data object SaveLimits : ImageSendUiIntent()

    data object RefreshCaptionModels : ImageSendUiIntent()

    data class ToggleCaptions(val enabled: Boolean) : ImageSendUiIntent()

    data class SelectCaptionProvider(val id: Long) : ImageSendUiIntent()

    data class ShowCaptionDialog(val dialog: ImageCaptionDialog?) : ImageSendUiIntent()

    data object ClearCaptionCache : ImageSendUiIntent()
}
