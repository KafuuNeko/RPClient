package me.kafuuneko.rpclient.feature.useridentity.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent

/** 用户身份设置页需要宿主执行的一次性系统动作。 */
sealed class UserIdentityViewEvent : IViewEvent {
    data class OpenAvatarPicker(val personaId: Long) : UserIdentityViewEvent()
}
