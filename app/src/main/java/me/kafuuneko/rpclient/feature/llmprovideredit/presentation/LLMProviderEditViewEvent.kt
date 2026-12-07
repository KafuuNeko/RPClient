package me.kafuuneko.rpclient.feature.llmprovideredit.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent

/** 模型配置编辑页交给 Activity 执行的一次性操作。 */
internal sealed class LLMProviderEditViewEvent : IViewEvent {
    /**
     * 在用户主动授权时交给宿主处理局域网权限。
     * @param openSettings 系统无法再次询问权限时打开应用设置。
     */
    data class RequestLocalNetworkAccess(val openSettings: Boolean) : LLMProviderEditViewEvent()
}
