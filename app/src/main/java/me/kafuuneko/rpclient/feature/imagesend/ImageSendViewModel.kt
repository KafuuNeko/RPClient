package me.kafuuneko.rpclient.feature.imagesend

import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.imagesend.model.ImageSendField
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiIntent
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings

/**
 * 图片发送设置页的状态持有者。
 *
 * 核心职责：
 * - 管理图片发送模式（自动压缩 / 原图 / 自定义上限）的持久化切换。
 * - 在独立生命周期内托管自定义上限草稿，仅在整组参数通过校验后一次性写入 [AppModel]。
 * - 切出应用返回时不覆盖正在编辑的草稿，退出页面时随 ViewModel 自然释放未保存修改。
 */
class ImageSendViewModel : CoreViewModelWithEvent<ImageSendUiIntent, ImageSendUiState>(
    initStatus = ImageSendUiState.None,
) {

    /** 初始化加载已保存的图片发送配置。 */
    @UiIntentObserver(ImageSendUiIntent.Init::class)
    private fun onInit() {
        if (!isStateOf<ImageSendUiState.None>()) return
        ImageSendUiState.from(ImageSendSettings.decode(AppModel.imageSendSettings)).setup()
    }

    /** 结束页面并保留上一帧画面；未保存草稿随页面销毁自然丢弃。 */
    @UiIntentObserver(ImageSendUiIntent.Back::class)
    private fun onBack() {
        if (uiStateFlow.value is ImageSendUiState.Finished) return
        ImageSendUiState.finished(uiStateFlow.value).setup()
    }

    /** 切换后续请求的发送模式，同时保留既有自定义上限数值。 */
    @UiIntentObserver(ImageSendUiIntent.SelectMode::class)
    private fun onSelectMode(intent: ImageSendUiIntent.SelectMode) {
        val uiState = getOrNull<ImageSendUiState.Normal>() ?: return
        if (uiState.mode == intent.mode) return
        val settings = ImageSendSettings.decode(AppModel.imageSendSettings).copy(mode = intent.mode)
        AppModel.imageSendSettings = settings.encode()
        ImageSendUiState.from(settings).setup()
    }

    /** 记录自定义限制字段的编辑草稿，校验失败前不写入持久偏好。 */
    @UiIntentObserver(ImageSendUiIntent.ChangeLimit::class)
    private fun onChangeLimit(intent: ImageSendUiIntent.ChangeLimit) {
        val uiState = getOrNull<ImageSendUiState.Normal>() ?: return
        if (uiState.mode != ImageSendMode.Custom) return
        val edited = when (intent.field) {
            ImageSendField.FileKiB -> uiState.copy(maxFileKiB = intent.value)
            ImageSendField.Width -> uiState.copy(maxWidth = intent.value)
            ImageSendField.Height -> uiState.copy(maxHeight = intent.value)
        }
        edited.copy(hasChanges = true, errorResId = null).setup()
    }

    /** 整组校验自定义发送限制，通过后一次性落库，避免后台请求读到半成品配置。 */
    @UiIntentObserver(ImageSendUiIntent.SaveLimits::class)
    private fun onSaveLimits() {
        val uiState = getOrNull<ImageSendUiState.Normal>() ?: return
        if (uiState.mode != ImageSendMode.Custom) return
        // 保留原始输入以便用户修正，不将非法文本静默钳制成意外阈值。
        val settings = ImageSendSettings(
            mode = uiState.mode,
            maxFileKiB = uiState.maxFileKiB.trim().toIntOrNull() ?: 0,
            maxWidth = uiState.maxWidth.trim().toIntOrNull() ?: 0,
            maxHeight = uiState.maxHeight.trim().toIntOrNull() ?: 0,
        )
        val updated = if (settings.isValid()) {
            AppModel.imageSendSettings = settings.encode()
            ImageSendUiState.from(settings)
        } else {
            uiState.copy(errorResId = R.string.image_send_invalid_limits)
        }
        updated.setup()
    }
}
