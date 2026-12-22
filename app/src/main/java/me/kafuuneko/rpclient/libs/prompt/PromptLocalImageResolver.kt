package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.media.MarkdownImageTarget
import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.utils.MarkdownParser

/**
 * 单条消息将本地 Markdown 图片引用展开后的多模态内容快照。
 *
 * @property blocks 按阅读顺序组织的多模态块（未引用附件前置，正文引用的附件原位插入）。
 * @property text 仅保留文本块的投影，与 [me.kafuuneko.rpclient.libs.llm.model.messageWithBlocks] 计算口径一致。
 * @property hasInlineImages 是否有至少一张本条消息附件通过正文引用原位插入。
 */
internal data class ResolvedPromptImageContent(
    val blocks: List<LLMContentBlock>,
    val text: String,
    val hasInlineImages: Boolean,
)

/**
 * 将消息正文中的本地图片引用 `![alt](rpclient://image/<sha256>)` 转换为大模型可理解的多模态块或占位符。
 *
 * 规则：
 * - 严格限定在当前单条消息自身附件范围内匹配，不读取其他消息或仓库的任意文件；
 * - 多模态通道中，未被引用的附件保持前置，被引用的附件在其首次出现位置原位切分并插入 [LLMContentBlock.Image]；
 * - 同一消息重复引用同一附件时，首次附带编号锚点 `[Image n]`，后续仅输出回指占位符而不重复发送图片；
 * - 未命中本条消息附件的失效引用统一替换为 `[Image unavailable]`（保留可选 alt），避免暴露 64 位十六进制哈希；
 * - 围栏代码块、行内代码与在线 `http(s)` 图片语法保持原样不改写。
 */
internal object PromptLocalImageResolver {
    private const val LOCAL_IMAGE_URI_PREFIX = "rpclient://image/"

