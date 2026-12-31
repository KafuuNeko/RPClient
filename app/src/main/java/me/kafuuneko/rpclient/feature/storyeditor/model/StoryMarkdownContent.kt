package me.kafuuneko.rpclient.feature.storyeditor.model

import me.kafuuneko.rpclient.utils.LocatedMarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownInline
import me.kafuuneko.rpclient.utils.MarkdownListItem
import me.kafuuneko.rpclient.utils.MarkdownParser
import me.kafuuneko.rpclient.utils.MarkdownSourceText
import me.kafuuneko.rpclient.utils.MarkdownSourceSpan

/** 故事 Markdown 的展示项。一个语法块可有多个展示项，围栏复制使用完整内容。 */
internal data class StoryMarkdownItem(
    val block: MarkdownBlock,
    val sourceStart: Int,
    val sourceEnd: Int,
    val textSource: MarkdownSourceText? = null,
    val fullCodeText: String? = null,
    val showCodeHeader: Boolean = true,
    val inlineContent: List<MarkdownInline>? = null,
    /** 由外到内各层引用的原文起点，用于区分同一引用的分片和相邻的独立引用。 */
    val quotePath: List<Int> = emptyList(),
) {
    /** 仅当前缀路径相同时，相邻展示项才能共用这一层引用外框。 */
    fun sharedQuoteDepth(other: StoryMarkdownItem?): Int {
        if (other == null) return 0
        return quotePath.indices.firstOrNull { quotePath[it] != other.quotePath.getOrNull(it) }
            ?: quotePath.size
    }

    /**
     * 将整章的高亮范围裁剪为本项的局部原文范围。
     *
     * @param range 整章原文上的高亮区间。
     * @return 当前展示项内可见的高亮片段。
     */
    fun localHighlight(range: StoryEditedTextRange): List<IntRange> {
        return textSource?.spans.orEmpty().mapNotNull { span ->
            val from = maxOf(range.start, span.sourceStart)
            val to = minOf(range.end, span.sourceStart + span.length)
            if (from >= to) null
            else (span.textStart + from - span.sourceStart) until (span.textStart + to - span.sourceStart)
        }
    }
}

internal data class StoryMarkdownBlock(
    val source: LocatedMarkdownBlock,
    val items: List<StoryMarkdownItem>,
)

/** 可重用的解析快照，包含稳定的语法块及其有界展示项。 */
internal class StoryMarkdownContent(
    val draft: StoryDraftSnapshot,
    private val mBlocks: List<StoryMarkdownBlock>,
    val tail: StoryStreamingTail? = null,
) {
    val items = mBlocks.flatMap { it.items }

    /**
     * 以 UTF-16 偏移定位展示项，分隔空行定位到下一项。
     *
     * @param offset 整章原文的字符偏移。
     * @return 包含该位置的展示项下标。
     */
    fun indexAt(offset: Int): Int {
        if (items.isEmpty()) return 0
        val result = items.binarySearchBy(offset) { it.sourceStart }
        if (result >= 0) return result
        val insertionPoint = -result - 1
        val previous = items.getOrNull(insertionPoint - 1)
        if (previous != null && offset < previous.sourceEnd) return insertionPoint - 1
        return insertionPoint.coerceAtMost(items.lastIndex)
    }

    /**
     * 只重新解析可能被追加内容改变的后缀，重用稳定前缀和已切片的展示项。
     * @param next 本轮生成的完整流式尾部。
     * @param checkCancelled 后台解析任务的取消检查。
     * @return 新尾部对应的章节预览快照。
     */
    fun append(
        next: StoryStreamingTail,
        checkCancelled: () -> Unit,
    ): StoryMarkdownContent {
        if (tail == next) return this
        // 独立调用时也不能把旧尾部的偏移套在正则改写后的文本上。
        if (tail != null && !next.extendsTail(tail)) {
            return parse(draft, checkCancelled).append(next, checkCancelled)
        }
        val previousLength = tail?.text?.length ?: 0
        if (previousLength == 0 && next.text.isEmpty()) {
            return StoryMarkdownContent(draft, mBlocks, next)
        }
        val firstNew = next.text.getOrNull(previousLength)
        val beforeNew =
            if (previousLength == 0) draft.content.lastOrNull() else next.text[previousLength - 1]
        val boundary = draft.content.length + previousLength
        // 空行或已结束的围栏使之前的块稳定。仍在写入的最后一行可能改为分隔符或列表。
        val last = mBlocks.lastOrNull()?.source
        val separateBlock = hasBlankLineAtAppend(beforeNew, next.text, previousLength) ||
            (last?.block is MarkdownBlock.Code || last?.block is MarkdownBlock.Details) && !last.hasOpenFence && beforeNew.isLineBreak()
        val reusableCount = when {
            last == null -> 0
            !last.hasOpenFence && separateBlock -> mBlocks.size
            !beforeNew.isLineBreak() && !firstNew.isLineBreak() -> (mBlocks.size - 2).coerceAtLeast(
                0
            )

            else -> mBlocks.lastIndex
        }
        // 尚无已解析块时从原文起点重解析，避免跳过此前收到的缩进空格；已有块则从重解析边界起步。
        val restart = if (last == null) {
            0
        } else {
            mBlocks.getOrNull(reusableCount)?.source?.sourceStart ?: boundary
        }
        val suffix = if (restart < draft.content.length) {
            draft.content.substring(restart) + next.text
        } else {
            next.text.substring(restart - draft.content.length)
        }
        val revised = parseBlocks(suffix, restart, checkCancelled)
        return StoryMarkdownContent(draft, mBlocks.take(reusableCount) + revised, next)
    }

    /**
     * 生成提交与已显示的尾部相同时，只切换草稿版本。
     * @param snapshot 包含已提交尾部的新版本快照。
     * @return 复用完整解析结果的新版本。
     */
    fun committed(snapshot: StoryDraftSnapshot): StoryMarkdownContent =
        StoryMarkdownContent(snapshot, mBlocks)

    companion object {
        /**
         * 解析当前已提交的草稿，并为预览划分展示项。
         * @param draft 待解析的原稿快照。
         * @param checkCancelled 后台解析任务的取消检查。
         * @return 保留原文位置的预览快照。
         */
        fun parse(draft: StoryDraftSnapshot, checkCancelled: () -> Unit): StoryMarkdownContent {
            return StoryMarkdownContent(draft, parseBlocks(draft.content, 0, checkCancelled))
        }

        private fun parseBlocks(
            source: String,
            offset: Int,
            checkCancelled: () -> Unit,
        ): List<StoryMarkdownBlock> {
            return MarkdownParser.parseLocatedBlocks(source, offset, checkCancelled).map {
                checkCancelled()
                StoryMarkdownBlock(it, it.toStoryItems(checkCancelled))
            }
        }
    }
}

