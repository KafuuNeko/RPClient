package me.kafuuneko.rpclient.libs.media

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.prompt.PromptImagePolicy
import me.kafuuneko.rpclient.libs.prompt.model.PromptImagePreparation
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.room.entity.ImageCaptionCache
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository

/** 返回本轮预算选择与已采用的快照，摘要提交仍可检查外部修改。 */
internal data class CaptionedRequest<T>(val result: T, val messages: List<MessageWithImages>)

/** 处理实际发送前的历史缺项，预览和浏览消息不调用此入口。 */
class ImageCaptionCoordinator(
    private val mImages: MessageImageRuntime,
    private val mCaptions: ImageCaptionRepository,
    private val mRecognizer: ImageCaptionRecognizer,
    private val mCapabilities: ImageInputCapabilityResolver,
) {
    // 按文件分段串行化查询与写回，等待者重新查缓存，保留各自的取消和附件归属。
    private val mLocks = Array(32) { Mutex() }

    /**
     * 从保留的历史来源选择附件。实际描述改变预算后，重新检查新入选的历史。
     * @param messages 已排除其他分支和摘要覆盖范围的候选。
     * @param provider 当前接收回复或摘要请求的模型。
     * @param templates 冻结的预设快照。
     * @param newUserMessageId 仅区分用户新图与可直接回退的旧图。
     * @param preferOldest Raw 摘要按前缀处理，常规回复优先处理最近消息。
     * @param selected 从保留的草稿或连续摘要前缀提取消息 ID。
     * @param build 无网络和持久化副作用的构建函数。
     */
    internal suspend fun <T> prepare(
        messages: List<MessageWithImages>,
        provider: LLMProvider,
        templates: PromptTemplateSnapshot,
        newUserMessageId: Long? = null,
        preferOldest: Boolean = false,
        selected: (T) -> Set<Long>,
        build: suspend (PromptImagePreparation) -> T,
    ): CaptionedRequest<T> {
        if (messages.none { it.images.isNotEmpty() }) {
            val empty = PromptImagePreparation(references = emptyMap(), unavailable = emptyMap())
            return CaptionedRequest(result = build(empty), messages = messages)
        }
        val enabled = templates.imageCaptionEnabled
        val canSend = mCapabilities.resolve(provider.toConfig()) != ImageInputSetting.Unsupported
        val prompts = ImageCaptionTemplates(templates.values)
        val policy = PromptImagePolicy(
            mEnabled = enabled,
            mCanSendImages = canSend,
            mNewUserMessageId = newUserMessageId,
            mTemplates = prompts,
        )
        val hashes = messages.asSequence().flatMap { it.images }
            .filter { it.image.caption.isBlank() }
            .mapNotNull { it.file?.hash }
            .distinct()
            .toList()
        val request = if (enabled && hashes.isNotEmpty()) {
            mRecognizer.request(prompts.instruction)
        } else null
        val cached = request?.let { lookup(it, hashes) }.orEmpty().toMutableMap()
        val fallback = mutableSetOf<String>()
        val userIds =
            messages.filter { it.source == "User" }.mapTo(mutableSetOf()) { it.key.messageId }
        var snapshot = messages
        // 只有保留的消息可发起独立请求。每轮至少补齐一张图或把用户图交还原通道。
        while (true) {
            currentCoroutineContext().ensureActive()
            val projection = policy.project(snapshot, cached, fallback)
            val images = mImages.prepareCandidates(projection.originals)
            val result = build(images.copy(captions = projection.layouts))
            val kept = selected(result)
            val missing = projection.pending.filter { it.image.messageId in kept }
            if (missing.isEmpty()) return CaptionedRequest(result, snapshot)
            // 命中项已按真实文字计量，可整批采用。每次新识图后须先重算预算再决定下一张。
            val hits = missing.filter { it.file?.hash in cached }
            val next = hits.ifEmpty {
                val priority = missing.firstOrNull { it.image.messageId == newUserMessageId }
                listOf(priority ?: if (preferOldest) missing.first() else missing.last())
            }
            val updated = mutableMapOf<String, MessageImageWithFile>()
            for (attachment in next) {
                val image = attachment.image
                val saved = resolve(
                    attachment = attachment,
                    request = request,
                    cached = cached,
                    allowOriginal = canSend && image.messageId in userIds,
                )
                if (saved == null) fallback += image.imageUuid else updated[image.imageUuid] = saved
            }
            snapshot = snapshot.map { message ->
                if (message.images.none { it.image.imageUuid in updated }) message
                else message.copy(images = message.images.map { updated[it.image.imageUuid] ?: it })
            }
        }
    }

    private suspend fun lookup(request: CaptionRequest, hashes: List<String>) =
        mCaptions.lookup(hashes, request.fingerprint, request.instructionHash)

    /** 只有识图不可用时才允许回退用户原图。取消、编辑冲突和持久化失败不能绕过校验。 */
    private suspend fun resolve(
        attachment: MessageImageWithFile,
        request: CaptionRequest?,
        cached: MutableMap<String, ImageCaptionCache>,
        allowOriginal: Boolean,
    ): MessageImageWithFile? {
        val image = attachment.image
        val hash = attachment.file?.hash ?: throw ImageRequestException(ImageRequestFailure.Missing)
        val lock = mLocks[hash.hashCode().and(Int.MAX_VALUE) % mLocks.size]
        return lock.withLock {
            currentCoroutineContext().ensureActive()
            check(AppModel.imageCaptionEnabled)
            if (request == null) {
                if (allowOriginal) return@withLock null
                throw ImageRequestException(
                    ImageRequestFailure.Caption,
                    image.messageId,
                    image.position + 1
                )
            }
            // 等待同图任务后重新检查缓存和目标，切换配置时拒绝继续使用旧结果。
            check(request.epoch == mCaptions.epoch && mRecognizer.selectedProvider() == request.provider)
            val hit = cached[hash] ?: lookup(request, listOf(hash))[hash]
            val result = hit ?: try {
                mRecognizer.recognize(request, attachment)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                currentCoroutineContext().ensureActive()
                check(mCaptions.find(image.imageUuid) == attachment && request.epoch == mCaptions.epoch)
                check(mRecognizer.selectedProvider() == request.provider)
                if (allowOriginal) return@withLock null
                val reason = if (failure.isCaptionOutputLimit()) {
                    ImageRequestFailure.CaptionOutputLimit
                } else ImageRequestFailure.Caption
                throw ImageRequestException(
                    failure = reason,
                    messageId = image.messageId,
                    imageNumber = image.position + 1,
                )
            }
            val saved = mCaptions.save(
                original = attachment,
                text = result.caption,
                automatic = true,
                result = result,
                expectedEpoch = request.epoch,
            )
            cached[hash] = result
            attachment.copy(image = saved)
        }
    }
}

/** 裁剪后的草稿仍保留合并前的消息身份，禁止解析展示字符串反推附件。 */
internal fun List<PromptMessageDraft>.retainedHistoryIds(): Set<Long> = buildSet {
    for (draft in this@retainedHistoryIds) {
        addAll(draft.captionDependencies)
        draft.sources.filter { it.kind == PromptSourceKind.ChatHistory }
            .mapNotNullTo(this) { it.referenceId }
    }
}
