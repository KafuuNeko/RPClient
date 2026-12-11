package me.kafuuneko.rpclient.feature.llmproviderlist.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent

/** 模型配置列表页由宿主执行的系统授权操作。 */
sealed class LLMProviderListViewEvent : IViewEvent {
    /** 请求 Android 17 局域网访问权限，或永久拒绝后跳转应用详情页。 */
    data class RequestLocalNetworkAccess(val openSettings: Boolean) : LLMProviderListViewEvent()
}
