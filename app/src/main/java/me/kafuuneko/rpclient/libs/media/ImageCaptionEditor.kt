package me.kafuuneko.rpclient.libs.media

import androidx.annotation.StringRes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionTemplates
import me.kafuuneko.rpclient.libs.room.entity.ImageCaptionCache
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.repository.CaptionEditSummary
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository

/** 查看器只持有可展示的文字、可用模型和操作状态，不向界面暴露原始配置。 */
data class CaptionEditorState(
    val text: String,
    val original: String,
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
        // 先终止可能遗留的在途识图任务，再锁定当前附件快照。
        close()
        mUuid = uuid
        if (!draft) {
            mOriginal = requireNotNull(mCaptions.find(uuid))
            val templates = mPresets.getActiveSnapshot()
            mRequest = mRecognizer.request(ImageCaptionTemplates(templates.values).instruction)
        }
        // 草稿没有持久化索引，打开编辑器时也不解析模型。
        val text = mOriginal?.image?.caption ?: draft(uuid)
        val modelLabel = mRequest?.provider?.let { provider ->
            listOf(provider.name, provider.model)
                .filter(String::isNotBlank)
                .joinToString(separator = " · ")
                .ifBlank { null }
        }
        return CaptionEditorState(
            text = text,
            original = text,
            modelName = modelLabel,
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
                    recognizing = false,
                )
            )
        } finally {
            if (mJob == job) mJob = null
        }
    }

    /**
     * 只对已经持久化的附件提交说明，草稿随消息提交。
     *
     * @param uuid 当前面板锁定的附件标识。
     * @param state 用户确认的说明草稿。
     * @return 已提交的摘要基线，暂存图片返回 null。
     */
    private suspend fun save(uuid: String, state: CaptionEditorState): CaptionEditSummary? {
        val text = state.text.trim()
        val original = mOriginal
        if (original == null) {
            require(ImageCaptionRepository.isValidLength(text))
            mDrafts[uuid] = text
            return null
        }
        // 只有原样采纳识图结果时才沿用自动识图来源。
        val adopted = mCandidate?.takeIf { it.caption == text }
        return mCaptions.save(
            original = original,
            text = text,
            automatic = false,
            result = adopted,
            expectedEpoch = mRequest?.epoch ?: mCaptions.epoch,
        ).summary
    }

    /**
     * 与查看器共用意图通道，保存或关闭时清空编辑状态。
     *
     * @param action 本次说明面板操作。
     * @param uuid 当前图片的文件标识。
     * @param draft 是否为尚未提交的附件。
     * @param state 当前说明面板快照。
     * @param publish 发布面板状态，null 表示关闭。
     * @return 仅成功保存历史图片时返回新的摘要基线。
     */
    internal suspend fun handle(
        action: CaptionAction,
        uuid: String,
        draft: Boolean,
        state: CaptionEditorState?,
        publish: (CaptionEditorState?) -> Unit,
    ): CaptionEditSummary? {
        if (action == CaptionAction.Open) {
            publish(open(uuid, draft))
            return null
        }
        if (mUuid != uuid || state == null) return null
        if (action == CaptionAction.Close) {
            close()
            publish(null)
            return null
        }
        if (state.recognizing) return null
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
                    val summary = save(uuid, state)
                    close()
                    publish(null)
                    return summary
                }

                else -> Unit
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            if (uuid != mUuid) return null
            val message = if (error.isCaptionOutputLimit()) {
                R.string.image_caption_output_limit
            } else R.string.image_caption_error
            publish(state.copy(confirming = false, recognizing = false, error = message))
        }
        return null
    }
}
