package me.kafuuneko.rpclient.feature.httplog

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.httplog.model.analyzeHttpBody
import me.kafuuneko.rpclient.feature.httplog.model.buildHttpBodyBlocks
import me.kafuuneko.rpclient.feature.httplog.model.extractHeaderValue
import me.kafuuneko.rpclient.feature.httplog.model.extractShortMediaType
import me.kafuuneko.rpclient.feature.httplog.model.parseHttpHeaders
import me.kafuuneko.rpclient.feature.httplog.model.parseHttpLogUrl
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogBodyFormat
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogCopyTarget
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDetailState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDialogState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogExportState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogFilter
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogItem
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogListState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogSide
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiIntent
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogViewEvent
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.httplog.HttpLogExportRepository
import me.kafuuneko.rpclient.libs.httplog.PreparedHttpLogExport
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.model.HttpLogOverview
import me.kafuuneko.rpclient.libs.room.repository.HttpLogPreview
import me.kafuuneko.rpclient.libs.room.repository.HttpRequestLogRepository
import me.kafuuneko.rpclient.utils.formatTimestamp
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * HTTP 日志页面状态持有者。
 *
 * 核心职责：
 * - 按状态筛选分页加载轻量请求摘要，不将认证头或正文载入列表状态。
 * - 用户进入详情后按有界预算连续读取正文并切分为 2 KB 虚拟化渲染块，支持向下增量追加。
 * - 大载荷正文与完整 HTTP 交换报文通过流式冻结文件导出，彻底规避剪贴板长度限制与 OOM。
 * - 返回或关闭详情后立即释放原始内容，退出页面时自动取消并清理未完成的导出快照。
 */
