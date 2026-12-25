package me.kafuuneko.rpclient.feature.imagesend

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.imagesend.model.ImageSendField
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageCaptionDialog
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageCaptionSettingsState
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiIntent
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialogItem
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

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
), KoinComponent {
    private val mModels by inject<LLMRepository>()
    private val mCaptions by inject<ImageCaptionRepository>()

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

    /**
     * 切换后续请求的发送模式，同时保留既有自定义上限数值。
     *
     * @param intent 后续请求使用的图片发送方式。
     */
    @UiIntentObserver(ImageSendUiIntent.SelectMode::class)
    private fun onSelectMode(intent: ImageSendUiIntent.SelectMode) {
        val uiState = getOrNull<ImageSendUiState.Normal>() ?: return
        if (uiState.mode == intent.mode) return
        val settings = ImageSendSettings.decode(AppModel.imageSendSettings).copy(mode = intent.mode)
        AppModel.imageSendSettings = settings.encode()
        ImageSendUiState.from(settings).copy(captions = uiState.captions).setup()
    }

    /**
     * 记录自定义限制字段的编辑草稿，校验失败前不写入持久偏好。
     *
     * @param intent 待校验的图片限制值。
     */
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
            ImageSendUiState.from(settings).copy(captions = uiState.captions)
        } else {
            uiState.copy(errorResId = R.string.image_send_invalid_limits)
        }
        updated.setup()
    }

    /** 返回设置页时更新模型信息，保持压缩选项和未保存的数值草稿。 */
    @UiIntentObserver(ImageSendUiIntent.RefreshCaptionModels::class)
    private suspend fun onRefreshCaptionModels() {
        if (!isStateOf<ImageSendUiState.Normal>()) return
        val providers = withContext(Dispatchers.IO) {
            mModels.getEnabledProviders().map { provider ->
                ProviderPickerDialogItem(
                    id = provider.id,
                    name = provider.name,
                    providerType = provider.providerType,
                    model = provider.model,
                    isConfigured = provider.baseUrl.isNotBlank() && provider.model.isNotBlank(),
                )
            }
        }
        // IO 返回后读取最新子状态再合并，避免覆盖期间用户触发的弹窗或清理态变更。
        val latest = getOrNull<ImageSendUiState.Normal>()?.captions ?: return
        // 不自动替换已失效的显式配置，避免意外更换图片接收方。
        updateCaptions(
            latest.copy(
                enabled = AppModel.imageCaptionEnabled,
                selectedProviderId = AppModel.imageCaptionLLMProvider,
                globalProviderId = AppModel.currentLLMProvider,
                providers = providers,
            )
        )
    }

    private fun updateCaptions(captions: ImageCaptionSettingsState) {
        getOrNull<ImageSendUiState.Normal>()?.copy(captions = captions)?.setup()
    }

    /**
     * 开关仅影响后续请求，不回填历史。
     *
     * @param intent 图片描述功能开关。
     */
    @UiIntentObserver(ImageSendUiIntent.ToggleCaptions::class)
    private fun onToggleCaptions(intent: ImageSendUiIntent.ToggleCaptions) {
        val state = getOrNull<ImageSendUiState.Normal>()?.captions ?: return
        AppModel.imageCaptionEnabled = intent.enabled
        updateCaptions(state.copy(enabled = intent.enabled))
    }

    /**
     * 仅接受可见模型或跟随全局。
     *
     * @param intent 所选识图模型或跟随全局的选项。
     */
    @UiIntentObserver(ImageSendUiIntent.SelectCaptionProvider::class)
    private fun onSelectCaptionProvider(intent: ImageSendUiIntent.SelectCaptionProvider) {
        val state = getOrNull<ImageSendUiState.Normal>()?.captions ?: return
        if (intent.id != 0L && state.providers.none { it.id == intent.id }) return
        AppModel.imageCaptionLLMProvider = intent.id
        updateCaptions(state.copy(selectedProviderId = intent.id, dialog = null))
    }

    /**
     * 清理提交期间保持确认框可见。
     *
     * @param intent 需要显示的图片描述对话框。
     */
    @UiIntentObserver(ImageSendUiIntent.ShowCaptionDialog::class)
    private fun onShowCaptionDialog(intent: ImageSendUiIntent.ShowCaptionDialog) {
        val state = getOrNull<ImageSendUiState.Normal>()?.captions ?: return
        if (!state.clearing) updateCaptions(state.copy(dialog = intent.dialog))
    }

    /** 清除共享缓存，已绑定描述继续随消息保存。 */
    @UiIntentObserver(ImageSendUiIntent.ClearCaptionCache::class)
    private suspend fun onClearCaptionCache() {
        val state = getOrNull<ImageSendUiState.Normal>()?.captions ?: return
        if (state.clearing || state.dialog != ImageCaptionDialog.Clear) return
        // 进入清理加载态，防止重复点击提交并发清空事务。
        updateCaptions(state.copy(clearing = true))
        val notice = try {
            mCaptions.clear()
            R.string.success
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            R.string.error
        }
        // 读取最新子状态收起弹窗，避免覆盖清理期间后台同步的模型列表。
        val latest = getOrNull<ImageSendUiState.Normal>()?.captions ?: return
        updateCaptions(latest.copy(clearing = false, dialog = null))
        AppViewEvent.PopupToastMessageByResId(notice).tryEmit()
    }
}
