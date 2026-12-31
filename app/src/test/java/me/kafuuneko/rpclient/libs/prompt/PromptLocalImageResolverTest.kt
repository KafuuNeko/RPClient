package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.PromptTokenizerStrategy
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.request.PromptPostProcessingNames
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizer
import me.kafuuneko.rpclient.libs.prompt.summary.RawSummaryHistoryMessage
import me.kafuuneko.rpclient.libs.prompt.summary.buildRawSummaryMessages
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 覆盖本地 Markdown 图片引用在提交 LLM 前的原位多模态展开、回指占位与纯文本降级规则。 */
class PromptLocalImageResolverTest {
    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val foreignHash = "f".repeat(64)

    private val incrementalTokenizer = object : PromptTokenizer {
        override val name = "test-incremental"
        override val strategy = PromptTokenizerStrategy.Estimated
        override val supportsIncrementalMessageCounting = true
        override fun countText(text: String) = text.length
    }

    private fun image(uuid: String, hash: String? = null) = LLMImageReference(
        uuid = uuid,
        mimeType = "image/png",
        width = 800,
        height = 1200,
        byteCount = 2048,
        hash = hash,
    )

    @Test
    fun interleavesMatchedLocalImageDirectlyAtReferencePosition() {
        val imgA = image(uuid = "u1", hash = hashA)

        val resolved = PromptLocalImageResolver.resolve(
            content = "看这张图：\n![](rpclient://image/$hashA)\n你觉得怎么样？",
            images = listOf(imgA),
        )

        assertTrue(resolved.hasInlineImages)
        assertEquals(
            listOf(
                LLMContentBlock.Text("看这张图："),
                LLMContentBlock.Image(imgA),
                LLMContentBlock.Text("你觉得怎么样？"),
            ),
            resolved.blocks,
        )
        assertEquals("看这张图：\n\n你觉得怎么样？", resolved.text)
    }

    @Test
    fun pureLocalImageReferenceProducesOnlyImageBlockWithNoRedundantText() {
        val imgA = image(uuid = "u1", hash = hashA)

        val resolved = PromptLocalImageResolver.resolve(
            content = "![](RPCLIENT://IMAGE/${hashA.uppercase()})",
            images = listOf(imgA),
        )

        assertTrue(resolved.hasInlineImages)
        assertEquals(listOf(LLMContentBlock.Image(imgA)), resolved.blocks)
        assertEquals("", resolved.text)
    }

    @Test
    fun preservesAltCaptionAndPlacesUnreferencedAttachmentsFirst() {
        val imgA = image(uuid = "u1", hash = hashA)
        val imgB = image(uuid = "u2", hash = hashB)

        val resolved = PromptLocalImageResolver.resolve(
            content = "重点看这张局部：\n![角色立绘](rpclient://image/$hashB)\n表情细节如何？",
            images = listOf(imgA, imgB),
        )

        assertTrue(resolved.hasInlineImages)
        assertEquals(
            listOf(
                LLMContentBlock.Image(imgA),
                LLMContentBlock.Text("重点看这张局部：\n[Image 2: 角色立绘]"),
                LLMContentBlock.Image(imgB),
                LLMContentBlock.Text("表情细节如何？"),
            ),
            resolved.blocks,
        )
    }

    @Test
    fun deduplicatesRepeatedImageReferencesIntoNumberedAnchorAndBackReference() {
        val imgA = image(uuid = "u1", hash = hashA)

        val resolved = PromptLocalImageResolver.resolve(
            content = "先看这里：\n![](rpclient://image/$hashA)\n再回看前面：\n![](rpclient://image/$hashA)",
            images = listOf(imgA),
        )

        assertEquals(
            listOf(
                LLMContentBlock.Text("先看这里：\n[Image 1]"),
                LLMContentBlock.Image(imgA),
                LLMContentBlock.Text("再回看前面：\n[Image 1]"),
            ),
            resolved.blocks,
        )
        assertEquals(1, resolved.blocks.count { it is LLMContentBlock.Image })
    }

