package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownHighlightMapper
import me.kafuuneko.rpclient.utils.MarkdownInline
import me.kafuuneko.rpclient.utils.MarkdownParser

private const val CODE_COPY_FEEDBACK_DURATION_MILLIS = 1500L

/**
 * 渲染聊天消息支持的轻量 Markdown 子集。
 *
 * 解析器刻意不执行 HTML，也不加载链接或远程资源；支持角色动作/心理描写（斜体弱化）、
 * 对白（高亮）与纯净粗体排版。单条正文使用独立选择容器，避免选择跨越消息边界。
 *
 * @param content 待解析和渲染的 Markdown 消息正文
 * @param isUser 是否使用用户消息气泡的配色
 * @param modifier 应用于单条消息正文选择容器的修饰符
 * @param blockSpacing 相邻 Markdown 块之间的垂直间距
 * @param highlightedText 需要高亮展示的文本片段，为 null 时不高亮
 * @param highlightedOccurrenceIndex 目标高亮片段在正文中的出现序号
 * @param onHighlightedPosition 高亮起始块布局完成后的纵向坐标回调
 * @param onCopyCodeBlock 点击代码块复制图标时的回调，为 null 时不展示复制按钮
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
                        .filter { markdownHighlightRange -> markdownHighlightRange.listItemIndex == null }
                        .map { markdownHighlightRange -> markdownHighlightRange.start until markdownHighlightRange.endExclusive }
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
                            MarkdownBlockContent(
                                block = block,
                                isUser = isUser,
                                highlightedRanges = blockRanges,
                                highlightedRangesByItem = rangesByBlock[blockIndex].orEmpty()
                                    .filter { it.listItemIndex != null }
                                    .groupBy { requireNotNull(it.listItemIndex) }
                                    .mapValues { (_, ranges) -> ranges.map { it.start until it.endExclusive } },
                                onCopyCodeBlock = onCopyCodeBlock,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 渲染一个 Markdown 块，由消息列和故事惰性列表共用。 */
@Composable
internal fun MarkdownBlockContent(
    block: MarkdownBlock,
    isUser: Boolean,
    highlightedRanges: List<IntRange> = emptyList(),
    highlightedRangesByItem: Map<Int, List<IntRange>> = emptyMap(),
    highlightedSourceRanges: List<IntRange> = emptyList(),
    inlineContent: List<MarkdownInline>? = null,
    fullCodeText: String? = null,
    showCodeHeader: Boolean = true,
    onCopyCodeBlock: ((String) -> Unit)? = null,
) {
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
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f * LocalPageBubbleOpacity.current)
    }
    when (block) {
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
        )

        is MarkdownBlock.Code -> MarkdownCodeBlock(
            content = block.content,
            language = block.language,
            color = textColor,
            copiedColor = linkColor,
            backgroundColor = blockColor,
            highlightedRanges = highlightedRanges + highlightedSourceRanges,
            onCopyCode = onCopyCodeBlock,
            copyText = fullCodeText ?: block.content,
            showCodeHeader = showCodeHeader,
        )

        is MarkdownBlock.Quote -> MarkdownQuoteBlock(
            content = block.content,
            color = textColor,
            narrationColor = narrationColor,
            linkColor = linkColor,
            strongColor = strongColor,
            highlightedRanges = highlightedRanges,
            highlightedSourceRanges = highlightedSourceRanges,
            inlineContent = inlineContent,
            backgroundColor = blockColor,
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
        )

        MarkdownBlock.Divider -> Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(subtleColor.copy(alpha = 0.25f)),
        )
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
) {
    val highlightBackground = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    val highlightForeground = MaterialTheme.colorScheme.primary
    val text = remember(
        content,
        color,
        narrationColor,
        linkColor,
        strongColor,
        highlightedRanges,
        highlightedSourceRanges,
        inlineContent,
        highlightBackground,
        highlightForeground,
    ) {
        val (parts, locatedRanges) = if (inlineContent == null) {
            MarkdownParser.parseInlineWithHighlight(content, highlightedSourceRanges)
        } else {
            inlineContent to emptyList()
        }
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
            highlightBackground
        )
    }
    Text(
        modifier = modifier,
        text = text,
        style = style,
        color = color,
    )
}

/**
 * 渲染 Markdown 围栏代码块，支持顶部语言标签与独立复制图标按钮。
 *
 * - 当存在语言标签或允许复制非空代码时展示顶部栏，并用细分割线与代码正文分隔；
 * - 顶部栏包裹在 [DisableSelection] 中，避免跨段落划词时误选中语言名称；
 * - 代码正文支持横向滚动，并在空内容流式占位期间维持稳定高度。
 *
 * @param content 代码块纯文本内容
 * @param language 围栏声明的语言标签，可为 null 或空白
 * @param color 正文前景色
 * @param copiedColor 复制成功短时反馈图标颜色
 * @param backgroundColor 代码块卡片底色
 * @param highlightedRanges 正文内需要高亮的字符范围列表
 * @param onCopyCode 点击复制图标的回调，为 null 时不展示复制按钮
 */
