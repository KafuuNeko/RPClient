package me.kafuuneko.rpclient.feature.useridentity

import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import me.kafuuneko.rpclient.feature.imagecrop.ImageCropActivity
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiIntent
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityUiState
import me.kafuuneko.rpclient.feature.useridentity.presentation.UserIdentityViewEvent
import me.kafuuneko.rpclient.feature.useridentity.ui.UserIdentityLayout
import me.kafuuneko.rpclient.libs.core.CoreActivityWithEvent
import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.room.entity.UserPersona

/** 用户身份设置页宿主，仅负责状态收集、系统头像选取裁剪与页面结束。 */
class UserIdentityActivity : CoreActivityWithEvent() {
    private var mAvatarPersonaId: Long = UserPersona.INITIAL_ID

    private val mViewModel by viewModels<UserIdentityViewModel>()

    /** 选图结果仅交由裁剪页处理，宿主不直接读取或持久化图像。 */
    private val mAvatarPickerLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            uri?.let { targetUri ->
                mImageCropLauncher.launch(ImageCropActivity.createIntent(this, targetUri))
            }
        }

    /** 裁剪完成后将结果文件 UUID 交回 ViewModel 写入指定人设。 */
    private val mImageCropLauncher = registerForActivityResult(StartActivityForResult()) { result ->
        ImageCropActivity.getResultFileUuid(result.data)?.let { fileUuid ->
            mViewModel.emit(
                UserIdentityUiIntent.AvatarCropped(
                    personaId = mAvatarPersonaId,
                    fileUuid = fileUuid,
                ),
            )
        }
    }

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
            if (uiState is UserIdentityUiState.Finished) finish()
        }

        UserIdentityLayout(
            uiState = uiState,
            emit = { mViewModel.emit(this) },
        )
    }

    /**
     * 恢复待绑定头像的目标人设 ID，并触发页面状态初始化。
     *
     * @param savedInstanceState 系统保留的宿主状态。
     */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mAvatarPersonaId =
            savedInstanceState?.getLong(KEY_AVATAR_PERSONA_ID, UserPersona.INITIAL_ID)
                ?: UserPersona.INITIAL_ID
        mViewModel.emit(UserIdentityUiIntent.Init)
    }

    /**
     * 宿主重建时保留本次头像裁剪的目标人设归属。
     *
     * @param outState 用于恢复头像归属的状态容器。
     */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_AVATAR_PERSONA_ID, mAvatarPersonaId)
    }

    /** 返回前台时重新同步其他页面可能修改的配置。 */
    override fun onResume() {
        super.onResume()
        mViewModel.emit(UserIdentityUiIntent.Resume)
    }

    /**
     * 处理打开系统图片选择器事件，其余公共事件交由基类分发。
     *
     * @param viewEvent 人设页发出的宿主操作。
     */
    override suspend fun onReceivedViewEvent(viewEvent: IViewEvent) {
        when (viewEvent) {
            is UserIdentityViewEvent.OpenAvatarPicker -> {
                // 在拉起外部选择器前固定目标人设，避免返回时写入变更后的默认项。
                mAvatarPersonaId = viewEvent.personaId
                mAvatarPickerLauncher.launch("image/*")
            }

            else -> super.onReceivedViewEvent(viewEvent)
        }
    }

    companion object {
        private const val KEY_AVATAR_PERSONA_ID = "avatarPersonaId"
    }
}
