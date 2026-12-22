package me.kafuuneko.rpclient.libs.media

import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.room.entity.ImageCaptionCache
import me.kafuuneko.rpclient.libs.room.entity.MessageImageEntity
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository

/** 查看器只持有可展示的文字、来源和操作状态，不向界面暴露原始配置。 */
data class CaptionEditorState(
    val text: String,
    val original: String,
    @param:StringRes val source: Int,
    val modelName: String? = null,
    val confirming: Boolean = false,
    val recognizing: Boolean = false,
    @param:StringRes val error: Int? = null,
)

/** 手填和重新识别是两个独立操作，取消预览不改附件。 */
sealed interface CaptionAction : MessageImageAction {
    data object Open : CaptionAction
    data object Close : CaptionAction
    data class Change(val text: String) : CaptionAction
    data object Save : CaptionAction
    data class ConfirmRecognition(val show: Boolean) : CaptionAction
    data object Recognize : CaptionAction
}

/**
 * 由每个聊天页面独占，锁定打开面板时的附件快照。
 * - 新图片只暂存文字，提交压缩时按原 UUID 转移。
 * - 旧图的视觉结果保留到用户采用，修改模型输出后按手填处理。
 */
class ImageCaptionEditor(
    private val mCaptions: ImageCaptionRepository,
    private val mPresets: PromptPresetRepository,
    private val mRecognizer: ImageCaptionRecognizer,
) {
    private val mDrafts = mutableMapOf<String, String>()
    private var mOriginal: MessageImageWithFile? = null
    private var mCandidate: ImageCaptionCache? = null
    private var mRequest: CaptionRequest? = null
    private var mJob: Job? = null
    private var mUuid: String? = null

    /** 随暂存附件交接或释放说明。 */
    internal fun draft(uuid: String): String = mDrafts[uuid].orEmpty()

    internal fun release(uuid: String) {
        mDrafts.remove(uuid)
        if (uuid == mUuid) close()
    }

    /** 关闭面板时取消在途请求，并丢弃尚未采用的结果。 */
    internal fun close() {
        mUuid = null
        mJob?.cancel()
        mJob = null
        mRequest = null
        mCandidate = null
        mOriginal = null
    }

    /** 仅从本地读取描述和当前生效的模型名称。 */
    private suspend fun open(uuid: String, draft: Boolean): CaptionEditorState {
        close()
        mUuid = uuid
        if (!draft) {
            mOriginal = requireNotNull(mCaptions.find(uuid))
            val templates = mPresets.getActiveSnapshot()
            mRequest = mRecognizer.request(ImageCaptionTemplates(templates.values).instruction)
        }
        // 草稿没有持久化索引，打开编辑器时也不解析模型。
        val text = mOriginal?.image?.caption ?: draft(uuid)
        val source = when {
            text.isEmpty() -> R.string.image_caption_empty
            mOriginal?.image?.captionSource == MessageImageEntity.CAPTION_VISION -> R.string.image_caption_auto
            else -> R.string.image_caption_manual
        }
        return CaptionEditorState(
            text = text,
            original = text,
            source = source,
            modelName = mRequest?.provider?.let { "${it.name} · ${it.model}" },
        )
    }

    /** 识图仅在确认后执行，任务取消后不能将迟到结果写入另一个面板。 */
    private suspend fun recognize(
        state: CaptionEditorState,
        publish: (CaptionEditorState?) -> Unit
    ) {
        val request = mRequest ?: return
        val original = mOriginal ?: return
        val busy = state.copy(confirming = false, recognizing = true, error = null)
        val job = currentCoroutineContext()[Job]
        mJob = job
        publish(busy)
        try {
            // 识图期间可能切换附件，只有仍属于当前面板的结果才能更新草稿。
            val result = mRecognizer.recognize(request, original)
            currentCoroutineContext().ensureActive()
            if (mJob != job) return
            mCandidate = result
            publish(
                busy.copy(
                    text = result.caption,
                    source = R.string.image_caption_auto,
                    recognizing = false
                )
            )
        } finally {
            if (mJob == job) mJob = null
        }
    }

    private suspend fun save(uuid: String, state: CaptionEditorState) {
        val text = state.text.trim()
        val original = mOriginal
        if (original == null) {
            require(ImageCaptionRepository.isValidLength(text))
            mDrafts[uuid] = text
            return
        }
        // 只有原样采纳识图结果时才沿用自动识图来源。
        val adopted = mCandidate?.takeIf { it.caption == text }
        mCaptions.save(
            original = original,
            text = text,
            automatic = false,
            result = adopted,
            expectedEpoch = mRequest?.epoch ?: mCaptions.epoch,
        )
    }

    /** 与查看器共用意图通道，保存或关闭时清空编辑状态。 */
    internal suspend fun handle(
        action: CaptionAction,
        uuid: String,
        draft: Boolean,
        state: CaptionEditorState?,
        publish: (CaptionEditorState?) -> Unit,
    ) {
        if (action == CaptionAction.Open) {
            publish(open(uuid, draft))
            return
        }
        if (mUuid != uuid || state == null) return
        if (action == CaptionAction.Close) {
            close()
            publish(null)
            return
        }
        if (state.recognizing) return
        // 预览打开期间的每次输入只更新本地状态。
        try {
            when (action) {
                is CaptionAction.Change -> publish(
                    state.copy(
                        text = action.text,
                        error = if (ImageCaptionRepository.isValidLength(action.text)) null else R.string.image_caption_limit,
                    )
                )

                is CaptionAction.ConfirmRecognition -> publish(state.copy(confirming = action.show))
                CaptionAction.Recognize -> if (state.confirming) recognize(state, publish)
                CaptionAction.Save -> {
                    save(uuid, state)
                    close()
                    publish(null)
                }

                else -> Unit
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (uuid != mUuid) return
            val message = if (error.isCaptionOutputLimit()) {
                R.string.image_caption_output_limit
            } else R.string.image_caption_error
            publish(state.copy(confirming = false, recognizing = false, error = message))
        }
    }
}
