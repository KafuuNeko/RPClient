package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.prompt.preset.PromptType

/** 识图指令按原文发送。排版模板分别只解释自身的宏，插入的文字不再展开。 */
class ImageCaptionTemplates(private val mValues: Map<PromptType, String>) {
    val instruction: String get() = value(PromptType.ImageCaptionPrompt)

    private fun value(type: PromptType) = mValues[type] ?: type.defaultValue

    /**
     * 按原附件位置编号，只解释排版模板中的宏。
     *
     * @param messageId 原始消息 ID，供注入模板按需展示。
     * @param speaker 本条消息的发言人。
     * @param content 完成正则处理的正文。
     * @param images 按附件位置排列，直接发送原图的位置不生成描述条目。
     * @return 包含描述区与正文引用的消息文本。
     */
    fun render(
        messageId: Long,
        speaker: String,
        content: String,
        images: List<CaptionSlot>
    ): String {
        if (images.none { it.caption != null }) return content
        val spans = PromptLocalImageResolver.findLocalImageSpans(content)
        val items = images.mapIndexedNotNull { index, slot ->
            val caption = slot.caption ?: return@mapIndexedNotNull null
            val description = caption.ifBlank {
                val alt = spans.firstOrNull { it.sha256 == slot.hash && it.alt.isNotBlank() }?.alt
                if (alt == null) "No description available" else "Alt: $alt"
            }
            expand(
                PromptType.ImageCaptionItem,
                mapOf(
                    "speaker" to speaker,
                    "index" to (index + 1).toString(),
                    "caption" to description
                ),
            )
        }
        // 描述区只渲染一次，空正文的角色图片仍保留完整的消息身份。
        val header = expand(
            PromptType.ImageCaptionInjection,
            mapOf(
                "speaker" to speaker,
                "message_id" to messageId.toString(),
                "items" to items.joinToString("\n")
            ),
        )
        val body = renderReferences(content, speaker, images, spans)
        return if (body.isBlank()) header else "$header\n\n$body"
    }

    /** 同哈希引用固定指向第一个附件。原图引用留给现有的多模态处理器。 */
    private fun renderReferences(
        content: String,
        speaker: String,
        images: List<CaptionSlot>,
        spans: List<PromptLocalImageResolver.LocalImageSpan>,
    ): String = buildString {
        // 仅消费有文字描述的引用，其余原文范围留给多模态组装。
        var cursor = 0
        for (span in spans) {
            val index = images.indexOfFirst { it.hash == span.sha256 }
            if (index < 0 || images[index].caption == null) continue
            append(content, cursor, span.start)
            val fields =
                mapOf("speaker" to speaker, "index" to (index + 1).toString(), "alt" to span.alt)
            append(expand(PromptType.ImageReferenceFormat, fields))
            cursor = span.endExclusive
        }
        append(content, cursor, content.length)
    }

    /** 识图结果或手写说明里的本地 URI 不能在最终组装时重新绑定其他原图。 */
    private fun expand(type: PromptType, fields: Map<String, String>): String {
        val text = token.replace(value(type)) { fields.getValue(it.groupValues[1]) }
        return localImageUri.replace(text, "[Image unavailable]")
    }

    companion object {
        private val localImageUri = Regex("rpclient://image/[0-9a-f]{64}", RegexOption.IGNORE_CASE)
        private val token = Regex("""\{\{([^{}]+)\}\}""")
        private val required = mapOf(
            PromptType.ImageCaptionInjection to listOf("items"),
            PromptType.ImageCaptionItem to listOf("index", "caption"),
            PromptType.ImageReferenceFormat to listOf("index")
        )

        /** 续跑只冻结排版，不向工具传递视觉模型配置和识图指令。 */
        internal fun layoutValues(values: Map<PromptType, String>): Map<String, String> =
            required.keys.associate { it.key to (values[it] ?: it.defaultValue) }

        /**
         * 预设编辑器和实际渲染共用作用域。
         *
         * @param type 当前正在编辑的模板类型。
         * @return 该模板可用的宏占位符。
         */
        fun macros(type: PromptType): List<String> {
            val names = required[type] ?: return emptyList()
            val extras = when (type) {
                PromptType.ImageCaptionInjection -> listOf("message_id")
                PromptType.ImageReferenceFormat -> listOf("alt")
                else -> emptyList()
            }
            return (names + extras + "speaker").map { "{{$it}}" }
        }

        /**
         * 对生成指令只校验非空，对排版模板拒绝越界、未闭合及缺失或重复的必填宏。
         *
         * @param type 要校验的模板类型。
         * @param text 候选模板内容。
         * @return 是否满足当前模板的宏约束。
         */
        fun valid(type: PromptType, text: String): Boolean {
            if (type == PromptType.ImageCaptionPrompt) return text.isNotBlank()
            val names = required[type] ?: return true
            val keys = token.findAll(text).map { it.value }.toList()
            val rest = token.replace(text, "")
            return "{{" !in rest && "}}" !in rest && keys.all { it in macros(type) } &&
                names.all { name -> keys.count { it == "{{$name}}" } == 1 }
        }

        /**
         * 编辑时只使用合成示例，不读取聊天记录。
         *
         * @param values 预设中各模板的当前值。
         * @param type 正在编辑的模板类型。
         * @param text 尚未保存的候选内容。
         * @return 合成的排版示例，不支持预览时为空。
         */
        fun preview(values: Map<PromptType, String>, type: PromptType, text: String): String? {
            if (type !in required || !valid(type, text)) return null
            val hash = "a".repeat(64)
            return ImageCaptionTemplates(values + (type to text)).render(
                messageId = 381,
                speaker = "Alex",
                content = "Look at ![Beach](rpclient://image/$hash).",
                images = listOf(
                    CaptionSlot(hash = hash, caption = "A beach at sunset."),
                    CaptionSlot(hash = null, caption = "A street at night."),
                ),
            )
        }
    }
}

/** 描述为空串表示仅有替代文字可用，null 表示此位置直接发送图片。 */
data class CaptionSlot(val hash: String?, val caption: String?)

/** 消息自身的描述区及正文引用共用同一附件顺序。 */
class ImageCaptionLayout(
    private val mTemplates: ImageCaptionTemplates,
    private val mMessageId: Long,
    private val mSlots: List<CaptionSlot>
) {
    /**
     * 在正文正则处理后注入，避免把描述当成输入指令。
     *
     * @param content 完成正则处理的消息正文。
     * @param speaker 当前消息的发言者。
     * @return 按原附件顺序注入描述后的文本。
     */
    fun render(content: String, speaker: String) = mTemplates.render(
        messageId = mMessageId,
        speaker = speaker,
        content = content,
        images = mSlots,
    )
}
