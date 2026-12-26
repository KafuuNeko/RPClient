package me.kafuuneko.rpclient.feature.httplog.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.FilterListOff
import androidx.compose.material.icons.rounded.Http
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.httplog.model.buildHttpBodyBlocks
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogBodyFormat
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDetailState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDialogState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogExportState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogFilter
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogHeaderItem
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogItem
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogListState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogSide
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiIntent
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiState
import me.kafuuneko.rpclient.ui.dialog.AppDangerDialog
import me.kafuuneko.rpclient.ui.dialog.LoadingDialog
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.RpInfoCard
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

/**
 * HTTP 调试日志列表及结构化详情查看页入口。
 *
 * @param state 当前列表、详情与弹窗状态。
 * @param emit 将日志操作交给页面处理。
 */
@Composable
fun HttpLogLayout(
    state: HttpLogUiState,
    emit: HttpLogUiIntent.() -> Unit,
) {
    BackHandler(enabled = state is HttpLogUiState.Normal) {
        HttpLogUiIntent.Back.emit()
    }
    // 结束态保留上一帧界面并阻断新意图，避免 Activity 销毁过渡期闪白。
    when (state) {
        HttpLogUiState.None -> Unit
        is HttpLogUiState.Finished -> HttpLogLayout(state = state.previous, emit = {})
        is HttpLogUiState.Normal -> {
            LogPage(state = state, emit = emit)
            DialogSwitch(
                dialogState = state.dialogState,
                busy = state.busy,
                emit = emit,
            )
            ExportSwitch(
                exportState = state.exportState,
                emit = emit,
            )
        }
    }
}

/** 组合顶部栏、覆盖式加载进度条与列表/详情主体内容。 */
@Composable
private fun LogPage(
    state: HttpLogUiState.Normal,
    emit: HttpLogUiIntent.() -> Unit,
) {
    // 在详情外保留列表滚动位置，返回时仍停留在所选请求附近。
    val listState = rememberLazyListState()
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val detail = state.detail
    val exporting = state.exportState != HttpLogExportState.None
    val topBarTitle = if (detail != null) {
        "${detail.method} ${detail.path}"
    } else {
        stringResource(R.string.http_logs)
    }

    AppPageScaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            AppTopBar(
                title = topBarTitle,
                onBack = { HttpLogUiIntent.Back.emit() },
                actions = {
                    if (detail != null) {
                        IconButton(
                            enabled = !exporting,
                            onClick = { HttpLogUiIntent.ExportExchange.emit() },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FileUpload,
                                contentDescription = stringResource(R.string.http_log_export_exchange),
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                    IconButton(
                        enabled = !state.busy,
                        onClick = { HttpLogUiIntent.Refresh.emit() },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = stringResource(R.string.content_search_refresh),
                            tint = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                    if (detail == null && state.hasAnyLogs) {
                        IconButton(
                            enabled = !state.busy,
                            onClick = { HttpLogUiIntent.ShowClear.emit() },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.clear_logs),
                                tint = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                },
            )
        },
    ) { padding ->
        // 加载条叠加在内容顶缘，刷新与增量加载时不造成页面纵向跳动。
        Box(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(pageCanvasColor()),
        ) {
            if (detail != null) {
                HttpLogDetailContent(
                    detail = detail,
                    busy = state.busy,
                    exporting = exporting,
                    bottomInset = bottomInset,
                    emit = emit,
                )
            } else {
                HttpLogListContent(
                    state = state,
                    listState = listState,
                    bottomInset = bottomInset,
                    emit = emit,
                )
            }

            AnimatedVisibility(
                visible = state.busy,
                modifier = Modifier.align(Alignment.TopCenter),
                enter = fadeIn(animationSpec = tween(durationMillis = 150)),
                exit = fadeOut(animationSpec = tween(durationMillis = 150)),
            ) {
                PageLinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp),
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                )
            }
        }
    }
}