    @Test
    fun replacesUnmatchedForeignLocalReferencesWithUnavailablePlaceholders() {
        val imgA = image(uuid = "u1", hash = hashA)

        val resolved = PromptLocalImageResolver.resolve(
            content = "旧图 ![](rpclient://image/$foreignHash) 与 ![草稿](rpclient://image/$foreignHash)",
            images = listOf(imgA),
        )

        assertFalse(resolved.hasInlineImages)
        assertEquals(
            listOf(
                LLMContentBlock.Image(imgA),
                LLMContentBlock.Text("旧图 [Image unavailable] 与 [Image unavailable: 草稿]"),
            ),
            resolved.blocks,
        )
        assertFalse(resolved.text.contains("rpclient://image/"))
    }

    @Test
    fun preservesCodeBlocksInlineCodeEscapedSyntaxAndOnlineUrls() {
        val imgA = image(uuid = "u1", hash = hashA)
        val content = """
            行内代码 `![](rpclient://image/$hashA)` 与转义 \![无图](rpclient://image/$hashA)
            在线图 ![网图](https://example.com/pic.png)

            ```markdown
            ![](rpclient://image/$hashA)
            ```
        """.trimIndent()

        val resolved = PromptLocalImageResolver.resolve(content = content, images = listOf(imgA))

        assertFalse(resolved.hasInlineImages)
        assertEquals(
            listOf(
                LLMContentBlock.Image(imgA),
                LLMContentBlock.Text(content),
            ),
            resolved.blocks,
        )
    }

    /** 引用中的示例保持原样，离开内层引用后只展开真实图片，原文偏移包含引用标记和换行。 */
    @Test
    fun quotedCodeDoesNotConsumeAttachmentOrHideLaterReferences() {
        val attachment = image(uuid = "u1", hash = hashA)
        val reference = "![](rpclient://image/$hashA)"
        val sample = "> ~~~md\r\n> $reference\r\n> ~~~~\r\n" +
            "> > ```md\r\n> > $reference\r\n> > ````\r\n" +
            "> > ~~~\r\n> > $reference"
        val prefix = "$sample\r\n> 实图："
        val content = prefix + reference + "\r\n后文"

        // 末尾未闭合的内层围栏不得吞掉外层图片，也不能让示例抢占首次发送的位置。
        val result = PromptLocalImageResolver.resolve(content, listOf(attachment))
        assertEquals(
            listOf(
                LLMContentBlock.Text(prefix),
                LLMContentBlock.Image(attachment),
                LLMContentBlock.Text("后文"),
            ),
            result.blocks,
        )
        assertEquals(
            "$prefix[Image 1]\r\n后文",
            PromptLocalImageResolver.replaceLocalImagesWithPlaceholders(content, listOf(hashA)),
        )
    }

