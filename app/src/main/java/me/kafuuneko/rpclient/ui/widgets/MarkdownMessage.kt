package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.LocalPlatformContext
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.SubcomposeAsyncImageContent
import coil3.request.ImageRequest
import coil3.size.Scale
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.MarkdownImageSizeCache
import me.kafuuneko.rpclient.libs.media.MarkdownImageTarget
import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.libs.media.MessageImageSize
import me.kafuuneko.rpclient.libs.media.ScopedLocalImageRequest
import me.kafuuneko.rpclient.libs.media.markdownSize
import me.kafuuneko.rpclient.libs.media.tableImage
import me.kafuuneko.rpclient.ui.message.AdaptiveImageLayout
import me.kafuuneko.rpclient.ui.message.LongImageBadge
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownHighlightMapper
import me.kafuuneko.rpclient.utils.MarkdownHighlightRange
import me.kafuuneko.rpclient.utils.MarkdownInline
import me.kafuuneko.rpclient.utils.MarkdownParser
import me.kafuuneko.rpclient.utils.MarkdownTableAlignment
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 将 Compose 文本的网页点击交给当前页面的意图入口，拒绝非网页协议。 */
internal class MarkdownUriHandler(private val mOnOpen: (String) -> Unit) : UriHandler {
    /**
     * 只转发经过校验的 HTTP(S) 地址。
     *
     * @param uri 用户点击的链接地址。
     */
    override fun openUri(uri: String) {
        val url = uri.toHttpUrlOrNull() ?: return
        mOnOpen(url.toString())
    }
}

/**
 * 渲染聊天消息支持的轻量 Markdown 子集，支持标准图片语法（在线 HTTP/HTTPS 与本地 `rpclient://image/<sha256>`）。
 *
 * 解析器不执行 HTML（仅将 `<br>` 视为换行）；支持角色动作/心理描写（斜体弱化）、对白、标题、代码块、引用、
 * 列表与任务列表、表格、裸网址自动链接与自适应图片渲染。
 * 单条正文使用独立选择容器，避免选择跨越消息边界。
 *
 * @param content 待解析和渲染的 Markdown 消息正文
 * @param isUser 是否使用用户消息气泡的配色
 * @param modifier 应用于单条消息正文选择容器的修饰符
 * @param blockSpacing 相邻 Markdown 块之间的垂直间距
 * @param highlightedText 需要高亮展示的文本片段，为 null 时不高亮
 * @param highlightedOccurrenceIndex 目标高亮片段在正文中的出现序号
 * @param onHighlightedPosition 高亮起始块布局完成后的纵向坐标回调
 * @param onCopyCodeBlock 点击代码块复制图标时的回调，为 null 时不展示复制按钮
 * @param localImageUuidsByHash 当前单条消息附件的 `sha256 -> uuid` 映射；仅允许解析并加载当前消息自身的本地图片
 * @param onLocalImageClick 点击已加载的当前消息本地图片时的全屏预览回调，参数为匹配的附件 UUID
 * @param onRemoteImageClick 点击已加载的在线 Markdown 图片时的全屏预览回调
 * @param onImageMeasured Markdown 图片加载完成并获知自然尺寸时的回调，用于气泡宽度自适应
 */
