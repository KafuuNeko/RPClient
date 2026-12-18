package me.kafuuneko.rpclient.feature.httplog.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogBodyFormat
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogCopyTarget
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogDetailState
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogHeaderItem
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogSide
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogUiIntent
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.LocalGeneralSurfaceKind
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.generalOpacity
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillBorder
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillColor
import me.kafuuneko.rpclient.utils.JsonSyntaxColors
import me.kafuuneko.rpclient.utils.JsonSyntaxToken
import me.kafuuneko.rpclient.utils.JsonSyntaxTokenType
import me.kafuuneko.rpclient.utils.rememberDefaultJsonSyntaxColors

/**
 * HTTP 交换详情检查器主体，按请求/响应分段展示总览、结构化头部、语法高亮正文与分页控件。
 *
 * @param detail 当前选中的单页结构化详情快照。
 * @param busy 是否有进行中的刷新或翻页操作。
 * @param bottomInset 底部系统导航栏安全留白。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun HttpLogDetailContent(
    detail: HttpLogDetailState,
    busy: Boolean,
    bottomInset: Dp,
    emit: HttpLogUiIntent.() -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        RpSegmentedTabs(
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
            tabs = HttpLogSide.entries,
            selectedTab = detail.side,
            onTabSelected = { side ->
                if (!busy && side != detail.side) {
                    HttpLogUiIntent.Open(id = detail.id, side = side).emit()
                }
            },
            tabLabel = { side ->
                stringResource(
                    if (side == HttpLogSide.Request) {
                        R.string.http_log_request
                    } else {
                        R.string.http_log_response
                    },
                )
            },
        )
        // 切换交换、方向或页码后重建滚动态与选区，不将原始载荷写入可恢复状态。
        key(detail.id, detail.side, detail.page) {
            RpLazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(
                    start = 18.dp,
                    top = 6.dp,
                    end = 18.dp,
                    bottom = bottomInset + 28.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "overview") {
                    HttpLogOverviewCard(detail = detail, emit = emit)
                }
                item(key = "headers") {
                    HttpLogHeadersCard(
                        logId = detail.id,
                        side = detail.side,
                        headers = detail.headers,
                        emit = emit,
                    )
                }
                item(key = "body") {
                    HttpLogBodyCard(
                        detail = detail,
                        busy = busy,
                        emit = emit,
                    )
                }
                if (detail.page > 0L || detail.hasMore) {
                    item(key = "pagination") {
                        HttpLogPaginationCard(
                            detail = detail,
                            busy = busy,
                            emit = emit,
                        )
                    }
                }
            }
        }
    }
}

/** 展示单次交换的方法、状态、协议、完整地址、耗时媒体信息与网络错误提示。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HttpLogOverviewCard(
    detail: HttpLogDetailState,
    emit: HttpLogUiIntent.() -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶行聚合请求方法、状态码与协议版本，快速定位结果类型。
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    HttpMethodBadge(method = detail.method)
                    HttpStatusBadge(
                        status = detail.status,
                        failed = detail.error != null,
                        statusMessage = detail.statusMessage,
                    )
                }
                val protocol = detail.protocol
                if (!protocol.isNullOrBlank()) {
                    Spacer(modifier = Modifier.width(8.dp))
                    HttpMetaPill(text = protocol)
                }
            }

            // 完整请求地址放入独立代码浅底容器，支持划词选择与一键复制。
            AppSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 8.dp, end = 4.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SelectionContainer(modifier = Modifier.weight(1f)) {
                        Text(
                            text = detail.url,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    IconButton(
                        onClick = { HttpLogUiIntent.CopySection(HttpLogCopyTarget.Url).emit() },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.http_log_copy_url),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // 汇总时间戳、耗时、媒体类型及传输编码标签。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        text = detail.time,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HttpDurationLabel(
                    durationMillis = detail.durationMillis,
                    failed = detail.error != null,
                )
                detail.contentType?.let { mediaType ->
                    HttpMetaPill(text = mediaType)
                }
                detail.contentEncoding?.let { encoding ->
                    HttpMetaPill(text = encoding)
                }
                if (detail.isBase64) {
                    HttpMetaPill(text = "Base64", accentColor = AccentAmberColor)
                }
            }

            // 网络层异常或中断原因以高对比错误提示块独立呈现。
            val errorText = detail.error
            if (!errorText.isNullOrBlank()) {
                AppSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.48f),
                    border = BorderStroke(
                        width = 0.5.dp,
                        color = MaterialTheme.colorScheme.error.copy(alpha = 0.28f),
                    ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier
                                .padding(top = 1.dp)
                                .size(16.dp),
                        )
                        SelectionContainer(modifier = Modifier.weight(1f)) {
                            Text(
                                text = errorText,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                lineHeight = 18.sp,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 展示可折叠的结构化 HTTP 头部键值列表，保留原始顺序和重名字段。 */
