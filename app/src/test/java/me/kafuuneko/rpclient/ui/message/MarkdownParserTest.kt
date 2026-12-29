package me.kafuuneko.rpclient.ui.message

import me.kafuuneko.rpclient.libs.search.SearchTextCodec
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
}
