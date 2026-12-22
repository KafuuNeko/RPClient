package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.room.entity.FileEntity
import me.kafuuneko.rpclient.libs.room.entity.MessageImageEntity
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.model.MessageKey
import me.kafuuneko.rpclient.libs.room.model.MessageType
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证排版只解释当前模板的宏，附件身份与正文引用顺序无关。 */
class ImageCaptionTemplatesTest {
    private val mHash = "a".repeat(64)
    private val mLink = "![sea](rpclient://image/$mHash)"
    private val mTemplates = ImageCaptionTemplates(emptyMap())

    @Test
    fun duplicateReferencesShareOneEntryAndDoNotExpandCaption() {
        val image = CaptionSlot(hash = mHash, caption = "{{user}} at sunset")
        val text = mTemplates.render(381, "Alex", "$mLink and $mLink", listOf(image))
        assertEquals(
            "[Message ID: 381]\n[Image 1: {{user}} at sunset]\n\n[Image 1] and [Image 1]",
            text
        )
    }

    @Test
    fun mixedDeliveryPreservesRawReferenceAndOriginalNumbering() {
        val raw = CaptionSlot(mHash, null)
        val second = CaptionSlot("b".repeat(64), "Moon")
        val ref = "![](rpclient://image/${second.hash})"
        val text = mTemplates.render(10, "Alex", "$ref $mLink", listOf(raw, second))
        assertEquals("[Message ID: 10]\n[Image 2: Moon]\n\n[Image 2] $mLink", text)
    }

    /** 首图使用描述时，后续原图即使被反复引用或进入历史宏也不占用首图序号。 */
    @Test
    fun mixedReferencesKeepAttachmentNumbersInBlocksAndHistory() {
        val moon = CaptionSlot("b".repeat(64), "Moon")
        val content = "![](rpclient://image/${moon.hash}) $mLink and $mLink"
        val rendered =
            mTemplates.render(10, "Alex", content, listOf(moon, CaptionSlot(mHash, null)))
        val raw = LLMImageReference("sea", "image/png", 32, 32, 256, mHash, originalOrdinal = 2)

        // 原图只发送一次，两个引用均应指向第二个位置。
        val resolved = PromptLocalImageResolver.resolve(rendered, listOf(raw))
        val image = resolved.blocks.filterIsInstance<LLMContentBlock.Image>().single()
        assertEquals(raw.copy(originalOrdinal = null), image.reference)
        assertTrue(resolved.text.contains("[Image 1: Moon]"))
        assertEquals(2, resolved.text.split("[Image 2: sea]").size - 1)
        val history = PromptLocalImageResolver.replaceLocalImagesWithPlaceholders(
            content = rendered,
            imageHashes = PromptLocalImageResolver.hashesByPosition(listOf(raw)),
        )
        assertTrue(history.endsWith("[Image 1] [Image 2: sea] and [Image 2: sea]"))
    }

    @Test
    fun layoutMacrosAreScopedAndRequiredExactlyOnce() {
        val type = PromptType.ImageCaptionItem
        assertFalse(ImageCaptionTemplates.valid(type, "{{index}}"))
        assertFalse(ImageCaptionTemplates.valid(type, "{{index}} {{caption}} {{caption}}"))
        assertFalse(ImageCaptionTemplates.valid(type, "{{index}} {{caption}} {{items}}"))
        assertFalse(ImageCaptionTemplates.valid(type, "{{index}} {{caption}} {{"))
        assertTrue(ImageCaptionTemplates.valid(type, "{{speaker}} {{index}} {{caption}}"))
        assertTrue(ImageCaptionTemplates.valid(PromptType.ImageCaptionInjection, "{{items}}"))
        assertFalse(ImageCaptionTemplates.valid(PromptType.ImageCaptionPrompt, " "))
    }

    @Test
    fun disabledKeepsUserImagesButOnlyDescribesRoleImages() {
        val policy = PromptImagePolicy(false, false, null, mTemplates)
        val result = policy.project(
            listOf(message(1, "User", "Saved"), message(2, "Char")),
            emptyMap(),
            emptySet()
        )
        assertEquals(listOf(1L), result.originals.map { it.key.messageId })
        assertTrue(result.pending.isEmpty())
        assertTrue(result.layouts.getValue(2).render(mLink, "Alex").contains("Alt: sea"))
    }

    @Test
    fun historyFallsBackOnlyForUsersAndVisionCapableTargets() {
        val messages = listOf(
            message(1, "User"),
            message(2, "Char"),
            message(3, "User"),
            message(4, "User", "Manual")
        )
        val vision = PromptImagePolicy(true, true, 3, mTemplates)
        val first = vision.project(messages, emptyMap(), emptySet())
        assertEquals(listOf(1L), first.originals.map { it.key.messageId })
        assertEquals(listOf(2L, 3L), first.pending.map { it.image.messageId })
        assertTrue(first.layouts.getValue(4).render("", "User").contains("Manual"))
        // 当前图识别失败才允许回退，角色图即使标记回退也必须留在文字通道。
        val retry = vision.project(messages, emptyMap(), setOf("2", "3"))
        assertEquals(listOf(1L, 3L), retry.originals.map { it.key.messageId })
        val textOnly =
            PromptImagePolicy(true, false, 3, mTemplates).project(messages, emptyMap(), emptySet())
        assertTrue(textOnly.originals.isEmpty())
        assertEquals(listOf(1L, 2L, 3L), textOnly.pending.map { it.image.messageId })
    }

    private fun message(id: Long, source: String, caption: String = ""): MessageWithImages {
        val image = MessageImageEntity(MessageType.Single, id, 0, id.toString(), caption)
        return MessageWithImages(
            key = MessageKey(MessageType.Single, id),
            content = mLink,
            source = source,
            createTime = id,
            images = listOf(MessageImageWithFile(image, FileEntity(image.imageUuid, mHash))),
        )
    }
}