private fun hasBlankLineAtAppend(before: Char?, tail: String, start: Int): Boolean {
    var previous = before
    var breaks = if (before.isLineBreak()) 1 else 0
    for (index in start until tail.length) {
        val character = tail[index]
        if (!character.isWhitespace()) break
        if (character.isLineBreak() && !(previous == '\r' && character == '\n')) breaks++
        if (breaks >= 2) return true
        previous = character
    }
    return false
}

private fun Char?.isLineBreak(): Boolean = this == '\n' || this == '\r'

/**
 * 将带原文位置的 Markdown 块转换成故事预览列表条目。
 * @param checkCancelled 分段时检查当前解析任务是否取消。
 * @param quotePath 当前块所属的外层引用路径，同一层的分片共用路径。
 * @return 保留原文范围、可用于滚动和定位的预览条目。
 */
private fun LocatedMarkdownBlock.toStoryItems(
    checkCancelled: () -> Unit,
    quotePath: List<Int> = emptyList(),
): List<StoryMarkdownItem> {
    val currentBlock = block
    // 只拆展示项，增量解析仍以完整引用为单位，避免后续追加改变引用边界时留下旧分片。
    if (quoteChildren.isNotEmpty()) {
        val childPath = quotePath + sourceStart
        return quoteChildren.flatMap { child ->
            checkCancelled()
            child.toStoryItems(checkCancelled, childPath)
        }
    }
    // 列表项分别切分，保留各项原文位置，标记只显示在首段。
    if (currentBlock is MarkdownBlock.ListBlock) {
        return currentBlock.items.zip(listSources).flatMap { (item, source) ->
            checkCancelled()
            source.sourceText.toItems(
                source.sourceStart,
                source.sourceEnd,
                quotePath,
                checkCancelled
            ) { text, first ->
                MarkdownBlock.ListBlock(listOf(item.withText(text, first)))
            }
        }
    }
    // 折叠状态和子树共享同一个展示项，无法按原文映射切分的块也作为单项保留。
    if (currentBlock is MarkdownBlock.Details || sourceText == null) {
        return listOf(
            StoryMarkdownItem(
                currentBlock,
                sourceStart,
                sourceEnd,
                quotePath = quotePath
            )
        )
    }
    return sourceText.toItems(
        sourceStart,
        sourceEnd,
        quotePath,
        checkCancelled,
        (currentBlock as? MarkdownBlock.Code)?.content
    ) { text, _ ->
        when (currentBlock) {
            is MarkdownBlock.Paragraph -> currentBlock.copy(content = text)
            is MarkdownBlock.Heading -> currentBlock.copy(content = text)
            is MarkdownBlock.Quote -> currentBlock.copy(content = text)
            is MarkdownBlock.Code -> currentBlock.copy(content = text)
            else -> currentBlock
        }
    }
}