@Composable
fun MarkdownMessageText(
    content: String,
    isUser: Boolean,
    modifier: Modifier = Modifier,
    blockSpacing: Dp = 10.dp,
    highlightedText: String? = null,
    highlightedOccurrenceIndex: Int = 0,
    onHighlightedPosition: ((Float?) -> Unit)? = null,
    onCopyCodeBlock: ((String) -> Unit)? = null,
    localImageUuidsByHash: Map<String, String> = emptyMap(),
    onLocalImageClick: ((String) -> Unit)? = null,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)? = null,
    onImageMeasured: ((String, MessageImageSize) -> Unit)? = null,
) {
    val blocks = remember(content) { MarkdownParser.parseBlocks(content) }
    val selectionColor = if (isUser) {
        pageUserBubbleContentColor()
    } else {
        MaterialTheme.colorScheme.primary
    }
    val selectionColors = remember(selectionColor) {
        TextSelectionColors(
            handleColor = selectionColor,
            backgroundColor = selectionColor.copy(alpha = 0.35f),
        )
    }

    // 每条 Markdown 正文独立选择，避免把外层懒列表纳入选择范围。
    CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
        SelectionContainer(modifier = modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(blockSpacing),
            ) {
                val highlightRanges =
                    remember(blocks, highlightedText, highlightedOccurrenceIndex) {
                        MarkdownHighlightMapper.findRanges(
                            blocks = blocks,
                            highlightedText = highlightedText,
                            occurrenceIndex = highlightedOccurrenceIndex,
                        )
                    }
                val rangesByBlock = remember(highlightRanges) {
                    highlightRanges.groupBy { markdownHighlightRange -> markdownHighlightRange.blockIndex }
                }
                val highlightedStartBlock = highlightRanges.firstOrNull()?.blockIndex
                if (highlightedStartBlock == null && onHighlightedPosition != null) {
                    // 最新修改无法映射时清除旧坐标，避免滚动到上一次结果。
                    SideEffect { onHighlightedPosition(null) }
                }
                blocks.forEachIndexed { blockIndex, block ->
                    val blockRanges = rangesByBlock[blockIndex].orEmpty()
                    // 高亮内容或范围变化时重建该块，使布局回调对应最新生成结果。
                    key(
                        blockIndex,
                        block.takeIf { blockIndex == highlightedStartBlock },
                        blockRanges.takeIf { blockIndex == highlightedStartBlock },
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned(
                                    onGloballyPositioned = { coordinates ->
                                        if (blockIndex == highlightedStartBlock) {
                                            onHighlightedPosition?.invoke(coordinates.positionInParent().y)
                                        }
                                    },
                                ),
                        ) {
                            HighlightedBlock(
                                block = block,
                                isUser = isUser,
                                ranges = blockRanges,
                                onCopyCodeBlock = onCopyCodeBlock,
                                localImageUuidsByHash = localImageUuidsByHash,
                                onLocalImageClick = onLocalImageClick,
                                onRemoteImageClick = onRemoteImageClick,
                                onImageMeasured = onImageMeasured,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 渲染一个 Markdown 块，由消息列和故事惰性列表共用。
 * @param block 当前待渲染的 Markdown 块。
 * @param isUser 是否沿用用户气泡的配色。
 * @param highlightedRanges 当前文本展示坐标中的高亮范围。
 * @param highlightedRangesByItem 按列表项下标组织的展示高亮。
 * @param highlightedSourceRanges 尚需映射到渲染文字的原文高亮。
 * @param inlineContent 故事长段落预先解析并已切片的行内节点。
 * @param fullCodeText 分片代码块使用的完整复制文本。
 * @param showCodeHeader 当前分片是否展示代码块标题和操作。
 * @param onCopyCodeBlock 复制代码块的回调。
 * @param localImageUuidsByHash 当前消息附件的 `sha256 -> uuid` 映射；为空时本地图片引用一律视为缺失。
 * @param onLocalImageClick 点击本条消息本地图片后的全屏预览回调，参数为附件 UUID。
 * @param onRemoteImageClick 点击在线 Markdown 图片后的全屏预览回调。
 * @param onImageMeasured Markdown 图片加载完成后回传目标地址与自然尺寸。
 */
@Composable
internal fun MarkdownBlockContent(
    block: MarkdownBlock,
    isUser: Boolean,
    highlightedRanges: List<IntRange> = emptyList(),
    highlightedRangesByItem: Map<Int, List<IntRange>> = emptyMap(),
    highlightedSourceRanges: List<IntRange> = emptyList(),
    nestedRanges: List<MarkdownHighlightRange> = emptyList(),
    inlineContent: List<MarkdownInline>? = null,
    fullCodeText: String? = null,
    showCodeHeader: Boolean = true,
    onCopyCodeBlock: ((String) -> Unit)? = null,
    localImageUuidsByHash: Map<String, String> = emptyMap(),
    onLocalImageClick: ((String) -> Unit)? = null,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)? = null,
    onImageMeasured: ((String, MessageImageSize) -> Unit)? = null,
) {
    // 消息气泡与故事页面沿用各自前景色，引用和代码背景随容器透明度变化。
    val textColor =
        if (isUser) pageUserBubbleContentColor() else MaterialTheme.colorScheme.onSurface
    val linkColor = if (isUser) pageUserBubbleContentColor() else MaterialTheme.colorScheme.primary
    val strongColor =
        if (isUser) pageUserBubbleContentColor() else MaterialTheme.colorScheme.onSurface
    val subtleColor = textColor.copy(alpha = if (isUser) 0.78f else 0.65f)
    val narrationColor = textColor.copy(alpha = if (isUser) 0.85f else 0.75f)
    val blockColor = if (isUser) {
        textColor.copy(alpha = 0.12f * LocalPageBubbleOpacity.current)
    } else {
        markdownBlockBackground()
    }
    // 按块类型保留排版；长块分片沿用传入的行内节点、原文高亮和完整复制内容。
    when (block) {
        is MarkdownBlock.Details -> MarkdownDetailsBlock(
            block = block,
            color = textColor,
            background = blockColor,
            hasHighlight = highlightedRanges.isNotEmpty() || nestedRanges.isNotEmpty(),
            title = { title ->
                MarkdownInlineText(
                    content = title,
                    color = textColor,
                    narrationColor = narrationColor,
                    linkColor = linkColor,
                    strongColor = strongColor,
                    highlightedRanges = highlightedRanges,
                    style = MaterialTheme.typography.titleSmall,
                    localImageUuidsByHash = localImageUuidsByHash,
                    onLocalImageClick = onLocalImageClick,
                    onRemoteImageClick = onRemoteImageClick,
                    onImageMeasured = onImageMeasured,
                )
            },
            content = {
                val children = nestedRanges.groupBy { it.childPath.first() }
                block.children.forEachIndexed { index, child ->
                    HighlightedBlock(
                        block = child,
                        isUser = isUser,
                        ranges = children[index].orEmpty()
                            .map { it.copy(childPath = it.childPath.drop(1)) },
                        onCopyCodeBlock = onCopyCodeBlock,
                        localImageUuidsByHash = localImageUuidsByHash,
                        onLocalImageClick = onLocalImageClick,
                        onRemoteImageClick = onRemoteImageClick,
                        onImageMeasured = onImageMeasured,
                    )
                }
            },
        )

        is MarkdownBlock.Paragraph -> MarkdownInlineText(
            content = block.content,
            color = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            highlightedRanges = highlightedRanges,
            highlightedSourceRanges = highlightedSourceRanges,
            inlineContent = inlineContent,
            style = MaterialTheme.typography.bodyMedium,
            localImageUuidsByHash = localImageUuidsByHash,
            onLocalImageClick = onLocalImageClick,
            onRemoteImageClick = onRemoteImageClick,
            onImageMeasured = onImageMeasured,
        )

        is MarkdownBlock.Heading -> MarkdownInlineText(
            content = block.content,
            color = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            highlightedRanges = highlightedRanges,
            highlightedSourceRanges = highlightedSourceRanges,
            inlineContent = inlineContent,
            style = block.headingStyle(),
            localImageUuidsByHash = localImageUuidsByHash,
            onLocalImageClick = onLocalImageClick,
            onRemoteImageClick = onRemoteImageClick,
            onImageMeasured = onImageMeasured,
        )

        is MarkdownBlock.Code -> MarkdownCodeBlock(
            content = block.content,
            language = block.language,
            color = textColor,
            backgroundColor = blockColor,
            highlightedRanges = highlightedRanges + highlightedSourceRanges,
            onCopyCode = onCopyCodeBlock,
            copyText = fullCodeText ?: block.content,
            showCodeHeader = showCodeHeader,
        )

        is MarkdownBlock.Quote -> MarkdownQuoteBlock(
            block = block,
            isUser = isUser,
            color = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            highlightedRanges = highlightedRanges,
            highlightedSourceRanges = highlightedSourceRanges,
            nestedRanges = nestedRanges,
            inlineContent = inlineContent,
            backgroundColor = blockColor,
            onCopyCodeBlock = onCopyCodeBlock,
            localImageUuidsByHash = localImageUuidsByHash,
            onLocalImageClick = onLocalImageClick,
            onRemoteImageClick = onRemoteImageClick,
            onImageMeasured = onImageMeasured,
        )

        is MarkdownBlock.ListBlock -> MarkdownListBlock(
            block = block,
            color = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            highlightedRangesByItem = if (inlineContent == null) highlightedRangesByItem else mapOf(
                0 to highlightedRanges
            ),
            firstItemContent = inlineContent,
            firstItemSourceRanges = highlightedSourceRanges,
            markerColor = subtleColor,
            localImageUuidsByHash = localImageUuidsByHash,
            onLocalImageClick = onLocalImageClick,
            onRemoteImageClick = onRemoteImageClick,
            onImageMeasured = onImageMeasured,
        )

        is MarkdownBlock.Image -> MarkdownImageCard(
            alt = block.alt,
            destination = block.destination,
            contentColor = textColor,
            containerColor = blockColor,
            localImageUuidsByHash = localImageUuidsByHash,
            onLocalImageClick = onLocalImageClick,
            onRemoteImageClick = onRemoteImageClick,
            onImageMeasured = onImageMeasured,
        )

        is MarkdownBlock.Table -> MarkdownTableBlock(
            block = block,
            color = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            headerColor = blockColor,
            highlightedRangesByCell = highlightedRangesByItem,
            imageContent = { image, onThumbnailSize ->
                MarkdownImageCard(
                    alt = image.alt,
                    destination = image.destination,
                    contentColor = textColor,
                    containerColor = blockColor,
                    localImageUuidsByHash = localImageUuidsByHash,
                    onLocalImageClick = onLocalImageClick,
                    onRemoteImageClick = onRemoteImageClick,
                    onImageMeasured = onImageMeasured,
                    onThumbnailSize = onThumbnailSize,
                )
            },
        )

        MarkdownBlock.Divider -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(subtleColor.copy(alpha = 0.25f)),
        )
    }
}

/** 只在路径耗尽时将范围应用到本层标题、正文或列表项。 */
@Composable
private fun HighlightedBlock(
    block: MarkdownBlock,
    isUser: Boolean,
    ranges: List<MarkdownHighlightRange>,
    onCopyCodeBlock: ((String) -> Unit)?,
    localImageUuidsByHash: Map<String, String>,
    onLocalImageClick: ((String) -> Unit)?,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)?,
    onImageMeasured: ((String, MessageImageSize) -> Unit)?,
) {
    // 同一处命中可能横跨标题、子块和多个列表项。
    val (local, nested) = ranges.partition { it.childPath.isEmpty() }
    MarkdownBlockContent(
        block = block,
        isUser = isUser,
        highlightedRanges = local.filter { it.listItemIndex == null }
            .map { it.start until it.endExclusive },
        highlightedRangesByItem = local.filter { it.listItemIndex != null }
            .groupBy { requireNotNull(it.listItemIndex) }
            .mapValues { (_, items) -> items.map { it.start until it.endExclusive } },
        nestedRanges = nested,
        onCopyCodeBlock = onCopyCodeBlock,
        localImageUuidsByHash = localImageUuidsByHash,
        onLocalImageClick = onLocalImageClick,
        onRemoteImageClick = onRemoteImageClick,
        onImageMeasured = onImageMeasured,
    )
}

/** 原生折叠容器只渲染已解析的 Markdown，不加载 HTML 或执行样式。 */
@Composable
private fun MarkdownDetailsBlock(
    block: MarkdownBlock.Details,
    color: Color,
    background: Color,
    hasHighlight: Boolean,
    title: @Composable (String) -> Unit,
    content: @Composable () -> Unit,
) {
    // 保留用户手动展开状态，命中搜索高亮时只单向自动展开，清除高亮时不强行合起。
    var expanded by remember(block.defaultOpen) { mutableStateOf(block.defaultOpen || hasHighlight) }
    LaunchedEffect(hasHighlight) {
        if (hasHighlight) expanded = true
    }
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "detailsArrowRotation",
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = background,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.14f)),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    title(block.summary.ifBlank { stringResource(R.string.markdown_details_default_title) })
                }
                DisableSelection {
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = stringResource(
                            if (expanded) R.string.collapse else R.string.expand,
                        ),
                        tint = color,
                        modifier = Modifier.rotate(rotation),
                    )
                }
            }
            // 收起时不保留正文的图片与代码组件，空正文不额外绘制分割线和留白。
            if (block.children.isNotEmpty()) {
                AnimatedVisibility(
                    visible = expanded,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut(),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(
                            color = color.copy(alpha = 0.08f),
                            thickness = 0.5.dp,
                        )
                        Column(
                            modifier = Modifier.padding(
                                start = 12.dp,
                                top = 10.dp,
                                end = 12.dp,
                                bottom = 12.dp,
                            ),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) { content() }
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkdownBlock.Heading.headingStyle(): TextStyle {
    return when (level) {
        1 -> MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
        2 -> MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold)
        else -> MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun MarkdownInlineText(
    content: String,
    color: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
    highlightedRanges: List<IntRange> = emptyList(),
    highlightedSourceRanges: List<IntRange> = emptyList(),
    inlineContent: List<MarkdownInline>? = null,
    style: TextStyle,
    modifier: Modifier = Modifier,
    localImageUuidsByHash: Map<String, String> = emptyMap(),
    onLocalImageClick: ((String) -> Unit)? = null,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)? = null,
    onImageMeasured: ((String, MessageImageSize) -> Unit)? = null,
) {
    val highlightBackground = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val highlightForeground = MaterialTheme.colorScheme.primary
    val parsed = remember(content, highlightedSourceRanges, inlineContent) {
        if (inlineContent == null) {
            MarkdownParser.parseInlineWithHighlight(content, highlightedSourceRanges)
        } else {
            inlineContent to emptyList()
        }
    }
    val parts = parsed.first
    val locatedRanges = parsed.second
    val segments = remember(parts) { splitInlineSegments(parts) }

    // 绝大多数纯文本段落不含行内图片，走单 Text 快路径以保持最佳性能与精确高亮。
    if (segments.size == 1 && segments.first() is InlineRenderSegment.Text) {
        val text = remember(
            parts,
            color,
            narrationColor,
            linkColor,
            strongColor,
            highlightedRanges,
            locatedRanges,
            highlightBackground,
            highlightForeground,
        ) {
            val rendered = buildAnnotatedString {
                appendMarkdownInline(
                    parts = parts,
                    textColor = color,
                    narrationColor = narrationColor,
                    linkColor = linkColor,
                    strongColor = strongColor,
                )
            }
            // 高亮作用于渲染后的可见范围，不能直接套用 Markdown 原文下标。
            rendered.withHighlightRanges(
                highlightedRanges + locatedRanges,
                highlightForeground,
                highlightBackground,
            )
        }
        Text(
            modifier = modifier,
            text = text,
            style = style,
            color = color,
        )
        return
    }

    // 含行内图片时拆分为有序文本段与独立自适应图片卡片，避免窄气泡内小图看不清及选词冲突。
    val allHighlights = remember(highlightedRanges, locatedRanges) {
        highlightedRanges + locatedRanges
    }
    var visibleOffset = 0
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        segments.forEach { segment ->
            when (segment) {
                is InlineRenderSegment.Text -> {
                    val segmentStart = visibleOffset
                    val rendered = remember(
                        segment.parts,
                        color,
                        narrationColor,
                        linkColor,
                        strongColor,
                    ) {
                        buildAnnotatedString {
                            appendMarkdownInline(
                                parts = segment.parts,
                                textColor = color,
                                narrationColor = narrationColor,
                                linkColor = linkColor,
                                strongColor = strongColor,
                            )
                        }
                    }
                    visibleOffset += rendered.length
                    if (rendered.text.isNotBlank()) {
                        val localHighlights =
                            remember(allHighlights, segmentStart, rendered.length) {
                                allHighlights.mapNotNull { range ->
                                    val from = maxOf(range.first, segmentStart) - segmentStart
                                    val to = minOf(
                                        range.last + 1,
                                        segmentStart + rendered.length
                                    ) - segmentStart
                                    if (from < to) from until to else null
                                }
                            }
                        Text(
                            text = rendered.withHighlightRanges(
                                ranges = localHighlights,
                                foreground = highlightForeground,
                                background = highlightBackground,
                            ),
                            style = style,
                            color = color,
                        )
                    }
                }

                is InlineRenderSegment.Image -> {
                    MarkdownImageCard(
                        alt = segment.image.alt,
                        destination = segment.image.destination,
                        contentColor = color,
                        containerColor = color.copy(alpha = 0.08f),
                        localImageUuidsByHash = localImageUuidsByHash,
                        onLocalImageClick = onLocalImageClick,
                        onRemoteImageClick = onRemoteImageClick,
                        onImageMeasured = onImageMeasured,
                    )
                }
            }
        }
    }
}

/**
 * 渲染单张 Markdown 图片（支持在线 HTTP/HTTPS 与当前消息内的本地 `rpclient://image/<sha256>`）。
 *
 * - 包裹在 [DisableSelection] 中，防止划词复制正文时误选占位文案或按钮；
 * - 本地图片先校验哈希是否属于当前消息附件，不匹配时直接展示缺失占位，不访问文件仓库；
 * - 复用 [AdaptiveImageLayout] 的单图比例约束、超长图顶部对齐与「长图」角标，保持与消息附件一致的视觉语言；
 * - 使用 Coil 3 [SubcomposeAsyncImage] 异步加载，按目标显示像素采样兼顾清晰度与 GPU 纹理安全上限。
 *
 * @param onThumbnailSize 表格按解码尺寸更新行内占位，失败时传入 null 为重试按钮留出空间。
 */
@Composable
private fun MarkdownImageCard(
    alt: String,
    destination: String,
    contentColor: Color,
    containerColor: Color,
    localImageUuidsByHash: Map<String, String>,
    onLocalImageClick: ((String) -> Unit)?,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)?,
    onImageMeasured: ((String, MessageImageSize) -> Unit)?,
    onThumbnailSize: ((MessageImageSize?) -> Unit)? = null,
) {
    val target = remember(destination) { MarkdownImageUri.parse(destination) }
    val thumbnail = onThumbnailSize != null
    val shape = RoundedCornerShape(10.dp)
    val borderColor = contentColor.copy(alpha = 0.14f)
    DisableSelection {
        if (target == null) {
            SideEffect { onThumbnailSize?.invoke(null) }
            MarkdownImageErrorCard(
                message = alt.ifBlank { stringResource(R.string.image_unsupported_source) },
                contentColor = contentColor,
                containerColor = containerColor,
                borderColor = borderColor,
                onRetry = null,
            )
            return@DisableSelection
        }
        // 本地图片只允许引用当前消息的附件；未在当前消息内匹配到对应哈希时直接展示缺失占位，不访问文件仓库。
        val resolvedLocalUuid = when (target) {
            is MarkdownImageTarget.LocalHash -> localImageUuidsByHash[target.sha256]
            is MarkdownImageTarget.RemoteUrl -> null
        }
        if (target is MarkdownImageTarget.LocalHash && resolvedLocalUuid == null) {
            SideEffect { onThumbnailSize?.invoke(null) }
            MarkdownImageErrorCard(
                message = alt.ifBlank { stringResource(R.string.image_missing) },
                contentColor = contentColor,
                containerColor = containerColor,
                borderColor = borderColor,
                onRetry = null,
            )
            return@DisableSelection
        }
        val requestData: Any = remember(target, resolvedLocalUuid) {
            when (target) {
                is MarkdownImageTarget.LocalHash -> ScopedLocalImageRequest(
                    uuid = requireNotNull(resolvedLocalUuid),
                    sha256 = target.sha256,
                )

                is MarkdownImageTarget.RemoteUrl -> target
            }
        }
        val cacheKey = remember(target, thumbnail) { target.imageCacheKey(thumbnail) }
        var measuredSize by remember(cacheKey) {
            mutableStateOf(MarkdownImageSizeCache.get(cacheKey))
        }
        var retryToken by remember(cacheKey, resolvedLocalUuid) { mutableIntStateOf(0) }
        val platformContext = LocalPlatformContext.current
        val density = LocalDensity.current

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val layout = if (thumbnail) null else {
                AdaptiveImageLayout.calculateSingle(size = measuredSize, maxWidth = maxWidth)
            }
            // 表格以原始尺寸为准，限制大图解码开销，避免占位区反过来驱动图片缩放和重复请求。
            val widthPx = if (thumbnail) null else {
                with(density) { maxWidth.roundToPx() }.coerceIn(720, 1080)
            }
            val request = remember(platformContext, requestData, widthPx) {
                val builder = ImageRequest.Builder(platformContext)
                    .data(requestData)
                    .scale(Scale.FIT)
                if (widthPx == null) {
                    builder.tableImage()
                } else {
                    builder.size(width = widthPx, height = widthPx * 2)
                }
                builder.build()
            }

            key(cacheKey, resolvedLocalUuid, retryToken) {
                SubcomposeAsyncImage(
                    model = request,
                    contentDescription = alt.ifBlank { stringResource(R.string.message_image) },
                    modifier = if (layout == null) {
                        Modifier.fillMaxSize()
                    } else {
                        Modifier
                            .size(width = layout.width, height = layout.height)
                            .clip(shape)
                            .background(containerColor)
                            .border(width = 0.5.dp, color = borderColor, shape = shape)
                    },
                    onError = { onThumbnailSize?.invoke(null) },
                    onSuccess = { state ->
                        val resolved = state.result.image.markdownSize
                        if (resolved.width > 0 && resolved.height > 0) {
                            MarkdownImageSizeCache.put(cacheKey, resolved)
                            if (onThumbnailSize != null) {
                                onThumbnailSize(resolved)
                            } else {
                                measuredSize = resolved
                            }
                            onImageMeasured?.invoke(destination, resolved)
                        }
                    },
                    loading = {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (thumbnail) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = contentColor.copy(alpha = 0.72f),
                                )
                                return@Box
                            }
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.padding(12.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(22.dp),
                                    strokeWidth = 2.dp,
                                    color = contentColor.copy(alpha = 0.72f),
                                )
                                if (alt.isNotBlank()) {
                                    Text(
                                        text = alt,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentColor.copy(alpha = 0.72f),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    },
                    error = {
                        MarkdownImageErrorCard(
                            message = alt.ifBlank { stringResource(R.string.image_load_failed) },
                            contentColor = contentColor,
                            containerColor = Color.Transparent,
                            borderColor = Color.Transparent,
                            onRetry = { retryToken += 1 },
                            modifier = Modifier.fillMaxSize(),
                        )
                    },
                    success = {
                        val imageScope = this
                        val canClick = when (target) {
                            is MarkdownImageTarget.LocalHash -> onLocalImageClick != null && resolvedLocalUuid != null
                            is MarkdownImageTarget.RemoteUrl -> onRemoteImageClick != null
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clickable(
                                    enabled = canClick,
                                    onClick = {
                                        when (target) {
                                            is MarkdownImageTarget.LocalHash -> {
                                                resolvedLocalUuid?.let { uuid ->
                                                    onLocalImageClick?.invoke(uuid)
                                                }
                                            }

                                            is MarkdownImageTarget.RemoteUrl -> {
                                                onRemoteImageClick?.invoke(target, alt)
                                            }
                                        }
                                    },
                                ),
                        ) {
                            imageScope.SubcomposeAsyncImageContent(
                                modifier = Modifier.fillMaxSize(),
                                alignment = if (layout?.isVerticallyCropped == true) {
                                    Alignment.TopCenter
                                } else {
                                    Alignment.Center
                                },
                                contentScale = if (thumbnail) ContentScale.Fit else ContentScale.Crop,
                            )
                            if (layout?.isLongPortrait == true) {
                                LongImageBadge(
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(6.dp),
                                )
                            }
                        }
                    },
                )
            }
        }
    }
}