    /**
     * 将单条消息正文与本条消息附件组装为交错的多模态 [LLMContentBlock] 列表。
     *
     * @param content 已完成思考块清理与正则处理的消息正文。
     * @param images 当前单条消息拥有的有序已准备图片附件。
     * @return 展开后的有序多模态块及对应纯文本投影。
     */
    fun resolve(
        content: String,
        images: List<LLMImageReference>,
    ): ResolvedPromptImageContent {
        // 绝大多数消息不含本地图片引用，走零扫描快路径保持原有结构。
        if (!mayContainLocalImageUri(content)) {
            return defaultResult(content = content, images = images)
        }
        val localSpans = findLocalImageSpans(content)
        if (localSpans.isEmpty()) {
            return defaultResult(content = content, images = images)
        }

        // 建立当前消息附件的 sha256 -> 附件下标映射，并统计各附件在正文中的引用次数。
        val attachmentIndexByHash = buildMap {
            images.forEachIndexed { index, reference ->
                val normalized = reference.hash?.trim()?.lowercase()
                if (normalized != null && MarkdownImageUri.isValidSha256(normalized)) {
                    putIfAbsent(normalized, index)
                }
            }
        }
        val refCountByAttachment = mutableMapOf<Int, Int>()
        localSpans.forEach { span ->
            val attachmentIndex = attachmentIndexByHash[span.sha256] ?: return@forEach
            refCountByAttachment[attachmentIndex] = (refCountByAttachment[attachmentIndex] ?: 0) + 1
        }

        // 全原图消息按发送顺序编号，混发时保留描述区已占用的附件位置。
        val blocks = mutableListOf<LLMContentBlock>()
        val sentOrdinalByAttachment = mutableMapOf<Int, Int>()
        var nextOrdinal = 1
        images.forEachIndexed { index, reference ->
            if (index !in refCountByAttachment) {
                blocks += reference.asImageBlock()
                sentOrdinalByAttachment[index] = reference.originalOrdinal ?: nextOrdinal
                nextOrdinal += 1
            }
        }

        // 逐个处理正文中的本地引用区间：首次命中原位插图，重复引用回指编号，未命中输出失效占位。
        val textBuffer = StringBuilder()
        var cursor = 0
        var trimLeadingAfterImage = false
        var hasInlineImages = false

        fun appendPlainSlice(raw: String) {
            if (raw.isEmpty()) return
            val slice = if (trimLeadingAfterImage) raw.trimStart(' ', '\t', '\r', '\n') else raw
            if (slice.isNotEmpty()) {
                textBuffer.append(slice)
                trimLeadingAfterImage = false
            }
        }

        fun flushTextBeforeImage() {
            val cleaned = textBuffer.toString().trimEnd(' ', '\t', '\r', '\n')
            textBuffer.clear()
            if (cleaned.isNotEmpty()) {
                blocks += LLMContentBlock.Text(cleaned)
            }
        }

        localSpans.forEach { span ->
            appendPlainSlice(content.substring(cursor, span.start))
            cursor = span.endExclusive
            val attachmentIndex = attachmentIndexByHash[span.sha256]
            if (attachmentIndex == null) {
                textBuffer.append(formatUnavailablePlaceholder(span.alt))
                trimLeadingAfterImage = false
                return@forEach
            }
            val existingOrdinal = sentOrdinalByAttachment[attachmentIndex]
            if (existingOrdinal != null) {
                // 同一附件已在前文发送过，后续引用只保留编号占位，避免重复上传与额外 Token 开销。
                textBuffer.append(formatImagePlaceholder(ordinal = existingOrdinal, alt = span.alt))
                trimLeadingAfterImage = false
                return@forEach
            }
            val ordinal = images[attachmentIndex].originalOrdinal ?: nextOrdinal
            nextOrdinal += 1
            sentOrdinalByAttachment[attachmentIndex] = ordinal
            val cleanAlt = sanitizeAlt(span.alt)
            val isReferencedMultipleTimes = (refCountByAttachment[attachmentIndex] ?: 0) > 1
            if (cleanAlt.isNotEmpty() || isReferencedMultipleTimes || images[attachmentIndex].originalOrdinal != null) {
                textBuffer.append(formatImagePlaceholder(ordinal = ordinal, alt = cleanAlt))
            }
            flushTextBeforeImage()
            blocks += images[attachmentIndex].asImageBlock()
            hasInlineImages = true
            trimLeadingAfterImage = true
        }

        // 收尾剩余正文；若全为图片块且无剩余文字，则不附加空白文本块。
        appendPlainSlice(content.substring(cursor))
        val trailing = textBuffer.toString()
        if (trailing.isNotBlank()) {
            blocks += LLMContentBlock.Text(trailing)
        }
        val finalBlocks = blocks.ifEmpty { listOf(LLMContentBlock.Text("")) }
        val projectedText = finalBlocks.filterIsInstance<LLMContentBlock.Text>()
            .joinToString("\n\n") { block -> block.text }
        return ResolvedPromptImageContent(
            blocks = finalBlocks,
            text = projectedText,
            hasInlineImages = hasInlineImages,
        )
    }

    /** 序号只用于当前正文排版，不能改变 Agent 后续按资源去重的结果。 */
    private fun LLMImageReference.asImageBlock(): LLMContentBlock.Image =
        LLMContentBlock.Image(if (originalOrdinal == null) this else copy(originalOrdinal = null))

    /**
     * 为纯文本宏保留与多模态请求一致的附件位置，描述占用的位置不再匹配原图。
     *
     * @param images 当前消息待发送的原图。
     * @return 按附件序号排列的哈希，描述位置留空。
     */
    internal fun hashesByPosition(images: List<LLMImageReference>): List<String?> {
        if (images.isEmpty()) return emptyList()
        val size = images.last().originalOrdinal ?: images.size
        val hashes = MutableList<String?>(size) { null }
        images.forEachIndexed { index, image ->
            hashes[(image.originalOrdinal ?: (index + 1)) - 1] = image.hash
        }
        return hashes
    }

