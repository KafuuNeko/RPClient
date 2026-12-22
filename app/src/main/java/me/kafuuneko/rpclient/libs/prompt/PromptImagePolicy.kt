package me.kafuuneko.rpclient.libs.prompt

import me.kafuuneko.rpclient.libs.room.entity.ImageCaptionCache
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages

/** 候选预算只消费文字和允许发送的原图。缺项在选中消息后才可以触发写库或识图。 */
internal data class ImageProjection(
    val originals: List<MessageWithImages>,
    val layouts: Map<Long, ImageCaptionLayout>,
    val pending: List<MessageImageWithFile>,
)

/** 单聊、群聊与摘要共用相同的原图回退边界，始终按原发言者判断。 */
internal class PromptImagePolicy(
    private val mEnabled: Boolean,
    private val mCanSendImages: Boolean,
    private val mNewUserMessageId: Long?,
    private val mTemplates: ImageCaptionTemplates,
) {
    /**
     * 构造可反复计量的候选，保留每张图在原消息中的位置。
     *
     * @param messages 携带有序附件的历史快照。
     * @param cached 当前识图配置可复用的描述。
     * @param fallback 允许回退原图的附件标识。
     * @return 供预算试算的原图、描述布局与待补齐附件。
     */
    fun project(
        messages: List<MessageWithImages>,
        cached: Map<String, ImageCaptionCache>,
        fallback: Set<String>,
    ): ImageProjection {
        val originals = mutableListOf<MessageWithImages>()
        val layouts = mutableMapOf<Long, ImageCaptionLayout>()
        val pending = mutableListOf<MessageImageWithFile>()
        for (message in messages) {
            if (message.images.isEmpty()) continue
            val id = message.key.messageId
            val user = message.source == "User"
            val raw = mutableListOf<MessageImageWithFile>()
            // 同条消息可以同时包含手写描述和回退的用户原图。
            val slots = message.images.map { attachment ->
                val image = attachment.image
                val hash = attachment.file?.hash
                val caption = when {
                    !mEnabled && user -> null
                    image.caption.isNotBlank() -> image.caption
                    !mEnabled -> if (hash == null) "Image unavailable" else ""
                    hash != null && hash in cached -> {
                        pending += attachment
                        cached.getValue(hash).caption
                    }

                    user && mCanSendImages && (id != mNewUserMessageId || image.imageUuid in fallback) -> null
                    else -> {
                        pending += attachment
                        "…"
                    }
                }
                if (caption == null) raw += attachment
                CaptionSlot(hash, caption)
            }
            if (raw.isNotEmpty()) originals += message.copy(images = raw)
            if (raw.size != slots.size) layouts[id] = ImageCaptionLayout(mTemplates, id, slots)
        }
        return ImageProjection(originals, layouts, pending)
    }
}