/** 渲染状态筛选条、HTTP 请求卡片列表、空态引导卡片及分页加载尾部。 */
@Composable
private fun HttpLogListContent(
    state: HttpLogUiState.Normal,
    listState: LazyListState,
    bottomInset: Dp,
    emit: HttpLogUiIntent.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        // 仅存在日志或已选中筛选时显示筛选条，空库时减少顶部视觉干扰。
        if (state.hasAnyLogs || state.filter != HttpLogFilter.All) {
            HttpLogFilterRow(
                selectedFilter = state.filter,
                enabled = !state.busy,
                onSelect = { filter -> HttpLogUiIntent.SelectFilter(filter).emit() },
            )
        }
        // 列表容器通过 contentPadding 避让底部导航栏，使卡片可平滑滚入安全区。
        RpLazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(
                start = 18.dp,
                top = if (state.hasAnyLogs || state.filter != HttpLogFilter.All) 6.dp else 14.dp,
                end = 18.dp,
                bottom = bottomInset + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!state.busy && state.list.items.isEmpty()) {
                item(key = "empty") {
                    HttpLogEmptyCard(
                        filter = state.filter,
                        onResetFilter = {
                            HttpLogUiIntent.SelectFilter(HttpLogFilter.All).emit()
                        },
                    )
                }
            }
            items(
                items = state.list.items,
                key = { item -> item.id },
            ) { item ->
                HttpLogCard(item = item, emit = emit)
            }
            if (state.list.hasMore) {
                item(key = "load_more") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        PageOutlinedButton(
                            enabled = !state.busy,
                            onClick = { HttpLogUiIntent.LoadMore.emit() },
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ExpandMore,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = stringResource(R.string.content_search_more))
                        }
                    }
                }
            }
        }
    }
}

/** 列表顶部的轻量状态筛选条，帮助快速定位异常或成功请求。 */
@Composable
private fun HttpLogFilterRow(
    selectedFilter: HttpLogFilter,
    enabled: Boolean,
    onSelect: (HttpLogFilter) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 筛选项支持横向滚动，兼容小屏与多语言较长标签。
        HttpLogFilter.entries.forEach { filter ->
            val labelRes = when (filter) {
                HttpLogFilter.All -> R.string.filter_all
                HttpLogFilter.Error -> R.string.error
                HttpLogFilter.Success -> R.string.success
            }
            PageFilterChip(
                selected = filter == selectedFilter,
                enabled = enabled,
                onClick = { onSelect(filter) },
                label = {
                    Text(
                        text = stringResource(labelRes),
                        style = MaterialTheme.typography.labelMedium,
                    )
                },
            )
        }
    }
}

/** 展示空日志态或无筛选匹配态的统一信息卡片。 */
@Composable
private fun HttpLogEmptyCard(
    filter: HttpLogFilter,
    onResetFilter: () -> Unit,
) {
    // 区分全库无记录与当前状态筛选无命中，后者提供一键恢复全部的快捷操作。
    if (filter == HttpLogFilter.All) {
        RpInfoCard(
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.Http,
            title = stringResource(R.string.no_request_logs),
            subtitle = stringResource(R.string.http_log_empty_desc),
        )
    } else {
        RpInfoCard(
            modifier = Modifier.fillMaxWidth(),
            icon = Icons.Rounded.FilterListOff,
            title = stringResource(R.string.http_log_filter_empty),
            trailing = {
                TextButton(onClick = onResetFilter) {
                    Text(text = stringResource(R.string.filter_all))
                }
            },
        )
    }
}

