package me.kafuuneko.rpclient.libs.media

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.model.MessageContentPart
import me.kafuuneko.rpclient.ui.message.AdaptiveImageLayout
import me.kafuuneko.rpclient.utils.MarkdownBlock
import me.kafuuneko.rpclient.utils.MarkdownInline
import me.kafuuneko.rpclient.utils.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 覆盖 Markdown 图片 URI 安全解析规则与自适应单图尺寸钳制算法。 */
class MarkdownImageUriAndLayoutTest {
    @Test
    fun parsesValidLocalHashAndHttpUrlsWhileRejectingUnsafeSchemes() {
        val upperHash = "ABCDEF0123456789".repeat(4)
        val lowerHash = upperHash.lowercase()

        assertEquals(
            MarkdownImageTarget.LocalHash(lowerHash),
            MarkdownImageUri.parse("RPCLIENT://IMAGE/$upperHash"),
        )
        assertEquals(
            MarkdownImageTarget.RemoteUrl("https://example.com/a%20b.png"),
            MarkdownImageUri.parse("<https://example.com/a%20b.png>"),
        )
        assertEquals(
            MarkdownImageTarget.RemoteUrl("http://192.168.1.2:8080/pic.webp"),
            MarkdownImageUri.parse("http://192.168.1.2:8080/pic.webp"),
        )
        assertEquals(
            "![立绘](rpclient://image/$lowerHash)",
            MarkdownImageUri.formatMarkdown(MarkdownImageTarget.LocalHash(lowerHash), alt = "立绘"),
        )

        // 严格拒绝本地路径、非 64 位哈希、非 HTTP 协议与路径穿越。
        val invalidTargets = listOf(
            "",
            "   ",
            "file:///data/data/me.kafuuneko.rpclient/files/secret",
            "content://media/external/images/media/1",
            "javascript:alert(1)",
            "data:image/png;base64,iVBORw0KGgo=",
            "::image/$lowerHash",
            "rpclient://image/not-a-sha256",
            "rpclient://image/${lowerHash}0",
            "rpclient://image/$lowerHash/../other",
            "relative/path.png",
        )
        invalidTargets.forEach { raw ->
            assertNull("Expected invalid target to be rejected: $raw", MarkdownImageUri.parse(raw))
        }
    }

    /** 复制后再次解析时，不成对的括号和说明末尾的反斜杠都不能改变图片边界。 */
    @Test
    fun copiedImageRoundTripsEscapedAltAndUnbalancedDestinations() {
        val alt = "a\\[b]\rc\nd\\"
        val expectedAlt = "a\\[b] c d\\"
        for (suffix in listOf("a(b.png", "a)b.png", "a.png?q=x\\)y")) {
            val url = "https://example.com/$suffix"
            val target = MarkdownImageTarget.RemoteUrl(url)
            val markdown = MarkdownImageUri.formatMarkdown(target = target, alt = alt)
            // 独立图片必须完整占据一行，行内图片不能吃掉后面的普通文本。
            val block = MarkdownParser.parseBlocks(markdown).single() as MarkdownBlock.Image
            assertEquals(expectedAlt, block.alt)
            assertEquals(target, MarkdownImageUri.parse(block.destination))
            assertEquals(
                listOf(MarkdownInline.Image(expectedAlt, url), MarkdownInline.Text("after")),
                MarkdownParser.parseInline(markdown + "after"),
            )
        }
    }

