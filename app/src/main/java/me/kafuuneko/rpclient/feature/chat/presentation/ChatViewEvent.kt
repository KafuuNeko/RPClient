package me.kafuuneko.rpclient.feature.chat.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.media.ImageExportMetadata

/** 单聊页面需要 Activity 执行的剪贴板、文件选择和页面跳转事件。 */
sealed class ChatViewEvent : IViewEvent {
    data object PickImages : ChatViewEvent()

    /** 使用原图真实类型与扩展名创建保存目标。 */
    data class SaveImage(val metadata: ImageExportMetadata) : ChatViewEvent()

    data class CopyText(val text: String) : ChatViewEvent()

    data class OpenExternalUrl(val url: String) : ChatViewEvent()

    data class OpenSession(val sessionId: String) : ChatViewEvent()

    data class OpenChatExporter(val fileName: String) : ChatViewEvent()

    /** 请求 Android 17 局域网访问权限，或永久拒绝后跳转应用详情页。 */
    data class RequestLocalNetworkAccess(val openSettings: Boolean) : ChatViewEvent()
}
