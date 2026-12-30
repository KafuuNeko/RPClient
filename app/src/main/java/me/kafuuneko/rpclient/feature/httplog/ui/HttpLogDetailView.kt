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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DataObject
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FileUpload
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
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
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
import me.kafuuneko.rpclient.feature.httplog.model.formatByteSize
import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogBodyBlock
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
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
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
 * HTTP 交换详情检查器主体，按请求/响应分段展示总览、结构化头部与连续虚拟化正文。
 *
 * @param detail 当前选中的有界结构化详情快照。
 * @param busy 是否有进行中的刷新、增量加载或切换格式操作。
 * @param exporting 是否有进行中的文件导出任务。
 * @param bottomInset 底部系统导航栏安全留白。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun HttpLogDetailContent(
    detail: HttpLogDetailState,
    busy: Boolean,
    exporting: Boolean,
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
                    id = if (side == HttpLogSide.Request) {
                        R.string.http_log_request
                    } else {
                        R.string.http_log_response
                    },
                )
            },
        )
        // 仅按交换 ID 与方向重置滚动状态，向下增量追加正文时保留当前阅读位置。
        key(detail.id, detail.side) {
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
            ) {
                item(key = "overview") {
                    HttpLogOverviewCard(detail = detail, emit = emit)
                }
                item(key = "spacer-overview") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
                item(key = "headers") {
                    HttpLogHeadersCard(
                        logId = detail.id,
                        side = detail.side,
                        headers = detail.headers,
                        emit = emit,
                    )
                }
                item(key = "spacer-headers") {
                    Spacer(modifier = Modifier.height(12.dp))
                }
                httpLogBodyItems(
                    detail = detail,
                    busy = busy,
                    exporting = exporting,
                    emit = emit,
                )
            }
        }
    }
}

