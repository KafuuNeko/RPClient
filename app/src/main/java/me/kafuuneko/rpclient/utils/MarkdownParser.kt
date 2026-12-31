package me.kafuuneko.rpclient.utils

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Markdown 渲染器支持的块级语法模型，不依赖 Compose 类型。 */
internal sealed class MarkdownBlock {
    data class Paragraph(val content: String) : MarkdownBlock()

    data class Heading(val level: Int, val content: String) : MarkdownBlock()

    data class Code(val language: String?, val content: String) : MarkdownBlock()

    data class Quote(
        val content: String,
        val children: List<MarkdownBlock> = emptyList(),
    ) : MarkdownBlock()

    data class ListBlock(val items: List<MarkdownListItem>) : MarkdownBlock()

    data class Image(
        val alt: String,
        val destination: String,
        val title: String? = null,
    ) : MarkdownBlock()

    data class Details(
        val summary: String,
        val content: String,
        val defaultOpen: Boolean = false,
        val children: List<MarkdownBlock> = emptyList(),
    ) : MarkdownBlock()

    /**
     * GFM 管道表格，单元格保留未解析的行内 Markdown。
     *
     * @param header 表头单元格，数量即列数。
     * @param alignments 各列的水平对齐方式，与表头数量一致。
     * @param rows 数据行，只保留实际写出的列，缺失的尾列由网格布局补空。
     */
    data class Table(
        val header: List<String>,
        val alignments: List<MarkdownTableAlignment>,
        val rows: List<List<String>>,
    ) : MarkdownBlock() {
        /** 按展示顺序遍历表头和数据行，避免搜索和高亮为短行分配空单元格。 */
        val allRows: Sequence<List<String>> get() = sequenceOf(header) + rows.asSequence()

        /** 渲染和附件去重必须共用同一判断，分段文本中的替代文字不能隐藏附件。 */
        val rendersGrid: Boolean = fitsGrid()

        /** 保留缺列对应的下标，使短行之后的高亮与网格坐标一致。 */
        fun cellIndex(row: Int, column: Int): Int = row * header.size + column

        /** 网格一次组合全部单元格，分别限制补齐后的格数、实际文本量和图片加载数量。 */
        private fun fitsGrid(): Boolean {
            if (header.size.toLong() * (rows.size + 1L) > MAX_GRID_CELLS) return false
            var remainingChars = MAX_GRID_CHARS
            var remainingImages = MAX_GRID_IMAGES
            for (row in allRows) {
                for (cell in row) {
                    if (cell.length > MAX_CELL_CHARS || cell.length > remainingChars) return false
                    remainingChars -= cell.length
                    // 只解析可能含图的单元格，代码示例和转义标记不占用图片额度。
                    if ("![" in cell) {
                        MarkdownParser.parseInline(cell).forEachImage { remainingImages-- }
                        if (remainingImages < 0) return false
                    }
                }
            }
            return true
        }

        private companion object {
            const val MAX_GRID_CELLS = 1_024
            const val MAX_GRID_CHARS = 65_536
            const val MAX_CELL_CHARS = 1_024
            const val MAX_GRID_IMAGES = 24
        }
    }

    data object Divider : MarkdownBlock()
}

/** 表格列的水平对齐方式，由分隔行中冒号的位置决定，未声明时按起始侧对齐。 */
internal enum class MarkdownTableAlignment { Start, Center, End }

/** 将规范化后的块文本映射回精确的 UTF-16 原文区间。 */
internal data class MarkdownSourceSpan(val sourceStart: Int, val textStart: Int, val length: Int) {
    val textEnd: Int get() = textStart + length
}

internal data class MarkdownSourceText(val text: String, val spans: List<MarkdownSourceSpan>) {
    /**
     * 仅取显示片段覆盖的原文映射，并将文本下标重置为片段局部坐标。
     *
     * @param start 显示区间起点。
     * @param end 显示区间的排他终点。
     * @return 保留原文偏移映射的子片段。
     */
    fun slice(start: Int, end: Int): MarkdownSourceText {
        if (start == 0 && end == text.length) return this
        val mapped = ArrayList<MarkdownSourceSpan>()
        // 先定位首条相交映射，避免大块的每个展示项都遍历前缀。
        val found = spans.binarySearchBy(start + 1) { it.textEnd }
        val first = if (found < 0) -found - 1 else found
        for (index in first until spans.size) {
            val span = spans[index]
            if (span.textStart >= end) break
            val from = maxOf(start, span.textStart)
            val to = minOf(end, span.textEnd)
            if (from < to) mapped += MarkdownSourceSpan(
                span.sourceStart + from - span.textStart,
                from - start,
                to - from
            )
        }
        return MarkdownSourceText(text.substring(start, end), mapped)
    }
}

internal data class LocatedMarkdownBlock(
    val block: MarkdownBlock,
    val sourceStart: Int,
    val sourceEnd: Int,
    val sourceText: MarkdownSourceText? = null,
    val listSources: List<LocatedMarkdownListItem> = emptyList(),
    /** 引用子块沿用整章的原文坐标，供故事预览按叶节点切片。 */
    val quoteChildren: List<LocatedMarkdownBlock> = emptyList(),
    val hasOpenFence: Boolean = false,
)

internal data class LocatedMarkdownListItem(
    val sourceStart: Int,
    val sourceEnd: Int,
    val sourceText: MarkdownSourceText,
)

/** Markdown 渲染器支持的行内语法模型，不携带颜色、字体等界面信息。 */
internal sealed class MarkdownInline {
    data class Text(val content: String) : MarkdownInline()

    data class Code(val content: String) : MarkdownInline()

    data class Strong(val content: List<MarkdownInline>) : MarkdownInline()

    data class Emphasis(val content: List<MarkdownInline>) : MarkdownInline()

    data class Strikethrough(val content: List<MarkdownInline>) : MarkdownInline()

    /** 仅为可打开的网页地址保留跳转目标，其余链接只展示标签。 */
    data class Link(val content: List<MarkdownInline>, val url: String?) : MarkdownInline()

    data class Image(
        val alt: String,
        val destination: String,
        val title: String? = null,
    ) : MarkdownInline() {
        /** 空描述也要为行内图片预留一个对象替代字符，后续文字的高亮坐标才与布局一致。 */
        val inlineText: String get() = alt.ifEmpty { "\uFFFC" }
    }
}

/** 遍历行内样式和链接中的实际图片，供表格容量检查与消息附件去重共用。 */
internal fun List<MarkdownInline>.forEachImage(action: (MarkdownInline.Image) -> Unit) {
    for (part in this) {
        when (part) {
            is MarkdownInline.Image -> action(part)
            is MarkdownInline.Strong -> part.content.forEachImage(action)
            is MarkdownInline.Emphasis -> part.content.forEachImage(action)
            is MarkdownInline.Strikethrough -> part.content.forEachImage(action)
            is MarkdownInline.Link -> part.content.forEachImage(action)
            is MarkdownInline.Text, is MarkdownInline.Code -> Unit
        }
    }
}

/** 行内列表项的标记与正文。 */
internal data class MarkdownListItem(
    val marker: String,
    val content: String,
    /** 每两个前导空格或等效制表符宽度表示一级嵌套。 */
    val indentLevel: Int = 0,
    /** GFM 任务项的勾选状态，普通列表项为 null；正文不含 `[ ]` / `[x]` 标记。 */
    val checked: Boolean? = null,
)

/** 源文本中出现的 Markdown 图片语法区间及解析结果（自动排除围栏代码块与行内代码）。 */
internal data class MarkdownImageSpan(
    /** 图片语法在源文本中的起始下标（含 `!`）。 */
    val start: Int,
    /** 图片语法在源文本中的结束下标（不含）。 */
    val endExclusive: Int,
    /** 解码转义后的图片替代文本。 */
    val alt: String,
    /** 提取出的图片目标地址。 */
    val destination: String,
    /** 可选的标题文案。 */
    val title: String? = null,
)

/**
 * 轻量 Markdown 解析器。
 *
 * - 只负责把文本转换为稳定的块级和行内模型；
 * - 不依赖 Compose，因此可以在非 UI 层复用和单元测试；
 * - 未识别或未闭合的语法保留为普通文本，兼容流式输出中间态。
 */
internal object MarkdownParser {
    private const val MAX_DETAILS_NESTING = 3
    private const val MAX_QUOTE_NESTING = 3

