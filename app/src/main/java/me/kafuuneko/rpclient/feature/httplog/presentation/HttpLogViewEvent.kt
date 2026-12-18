package me.kafuuneko.rpclient.feature.httplog.presentation

import me.kafuuneko.rpclient.libs.core.IViewEvent
import me.kafuuneko.rpclient.libs.httplog.PreparedHttpLogExport

/** HTTP 调试日志页的一次性宿主事件，原始数据仅在进程内传递。 */
sealed class HttpLogViewEvent : IViewEvent {
    data class CopyText(val text: String) : HttpLogViewEvent()

    data class OpenJson(
        val title: String,
        val json: String,
    ) : HttpLogViewEvent()

    data class OpenExporter(val export: PreparedHttpLogExport) : HttpLogViewEvent()
}
