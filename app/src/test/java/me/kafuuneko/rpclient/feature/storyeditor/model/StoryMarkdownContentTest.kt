package me.kafuuneko.rpclient.feature.storyeditor.model

import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownInline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryMarkdownContentTest {
    @Test
    fun preservesLinkTargetAcrossSlices() {
        val url = "https://example.org/page"
        val source = "[" + "甲".repeat(3_000) + "]($url)"
        val preview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, source)) {}
        assertEquals(2, preview.items.size)
        preview.items.forEach { item ->
            assertEquals(url, (item.inlineContent?.single() as MarkdownInline.Link).url)
        }
    }

    @Test
    fun splitsHugeParagraphWithoutBreakingSurrogatePairAndProjectsSourceOffset() {
        val source = "甲".repeat(2_047) + "😀" + "乙".repeat(4_100)
        val preview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, source)) {}
        val paragraphs = preview.items.map { it.block as MarkdownBlock.Paragraph }
        assertTrue(paragraphs.size > 2)
        assertTrue(paragraphs.all { it.content.length <= 2_048 })
        assertEquals(source, paragraphs.joinToString("") { it.content })
        val target = source.indexOf("😀")
        val item = preview.items[preview.indexAt(target)]
        assertEquals(target, item.sourceStart)
        assertEquals(listOf(0..1), item.localHighlight(StoryEditedTextRange(target, target + 2)))
    }

    @Test
    fun splitsCodeAndListsWhileKeepingFullFenceCopyAndOffsets() {
        val code = (1..70).joinToString("\r\n") { "第" + it + "行😀" }
        val source = "```text\r\n" + code + "\r\n```\r\n- 第一\r- 第二"
        val preview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, source)) {}
        val codeItems = preview.items.filter { it.block is MarkdownBlock.Code }
        assertTrue(codeItems.size >= 3)
        assertEquals(code.replace("\r\n", "\n"), codeItems.first().fullCodeText)
        assertEquals(
            code.replace("\r\n", "\n"),
            codeItems.joinToString("") { (it.block as MarkdownBlock.Code).content })
        assertTrue(codeItems.drop(1).none { it.showCodeHeader })
        val offset = source.indexOf("第60行")
        val item = preview.items[preview.indexAt(offset)]
        assertTrue(item.sourceStart <= offset && item.sourceEnd > offset)
        val listStarts =
            preview.items.filter { it.block is MarkdownBlock.ListBlock }.map { it.sourceStart }
        assertEquals(listOf(source.indexOf("- 第一"), source.indexOf("- 第二")), listStarts)
    }

    @Test
    fun appendsStreamByReusingStablePrefixAndResolvingUnclosedFence() {
        val base = "段落一\r\n\r\n段落二"
        val draft = StoryDraftSnapshot(1L, base)
        val token = Any()
        val original = StoryMarkdownContent.parse(draft) {}
        val partial = original.append(StoryStreamingTail(token, base.length, "\n\n```text\n编")) {}
        assertSame(original.items[0], partial.items[0])
        assertSame(original.items[1], partial.items[1])
        val suffix = "\n\n```text\n编辑\n```\n\n结尾"
        val complete = partial.append(StoryStreamingTail(token, base.length, suffix)) {}
        assertEquals(
            StoryMarkdownContent.parse(StoryDraftSnapshot(1L, base + suffix)) {}.items,
            complete.items
        )
        assertSame(original.items[0], complete.items[0])
    }

    /** 展示正则可缩短、等长替换、改写前缀后增长或清空尾部。 */
    @Test
    fun rewrittenStreamMatchesFullParseAndRetainsEmptyTail() {
        // 同一流式任务连续改写尾部，空串之后仍可能收到新的正文。
        val draft = StoryDraftSnapshot(1L, "原文")
        val token = Any()
        var preview = StoryMarkdownContent.parse(draft) {}
        for (text in listOf(
            "\n\n初始正文",
            "\n\n短",
            "\n\n改",
            "\n\n**更长**",
            "",
            "新",
            "新段落"
        )) {
            val tail = StoryStreamingTail(token, draft.content.length, text)
            preview = preview.append(tail) {}
            // 每帧都应与完整解析一致，重复推送同一帧时还应复用已有结果。
            val full = StoryMarkdownContent.parse(draft.copy(content = draft.content + text)) {}
            assertEquals(full.items, preview.items)
            assertEquals(tail, preview.tail)
            assertSame(preview, preview.append(tail) { error("Unexpected reparse") })
        }
    }

    @Test
    fun preservesEmphasisAndSourceHighlightsAcrossASliceBoundary() {
        val marked = "甲".repeat(3_000)
        val source = "**" + marked + "**结束"
        val preview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, source)) {}
        assertEquals(2, preview.items.size)
        assertTrue(preview.items.all { it.inlineContent?.first() is MarkdownInline.Strong })
        val sourceOffset = 2_100
        val slice = preview.items[preview.indexAt(sourceOffset)]
        assertEquals(
            listOf(50..50),
            slice.localHighlight(StoryEditedTextRange(sourceOffset, sourceOffset + 1))
        )
    }

    @Test
    fun preservesLeadingListIndentationWhenEmptyChapterStreamsSpacesFirst() {
        val token = Any()
        val fullText = "    - 分镜提示"
        val expected = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, fullText)) {}

        // 空章节先收到前导空格再收到列表项，流式预览与提交后的复用快照都应与完整解析一致。
        val empty = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, "")) {}
        val spacesOnly = empty.append(StoryStreamingTail(token, 0, "    ")) {}
        val streamed = spacesOnly.append(StoryStreamingTail(token, 0, fullText)) {}
        val committed = streamed.committed(StoryDraftSnapshot(2L, fullText))

        assertEquals(expected.items, streamed.items)
        assertEquals(expected.items, committed.items)
        val listBlock = streamed.items.single().block as MarkdownBlock.ListBlock
        assertEquals(2, listBlock.items.single().indentLevel)
        assertEquals(0, streamed.items.single().sourceStart)

        // 仅含空白草稿继续流式追加列表项时，同样从原文起点重解析。
        val whitespaceDraft = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, "    ")) {}
        val appended = whitespaceDraft.append(StoryStreamingTail(token, 4, "- 分镜提示")) {}
        assertEquals(expected.items, appended.items)
    }


    /** 流式空行不能冻结尚未闭合的折叠块。 */
    @Test
    fun appendingAcrossBlankLineReopensDetails() {
        val token = Any()
        val base = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, "")) {}
        val start = "<details><summary>T</summary>first\n\n"
        val partial = base.append(StoryStreamingTail(token, 0, start)) {}
        val full = partial.append(StoryStreamingTail(token, 0, start + "last</details>\nnext")) {}
        assertEquals(2, full.items.size)
        val details = full.items.first().block as MarkdownBlock.Details
        assertEquals("first\n\nlast", details.content)
        assertEquals(MarkdownBlock.Paragraph("next"), full.items.last().block)
    }

    /** 嵌套引用的任务跨片后，编辑范围仍按整章偏移映射，流式追加与全文解析一致。 */
    @Test
    fun quotedTaskPreservesSourceAndHighlightAcrossStreamingSlices() {
        val base = "前文\r\n\r\n> 标题\r\n>\r\n> > 12. [x] **"
        val suffix = "甲".repeat(2_047) + "😀结尾**\r\n> 下一段"
        val source = base + suffix
        val token = Any()
        val initial = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, base)) {}
        val partial = initial.append(StoryStreamingTail(token, base.length, suffix.take(300))) {}
        val preview = partial.append(StoryStreamingTail(token, base.length, suffix)) {}
        assertEquals(
            StoryMarkdownContent.parse(StoryDraftSnapshot(1L, source)) {}.items,
            preview.items
        )

        // 原文定位保留各层前缀，分片避开代理对，续段沿用加粗样式且不重复任务标记。
        val first = preview.items[preview.indexAt(base.length)]
        val start = source.indexOf("😀")
        val last = preview.items[preview.indexAt(start)]
        assertEquals(source.indexOf("> >"), first.sourceStart)
        assertEquals(2, last.sharedQuoteDepth(first))
        assertEquals(start, last.sourceStart)
        assertEquals(listOf(0..1), last.localHighlight(StoryEditedTextRange(start, start + 2)))
        assertTrue(last.inlineContent?.single() is MarkdownInline.Strong)
        val original = (first.block as MarkdownBlock.ListBlock).items.single()
        val continuation = (last.block as MarkdownBlock.ListBlock).items.single()
        assertEquals("12.", original.marker)
        assertEquals(true, original.checked)
        assertEquals("", continuation.marker)
        assertEquals(null, continuation.checked)
        assertEquals(1, preview.items.last().sharedQuoteDepth(last))
        assertEquals(preview.items.size, preview.items.distinctBy { it.sourceStart }.size)
    }

    /** 多段引用中的相同文字按位置高亮，长代码仅首片提供完整复制内容。 */
    @Test
    fun quotedParagraphsAndCodeRetainDistinctLocations() {
        val code = (1..70).joinToString("\n") { "line $it" }
        val source = "> 重复\n\n> 重复\n> ~~~text\n" + code.prependIndent("> ") + "\n> ~~~"
        val preview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, source)) {}
        val start = source.lastIndexOf("重复")
        val range = StoryEditedTextRange(start, start + 2)
        assertTrue(preview.items.first().localHighlight(range).isEmpty())
        assertEquals(listOf(0..1), preview.items[preview.indexAt(start)].localHighlight(range))

        // 引用前缀不得进入被复制的代码，滚动和高亮仍使用含前缀的原始位置。
        val slices = preview.items.filter { it.block is MarkdownBlock.Code }
        assertTrue(slices.size > 1)
        val second = preview.items[preview.indexAt(start)]
        assertEquals(0, second.sharedQuoteDepth(preview.items.first()))
        assertEquals(1, second.sharedQuoteDepth(slices.first()))
        assertEquals(code, slices.first().fullCodeText)
        assertTrue(slices.drop(1).none { it.showCodeHeader || it.fullCodeText != null })
        val offset = source.indexOf("line 70")
        val item = preview.items[preview.indexAt(offset)]
        val local = item.localHighlight(StoryEditedTextRange(offset, offset + 7)).single()
        assertEquals("line 70", (item.block as MarkdownBlock.Code).content.substring(local))
    }

    /** 长段落中的裸网址与 `<br>` 不被分片切断，长任务列表项只在首段显示复选框。 */
    @Test
    fun longStorySlicesPreserveBareUrlsLineBreaksAndTaskCheckbox() {
        val url = "https://example.org/story"
        val paragraph = "甲".repeat(2_040) + "<br>" + url + "乙".repeat(30)
        val preview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, paragraph)) {}
        assertEquals(2, preview.items.size)
        val links = preview.items.flatMap { it.inlineContent.orEmpty() }
            .filterIsInstance<MarkdownInline.Link>()
        assertTrue(links.isNotEmpty())
        assertTrue(links.all { it.url == url })

        val longTask = "- [x] " + "丙".repeat(2_100)
        val taskPreview = StoryMarkdownContent.parse(StoryDraftSnapshot(1L, longTask)) {}
        assertEquals(2, taskPreview.items.size)
        val firstList = taskPreview.items[0].block as MarkdownBlock.ListBlock
        val secondList = taskPreview.items[1].block as MarkdownBlock.ListBlock
        assertEquals(true, firstList.items.single().checked)
        assertEquals(null, secondList.items.single().checked)
        assertEquals("", secondList.items.single().marker)
    }
}
