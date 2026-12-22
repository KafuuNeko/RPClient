package me.kafuuneko.rpclient.libs.media

import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap

/**
 * 图片原始（EXIF 校正后）像素尺寸，用于在缩略图与自适应气泡布局中维持准确宽高比。
 *
 * @property width 校正方向后的宽度像素数。
 * @property height 校正方向后的高度像素数。
 */
data class MessageImageSize(
    val width: Int,
    val height: Int,
) {
    /** 图片自然宽高比；无效尺寸安全回退为 1:1。 */
    val aspectRatio: Float
        get() = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else 1f
}

/** 共享图片交互状态；原始凭据只在协调器内持有。 */
data class MessageImageState(
    val draft: List<String> = emptyList(),
    val editing: List<String> = emptyList(),
    val thumbnails: Map<String, ImageBitmap?> = emptyMap(),
    /** 已读取到的图片原始尺寸缓存，用于在位图解码前后保持单图与多图布局稳定。 */
    val dimensions: Map<String, MessageImageSize> = emptyMap(),
    /** 已获取到的图片内容 SHA-256 哈希映射（uuid -> sha256），供长按快速插入引用与顶部去重。 */
    val hashes: Map<String, String> = emptyMap(),
    val loadState: MessageImageLoadState = MessageImageLoadState.None,
    val canAddDraft: Boolean = true,
    val canAddEditing: Boolean = true,
    /** 图片选择或处理失败时展示的本地化提示资源；null 表示当前没有错误。 */
    @param:StringRes val errorResId: Int? = null,
    val captionEditor: CaptionEditorState? = null,
    val preview: ImagePreviewState? = null
)

/** 图片准备和提交的互斥任务状态，提交期间禁止修改或取消已冻结的附件。 */
sealed class MessageImageLoadState {
    data object None : MessageImageLoadState()

    data object Preparing : MessageImageLoadState()

    data object Submitting : MessageImageLoadState()

    /** 是否有图片任务正在执行，由唯一任务状态派生。 */
    val isBusy: Boolean get() = this !is None

    /** 是否已经冻结附件并进入提交阶段。 */
    val isSubmitting: Boolean get() = this is Submitting
}

/**
 * 大图查看器状态，切换或关闭时释放前一张大图引用。
 *
 * - 查看消息附件（含正文中引用的本条消息图片）时使用 [ids] 与 [index]，位图通过 [bitmap] / [loading] 呈现；
 * - 查看在线 Markdown 图片时通过 [remoteTarget] 交由 Coil 加载，支持缩放与保存。
 */
data class ImagePreviewState(
    val ids: List<String> = emptyList(),
    val index: Int = 0,
    val bitmap: ImageBitmap? = null,
    val loading: Boolean = true,
    /** 在线 Markdown 图片预览目标；为空表示当前预览来自消息附件列表。 */
    val remoteTarget: MarkdownImageTarget.RemoteUrl? = null,
    /** 在线图片的替代描述文案，用于无障碍语义及复制引用时的默认 alt。 */
    val remoteAlt: String = "",
    /** 当前预览图片是否支持一键复制 Markdown 引用语法（已提交历史附件或在线图片可用）。 */
    val canCopyMarkdownRef: Boolean = false,
)

/** 两类聊天共用的图片用户行为，由页面 Intent 包装后交给 ViewModel。 */
sealed interface MessageImageAction {
    data class Choose(val editing: Boolean = false) : MessageImageAction

    data class Picked(val uris: List<Uri>) : MessageImageAction

    data class Remove(val uuid: String, val editing: Boolean = false) : MessageImageAction

    data class Move(val uuid: String, val editing: Boolean = false) : MessageImageAction

    data class Load(val uuid: String) : MessageImageAction

    data class RegisterDisplay(val uuid: String) : MessageImageAction

    data class ReleaseDisplay(val uuid: String) : MessageImageAction

    data class Preview(val ids: List<String>, val index: Int) : MessageImageAction

    data class PreviewMarkdown(val target: MarkdownImageTarget.RemoteUrl, val alt: String = "") :
        MessageImageAction

    data object CancelProcessing : MessageImageAction

    data object ClosePreview : MessageImageAction

    data object CopyMarkdownRef : MessageImageAction

    data object Save : MessageImageAction

    data class SaveResult(val uri: Uri?) : MessageImageAction
}
