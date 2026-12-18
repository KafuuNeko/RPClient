package me.kafuuneko.rpclient.feature.httplog

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.httplog.model.analyzeHttpBody
import me.kafuuneko.rpclient.feature.httplog.model.buildRawHttpCopyText
import me.kafuuneko.rpclient.feature.httplog.model.extractHeaderValue
import me.kafuuneko.rpclient.feature.httplog.model.extractShortMediaType
import me.kafuuneko.rpclient.feature.httplog.model.parseHttpHeaders
import me.kafuuneko.rpclient.feature.httplog.model.parseHttpLogUrl
import me.kafuuneko.rpclient.feature.httplog.model.tokenizeHttpJsonSafely
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogBodyFormat
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogCopyTarget
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDetailState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDialogState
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
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.model.HttpLogOverview
import me.kafuuneko.rpclient.libs.room.repository.HttpLogInspection
import me.kafuuneko.rpclient.libs.room.repository.HttpRequestLogRepository
import me.kafuuneko.rpclient.utils.formatTimestamp
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * HTTP 日志页面状态持有者。
 *
 * 核心职责：
 * - 按状态筛选分页加载轻量请求摘要，不将认证头或正文载入列表状态。
 * - 用户选中单条交换后在 IO 线程按需读取头部与单页正文，并完成 JSON 格式化与词法着色。
 * - 支持一键复制、跳转分层 JSON 查看器以及清空 HTTP 调试日志库。
 * - 返回或关闭详情后立即释放原始内容，并忽略迟到的异步结果。
 */