    @Test
    fun finalizerInterleavesImagesAndSanitizesBrokenRefsInAllModesAndIncrementalPath() {
        val imgA = image(uuid = "u1", hash = hashA)
        val finalizer = PromptRequestFinalizer { incrementalTokenizer }

        // 无附件增量快速路径也必须把失效的本地引用替换为占位符，防止泄露 64 位哈希。
        val incremental = finalizer.finalize(
            drafts = listOf(
                PromptMessageDraft(
                    role = LLMMessageRole.User,
                    content = "看看 ![旧图](rpclient://image/$foreignHash)",
                    source = PromptSource(PromptSourceKind.ChatHistory, referenceId = 1L),
                    retentionPriority = 1,
                    canDrop = false,
                ),
            ),
            provider = null,
            model = "test",
            options = LLMGenerationOptions(),
            includeReasoningInContent = false,
            maxContextTokens = 4096,
            maxResponseTokens = 256,
            postProcessingMode = PromptPostProcessingMode.None,
            strictPromptPlaceholder = "start",
        )
        assertEquals(
            "看看 [Image unavailable: 旧图]",
            incremental.request.messages.single().content
        )
        assertEquals(
            incremental.request.messages.map { it.content },
            incremental.inspection.items.map { it.content },
        )

        // 带附件路径在所有后处理模式下均保持图文交错并维持请求与检查器一致。
        PromptPostProcessingMode.entries.forEach { mode ->
            val result = finalizer.finalize(
                drafts = listOf(
                    PromptMessageDraft(
                        role = LLMMessageRole.User,
                        content = "前文\n![](rpclient://image/$hashA)\n后文",
                        source = PromptSource(PromptSourceKind.ChatHistory, referenceId = 2L),
                        retentionPriority = 2,
                        canDrop = false,
                        images = listOf(imgA),
                    ),
                ),
                provider = null,
                model = "test",
                options = LLMGenerationOptions(),
                includeReasoningInContent = false,
                maxContextTokens = 100_000,
                maxResponseTokens = 256,
                postProcessingMode = mode,
                strictPromptPlaceholder = "start",
                postProcessingNames = PromptPostProcessingNames("User", "Character"),
            )
            val blocks = result.request.messages.flatMap { it.contentBlocks }
            val imageIndex = blocks.indexOfFirst { it is LLMContentBlock.Image }
            assertTrue(imageIndex > 0)
            assertTrue(
                blocks.subList(0, imageIndex)
                    .any { it is LLMContentBlock.Text && "前文" in it.text },
            )
            assertTrue(
                blocks.subList(imageIndex + 1, blocks.size)
                    .any { it is LLMContentBlock.Text && "后文" in it.text },
            )
            assertFalse(result.request.messages.any { "rpclient://image/" in it.content })
            assertFalse(result.inspection.items.any { "rpclient://image/" in it.content })
            assertEquals(
                incrementalTokenizer.countMessages(result.request.messages),
                result.inspection.finalTokenCount,
            )
            if (mode != PromptPostProcessingMode.SingleUserMessage) {
                assertEquals(
                    result.request.messages.map { it.content },
                    result.inspection.items.map { it.content },
                )
            }
        }
    }

    @Test
    fun rawSummaryAndFormattedHistoryResolveLocalImageReferencesCleanly() {
        val imgA = image(uuid = "u1", hash = hashA)
        val summaryMessages = buildRawSummaryMessages(
            templates = PromptTemplateSnapshot.defaults(),
            instruction = "Summarize",
            existingSummary = "",
            history = listOf(
                RawSummaryHistoryMessage(
                    speakerName = "Alice",
                    content = "看这张：\n![](rpclient://image/$hashA)\n好看",
                    images = listOf(imgA),
                ),
            ),
        )
        val summaryBlocks = summaryMessages.last().contentBlocks
        val imgIndex = summaryBlocks.indexOfFirst { it is LLMContentBlock.Image }
        assertTrue(imgIndex > 0)
        assertTrue(
            summaryBlocks.subList(0, imgIndex)
                .any { it is LLMContentBlock.Text && "Alice: 看这张：" in it.text },
        )
        assertTrue(
            summaryBlocks.subList(imgIndex + 1, summaryBlocks.size)
                .any { it is LLMContentBlock.Text && "好看" in it.text },
        )
        assertFalse(summaryMessages.any { "rpclient://image/" in it.content })

        val formattedHistory = FormattedHistoryBuilder().build(
            messages = listOf(
                ChatMessage(
                    id = 10L,
                    sessionId = 1L,
                    source = ChatMessage.Source.User,
                    content = "看 ![立绘](rpclient://image/$hashA) 和 ![](rpclient://image/$foreignHash)",
                    createTime = 1_000L,
                ),
            ),
            userName = "Alex",
            characterName = "Alice",
            imageCounts = mapOf(10L to 1),
            messageImageHashes = mapOf(10L to listOf(hashA)),
        )
        assertEquals(
            "Alex: 看 [Image 1: 立绘] 和 [Image unavailable] [Images: 1]",
            formattedHistory
        )
    }
}
