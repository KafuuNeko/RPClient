package me.kafuuneko.rpclient.feature.mcpsettings.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.core.IViewEvent

/** MCP 管理页特有的一次性宿主事件。 */
sealed interface McpSettingsViewEvent : IViewEvent {
    data class RequestLocalNetworkAccess(val openSettings: Boolean) : McpSettingsViewEvent

    /** 展示带单个整型参数（如 HTTP 状态码）的本地化 Toast 提示。 */
    data class ShowFormattedToast(
        @param:StringRes val messageRes: Int,
        val arg: Int,
    ) : McpSettingsViewEvent
}