class HttpLogViewModel : CoreViewModelWithEvent<HttpLogUiIntent, HttpLogUiState>(
    HttpLogUiState.None,
), KoinComponent {
    private val mLogs by inject<HttpRequestLogRepository>()

    /** 仅允许在调试模式打开页面，非调试模式立即退出。 */
    @UiIntentObserver(HttpLogUiIntent.Init::class)
    private fun onInit() {
        if (!isStateOf<HttpLogUiState.None>()) return
        HttpLogUiState.Normal().setup()
        if (AppModel.debugModeEnabled) onRefresh() else onBack()
    }

    /** 详情关闭时释放原始内容并保留原列表，列表态返回则结束页面。 */
    @UiIntentObserver(HttpLogUiIntent.Back::class)
    private fun onBack() {
        if (isStateOf<HttpLogUiState.Finished>()) return
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.detail == null) {
            HttpLogUiState.Finished(previous = state).setup()
        } else {
            state.copy(detail = null, busy = false).setup()
        }
    }

    /** 刷新当前列表或详情页，包括仍在接收中的事件流。 */
    @UiIntentObserver(HttpLogUiIntent.Refresh::class)
    private fun onRefresh() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        val detail = state.detail
        // 列表态按当前筛选重拉首页，详情态原地重载并保留用户选择的正文格式。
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
                page = detail.page,
                preferredFormat = detail.bodyFormat,
            )
        }
    }

    /** 追加更早的 HTTP 请求记录。 */
    @UiIntentObserver(HttpLogUiIntent.LoadMore::class)
    private fun onLoadMore() {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (!state.list.hasMore || state.detail != null) return
        load { current ->
            current.copy(list = queryPage(previous = current.list.items, filter = current.filter))
        }
    }

    /** 切换列表状态筛选条件并从首屏重新加载。 */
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

    /** 仅在用户主动选择的调试详情视图中读取原始头部与单页正文。 */
    @UiIntentObserver(HttpLogUiIntent.Open::class)
    private fun onOpen(intent: HttpLogUiIntent.Open) {
        openDetail(
            id = intent.id,
            side = intent.side,
            page = intent.page,
            preferredFormat = null,
        )
    }

    /** 在单页 JSON 格式化展示与原文展示之间切换。 */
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
        // 在后台重新计算目标文本的词法着色区间，避免主线程处理大段 JSON 卡顿。
        load { current ->
            val activeDetail = current.detail ?: return@load current
            val nextText = if (nextFormat == HttpLogBodyFormat.Formatted) {
                activeDetail.formattedBody ?: activeDetail.rawBody
            } else {
                activeDetail.rawBody
            }
            val tokens = tokenizeHttpJsonSafely(nextText)
            current.copy(
                detail = activeDetail.copy(
                    bodyFormat = nextFormat,
                    jsonTokens = tokens,
                ),
            )
        }
    }

    /** 将选中的 URL、头部、当前页正文或完整原始文本交由宿主写入剪贴板。 */
    @UiIntentObserver(HttpLogUiIntent.CopySection::class)
    private suspend fun onCopySection(intent: HttpLogUiIntent.CopySection) {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        // 按目标区块拼装纯文本，空内容不触发剪贴板写入与提示。
        val text = when (intent.target) {
            HttpLogCopyTarget.Url -> detail.url
            HttpLogCopyTarget.Headers -> detail.headers.joinToString("\n") { header ->
                if (header.name.isEmpty()) header.value else "${header.name}: ${header.value}"
            }

            HttpLogCopyTarget.Body -> detail.displayBody
            HttpLogCopyTarget.Raw -> buildRawHttpCopyText(
                rawHead = detail.rawHead,
                rawBody = detail.rawBody,
                isBase64 = detail.isBase64,
            )
        }
        if (text.isEmpty()) return
        HttpLogViewEvent.CopyText(text = text).emit()
    }

    /** 使用分层 JSON 查看器打开当前单页完整 JSON 正文。 */
    @UiIntentObserver(HttpLogUiIntent.OpenJsonViewer::class)
    private suspend fun onOpenJsonViewer() {
        val detail = getOrNull<HttpLogUiState.Normal>()?.detail ?: return
        if (!detail.canOpenJsonViewer) return
        val title = "${detail.method} ${detail.path}"
        HttpLogViewEvent.OpenJson(title = title, json = detail.rawBody).emit()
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

    /**
     * 读取指定交换和方向的结构化详情快照，并同步更新列表中对应条目的最新状态。
     *
     * @param id 目标 HTTP 日志主键。
     * @param side 查看请求侧还是响应侧。
     * @param page 正文分页页码（从 0 开始）。
     * @param preferredFormat 刷新时保留的展示格式，首次打开传 null。
     */
    private fun openDetail(
        id: Long,
        side: HttpLogSide,
        page: Long,
        preferredFormat: HttpLogBodyFormat?,
    ) {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (page < 0 || state.list.items.none { item -> item.id == id }) return
        load { current ->
            // 从仓库按需读取元信息与单页正文，避免在列表态缓存大载荷。
            val inspection = mLogs.inspect(
                id = id,
                response = side == HttpLogSide.Response,
                page = page,
            )
            val detailState = buildDetailState(
                inspection = inspection,
                side = side,
                page = page,
                preferredFormat = preferredFormat,
            )
            // 同步列表对应项的状态与耗时，返回列表时能反映流式请求的最新终态。
            val refreshedItems = current.list.items.map { existing ->
                if (existing.id == id) inspection.log.toListItem() else existing
            }
            current.copy(
                list = current.list.copy(items = refreshedItems),
                detail = detailState,
            )
        }
    }

    /** 将底层检查快照组装为结构化详情状态，并在 IO 线程完成格式化与语法词法分析。 */
    private fun buildDetailState(
        inspection: HttpLogInspection,
        side: HttpLogSide,
        page: Long,
        preferredFormat: HttpLogBodyFormat?,
    ): HttpLogDetailState {
        val log = inspection.log
        val detail = inspection.detail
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
        // 分析正文形态，默认对可完整格式化的单页 JSON 启用美化展示。
        val analysis = analyzeHttpBody(
            rawBody = detail.body,
            contentType = contentType,
            isBase64 = detail.base64,
            hasMore = detail.hasMore,
            page = page,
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
                detail.body
            }
        val jsonTokens = if (analysis.isJsonContent) {
            tokenizeHttpJsonSafely(activeBody)
        } else {
            emptyList()
        }
        return HttpLogDetailState(
            id = log.id,
            side = side,
            page = page,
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
            rawHead = detail.head,
            rawBody = detail.body,
            formattedBody = analysis.formattedBody,
            bodyFormat = bodyFormat,
            jsonTokens = jsonTokens,
            isEventStream = analysis.isEventStream,
            isBase64 = detail.base64,
            hasMore = detail.hasMore,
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

    /** 同一时刻只提交一次读写，状态变化后丢弃旧任务的页面结果。 */
    private fun load(block: (HttpLogUiState.Normal) -> HttpLogUiState.Normal) {
        val state = getOrNull<HttpLogUiState.Normal>() ?: return
        if (state.busy) return
        val loading = state.copy(busy = true)
        loading.setup()
        viewModelScope.launch {
            // 在调试页以外不得展示数据库异常或请求内容。
            try {
                val result = withContext(Dispatchers.IO) { block(state) }
                if (uiStateFlow.value === loading) result.setup()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (uiStateFlow.value !== loading) return@launch
                state.copy(dialogState = HttpLogDialogState.None).setup()
                AppViewEvent.PopupToastMessageByResId(R.string.http_log_failed).emit()
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
    }
}