/** 展示单次交换的方法、状态、协议、完整地址、耗时体积信息与网络错误提示。 */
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

            // 汇总时间戳、耗时、传输体积、媒体类型及压缩编码标签。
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
                if (detail.rawBytes > 0L) {
                    HttpMetaPill(text = formatByteSize(detail.rawBytes))
                }
                detail.contentType?.let { mediaType ->
                    HttpMetaPill(text = mediaType)
                }
                detail.contentEncoding?.let { encoding ->
                    HttpMetaPill(text = encoding)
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
                            id = if (expanded) R.string.hide else R.string.show,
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

/**
 * 将正文卡片拆为头部、2 KB 虚拟化连续块与底部增量/导出尾栏写入外层 LazyColumn。
 * - 视觉上无缝衔接成单张圆角卡片，滑动数百 KB 文本仍保持低内存与流畅帧率。
 */
private fun LazyListScope.httpLogBodyItems(
    detail: HttpLogDetailState,
    busy: Boolean,
    exporting: Boolean,
    emit: HttpLogUiIntent.() -> Unit,
) {
    val hasTextBlocks = !detail.isBinary && detail.bodyBlocks.isNotEmpty()
    val hasFooter = hasTextBlocks && detail.hasMoreBody
    item(key = "body-header") {
        HttpLogBodyHeaderSurface(
            detail = detail,
            hasContinuation = hasTextBlocks,
            busy = busy,
            exporting = exporting,
            emit = emit,
        )
    }
    if (!hasTextBlocks) return
    val blocks = detail.bodyBlocks
    // 相邻正文块无间隙衔接，仅首尾块携带圆角与上下留白，保持整体代码块观感。
    items(
        count = blocks.size,
        key = { index -> "body-block-${detail.bodyFormat.name}-$index" },
    ) { index ->
        val isFirst = index == 0
        val isLastBlock = index == blocks.lastIndex
        val closesCard = isLastBlock && !hasFooter
        HttpLogBodyBlockSurface(
            block = blocks[index],
            isFirst = isFirst,
            isLastBlock = isLastBlock,
            closesCard = closesCard,
            isEventStream = detail.isEventStream,
        )
    }
    if (hasFooter) {
        item(key = "body-footer") {
            HttpLogBodyFooterSurface(
                detail = detail,
                busy = busy,
                exporting = exporting,
                emit = emit,
            )
        }
    }
}

/** 正文区顶栏及空体/二进制占位视图，按是否存在后续文本块切换卡片底部圆角。 */
@Composable
private fun HttpLogBodyHeaderSurface(
    detail: HttpLogDetailState,
    hasContinuation: Boolean,
    busy: Boolean,
    exporting: Boolean,
    emit: HttpLogUiIntent.() -> Unit,
) {
    val shape: Shape = if (hasContinuation) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)
    } else {
        RoundedCornerShape(18.dp)
    }
    // 卡片外层保持统一表面底色，无续接块时直接收口显示空正文或二进制导出卡片。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 14.dp,
                        top = 10.dp,
                        end = 8.dp,
                        bottom = if (hasContinuation) 8.dp else 10.dp,
                    ),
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
                    if (detail.rawBytes > 0L) {
                        HttpMetaPill(text = formatByteSize(detail.rawBytes))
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
                if (detail.rawBytes > 0L) {
                    IconButton(
                        enabled = !exporting,
                        onClick = { HttpLogUiIntent.ExportBody.emit() },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FileUpload,
                            contentDescription = stringResource(R.string.http_log_export_body),
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            if (detail.isBinary) {
                HttpLogBinaryBodyPanel(
                    detail = detail,
                    exporting = exporting,
                    onExport = { HttpLogUiIntent.ExportBody.emit() },
                )
            } else if (!hasContinuation) {
                Text(
                    text = stringResource(R.string.http_log_empty_body),
                    modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 二进制或未解压载荷的紧凑提示面板，直接引导导出原始字节文件。 */
@Composable
private fun HttpLogBinaryBodyPanel(
    detail: HttpLogDetailState,
    exporting: Boolean,
    onExport: () -> Unit,
) {
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
    ) {
        // 汇总载荷类型、体积与一键导出按钮，替代不可读的多页 Base64 文本。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RpIconBubble(
                    icon = Icons.AutoMirrored.Rounded.InsertDriveFile,
                    size = 36.dp,
                    iconSize = 19.dp,
                    containerColor = AccentAmberColor.copy(alpha = 0.14f),
                    contentColor = AccentAmberColor,
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.http_log_binary_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.http_log_binary_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            PageOutlinedButton(
                enabled = !exporting && detail.rawBytes > 0L,
                onClick = onExport,
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.FileUpload,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.http_log_export_body))
            }
        }
    }
}

/** 单个 2 KB 正文渲染块，与相邻块共享代码浅底表面并在回收时重建独立选择区。 */
@Composable
private fun HttpLogBodyBlockSurface(
    block: HttpLogBodyBlock,
    isFirst: Boolean,
    isLastBlock: Boolean,
    closesCard: Boolean,
    isEventStream: Boolean,
) {
    // 非末块剥离末尾单个换行，避免相邻 Text 项叠加产生多余空行。
    val displayText = if (!isLastBlock && block.text.endsWith('\n')) {
        block.text.dropLast(1)
    } else {
        block.text
    }
    val jsonColors = rememberDefaultJsonSyntaxColors()
    val ssePrefixColor = MaterialTheme.colorScheme.primary
    val sseCommentColor = MaterialTheme.colorScheme.onSurfaceVariant
    val highlighted = remember(
        displayText,
        block.jsonTokens,
        isEventStream,
        jsonColors,
        ssePrefixColor,
        sseCommentColor,
    ) {
        buildHighlightedBodyText(
            text = displayText,
            jsonTokens = block.jsonTokens,
            isEventStream = isEventStream,
            jsonColors = jsonColors,
            ssePrefixColor = ssePrefixColor,
            sseCommentColor = sseCommentColor,
        )
    }
    val cardShape: Shape = if (closesCard) {
        RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp)
    } else {
        RectangleShape
    }
    val codeShape: Shape = when {
        isFirst && isLastBlock -> RoundedCornerShape(12.dp)
        isFirst -> RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
        isLastBlock -> RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)
        else -> RectangleShape
    }

    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = cardShape,
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        AppSurface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 14.dp,
                    end = 14.dp,
                    bottom = if (closesCard) 14.dp else 0.dp,
                ),
            shape = codeShape,
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        ) {
            SelectionContainer {
                Text(
                    text = highlighted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 12.dp,
                            top = if (isFirst) 12.dp else 0.dp,
                            end = 12.dp,
                            bottom = if (isLastBlock) 12.dp else 0.dp,
                        ),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    lineHeight = 19.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** 预览截断时的正文底部操作区，支持无缝向下追加更多或直接导出完整正文。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HttpLogBodyFooterSurface(
    detail: HttpLogDetailState,
    busy: Boolean,
    exporting: Boolean,
    emit: HttpLogUiIntent.() -> Unit,
) {
    // 解码后的字符数与传输字节数不同，到达上限时提示配置的字符预算。
    val charCount = if (detail.canLoadMoreBody) detail.rawBody.length else detail.bodyCharLimit
    val loadedLabel = stringResource(R.string.extensions_json_size, charCount)
    val noticeText = if (detail.canLoadMoreBody) {
        stringResource(R.string.http_log_preview_truncated, loadedLabel)
    } else {
        stringResource(R.string.http_log_preview_limit_reached, loadedLabel)
    }

    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp),
        color = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        // 截断说明与增量展开、完整导出操作同区收口，避免强行把大文档塞入内存。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 10.dp, end = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = noticeText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (detail.canLoadMoreBody) {
                    PageOutlinedButton(
                        enabled = !busy,
                        onClick = { HttpLogUiIntent.LoadMoreBody.emit() },
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.content_search_more))
                    }
                }
                PageOutlinedButton(
                    enabled = !exporting,
                    onClick = { HttpLogUiIntent.ExportBody.emit() },
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FileUpload,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.http_log_export_body))
                }
            }
        }
    }
}

/** 完整 JSON 的格式化/原文切换胶囊，采用非可点击 Surface + 内层 clickable 保持紧凑行高。 */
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
                id = if (isFormatted) R.string.http_log_formatted else R.string.http_log_raw,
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
                val start = token.start.coerceAtLeast(0)
                val end = token.end.coerceAtMost(text.length)
                if (start >= end) return@forEach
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
                    start = start,
                    end = end,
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
