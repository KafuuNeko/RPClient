package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.withTransaction
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.ImageCaptionCache
import me.kafuuneko.rpclient.libs.room.entity.MessageImageEntity
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.model.MessageType
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import java.util.concurrent.atomic.AtomicLong

/** 手动编辑说明后仍然有效的摘要及其所属会话，空摘要也是有效的刷新结果。 */
data class CaptionEditSummary(
    val conversation: ConversationRef,
    val saved: SummaryVersion,
    val latestMessageId: Long,
)

/** 自动识图只更新附件，手动采用结果时还需交回同一事务中的摘要基线。 */
internal data class CaptionSaveResult(
    val image: MessageImageEntity,
    val summary: CaptionEditSummary? = null,
)

/**
 * 消息附件描述与识图缓存仓库。
 * - 单聊和群聊按原附件快照写回说明，独立缓存仅复用视觉模型输出。
 * - 清理时推进缓存版本，避免迟到的识图结果重新填充缓存。
 */
class ImageCaptionRepository(
    private val mDatabase: AppDatabase,
    private val mChats: ChatRepository,
    private val mGroups: GroupChatRepository,
) {
    private val mDao = mDatabase.getMessageImageDao()
    private val mEpoch = AtomicLong()

    /** 清理期间仍在等待的模型响应不能重新填充缓存。 */
    val epoch: Long get() = mEpoch.get()

    /** 读取查看器所选附件及其文件身份，不在页面持有数据库对象。 */
    internal suspend fun find(uuid: String): MessageImageWithFile? = mDatabase.withTransaction {
        val image = mDao.getByImageUuids(listOf(uuid)).singleOrNull() ?: return@withTransaction null
        MessageImageWithFile(image, mDatabase.getFileDao().getByUuid(uuid))
    }

    /** 批量查询只读候选，未进入请求的附件不回写。 */
    internal suspend fun lookup(
        hashes: List<String>,
        config: String,
        instruction: String,
    ): Map<String, ImageCaptionCache> = hashes.distinct().chunked(900)
        .flatMap { mDao.captions(it, config, instruction) }
        .associateBy { it.fileHash }

    /** 只清理共享结果，不修改任何历史说明。 */
    suspend fun clear() = mDatabase.withTransaction {
        mEpoch.incrementAndGet()
        mDao.clearCaptions()
    }

    /**
     * 对比完整附件快照，拒绝编辑、重排、删除后的迟到响应。
     * 自动补齐不改变用户修订号，避免使本轮群聊的 Agent 授权失效。
     * @param original 识图或编辑前捕获的附件。
     * @param text 未包装的说明，清空后再次按需识图。
     * @param automatic 仅在实际生成中为缺失的说明补写。
     * @param result 已采用的视觉结果，手填内容不进入共享缓存。
     * @param expectedEpoch 发起请求前的缓存版本。
     * @return 已提交的附件及手动编辑后的摘要快照，自动补齐不触发摘要刷新。
     */
    internal suspend fun save(
        original: MessageImageWithFile,
        text: String,
        automatic: Boolean,
        result: ImageCaptionCache? = null,
        expectedEpoch: Long = epoch,
    ): CaptionSaveResult = mDatabase.withTransaction {
        val previous = original.image
        val current = find(previous.imageUuid)
        val caption = text.trim()
        require(isValidLength(caption))
        // 两个会话请求也可能复用同一条已补齐的历史，允许相同结果幂等返回。
        val sameResult =
            previous.copy(caption = caption, captionSource = MessageImageEntity.CAPTION_VISION)
        if (automatic && current?.image == sameResult) {
            return@withTransaction CaptionSaveResult(current.image)
        }
        check(current == original) { "Image changed during caption editing" }
        if (automatic) check(previous.caption.isBlank() && result != null)
        val updated = previous.copy(
            caption = caption,
            captionSource = when {
                caption.isEmpty() -> MessageImageEntity.CAPTION_NONE
                result != null -> MessageImageEntity.CAPTION_VISION
                else -> MessageImageEntity.CAPTION_MANUAL
            },
            captionRevision = if (automatic) previous.captionRevision else previous.captionRevision + 1,
        )
        check(mDao.updateImage(updated) == 1)
        // 编辑采用现有消息失效路径。缓存刷新与附件保存要么同时提交，要么一起回滚。
        val summary = if (automatic) null else when (previous.messageType) {
            MessageType.Single -> mChats.invalidateCaptionEdit(previous.messageId)
            MessageType.Group -> mGroups.invalidateCaptionEdit(previous.messageId)
        }
        if (result != null && epoch == expectedEpoch) {
            check(result.fileHash == original.file?.hash && result.caption == caption)
            mDao.putCaption(result.copy(lastUsedAt = System.currentTimeMillis()))
            mDao.trimCaptions()
        }
        CaptionSaveResult(image = updated, summary = summary)
    }

    companion object {
        private const val MAX_LENGTH = 4096

        /**
         * 按 Unicode 码点计数，表情符号不拆成两个 UTF-16 代理项。
         *
         * @param text 待保存的图片描述。
         * @return 描述是否在允许的码点数内。
         */
        fun isValidLength(text: String): Boolean = text.codePointCount(0, text.length) <= MAX_LENGTH
    }
}
