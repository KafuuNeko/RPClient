package me.kafuuneko.rpclient.feature.httplog.presentation

/** HTTP 日志列表筛选、详情翻页、复制与清理操作。 */
sealed class HttpLogUiIntent {
    data object Init : HttpLogUiIntent()

    data object Back : HttpLogUiIntent()

    data object Refresh : HttpLogUiIntent()

    data object LoadMore : HttpLogUiIntent()

    data class SelectFilter(val filter: HttpLogFilter) : HttpLogUiIntent()

    data class Open(
        val id: Long,
        val side: HttpLogSide,
        val page: Long = 0,
    ) : HttpLogUiIntent()

    data object ToggleBodyFormat : HttpLogUiIntent()

    data class CopySection(val target: HttpLogCopyTarget) : HttpLogUiIntent()

    data object OpenJsonViewer : HttpLogUiIntent()

    data object ShowClear : HttpLogUiIntent()

    data object Dismiss : HttpLogUiIntent()

    data object ConfirmClear : HttpLogUiIntent()
}