@Composable
private fun HttpLogHeadersCard(
    logId: Long,
    side: HttpLogSide,
    headers: List<HttpLogHeaderItem>,
    emit: HttpLogUiIntent.() -> Unit,
) {
    // 头部数量较少时默认展开便于即看，过多时默认收起以优先露出正文。
    var expanded by remember(logId, side) {
        mutableStateOf(headers.size <= AUTO_EXPAND_HEADER_LIMIT)
    }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "http_headers_chevron",
    )

    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = headers.isNotEmpty()) { expanded = !expanded }
                    .padding(start = 14.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Dns,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.http_log_headers),
                        modifier = Modifier.weight(weight = 1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    HttpMetaPill(text = headers.size.toString())
                }
                if (headers.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            HttpLogUiIntent.CopySection(HttpLogCopyTarget.Headers).emit()
                        },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.http_log_copy_headers),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(
                            if (expanded) R.string.hide else R.string.show,
                        ),
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(20.dp)
                            .rotate(chevronRotation),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (headers.isEmpty()) {
                Text(
                    text = stringResource(R.string.http_log_no_headers),
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (expanded) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                )
                // 统一包裹在单个选择容器中，便于按需跨字段划词复制。
                SelectionContainer {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        headers.forEachIndexed { index, header ->
                            if (index > 0) {
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.16f),
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (header.name.isNotEmpty()) {
                                    Text(
                                        text = header.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                                Text(
                                    text = header.value,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 展示当前页正文卡片，支持格式化/原文切换、JSON 词法着色、SSE 高亮与 JSON 查看器直达。 */
@Composable
private fun HttpLogBodyCard(
    detail: HttpLogDetailState,
    busy: Boolean,
    emit: HttpLogUiIntent.() -> Unit,
) {
    val displayText = detail.displayBody
    val jsonColors = rememberDefaultJsonSyntaxColors()
    val ssePrefixColor = MaterialTheme.colorScheme.primary
    val sseCommentColor = MaterialTheme.colorScheme.onSurfaceVariant
    val highlightedBody = remember(
        displayText,
        detail.jsonTokens,
        detail.isEventStream,
        jsonColors,
        ssePrefixColor,
        sseCommentColor,
    ) {
        buildHighlightedBodyText(
            text = displayText,
            jsonTokens = detail.jsonTokens,
            isEventStream = detail.isEventStream,
            jsonColors = jsonColors,
            ssePrefixColor = ssePrefixColor,
            sseCommentColor = sseCommentColor,
        )
    }

    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
        ) {
            // 正文工具栏集中提供页码提示、格式化切换、JSON 查看器入口与一键复制。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, top = 10.dp, end = 8.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = stringResource(R.string.http_log_body),
                        modifier = Modifier.weight(weight = 1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (detail.page > 0L || detail.hasMore) {
                        HttpMetaPill(
                            text = stringResource(R.string.http_log_page_number, detail.page + 1),
                            monospace = false,
                        )
                    }
                }
                if (detail.formattedBody != null) {
                    BodyFormatTogglePill(
                        bodyFormat = detail.bodyFormat,
                        enabled = !busy,
                        onClick = { HttpLogUiIntent.ToggleBodyFormat.emit() },
                    )
                }
                if (detail.canOpenJsonViewer) {
                    IconButton(
                        enabled = !busy,
                        onClick = { HttpLogUiIntent.OpenJsonViewer.emit() },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DataObject,
                            contentDescription = stringResource(R.string.http_log_open_json),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                if (displayText.isNotEmpty()) {
                    IconButton(
                        onClick = { HttpLogUiIntent.CopySection(HttpLogCopyTarget.Body).emit() },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = stringResource(R.string.http_log_copy_body),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (displayText.isEmpty()) {
                Text(
                    text = stringResource(R.string.http_log_empty_body),
                    modifier = Modifier.padding(horizontal = 14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                AppSurface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                ) {
                    SelectionContainer {
                        Text(
                            text = highlightedBody,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 19.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

/** 单页 JSON 的格式化/原文切换胶囊，采用非可点击 Surface + 内层 clickable 保持紧凑行高。 */
@Composable
private fun BodyFormatTogglePill(
    bodyFormat: HttpLogBodyFormat,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val isFormatted = bodyFormat == HttpLogBodyFormat.Formatted
    val opacity = generalOpacity(LocalGeneralSurfaceKind.current)
    val accent = if (isFormatted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val containerBase = if (isFormatted) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }
    val borderBase = if (isFormatted) {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    }
    val shape = RoundedCornerShape(8.dp)
    // 采用非可点击 Surface 叠加内层 clickable，避免触发 48dp 最小高度导致工具栏错位。
    Surface(
        shape = shape,
        color = pageInteractivePillColor(color = containerBase, opacity = opacity),
        border = pageInteractivePillBorder(color = borderBase, opacity = opacity),
    ) {
        Text(
            text = stringResource(
                if (isFormatted) R.string.http_log_formatted else R.string.http_log_raw,
            ),
            modifier = Modifier
                .clip(shape)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 超长正文的分页切换卡片，提供清晰的上一页、当前页码与下一页操作。 */
@Composable
private fun HttpLogPaginationCard(
    detail: HttpLogDetailState,
    busy: Boolean,
    emit: HttpLogUiIntent.() -> Unit,
) {
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 翻页按钮在忙态或到达边界时禁用，防止重复触发分页查询。
            PageOutlinedButton(
                enabled = detail.page > 0L && !busy,
                onClick = {
                    HttpLogUiIntent.Open(
                        id = detail.id,
                        side = detail.side,
                        page = detail.page - 1L,
                    ).emit()
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(2.dp))
                Text(
                    text = stringResource(R.string.http_log_previous),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Spacer(modifier = Modifier.weight(1f))

            HttpMetaPill(
                text = stringResource(R.string.http_log_page_number, detail.page + 1),
                monospace = false,
            )

            Spacer(modifier = Modifier.weight(1f))

            PageOutlinedButton(
                enabled = detail.hasMore && !busy,
                onClick = {
                    HttpLogUiIntent.Open(
                        id = detail.id,
                        side = detail.side,
                        page = detail.page + 1L,
                    ).emit()
                },
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.http_log_next),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 按正文类型构建 JSON 词法着色或 SSE 字段高亮文本。 */
private fun buildHighlightedBodyText(
    text: String,
    jsonTokens: List<JsonSyntaxToken>,
    isEventStream: Boolean,
    jsonColors: JsonSyntaxColors,
    ssePrefixColor: Color,
    sseCommentColor: Color,
): AnnotatedString {
    if (jsonTokens.isNotEmpty()) {
        return buildAnnotatedString {
            append(text)
            // 词法区间由 ViewModel 在后台线程算好，这里只附加轻量的 SpanStyle。
            jsonTokens.forEach { token ->
                if (token.start < 0 || token.end > text.length || token.start >= token.end) {
                    return@forEach
                }
                val color = when (token.type) {
                    JsonSyntaxTokenType.Key -> jsonColors.key
                    JsonSyntaxTokenType.String -> jsonColors.string
                    JsonSyntaxTokenType.Number -> jsonColors.number
                    JsonSyntaxTokenType.Literal -> jsonColors.literal
                    JsonSyntaxTokenType.Punctuation -> jsonColors.punctuation
                }
                addStyle(
                    style = SpanStyle(
                        color = color,
                        fontWeight = if (token.type == JsonSyntaxTokenType.Key) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        },
                    ),
                    start = token.start,
                    end = token.end,
                )
            }
        }
    }
    if (isEventStream) {
        return buildSseAnnotatedString(
            text = text,
            prefixColor = ssePrefixColor,
            commentColor = sseCommentColor,
        )
    }
    return AnnotatedString(text)
}

/** 为 Server-Sent Events 流式文本的字段前缀与注释行补充轻量语义高亮。 */
private fun buildSseAnnotatedString(
    text: String,
    prefixColor: Color,
    commentColor: Color,
): AnnotatedString = buildAnnotatedString {
    append(text)
    var lineStart = 0
    while (lineStart < text.length) {
        val nextNewline = text.indexOf('\n', lineStart)
        val lineEnd = if (nextNewline < 0) text.length else nextNewline
        val line = text.substring(lineStart, lineEnd)
        // SSE 注释行以冒号开头，标准字段行按冒号拆分字段名与数据载荷。
        if (line.startsWith(':')) {
            addStyle(
                style = SpanStyle(color = commentColor),
                start = lineStart,
                end = lineEnd,
            )
        } else {
            val colon = line.indexOf(':')
            if (colon > 0) {
                val field = line.substring(0, colon)
                if (field in SSE_FIELD_NAMES) {
                    addStyle(
                        style = SpanStyle(color = prefixColor, fontWeight = FontWeight.SemiBold),
                        start = lineStart,
                        end = lineStart + colon + 1,
                    )
                }
            }
        }
        lineStart = if (nextNewline < 0) text.length else nextNewline + 1
    }
}

private const val AUTO_EXPAND_HEADER_LIMIT = 10
private val SSE_FIELD_NAMES = setOf("event", "data", "id", "retry")