/** 渲染 Markdown 图片加载失败或不支持协议时的紧凑占位卡片。 */
@Composable
private fun MarkdownImageErrorCard(
    message: String,
    contentColor: Color,
    containerColor: Color,
    borderColor: Color,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    // 失败占位保留当前图片的操作入口，无法重试时不预留按钮空间。
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(containerColor)
            .then(
                if (borderColor.alpha > 0f) {
                    Modifier.border(width = 0.5.dp, color = borderColor, shape = shape)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.BrokenImage,
                contentDescription = null,
                tint = contentColor.copy(alpha = 0.6f),
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.labelSmall,
                color = contentColor.copy(alpha = 0.72f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            if (onRetry != null) {
                TextButton(
                    onClick = onRetry,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.retry),
                        style = MaterialTheme.typography.labelSmall,
                        color = contentColor,
                    )
                }
            }
        }
    }
}

private sealed interface InlineRenderSegment {
    data class Text(val parts: List<MarkdownInline>) : InlineRenderSegment

    data class Image(val image: MarkdownInline.Image) : InlineRenderSegment
}

/** 判断行内节点树中是否包含图片，供纯文本段落走快速通道。 */
private fun containsInlineImage(parts: List<MarkdownInline>): Boolean = parts.any { part ->
    when (part) {
        is MarkdownInline.Image -> true
        is MarkdownInline.Strong -> containsInlineImage(part.content)
        is MarkdownInline.Emphasis -> containsInlineImage(part.content)
        is MarkdownInline.Strikethrough -> containsInlineImage(part.content)
        is MarkdownInline.Link -> containsInlineImage(part.content)
        is MarkdownInline.Text, is MarkdownInline.Code -> false
    }
}