/** 长列表项分片后只在首段展示标记与任务复选框，后续分片仅保留缩进。 */
private fun MarkdownListItem.withText(text: String, first: Boolean): MarkdownListItem =
    copy(
        marker = if (first) marker else "",
        content = text,
        checked = checked.takeIf { first },
    )

private fun MarkdownSourceText.toItems(
    sourceStart: Int,
    sourceEnd: Int,
    quotePath: List<Int>,
    checkCancelled: () -> Unit,
    fullCode: String? = null,
    block: (text: String, first: Boolean) -> MarkdownBlock,
): List<StoryMarkdownItem> {
    if (text.length <= MAX_ITEM_CHARACTERS && text.count { it == '\n' } < MAX_ITEM_LINES) {
        return listOf(
            StoryMarkdownItem(
                block(text, true),
                sourceStart,
                sourceEnd,
                this,
                fullCode,
                quotePath = quotePath
            )
        )
    }
    val inline = if (fullCode == null && text.mayContainInlineMarkdown()) {
        compileStoryInline(this, checkCancelled)
    } else {
        null
    }
    val visual = inline?.source ?: this
    val items = mutableListOf<StoryMarkdownItem>()
    var start = 0
    // 按显示文本切片，跨片段的强调、链接标签与行内代码沿用已解析的语义。
    do {
        checkCancelled()
        val end = previewSliceEnd(visual.text, start)
        val slice = visual.slice(start, end)
        val first = start == 0
        val firstSpan = slice.spans.firstOrNull()
        val lastSpan = slice.spans.lastOrNull()
        items += StoryMarkdownItem(
            block = block(slice.text, first),
            sourceStart = if (first) sourceStart else firstSpan?.sourceStart ?: sourceStart,
            sourceEnd = if (end == visual.text.length) sourceEnd else lastSpan?.let { it.sourceStart + it.length }
                ?: sourceEnd,
            textSource = slice,
            fullCodeText = fullCode.takeIf { first },
            showCodeHeader = first,
            inlineContent = inline?.slice(start, end),
            quotePath = quotePath,
        )
        start = end
    } while (start < visual.text.length)
    return items
}

/**
 * 为大段落生成可分片的行内样式和位置映射。
 * @param source 带原文映射的行内 Markdown。
 * @param checkCancelled 在后台解析过程中检查取消的回调。
 * @return 可切片的渲染文本、原文位置和行内样式。
 */
private fun compileStoryInline(
    source: MarkdownSourceText,
    checkCancelled: () -> Unit,
): StoryInlineProjection {
    // 在语法解析时记录实际可见字符的位置，使分片边界不包含格式定界符。
    val visible = StringBuilder()
    val mapping = mutableListOf<MarkdownSourceSpan>()
    val parsed = MarkdownParser.parseInlineWithSource(source.text) { start, end ->
        checkCancelled()
        val part = source.slice(start, end)
        mapping += part.spans.map { it.copy(textStart = visible.length + it.textStart) }
        visible.append(part.text)
    }
    // 样式沿用完整节点的嵌套关系，跨分片的加粗、链接和行内图片仍可正确恢复。
    val leaves = mutableListOf<StoryInlineLeaf>()
    var offset = 0
    collectInlineLeaves(parsed, emptyList()) { text, isCode, image, wrappers ->
        checkCancelled()
        if (image != null) {
            leaves += StoryInlineLeaf(
                start = offset,
                text = "",
                code = false,
                wrappers = wrappers,
                image = image,
            )
            return@collectInlineLeaves
        }
        if (text.isEmpty()) return@collectInlineLeaves
        leaves += StoryInlineLeaf(offset, text, isCode, wrappers)
        offset += text.length
    }
    return StoryInlineProjection(MarkdownSourceText(visible.toString(), mapping), leaves)
}

private sealed interface InlineWrapper {
    data object Strong : InlineWrapper
    data object Emphasis : InlineWrapper
    data object Strike : InlineWrapper
    data class Link(val url: String?) : InlineWrapper
}

