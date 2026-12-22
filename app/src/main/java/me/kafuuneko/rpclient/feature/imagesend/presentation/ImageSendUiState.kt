package me.kafuuneko.rpclient.feature.imagesend.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialogItem

/** 图片发送设置页状态树；输入草稿与已保存配置分离，退出页面即销毁未保存输入。 */
sealed class ImageSendUiState {
    data object None : ImageSendUiState()

    data class Normal(
        val captions: ImageCaptionSettingsState = ImageCaptionSettingsState(),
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

        /**
         * 构造页面结束状态，避免重复包裹 [Finished] 造成递归渲染。
         *
         * @param previous 退出前最后一次可渲染的状态。
         * @return 保留原画面的结束状态。
         */
        fun finished(previous: ImageSendUiState): ImageSendUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 只向界面提供识图配置摘要，密钥与网络地址留在仓库。 */
data class ImageCaptionSettingsState(
    val enabled: Boolean = false,
    val selectedProviderId: Long = 0L,
    val globalProviderId: Long = 0L,
    val providers: List<ProviderPickerDialogItem> = emptyList(),
    val dialog: ImageCaptionDialog? = null,
    val clearing: Boolean = false,
) {
    private val mEffectiveId get() = if (selectedProviderId == 0L) globalProviderId else selectedProviderId
    val selected get() = providers.firstOrNull { it.id == mEffectiveId }
    val globalProvider get() = providers.firstOrNull { it.id == globalProviderId }
}

/** 同一时间只显示帮助说明、模型选择器或缓存清理确认弹窗。 */
enum class ImageCaptionDialog { Help, Provider, Clear }
