package me.kafuuneko.rpclient.libs.media

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy
import me.kafuuneko.rpclient.libs.room.model.PreparedFile
import me.kafuuneko.rpclient.libs.room.repository.CaptionEditSummary
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import java.util.UUID

/**
 * 每个聊天 ViewModel 独占的图片交互协调器。
 * - 草稿和选择器状态只驻留内存，跟随所属 ViewModel，不做跨进程恢复。
 * - IO 委托图片服务，状态发布回调只由 ViewModel 更新状态树。
 */
class MessageImageCoordinator(
    private val mRuntime: MessageImageRuntime,
    private val mFiles: FileRepository,
    private val mCaptions: ImageCaptionEditor? = null,
    private val mOnCaptionSaved: (CaptionEditSummary) -> Unit = {},
    private val mChanged: (MessageImageState) -> Unit
) {
    /** 系统选择器的单次内存归属；新 ViewModel 不接纳旧页面的在途结果。 */
    private data class PendingPick(val editing: Boolean, val editingVersion: Long)

    /** 保存对话框打开前冻结的待导出图片目标，避免预览切换改变本次保存内容。 */
    private sealed interface PendingSaveTarget {
        data class Attachment(val uuid: String) : PendingSaveTarget

        data class RemoteMarkdown(val export: RemoteImageExport) : PendingSaveTarget
    }

    private val mOwner = UUID.randomUUID().toString()
    private val mPrepared = mutableMapOf<String, PreparedFile>()
    private val mDisplayReferences = mutableMapOf<String, Int>()
    private val mLoading = mutableSetOf<String>()
    private var mPendingPick: PendingPick? = null
    private var mSaveTarget: PendingSaveTarget? = null
    private var mPreparingSave: Job? = null

    /** 仅在系统选择器尚未接手时保留，供页面重建后重新发送事件。 */
    internal var pendingSaveLaunch: ImageExportMetadata? = null
        private set

    private var mEditingActive = false

    // 每次退出或切换编辑都使旧选择器结果失效，不能只判断是否仍处于编辑态。
    private var mEditingVersion = 0L
    private var mProcessingJob: Job? = null
    private var mProcessingEditing = false

    // 取消后允许新任务立即开始，旧任务的 finally 必须失去发布状态的权限。
    private var mProcessingVersion = 0L
    var state = MessageImageState()
        private set

    /** 页面销毁时释放仍未提交的暂存；已提交的 UUID 已从所有权集合移除。 */
    suspend fun releaseDrafts() {
        mPreparingSave?.cancel()
        discardSave()
        mPendingPick = null
        mPrepared.values.toList().forEach { mFiles.releasePrepared(it) }
        mCaptions?.close()
        mPrepared.keys.forEach { mCaptions?.release(it) }
        mPrepared.clear()
        mDisplayReferences.clear()
        mLoading.clear()
    }

    /**
     * 根据用户选择的输入位置记录本次系统选择器目标。
     *
     * @param editing 是否将本次选择的图片加入历史消息编辑区。
     */
    fun choose(editing: Boolean) {
        if (state.loadState.isBusy) return
        mPendingPick = PendingPick(editing, mEditingVersion)
    }

    /** 立即撤销任务的状态发布权；底层资源在 IO 线程取消，不阻塞串行 Intent。 */
    fun cancelProcessing() {
        if (state.loadState.isSubmitting) return
        mProcessingVersion++
        mProcessingJob?.cancel()
        mProcessingJob = null
        mProcessingEditing = false
        publish(state.copy(loadState = MessageImageLoadState.None))
    }

    /**
     * 返回草稿凭据；只允许全部图片准备完成后提交。
     *
     * @return 按草稿显示顺序排列的暂存附件。
     * @throws IllegalStateException 图片尚在处理中时抛出。
     * @throws IllegalArgumentException 草稿的暂存凭据缺失时抛出。
     */
    fun draftInputs(): List<MessageImageInput.Prepared> {
        check(!state.loadState.isBusy) { "Images are still being processed" }
        return state.draft.map { preparedInput(requireNotNull(mPrepared[it])) }
    }

    /**
     * 返回编辑后的顺序，保留项交给消息仓库验证所有权。
     *
     * @return 按编辑顺序排列的已有附件和新增暂存附件。
     */
    fun editingInputs(): List<MessageImageInput> = state.editing.map { text ->
        mPrepared[text]?.let(::preparedInput) ?: MessageImageInput.Existing(text)
    }

    /** 按原始 UUID 固定说明，随后压缩换号也不丢失手填值。 */
    private fun preparedInput(file: PreparedFile) = MessageImageInput.Prepared(
        value = file,
        caption = mCaptions?.draft(file.file.uuid).orEmpty(),
    )

    /**
     * 冻结附件并提交最终图片；失败保持当前编辑或新消息草稿供重试。
     *
     * @param editing 是否提交历史消息编辑。
     * @param commit 将处理后的附件与正文一起提交的操作。
     * @return 已提交消息的业务结果。
     */
    suspend fun <T> submit(
        editing: Boolean = false,
        commit: suspend (List<MessageImageInput>) -> T
    ): T = submitWithRewrites(editing = editing) { finalInputs, _ -> commit(finalInputs) }

    /**
     * 冻结附件并提交最终图片，同时将压缩引起的草稿哈希变更映射交给提交回调改写正文引用。
     *
     * @param editing 是否提交历史消息编辑。
     * @param commit 接收最终附件和草稿哈希改写表并原子提交消息的操作。
     * @return 已提交消息的业务结果。
     */
    suspend fun <T> submitWithRewrites(
        editing: Boolean = false,
        commit: suspend (List<MessageImageInput>, Map<String, String>) -> T,
    ): T {
        check(!state.loadState.isBusy) { "Images are still being processed" }
        val inputs = if (editing) editingInputs() else draftInputs()
        val ids = inputs.filterIsInstance<MessageImageInput.Prepared>().map { it.value.file.uuid }
        mPendingPick = null
        publish(state.copy(loadState = MessageImageLoadState.Submitting, errorResId = null))
        try {
            return mRuntime.submitWithHashMap(inputs) { finalInputs, hashRewrites ->
                val result = commit(finalInputs, hashRewrites)
                // 回调处于不可取消的提交收尾中；清除原草稿缩略图，历史改用最终文件 UUID。
                ids.forEach { uuid ->
                    mPrepared.remove(uuid)
                    mCaptions?.release(uuid)
                }
                if (editing) {
                    mEditingActive = false
                    mEditingVersion++
                }
                publish(
                    value = state.copy(
                        draft = if (editing) state.draft else emptyList(),
                        editing = if (editing) emptyList() else state.editing,
                        thumbnails = state.thumbnails - ids.toSet(),
                        dimensions = state.dimensions - ids.toSet(),
                        hashes = state.hashes - ids.toSet(),
                        preview = state.preview?.takeUnless { preview -> preview.ids.any { text -> text in ids } },
                    ),
                )
                result
            }
        } finally {
            publish(state.copy(loadState = MessageImageLoadState.None))
        }
    }

    /**
     * 进入历史图文编辑；原附件不能因为取消编辑而被删除。
     *
     * @param ids 当前消息已有的附件 ID，顺序与消息一致。
     * @param initialHashes 已知的附件内容 SHA-256 映射，用于进入编辑态即可直接长按插入引用。
     */
    suspend fun startEditing(
        ids: List<String>,
        initialHashes: Map<String, String> = emptyMap(),
    ) {
        if (state.loadState.isSubmitting) return
        cancelEditing()
        mEditingActive = true
        publish(
            value = state.copy(
                editing = ids,
                hashes = state.hashes + initialHashes,
            ),
        )
    }

    /** 取消编辑只释放本次编辑新增的暂存。 */
    suspend fun cancelEditing() {
        if (state.loadState.isSubmitting) return
        mEditingActive = false
        mEditingVersion++
        if (mProcessingEditing) cancelProcessing()
        state.editing.filter { it !in state.draft }.forEach { uuid ->
            mCaptions?.release(uuid)
            mPrepared.remove(uuid)?.let { preparedFile -> mFiles.releasePrepared(preparedFile) }
        }
        publish(state.copy(editing = emptyList()))
    }

    /**
     * 保存选择器启动前冻结图片目标，并检查实际格式。
     *
     * @return 创建文档所需的元数据；没有可保存图片或准备失败时为 null。
     */
    suspend fun beginSave(): ImageExportMetadata? {
        if (mSaveTarget != null || mPreparingSave != null) return null
        val preview = state.preview ?: return null
        // 本地附件与在线图片共用一次选择器，准备期间不能并发覆盖保存目标。
        mPreparingSave = currentCoroutineContext()[Job]
        return try {
            val remoteTarget = preview.remoteTarget
            if (remoteTarget != null) {
                val export = mRuntime.prepareRemoteExport(remoteTarget)
                // 下载期间允许切图或关闭预览，不能在新图片上弹出旧文件的保存器。
                if (state.preview?.remoteTarget != remoteTarget) {
                    mRuntime.finishRemoteExport(export, destination = null)
                    return null
                }
                mSaveTarget = PendingSaveTarget.RemoteMarkdown(export)
                pendingSaveLaunch = export.metadata
                export.metadata
            } else {
                val uuid = preview.ids.getOrNull(preview.index) ?: return null
                val metadata = mRuntime.exportMetadata(uuid, mPrepared[uuid])
                mSaveTarget = PendingSaveTarget.Attachment(uuid)
                pendingSaveLaunch = metadata
                metadata
            }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            publish(state.copy(errorResId = R.string.image_prepare_failed))
            null
        } finally {
            mPreparingSave = null
        }
    }

    /**
     * 由收到保存事件的宿主在启动选择器前领取一次，防止重建时重复弹出。
     * @param metadata 此次准备返回的实例，不同图片可能具有相同的文件名和格式。
     * @return 本次事件是否仍待处理。
     */
    internal fun claimSave(metadata: ImageExportMetadata): Boolean {
        if (pendingSaveLaunch !== metadata) return false
        pendingSaveLaunch = null
        return true
    }

    /** 关闭未交付的保存请求，先解除归属再等待临时文件回收。 */
    private suspend fun discardSave() {
        val target = mSaveTarget
        pendingSaveLaunch = null
        mSaveTarget = null
        if (target is PendingSaveTarget.RemoteMarkdown) {
            mRuntime.finishRemoteExport(target.export, destination = null)
        }
    }

    /**
     * 生成当前大图查看器中图片对应的标准 Markdown 引用语法，供复制到剪贴板。
     *
     * - 查看在线图片时直接格式化当前 URL；
     * - 查看已提交的历史消息附件时查询对应内容的 SHA-256 哈希生成 `rpclient://image/<sha256>`；
     * - 未提交草稿图片因压缩前哈希可能变化，不返回引用。
     *
     * @return 可直接粘贴到正文中的 Markdown 图片语法；不可用时返回 null。
     */
    suspend fun copyMarkdownReference(): String? {
        val preview = state.preview ?: return null
        val remoteTarget = preview.remoteTarget
        if (remoteTarget != null) {
            return MarkdownImageUri.formatMarkdown(target = remoteTarget, alt = preview.remoteAlt)
        }
        val uuid = preview.ids.getOrNull(preview.index) ?: return null
        if (mPrepared.containsKey(uuid)) return null
        val hash = mRuntime.resolveCommittedHash(uuid) ?: return null
        return MarkdownImageUri.formatMarkdown(target = MarkdownImageTarget.LocalHash(hash))
    }

    /**
     * 处理图片行为；失败只展示受控提示，取消继续向上传播。
     *
     * @param action 页面发出的图片操作。
     */
    suspend fun handle(action: MessageImageAction) {
        val shouldBlockDraftMutation = state.loadState.isSubmitting
            && (action is MessageImageAction.Picked
            || action is MessageImageAction.Remove
            || action is MessageImageAction.Move)
        if (shouldBlockDraftMutation) return
        try {
            // 暂存、历史加载与图片保存走同一个受控资源入口，页面不直接读取文件。
            when (action) {
                is MessageImageAction.Picked -> pick(action)
                is MessageImageAction.Load -> load(action.uuid)
                is MessageImageAction.RegisterDisplay -> {
                    mDisplayReferences[action.uuid] = (mDisplayReferences[action.uuid] ?: 0) + 1
                    load(action.uuid)
                }

                is MessageImageAction.ReleaseDisplay -> {
                    val remaining = (mDisplayReferences[action.uuid] ?: 0) - 1
                    if (remaining > 0) mDisplayReferences[action.uuid] = remaining
                    else mDisplayReferences.remove(action.uuid)
                    publish(state)
                }

                is MessageImageAction.Remove -> remove(action)
                is MessageImageAction.Move -> move(action)
                is MessageImageAction.Preview -> if (state.captionEditor == null) preview(action)
                is MessageImageAction.PreviewMarkdown -> if (state.captionEditor == null) previewMarkdown(
                    action
                )

                is CaptionAction -> handleCaption(action)
                MessageImageAction.ClosePreview -> {
                    mPreparingSave?.cancel()
                    if (pendingSaveLaunch != null) discardSave()
                    mCaptions?.close()
                    publish(state.copy(preview = null, captionEditor = null))
                }

                is MessageImageAction.SaveResult -> {
                    val target = mSaveTarget
                    pendingSaveLaunch = null
                    mSaveTarget = null
                    when (target) {
                        is PendingSaveTarget.Attachment -> mRuntime.save(
                            uuid = target.uuid,
                            destination = action.uri ?: return,
                            prepared = mPrepared[target.uuid],
                        )

                        is PendingSaveTarget.RemoteMarkdown -> mRuntime.finishRemoteExport(
                            export = target.export,
                            destination = action.uri,
                        )

                        null -> Unit
                    }
                }

                else -> Unit
            }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            // 失败只发布提示；选图和预览各自负责结束状态，不能解除其他任务的保护。
            publish(state.copy(errorResId = prepareErrorRes(error)))
        }
    }

    /** 面板按当前附件锁定，切图或关闭后不再接受旧任务的变化。 */
    private suspend fun handleCaption(action: CaptionAction) {
        val preview = state.preview ?: return
        val uuid = preview.ids.getOrNull(preview.index) ?: return
        val summary = mCaptions?.handle(
            action = action,
            uuid = uuid,
            draft = uuid in mPrepared,
            state = state.captionEditor,
        ) { editor ->
            val current = state.preview ?: return@handle
            if (current.ids.getOrNull(current.index) == uuid) {
                publish(state.copy(captionEditor = editor))
            }
        }
        // 事务已提交后再交给会话更新基线，关闭面板或暂存说明不触发刷新。
        if (summary != null) mOnCaptionSaved(summary)
    }

    /** 原图模式失败给出可操作的设置引导，其余资源错误沿用通用受控提示。 */
    @StringRes
    private fun prepareErrorRes(error: Exception): Int =
        when ((error as? ImageRequestException)?.failure) {
            ImageRequestFailure.OriginalUnsupported -> R.string.image_error_original_format
            ImageRequestFailure.OriginalTooLarge -> R.string.image_error_original_large
            else -> R.string.image_prepare_failed
        }

    /**
     * 逐图复制并立即取得私有暂存；部分选择失败时保留之前成功的草稿。
     *
     * @param action 系统选择器返回的 URI 列表。
     */
    private suspend fun pick(action: MessageImageAction.Picked) {
        // 包括取消在内，每次回调都消费选择记录；进程重建或重复结果不能默认归入新草稿。
        val pendingPick = mPendingPick
        mPendingPick = null
        if (action.uris.isEmpty() || state.loadState.isBusy) return
        if (pendingPick == null) {
            publish(state.copy(errorResId = R.string.image_prepare_failed))
            return
        }
        val editing = pendingPick.editing
        val editingVersion = pendingPick.editingVersion
        // 编辑已经结束时，迟到的选择器结果不能误加到新消息草稿。
        if (editing && (!mEditingActive || editingVersion != mEditingVersion)) {
            publish(state.copy(errorResId = R.string.image_edit_ended))
            return
        }
        val initial = if (editing) state.editing else state.draft
        require(initial.size + action.uris.size <= MessageImagePolicy.MAX_IMAGES_PER_MESSAGE) { "A message can contain at most four images" }
        val processingVersion = ++mProcessingVersion
        mProcessingJob = currentCoroutineContext()[Job]
        mProcessingEditing = editing
        publish(state.copy(loadState = MessageImageLoadState.Preparing, errorResId = null))
        try {
            for (uri in action.uris) {
                val prepared = mRuntime.prepare(mOwner, uri)
                // 旧任务即使迟到返回，也只能释放资源，不能把 A 的图片交给 B 或新草稿。
                val isPreparedImageOutdated = processingVersion != mProcessingVersion
                    || (editing
                    && (!mEditingActive
                    || editingVersion != mEditingVersion))
                if (isPreparedImageOutdated) {
                    mFiles.releasePrepared(prepared)
                    return
                }
                val uuid = prepared.file.uuid
                mPrepared[uuid] = prepared
                val updatedHashes = state.hashes + (uuid to prepared.file.hash)
                publish(
                    if (editing) {
                        state.copy(editing = state.editing + uuid, hashes = updatedHashes)
                    } else {
                        state.copy(draft = state.draft + uuid, hashes = updatedHashes)
                    },
                )
                load(uuid)
            }
        } finally {
            if (processingVersion == mProcessingVersion) {
                mProcessingJob = null
                mProcessingEditing = false
                publish(state.copy(loadState = MessageImageLoadState.None))
            }
        }
    }

    /**
     * 同一 UUID 的解码去重；null 是已完成的缺图结果，不能自动循环重试。
     * 同步缓存原始宽高元数据以驱动单图与多图的自适应布局。
     *
     * @param uuid 需要显示缩略图的图片 ID。
     */
    private suspend fun load(uuid: String) {
        if (state.thumbnails.containsKey(uuid) || !mLoading.add(uuid)) return
        try {
            val loaded = mRuntime.loadDisplay(uuid = uuid, prepared = mPrepared[uuid])
            val updatedDimensions = if (loaded != null) {
                state.dimensions + (uuid to loaded.originalSize)
            } else {
                state.dimensions
            }
            val updatedHashes = if (loaded?.hash != null) {
                state.hashes + (uuid to loaded.hash)
            } else {
                state.hashes
            }
            publish(
                value = state.copy(
                    thumbnails = state.thumbnails + (uuid to loaded?.bitmap?.asImageBitmap()),
                    dimensions = updatedDimensions,
                    hashes = updatedHashes,
                ),
            )
        } finally {
            mLoading.remove(uuid)
        }
    }

    /**
     * 调整草稿中的顺序，不改变任何文件所有权。
     *
     * @param action 要前移的图片及其所属编辑区域。
     */
    private fun move(action: MessageImageAction.Move) {
        val ids = (if (action.editing) state.editing else state.draft).toMutableList()
        val index = ids.indexOf(action.uuid)
        if (index <= 0) return
        ids.removeAt(index)
        ids.add(index - 1, action.uuid)
        publish(if (action.editing) state.copy(editing = ids) else state.copy(draft = ids))
    }

    /**
     * 大图仅在当前查看器仍对应同一次请求时发布，避免迟到结果覆盖新图。
     *
     * @param action 消息内图片列表和目标位置。
     */
    private suspend fun preview(action: MessageImageAction.Preview) {
        val uuid = action.ids.getOrNull(action.index) ?: return
        val canCopyRef = !mPrepared.containsKey(uuid)
        val preview = ImagePreviewState(
            ids = action.ids,
            index = action.index,
            canCopyMarkdownRef = canCopyRef,
        )
        publish(state.copy(preview = preview))
        try {
            // 解码期间允许其他图片操作，返回时只更新本次仍可见的预览。
            val bitmap = mRuntime.load(uuid = uuid, prepared = mPrepared[uuid], longEdge = 3072)
            if (state.preview === preview) {
                publish(
                    state.copy(
                        preview = preview.copy(
                            bitmap = bitmap?.asImageBitmap(),
                            loading = false,
                        ),
                    ),
                )
            }
        } finally {
            // 异常与取消同样结束本次加载，不能覆盖后来打开的另一张图片。
            if (state.preview === preview) {
                publish(state.copy(preview = preview.copy(loading = false)))
            }
        }
    }

    /** 打开在线 Markdown 图片的全屏查看器，加载与缩放由 Coil 承载。 */
    private fun previewMarkdown(action: MessageImageAction.PreviewMarkdown) {
        publish(
            value = state.copy(
                preview = ImagePreviewState(
                    ids = emptyList(),
                    index = 0,
                    bitmap = null,
                    loading = false,
                    remoteTarget = action.target,
                    remoteAlt = action.alt,
                    canCopyMarkdownRef = true,
                ),
            ),
        )
    }

    /**
     * 移除草稿释放暂存；移除历史附件仅更改编辑顺序，保存时才删除。
     *
     * @param action 要移除的图片及其所属编辑区域。
     */
    private suspend fun remove(action: MessageImageAction.Remove) {
        mCaptions?.release(action.uuid)
        mPrepared.remove(action.uuid)?.let { mFiles.releasePrepared(it) }
        publish(
            value = if (action.editing) state.copy(editing = state.editing - action.uuid)
            else state.copy(draft = state.draft - action.uuid),
        )
    }

    /**
     * 草稿、编辑和组合中的图片受到保护；同时约束历史缩略图数量上限（64）与总内存上限（36 MiB）。
     * 保护项超过目标时允许短时超出，解除保护后立即回收，避免可见图退回加载状态或在高分辨率下引发 OOM。
     */
    private fun publish(value: MessageImageState) {
        val protected = value.draft.toSet() + value.editing + mDisplayReferences.keys
        val removable = value.thumbnails.keys.filter { it !in protected }
        val toEvict = linkedSetOf<String>()
        // 先按历史张数目标淘汰最旧的未受保护缓存项。
        val countExcess = (value.thumbnails.size - HISTORY_CACHE_TARGET).coerceAtLeast(0)
        toEvict.addAll(removable.take(countExcess))
        // 再按字节预算继续淘汰最旧的未受保护位图，防止高清缩略图在长会话中累积过大堆内存。
        var totalBytes = value.thumbnails.entries.sumOf { (key, bitmap) ->
            if (key in toEvict) 0L else bitmap.estimatedBytes()
        }
        if (totalBytes > HISTORY_CACHE_MAX_BYTES) {
            for (candidate in removable) {
                if (candidate in toEvict) continue
                totalBytes -= value.thumbnails[candidate].estimatedBytes()
                toEvict.add(candidate)
                if (totalBytes <= HISTORY_CACHE_MAX_BYTES) break
            }
        }
        // 原始尺寸与哈希元数据体积极小，保留更长历史以便回滚列表时零跳动占位与即时去重。
        val removableDimensions = value.dimensions.keys.filter { it !in protected }
        val dimensionExcess = (value.dimensions.size - HISTORY_DIMENSION_TARGET).coerceAtLeast(0)
        val evictedDimensions = removableDimensions.take(dimensionExcess).toSet()
        val removableHashes = value.hashes.keys.filter { it !in protected }
        val hashExcess = (value.hashes.size - HISTORY_DIMENSION_TARGET).coerceAtLeast(0)
        val evictedHashes = removableHashes.take(hashExcess).toSet()
        state = value.copy(
            thumbnails = value.thumbnails - toEvict,
            dimensions = value.dimensions - evictedDimensions,
            hashes = value.hashes - evictedHashes,
            canAddDraft = value.draft.size < MessageImagePolicy.MAX_IMAGES_PER_MESSAGE,
            canAddEditing = value.editing.size < MessageImagePolicy.MAX_IMAGES_PER_MESSAGE,
        )
        mChanged(state)
    }

    private fun ImageBitmap?.estimatedBytes(): Long {
        if (this == null) return 0L
        return runCatching { asAndroidBitmap().allocationByteCount.toLong() }
            .getOrDefault(defaultValue = width.toLong() * height.toLong() * 4L)
    }

    private companion object {
        const val HISTORY_CACHE_TARGET = 64
        const val HISTORY_CACHE_MAX_BYTES = 36L * 1024 * 1024
        const val HISTORY_DIMENSION_TARGET = 256
    }
}
