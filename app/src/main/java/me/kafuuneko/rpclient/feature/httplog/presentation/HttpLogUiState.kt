package me.kafuuneko.rpclient.feature.httplog.presentation

import me.kafuuneko.rpclient.utils.JsonSyntaxToken

/** HTTP 日志页当前显示的互斥对话框状态。 */
sealed class HttpLogDialogState {
    data object None : HttpLogDialogState()

    data object ClearConfirm : HttpLogDialogState()
}

/** 文件导出流程的互斥阶段，等待系统保存器时仍可浏览日志。 */
sealed class HttpLogExportState {
    data object None : HttpLogExportState()

    data object Preparing : HttpLogExportState()

    data object Selecting : HttpLogExportState()

    data object Writing : HttpLogExportState()
}

/** HTTP 日志列表的状态筛选维度。 */
enum class HttpLogFilter {
    All,
    Error,
    Success,
}

/** 仅保留分页列表与当前查看的有界调试快照。 */
sealed class HttpLogUiState {
    data object None : HttpLogUiState()

    data class Normal(
        val list: HttpLogListState = HttpLogListState(),
        val filter: HttpLogFilter = HttpLogFilter.All,
        val hasAnyLogs: Boolean = false,
        val detail: HttpLogDetailState? = null,
        val dialogState: HttpLogDialogState = HttpLogDialogState.None,
        val exportState: HttpLogExportState = HttpLogExportState.None,
        val busy: Boolean = false,
    ) : HttpLogUiState()

    data class Finished(val previous: Normal) : HttpLogUiState()
}

/** HTTP 日志列表分页容器。 */
data class HttpLogListState(
    val items: List<HttpLogItem> = emptyList(),
    val hasMore: Boolean = false,
)

/** 列表卡片使用的轻量 HTTP 请求摘要，不携带认证头与正文。 */
data class HttpLogItem(
    val id: Long,
    val method: String,
    val url: String,
    val scheme: String,
    val host: String,
    val path: String,
    val time: String,
    val status: Int?,
    val durationMillis: Long?,
    val failed: Boolean,
)

/** 详情视图方向切换枚举。 */
enum class HttpLogSide { Request, Response }

/** 详情正文展示格式。 */
enum class HttpLogBodyFormat { Formatted, Raw }

/** 详情页单条 HTTP 头部键值。 */
data class HttpLogHeaderItem(
    val name: String,
    val value: String,
)

/** 详情页正文惰性渲染的单个有界文本块，词法区间已投影到块内偏移。 */
data class HttpLogBodyBlock(
    val text: String,
    val jsonTokens: List<JsonSyntaxToken> = emptyList(),
)

/** 允许快速写入剪贴板的短元信息区块；大载荷正文与完整报文统一走流式导出。 */
enum class HttpLogCopyTarget {
    Url,
    Headers,
}

/** 仅在调试详情中持有的有界结构化快照，关闭详情即刻释放。 */
data class HttpLogDetailState(
    val id: Long,
    val side: HttpLogSide,
    val method: String,
    val url: String,
    val host: String,
    val path: String,
    val time: String,
    val protocol: String?,
    val status: Int?,
    val statusMessage: String?,
    val durationMillis: Long?,
    val error: String?,
    val headers: List<HttpLogHeaderItem>,
    val contentType: String?,
    val contentEncoding: String?,
    val rawBytes: Long,
    val bodyCharLimit: Int,
    val rawBody: String,
    val formattedBody: String?,
    val bodyFormat: HttpLogBodyFormat,
    val bodyBlocks: List<HttpLogBodyBlock>,
    val isJsonContent: Boolean,
    val isEventStream: Boolean,
    val isBinary: Boolean,
    val hasMoreBody: Boolean,
    val canLoadMoreBody: Boolean,
    val canOpenJsonViewer: Boolean,
) {
    /** 当前正文卡片实际展示的文本内容。 */
    val displayBody: String
        get() = if (bodyFormat == HttpLogBodyFormat.Formatted && formattedBody != null) {
            formattedBody
        } else {
            rawBody
        }
}