/** 将混排的行内节点按出现顺序切分为文本段与独立图片段，保留外层文字样式。 */
private fun splitInlineSegments(parts: List<MarkdownInline>): List<InlineRenderSegment> {
    // 没有图片时直接保留原节点，含图片的嵌套样式才需要递归拆分。
    if (!containsInlineImage(parts)) return listOf(InlineRenderSegment.Text(parts))
    val result = mutableListOf<InlineRenderSegment>()
    val pendingText = mutableListOf<MarkdownInline>()

    fun flushText() {
        if (pendingText.isNotEmpty()) {
            result += InlineRenderSegment.Text(pendingText.toList())
            pendingText.clear()
        }
    }

    fun emitWrapped(node: MarkdownInline, wrap: (List<MarkdownInline>) -> MarkdownInline) {
        // 沿用原始子节点，拆分后只给文字重新包裹当前层的样式。
        val children = when (node) {
            is MarkdownInline.Strong -> node.content
            is MarkdownInline.Emphasis -> node.content
            is MarkdownInline.Strikethrough -> node.content
            is MarkdownInline.Link -> node.content
            else -> emptyList()
        }
        val nested = splitInlineSegments(children)
        nested.forEach { segment ->
            when (segment) {
                is InlineRenderSegment.Text -> pendingText += wrap(segment.parts)
                is InlineRenderSegment.Image -> {
                    // 图片独立布局前先提交左侧文字，避免跨过图片合并文本。
                    flushText()
                    result += segment
                }
            }
        }
    }

    parts.forEach { part ->
        when (part) {
            is MarkdownInline.Image -> {
                flushText()
                result += InlineRenderSegment.Image(part)
            }

            is MarkdownInline.Strong -> emitWrapped(part) { items -> MarkdownInline.Strong(items) }
            is MarkdownInline.Emphasis -> emitWrapped(part) { items -> MarkdownInline.Emphasis(items) }
            is MarkdownInline.Strikethrough -> emitWrapped(part) { items ->
                MarkdownInline.Strikethrough(
                    items
                )
            }

            is MarkdownInline.Link -> emitWrapped(part) { items -> part.copy(content = items) }
            is MarkdownInline.Text, is MarkdownInline.Code -> pendingText += part
        }
    }
    flushText()
    return result
}

/**
 * 渲染 Markdown 围栏代码块，支持顶部语言标签与独立复制图标按钮。
 *
 * - 允许显示顶部栏且有语言标签或可复制正文时，用细分割线分隔顶部栏与代码。
 * - 顶部栏包裹在 [DisableSelection] 中，避免跨段落划词时误选中语言名称；
 * - 代码正文支持横向滚动，并在空内容流式占位期间维持稳定高度。
 *
 * @param content 代码块纯文本内容
 * @param language 围栏声明的语言标签，可为 null 或空白
 * @param color 正文前景色
 * @param backgroundColor 代码块卡片底色
 * @param highlightedRanges 正文内需要高亮的字符范围列表
 * @param onCopyCode 点击复制图标的回调，为 null 时不展示复制按钮
 * @param copyText 复制动作使用的完整代码，预览分段时可以长于当前展示的正文
 * @param showCodeHeader 是否允许展示顶部栏，拆分显示时只对首段启用
 */
