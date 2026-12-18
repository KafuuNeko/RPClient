package me.kafuuneko.rpclient.feature.httplog.presentation

import android.net.Uri

/** HTTP 日志列表筛选、连续详情预览、流式导出与清理操作。 */
sealed class HttpLogUiIntent {
    data object Init : HttpLogUiIntent()

    data object Back : HttpLogUiIntent()

    data object Refresh : HttpLogUiIntent()

    data object LoadMore : HttpLogUiIntent()

    data class SelectFilter(val filter: HttpLogFilter) : HttpLogUiIntent()

    data class Open(
        val id: Long,
        val side: HttpLogSide,
    ) : HttpLogUiIntent()

    data object LoadMoreBody : HttpLogUiIntent()

    data object ToggleBodyFormat : HttpLogUiIntent()

    data class CopySection(val target: HttpLogCopyTarget) : HttpLogUiIntent()

    data object ExportBody : HttpLogUiIntent()

    data object ExportExchange : HttpLogUiIntent()

    data class ExportResult(
        val token: String?,
        val uri: Uri?,
    ) : HttpLogUiIntent()

    data object CancelExport : HttpLogUiIntent()

    data object OpenJsonViewer : HttpLogUiIntent()

    data object ShowClear : HttpLogUiIntent()

    data object Dismiss : HttpLogUiIntent()

    data object ConfirmClear : HttpLogUiIntent()
}