class HttpLogViewModel : CoreViewModelWithEvent<HttpLogUiIntent, HttpLogUiState>(
    HttpLogUiState.None,
), KoinComponent {
    private val mLogs by inject<HttpRequestLogRepository>()
    private val mExporter by inject<HttpLogExportRepository>()
    private var mExportJob: Job? = null
    private var mPreparedExport: PreparedHttpLogExport? = null
    private var mExportGeneration = 0L
    private var mLoadGeneration = 0L

    /**
     * 系统保存选择器启动前确认事件仍属于当前导出任务，忽略已取消的排队事件。
     *
     * @param token 保存器事件携带的任务标识。
     * @return 该任务是否仍在等待选择文件。
     */
    fun isExportPending(token: String): Boolean =
        mPreparedExport?.token == token &&
            getOrNull<HttpLogUiState.Normal>()?.exportState == HttpLogExportState.Selecting

    /** 仅允许在调试模式打开页面，非调试模式立即退出。 */
    @UiIntentObserver(HttpLogUiIntent.Init::class)
    private fun onInit() {
        if (!isStateOf<HttpLogUiState.None>()) return
        HttpLogUiState.Normal().setup()
        if (AppModel.debugModeEnabled) onRefresh() else onBack()
    }

    /** 详情关闭时释放原始内容并保留原列表，列表态返回则取消导出并结束页面。 */
    @UiIntentObserver(HttpLogUiIntent.Back::class)
    private fun onBack() {
        if (isStateOf<HttpLogUiState.Finished>()) return
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        mLoadGeneration++
        if (state.detail == null) {
            cancelExport()
            HttpLogUiState.Finished(previous = state).setup()
        } else {
            state.copy(detail = null, busy = false).setup()
        }
    }

    /** 刷新当前列表或详情页，包括仍在接收中的流式响应。 */
    @UiIntentObserver(HttpLogUiIntent.Refresh::class)
    private fun onRefresh() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        val detail = state.detail
        // 列表态按当前筛选重拉首页，详情态原地重载并保留当前预览预算与展示格式。
        if (detail == null) {
            load { current ->
                val list = queryPage(previous = emptyList(), filter = current.filter)
                val hasAny = list.items.isNotEmpty() || mLogs.hasAny()
                current.copy(list = list, hasAnyLogs = hasAny)
            }
        } else {
            openDetail(
                id = detail.id,
                side = detail.side,
                charLimit = detail.bodyCharLimit,
                preferredFormat = detail.bodyFormat,
            )
        }
    }

    /** 追加更早的 HTTP 请求列表记录。 */
    @UiIntentObserver(HttpLogUiIntent.LoadMore::class)
    private fun onLoadMore() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (!state.list.hasMore || state.detail != null) return
        load { current ->
            current.copy(list = queryPage(previous = current.list.items, filter = current.filter))
        }
    }

    /**
     * 切换列表状态筛选条件并从首屏重新加载。
     *
     * @param intent 所选请求状态。
     */
    @UiIntentObserver(HttpLogUiIntent.SelectFilter::class)
    private fun onSelectFilter(intent: HttpLogUiIntent.SelectFilter) {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.detail != null || state.filter == intent.filter) return
        load { current ->
            val list = queryPage(previous = emptyList(), filter = intent.filter)
            val hasAny = list.items.isNotEmpty() || mLogs.hasAny()
            current.copy(
                list = list,
                filter = intent.filter,
                hasAnyLogs = hasAny,
            )
        }
    }

    /**
     * 在用户主动选择的调试详情视图中加载原始头部与首屏连续正文预览。
     *
     * @param intent 要查看的日志标识。
     */
    @UiIntentObserver(HttpLogUiIntent.Open::class)
    private fun onOpen(intent: HttpLogUiIntent.Open) {
        openDetail(
            id = intent.id,
            side = intent.side,
            charLimit = INITIAL_BODY_PREVIEW_CHARS,
            preferredFormat = null,
        )
    }

    /** 在不丢失阅读位置的前提下，继续向下追加正文预览窗口直至应用内上限。 */
    @UiIntentObserver(HttpLogUiIntent.LoadMoreBody::class)
    private fun onLoadMoreBody() {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        if (!detail.canLoadMoreBody) return
        val nextLimit = (detail.bodyCharLimit + BODY_PREVIEW_STEP_CHARS)
            .coerceAtMost(MAX_BODY_PREVIEW_CHARS)
        openDetail(
            id = detail.id,
            side = detail.side,
            charLimit = nextLimit,
            preferredFormat = detail.bodyFormat,
        )
    }

    /** 在完整 JSON 美化展示与原文展示之间切换，并在后台重新切分高亮渲染块。 */
    @UiIntentObserver(HttpLogUiIntent.ToggleBodyFormat::class)
    private fun onToggleBodyFormat() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        val detail = state.detail ?: return
        if (detail.formattedBody == null) return
        val nextFormat = if (detail.bodyFormat == HttpLogBodyFormat.Formatted) {
            HttpLogBodyFormat.Raw
        } else {
            HttpLogBodyFormat.Formatted
        }
        // 在后台重新切分 2 KB 渲染块与词法高亮区间，避免主线程处理大段 JSON 卡顿。
        load { current ->
            val activeDetail = current.detail ?: return@load current
            val nextText = if (nextFormat == HttpLogBodyFormat.Formatted) {
                activeDetail.formattedBody ?: activeDetail.rawBody
            } else {
                activeDetail.rawBody
            }
            val blocks = buildHttpBodyBlocks(
                text = nextText,
                isJsonContent = activeDetail.isJsonContent,
            )
            current.copy(
                detail = activeDetail.copy(
                    bodyFormat = nextFormat,
                    bodyBlocks = blocks,
                ),
            )
        }
    }

    /**
     * 将短小的 URL 或头部交由宿主写入剪贴板，超过安全阈值时拒绝写入以防 Binder 异常。
     *
     * @param intent 需要复制的日志区段。
     */
    @UiIntentObserver(HttpLogUiIntent.CopySection::class)
    private suspend fun onCopySection(intent: HttpLogUiIntent.CopySection) {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        val text = when (intent.target) {
            HttpLogCopyTarget.Url -> detail.url
            HttpLogCopyTarget.Headers -> detail.headers.joinToString("\n") { header ->
                if (header.name.isEmpty()) header.value else "${header.name}: ${header.value}"
            }
        }
        if (text.isEmpty()) return
        // 超过剪贴板安全阈值时自动降级提示，避免超长头或异常地址触发 TransactionTooLargeException。
        if (text.length > MAX_CLIPBOARD_CHARS) {
            AppViewEvent.PopupToastMessageByResId(R.string.http_log_failed).emit()
            return
        }
        HttpLogViewEvent.CopyText(text = text).emit()
    }

    /** 流式冻结当前侧的完整正文并打开系统文件保存器。 */
    @UiIntentObserver(HttpLogUiIntent.ExportBody::class)
    private fun onExportBody() {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        if (detail.rawBytes <= 0L) return
        startExport {
            mExporter.prepareBody(
                logId = detail.id,
                response = detail.side == HttpLogSide.Response,
            )
        }
    }

    /** 流式冻结整次 HTTP 交换（完整请求 + 响应）并打开系统文件保存器。 */
    @UiIntentObserver(HttpLogUiIntent.ExportExchange::class)
    private fun onExportExchange() {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        startExport {
            mExporter.prepareExchange(logId = detail.id)
        }
    }

    /**
     * 校验系统保存器返回结果，取消时释放临时快照，确认后在 IO 线程流式写出。
     *
     * @param intent 导出任务标识及用户选择的目标。
     */
    @UiIntentObserver(HttpLogUiIntent.ExportResult::class)
    private fun onExportResult(intent: HttpLogUiIntent.ExportResult) {
        val prepared = mPreparedExport
        if (prepared == null || prepared.token != intent.token) {
            if (intent.uri != null) {
                AppViewEvent.PopupToastMessageByResId(R.string.json_export_failed).tryEmit()
            }
            return
        }
        if (intent.uri == null) {
            cancelExport()
            updateExportState(HttpLogExportState.None)
            return
        }
        // 仅消费已冻结的快照文件，写入过程不重新查询数据库，避免列表清空造成串写。
        mPreparedExport = null
        val generation = ++mExportGeneration
        updateExportState(HttpLogExportState.Writing)
        mExportJob = viewModelScope.launch {
            try {
                mExporter.write(token = prepared.token, destination = intent.uri)
                AppViewEvent.PopupToastMessageByResId(R.string.json_export_success).emit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (generation == mExportGeneration) {
                    AppViewEvent.PopupToastMessageByResId(R.string.json_export_failed).emit()
                }
            } finally {
                if (generation == mExportGeneration) updateExportState(HttpLogExportState.None)
            }
        }
    }

    /** 用户取消准备或写入中的导出任务并清理私有缓存文件。 */
    @UiIntentObserver(HttpLogUiIntent.CancelExport::class)
    private fun onCancelExport() {
        cancelExport()
        updateExportState(HttpLogExportState.None)
    }

    /** 打开分层 JSON 查看器浏览完整 JSON 正文；预览截断时按需从数据库读取完整文本。 */
    @UiIntentObserver(HttpLogUiIntent.OpenJsonViewer::class)
    private suspend fun onOpenJsonViewer() {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        if (!detail.canOpenJsonViewer) return
        val title = "${detail.method} ${detail.path}"
        if (!detail.hasMoreBody) {
            HttpLogViewEvent.OpenJson(title = title, json = detail.rawBody).emit()
            return
        }
        // 大于首屏预览但处于查看器安全预算内的 JSON，在点击后一次性按需读取完整文本。
        load { current ->
            val fullJson = mLogs.readFullTextIfWithin(
                id = detail.id,
                response = detail.side == HttpLogSide.Response,
                maxChars = MAX_JSON_VIEWER_CHARS,
            )
            if (fullJson != null) {
                HttpLogViewEvent.OpenJson(title = title, json = fullJson).tryEmit()
            } else {
                AppViewEvent.PopupToastMessageByResId(R.string.json_payload_unavailable).tryEmit()
            }
            current
        }
    }

    /** 弹出清空当前 HTTP 日志库的确认对话框。 */
    @UiIntentObserver(HttpLogUiIntent.ShowClear::class)
    private fun onShowClear() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.busy || state.detail != null || !state.hasAnyLogs) return
        state.copy(dialogState = HttpLogDialogState.ClearConfirm).setup()
    }

    /** 关闭当前确认对话框。 */
    @UiIntentObserver(HttpLogUiIntent.Dismiss::class)
    private fun onDismiss() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (!state.busy) state.copy(dialogState = HttpLogDialogState.None).setup()
    }

    /** 确认后仅清空 HTTP 调试日志表，保留模型请求日志。 */
    @UiIntentObserver(HttpLogUiIntent.ConfirmClear::class)
    private fun onConfirmClear() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.dialogState != HttpLogDialogState.ClearConfirm) return
        load {
            mLogs.clear()
            HttpLogUiState.Normal()
        }
    }

    /** 页面彻底销毁时释放未交付的临时导出快照。 */
    override fun onCleared() {
        cancelExport()
        super.onCleared()
    }

    /** 启动独立的冻结导出协程，不阻塞页面返回或取消操作。 */
    private fun startExport(prepare: suspend () -> PreparedHttpLogExport) {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.exportState != HttpLogExportState.None) return
        val generation = ++mExportGeneration
        updateExportState(HttpLogExportState.Preparing)
        // 在独立协程中先冻结临时文件再唤醒系统保存器，避免阻塞返回或取消意图。
        mExportJob = viewModelScope.launch {
            try {
                val prepared = prepare()
                mPreparedExport = prepared
                updateExportState(HttpLogExportState.Selecting)
                HttpLogViewEvent.OpenExporter(export = prepared).emit()
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                if (generation == mExportGeneration) {
                    mPreparedExport?.let { snapshot -> mExporter.discard(snapshot.token) }
                    mPreparedExport = null
                    updateExportState(HttpLogExportState.None)
                    AppViewEvent.PopupToastMessageByResId(R.string.json_export_failed).emit()
                }
            }
        }
    }

    /** 保留当前列表与详情，仅更新导出阶段子状态。 */
    private fun updateExportState(exportState: HttpLogExportState) {
        getOrNull<HttpLogUiState.Normal>()?.copy(exportState = exportState)?.setup()
    }

    /** 中止进行中的导出任务并清理尚未交付的缓存快照。 */
    private fun cancelExport() {
        mExportGeneration++
        mExportJob?.cancel()
        mPreparedExport?.let { snapshot -> mExporter.discard(snapshot.token) }
        mPreparedExport = null
    }

    /**
     * 读取指定交换和方向的有界连续预览，并同步更新列表中对应条目的最新状态。
     *
     * @param id 目标 HTTP 日志主键。
     * @param side 查看请求侧还是响应侧。
     * @param charLimit 本次加载的正文字符预算上限。
     * @param preferredFormat 刷新或增量加载时保留的展示格式，首次打开传 null。
     */
    private fun openDetail(
        id: Long,
        side: HttpLogSide,
        charLimit: Int,
        preferredFormat: HttpLogBodyFormat?,
    ) {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.list.items.none { item -> item.id == id }) return
        load { current ->
            // 从仓库按需读取元信息、字节统计与连续解码前缀，不把大载荷整体载入内存。
            val preview = mLogs.preview(
                id = id,
                response = side == HttpLogSide.Response,
                maxChars = charLimit,
            )
            val detailState = buildDetailState(
                preview = preview,
                side = side,
                charLimit = charLimit,
                preferredFormat = preferredFormat,
            )
            // 同步列表对应项的状态与耗时，返回列表时能反映流式请求的最新终态。
            val refreshedItems = current.list.items.map { existing ->
                if (existing.id == id) preview.log.toListItem() else existing
            }
            current.copy(
                list = current.list.copy(items = refreshedItems),
                detail = detailState,
            )
        }
    }

    /** 将有界预览快照组装为结构化详情状态，并在 IO 线程完成美化与 2 KB 分块高亮。 */
    private fun buildDetailState(
        preview: HttpLogPreview,
        side: HttpLogSide,
        charLimit: Int,
        preferredFormat: HttpLogBodyFormat?,
    ): HttpLogDetailState {
        val log = preview.log
        val parsedUrl = parseHttpLogUrl(log.url)
        // 按当前查看侧解析原始头部与媒体类型元信息。
        val rawHeaders = if (side == HttpLogSide.Response) {
            log.responseHeaders.orEmpty()
        } else {
            log.requestHeaders
        }
        val headers = parseHttpHeaders(rawHeaders)
        val contentType = extractShortMediaType(extractHeaderValue(headers, "Content-Type"))
        val contentEncoding = extractHeaderValue(headers, "Content-Encoding")
            ?.lowercase()
            ?.takeIf { encoding -> encoding.isNotBlank() && encoding != "identity" }
        // 分析正文形态，默认对可完整格式化的 JSON 启用美化并拆分为虚拟化高亮块。
        val analysis = analyzeHttpBody(
            rawBody = preview.body,
            contentType = contentType,
            isBinary = preview.binary,
            hasMore = preview.hasMore,
            rawBytes = preview.rawBytes,
        )
        val bodyFormat = when {
            analysis.formattedBody == null -> HttpLogBodyFormat.Raw
            preferredFormat != null -> preferredFormat
            else -> HttpLogBodyFormat.Formatted
        }
        val activeBody =
            if (bodyFormat == HttpLogBodyFormat.Formatted && analysis.formattedBody != null) {
                analysis.formattedBody
            } else {
                preview.body
            }
        val bodyBlocks = buildHttpBodyBlocks(
            text = activeBody,
            isJsonContent = analysis.isJsonContent,
        )
        return HttpLogDetailState(
            id = log.id,
            side = side,
            method = log.method,
            url = log.url,
            host = parsedUrl.host,
            path = parsedUrl.path,
            time = log.startedAt.formatTimestamp("MM-dd HH:mm:ss"),
            protocol = log.protocol,
            status = log.status,
            statusMessage = log.message?.takeIf { text -> text.isNotBlank() },
            durationMillis = log.durationMillis,
            error = log.error?.takeIf { text -> text.isNotBlank() },
            headers = headers,
            contentType = contentType,
            contentEncoding = contentEncoding,
            rawBytes = preview.rawBytes,
            bodyCharLimit = charLimit,
            rawBody = preview.body,
            formattedBody = analysis.formattedBody,
            bodyFormat = bodyFormat,
            bodyBlocks = bodyBlocks,
            isJsonContent = analysis.isJsonContent,
            isEventStream = analysis.isEventStream,
            isBinary = preview.binary,
            hasMoreBody = preview.hasMore,
            canLoadMoreBody = preview.hasMore && charLimit < MAX_BODY_PREVIEW_CHARS,
            canOpenJsonViewer = analysis.canOpenJsonViewer,
        )
    }

    /** 按筛选维度查询下一页摘要，多取一条以判断是否仍有更多历史记录。 */
    private fun queryPage(
        previous: List<HttpLogItem>,
        filter: HttpLogFilter,
    ): HttpLogListState {
        // 以末条主键作为游标分页并多取一条探测尾页，防止新请求写入造成重复条目。
        val before = previous.lastOrNull()?.id ?: Long.MAX_VALUE
        val limit = PAGE_SIZE + 1
        val rows = when (filter) {
            HttpLogFilter.All -> mLogs.page(before = before, limit = limit)
            HttpLogFilter.Success -> mLogs.pageSuccess(before = before, limit = limit)
            HttpLogFilter.Error -> mLogs.pageFailed(before = before, limit = limit)
        }
        val items = rows.take(PAGE_SIZE).map { overview -> overview.toListItem() }
        return HttpLogListState(
            items = previous + items,
            hasMore = rows.size > PAGE_SIZE,
        )
    }

    /** 将数据库摘要行转换为列表展示条目。 */
    private fun HttpLogOverview.toListItem(): HttpLogItem {
        val parsed = parseHttpLogUrl(url)
        return HttpLogItem(
            id = id,
            method = method,
            url = url,
            scheme = parsed.scheme,
            host = parsed.host,
            path = parsed.path,
            time = startedAt.formatTimestamp("MM-dd HH:mm:ss"),
            status = status,
            durationMillis = durationMillis,
            failed = failed,
        )
    }

    /** 将完整数据库实体转换为列表展示条目，供详情刷新后同步列表使用。 */
    private fun HttpRequestLog.toListItem(): HttpLogItem {
        val parsed = parseHttpLogUrl(url)
        return HttpLogItem(
            id = id,
            method = method,
            url = url,
            scheme = parsed.scheme,
            host = parsed.host,
            path = parsed.path,
            time = startedAt.formatTimestamp("MM-dd HH:mm:ss"),
            status = status,
            durationMillis = durationMillis,
            failed = error != null,
        )
    }

    /** 只有离开当前页面才使加载失效，独立导出的阶段变化不影响读写结果。 */
    private fun load(block: (HttpLogUiState.Normal) -> HttpLogUiState.Normal) {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.busy) return
        val generation = ++mLoadGeneration
        state.copy(busy = true).setup()
        viewModelScope.launch {
            // 在调试页以外不得展示数据库异常或请求内容。
            try {
                val result = withContext(Dispatchers.IO) { block(state) }
                // 导出期间允许继续浏览；只合并当前任务的列表和详情。
                if (generation != mLoadGeneration) return@launch
                val current = getOrNull<HttpLogUiState.Normal>() ?: return@launch
                result.copy(busy = false, exportState = current.exportState).setup()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (generation != mLoadGeneration) return@launch
                val current = getOrNull<HttpLogUiState.Normal>() ?: return@launch
                current.copy(busy = false, dialogState = HttpLogDialogState.None).setup()
                AppViewEvent.PopupToastMessageByResId(R.string.http_log_failed).emit()
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val INITIAL_BODY_PREVIEW_CHARS = 65_536
        const val BODY_PREVIEW_STEP_CHARS = 65_536
        const val MAX_BODY_PREVIEW_CHARS = 524_288
        const val MAX_JSON_VIEWER_CHARS = 1_048_576
        const val MAX_CLIPBOARD_CHARS = 64_000
    }
}
