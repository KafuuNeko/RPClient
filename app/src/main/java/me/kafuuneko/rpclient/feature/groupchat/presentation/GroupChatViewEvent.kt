package me.kafuuneko.rpclient.feature.groupchat.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.media.ImageExportMetadata

/** 群聊页交由 Activity 执行的一次性系统动作，避免把消费状态保存在 UiState 中。 */
sealed class GroupChatViewEvent : IViewEvent {
    data object PickImages : GroupChatViewEvent()

    /** 使用原图真实类型与扩展名创建保存目标。 */
    data class SaveImage(val metadata: ImageExportMetadata) : GroupChatViewEvent()

    data class CopyText(val text: String) : GroupChatViewEvent()

    data class OpenExternalUrl(val url: String) : GroupChatViewEvent()

    /** 请求 Android 17 局域网访问权限，或永久拒绝后跳转应用详情页。 */
    data class RequestLocalNetworkAccess(val openSettings: Boolean) : GroupChatViewEvent()
}