    /** 裸网址前允许紧邻的 ASCII 符号，覆盖强调、删除线、括号、引号与 `<br>` 闭合尖括号后的写法。 */
    private const val BARE_URL_OPENERS = "*_~(\"'>"

    /** 裸网址末尾不计入地址的句读与强调符号。 */
    private const val BARE_URL_TRAILING_PUNCTUATION = "?!.,:;*_~'\""

    /** 整行重复出现时视为分割线的中文与排版横线符号。 */
    private const val UNICODE_DIVIDER_CHARS = "—―─━═"

    private val mDetailsStart = Regex("""^<details(?=\s|>)[^>]*>""", RegexOption.IGNORE_CASE)
    private val mDetailsToken =
        Regex("""</?(?:details|summary)(?=\s|>)[^>]*>|\x60+""", RegexOption.IGNORE_CASE)
    private val mAttribute = Regex("""([^\s=<>]+)(?:\s*=\s*(?:"[^"]*"|'[^']*'|[^\s>]+))?""")
    private val mSummaryMarkup = Regex("""</?[a-zA-Z][\w-]*(?:\s[^>]*)?>""")
    private val mWebAutolink = Regex("""<https?://[^<>\s]+>""", RegexOption.IGNORE_CASE)
    private val mHtmlHorizontalRule = Regex("""^<hr\s*/?>$""", RegexOption.IGNORE_CASE)
    private val mEscapableMarkdownCharacters = setOf(
        '\\',
        '`',
        '*',
        '_',
        '{',
        '}',
        '[',
        ']',
        '(',
        ')',
        '#',
        '+',
        '-',
        '.',
        '!',
        '>',
        '|',
        '~',
        // 用于写出字面 `<br>`、裸网址和 Setext 下划线，与 Showdown 的转义集合保持一致。
        '<',
        '=',
        ':',
    )
    private val mHeadingRegex = Regex("""^(#{1,6})\s+(.+)$""")
    private val mSetextUnderline = Regex("""^ {0,3}(?:=+|-{2,})[ \t]*$""")
    private val mTaskMarker = Regex("""^\[([ xX])\][ \t]+(?=\S)""")
    private val mLineBreakTag = Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE)
    private val mUnorderedListRegex = Regex("""^\s*[-*+]\s+(.+)$""")
    private val mOrderedListRegex = Regex("""^\s*(\d+)[.)]\s+(.+)$""")
    private val mTableDelimiterCell = Regex("""^:?-+:?$""")

    /**
     * 顺序切分消息支持的块级 Markdown。
     *
     * @param source 待显示的 Markdown 原文。
     * @return 按原文顺序排列的块级节点。
     */
    fun parseBlocks(source: String): List<MarkdownBlock> =
        parseLocatedBlocks(source).map { it.block }

    /**
     * 扫描原文中的全部有效 Markdown 图片语法区间，用于在不改写普通排版的前提下原位替换或拆分图片。
     *
     * - 与 [parseBlocks] 共用相同的围栏代码块、行内代码、反斜杠转义及图片语法解析规则；
     * - 围栏代码块、行内代码和转义的 `\![` 均跳过，空行断开跨段未闭合反引号，避免误吞后续段落图片。
     *
     * @param source 待扫描的原始 Markdown 文本。
     * @return 按出现顺序排列的图片语法区间列表。
     */
    fun findImageSpans(source: String): List<MarkdownImageSpan> {
        if ("![" !in source) return emptyList()
        val lines = scanLines(source, offset = 0, checkCancelled = {})
        return buildList {
            scanImageLines(source = source, lines = lines, quoteDepth = 0, result = this)
        }
    }

    /** 对每层引用独立划分围栏，未闭合围栏只保护所在引用内的示例。 */
    private fun scanImageLines(
        source: String,
        lines: List<SourceLine>,
        quoteDepth: Int,
        result: MutableList<MarkdownImageSpan>,
    ) {
        var chunkStart = -1
        var chunkEnd = -1

        fun flushChunk() {
            if (chunkStart in 0 until chunkEnd) {
                scanImageSpansInChunk(
                    chunk = source.substring(chunkStart, chunkEnd),
                    chunkOffset = chunkStart,
                    target = result,
                )
            }
            chunkStart = -1
            chunkEnd = -1
        }

        // 先按围栏代码块与空行划出安全扫描段，再在各段内识别行内代码与图片语法。
        var index = 0
        while (index < lines.size) {
            val line = lines[index]
            val openingFence = parseOpeningCodeFence(line.text)
            when {
                openingFence != null -> {
                    flushChunk()
                    index += 1
                    while (index < lines.size && !isClosingCodeFence(
                            line = lines[index].text,
                            marker = openingFence.marker,
                            minimumFenceLength = openingFence.length,
                        )
                    ) {
                        index += 1
                    }
                    if (index < lines.size) index += 1
                }

                quoteDepth < MAX_QUOTE_NESTING && line.text.trimStart().startsWith(">") -> {
                    flushChunk()
                    // 剥离引用前缀判断语法，图片替换仍使用原文的绝对下标。
                    val quoted = readQuoteLines(lines, index) {}
                    scanImageLines(source, quoted, quoteDepth + 1, result)
                    index += quoted.size
                }

                line.text.isBlank() -> {
                    flushChunk()
                    index += 1
                }

                else -> {
                    if (chunkStart < 0) chunkStart = line.start
                    chunkEnd = line.end
                    index += 1
                }
            }
        }
        flushChunk()
    }

    /** 在单个非围栏文本块内从左到右扫描图片语法，跳过反斜杠转义与成对行内代码。 */
    private fun scanImageSpansInChunk(
        chunk: String,
        chunkOffset: Int,
        target: MutableList<MarkdownImageSpan>,
    ) {
        var index = 0
        while (index < chunk.length) {
            // 跳过被反斜杠转义的语法字符（如 `\![alt](url)`）。
            if (chunk[index] == '\\' && index + 1 < chunk.length
                && chunk[index + 1] in mEscapableMarkdownCharacters
            ) {
                index += 2
                continue
            }
            // 跳过成对闭合的行内代码；未闭合反引号组按普通文本越过整段反引号。
            if (chunk[index] == '`') {
                var end = index + 1
                while (chunk.getOrNull(end) == '`') end += 1
                val parsedCode = parseCodeSpan(
                    source = chunk,
                    startIndex = index,
                    runLength = end - index,
                )
                index = parsedCode?.nextIndex ?: end
                continue
            }
            // 命中图片语法时记录精确原文区间，未闭合或非图片格式按普通字符推进。
            if (chunk.startsWith("![", index)) {
                val parsedImage = parseImage(chunk, index)
                if (parsedImage != null) {
                    target += MarkdownImageSpan(
                        start = chunkOffset + index,
                        endExclusive = chunkOffset + parsedImage.nextIndex,
                        alt = parsedImage.imageAlt.orEmpty(),
                        destination = parsedImage.destination.orEmpty(),
                        title = parsedImage.imageTitle,
                    )
                    index = parsedImage.nextIndex
                    continue
                }
            }
            index += 1
        }
    }

    /**
     * 在原文上识别行边界，并记录包括 Markdown 标记的半开区间。
     *
     * @param source 待解析的全文或后缀。
     * @param sourceOffset 后缀在整章中的起点。
     * @param checkCancelled 长文解析期间的协作式取消检查。
     * @return 带原文范围的块级节点。
     */
    fun parseLocatedBlocks(
        source: String,
        sourceOffset: Int = 0,
        checkCancelled: () -> Unit = {},
    ): List<LocatedMarkdownBlock> =
        parseBlockLines(
            lines = scanLines(source, sourceOffset, checkCancelled),
            checkCancelled = checkCancelled,
            nestingDepth = 0,
            quoteDepth = 0,
        )

    /**
     * 按块级起点解析 Markdown，并保留每个块在完整原文中的位置。
     * - 围栏优先于普通段落，折叠块与引用块递归解析时继承取消检查并限制嵌套深度。
     *
     * @param lines 已定位的源行，闭合标签后还有正文时就地更新剩余行。
     * @param checkCancelled 长文本扫描期间的取消检查。
     * @param nestingDepth 当前折叠块的嵌套深度。
     * @param quoteDepth 当前引用块的嵌套深度。
     * @return 按原文顺序排列的文本块及其位置。
     */
    private fun parseBlockLines(
        lines: MutableList<SourceLine>,
        checkCancelled: () -> Unit,
        nestingDepth: Int,
        quoteDepth: Int,
    ): List<LocatedMarkdownBlock> {
        val blocks = mutableListOf<LocatedMarkdownBlock>()
        var index = 0
        while (index < lines.size) {
            checkCancelled()
            val line = lines[index].text
            if (line.isBlank()) {
                index++
                continue
            }
            // 围栏优先；普通段落只消费到下一个块级起点。
            val trimmed = line.trimStart()
            val openingFence = parseOpeningCodeFence(line)
            val details =
                if (nestingDepth < MAX_DETAILS_NESTING) mDetailsStart.find(trimmed) else null
            val parsed = when {
                openingFence != null -> parseCodeBlock(
                    lines = lines,
                    startIndex = index,
                    openingFence = openingFence,
                    checkCancelled = checkCancelled,
                )

                details != null -> parseDetails(
                    lines = lines,
                    start = index,
                    opening = details.value,
                    nestingDepth = nestingDepth,
                    quoteDepth = quoteDepth,
                    checkCancelled = checkCancelled,
                )

                line.isDivider() -> ParsedBlock(MarkdownBlock.Divider, index + 1)
                trimmed.startsWith(">") -> parseQuoteBlock(
                    lines = lines,
                    startIndex = index,
                    nestingDepth = nestingDepth,
                    quoteDepth = quoteDepth,
                    checkCancelled = checkCancelled,
                )

                line.isListLine() -> parseListBlock(lines, index, checkCancelled)
                isTableStart(lines, index) -> parseTable(lines, index, nestingDepth, checkCancelled)
                else -> parseStandaloneImage(lines[index], index)
                    ?: parseHeading(lines[index], index)
                    ?: parseSetextHeading(lines, index, nestingDepth)
                    ?: parseParagraph(
                        lines = lines,
                        startIndex = index,
                        checkCancelled = checkCancelled,
                        nestingDepth = nestingDepth,
                    )
            }
            blocks += LocatedMarkdownBlock(
                block = parsed.block,
                sourceStart = lines[index].blockStart,
                sourceEnd = parsed.endOffset ?: lines[parsed.nextIndex - 1].end,
                sourceText = parsed.sourceText,
                listSources = parsed.listSources,
                quoteChildren = parsed.quoteChildren,
                hasOpenFence = parsed.hasOpenFence,
            )
            index = parsed.nextIndex
            // 闭标签后的同一行可能还有正文或另一个折叠块，继续按原文偏移解析。
            parsed.endOffset?.let { end ->
                val last = lines[index - 1]
                val rest = last.text.substring(end - last.start)
                if (rest.isNotBlank()) {
                    index--
                    lines[index] = SourceLine(rest, end, last.end)
                }
            }
        }
        return blocks
    }

    private fun scanLines(
        source: String,
        offset: Int,
        checkCancelled: () -> Unit
    ): MutableList<SourceLine> {
        val lines = mutableListOf<SourceLine>()
        var start = 0
        var cursor = 0
        // 先从原文记录行区间，再由块解析器决定如何展示分隔符。
        while (cursor < source.length) {
            if (cursor % 2048 == 0) checkCancelled()
            val current = source[cursor]
            if (current != '\r' && current != '\n') {
                cursor++
                continue
            }
            lines += SourceLine(source.substring(start, cursor), offset + start, offset + cursor)
            cursor++
            if (current == '\r' && source.getOrNull(cursor) == '\n') cursor++
            start = cursor
        }
        lines += SourceLine(source.substring(start), offset + start, offset + cursor)
        return lines
    }

    private fun parseHeading(line: SourceLine, index: Int): ParsedBlock? {
        val text = line.text.trim()
        val match = mHeadingRegex.matchEntire(text) ?: return null
        val group = requireNotNull(match.groups[2])
        val groupTrimmed = group.value.trimStart()
        val start =
            line.text.indexOfFirst { !it.isWhitespace() } + group.range.first + group.value.length - groupTrimmed.length
        val contentEnd = trimClosingHeadingHashes(groupTrimmed.trimEnd()).length
        val source = line.content(start, start + contentEnd)
        return ParsedBlock(
            MarkdownBlock.Heading(match.groupValues[1].length, source.text),
            index + 1,
            source,
        )
    }

    /** 仅剥离前置空白的尾部 `#` 序列，避免把 `## C#` 之类标题误截断。 */
    private fun trimClosingHeadingHashes(text: String): String {
        val withoutHashes = text.trimEnd('#')
        if (withoutHashes.length == text.length) return text
        if (withoutHashes.isEmpty()) return ""
        return if (withoutHashes.last().isWhitespace()) withoutHashes.trimEnd() else text
    }

    /**
     * 解析 `标题\n===` 与 `标题\n---` 形式的 Setext 标题。
     *
     * @param lines 当前片段的全部源行。
     * @param index 标题文字所在行。
     * @param nestingDepth 当前折叠块的嵌套深度。
     * @return 标题块，下一行不是合法下划线时返回 null。
     */
    private fun parseSetextHeading(
        lines: List<SourceLine>,
        index: Int,
        nestingDepth: Int,
    ): ParsedBlock? {
        if (!isSetextHeadingStart(lines, index, nestingDepth)) return null
        val line = lines[index]
        val start = line.text.indexOfFirst { !it.isWhitespace() }
        val source = line.content(start, line.text.trimEnd().length)
        val level = if (lines[index + 1].text.trimStart().startsWith('=')) 1 else 2
        return ParsedBlock(MarkdownBlock.Heading(level, source.text), index + 2, source)
    }

    /**
     * 判断当前行是否为 Setext 标题的文字行。
     * - 与 SillyTavern 使用的 Showdown 一致，只提升下划线上方紧邻的一行，更早的行仍属于段落。
     * - `-` 下划线至少两个字符，避免流式输出列表标记 `- ` 时上一行短暂闪成标题。
     */
    private fun isSetextHeadingStart(
        lines: List<SourceLine>,
        index: Int,
        nestingDepth: Int,
    ): Boolean {
        val underline = lines.getOrNull(index + 1)?.text ?: return false
        if (!mSetextUnderline.matches(underline)) return false
        val text = lines[index].text
        if (text.isBlank() || text.startsMarkdownBlock()) return false
        return nestingDepth >= MAX_DETAILS_NESTING || !mDetailsStart.containsMatchIn(text.trimStart())
    }

    /**
     * 从左到右解析受支持的行内 Markdown，并保留可嵌套的样式结构。
     *
     * @param source 待解析的行内文本。
     * @return 带嵌套样式的行内节点。
     */
    fun parseInline(source: String): List<MarkdownInline> = parseInline(source, 0, null)

    /**
     * 解析行内文本的同时，把原文范围投影到可见字符，跳过格式标记和转义前缀。
     *
     * @param source 待解析的 Markdown 源文本。
     * @param ranges 相对于源文本的高亮范围。
     * @return 解析后的行内节点及换算到展示文本的高亮范围。
     */
    fun parseInlineWithHighlight(
        source: String,
        ranges: List<IntRange>,
    ): Pair<List<MarkdownInline>, List<IntRange>> {
        // 高亮区间与普通文本分段解析，避免同一段内容被重复消费。
        if (ranges.isEmpty()) return parseInline(source) to emptyList()
        var displayedLength = 0
        val visibleRanges = mutableListOf<IntRange>()
        val parts = parseInline(source, 0, onVisibleText = { start, end ->
            for (range in ranges) {
                val from = maxOf(start, range.first)
                val to = minOf(end, range.last + 1)
                if (from < to) visibleRanges += (displayedLength + from - start) until (displayedLength + to - start)
            }
            displayedLength += end - start
        })
        return parts to visibleRanges
    }

    /**
     * 在生成行内树时报告各个可见片段对应的原文范围。
     *
     * @param source 保留原文偏移的输入片段。
     * @param onVisibleText 接收可见文本与原文位置的回调。
     * @return 解析后的行内节点。
     */
    fun parseInlineWithSource(
        source: String,
        onVisibleText: (start: Int, end: Int) -> Unit,
    ): List<MarkdownInline> = parseInline(source, 0, onVisibleText)

    /**
     * 行内解析的递归入口。
     *
     * @param source 待解析的行内文本。
     * @param offset 文本在顶层输入中的起点，用于回报可见片段的原文位置。
     * @param onVisibleText 接收可见片段原文范围的回调。
     * @param allowBareUrls 链接标签内为 false，避免裸网址在链接里再套一层链接。
     * @return 解析后的行内节点。
     */
    private fun parseInline(
        source: String,
        offset: Int,
        onVisibleText: ((Int, Int) -> Unit)?,
        allowBareUrls: Boolean = true,
    ): List<MarkdownInline> {
        val parts = mutableListOf<MarkdownInline>()
        var index = 0
        var plainStart = 0

        fun flushPlain(end: Int) {
            if (plainStart >= end) return
            parts += MarkdownInline.Text(source.substring(plainStart, end))
            onVisibleText?.invoke(offset + plainStart, offset + end)
        }

        while (index < source.length) {
            // 行尾反斜杠表示硬换行，只隐藏反斜杠，换行符随后续普通文本输出。
            if (source[index] == '\\' && source.getOrNull(index + 1) == '\n') {
                flushPlain(index)
                index += 1
                plainStart = index
                continue
            }
            // 转义标记保留目标字符，不展示前导反斜杠。
            if (source[index] == '\\' && index + 1 < source.length
                && source[index + 1] in mEscapableMarkdownCharacters
            ) {
                flushPlain(index)
                parts += MarkdownInline.Text(source.substring(index + 1, index + 2))
                onVisibleText?.invoke(offset + index + 1, offset + index + 2)
                index += 2
                plainStart = index
                continue
            }

            // 单词内部的下划线按原文展示，例如 file_name 和 user_id。
            if ((source.startsWith("**", index) || source.startsWith("__", index))
                && !canOpenDelimiter(source, index, source.substring(index, index + 2))
            ) {
                index += 2
                continue
            }
            val isLiteralSingleDelimiter = (source[index] == '*'
                || source[index] == '_')
                && !source.startsWith("**", index)
                && !source.startsWith("__", index)
                && !canOpenDelimiter(source, index, source[index].toString())
            if (isLiteralSingleDelimiter) {
                index += 1
                continue
            }

            // 反引号序列按整段匹配或整段按字面跳过，避免拆开未闭合的反引号组。
            if (source[index] == '`') {
                var runEnd = index + 1
                while (source.getOrNull(runEnd) == '`') runEnd += 1
                val parsedCode = parseCodeSpan(source, index, runEnd - index)
                if (parsedCode != null) {
                    flushPlain(index)
                    parts += renderInline(source, offset, parsedCode, onVisibleText, allowBareUrls)
                    index = parsedCode.nextIndex
                    plainStart = index
                } else {
                    index = runEnd
                }
                continue
            }

            // 未闭合定界符保留为普通文本，兼容流式输出的中间状态。
            val parsed = when {
                source.startsWith("***", index) -> parseDelimited(
                    source,
                    index,
                    "***",
                    InlineStyle.StrongEmphasis
                )

                source.startsWith("___", index) -> parseDelimited(
                    source,
                    index,
                    "___",
                    InlineStyle.StrongEmphasis
                )

                source.startsWith("**", index) -> parseDelimited(
                    source,
                    index,
                    "**",
                    InlineStyle.Strong
                )

                source.startsWith("__", index) -> parseDelimited(
                    source,
                    index,
                    "__",
                    InlineStyle.Strong
                )

                source.startsWith("~~", index) -> parseDelimited(
                    source,
                    index,
                    "~~",
                    InlineStyle.Strikethrough
                )

                source[index] == '*' -> parseDelimited(source, index, "*", InlineStyle.Emphasis)
                source[index] == '_' -> parseDelimited(source, index, "_", InlineStyle.Emphasis)
                source.startsWith("![", index) -> parseImage(source, index)
                source[index] == '[' -> parseLink(source, index)
                source[index] == '<' -> parseWebAutolink(source, index)
                    ?: parseLineBreakTag(source, index)

                allowBareUrls && source[index].isBareUrlStart() -> parseBareUrl(source, index)
                else -> null
            }
            if (parsed == null) {
                index += 1
                continue
            }
            flushPlain(index)
            parts += renderInline(source, offset, parsed, onVisibleText, allowBareUrls)
            index = parsed.nextIndex
            plainStart = index
        }
        flushPlain(source.length)
        return parts
    }

    private fun renderInline(
        source: String,
        offset: Int,
        parsed: ParsedInline,
        onVisibleText: ((Int, Int) -> Unit)?,
        allowBareUrls: Boolean,
    ): MarkdownInline {
        if (parsed.style == InlineStyle.Image) {
            return MarkdownInline.Image(
                alt = parsed.imageAlt.orEmpty(),
                destination = parsed.destination.orEmpty(),
                title = parsed.imageTitle,
            )
        }
        // `<br>` 只占一个可见换行符，映射到标签首字符，保持可见长度与原文回调一致。
        if (parsed.style == InlineStyle.LineBreak) {
            onVisibleText?.invoke(offset + parsed.start, offset + parsed.start + 1)
            return MarkdownInline.Text("\n")
        }
        // 行内代码按字面显示，选区映射只记录标记内部的原文。
        val text = source.substring(parsed.start, parsed.end)
        // 尖括号内的地址按字面展示，路径中的下划线等符号不参与样式解析。
        if (parsed.style == InlineStyle.Autolink) {
            onVisibleText?.invoke(offset + parsed.start, offset + parsed.end)
            return MarkdownInline.Link(listOf(MarkdownInline.Text(text)), parsed.destination)
        }
        if (parsed.style == InlineStyle.Code) {
            onVisibleText?.invoke(offset + parsed.start, offset + parsed.end)
            return MarkdownInline.Code(text)
        }
        // 递归解析嵌套样式时累加偏移，确保可见文字仍能定位到完整原文。
        val children = parseInline(
            source = text,
            offset = offset + parsed.start,
            onVisibleText = onVisibleText,
            allowBareUrls = allowBareUrls && parsed.style != InlineStyle.Link,
        )
        return when (parsed.style) {
            InlineStyle.StrongEmphasis -> MarkdownInline.Strong(
                listOf(
                    MarkdownInline.Emphasis(
                        children
                    )
                )
            )

            InlineStyle.Strong -> MarkdownInline.Strong(children)
            InlineStyle.Emphasis -> MarkdownInline.Emphasis(children)
            InlineStyle.Strikethrough -> MarkdownInline.Strikethrough(children)
            InlineStyle.Link -> MarkdownInline.Link(children, parsed.destination)
            InlineStyle.Autolink -> error("Autolinks have no nested inline syntax")
            InlineStyle.Code -> error("Code spans have no nested inline syntax")
            InlineStyle.Image -> error("Image spans have no nested inline syntax")
            InlineStyle.LineBreak -> error("Line breaks have no nested inline syntax")
        }
    }

    /** 只解释折叠结构和独立的 open 属性；其余属性不进入渲染器。 */
    private fun parseDetails(
        lines: List<SourceLine>,
        start: Int,
        opening: String,
        nestingDepth: Int,
        quoteDepth: Int,
        checkCancelled: () -> Unit,
    ): ParsedBlock {
        val body = StringBuilder()
        var level = 1
        var openFence: CodeFenceOpen? = null
        var endOffset: Int? = null
        var index = start
        val title = SummaryBounds()
        // 逐行跳过代码围栏，配对计数不依赖递归深度，超深标记仍保留在正文中。
        while (index < lines.size && level > 0) {
            checkCancelled()
            val line = lines[index++]
            val text =
                if (index == start + 1) line.text.trimStart().drop(opening.length) else line.text
            if (index > start + 1) body.append('\n')
            val currentFence = openFence
            if (currentFence != null) {
                if (isClosingCodeFence(text, currentFence.marker, currentFence.length)) {
                    openFence = null
                }
                body.append(text)
                continue
            }
            val startedFence = parseOpeningCodeFence(text)
            if (startedFence != null) {
                openFence = startedFence
                body.append(text)
                continue
            }

            // 只提取当前层标题，不能把子块或行内代码中的标签当作外层结构。
            var skipUntil = 0
            for (match in mDetailsToken.findAll(text)) {
                val pos = match.range.first
                if (pos < skipUntil) continue
                val tag = match.value
                when {
                    tag.startsWith('`') -> {
                        val closed = parseCodeSpan(text, pos, tag.length)
                        if (closed != null) skipUntil = closed.nextIndex
                    }

                    tag.startsWith("<details", true) -> level++
                    tag.startsWith("</details", true) -> level--
                    level == 1 -> title.record(tag, body.length + pos)
                }
                if (level == 0) {
                    body.append(text, 0, pos)
                    endOffset = line.end - text.length + match.range.last + 1
                    break
                }
            }
            if (level > 0) body.append(text)
        }
        // 开放块仍可预览，下一次故事增量到达时必须重解析。
        val (summary, content) = title.extract(body.toString())
        val children = parseBlockLines(
            lines = scanLines(content, offset = 0, checkCancelled = checkCancelled),
            checkCancelled = checkCancelled,
            nestingDepth = nestingDepth + 1,
            quoteDepth = quoteDepth,
        ).map { it.block }
        val open =
            mAttribute.findAll(opening).any { it.groupValues[1].equals("open", ignoreCase = true) }
        return ParsedBlock(
            block = MarkdownBlock.Details(summary, content, open, children),
            nextIndex = index,
            hasOpenFence = level > 0,
            endOffset = endOffset,
        )
    }

    /** 记录首个本层标题的边界，未闭合标题只消费当前行。 */
    private class SummaryBounds {
        private var mStart = -1
        private var mText = -1
        private var mClose = -1
        private var mEnd = -1

        /** 只记录首个配对区间，忽略其它层的标题。 */
        fun record(tag: String, offset: Int) {
            if (mStart < 0 && tag.startsWith("<summary", true)) {
                mStart = offset
                mText = offset + tag.length
            } else if (mStart >= 0 && mEnd < 0 && tag.startsWith("</summary", true)) {
                mClose = offset
                mEnd = offset + tag.length
            }
        }

        /** 流式阶段以首行临时补齐标题，避免吞掉后文。 */
        fun extract(body: String): Pair<String, String> {
            if (mStart < 0) return "" to body.trim()
            val close = if (mClose >= 0) mClose else body.indexOf('\n', mText).takeIf { it >= 0 }
                ?: body.length
            val summary = mSummaryMarkup.replace(body.substring(mText, close), "").trim()
            return summary to body.removeRange(mStart, if (mEnd >= 0) mEnd else close).trim()
        }
    }

    /**
     * 解析围栏代码块，支持反引号与波浪线围栏，结束围栏需使用相同字符且长度不短于起始围栏。
     *
     * @param lines 当前片段的全部源行。
     * @param startIndex 起始围栏所在行。
     * @param openingFence 已解析的起始围栏元数据。
     * @param checkCancelled 长文本扫描期间的取消检查。
     * @return 代码块及其原文位置映射。
     */
    private fun parseCodeBlock(
        lines: List<SourceLine>,
        startIndex: Int,
        openingFence: CodeFenceOpen,
        checkCancelled: () -> Unit,
    ): ParsedBlock {
        val text = SourceTextBuilder()
        var index = startIndex + 1
        // 结束围栏字符需与起始一致、长度不得更短，且不能附带语言等信息。
        while (index < lines.size && !isClosingCodeFence(
                line = lines[index].text,
                marker = openingFence.marker,
                minimumFenceLength = openingFence.length,
            )
        ) {
            checkCancelled()
            text.appendLine(lines[index])
            index++
        }
        val closed = index < lines.size
        val source = text.build()
        return ParsedBlock(
            block = MarkdownBlock.Code(openingFence.language, source.text),
            nextIndex = if (closed) index + 1 else index,
            sourceText = source,
            hasOpenFence = !closed,
        )
    }

    /**
     * 解析围栏起始行，反引号围栏的信息串不得再包含反引号，防止单行行内代码误成未闭合代码块。
     *
     * @param line 待检查的原始行。
     * @return 围栏元数据，非围栏行返回 null。
     */
    private fun parseOpeningCodeFence(line: String): CodeFenceOpen? {
        // 导入的中文正文可能使用全角空格缩进，起止围栏均沿用旧版起始行的宽空白规则。
        val trimmed = line.trimStart()
        val marker = trimmed.firstOrNull() ?: return null
        if (marker != '`' && marker != '~') return null
        val length = trimmed.takeWhile { it == marker }.length
        if (length < 3) return null
        val info = trimmed.drop(length)
        if (marker == '`' && '`' in info) return null
        return CodeFenceOpen(
            marker = marker,
            length = length,
            language = info.trim().takeIf { it.isNotBlank() },
        )
    }

    private fun isClosingCodeFence(
        line: String,
        marker: Char,
        minimumFenceLength: Int,
    ): Boolean {
        val trimmed = line.trimStart()
        val closingLength = trimmed.takeWhile { it == marker }.length
        return closingLength >= minimumFenceLength && trimmed.drop(closingLength).isBlank()
    }

    /**
     * 读取连续的引用行，显示解析与图片扫描共用引用边界。
     *
     * @param lines 当前层源行。
     * @param startIndex 首个引用行下标。
     * @param checkCancelled 每次读行前检查长文解析是否取消。
     * @return 剥去一层引用前缀并保留原文坐标的行。
     */
    private fun readQuoteLines(
        lines: List<SourceLine>,
        startIndex: Int,
        checkCancelled: () -> Unit,
    ): MutableList<SourceLine> {
        val quoted = mutableListOf<SourceLine>()
        for (index in startIndex until lines.size) {
            checkCancelled()
            val line = lines[index]
            val marker = line.text.indexOfFirst { !it.isWhitespace() }
            if (marker < 0 || line.text[marker] != '>') break
            // 只移除标记和一个可选空格，其余缩进交给下一层列表或代码块。
            val prefix = if (line.text.getOrNull(marker + 1) == ' ') marker + 2 else marker + 1
            quoted += line.copy(text = line.text.substring(prefix), start = line.start + prefix)
        }
        return quoted
    }

    /**
     * 解析引用块，在深度上限内递归识别内部嵌套引用、列表、标题、代码块与表格。
     * - 每行仅剥离 `>` 与至多一个紧邻空格，保留内部嵌套列表与代码缩进；
     * - 仅含单段普通文本时保留为轻量平面引用，兼容长段分片与高亮定位。
     *
     * @param lines 当前片段的全部源行。
     * @param startIndex 引用起始行下标。
     * @param nestingDepth 当前折叠块的嵌套深度。
     * @param quoteDepth 当前引用块的嵌套深度。
     * @param checkCancelled 长文本扫描期间的取消检查。
     * @return 引用块及其边界信息。
     */
    private fun parseQuoteBlock(
        lines: List<SourceLine>,
        startIndex: Int,
        nestingDepth: Int,
        quoteDepth: Int,
        checkCancelled: () -> Unit,
    ): ParsedBlock {
        // 子块直接消费带偏移的引用行，避免拼接后重新扫描丢失引用前缀及 CRLF 的宽度。
        val quoted = readQuoteLines(lines, startIndex, checkCancelled)
        val nextIndex = startIndex + quoted.size
        val text = SourceTextBuilder()
        for (line in quoted) {
            checkCancelled()
            text.appendLine(line)
        }
        val trimmedSource = text.build(trim = true)
        // 深度上限内探测内部块级结构，仅存在嵌套块或多段时升级为结构化引用。
        if (quoteDepth < MAX_QUOTE_NESTING && trimmedSource.text.isNotEmpty()) {
            val locatedChildren = parseBlockLines(
                lines = quoted,
                checkCancelled = checkCancelled,
                nestingDepth = nestingDepth,
                quoteDepth = quoteDepth + 1,
            )
            val children = locatedChildren.map { it.block }
            val hasStructuredChildren = children.size > 1
                || (children.size == 1 && children.single() !is MarkdownBlock.Paragraph)
            if (hasStructuredChildren) {
                return ParsedBlock(
                    block = MarkdownBlock.Quote(trimmedSource.text, children),
                    nextIndex = nextIndex,
                    quoteChildren = locatedChildren,
                    hasOpenFence = locatedChildren.any { it.hasOpenFence },
                )
            }
        }
        return ParsedBlock(MarkdownBlock.Quote(trimmedSource.text), nextIndex, trimmedSource)
    }

    private fun parseListBlock(
        lines: List<SourceLine>,
        startIndex: Int,
        checkCancelled: () -> Unit,
    ): ParsedBlock {
        val items = mutableListOf<MarkdownListItem>()
        val sources = mutableListOf<LocatedMarkdownListItem>()
        var index = startIndex
        // 每个列表项保留自己的源区间，故事预览可以复用单项渲染器。
        while (index < lines.size) {
            checkCancelled()
            val line = lines[index]
            val ordered = mOrderedListRegex.matchEntire(line.text)
            val group = ordered?.groups?.get(2)
                ?: mUnorderedListRegex.matchEntire(line.text)?.groups?.get(1)
                ?: break
            val indent =
                line.text.takeWhile { it == ' ' || it == '\t' }.sumOf { if (it == '\t') 4L else 1L }
            val marker = if (ordered == null) "-" else "${ordered.groupValues[1]}."
            // 任务标记不进入正文，原文映射同步跳过，故事预览和高亮仍对齐可见文字。
            val task = mTaskMarker.find(group.value)
            val contentStart = group.range.first + (task?.value?.length ?: 0)
            val content = line.content(contentStart, group.range.last + 1)
            items += MarkdownListItem(
                marker = marker,
                content = content.text,
                indentLevel = (indent / 2).toInt(),
                checked = task?.let { it.groupValues[1] != " " },
            )
            sources += LocatedMarkdownListItem(line.blockStart, line.end, content)
            index++
        }
        return ParsedBlock(MarkdownBlock.ListBlock(items), index, listSources = sources)
    }

    private fun parseParagraph(
        lines: List<SourceLine>,
        startIndex: Int,
        checkCancelled: () -> Unit,
        nestingDepth: Int,
    ): ParsedBlock {
        // 段落在下一个块级标记前结束，长文本扫描期间保留取消检查。
        val text = SourceTextBuilder()
        var index = startIndex
        while (index < lines.size) {
            checkCancelled()
            val line = lines[index]
            if (line.text.isBlank() || line.text.startsMarkdownBlock()) break
            if (nestingDepth < MAX_DETAILS_NESTING && mDetailsStart.containsMatchIn(line.text.trimStart())) break
            // 与 GFM 一致，表头行可直接打断上方段落，兼容模型常见的“说明文字 + 换行 + 表格”写法。
            if (index > startIndex && isTableStart(lines, index)) break
            // Setext 标题只取下划线上方的一行，前面的行先作为段落结束。
            if (index > startIndex && isSetextHeadingStart(lines, index, nestingDepth)) break
            text.appendLine(line, end = line.text.trimEnd().length)
            index++
        }
        val source = text.build(trim = true)
        return ParsedBlock(MarkdownBlock.Paragraph(source.text), index, source)
    }

    /** 表头行与紧随其后的分隔行列数一致时才构成表格，流式输出中分隔行未写完前保持段落。 */
    private fun isTableStart(lines: List<SourceLine>, index: Int): Boolean {
        // 先用分隔行快速排除绝大多数正文行，再确认表头不是标题等其他块级语法。
        val alignments =
            lines.getOrNull(index + 1)?.text?.let(::parseTableAlignments) ?: return false
        val headerLine = lines[index].text
        if (headerLine.startsMarkdownBlock()) return false
        val header = splitTableRow(headerLine) ?: return false
        return header.isNotEmpty() && header.size == alignments.size
    }

    /**
     * 从表头行开始解析表格，数据行在空行、其他块级起点或不含竖线的行前结束。
     * - 不含竖线的行在 GFM 中仍会并入表格，这里交给后续段落，避免模型紧跟表格的正文被吞进单元格。
     */
    private fun parseTable(
        lines: List<SourceLine>,
        startIndex: Int,
        nestingDepth: Int,
        checkCancelled: () -> Unit,
    ): ParsedBlock {
        val header = requireNotNull(splitTableRow(lines[startIndex].text))
        val alignments = requireNotNull(parseTableAlignments(lines[startIndex + 1].text))
        val rows = mutableListOf<List<String>>()
        var index = startIndex + 2
        while (index < lines.size) {
            checkCancelled()
            val text = lines[index].text
            if (text.isBlank() || text.startsMarkdownBlock()) break
            if (nestingDepth < MAX_DETAILS_NESTING && mDetailsStart.containsMatchIn(text.trimStart())) break
            // 短行保留原长，避免少量输入因宽表头被放大为行数与列数的乘积。
            rows += splitTableRow(line = text, maxColumns = header.size) ?: break
            index++
        }
        return ParsedBlock(MarkdownBlock.Table(header, alignments, rows), index)
    }

    /**
     * 按未转义的竖线拆分表格行，忽略首尾竖线并去除单元格两侧空白。
     * - `\|` 在表格层面还原为字面竖线，因此行内代码中的竖线同样需要转义。
     *
     * @param line 待拆分的原始行。
     * @param maxColumns 数据行最多保留表头规定的列数，表头与分隔行需完整计数。
     * @return 单元格文本；行内不含未转义竖线时返回 null。
     */
    private fun splitTableRow(line: String, maxColumns: Int = Int.MAX_VALUE): List<String>? {
        if ('|' !in line) return null
        val trimmed = line.trim()
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        // 最左侧的竖线仅表示行边界，连续的第二个竖线才产生空首列。
        val leadingPipe = trimmed.startsWith('|')
        var index = if (leadingPipe) 1 else 0
        while (index < trimmed.length) {
            val character = trimmed[index]
            // 转义竖线属于当前单元格，出现在行末时也要保留。
            if (character == '\\' && trimmed.getOrNull(index + 1) == '|') {
                cell.append('|')
                index += 2
                continue
            }
            if (character == '|') {
                cells += cell.toString().trim()
                if (cells.size == maxColumns) return cells
                cell.clear()
            } else {
                cell.append(character)
            }
            index++
        }
        // 末尾边界不再生成额外空列，只有转义竖线的普通正文不属于表格。
        if (!leadingPipe && cells.isEmpty()) return null
        if (cell.isNotEmpty()) cells += cell.toString().trim()
        return cells
    }

    /** 解析形如 `| :--- | :---: | ---: |` 的分隔行，任一单元格不合法时返回 null。 */
    private fun parseTableAlignments(line: String): List<MarkdownTableAlignment>? {
        if ('-' !in line) return null
        val cells = splitTableRow(line) ?: return null
        if (cells.isEmpty()) return null
        return cells.map { cell ->
            if (!mTableDelimiterCell.matches(cell)) return null
            val start = cell.startsWith(':')
            val end = cell.endsWith(':')
            when {
                start && end -> MarkdownTableAlignment.Center
                end -> MarkdownTableAlignment.End
                else -> MarkdownTableAlignment.Start
            }
        }
    }

    /**
     * 解析 CommonMark 行内代码片段，要求闭合反引号数量严格相等且不将反斜杠视为转义符。
     *
     * @param source 待解析的行内文本。
     * @param startIndex 开反引号序列的起点。
     * @param runLength 开反引号序列的长度。
     * @return 行内代码节点，未找到等长闭合反引号时返回 null。
     */
    private fun parseCodeSpan(source: String, startIndex: Int, runLength: Int): ParsedInline? {
        val contentStart = startIndex + runLength
        var cursor = contentStart
        // 行内代码按字面扫描，仅匹配长度完全一致的闭合反引号组。
        while (cursor <= source.length - runLength) {
            if (source[cursor] != '`') {
                cursor += 1
                continue
            }
            var runEnd = cursor + 1
            while (runEnd < source.length && source[runEnd] == '`') runEnd += 1
            if (runEnd - cursor == runLength) {
                // 首尾各有一空格且不全为空格时剥离外侧单空格，兼容 `` ` `` 写法并保持原文坐标精确。
                val trimPadding = cursor - contentStart >= 2
                    && source[contentStart] == ' '
                    && source[cursor - 1] == ' '
                    && (contentStart until cursor).any { source[it] != ' ' }
                return ParsedInline(
                    start = if (trimPadding) contentStart + 1 else contentStart,
                    end = if (trimPadding) cursor - 1 else cursor,
                    nextIndex = runEnd,
                    style = InlineStyle.Code,
                )
            }
            cursor = runEnd
        }
        return null
    }

    private fun parseDelimited(
        source: String,
        startIndex: Int,
        delimiter: String,
        style: InlineStyle,
    ): ParsedInline? {
        val contentStart = startIndex + delimiter.length
        // 跳过转义符，未闭合的标记继续保留原文。
        var end = contentStart
        while (end <= source.length - delimiter.length) {
            if (source[end] == '\\') {
                end += 2
                continue
            }
            if (source.startsWith(delimiter, end) && canCloseDelimiter(source, end, delimiter)) {
                return ParsedInline(
                    start = contentStart,
                    end = end,
                    nextIndex = end + delimiter.length,
                    style = style,
                )
            }
            end += 1
        }
        return null
    }

    private fun canOpenDelimiter(source: String, index: Int, delimiter: String): Boolean {
        val next = source.getOrNull(index + delimiter.length) ?: return false
        if (next.isWhitespace()) return false
        if (delimiter.contains('_')) {
            val previous = source.getOrNull(index - 1)
            if (previous?.isLetterOrDigit() == true && next.isLetterOrDigit()) return false
        }
        return true
    }

    private fun canCloseDelimiter(source: String, index: Int, delimiter: String): Boolean {
        val previous = source.getOrNull(index - 1) ?: return false
        if (previous.isWhitespace()) return false
        if (delimiter.contains('_')) {
            val next = source.getOrNull(index + delimiter.length)
            if (previous.isLetterOrDigit() && next?.isLetterOrDigit() == true) return false
        }
        return true
    }

    /** 识别独占整行的完整图片语法，提升为独立块级图片以获得完整自适应布局。 */
    private fun parseStandaloneImage(line: SourceLine, index: Int): ParsedBlock? {
        val trimmed = line.text.trim()
        if (!trimmed.startsWith("![")) return null
        val parsed = parseImage(trimmed, startIndex = 0) ?: return null
        if (parsed.nextIndex != trimmed.length) return null
        return ParsedBlock(
            block = MarkdownBlock.Image(
                alt = parsed.imageAlt.orEmpty(),
                destination = parsed.destination.orEmpty(),
                title = parsed.imageTitle,
            ),
            nextIndex = index + 1,
        )
    }

    /** 解析标准 Markdown 图片语法 `![alt](destination "optional title")`，流式未闭合时返回 null。 */
    private fun parseImage(source: String, startIndex: Int): ParsedInline? {
        // 只有标题和目标地址都闭合时才消费原文，残缺标记按普通文本保留。
        if (!source.startsWith("![", startIndex)) return null
        val (labelEnd, urlEnd) = findBracketAndParenBounds(
            source,
            openBracketIndex = startIndex + 1
        )
            ?: return null
        val rawDestinationAndTitle = source.substring(labelEnd + 2, urlEnd)
        val (destination, title) = parseDestinationAndTitle(rawDestinationAndTitle) ?: return null
        val rawAlt = source.substring(startIndex + 2, labelEnd)
        return ParsedInline(
            start = startIndex + 2,
            end = labelEnd,
            nextIndex = urlEnd + 1,
            style = InlineStyle.Image,
            imageAlt = unescapeMarkdownText(rawAlt),
            destination = destination,
            imageTitle = title,
        )
    }

    /** 平衡标签与 URL 内的括号，允许地址包含合法的括号片段。 */
    private fun parseLink(source: String, startIndex: Int): ParsedInline? {
        val (labelEnd, urlEnd) = findBracketAndParenBounds(source, openBracketIndex = startIndex)
            ?: return null
        val rawDestinationAndTitle = source.substring(labelEnd + 2, urlEnd)
        val (destination, _) = parseDestinationAndTitle(rawDestinationAndTitle) ?: return null
        return ParsedInline(
            start = startIndex + 1,
            end = labelEnd,
            nextIndex = urlEnd + 1,
            style = InlineStyle.Link,
            destination = destination.toHttpUrlOrNull()?.toString(),
        )
    }

    /** 仅识别完整的 HTTP(S) 自动链接，流式输出尚未闭合时保留原文。 */
    private fun parseWebAutolink(source: String, startIndex: Int): ParsedInline? {
        val match = mWebAutolink.matchAt(source, startIndex) ?: return null
        val end = match.range.last
        val url = source.substring(startIndex + 1, end).toHttpUrlOrNull() ?: return null
        return ParsedInline(
            start = startIndex + 1,
            end = end,
            nextIndex = end + 1,
            style = InlineStyle.Autolink,
            destination = url.toString(),
        )
    }

    /** 识别 `<br>`、`<br/>` 与 `<br />` 换行标签，模型常在表格单元格中用它表示换行。 */
    private fun parseLineBreakTag(source: String, startIndex: Int): ParsedInline? {
        val match = mLineBreakTag.matchAt(source, startIndex) ?: return null
        val end = match.range.last + 1
        return ParsedInline(
            start = startIndex,
            end = end,
            nextIndex = end,
            style = InlineStyle.LineBreak,
        )
    }

    /** 只在可能开始 `http(s)://` 或 `www.` 的字符上尝试裸网址识别，减少逐字扫描开销。 */
    private fun Char.isBareUrlStart(): Boolean =
        this == 'h' || this == 'H' || this == 'w' || this == 'W'

    /**
     * 识别 GFM 扩展自动链接，正文里直接写出的 `http(s)://` 与 `www.` 地址同样可点击。
     * - 前一个字符为 ASCII 字母、数字或其他地址符号时不识别，避免截取单词或路径的中间片段；中文紧贴地址时仍可识别。
     * - 遇到空白、`<`、反斜杠、非 ASCII 字符或完整的相邻链接时停止。
     * - 去除末尾句读符号与多出的右括号，与 GFM 的尾部处理一致。
     *
     * @param source 待解析的行内文本。
     * @param startIndex 候选地址的起点。
     * @return 自动链接节点，前缀或地址不合法时返回 null。
     */
    private fun parseBareUrl(source: String, startIndex: Int): ParsedInline? {
        val previous = source.getOrNull(startIndex - 1)
        // 未闭合或非法的 `[label](url` / `![alt](url` 片段不拆成裸网址，避免流式输出中途闪烁成链接。
        val afterUnclosedLinkSyntax = previous == '(' && source.getOrNull(startIndex - 2) == ']'
        val atBoundary = !afterUnclosedLinkSyntax
            && (previous == null
            || previous.isWhitespace()
            || previous.code > 0x7F
            || previous in BARE_URL_OPENERS)
        if (!atBoundary) return null
        val isWww = source.startsWith("www.", startIndex, ignoreCase = true)
        val isHttp = source.startsWith("http://", startIndex, ignoreCase = true)
            || source.startsWith("https://", startIndex, ignoreCase = true)
        if (!isWww && !isHttp) return null
        // 反斜杠交给行内转义和硬换行处理，避免 URL 规范化把它改成路径分隔符。
        var end = startIndex
        while (end < source.length) {
            val char = source[end]
            if (char !in '!'..'~' || char == '<' || char == '\\') break
            // 只在后接完整链接时断开，保留 IPv6 地址和查询参数中的方括号。
            if (char == '[' && parseLink(source, end) != null) break
            end++
        }
        end = trimBareUrlEnd(source, startIndex, end)
        val text = source.substring(startIndex, end)
        if (isWww && text.length <= "www.".length) return null
        val url = (if (isWww) "http://$text" else text).toHttpUrlOrNull() ?: return null
        // `www.` 裸网址需包含顶级域名分隔点，避免将 `www.test` 等短语误判为链接。
        if (isWww && url.host.indexOf('.', startIndex = 4) <= 4) return null
        return ParsedInline(
            start = startIndex,
            end = end,
            nextIndex = end,
            style = InlineStyle.Autolink,
            destination = url.toString(),
        )
    }

    /** 去除地址末尾的句读符号与多出的右括号，括号成对时保留，兼容百科类地址。 */
    private fun trimBareUrlEnd(source: String, start: Int, end: Int): Int {
        var result = end
        while (result > start) {
            val last = source[result - 1]
            val unbalancedParen = last == ')'
                && source.countChar('(', start, result) < source.countChar(')', start, result)
            if (last !in BARE_URL_TRAILING_PUNCTUATION && !unbalancedParen) break
            result--
        }
        return result
    }

    private fun String.countChar(target: Char, start: Int, end: Int): Int {
        var count = 0
        for (index in start until end) {
            if (this[index] == target) count++
        }
        return count
    }

    /** 扫描 `[label](destination)` 的成对括号边界，转义括号不计入嵌套深度。 */
    private fun findBracketAndParenBounds(source: String, openBracketIndex: Int): Pair<Int, Int>? {
        // 标签与 URL 分别计数，转义的括号不参与嵌套深度。
        var labelDepth = 0
        var labelEnd = -1
        var cursor = openBracketIndex + 1
        while (cursor < source.length) {
            when {
                source[cursor] == '\\' -> cursor += 2
                source[cursor] == '[' -> {
                    labelDepth += 1
                    cursor += 1
                }

                source[cursor] == ']' && labelDepth == 0 -> {
                    labelEnd = cursor
                    break
                }

                source[cursor] == ']' -> {
                    labelDepth -= 1
                    cursor += 1
                }

                else -> cursor += 1
            }
        }
        val urlStart = labelEnd + 1
        if (labelEnd < 0 || urlStart >= source.length || source[urlStart] != '(') return null

        var nesting = 1
        var urlEnd = -1
        cursor = urlStart + 1
        while (cursor < source.length) {
            when {
                source[cursor] == '\\' -> cursor += 2
                source[cursor] == '(' -> {
                    nesting += 1
                    cursor += 1
                }

                source[cursor] == ')' -> {
                    nesting -= 1
                    if (nesting == 0) {
                        urlEnd = cursor
                        break
                    }
                    cursor += 1
                }

                source[cursor] == '\n' || source[cursor] == '\r' -> return null
                else -> cursor += 1
            }
        }
        if (urlEnd < 0) return null
        return labelEnd to urlEnd
    }

    /** 解析图片括号内的目标地址与可选标题，支持 `<url>` 尖括号与引号标题。 */
    private fun parseDestinationAndTitle(raw: String): Pair<String, String?>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        // 尖括号形式允许地址内包含空格，闭合尖括号之后仅允许空白或带引号的标题。
        val (destination, remainder) = if (trimmed.startsWith('<')) {
            val closeAngle = trimmed.indexOf('>', startIndex = 1)
            if (closeAngle <= 1) return null
            val target = trimmed.substring(1, closeAngle).trim()
            if (target.isEmpty() || '<' in target) return null
            target to trimmed.substring(closeAngle + 1).trim()
        } else {
            val splitIndex = trimmed.indexOfFirst { char -> char.isWhitespace() }
            if (splitIndex < 0) {
                unescapeMarkdownText(trimmed) to ""
            } else {
                unescapeMarkdownText(trimmed.substring(0, splitIndex)) to trimmed.substring(
                    splitIndex
                ).trim()
            }
        }
        if (destination.isEmpty()) return null
        if (remainder.isEmpty()) return destination to null
        // 存在后缀时仅接受成对单引号或双引号包裹的标题，防止普通括号短语误识别为图片。
        val quote = remainder.first()
        if ((quote == '"' || quote == '\'') && remainder.length >= 2 && remainder.last() == quote) {
            val title = unescapeMarkdownText(remainder.substring(1, remainder.length - 1))
            return destination to title
        }
        return null
    }

    /** 展开文本中被反斜杠转义的可转义 Markdown 字符。 */
    private fun unescapeMarkdownText(text: String): String {
        // 仅展开 Markdown 允许的转义组合，其他反斜杠继续作为正文。
        if ('\\' !in text) return text
        return buildString(text.length) {
            var index = 0
            while (index < text.length) {
                if (text[index] == '\\' && index + 1 < text.length
                    && text[index + 1] in mEscapableMarkdownCharacters
                ) {
                    append(text[index + 1])
                    index += 2
                } else {
                    append(text[index])
                    index += 1
                }
            }
        }
    }

    private fun String.isStandaloneImageLine(): Boolean {
        val trimmed = trim()
        if (!trimmed.startsWith("![")) return false
        val parsed = parseImage(trimmed, startIndex = 0) ?: return false
        return parsed.nextIndex == trimmed.length
    }

    private fun String.startsMarkdownBlock(): Boolean {
        val trimmedStart = trimStart()
        val trimmed = trim()
        return parseOpeningCodeFence(this) != null
            || trimmedStart.startsWith(">")
            || isDivider()
            || isStandaloneImageLine()
            || mHeadingRegex.matches(trimmed)
            || isListLine()
    }

    /**
     * 判断当前行是否为分割线。
     * - 支持标准 Markdown 水平线（至少三个 `-`、`*` 或 `_`）、独立 `<hr>` 标签，
     *   以及中文与排版中常见的整行横线符号（至少两个 `—`、`―`、`─`、`━` 或 `═`）。
     */
    private fun String.isDivider(): Boolean {
        val trimmed = trim()
        if (trimmed.isEmpty()) return false
        if (mHtmlHorizontalRule.matches(trimmed)) return true
        val first = trimmed.first()
        val minimumMarks = when {
            first == '-' || first == '*' || first == '_' -> 3
            first in UNICODE_DIVIDER_CHARS -> 2
            else -> return false
        }
        // 整行除空白外必须全部是同一种分隔符号，避免把破折号起头的对话误判为分割线。
        var marks = 0
        for (character in trimmed) {
            if (character == first) marks++
            else if (!character.isMarkdownSeparatorSpace()) return false
        }
        return marks >= minimumMarks
    }

    private fun Char.isMarkdownSeparatorSpace(): Boolean = this == ' ' || this in '\t'..'\r'

    private fun String.isListLine(): Boolean {
        return mUnorderedListRegex.matches(this) || mOrderedListRegex.matches(this)
    }

    private data class SourceLine(
        val text: String,
        val start: Int,
        val end: Int,
        /** 引用内的块定位包含前缀，正文映射则从去掉前缀的 [start] 开始。 */
        val blockStart: Int = start,
    ) {
        /**
         * 截取源行的有效内容并保留原文位置。
         *
         * @param from 片段起点。
         * @param to 片段的排他终点。
         * @return 可用于定位的文本片段。
         */
        fun content(from: Int, to: Int): MarkdownSourceText {
            val value = text.substring(from, to)
            val spans = if (value.isEmpty()) emptyList() else listOf(
                MarkdownSourceSpan(
                    start + from,
                    0,
                    value.length
                )
            )
            return MarkdownSourceText(value, spans)
        }
    }

    private class SourceTextBuilder {
        private val mText = StringBuilder()
        private val mSpans = mutableListOf<MarkdownSourceSpan>()
        private var mPreviousLineEnd: Int? = null

        /**
         * 在拼接源行时保留跨行的原文映射。
         *
         * @param line 带原文位置的源行。
         * @param start 行内起点。
         * @param end 行内排他终点。
         */
        fun appendLine(line: SourceLine, start: Int = 0, end: Int = line.text.length) {
            mPreviousLineEnd?.let {
                mSpans += MarkdownSourceSpan(it, mText.length, 1)
                mText.append('\n')
            }
            if (start < end) {
                mSpans += MarkdownSourceSpan(line.start + start, mText.length, end - start)
                mText.append(line.text, start, end)
            }
            mPreviousLineEnd = line.end
        }

        /**
         * 合并已收集的文本和位置映射。
         *
         * @param trim 是否去除首尾空白。
         * @return 保留原文范围的合并结果。
         */
        fun build(trim: Boolean = false): MarkdownSourceText {
            val result = MarkdownSourceText(mText.toString(), mSpans)
            if (!trim) return result
            val start = mText.indexOfFirst { !it.isWhitespace() }
            if (start < 0) return MarkdownSourceText("", emptyList())
            return result.slice(start, mText.indexOfLast { !it.isWhitespace() } + 1)
        }
    }

    private data class CodeFenceOpen(
        val marker: Char,
        val length: Int,
        val language: String?,
    )

    private data class ParsedBlock(
        val block: MarkdownBlock,
        val nextIndex: Int,
        val sourceText: MarkdownSourceText? = null,
        val listSources: List<LocatedMarkdownListItem> = emptyList(),
        val quoteChildren: List<LocatedMarkdownBlock> = emptyList(),
        val hasOpenFence: Boolean = false,
        val endOffset: Int? = null,
    )

    private enum class InlineStyle { StrongEmphasis, Strong, Emphasis, Strikethrough, Code, Link, Autolink, Image, LineBreak }

    private data class ParsedInline(
        val start: Int,
        val end: Int,
        val nextIndex: Int,
        val style: InlineStyle,
        val imageAlt: String? = null,
        val destination: String? = null,
        val imageTitle: String? = null,
    )
}