@Composable
private fun MarkdownCodeBlock(
    content: String,
    language: String?,
    color: Color,
    backgroundColor: Color,
    highlightedRanges: List<IntRange> = emptyList(),
    onCopyCode: ((String) -> Unit)? = null,
    copyText: String = content,
    showCodeHeader: Boolean = true,
) {
    val highlightBackground = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val highlightForeground = MaterialTheme.colorScheme.primary
    val hasLanguage = !language.isNullOrBlank()
    val canCopy =
        onCopyCode != null && showCodeHeader && remember(copyText) { copyText.isNotBlank() }
    val showHeader = showCodeHeader && (hasLanguage || canCopy)
    val highlightedCode =
        remember(content, highlightedRanges, highlightBackground, highlightForeground) {
            // 代码块不解析行内语法，空内容仍保留占位高度。
            AnnotatedString(content.ifBlank { " " })
                .withHighlightRanges(highlightedRanges, highlightForeground, highlightBackground)
        }

    // 使用细描边与圆角卡片承托代码块，与气泡底色和壁纸透明度自然融合。
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = backgroundColor,
        border = BorderStroke(width = 0.5.dp, color = color.copy(alpha = 0.12f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (showHeader) {
                // 标题栏排除在划词选择之外，避免拖选正文时误带出语言标签。
                DisableSelection {
                    MarkdownCodeBlockHeader(
                        language = language,
                        color = color,
                        content = copyText,
                        onCopyCode = if (canCopy) onCopyCode else null,
                    )
                }
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = color.copy(alpha = 0.10f),
                )
            }
            // 横向滚动作用在带内边距的区域之外，长单行滑动到边缘时仍保持舒适留白。
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = highlightedCode,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 18.sp,
                    ),
                    color = color,
                )
            }
        }
    }
}

/** 渲染代码块顶部的语言标签与右侧紧凑复制图标按钮。 */
@Composable
private fun MarkdownCodeBlockHeader(
    language: String?,
    color: Color,
    content: String,
    onCopyCode: ((String) -> Unit)?,
) {
    val hasCopyButton = onCopyCode != null
    val headerTextColor = color.copy(alpha = 0.72f)
    // 图标按钮自带点击留白，收窄右侧边距以对齐正文边距，并使有无按钮时顶栏高度保持一致。
    val headerModifier = Modifier
        .fillMaxWidth()
        .background(color.copy(alpha = 0.05f))
        .padding(
            start = 12.dp,
            end = if (hasCopyButton) 5.dp else 12.dp,
            top = if (hasCopyButton) 2.dp else 9.dp,
            bottom = if (hasCopyButton) 2.dp else 9.dp,
        )

    // 语言标签靠左省略溢出，无语言标签时用弹性空白把复制按钮推至右侧。
    Row(
        modifier = headerModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!language.isNullOrBlank()) {
            Text(
                text = language,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = headerTextColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (onCopyCode != null) {
            IconButton(
                onClick = { onCopyCode(content) },
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = stringResource(R.string.copy),
                    tint = headerTextColor,
                    modifier = Modifier.size(15.dp),
                )
            }
        }
    }
}

/** 限制高亮范围到可见文本长度，正文与代码块共用相同样式。 */
private fun AnnotatedString.withHighlightRanges(
    ranges: List<IntRange>,
    foreground: Color,
    background: Color,
): AnnotatedString {
    if (ranges.isEmpty()) return this
    return buildAnnotatedString {
        append(this@withHighlightRanges)
        // 生成内容可能与上一帧布局不同，越界片段只裁剪，不影响正文渲染。
        ranges.forEach { range ->
            val start = range.first.coerceIn(minimumValue = 0, maximumValue = length)
            val end = (range.last + 1).coerceIn(start, length)
            if (start < end) addStyle(
                style = SpanStyle(
                    background = background,
                    color = foreground,
                    fontWeight = FontWeight.Medium,
                ),
                start = start,
                end = end,
            )
        }
    }
}

/** 故事预览和非用户消息共用相同的块级背景。 */
@Composable
private fun markdownBlockBackground(): Color =
    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f * LocalPageBubbleOpacity.current)

/** 含子块时按折叠块相同的路径递归渲染，透传高亮与代码块复制回调。 */
@Composable
private fun MarkdownQuoteBlock(
    block: MarkdownBlock.Quote,
    isUser: Boolean,
    color: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
    highlightedRanges: List<IntRange> = emptyList(),
    highlightedSourceRanges: List<IntRange> = emptyList(),
    nestedRanges: List<MarkdownHighlightRange> = emptyList(),
    inlineContent: List<MarkdownInline>? = null,
    backgroundColor: Color,
    onCopyCodeBlock: ((String) -> Unit)? = null,
    localImageUuidsByHash: Map<String, String> = emptyMap(),
    onLocalImageClick: ((String) -> Unit)? = null,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)? = null,
    onImageMeasured: ((String, MessageImageSize) -> Unit)? = null,
) {
    MarkdownQuoteFrame(depth = 1, color = color, backgroundColor = backgroundColor) {
        if (block.children.isEmpty()) {
            MarkdownInlineText(
                modifier = Modifier.fillMaxWidth(),
                content = block.content,
                color = color,
                narrationColor = narrationColor,
                linkColor = linkColor,
                strongColor = strongColor,
                highlightedRanges = highlightedRanges,
                highlightedSourceRanges = highlightedSourceRanges,
                inlineContent = inlineContent,
                style = MaterialTheme.typography.bodyMedium,
                localImageUuidsByHash = localImageUuidsByHash,
                onLocalImageClick = onLocalImageClick,
                onRemoteImageClick = onRemoteImageClick,
                onImageMeasured = onImageMeasured,
            )
        } else {
            // 结构化引用按子块路径分发高亮，复用与折叠块一致的递归渲染。
            val childrenByIndex = nestedRanges.groupBy { it.childPath.first() }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                block.children.forEachIndexed { index, child ->
                    HighlightedBlock(
                        block = child,
                        isUser = isUser,
                        ranges = childrenByIndex[index].orEmpty()
                            .map { it.copy(childPath = it.childPath.drop(1)) },
                        onCopyCodeBlock = onCopyCodeBlock,
                        localImageUuidsByHash = localImageUuidsByHash,
                        onLocalImageClick = onLocalImageClick,
                        onRemoteImageClick = onRemoteImageClick,
                        onImageMeasured = onImageMeasured,
                    )
                }
            }
        }
    }
}

/**
 * 为聊天引用和故事分片绘制相同的引用外框，故事列表只组合可见的叶节点。
 *
 * @param depth 解析器限定的外层引用数，普通正文为零。
 * @param sharedAbove 与上一展示项共用的外层引用数。
 * @param sharedBelow 与下一展示项共用的外层引用数。
 * @param color 当前正文颜色。
 * @param backgroundColor 引用底色。
 * @param content 已完成定位和切片的内容。
 */
