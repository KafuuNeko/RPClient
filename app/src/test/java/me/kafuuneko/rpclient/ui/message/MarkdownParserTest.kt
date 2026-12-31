package me.kafuuneko.rpclient.ui.message

import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.libs.search.SearchTextCodec
import me.kafuuneko.rpclient.model.MessageContentPart
import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownHighlightMapper
import me.kafuuneko.rpclient.utils.MarkdownHighlightRange
import me.kafuuneko.rpclient.utils.MarkdownInline
import me.kafuuneko.rpclient.utils.MarkdownListItem
import me.kafuuneko.rpclient.utils.MarkdownParser
import me.kafuuneko.rpclient.utils.MarkdownTableAlignment
import org.junit.Assert.assertEquals
import org.junit.Test

class MarkdownParserTest {
    private fun visibleInline(parts: List<MarkdownInline>): String = buildString {
        fun appendParts(items: List<MarkdownInline>) {
            items.forEach { part ->
                when (part) {
                    is MarkdownInline.Text -> append(part.content)
                    is MarkdownInline.Code -> append(part.content)
                    is MarkdownInline.Strong -> appendParts(part.content)
                    is MarkdownInline.Emphasis -> appendParts(part.content)
                    is MarkdownInline.Strikethrough -> appendParts(part.content)
                    is MarkdownInline.Link -> appendParts(part.content)
                    is MarkdownInline.Image -> Unit
                }
            }
        }
        appendParts(parts)
    }

    @Test
    fun parseBlocksPreservesSupportedBlockTypes() {
        val blocks = MarkdownParser.parseBlocks(
            source = "# Heading\n\nParagraph\n```kotlin\nval answer = 42\n```\n> Quote\n- One\n2. Two\n---",
        )

        assertEquals(
            listOf(
                MarkdownBlock.Heading(level = 1, content = "Heading"),
                MarkdownBlock.Paragraph("Paragraph"),
                MarkdownBlock.Code("kotlin", "val answer = 42"),
                MarkdownBlock.Quote("Quote"),
                MarkdownBlock.ListBlock(
                    items = listOf(
                        MarkdownListItem("-", "One"),
                        MarkdownListItem("2.", "Two"),
                    ),
                ),
                MarkdownBlock.Divider,
            ),
            blocks,
        )
    }