/** 单条 HTTP 交换摘要卡片，三层视觉结构依次呈现方法与路径状态、协议主机及耗时元信息。 */
@Composable
private fun HttpLogCard(
    item: HttpLogItem,
    emit: HttpLogUiIntent.() -> Unit,
) {
    val isError = item.failed || (item.status ?: 0) >= 400
    val borderColor = if (isError) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.30f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
    }

    AppCard(
        onClick = { HttpLogUiIntent.Open(id = item.id, side = HttpLogSide.Request).emit() },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(width = 0.5.dp, color = borderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 顶行突出方法胶囊、端点路径与状态胶囊，实现一眼扫视分诊。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HttpMethodBadge(method = item.method)
                Text(
                    text = item.path,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                HttpStatusBadge(status = item.status, failed = item.failed)
            }

            // 中行展示传输加密标识与主机域名，区分不同服务端点。
            if (item.host.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(
                        imageVector = if (item.scheme == "https") {
                            Icons.Rounded.Lock
                        } else {
                            Icons.Rounded.Language
                        },
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = item.host,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // 底行展示请求时间、耗时及进入详情的箭头提示。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = item.time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    if (item.durationMillis != null || !item.failed) {
                        Text(
                            text = "·",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outlineVariant,
                        )
                        HttpDurationLabel(
                            durationMillis = item.durationMillis,
                            failed = item.failed,
                        )
                    }
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 统一分发页面互斥业务弹窗。 */
@Composable
private fun DialogSwitch(
    dialogState: HttpLogDialogState,
    busy: Boolean,
    emit: HttpLogUiIntent.() -> Unit,
) {
    when (dialogState) {
        HttpLogDialogState.None -> Unit
        HttpLogDialogState.ClearConfirm -> AppDangerDialog(
            title = stringResource(R.string.clear_logs),
            message = stringResource(R.string.http_log_clear_confirm),
            isConfirmLoading = busy,
            onDismissRequest = { HttpLogUiIntent.Dismiss.emit() },
            onConfirm = { HttpLogUiIntent.ConfirmClear.emit() },
        )
    }
}

/** 准备或写出导出文件期间显示可取消的统一加载弹窗，等待系统选择器时交由系统处理。 */
@Composable
private fun ExportSwitch(
    exportState: HttpLogExportState,
    emit: HttpLogUiIntent.() -> Unit,
) {
    if (exportState != HttpLogExportState.Preparing && exportState != HttpLogExportState.Writing) {
        return
    }
    LoadingDialog(
        title = stringResource(R.string.json_export_label),
        description = stringResource(R.string.json_export_working),
        onCancel = { HttpLogUiIntent.CancelExport.emit() },
        cancelOnBackPress = true,
    )
}

@Preview(name = "HTTP Log List - Light", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HttpLogListLightPreview() {
    AppTheme(darkTheme = false, dynamicColor = false) {
        HttpLogLayout(state = previewListState(), emit = {})
    }
}

@Preview(name = "HTTP Log List - Dark", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HttpLogListDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        HttpLogLayout(state = previewListState(), emit = {})
    }
}

@Preview(name = "HTTP Log Detail - Dark", widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun HttpLogDetailDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        HttpLogLayout(state = previewDetailState(), emit = {})
    }
}

/** 预览用列表样本，覆盖成功、异常、客户端错误与进行中四种典型状态。 */
private fun previewListState(): HttpLogUiState.Normal = HttpLogUiState.Normal(
    hasAnyLogs = true,
    // 使用不同响应状态的请求展示列表中的状态标识。
    list = HttpLogListState(
        items = listOf(
            HttpLogItem(
                id = 4L,
                method = "POST",
                url = "https://api.openai.com/v1/chat/completions",
                scheme = "https",
                host = "api.openai.com",
                path = "/v1/chat/completions",
                time = "12-18 12:34:56",
                status = 200,
                durationMillis = 1420L,
                failed = false,
            ),
            HttpLogItem(
                id = 3L,
                method = "POST",
                url = "https://api.deepseek.com/v1/chat/completions",
                scheme = "https",
                host = "api.deepseek.com",
                path = "/v1/chat/completions",
                time = "12-18 12:33:12",
                status = 429,
                durationMillis = 186L,
                failed = false,
            ),
            HttpLogItem(
                id = 2L,
                method = "GET",
                url = "http://127.0.0.1:11434/api/tags",
                scheme = "http",
                host = "127.0.0.1:11434",
                path = "/api/tags",
                time = "12-18 12:31:04",
                status = null,
                durationMillis = 48L,
                failed = true,
            ),
            HttpLogItem(
                id = 1L,
                method = "POST",
                url = "https://mcp.example.invalid/sse",
                scheme = "https",
                host = "mcp.example.invalid",
                path = "/sse",
                time = "12-18 12:30:01",
                status = null,
                durationMillis = null,
                failed = false,
            ),
        ),
        hasMore = true,
    ),
)

/** 预览用详情样本，展示结构化头部与连续虚拟化 JSON 载荷。 */
private fun previewDetailState(): HttpLogUiState.Normal {
    // 同一请求提供原文和缩进版本，便于检查格式切换后的正文布局。
    val rawBody =
        """{"model":"gpt-4o-mini","stream":true,"messages":[{"role":"user","content":"Hello"}]}"""
    val formattedBody = """
        {
          "model": "gpt-4o-mini",
          "stream": true,
          "messages": [
            {
              "role": "user",
              "content": "Hello"
            }
          ]
        }
    """.trimIndent()
    return HttpLogUiState.Normal(
        hasAnyLogs = true,
        detail = HttpLogDetailState(
            id = 4L,
            side = HttpLogSide.Request,
            method = "POST",
            url = "https://api.openai.com/v1/chat/completions",
            host = "api.openai.com",
            path = "/v1/chat/completions",
            time = "12-18 12:34:56",
            protocol = "h2",
            status = 200,
            statusMessage = "OK",
            durationMillis = 1420L,
            error = null,
            headers = listOf(
                HttpLogHeaderItem(name = "Content-Type", value = "application/json; charset=utf-8"),
                HttpLogHeaderItem(name = "Accept", value = "text/event-stream"),
                HttpLogHeaderItem(name = "User-Agent", value = "RPClient/1.0"),
            ),
            contentType = "application/json",
            contentEncoding = "gzip",
            rawBytes = 2480L,
            bodyCharLimit = 65_536,
            rawBody = rawBody,
            formattedBody = formattedBody,
            bodyFormat = HttpLogBodyFormat.Formatted,
            bodyBlocks = buildHttpBodyBlocks(text = formattedBody, isJsonContent = true),
            isJsonContent = true,
            isEventStream = false,
            isBinary = false,
            hasMoreBody = false,
            canLoadMoreBody = false,
            canOpenJsonViewer = true,
        ),
    )
}
