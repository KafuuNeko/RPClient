package me.kafuuneko.rpclient.feature.useridentity.presentation

/** 用户身份设置页可接收的全部用户意图。 */
sealed class UserIdentityUiIntent {
    data object Init : UserIdentityUiIntent()

    data object Resume : UserIdentityUiIntent()

    data object Back : UserIdentityUiIntent()

    data class SelectPersona(val id: Long) : UserIdentityUiIntent()

    data object ShowCreatePersona : UserIdentityUiIntent()

    data class ChangeCreatePersonaDraft(val value: String) : UserIdentityUiIntent()

    data object ConfirmCreatePersona : UserIdentityUiIntent()

    data object ShowDeletePersona : UserIdentityUiIntent()

    data class ConfirmDeletePersona(val confirmationId: Long) : UserIdentityUiIntent()

    data class ChangeUserName(
        val personaId: Long,
        val value: String,
    ) : UserIdentityUiIntent()

    data class ChangeUserDescription(
        val personaId: Long,
        val value: String,
    ) : UserIdentityUiIntent()

    data object ShowDescriptionEditor : UserIdentityUiIntent()

    data class ChangeDescriptionEditorDraft(val value: String) : UserIdentityUiIntent()

    data object ConfirmDescriptionEditor : UserIdentityUiIntent()

    data object PickAvatarClick : UserIdentityUiIntent()

    data class AvatarCropped(
        val personaId: Long,
        val fileUuid: String,
    ) : UserIdentityUiIntent()

    data object ClearAvatar : UserIdentityUiIntent()

    data object DismissDialog : UserIdentityUiIntent()
}