    @Test
    fun adaptiveSingleImagePreservesPortraitRatioAndFlagsLongScreenshots() {
        val maxWidth = 280.dp

        // 3:4 竖图与 9:16 竖屏在安全比例内完整展示，不裁切、不显示长图角标。
        val portrait3x4 = AdaptiveImageLayout.calculateSingle(
            size = MessageImageSize(width = 1200, height = 1600),
            maxWidth = maxWidth,
        )
        assertEquals(225f, portrait3x4.width.value, 0.5f)
        assertEquals(300f, portrait3x4.height.value, 0.5f)
        assertFalse(portrait3x4.isVerticallyCropped)
        assertFalse(portrait3x4.isLongPortrait)

        val portrait9x16 = AdaptiveImageLayout.calculateSingle(
            size = MessageImageSize(width = 1080, height = 1920),
            maxWidth = maxWidth,
        )
        assertEquals(168.75f, portrait9x16.width.value, 0.5f)
        assertEquals(300f, portrait9x16.height.value, 0.5f)
        assertFalse(portrait9x16.isVerticallyCropped)
        assertFalse(portrait9x16.isLongPortrait)

        // 9:20 全面屏与 1:4 长截图钳制至最小比例，启用顶部对齐与长图角标。
        val longScreenshot = AdaptiveImageLayout.calculateSingle(
            size = MessageImageSize(width = 1080, height = 4320),
            maxWidth = maxWidth,
        )
        assertEquals(168.75f, longScreenshot.width.value, 0.5f)
        assertEquals(300f, longScreenshot.height.value, 0.5f)
        assertTrue(longScreenshot.isVerticallyCropped)
        assertTrue(longScreenshot.isLongPortrait)

        // 16:9 横图与 1:1 方图各自按合理上限完整呈现。
        val landscape16x9 = AdaptiveImageLayout.calculateSingle(
            size = MessageImageSize(width = 1920, height = 1080),
            maxWidth = maxWidth,
        )
        assertEquals(280f, landscape16x9.width.value, 0.5f)
        assertEquals(157.5f, landscape16x9.height.value, 0.5f)
        assertFalse(landscape16x9.isVerticallyCropped)

        val square = AdaptiveImageLayout.calculateSingle(
            size = MessageImageSize(width = 1000, height = 1000),
            maxWidth = maxWidth,
        )
        assertEquals(248f, square.width.value, 0.5f)
        assertEquals(248f, square.height.value, 0.5f)

        // 3:1 超宽全景图钳制至最大宽高比，保持高度可读。
        val panorama = AdaptiveImageLayout.calculateSingle(
            size = MessageImageSize(width = 3000, height = 1000),
            maxWidth = maxWidth,
        )
        assertEquals(280f, panorama.width.value, 0.5f)
        assertEquals(
            280f / AdaptiveImageLayout.MAX_SINGLE_ASPECT_RATIO,
            panorama.height.value,
            0.5f
        )
        assertFalse(panorama.isVerticallyCropped)
        assertFalse(panorama.isLongPortrait)
    }

    /** 表格里的小图不放大，横图受列宽限制，竖图受单图高度限制，两者都不裁切。 */
    @Test
    fun tableImagesOnlyShrinkToFitAvailableSpace() {
        fun layout(width: Int, height: Int) = AdaptiveImageLayout.tableImageSize(
            size = MessageImageSize(width, height),
            maxWidth = 200.dp,
        )

        assertEquals(DpSize(32.dp, 16.dp), layout(32, 16))
        assertEquals(DpSize(200.dp, 50.dp), layout(800, 200))
        assertEquals(DpSize(60.dp, 300.dp), layout(120, 600))
    }

    @Test
    fun rewritesDraftHashesToCommittedHashesWithoutTouchingUnrelatedText() {
        val draftHash = "1".repeat(64)
        val finalHash = "2".repeat(64)
        val untouchedHash = "3".repeat(64)
        val source =
            "前文\n![](RPCLIENT://IMAGE/${draftHash.uppercase()})\n![](rpclient://image/$untouchedHash)\n![net](https://example.com/a.png)"

        val rewritten = MarkdownImageUri.rewriteLocalHashes(
            content = source,
            hashReplacements = mapOf(draftHash to finalHash),
        )

        assertEquals(
            "前文\n![](rpclient://image/$finalHash)\n![](rpclient://image/$untouchedHash)\n![net](https://example.com/a.png)",
            rewritten,
        )
    }

