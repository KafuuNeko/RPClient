package me.kafuuneko.rpclient.feature.imagesend.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings

/** 图片发送设置页状态树；输入草稿与已保存配置分离，退出页面即销毁未保存输入。 */
sealed class ImageSendUiState {
    data object None : ImageSendUiState()

    data class Normal(
        val mode: ImageSendMode = ImageSendMode.Auto,
        val maxFileKiB: String = "2048",
        val maxWidth: String = "1536",
        val maxHeight: String = "1536",
        val hasChanges: Boolean = false,
        @param:StringRes val errorResId: Int? = null,
    ) : ImageSendUiState()

    data class Finished(val previous: ImageSendUiState) : ImageSendUiState()

    companion object {
        /**
         * 从已校验偏好创建页面编辑状态。
         *
         * @param settings 当前已保存的图片发送配置。
         * @return 未修改的可编辑状态快照。
         */
        fun from(settings: ImageSendSettings): Normal = Normal(
            mode = settings.mode,
            maxFileKiB = settings.maxFileKiB.toString(),
            maxWidth = settings.maxWidth.toString(),
            maxHeight = settings.maxHeight.toString(),
        )

        /** 构造页面结束状态，避免重复包裹 [Finished] 造成递归渲染。 */
        fun finished(previous: ImageSendUiState): ImageSendUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}
