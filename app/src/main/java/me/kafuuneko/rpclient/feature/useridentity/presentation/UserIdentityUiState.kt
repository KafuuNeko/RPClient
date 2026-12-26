package me.kafuuneko.rpclient.feature.useridentity.presentation

import androidx.compose.ui.graphics.ImageBitmap
import me.kafuuneko.rpclient.libs.room.model.PersonaSelection

/** 用户身份设置页状态树，管理多用户人设、头像及互斥编辑弹窗。 */
sealed class UserIdentityUiState {
    data object None : UserIdentityUiState()

    data class Normal(
        /** 当前选中人设的资料、列表与头像状态。 */
        val identityState: UserIdentityContentState,
        /** 当前页面互斥展示的弹窗状态。 */
        val dialogState: UserIdentityDialogState = UserIdentityDialogState.None,
    ) : UserIdentityUiState()

    data class Finished(val previous: UserIdentityUiState) : UserIdentityUiState()

    companion object {
        /**
         * 构造页面结束状态，避免重复包裹 [Finished] 造成递归渲染。
         *
         * @param previous 退出前最后一次可渲染的状态。
         * @return 保留原画面的结束状态。
         */
        fun finished(previous: UserIdentityUiState): UserIdentityUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 用户身份编辑卡片的可渲染内容。 */
data class UserIdentityContentState(
    val persona: PersonaSelection = PersonaSelection(),
    val userName: String,
    val userDescription: String,
    val avatarState: UserIdentityAvatarState,
)

/**
 * 用户头像配置状态。
 *
 * [Configured.image] 允许为空，以保留“头像已配置但文件暂时无法解码”时的清除入口。
 */
sealed class UserIdentityAvatarState {
    data object None : UserIdentityAvatarState()

    data class Configured(val image: ImageBitmap?) : UserIdentityAvatarState()
}

/** 用户身份设置页互斥弹窗状态。 */
sealed class UserIdentityDialogState {
    data object None : UserIdentityDialogState()

    data class CreatePersona(val name: String = "") : UserIdentityDialogState()

    data class DeletePersona(
        val confirmationId: Long,
        val name: String,
        val isLast: Boolean,
        val memoryCount: Int,
        val characterCount: Int,
        val chatCount: Int,
        val groupCount: Int,
        val isDeleting: Boolean = false,
    ) : UserIdentityDialogState()

    data class EditDescription(
        val personaId: Long,
        val draftText: String,
    ) : UserIdentityDialogState()
}