    @Test
    fun unclosedCodeFenceConsumesTheRemainingMessage() {
        val blocks = MarkdownParser.parseBlocks("before\n```text\npartial")

        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("before"),
                MarkdownBlock.Code("text", "partial"),
            ),
            blocks,
        )
    }

    @Test
    fun parseInlineKeepsNestedStylesAndLinksAsModels() {
        val parts =
            MarkdownParser.parseInline("before **bold _inner_** [link](https://example.com) `code`")

        assertEquals(
            listOf(
                MarkdownInline.Text("before "),
                MarkdownInline.Strong(
                    content = listOf(
                        MarkdownInline.Text("bold "),
                        MarkdownInline.Emphasis(listOf(MarkdownInline.Text("inner"))),
                    ),
                ),
                MarkdownInline.Text(" "),
                MarkdownInline.Link(listOf(MarkdownInline.Text("link")), "https://example.com/"),
                MarkdownInline.Text(" "),
                MarkdownInline.Code("code"),
            ),
            parts,
        )
    }

    @Test
    fun intrawordUnderscoresAndEscapedMarkersRemainLiteral() {
        assertEquals(
            "file_name and user_id with *literal* markers",
            visibleInline(parts = MarkdownParser.parseInline("file_name and user_id with \\*literal\\* markers")),
        )
    }

    @Test
    fun linksSupportParenthesesInUrls() {
        val url = "https://example.com/page_(section)?q=a%20b#ref"
        val parts = MarkdownParser.parseInline("[Read **the** reference]($url \"Title\")")
        assertEquals("Read the reference", visibleInline(parts))
        assertEquals(url, (parts.single() as MarkdownInline.Link).url)
    }

    @Test
    fun autolinksPreserveVisibleTextAndSourceOffsets() {
        val url = "https://example.com/_tag_/中文"
        val source = "<$url>"
        val (parts, ranges) = MarkdownParser.parseInlineWithHighlight(source, listOf(1..5))
        assertEquals(url, visibleInline(parts))
        assertEquals(
            "https://example.com/_tag_/%E4%B8%AD%E6%96%87",
            (parts.single() as MarkdownInline.Link).url
        )
        assertEquals(listOf(0..4), ranges)
        assertEquals(listOf(MarkdownInline.Code(source)), MarkdownParser.parseInline("`$source`"))
        val partial = "<https://example.com/page"
        assertEquals(listOf(MarkdownInline.Text(partial)), MarkdownParser.parseInline(partial))
    }

    @Test
    fun nonWebLinksKeepLabelsWithoutClickableTargets() {
        listOf(
            "file:///tmp/item",
            "content://item",
            "javascript:alert(1)",
            "intent://item",
            "/relative"
        ).forEach { url ->
            val parts = MarkdownParser.parseInline("[label]($url)")
            assertEquals("label", visibleInline(parts))
            assertEquals(null, (parts.single() as MarkdownInline.Link).url)
        }
    }

    @Test
    fun nestedListIndentationIsPreserved() {
        val blocks = MarkdownParser.parseBlocks("- Parent\n  - Child\n    - Grandchild")
        val list = blocks.single() as MarkdownBlock.ListBlock

        assertEquals(
            listOf(
                MarkdownListItem(marker = "-", content = "Parent", indentLevel = 0),
                MarkdownListItem(marker = "-", content = "Child", indentLevel = 1),
                MarkdownListItem(marker = "-", content = "Grandchild", indentLevel = 2),
            ),
            list.items,
        )
    }

    @Test
    fun longerCodeFenceIsNotClosedByShorterFence() {
        assertEquals(
            listOf(
                MarkdownBlock.Code("kotlin", "first\n```\nlast"),
                MarkdownBlock.Paragraph("After"),
            ),
            MarkdownParser.parseBlocks("````kotlin\nfirst\n```\nlast\n````\n\nAfter"),
        )
    }

    @Test
    fun highlightMapsMultilineEditsAcrossMarkdownBlocks() {
        val blocks =
            MarkdownParser.parseBlocks("Before\n\n**Edited first.**\n\n> Edited second.\n\n- Edited third.")
        val ranges = MarkdownHighlightMapper.findRanges(
            blocks = blocks,
            highlightedText = "**Edited first.**\n\n> Edited second.\n\n- Edited third.",
        )

        assertEquals(
            listOf(
                MarkdownHighlightRange(
                    blockIndex = 1,
                    listItemIndex = null,
                    start = 0,
                    endExclusive = "Edited first.".length,
                ),
                MarkdownHighlightRange(
                    blockIndex = 2,
                    listItemIndex = null,
                    start = 0,
                    endExclusive = "Edited second.".length,
                ),
                MarkdownHighlightRange(
                    blockIndex = 3,
                    listItemIndex = 0,
                    start = 0,
                    endExclusive = "Edited third.".length,
                ),
            ),
            ranges,
        )
    }

    @Test
    fun highlightOccurrenceCountsRenderedTextRatherThanRawMarkdown() {
        val source = "Hello\n\n**Hello**"
        val prefix = "Hello\n\n"
        val selectedText = "**Hello**"
        val occurrenceIndex = MarkdownHighlightMapper.countOccurrencesBefore(prefix, selectedText)
        val ranges = MarkdownHighlightMapper.findRanges(
            blocks = MarkdownParser.parseBlocks(source),
            highlightedText = selectedText,
            occurrenceIndex = occurrenceIndex,
        )

        assertEquals(1, occurrenceIndex)
        assertEquals(
            listOf(
                element = MarkdownHighlightRange(
                    blockIndex = 1,
                    listItemIndex = null,
                    start = 0,
                    endExclusive = "Hello".length,
                ),
            ),
            ranges,
        )
    }

    @Test
    fun unclosedInlineDelimiterRemainsPlainText() {
        assertEquals(
            listOf(MarkdownInline.Text("keep *the text")),
            MarkdownParser.parseInline("keep *the text"),
        )
    }

    @Test
    fun tripleAsterisksAndUnderscoresRenderAsBoldItalic() {
        assertEquals(
            listOf(
                element = MarkdownInline.Strong(
                    content = listOf(MarkdownInline.Emphasis(listOf(MarkdownInline.Text("xxx")))),
                ),
            ),
            MarkdownParser.parseInline("***xxx***"),
        )
        assertEquals(
            listOf(
                element = MarkdownInline.Strong(
                    content = listOf(MarkdownInline.Emphasis(listOf(MarkdownInline.Text("xxx")))),
                ),
            ),
            MarkdownParser.parseInline("___xxx___"),
        )
        assertEquals("xxx", visibleInline(MarkdownParser.parseInline("***xxx***")))
    }


    @Test
    fun locatedBlocksUseUnmodifiedUtf16OffsetsAcrossLineEndings() {
        val source =
            "  # 题😀 #\r\n\r甲**乙**\n下一行\r\n\r\n```kotlin\r\n  😀\r最后\n```\r\n- 一\r- 二"
        val located = MarkdownParser.parseLocatedBlocks(source)
        val (heading, paragraph, code, list) = located
        assertEquals("  # 题😀 #", source.substring(heading.sourceStart, heading.sourceEnd))
        assertEquals(
            "甲**乙**\n下一行",
            source.substring(paragraph.sourceStart, paragraph.sourceEnd)
        )
        assertEquals(
            "```kotlin\r\n  😀\r最后\n```",
            source.substring(code.sourceStart, code.sourceEnd)
        )
        assertEquals("  😀\n最后", (code.block as MarkdownBlock.Code).content)
        assertEquals(source.indexOf("最后"), code.sourceText?.spans?.last()?.sourceStart)
        assertEquals("- 一\r- 二", source.substring(list.sourceStart, list.sourceEnd))
        assertEquals(
            source.indexOf("二"),
            list.listSources[1].sourceText.spans.single().sourceStart
        )
        assertEquals(MarkdownParser.parseBlocks(source), located.map { it.block })
    }

    @Test
    fun projectsSourceHighlightThroughNestedMarkupAndEscapedCharacters() {
        val source = "前 **粗 _细 😀_** \\* [链接](https://example.test)"
        val ranges = listOf(
            source.indexOf("细")..source.indexOf("😀") + 1,
            source.indexOf("\\*")..source.indexOf("\\*") + 1
        )
        val (_, visible) = MarkdownParser.parseInlineWithHighlight(source, ranges)
        assertEquals(listOf(4..7, 9..9), visible)
    }

    @Test
    fun parsesStandaloneAndInlineMarkdownImagesWithParenthesesAndTitles() {
        val hash = "a".repeat(64)
        val source =
            "前文\n![立绘](rpclient://image/$hash \"角色立绘\")\n后文\n\n行内 ![猫](https://example.com/File:Cat_(1).png) 结束"
        val blocks = MarkdownParser.parseBlocks(source)

        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("前文"),
                MarkdownBlock.Image(
                    alt = "立绘",
                    destination = "rpclient://image/$hash",
                    title = "角色立绘",
                ),
                MarkdownBlock.Paragraph("后文"),
                MarkdownBlock.Paragraph("行内 ![猫](https://example.com/File:Cat_(1).png) 结束"),
            ),
            blocks,
        )
        assertEquals(
            listOf(
                MarkdownInline.Text("行内 "),
                MarkdownInline.Image(
                    alt = "猫",
                    destination = "https://example.com/File:Cat_(1).png",
                    title = null,
                ),
                MarkdownInline.Text(" 结束"),
            ),
            MarkdownParser.parseInline("行内 ![猫](https://example.com/File:Cat_(1).png) 结束"),
        )
    }

    @Test
    fun unclosedMalformedAndEscapedImageSyntaxRemainsLiteralText() {
        assertEquals(
            listOf(MarkdownInline.Text("![cat](https://example.com/par")),
            MarkdownParser.parseInline("![cat](https://example.com/par"),
        )
        assertEquals(
            listOf(MarkdownInline.Text("![cat](not a valid url)")),
            MarkdownParser.parseInline("![cat](not a valid url)"),
        )
        assertEquals(
            listOf(
                MarkdownInline.Text("!"),
                MarkdownInline.Link(
                    listOf(MarkdownInline.Text("not image")),
                    "https://example.com/a.png"
                ),
            ),
            MarkdownParser.parseInline("\\![not image](https://example.com/a.png)"),
        )
        assertEquals(
            "!not image",
            visibleInline(MarkdownParser.parseInline("\\![not image](https://example.com/a.png)")),
        )
    }

    @Test
    fun linkedImageBadgeKeepsImageInsideLinkNode() {
        val parts =
            MarkdownParser.parseInline("[![badge](https://example.com/b.png)](https://example.com)")
        assertEquals(
            listOf(
                MarkdownInline.Link(
                    url = "https://example.com/",
                    content = listOf(
                        MarkdownInline.Image(
                            alt = "badge",
                            destination = "https://example.com/b.png",
                            title = null,
                        ),
                    ),
                ),
            ),
            parts,
        )
    }


    /** 围栏和行内代码里的标签不能提前结束折叠块。 */
    @Test
    fun detailsRespectFencesAttributesAndStreamingBoundaries() {
        val input =
            "prefix\n<DETAILS open=\"open\"><summary class='x'><b>**Title**</b></summary>\n- one\n```html\n</details>\n```\n</DETAILS>tail"
        val blocks = MarkdownParser.parseBlocks(input)
        val details = blocks[1] as MarkdownBlock.Details
        // 标题保留行内排版，围栏示例按字面值展示。
        assertEquals("**Title**", details.summary)
        assertEquals(true, details.defaultOpen)
        assertEquals("- one\n```html\n</details>\n```", details.content)
        assertEquals("</details>", (details.children[1] as MarkdownBlock.Code).content)
        assertEquals(MarkdownBlock.Paragraph("tail"), blocks.last())
        assertEquals(1, MarkdownParser.parseBlocks("```\n<details>demo</details>\n```").size)
        // 未完成标题只占一行，后续正文可提前预览。
        val partial =
            MarkdownParser.parseLocatedBlocks("<details title='open'><summary>T\nbody\n\nmore")
                .single()
        assertEquals(true, partial.hasOpenFence)
        val pending = partial.block as MarkdownBlock.Details
        assertEquals(false, pending.defaultOpen)
        assertEquals("T", pending.summary)
        assertEquals(2, pending.children.size)
    }

    /** 嵌套标题、列表项与普通段落使用同一出现次序。 */
    @Test
    fun nestedDetailsHaveBoundedDepthAndPreciseHighlightPaths() {
        val source =
            "<details open><summary>HP</summary><details><summary>HP</summary>- **HP** 100</details></details>"
        val blocks = MarkdownParser.parseBlocks(source)
        val hit = MarkdownHighlightMapper.findRanges(blocks, "HP", 2).single()
        assertEquals(MarkdownHighlightRange(0, 0, 0, 2, listOf(0, 0)), hit)
        assertEquals(3, MarkdownHighlightMapper.countOccurrencesBefore(source, "HP"))
        val nested = "<details>".repeat(4) + "body" + "</details>".repeat(4)
        var block = MarkdownParser.parseBlocks(nested).single()
        repeat(3) { block = (block as MarkdownBlock.Details).children.single() }
        assertEquals(MarkdownBlock.Paragraph("<details>body</details>"), block)
        assertEquals(
            "",
            (MarkdownParser.parseBlocks("<details>x</details>")
                .single() as MarkdownBlock.Details).summary
        )
    }

    /** 单行折叠块支持布尔属性，代码片段和属性值不能改变开关或配对。 */
    @Test
    fun detailsSeparateInlineCodeFromRealTags() {
        val source = """<details open=""><summary>状态</summary>HP: 100</details>"""
        val block = MarkdownParser.parseBlocks(source).single() as MarkdownBlock.Details
        assertEquals(true, block.defaultOpen)
        assertEquals("状态", block.summary)
        assertEquals("HP: 100", block.content)
        val literal = "<details data-open='true'>`</details>` text</details>"
        val example = MarkdownParser.parseBlocks(literal).single() as MarkdownBlock.Details
        assertEquals(false, example.defaultOpen)
        assertEquals(true, example.content.endsWith(" text"))
    }

    /** 表头可打断段落，分隔行决定对齐，短行保留原长，多余列截断。 */
    @Test
    fun tableInterruptsParagraphAndNormalizesRows() {
        val source = """
            属性如下：
            | 名称 | 数值 | 备注 |
            |:---|:---:|---:|
            | **力量** | 12 | `a\|b` |
            | 敏捷 | 18 |
            智力 | 9 | 高 | 多余
            后续正文
        """.trimIndent()

        // 解析阶段只保留输入中的列，后续正文仍按独立段落显示。
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("属性如下："),
                MarkdownBlock.Table(
                    header = listOf("名称", "数值", "备注"),
                    alignments = listOf(
                        MarkdownTableAlignment.Start,
                        MarkdownTableAlignment.Center,
                        MarkdownTableAlignment.End,
                    ),
                    rows = listOf(
                        listOf("**力量**", "12", "`a|b`"),
                        listOf("敏捷", "18"),
                        listOf("智力", "9", "高"),
                    ),
                ),
                MarkdownBlock.Paragraph("后续正文"),
            ),
            MarkdownParser.parseBlocks(source),
        )
    }

    /** 短行不能按宽表头扩展存储和索引，最后一行的高亮仍需对应正确的网格坐标。 */
    @Test
    fun sparseTableKeepsSearchLinearAndHighlightInItsColumn() {
        val source = "|a".repeat(64) + "|\n" + "|-".repeat(64) + "|\n" +
            "|x|\n".repeat(511) + "|末行|**目标**|"
        val blocks = MarkdownParser.parseBlocks(source)
        val table = blocks.single() as MarkdownBlock.Table
        assertEquals(513, table.rows.sumOf { it.size })

        // 搜索只连接实际内容，但高亮坐标要跳过前面每行省略的尾列。
        val expected = List(64) { "a" }.joinToString(" ") + "\n" + "x\n".repeat(511) + "末行 目标"
        assertEquals(expected, SearchTextCodec.project(source))
        assertEquals(
            listOf(MarkdownHighlightRange(0, 512 * 64 + 1, 0, 2)),
            MarkdownHighlightMapper.findRanges(blocks, "目标"),
        )
    }

    /** 显式空单元格占列，转义的末尾竖线属于正文，超出列数的内容不进入索引。 */
    @Test
    fun tableKeepsExplicitEmptyCellsAndEscapedTrailingPipe() {
        val source = "|A|B|C|\n|-|-|-|\n||x||多余|\n末行|y\\|\n下一段\\|"
        val blocks = MarkdownParser.parseBlocks(source)
        val table = blocks.first() as MarkdownBlock.Table
        assertEquals(listOf(listOf("", "x", ""), listOf("末行", "y|")), table.rows)
        assertEquals(MarkdownBlock.Paragraph("下一段\\|"), blocks.last())
    }

    /** 分隔行缺失、列数不符或表头是标题时不构成表格，流式写到一半的表格保持普通段落。 */
    @Test
    fun incompleteOrMismatchedTableStaysParagraph() {
        assertEquals(
            listOf(MarkdownBlock.Paragraph("| a | b |\n|---|")),
            MarkdownParser.parseBlocks("| a | b |\n|---|"),
        )
        assertEquals(
            listOf(MarkdownBlock.Paragraph("| a | b |\n| -- | x |")),
            MarkdownParser.parseBlocks("| a | b |\n| -- | x |"),
        )
        assertEquals(
            MarkdownBlock.Heading(1, "标题 | 列"),
            MarkdownParser.parseBlocks("# 标题 | 列\n|---|---|").first(),
        )
    }

    /** 搜索高亮按行优先单元格下标定位，可跨越表头与数据行。 */
    @Test
    fun highlightMapsIntoTableCells() {
        val blocks = MarkdownParser.parseBlocks("| 名称 | 数值 |\n|---|---|\n| **力量** | 12 |")
        val ranges = MarkdownHighlightMapper.findRanges(blocks, "数值 力量 12")

        assertEquals(
            listOf(
                MarkdownHighlightRange(0, 1, 0, 2),
                MarkdownHighlightRange(0, 2, 0, 2),
                MarkdownHighlightRange(0, 3, 0, 2),
            ),
            ranges,
        )
    }

    /** 无说明图片占用一个行内位置，搜索内容不应混入图片地址和布局占位字符。 */
    @Test
    fun tableBlankImageAltDoesNotShiftFollowingHighlight() {
        val source = "|名称|图片|\n|---|---|\n|图标|![](https://example.org/a)尾字|"
        assertEquals("名称 图片\n图标 尾字", SearchTextCodec.project(source))
        assertEquals(
            listOf(MarkdownHighlightRange(0, 3, 1, 3)),
            MarkdownHighlightMapper.findRanges(MarkdownParser.parseBlocks(source), "尾字"),
        )
    }

    /** Setext 标题只提升下划线上方的单行，单个连字符仍留给流式输出中的列表标记。 */
    @Test
    fun setextUnderlinePromotesOnlyThePrecedingLine() {
        assertEquals(
            listOf(
                MarkdownBlock.Paragraph("前文"),
                MarkdownBlock.Heading(level = 2, content = "小节"),
                MarkdownBlock.Heading(level = 1, content = "总标题"),
                MarkdownBlock.Paragraph("正文"),
            ),
            MarkdownParser.parseBlocks("前文\n小节\n---\n总标题\n===\n正文"),
        )
        assertEquals(
            listOf(MarkdownBlock.Paragraph("正文"), MarkdownBlock.Divider),
            MarkdownParser.parseBlocks("正文\n\n---"),
        )
        assertEquals(
            listOf(MarkdownBlock.Paragraph("正文\n-")),
            MarkdownParser.parseBlocks("正文\n-"),
        )
        assertEquals(
            listOf(
                MarkdownBlock.ListBlock(listOf(MarkdownListItem("-", "项"))),
                MarkdownBlock.Divider,
            ),
            MarkdownParser.parseBlocks("- 项\n---"),
        )
        val located = MarkdownParser.parseLocatedBlocks("标题\n---").single()
        assertEquals(0 to 6, located.sourceStart to located.sourceEnd)
        assertEquals("标题", located.sourceText?.text)
    }

    /** 任务标记从正文剥离，列表项原文映射也跳过标记，故事预览与高亮保持对齐。 */
    @Test
    fun taskListItemsExposeCheckedState() {
        val source = "- [ ] 待办\n- [x] 完成\n1. [X] 有序\n- [ ]\n- [y] 普通"
        val located = MarkdownParser.parseLocatedBlocks(source).single()

        assertEquals(
            MarkdownBlock.ListBlock(
                listOf(
                    MarkdownListItem("-", "待办", checked = false),
                    MarkdownListItem("-", "完成", checked = true),
                    MarkdownListItem("1.", "有序", checked = true),
                    MarkdownListItem("-", "[ ]"),
                    MarkdownListItem("-", "[y] 普通"),
                ),
            ),
            located.block,
        )
        val firstItem = located.listSources.first().sourceText
        assertEquals("待办", firstItem.text)
        assertEquals(source.indexOf("待办"), firstItem.spans.single().sourceStart)
    }

    /** 裸网址可点击，地址止于中文与末尾句读，未配对右括号和单词中间的片段不并入链接。 */
    @Test
    fun bareUrlsBecomeLinksWithGfmTrailingRules() {
        assertEquals(
            listOf(
                MarkdownInline.Text("详见"),
                MarkdownInline.Link(
                    listOf(MarkdownInline.Text("https://example.com/a_(b)")),
                    "https://example.com/a_(b)",
                ),
                MarkdownInline.Text("。"),
            ),
            MarkdownParser.parseInline("详见https://example.com/a_(b)。"),
        )
        assertEquals(
            listOf(
                MarkdownInline.Text("(see "),
                MarkdownInline.Link(
                    listOf(MarkdownInline.Text("www.example.com/path")),
                    "http://www.example.com/path",
                ),
                MarkdownInline.Text(")."),
            ),
            MarkdownParser.parseInline("(see www.example.com/path)."),
        )
        listOf(
            "xhttps://example.com",
            "www.",
            "www.foo",
            "http://",
            "https\\://example.com",
            "[label](https://example.com/par",
        ).forEach { text ->
            assertEquals(text.replace("\\", ""), visibleInline(MarkdownParser.parseInline(text)))
            assertEquals(
                false,
                MarkdownParser.parseInline(text).any { it is MarkdownInline.Link },
            )
        }
        assertEquals(
            listOf(
                MarkdownInline.Text("上"),
                MarkdownInline.Text("\n"),
                MarkdownInline.Link(
                    listOf(MarkdownInline.Text("https://example.com")),
                    "https://example.com/",
                ),
            ),
            MarkdownParser.parseInline("上<br>https://example.com"),
        )
        // 链接标签内的网址只展示文字，不再嵌套第二层链接。
        assertEquals(
            listOf(
                MarkdownInline.Link(
                    listOf(MarkdownInline.Text("https://a.example")),
                    "https://b.example/",
                ),
            ),
            MarkdownParser.parseInline("[https://a.example](https://b.example)"),
        )
    }

    /** 紧邻的网址、来源链接与硬换行独立解析，路径和索引均不能串入下一段标记。 */
    @Test
    fun bareUrlStopsBeforeLinkAndHardBreakWithoutSplittingAddressBrackets() {
        val page = "https://example.org/doc"
        val citation = "$page[1](https://source.org)"
        val next = "https://[::1]/search?tags[]=md"
        val source = "$citation\n$page\\\n$next"
        val parts = MarkdownParser.parseInline(source)

        // 同时检查点击目标和显示投影，防止只修饰文字却仍然跳往错误地址。
        assertEquals(
            listOf(page, "https://source.org/", page, next),
            parts.filterIsInstance<MarkdownInline.Link>().map { it.url },
        )
        assertEquals("${page}1\n$page\n$next", SearchTextCodec.project(source))
        val image = MarkdownParser.parseInline("$page![图](https://example.org/pic)")
        assertEquals(MarkdownInline.Image("图", "https://example.org/pic"), image.last())
    }

    /** `<br>` 与行尾反斜杠渲染为换行，可见坐标仍按每个换行占一个字符映射。 */
    @Test
    fun lineBreakTagsAndTrailingBackslashRenderAsNewlines() {
        assertEquals(
            "上\n中\n下\n尾",
            visibleInline(MarkdownParser.parseInline("上<br>中<BR/>下<br />尾")),
        )
        assertEquals(
            "第一行\n第二行",
            visibleInline(MarkdownParser.parseInline("第一行\\\n第二行"))
        )
        assertEquals("字面 <br>", visibleInline(MarkdownParser.parseInline("字面 \\<br>")))
        assertEquals(listOf(MarkdownInline.Code("<br>")), MarkdownParser.parseInline("`<br>`"))

        val (_, ranges) = MarkdownParser.parseInlineWithHighlight("a<br>b", listOf(5..5))
        assertEquals(listOf(2..2), ranges)
        val table = MarkdownParser.parseBlocks("| 项目 | 说明 |\n|---|---|\n| 天气 | 小雨<br>8°C |")
            .single()
        assertEquals(
            "天气 小雨 8°C",
            SearchTextCodec.project("| 天气 | 小雨<br>8°C |\n|---|---|").replace('\n', ' ')
        )
        assertEquals(
            listOf(MarkdownHighlightRange(0, 3, 3, 6)),
            MarkdownHighlightMapper.findRanges(listOf(table), "8°C"),
        )
    }

    /** 整行中文破折号、制表横线与 `<hr>` 均解析为分割线，含正文或单个破折号保持普通段落。 */
    @Test
    fun unicodeAndHtmlHorizontalRulesRenderAsDividers() {
        val weatherSample = """
            上海现在（12月31日 周四 傍晚17点左右）
            ——
            | 项目 | 情况 |
            | --- | --- |
            | 天气 | 小毛毛雨 |
        """.trimIndent()
        val weatherBlocks = MarkdownParser.parseBlocks(weatherSample)
        assertEquals(3, weatherBlocks.size)
        assertEquals(
            MarkdownBlock.Paragraph("上海现在（12月31日 周四 傍晚17点左右）"),
            weatherBlocks[0],
        )
        assertEquals(MarkdownBlock.Divider, weatherBlocks[1])
        assertEquals(true, weatherBlocks[2] is MarkdownBlock.Table)

        listOf(
            "——",
            "———",
            "───",
            "━━━",
            "═══",
            "――",
            "<hr>",
            "<hr/>",
            " <HR /> "
        ).forEach { line ->
            assertEquals(listOf(MarkdownBlock.Divider), MarkdownParser.parseBlocks(line))
        }
        listOf("—", "——鲁迅", "“怎么了——”", "<hr>正文").forEach { line ->
            assertEquals(listOf(MarkdownBlock.Paragraph(line)), MarkdownParser.parseBlocks(line))
        }
    }

    /** 支持 `~~~` 波浪线围栏，反引号围栏信息串含反引号时降级为普通行内代码而非吞没后文。 */
    @Test
    fun tildeCodeFencesAndBacktickInfoStringGuardWorkConsistently() {
        assertEquals(
            listOf(
                MarkdownBlock.Code("markdown", "```kt\nval x = 1\n```"),
                MarkdownBlock.Paragraph("后文"),
            ),
            MarkdownParser.parseBlocks("~~~markdown\n```kt\nval x = 1\n```\n~~~\n后文"),
        )
        assertEquals(
            listOf(MarkdownBlock.Code("text", "~~~\nkeep\n~~~")),
            MarkdownParser.parseBlocks("```text\n~~~\nkeep\n~~~\n```"),
        )
        // 单行反引号行内代码不触发未闭合代码块，也不吞掉后续段落。
        val inlineTriple = MarkdownParser.parseBlocks("```inline```\n后文")
        assertEquals(listOf(MarkdownBlock.Paragraph("```inline```\n后文")), inlineTriple)
        assertEquals(
            listOf(MarkdownInline.Code("inline")),
            MarkdownParser.parseInline("```inline```"),
        )
        // 扫描图片和解析折叠块同样跳过波浪线围栏内的示例内容。
        assertEquals(
            emptyList<Any>(),
            MarkdownParser.findImageSpans("~~~\n![ignored](https://example.com/a.png)\n~~~"),
        )
        val details = MarkdownParser.parseBlocks(
            "<details><summary>示例</summary>\n~~~\n</details>\n~~~\n</details>",
        ).single() as MarkdownBlock.Details
        assertEquals("</details>", (details.children.single() as MarkdownBlock.Code).content)
    }

    /** 中文缩进的围栏仍保护示例图片，紧随的正文和真实图片不会落入代码块。 */
    @Test
    fun fullWidthIndentIsAcceptedOnEitherEndOfCodeFence() {
        val example = "![示例](https://example.org/demo.png)"
        val actual = "![正文](https://example.org/photo.png)"
        for (fence in listOf("```", "~~~")) {
            val source = "前言\n　　${fence}md\n$example\n　$fence\n后文\n$actual"
            val blocks = MarkdownParser.parseBlocks(source)
            assertEquals(MarkdownBlock.Code("md", example), blocks[1])
            assertEquals(MarkdownBlock.Paragraph("后文"), blocks[2])
            val span = MarkdownParser.findImageSpans(source).single()
            assertEquals(actual, source.substring(span.start, span.endExclusive))
        }
    }

    /** 行内代码不将反斜杠视为转义，闭合反引号长度严格匹配，未闭合反引号组整段按字面保留。 */
    @Test
    fun inlineCodeSpansRespectBackslashAndExactBacktickRuns() {
        assertEquals(listOf(MarkdownInline.Code("\\")), MarkdownParser.parseInline("`\\`"))
        assertEquals(
            listOf(MarkdownInline.Code("C:\\Users\\")),
            MarkdownParser.parseInline("`C:\\Users\\`"),
        )
        assertEquals(
            listOf(MarkdownInline.Code("a `` b")),
            MarkdownParser.parseInline("`a `` b`"),
        )
        val (padded, paddedRanges) = MarkdownParser.parseInlineWithHighlight(
            "`` ` ``",
            listOf(3..3)
        )
        assertEquals(listOf(MarkdownInline.Code("`")), padded)
        assertEquals(listOf(0..0), paddedRanges)
        assertEquals(
            listOf(MarkdownInline.Text("``foo "), MarkdownInline.Code("bar")),
            MarkdownParser.parseInline("``foo `bar`"),
        )
    }

    /** ATX 标题仅剥离前置空白的尾部 `#`，不误截断语言名称中的 `#`。 */
    @Test
    fun atxHeadingsPreserveTrailingHashesWithoutPrecedingSpace() {
        assertEquals(
            listOf(
                MarkdownBlock.Heading(2, "C#"),
                MarkdownBlock.Heading(3, "F#"),
            ),
            MarkdownParser.parseBlocks("## C#\n### F# ##"),
        )
    }

    /** 结构化引用支持嵌套引用、列表、代码块、搜索索引、高亮路径与本地图片去重。 */
    @Test
    fun nestedAndRichBlockquotesPreserveStructureSearchAndHighlight() {
        val hash = "b".repeat(64)
        val source = """
            > ### 注意
            > - [x] 第一项
            >   - 子项
            > > 内层引用
            > ```kt
            >   val x = 1
            > ```
            > ![图](rpclient://image/$hash)
        """.trimIndent()
        val blocks = MarkdownParser.parseBlocks(source)
        val quote = blocks.single() as MarkdownBlock.Quote
        assertEquals(5, quote.children.size)
        assertEquals(MarkdownBlock.Heading(3, "注意"), quote.children[0])
        assertEquals(
            MarkdownBlock.ListBlock(
                listOf(
                    MarkdownListItem("-", "第一项", indentLevel = 0, checked = true),
                    MarkdownListItem("-", "子项", indentLevel = 1),
                ),
            ),
            quote.children[1],
        )
        assertEquals(MarkdownBlock.Quote("内层引用"), quote.children[2])
        assertEquals(MarkdownBlock.Code("kt", "  val x = 1"), quote.children[3])
        assertEquals(
            MarkdownBlock.Image(alt = "图", destination = "rpclient://image/$hash"),
            quote.children[4],
        )
        assertEquals(
            listOf(MarkdownHighlightRange(0, null, 0, 4, listOf(2))),
            MarkdownHighlightMapper.findRanges(blocks, "内层引用"),
        )
        assertEquals(
            "注意\n第一项\n子项\n内层引用\n  val x = 1\n图",
            SearchTextCodec.project(source),
        )
        assertEquals(
            setOf(hash),
            MarkdownImageUri.extractReferencedLocalHashes(listOf(MessageContentPart.Text(source))),
        )
        // 超出嵌套上限的引用保留原文，防止深层输入无限递归。
        val deep = "> > > > > 底层"
        var current: MarkdownBlock = MarkdownParser.parseBlocks(deep).single()
        repeat(3) { current = (current as MarkdownBlock.Quote).children.single() }
        assertEquals(MarkdownBlock.Quote("> 底层"), current)
    }
}