    @Test
    fun extractsOnlyRenderedMarkdownLocalHashesAndIgnoresCodeAndThinkBlocks() {
        val blockHash = "a".repeat(64)
        val inlineHash = "b".repeat(64)
        val codeHash = "c".repeat(64)
        val thinkHash = "d".repeat(64)
        val parts = listOf(
            MessageContentPart.Think(
                id = "t1",
                content = "![](rpclient://image/$thinkHash)",
                isComplete = true,
            ),
            MessageContentPart.Text(
                content = """
                    ![](rpclient://image/$blockHash)

                    行内 ![说明](rpclient://image/$inlineHash) 和 `![](rpclient://image/$codeHash)`

                    ```markdown
                    ![](rpclient://image/$codeHash)
                    ```
                """.trimIndent(),
            ),
        )

        val referenced = MarkdownImageUri.extractReferencedLocalHashes(parts)

        assertEquals(setOf(blockHash, inlineHash), referenced)
    }

    @Test
    fun indexesOnlyCurrentMessageAttachmentsByNormalizedSha256() {
        val hashA = "a".repeat(64)
        val hashB = "b".repeat(64)
        val unrelatedHash = "c".repeat(64)

        val index = MarkdownImageUri.indexMessageLocalImages(
            imageUuids = listOf("uuid-1", "uuid-2", "uuid-3", "uuid-4"),
            imageHashes = mapOf(
                "uuid-1" to hashA.uppercase(),
                "uuid-2" to hashA,
                "uuid-3" to "invalid-hash",
                "uuid-4" to hashB,
                "uuid-other-message" to unrelatedHash,
            ),
        )

        assertEquals(mapOf(hashA to "uuid-1", hashB to "uuid-4"), index)
        assertNull(index[unrelatedHash])
    }

    /** 折叠图片仍占用附件，代码示例不能隐藏附件。 */
    @Test
    fun collectsOnlyRenderedDetailsImages() {
        val hash = "a".repeat(64)
        val codeHash = "b".repeat(64)
        val source =
            "<details><details>![img](rpclient://image/$hash)\n```\n![](rpclient://image/$codeHash)\n```\n</details></details>"
        assertEquals(
            setOf(hash),
            MarkdownImageUri.extractReferencedLocalHashes(listOf(MessageContentPart.Text(source)))
        )
    }

    /** 表头和嵌套样式中的图片参与附件去重，行内代码、截掉的列与分段文本保留附件。 */
    @Test
    fun tableHidesOnlyImagesActuallyRenderedInsideTheGrid() {
        val headerHash = "a".repeat(64)
        val bodyHash = "b".repeat(64)
        val ignoredHash = "c".repeat(64)
        val header = "|![表头](rpclient://image/$headerHash)|名称|\n|---|---|\n"
        val body = "|**![](rpclient://image/$bodyHash)**|`![](rpclient://image/$ignoredHash)`|" +
            "![](rpclient://image/$ignoredHash)|"

        // 进入分段模式后整张表格仅展示替代文字，附件区接管所有本地图片。
        assertEquals(
            setOf(headerHash, bodyHash),
            MarkdownImageUri.extractReferencedLocalHashes(listOf(MessageContentPart.Text(header + body))),
        )
        val longTable = header + body + "\n|" + "甲".repeat(70_000) + "|"
        val segmented = listOf(MessageContentPart.Text(longTable))
        assertTrue(MarkdownImageUri.extractReferencedLocalHashes(segmented).isEmpty())
    }

    /** 网格按真实图片数量限制加载，行内代码和转义的图片语法不占用额度。 */
    @Test
    fun tableImageLimitCountsOnlyRenderedImages() {
        val hash = "a".repeat(64)
        val image = "![](rpclient://image/$hash)"
        val header = "|图片|示例|\n|---|---|\n"
        val row = "|**$image**|`$image` \\$image|\n"
        val table = header + row.repeat(24)
        assertEquals(
            setOf(hash),
            MarkdownImageUri.extractReferencedLocalHashes(listOf(MessageContentPart.Text(table)))
        )
        // 超出图片额度后整表回退到文本展示，原附件需要保留。
        val overflow = listOf(MessageContentPart.Text(table + row))
        assertTrue(MarkdownImageUri.extractReferencedLocalHashes(overflow).isEmpty())
    }
}