@Composable
internal fun MarkdownQuoteFrame(
    depth: Int,
    sharedAbove: Int = 0,
    sharedBelow: Int = 0,
    color: Color = MaterialTheme.colorScheme.onSurface,
    backgroundColor: Color = markdownBlockBackground(),
    content: @Composable () -> Unit,
) {
    if (depth <= 0) {
        content()
        return
    }
    // 同一引用跨惰性列表项时，接缝处不留圆角、边框和外部间隙。
    val top = if (sharedAbove > 0) 0.dp else 12.dp
    val bottom = if (sharedBelow > 0) 0.dp else 12.dp
    val standalone = sharedAbove <= 0 && sharedBelow <= 0
    val accentColor = color.copy(alpha = 0.55f)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(top, top, bottom, bottom),
        color = backgroundColor,
        border = if (standalone) BorderStroke(
            width = 0.5.dp,
            color = color.copy(alpha = 0.08f)
        ) else null,
    ) {
        // 直接按内容高度绘制竖条，避免对图片做固有尺寸测量，RTL 下镜像到右侧。
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = if (sharedAbove > 0) 0.dp else 10.dp,
                    bottom = if (sharedBelow > 0) 0.dp else 10.dp,
                )
                .drawBehind {
                    val barWidth = 3.5.dp.toPx()
                    val barX =
                        if (layoutDirection == LayoutDirection.Rtl) size.width - barWidth else 0f
                    val radius = if (standalone) barWidth / 2f else 0f
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(x = barX, y = 0f),
                        size = Size(width = barWidth, height = size.height),
                        cornerRadius = CornerRadius(x = radius, y = radius),
                    )
                }
                // 只在最内侧共享层留一次段间距，竖线仍贯穿间距。
                .padding(start = 13.5.dp, top = if (sharedAbove == 1) 8.dp else 0.dp),
        ) {
            MarkdownQuoteFrame(
                depth = depth - 1,
                sharedAbove = (sharedAbove - 1).coerceAtLeast(0),
                sharedBelow = (sharedBelow - 1).coerceAtLeast(0),
                color = color,
                backgroundColor = backgroundColor,
                content = content,
            )
        }
    }
}