private data class StoryInlineLeaf(
    val start: Int,
    val text: String,
    val code: Boolean,
    val wrappers: List<InlineWrapper>,
    val image: MarkdownInline.Image? = null,
) {
    val end: Int get() = start + text.length

    /**
     * 按当前片段的可见范围截取叶节点，保留包裹样式。
     *
     * @param from 片段起点。
     * @param to 片段结束位置，不包含该字符。
     * @return 保留图片或文字样式的行内节点。
     */
    fun slice(from: Int, to: Int): MarkdownInline {
        val leaf: MarkdownInline = image ?: run {
            val value = text.substring(maxOf(from, start) - start, minOf(to, end) - start)
            if (code) MarkdownInline.Code(value) else MarkdownInline.Text(value)
        }
        return wrappers.asReversed().fold<InlineWrapper, MarkdownInline>(leaf) { inner, wrapper ->
            val children = listOf(inner)
            when (wrapper) {
                InlineWrapper.Strong -> MarkdownInline.Strong(children)
                InlineWrapper.Emphasis -> MarkdownInline.Emphasis(children)
                InlineWrapper.Strike -> MarkdownInline.Strikethrough(children)
                is InlineWrapper.Link -> MarkdownInline.Link(children, wrapper.url)
            }
        }
    }
}

private class StoryInlineProjection(
    val source: MarkdownSourceText,
    private val mLeaves: List<StoryInlineLeaf>,
) {
    /**
     * 从已解析的行内节点中截取展示范围，保留跨项样式与行内图片。
     *
     * @param start 可见区间起点。
     * @param end 可见区间的排他终点。
     * @return 裁剪后的行内节点。
     */
    fun slice(start: Int, end: Int): List<MarkdownInline> {
        // 图片不占可见文本长度，最后一个片段还要包含落在全文末尾的图片。
        val totalLength = source.text.length
        return buildList {
            for (leaf in mLeaves) {
                if (leaf.image != null) {
                    val includeAtEnd = end == totalLength && leaf.start == totalLength
                    if (leaf.start in start until end || includeAtEnd) {
                        add(leaf.slice(start, end))
                    }
                    continue
                }
                if (leaf.end <= start) continue
                if (leaf.start >= end) break
                add(leaf.slice(start, end))
            }
        }
    }
}

/** 递归保留文本叶子所属的外层样式，用于预览分片后恢复格式。 */
private fun collectInlineLeaves(
    parts: List<MarkdownInline>,
    wrappers: List<InlineWrapper>,
    addLeaf: (String, Boolean, MarkdownInline.Image?, List<InlineWrapper>) -> Unit,
) {
    // 叶子记录当前样式栈，分片时据此重建行内节点。
    parts.forEach { part ->
        when (part) {
            is MarkdownInline.Text -> addLeaf(part.content, false, null, wrappers)
            is MarkdownInline.Code -> addLeaf(part.content, true, null, wrappers)
            is MarkdownInline.Image -> addLeaf("", false, part, wrappers)
            is MarkdownInline.Strong -> collectInlineLeaves(
                part.content,
                wrappers + InlineWrapper.Strong,
                addLeaf,
            )

            is MarkdownInline.Emphasis -> collectInlineLeaves(
                part.content,
                wrappers + InlineWrapper.Emphasis,
                addLeaf,
            )

            is MarkdownInline.Strikethrough -> collectInlineLeaves(
                part.content,
                wrappers + InlineWrapper.Strike,
                addLeaf,
            )

            is MarkdownInline.Link -> collectInlineLeaves(
                part.content,
                wrappers + InlineWrapper.Link(part.url),
                addLeaf,
            )
        }
    }
}

private fun previewSliceEnd(text: String, start: Int): Int {
    val limit = minOf(start + MAX_ITEM_CHARACTERS, text.length)
    var end = limit
    var lineCount = 0
    var lastBreak = -1
    for (index in start until limit) {
        if (text[index] != '\n') continue
        lastBreak = index + 1
        if (++lineCount == MAX_ITEM_LINES) return lastBreak
    }
    if (limit == text.length) return limit
    if (lastBreak > start + MAX_ITEM_CHARACTERS / 2) return lastBreak
    if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
    return end
}

/** 快速判断长文本是否可能包含行内标记、换行标签或裸网址，避免纯文字段落额外构建行内树。 */
private fun String.mayContainInlineMarkdown(): Boolean =
    indexOfAny(INLINE_MARKERS) >= 0
        || contains("://")
        || contains("www.", ignoreCase = true)

private val INLINE_MARKERS = charArrayOf('\\', '*', '_', '`', '~', '[', '!', '<')

private const val MAX_ITEM_CHARACTERS = 2_048
private const val MAX_ITEM_LINES = 32