@Composable
private fun MarkdownCodeBlock(
    content: String,
    language: String?,
    color: Color,
    copiedColor: Color,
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
                        copiedColor = copiedColor,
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
    copiedColor: Color,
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
            MarkdownCodeBlockCopyButton(
                content = content,
                iconColor = headerTextColor,
                copiedColor = copiedColor,
                onCopyCode = onCopyCode,
            )
        }
    }
}

/** 渲染代码块复制图标按钮，并在点击后提供短时对勾反馈。 */
@Composable
private fun MarkdownCodeBlockCopyButton(
    content: String,
    iconColor: Color,
    copiedColor: Color,
    onCopyCode: (String) -> Unit,
) {
    // 使用递增版本号重置延时，连续点击或内容流式变化时都能保持反馈准确。
    var copyFeedbackVersion by remember(content) { mutableIntStateOf(0) }
    val showCopied = copyFeedbackVersion > 0

    LaunchedEffect(copyFeedbackVersion) {
        if (copyFeedbackVersion == 0) return@LaunchedEffect
        delay(CODE_COPY_FEEDBACK_DURATION_MILLIS)
        copyFeedbackVersion = 0
    }

    // 点击后触发外层复制链路并切换短时对勾反馈，保持按钮紧凑不撑高顶栏。
    IconButton(
        onClick = {
            onCopyCode(content)
            copyFeedbackVersion += 1
        },
        modifier = Modifier.size(30.dp),
    ) {
        Crossfade(
            targetState = showCopied,
            label = "CodeBlockCopyIcon",
        ) { copied ->
            Icon(
                imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = stringResource(R.string.copy),
                tint = if (copied) copiedColor else iconColor,
                modifier = Modifier.size(15.dp),
            )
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

@Composable
private fun MarkdownQuoteBlock(
    content: String,
    color: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
    highlightedRanges: List<IntRange> = emptyList(),
    highlightedSourceRanges: List<IntRange> = emptyList(),
    inlineContent: List<MarkdownInline>? = null,
    backgroundColor: Color,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = backgroundColor,
        border = BorderStroke(width = 0.5.dp, color = color.copy(alpha = 0.08f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(3.5.dp)
                    .heightIn(min = 22.dp)
                    .background(color.copy(alpha = 0.55f), CircleShape),
            )
            Spacer(modifier = Modifier.width(10.dp))
            MarkdownInlineText(
                modifier = Modifier.weight(1f),
                content = content,
                color = color,
                narrationColor = narrationColor,
                linkColor = linkColor,
                strongColor = strongColor,
                highlightedRanges = highlightedRanges,
                highlightedSourceRanges = highlightedSourceRanges,
                inlineContent = inlineContent,
                style = MaterialTheme.typography.bodyMedium,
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
) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        block.items.forEachIndexed { itemIndex, item ->
            Row(
                modifier = Modifier.padding(start = (item.indentLevel * 14).dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    modifier = Modifier.width(24.dp),
                    text = item.marker,
                    style = MaterialTheme.typography.bodyMedium,
                    color = markerColor,
                )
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
                )
            }
        }
    }
}

/** 将纯 Markdown 行内模型映射为带有 Compose 样式的 AnnotatedString。 */
private fun AnnotatedString.Builder.appendMarkdownInline(
    parts: List<MarkdownInline>,
    textColor: Color,
    narrationColor: Color,
    linkColor: Color,
    strongColor: Color,
) {
    // 解析器已经完成语法判断，这里只把纯模型映射为 Compose 样式。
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
                appendMarkdownInline(
                    part.content,
                    textColor,
                    narrationColor,
                    linkColor,
                    strongColor
                )
            }

            is MarkdownInline.Emphasis -> withStyle(
                style = SpanStyle(
                    fontStyle = FontStyle.Italic,
                    color = narrationColor,
                ),
            ) {
                appendMarkdownInline(
                    part.content,
                    textColor,
                    narrationColor,
                    linkColor,
                    strongColor
                )
            }

            is MarkdownInline.Strikethrough -> withStyle(
                style = SpanStyle(textDecoration = TextDecoration.LineThrough),
            ) {
                appendMarkdownInline(
                    part.content,
                    textColor,
                    narrationColor,
                    linkColor,
                    strongColor
                )
            }

            is MarkdownInline.Link -> withStyle(
                style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
            ) {
                appendMarkdownInline(
                    part.content,
                    textColor,
                    narrationColor,
                    linkColor,
                    strongColor
                )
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