    /**
     * 在不支持图片块的纯文本通道（如 `{{history}}` 宏或 Agent 读历史工具）中，将本地引用替换为紧凑占位符。
     *
     * @param content 原始消息正文。
     * @param imageHashes 当前单条消息附件按顺序排列的 SHA-256 哈希列表。
     * @return 替换完成后的纯文本；不含本地引用时原样返回。
     */
    fun replaceLocalImagesWithPlaceholders(
        content: String,
        imageHashes: List<String?>,
    ): String {
        if (!mayContainLocalImageUri(content)) return content
        val localSpans = findLocalImageSpans(content)
        if (localSpans.isEmpty()) return content

        // 按附件顺序建立 1-based 序号索引，只匹配当前消息自身拥有的有效哈希。
        val ordinalByHash = buildMap {
            imageHashes.forEachIndexed { index, hash ->
                val normalized = hash?.trim()?.lowercase()
                if (normalized != null && MarkdownImageUri.isValidSha256(normalized)) {
                    putIfAbsent(normalized, index + 1)
                }
            }
        }
        return buildString(content.length) {
            var cursor = 0
            localSpans.forEach { span ->
                append(content, cursor, span.start)
                val ordinal = ordinalByHash[span.sha256]
                if (ordinal != null) {
                    append(formatImagePlaceholder(ordinal = ordinal, alt = span.alt))
                } else {
                    append(formatUnavailablePlaceholder(span.alt))
                }
                cursor = span.endExclusive
            }
            append(content, cursor, content.length)
        }
    }

    /** 无本地引用时复用默认前置附件布局。 */
    private fun defaultResult(
        content: String,
        images: List<LLMImageReference>,
    ): ResolvedPromptImageContent {
        // 没有行内引用时附件统一前置，纯图消息不额外生成空文本块。
        val blocks: List<LLMContentBlock> = if (images.isEmpty()) {
            listOf(LLMContentBlock.Text(content))
        } else {
            buildList(images.size + 1) {
                images.forEach { reference -> add(reference.asImageBlock()) }
                if (content.isNotBlank()) {
                    add(LLMContentBlock.Text(content))
                }
            }
        }
        return ResolvedPromptImageContent(
            blocks = blocks,
            text = if (images.isEmpty()) content else content.takeIf { it.isNotBlank() }.orEmpty(),
            hasInlineImages = false,
        )
    }

    /** 仅提取指向本地 `rpclient://image/<sha256>` 的有效图片区间，自动忽略在线图片与代码块。 */
    internal fun findLocalImageSpans(content: String): List<LocalImageSpan> {
        return MarkdownParser.findImageSpans(content).mapNotNull { span ->
            val target = MarkdownImageUri.parse(span.destination) as? MarkdownImageTarget.LocalHash
                ?: return@mapNotNull null
            LocalImageSpan(
                start = span.start,
                endExclusive = span.endExclusive,
                alt = span.alt,
                sha256 = target.sha256,
            )
        }
    }

    private fun mayContainLocalImageUri(content: String): Boolean =
        content.contains(LOCAL_IMAGE_URI_PREFIX, ignoreCase = true)

    private fun formatImagePlaceholder(ordinal: Int, alt: String): String {
        val cleanAlt = sanitizeAlt(alt)
        return if (cleanAlt.isNotEmpty()) "[Image $ordinal: $cleanAlt]" else "[Image $ordinal]"
    }

    private fun formatUnavailablePlaceholder(alt: String): String {
        val cleanAlt = sanitizeAlt(alt)
        return if (cleanAlt.isNotEmpty()) "[Image unavailable: $cleanAlt]" else "[Image unavailable]"
    }

    private fun sanitizeAlt(alt: String): String =
        alt.replace('\r', ' ').replace('\n', ' ').trim()

    internal data class LocalImageSpan(
        val start: Int,
        val endExclusive: Int,
        val alt: String,
        val sha256: String,
    )
}