@Composable
private fun MarkdownListBlock(
    block: MarkdownBlock.ListBlock,
    color: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
    highlightedRangesByItem: Map<Int, List<IntRange>> = emptyMap(),
    firstItemSourceRanges: List<IntRange> = emptyList(),
    firstItemContent: List<MarkdownInline>? = null,
    markerColor: Color,
    localImageUuidsByHash: Map<String, String> = emptyMap(),
    onLocalImageClick: ((String) -> Unit)? = null,
    onRemoteImageClick: ((MarkdownImageTarget.RemoteUrl, String) -> Unit)? = null,
    onImageMeasured: ((String, MessageImageSize) -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        block.items.forEachIndexed { itemIndex, item ->
            Row(
                modifier = Modifier.padding(start = LIST_INDENT_STEP * item.indentLevel),
                verticalAlignment = Alignment.Top,
            ) {
                // 任务框只替代无序圆点，有序任务仍保留原文中的编号。
                val checked = item.checked
                when {
                    item.marker.isEmpty() -> Spacer(
                        modifier = Modifier.width(
                            LIST_UNORDERED_MARKER_WIDTH
                        )
                    )

                    item.marker == "-" -> if (checked == null) {
                        MarkdownUnorderedBullet(
                            indentLevel = item.indentLevel,
                            color = markerColor,
                        )
                    }

                    else -> DisableSelection {
                        Text(
                            modifier = Modifier
                                .widthIn(min = LIST_ORDERED_MIN_MARKER_WIDTH)
                                .padding(end = 6.dp),
                            text = item.marker,
                            style = MaterialTheme.typography.bodyMedium,
                            color = markerColor,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                if (checked != null) {
                    MarkdownTaskCheckbox(
                        checked = checked,
                        checkedColor = linkColor,
                        uncheckedColor = markerColor,
                    )
                }
                MarkdownInlineText(
                    modifier = Modifier.weight(1f),
                    content = item.content,
                    color = color,
                    narrationColor = narrationColor,
                    linkColor = linkColor,
                    strongColor = strongColor,
                    highlightedRanges = highlightedRangesByItem[itemIndex].orEmpty(),
                    inlineContent = firstItemContent.takeIf { itemIndex == 0 },
                    highlightedSourceRanges = firstItemSourceRanges.takeIf { itemIndex == 0 }
                        .orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    localImageUuidsByHash = localImageUuidsByHash,
                    onLocalImageClick = onLocalImageClick,
                    onRemoteImageClick = onRemoteImageClick,
                    onImageMeasured = onImageMeasured,
                )
            }
        }
    }
}

private const val LIST_MARKER_INLINE_ID = "list_marker"
private val LIST_INDENT_STEP = 16.dp
private val LIST_UNORDERED_MARKER_WIDTH = 16.dp
private val LIST_ORDERED_MIN_MARKER_WIDTH = 20.dp
private val LIST_TASK_MIN_MARKER_WIDTH = 22.dp

/**
 * 借助 `bodyMedium` 文本排版与 `PlaceholderVerticalAlign.TextCenter` 渲染列表图形标记。
 *
 * - 与正文共用相同的字号和行高计算，避免因 `lineHeight` 底部行距留白导致标记下坠；
 * - 标记尺寸随正文字号和系统字体缩放联动，外层禁用划词以防止拖选正文时带出占位符。
 */
@Composable
private fun MarkdownInlineAlignedMarker(
    minColumnWidth: Dp,
    markerSizeFactor: Float,
    contentKey: Any,
    content: @Composable () -> Unit,
) {
    val bodyStyle = MaterialTheme.typography.bodyMedium
    // 按正文字号比例确定占位尺寸，保证落入字形上下界内且基线与正文首行完全一致。
    val markerSize = if (bodyStyle.fontSize.isSp) {
        bodyStyle.fontSize * markerSizeFactor
    } else {
        (14f * markerSizeFactor).sp
    }
    val inlineText = remember {
        buildAnnotatedString {
            appendInlineContent(id = LIST_MARKER_INLINE_ID, alternateText = "\uFFFC")
        }
    }
    val inlineContent = remember(contentKey, markerSize) {
        mapOf(
            LIST_MARKER_INLINE_ID to InlineTextContent(
                placeholder = Placeholder(
                    width = markerSize,
                    height = markerSize,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                ),
            ) {
                content()
            },
        )
    }
    // 外层禁用划词并保持与普通标记一致的单行布局，避免拖选正文时带出占位字符。
    DisableSelection {
        Text(
            modifier = Modifier
                .widthIn(min = minColumnWidth)
                .padding(end = 6.dp),
            text = inlineText,
            inlineContent = inlineContent,
            style = bodyStyle,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/** 按嵌套层级绘制实心圆、空心圆与实心圆角方块无序列表圆点，避免不同系统字体符号大小与基线不一。 */
@Composable
private fun MarkdownUnorderedBullet(
    indentLevel: Int,
    color: Color,
) {
    val styleLevel = indentLevel.coerceIn(0, 2)
    // 通过内联占位让圆点始终与首行字形垂直居中，三层分别采用实心圆、空心圆与圆角方块。
    MarkdownInlineAlignedMarker(
        minColumnWidth = LIST_UNORDERED_MARKER_WIDTH,
        markerSizeFactor = 0.6f,
        contentKey = styleLevel to color,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // 半径按占位尺寸比例计算，保证在各系统字体和缩放倍率下视觉大小均衡。
            val dotRadius = minOf(size.width, size.height) * 0.27f
            when (styleLevel) {
                0 -> drawCircle(
                    color = color,
                    radius = dotRadius,
                    center = center,
                )

                1 -> drawCircle(
                    color = color,
                    radius = dotRadius,
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx()),
                )

                else -> {
                    val side = dotRadius * 1.85f
                    val corner = side * 0.22f
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x = center.x - side / 2f, y = center.y - side / 2f),
                        size = Size(width = side, height = side),
                        cornerRadius = CornerRadius(x = corner, y = corner),
                    )
                }
            }
        }
    }
}

/** 只读展示 GFM 任务项的勾选状态，通过行内占位符与正文首行字形垂直居中对齐。 */
@Composable
private fun MarkdownTaskCheckbox(
    checked: Boolean,
    checkedColor: Color,
    uncheckedColor: Color,
) {
    val tint = if (checked) checkedColor else uncheckedColor
    // 使用与正文同字号比例的占位复选框，兼顾完成态对比度与只读无障碍播报。
    MarkdownInlineAlignedMarker(
        minColumnWidth = LIST_TASK_MIN_MARKER_WIDTH,
        markerSizeFactor = 1.15f,
        contentKey = checked to tint,
    ) {
        Icon(
            imageVector = if (checked) {
                Icons.Rounded.CheckBox
            } else {
                Icons.Rounded.CheckBoxOutlineBlank
            },
            contentDescription = stringResource(
                if (checked) R.string.markdown_task_checked else R.string.markdown_task_unchecked,
            ),
            tint = tint,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

private const val MAX_TABLE_TEXT_CHARS = 1_024
private const val MAX_TABLE_TEXT_ROWS = 32
private const val TABLE_CELL_SEPARATOR = " | "
private val TABLE_MAX_COLUMN_WIDTH = 240.dp
private val TABLE_CELL_PADDING = 10.dp
private val TABLE_IMAGE_MAX_WIDTH = TABLE_MAX_COLUMN_WIDTH - TABLE_CELL_PADDING * 2
private val TABLE_IMAGE_LOADING_SIZE = DpSize(width = 24.dp, height = 24.dp)
private val TABLE_IMAGE_ERROR_SIZE = DpSize(width = 144.dp, height = 112.dp)

/** 单元格文字和按出现顺序注册的图片共用同一组占位符下标。 */
private data class TableCellContent(
    val text: AnnotatedString,
    val images: List<MarkdownInline.Image>,
)

private typealias TableImageContent = @Composable (MarkdownInline.Image, (MessageImageSize?) -> Unit) -> Unit

/**
 * 渲染 GFM 表格，普通表格按列自适应宽度，超出网格容量时分段展示实际内容。
 *
 * - 网格内的图片参与行内排版，分段文本保留图片替代文字。
 * - 只为容量范围内的表格补齐尾列，超宽时整体横向滚动。
 *
 * @param block 待渲染的表格。
 * @param headerColor 表头底色，数据行以其半透明色做斑马纹。
 * @param highlightedRangesByCell 按单元格下标组织的可见文本高亮范围。
 * @param imageContent 复用当前消息的图片加载权限与预览回调。
 */
@Composable
private fun MarkdownTableBlock(
    block: MarkdownBlock.Table,
    color: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
    headerColor: Color,
    highlightedRangesByCell: Map<Int, List<IntRange>>,
    imageContent: TableImageContent,
) {
    val highlightColor = MaterialTheme.colorScheme.primary
    val bodyStyle = MaterialTheme.typography.bodyMedium
    val headerStyle = bodyStyle.copy(fontWeight = FontWeight.SemiBold)
    val rendersGrid = block.rendersGrid
    val cellContent = remember(
        color,
        narrationColor,
        linkColor,
        strongColor,
        highlightColor,
        highlightedRangesByCell,
        rendersGrid,
    ) {
        { index: Int, source: String ->
            val images =
                if (rendersGrid && "![" in source) mutableListOf<MarkdownInline.Image>() else null
            val text = buildAnnotatedString {
                appendMarkdownInline(
                    parts = MarkdownParser.parseInline(source),
                    inlineImages = images,
                    textColor = color,
                    narrationColor = narrationColor,
                    linkColor = linkColor,
                    strongColor = strongColor,
                )
            }.withHighlightRanges(
                ranges = highlightedRangesByCell[index].orEmpty(),
                foreground = highlightColor,
                background = highlightColor.copy(alpha = 0.16f),
            )
            TableCellContent(text = text, images = images.orEmpty())
        }
    }
    // 在创建任何单元格节点之前切换布局，长文本不进入固定行高测量。
    if (!rendersGrid) {
        val chunks = remember(block, cellContent) {
            block.textChunks { index, source -> cellContent(index, source).text }
        }
        Column(modifier = Modifier.fillMaxWidth()) {
            chunks.forEach { text -> Text(text = text, style = bodyStyle, color = color) }
        }
        return
    }

    val columnCount = block.header.size
    val gridColor = color.copy(alpha = 0.14f)
    val stripeColor = headerColor.copy(alpha = headerColor.alpha * 0.5f)
    val shape = RoundedCornerShape(12.dp)
    // 滚动容器占满可用宽度，表格本身保持内容宽度，窄表不被强行拉伸。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        MarkdownTableLayout(
            columnCount = columnCount,
            modifier = Modifier
                .clip(shape)
                .border(width = 0.5.dp, color = gridColor, shape = shape),
        ) {
            block.allRows.forEachIndexed { row, cells ->
                val background = when {
                    row == 0 -> headerColor
                    row % 2 == 0 -> stripeColor
                    else -> Color.Transparent
                }
                block.alignments.forEachIndexed { column, alignment ->
                    val index = block.cellIndex(row = row, column = column)
                    val source = cells.getOrElse(column) { "" }
                    MarkdownTableCell(
                        content = remember(index, source, cellContent) {
                            cellContent(
                                index,
                                source
                            )
                        },
                        imageContent = imageContent,
                        style = if (row == 0) headerStyle else bodyStyle,
                        alignment = alignment,
                        color = color,
                        background = background,
                        gridColor = gridColor,
                        drawEnd = column < columnCount - 1,
                        drawBottom = row < block.rows.size,
                    )
                }
            }
        }
    }
}

/**
 * 将超大表格按行合并为有界文本块，保留行内样式与链接，避免为每格创建布局节点。
 *
 * @param cellText 根据行优先下标和原始内容生成单元格的可见文本。
 * @return 按展示顺序排列的文本块。
 */
private fun MarkdownBlock.Table.textChunks(
    cellText: (Int, String) -> AnnotatedString,
): List<AnnotatedString> = buildList {
    var buffer = AnnotatedString.Builder()
    fun flush() {
        if (buffer.length > 0) add(buffer.toAnnotatedString())
        buffer = AnnotatedString.Builder()
    }

    // 以换行和竖线区分实际行列，不补齐短行，避免宽表头放大文本量。
    allRows.forEachIndexed { rowIndex, row ->
        if (rowIndex > 0) {
            if (buffer.length >= MAX_TABLE_TEXT_CHARS || rowIndex % MAX_TABLE_TEXT_ROWS == 0) {
                flush()
            } else {
                buffer.append('\n')
            }
        }
        row.forEachIndexed cell@{ column, source ->
            if (column > 0) {
                // 连续空列也会写入分隔符，需独立检查剩余空间。
                if (buffer.length + TABLE_CELL_SEPARATOR.length > MAX_TABLE_TEXT_CHARS) flush()
                buffer.append(TABLE_CELL_SEPARATOR)
            }
            if (source.isEmpty()) return@cell
            val text = cellText(cellIndex(row = rowIndex, column = column), source)
            // 单格也可能超过布局上限，切分时保留跨段样式且不拆开 UTF-16 代理对。
            var start = 0
            while (start < text.length) {
                if (buffer.length >= MAX_TABLE_TEXT_CHARS - 1) flush()
                val count = minOf(MAX_TABLE_TEXT_CHARS - buffer.length, text.length - start)
                var end = start + count
                if (end < text.length && text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
                buffer.append(text, start, end)
                start = end
            }
        }
    }
    flush()
}

/** 同行单元格共享高度，内线跟随逻辑结束侧，外框由表格的圆角描边负责。 */
@Composable
private fun MarkdownTableCell(
    content: TableCellContent,
    imageContent: TableImageContent,
    style: TextStyle,
    alignment: MarkdownTableAlignment,
    color: Color,
    background: Color,
    gridColor: Color,
    drawEnd: Boolean,
    drawBottom: Boolean,
) {
    Box(
        modifier = Modifier
            .background(background)
            .drawBehind {
                // placeRelative 会镜像列的位置，竖线必须同步移到 RTL 单元格的左侧。
                val stroke = 0.5.dp.toPx().coerceAtLeast(1f)
                if (drawEnd) {
                    val x = if (layoutDirection == LayoutDirection.Rtl) {
                        stroke / 2
                    } else {
                        size.width - stroke / 2
                    }
                    drawLine(
                        color = gridColor,
                        start = Offset(x, 0f),
                        end = Offset(x, size.height),
                        strokeWidth = stroke
                    )
                }
                if (drawBottom) {
                    val y = size.height - stroke / 2
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = stroke
                    )
                }
            }
            .padding(horizontal = TABLE_CELL_PADDING, vertical = 7.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Text(
            modifier = Modifier.fillMaxWidth(),
            text = content.text,
            inlineContent = tableInlineImages(content.images, imageContent),
            style = style,
            color = color,
            textAlign = when (alignment) {
                MarkdownTableAlignment.Start -> TextAlign.Start
                MarkdownTableAlignment.Center -> TextAlign.Center
                MarkdownTableAlignment.End -> TextAlign.End
            },
        )
    }
}

/**
 * 按行优先顺序排列单元格的网格布局，同列等宽、同行等高。
 *
 * 列宽取该列单元格最大固有宽度并限制在 [minColumnWidth]..[maxColumnWidth]，超过上限的内容在列内换行；
 * 行高取该行单元格在最终列宽下的最大高度，使每个单元格只以固定尺寸测量一次，背景与分隔线可铺满整格。
 */
@Composable
private fun MarkdownTableLayout(
    columnCount: Int,
    modifier: Modifier = Modifier,
    minColumnWidth: Dp = 48.dp,
    maxColumnWidth: Dp = TABLE_MAX_COLUMN_WIDTH,
    content: @Composable () -> Unit,
) {
    Layout(content = content, modifier = modifier) { measurables, _ ->
        val minWidth = minColumnWidth.roundToPx()
        val maxWidth = maxColumnWidth.roundToPx()
        val rowCount = (measurables.size + columnCount - 1) / columnCount
        // 先确定同列共享的宽度，换行后的高度依赖该宽度。
        val columnWidths = IntArray(columnCount) { minWidth }
        measurables.forEachIndexed { index, measurable ->
            val column = index % columnCount
            val preferred =
                measurable.maxIntrinsicWidth(Constraints.Infinity).coerceAtMost(maxWidth)
            columnWidths[column] = maxOf(columnWidths[column], preferred)
        }
        val rowHeights = IntArray(rowCount)
        measurables.forEachIndexed { index, measurable ->
            val row = index / columnCount
            val height = measurable.minIntrinsicHeight(columnWidths[index % columnCount])
            rowHeights[row] = maxOf(rowHeights[row], height)
        }
        // 固定同行高度，避免短文本的底色和分隔线只覆盖部分行高。
        val placeables = measurables.mapIndexed { index, measurable ->
            measurable.measure(
                Constraints.fixed(
                    width = columnWidths[index % columnCount],
                    height = rowHeights[index / columnCount],
                ),
            )
        }
        layout(width = columnWidths.sum(), height = rowHeights.sum()) {
            var y = 0
            for (row in 0 until rowCount) {
                var x = 0
                for (column in 0 until columnCount) {
                    placeables.getOrNull(row * columnCount + column)?.placeRelative(x, y)
                    x += columnWidths[column]
                }
                y += rowHeights[row]
            }
        }
    }
}

/** 表格使用原图尺寸，正文按气泡宽度采样，两种尺寸不能相互覆盖。 */
private fun MarkdownImageTarget.imageCacheKey(thumbnail: Boolean): String {
    val key = when (this) {
        is MarkdownImageTarget.LocalHash -> "hash:$sha256"
        is MarkdownImageTarget.RemoteUrl -> url
    }
    return if (thumbnail) "table:$key" else key
}

/** 每张图片的自然尺寸分别参与文字固有尺寸计算，行高和列宽由实际内容决定。 */
@Composable
private fun tableInlineImages(
    images: List<MarkdownInline.Image>,
    imageContent: TableImageContent,
): Map<String, InlineTextContent> {
    if (images.isEmpty()) return emptyMap()
    val density = LocalDensity.current
    return images.indices.associate { index ->
        val image = images[index]
        // 滚动返回时沿用已知的宽高比，首次加载只为进度指示器预留一行。
        var size by remember(image.destination) {
            val key = MarkdownImageUri.parse(image.destination)?.imageCacheKey(thumbnail = true)
            val cached = key?.let(MarkdownImageSizeCache::get)
            mutableStateOf(
                cached?.let { AdaptiveImageLayout.tableImageSize(it, TABLE_IMAGE_MAX_WIDTH) }
                    ?: TABLE_IMAGE_LOADING_SIZE,
            )
        }
        val content = remember(image, size, density, imageContent) {
            val placeholder = with(density) {
                Placeholder(
                    width = size.width.toSp(),
                    height = size.height.toSp(),
                    placeholderVerticalAlign = PlaceholderVerticalAlign.Center,
                )
            }
            InlineTextContent(placeholder) {
                imageContent(image) { measured ->
                    size = if (measured == null) {
                        TABLE_IMAGE_ERROR_SIZE
                    } else {
                        AdaptiveImageLayout.tableImageSize(measured, TABLE_IMAGE_MAX_WIDTH)
                    }
                }
            }
        }
        index.toString() to content
    }
}

/**
 * 将行内节点及其嵌套样式写入同一段 Compose 文本。
 * @param inlineImages 接收表格中的行内图片，分段文本不提供该列表，仅写入替代文字。
 */
private fun AnnotatedString.Builder.appendMarkdownInline(
    parts: List<MarkdownInline>,
    textColor: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
    inlineImages: MutableList<MarkdownInline.Image>? = null,
) {
    // 嵌套强调和链接沿用同一张图片列表，确保占位符下标在单元格内唯一。
    fun appendChildren(children: List<MarkdownInline>) {
        appendMarkdownInline(
            parts = children,
            textColor = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            inlineImages = inlineImages,
        )
    }

    parts.forEach { part ->
        when (part) {
            is MarkdownInline.Text -> append(part.content)
            is MarkdownInline.Code -> withStyle(
                style = SpanStyle(
                    fontFamily = FontFamily.Monospace,
                    background = textColor.copy(alpha = 0.10f),
                ),
            ) {
                append(part.content)
            }

            is MarkdownInline.Strong -> withStyle(
                style = SpanStyle(
                    color = strongColor,
                    fontWeight = FontWeight.Bold,
                ),
            ) {
                appendChildren(part.content)
            }

            is MarkdownInline.Emphasis -> withStyle(
                style = SpanStyle(
                    fontStyle = FontStyle.Italic,
                    color = narrationColor,
                ),
            ) {
                appendChildren(part.content)
            }

            is MarkdownInline.Strikethrough -> withStyle(
                style = SpanStyle(textDecoration = TextDecoration.LineThrough),
            ) {
                appendChildren(part.content)
            }

            is MarkdownInline.Link -> {
                val start = length
                appendChildren(part.content)
                // 仅标记实际可见的标签字符。
                if (part.url != null && start < length) {
                    val style =
                        SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
                    addLink(
                        url = LinkAnnotation.Url(part.url, styles = TextLinkStyles(style = style)),
                        start = start,
                        end = length,
                    )
                }
            }

            is MarkdownInline.Image -> if (inlineImages == null) {
                append(part.alt)
            } else {
                appendInlineContent(
                    id = inlineImages.size.toString(),
                    alternateText = part.inlineText
                )
                inlineImages += part
            }
        }
    }
}

@Preview(widthDp = 360, showBackground = true)
@Composable
private fun MarkdownCodeBlockPreview() {
    // 固定主题配色，直观检查带语言标签、无语言标签与用户气泡配色的代码块顶栏对齐效果。
    AppTheme(dynamicColor = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MarkdownMessageText(
                content = """
                    Base Prompt

                    ```text
                    1girl, solo, catgirl, greyish-blue short hair, soft watercolor shading
                    ```

                    ```
                    plain fenced block without language label
                    ```
                """.trimIndent(),
                isUser = false,
                onCopyCodeBlock = {},
            )
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primary,
            ) {
                MarkdownMessageText(
                    content = """
                        ```kotlin
                        val greeting = "Hello RPClient"
                        ```
                    """.trimIndent(),
                    isUser = true,
                    modifier = Modifier.padding(12.dp),
                    onCopyCodeBlock = {},
                )
            }
        }
    }
}

@Preview(widthDp = 360, showBackground = true)
@Composable
private fun MarkdownTablePreview() {
    // 固定主题配色，检查对齐、长文本换行与超宽表格的横向滚动。
    AppTheme(dynamicColor = false) {
        MarkdownMessageText(
            content = """
                角色属性如下：
                | 属性 | 数值 | 说明 |
                | :--- | :---: | ---: |
                | **力量** | 12 | 近战伤害加成，影响负重上限与攻击后摇 |
                | *敏捷* | 18 | `闪避` |
                | 智力 | 9 |
            """.trimIndent(),
            isUser = false,
            modifier = Modifier.padding(16.dp),
        )
    }
}
