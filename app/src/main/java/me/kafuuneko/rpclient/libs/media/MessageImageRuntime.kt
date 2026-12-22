package me.kafuuneko.rpclient.libs.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import androidx.core.graphics.scale
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.prompt.ImageCaptionLayout
import me.kafuuneko.rpclient.libs.prompt.model.PromptImagePreparation
import me.kafuuneko.rpclient.libs.prompt.model.UnavailablePromptImage
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy
import me.kafuuneko.rpclient.libs.room.model.MessageImageWithFile
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.model.PreparedFile
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.utils.withBlockingIoCancellation
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import kotlin.math.roundToInt

/**
 * 气泡展示用图片的解码结果，同时携带已校正 EXIF 方向的原始像素尺寸与内容哈希。
 *
 * @property bitmap 按气泡显示目标像素生成的清晰位图（超长竖图自动截取顶部可视区域）。
 * @property originalSize 原始图片（EXIF 校正后）的完整宽高。
 * @property hash 图片内容对应的 64 位小写 SHA-256 哈希；未能查到索引时为 null。
 */
data class LoadedDisplayImage(
    val bitmap: Bitmap,
    val originalSize: MessageImageSize,
    val hash: String? = null,
)

/**
 * 共享图片处理服务。
 * - 选图只校验暂存，提交时处理新增图片，最终字节统一交给文件仓库持有。
 * - 历史、预览与请求读取同一文件，不再生成独立发送缓存或重复压缩。
 * - 气泡列表采用目标像素清晰解码与超长图顶部区域解码，避免竖图模糊。
 */
class MessageImageRuntime(
    private val mContext: Context,
    private val mFiles: FileRepository,
    private val mMarkdownHttpClient: MarkdownImageHttpClient = createMarkdownImageHttpClient(),
    private val mSettings: () -> ImageSendSettings = { ImageSendSettings.decode(AppModel.imageSendSettings) }
) {
    /**
     * 请求 JSON 只在网络调用期间保留；旧进程中断留下的文件延迟回收。
     *
     * @return 本次请求独占的临时 JSON 文件，调用方使用后删除。
     */
    fun createRequestFile(): File = temporaryFile(".json")

    private fun temporaryFile(suffix: String): File {
        val directory = File(mContext.cacheDir, "image-requests").apply { mkdirs() }
        directory.listFiles().orEmpty()
            .filter { System.currentTimeMillis() - it.lastModified() > 86_400_000L }
            .forEach { it.delete() }
        return File.createTempFile("request-", suffix, directory)
    }

    /**
     * 复制选择器 URI 并验证实际图像；压缩延迟至发送或编辑保存时执行。
     *
     * @param owner 当前草稿所有者标识。
     * @param uri 系统选择器授予读取权限的资源 URI。
     * @return 已完成格式校验的源图片暂存凭据。
     */
    suspend fun prepare(owner: String, uri: Uri): PreparedFile {
        // 原图复制完成后仍由草稿持有，只有图像校验成功才交给页面。
        val prepared = mFiles.prepareFile(owner, uri)
        try {
            mFiles.withPreparedFile(prepared) { file ->
                validate(file)
            }
            return prepared
        } catch (error: Throwable) {
            mFiles.releasePrepared(prepared)
            throw error
        }
    }

    /** 在文件仓库保护范围内检查归档资源，导出 MIME 必须与实际字节一致。 */
    internal fun archiveMimeType(file: File): String {
        validate(file)
        return requireNotNull(bounds(file).outMimeType)
    }

    /**
     * 恢复归档中的原有字节，只校验实际格式，不应用当前发送压缩设置。
     * @param owner 本次导入所有者。
     * @param input 调用方提供的资源流，由本方法关闭。
     * @return 可在消息导入事务中提交的最终图片凭据。
     */
    suspend fun prepareArchive(owner: String, input: InputStream): PreparedFile =
        input.use { source ->
            mFiles.prepareGenerated(owner) { target ->
                // 边复制边检查资源上限，避免先写完超大文件再校验。
                target.outputStream().use { output ->
                    val buffer = ByteArray(8192)
                    var total = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        requireValidImage(total <= MessageImagePolicy.MAX_ORIGINAL_BYTES)
                        output.write(buffer, 0, count)
                    }
                }
                validate(target)
                requireNotNull(bounds(target).outMimeType)
            }
        }

    /**
     * 为候选历史收集资源与受控失败，错误是否阻断发送由最终选择决定。
     *
     * @param messages 包含有序原图附件的候选消息列表。
     * @param captions 同一轮已经投影的描述布局，混发时原图与描述共用附件序号。
     * @return 按消息 ID 组织的就绪资源和不可用原因。
     */
    suspend fun prepareCandidates(
        messages: List<MessageWithImages>,
        captions: Map<Long, ImageCaptionLayout> = emptyMap(),
    ): PromptImagePreparation =
        withContext(Dispatchers.IO) {
            val ready = mutableMapOf<Long, List<LLMImageReference>>()
            val unavailable = mutableMapOf<Long, List<UnavailablePromptImage>>()
            // 按消息和附件原顺序遍历，失败项不能使纯图消息变成空消息。
            for (message in messages) {
                val images = mutableListOf<LLMImageReference>()
                val failures = mutableListOf<UnavailablePromptImage>()
                for (attachment in message.images) {
                    try {
                        val reference = prepareAttachment(attachment)
                        // 描述占用的序号不能分给过滤后的第一张原图。
                        images += if (message.key.messageId in captions) {
                            reference.copy(originalOrdinal = attachment.image.position + 1)
                        } else reference
                    } catch (error: ImageRequestException) {
                        // 超限或原图格式错误同样延迟至最终保留，旧历史被裁剪后不阻断发送。
                        if (error.failure !in setOf(
                                ImageRequestFailure.Missing,
                                ImageRequestFailure.InvalidImage,
                                ImageRequestFailure.OriginalUnsupported,
                                ImageRequestFailure.OriginalTooLarge,
                            )
                        ) throw error
                        failures += UnavailablePromptImage(
                            messageId = message.key.messageId,
                            uuid = attachment.image.imageUuid,
                            position = attachment.image.position,
                            failure = error.failure,
                        )
                    }
                }
                if (images.isNotEmpty()) ready[message.key.messageId] = images
                if (failures.isNotEmpty()) unavailable[message.key.messageId] = failures
            }
            PromptImagePreparation(
                references = ready,
                unavailable = unavailable,
                captions = captions
            )
        }

    /** 只归类明确资源 IO 错误；协程取消和未知程序错误继续传播。 */
    internal suspend fun prepareAttachment(
        attachment: MessageImageWithFile,
    ): LLMImageReference {
        val index = attachment.file ?: throw ImageRequestException(ImageRequestFailure.Missing)
        return try {
            mFiles.withFileLease(index.uuid) { original ->
                describe(uuid = index.uuid, file = original, hash = index.hash)
            }
        } catch (error: IOException) {
            currentCoroutineContext().ensureActive()
            throw ImageRequestException(ImageRequestFailure.InvalidImage)
        }
    }

    /**
     * 严格准备入口供直接发送资源的调用方使用，候选裁剪使用 prepareCandidates。
     *
     * @param messages 本次需要发送的完整消息列表。
     * @return 按消息 ID 组织、保持附件顺序的发送引用。
     * @throws ImageRequestException 任一消息存在缺失或无效图片时抛出。
     */
    suspend fun references(messages: List<MessageWithImages>): Map<Long, List<LLMImageReference>> {
        val prepared = prepareCandidates(messages)
        prepared.unavailable.values.firstOrNull { it.isNotEmpty() }?.first()
            ?.let { unavailablePromptImage ->
                throw ImageRequestException(unavailablePromptImage.failure)
            }
        return prepared.references
    }

    /**
     * 持仓库读取保护消费已提交图片；不按当前设置重新编码历史附件。
     *
     * @param reference 请求准备阶段读取的不可变文件描述。
     * @param block 在读取保护范围内同步消费图片的操作。
     * @return 消费操作的结果。
     */
    suspend fun <T> withSendFile(reference: LLMImageReference, block: (File) -> T): T {
        val temporary = currentCoroutineContext()[ToolImageSession]?.file(reference)
        if (temporary != null) return block(temporary)
        return mFiles.withFileLease(reference.uuid) { file -> block(file) }
    }

    /**
     * 将不可信工具图片校验并重新编码，去除原始文件元数据，临时文件由本轮会话回收。
     * @param bytes 已受传输上限约束的图片。
     * @return 处理后的引用和文件，不写入聊天附件仓库。
     */
    internal suspend fun prepareToolImage(bytes: ByteArray): Pair<LLMImageReference, File> {
        val source = temporaryFile(".source")
        try {
            source.writeBytes(bytes)
            validate(source)
            // 外部资源始终重新编码，自定义尺寸和质量上限仍生效。
            val settings =
                mSettings().takeIf { it.mode == ImageSendMode.Custom } ?: ImageSendSettings()
            val target = temporaryFile(".image")
            try {
                encodeCompressed(original = source, target = target, settings = settings)
                return describe(uuid = target.name, file = target) to target
            } catch (error: Throwable) {
                target.delete()
                throw error
            }
        } finally {
            source.delete()
        }
    }

    /**
     * 为发送和编辑保存统一处理新增附件；已有附件保持不变。
     * - 图片处理可取消且在事务外完成；提交失败只释放处理结果，保留源草稿供重试。
     * - 提交与成功收尾不可中断，避免数据库已提交却仍把原草稿当作待发送图片。
     *
     * @param inputs 本次冻结的有序附件列表。
     * @param commit 接收最终附件并原子提交消息的操作，不应包含网络请求。
     * @return 提交结果。
     */
    suspend fun <T> submit(
        inputs: List<MessageImageInput>,
        commit: suspend (List<MessageImageInput>) -> T,
    ): T = submitWithHashMap(inputs) { finalInputs, _ -> commit(finalInputs) }

    /**
     * 为发送和编辑保存统一处理新增附件，并向提交回调提供「暂存原哈希 → 最终入库哈希」改写表。
     *
     * - 用户在草稿或新增编辑态长按插入的引用携带压缩前的暂存哈希；
     * - 提交回调可据此在落库前将正文中的旧哈希改写为压缩后的最终哈希，避免引用断链。
     *
     * @param inputs 本次冻结的有序附件列表。
     * @param commit 接收最终附件与哈希改写表并原子提交消息的操作，不应包含网络请求。
     * @return 提交结果。
     */
    suspend fun <T> submitWithHashMap(
        inputs: List<MessageImageInput>,
        commit: suspend (List<MessageImageInput>, Map<String, String>) -> T,
    ): T {
        val originals = inputs.filterIsInstance<MessageImageInput.Prepared>().map { it.value }
        require(originals.map { it.handle }.distinct().size == originals.size) {
            "The same image draft cannot be committed twice"
        }
        val generated = mutableListOf<PreparedFile>()
        val hashReplacements = linkedMapOf<String, String>()
        val settings = mSettings()
        try {
            // 同一次提交共用设置快照；记录压缩前后哈希变化以便正文引用同步更新。
            val finalInputs = inputs.map { input ->
                if (input !is MessageImageInput.Prepared) input
                else {
                    val processed = process(input.value, settings).also(generated::add)
                    if (processed.file.hash != input.value.file.hash) {
                        hashReplacements[input.value.file.hash] = processed.file.hash
                    }
                    input.copy(value = processed)
                }
            }
            currentCoroutineContext().ensureActive()
            return withContext(NonCancellable) {
                commit(finalInputs, hashReplacements).also {
                    originals.forEach { preparedFile ->
                        mFiles.releasePrepared(
                            preparedFile
                        )
                    }
                }
            }
        } finally {
            generated.forEach { mFiles.releasePrepared(it) }
        }
    }

    /** 按提交设置生成最终字节和实际 MIME；源草稿保留到整个消息提交成功。 */
    private suspend fun process(prepared: PreparedFile, settings: ImageSendSettings): PreparedFile {
        require(settings.isValid()) { "Invalid image send settings" }
        return mFiles.prepareGenerated(prepared.ownerId) { target ->
            mFiles.withPreparedFile(prepared) { source ->
                validate(source)
                // 原图模式只复制已校验的字节，其他模式只在此次入库前执行一次压缩。
                if (settings.mode == ImageSendMode.Original) {
                    validateSendable(source)
                    source.inputStream().use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                } else {
                    encodeCompressed(source, target, settings)
                }
                requireNotNull(bounds(target).outMimeType) { "Invalid generated image" }
            }
        }
    }

    /**
     * 按气泡清晰展示规则解码图片，同时返回 EXIF 校正后的原始尺寸用于自适应排版。
     *
     * - 常规比例图片解码至最高 960 px 长边，避免高密度屏幕下明显拉伸发虚；
     * - 超长竖图优先使用区域解码截取顶部可视窗口（宽约 640 px），防止长图缩成窄条导致严重模糊；
     * - 无透明通道的 JPEG 优先使用 RGB_565 降低一半内存占用。
     *
     * @param uuid 图片文件 ID。
     * @param prepared 未提交草稿的凭据；历史图片传 null。
     * @return 解码结果与原始尺寸；文件不可用时返回 null，取消继续传播。
     */
    suspend fun loadDisplay(
        uuid: String,
        prepared: PreparedFile? = null,
    ): LoadedDisplayImage? = withContext(Dispatchers.IO) {
        // 未提交的草稿优先读取临时文件，历史图片则在文件租约内解码。
        try {
            if (prepared != null) {
                mFiles.withPreparedFile(prepared) { file ->
                    decodeForDisplay(file)?.copy(hash = prepared.file.hash)
                }
            } else {
                val hash = mFiles.getFileEntity(uuid)?.hash
                mFiles.withFileLease(uuid) { file ->
                    decodeForDisplay(file)?.copy(hash = hash)
                }
            }
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    /**
     * 按需加载列表缩略图或查看器版本；失败返回 null，由 UI 显示缺图占位。
     *
     * @param uuid 图片文件 ID。
     * @param prepared 未提交草稿的凭据；历史图片传 null。
     * @param longEdge 解码结果的最大长边像素数。
     * @return 有界解码后的图片；文件不可用时返回 null，取消继续传播。
     */
    suspend fun load(uuid: String, prepared: PreparedFile? = null, longEdge: Int = 384): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                if (prepared != null) mFiles.withPreparedFile(prepared) { file ->
                    decode(
                        file,
                        longEdge
                    )
                }
                else mFiles.withFileLease(uuid) { file -> decode(file, longEdge) }
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }
        }

    /**
     * 查询已提交历史附件对应的内容 SHA-256 哈希，供查看器生成 Markdown 引用语法。
     *
     * @param uuid 已提交的历史图片 UUID。
     * @return 规范化的 64 位小写 SHA-256；记录不存在时返回 null。
     */
    suspend fun resolveCommittedHash(uuid: String): String? = withContext(Dispatchers.IO) {
        mFiles.getFileEntity(uuid)?.hash?.takeIf { hash -> MarkdownImageUri.isValidSha256(hash) }
    }

    /**
     * 为在线 Markdown 图片解析保存元数据。
     *
     * @param target 当前预览的在线图片目标。
     * @return 用于系统文档创建器的 MIME 类型和默认文件名。
     * @throws ImageRequestException 格式不受支持时抛出。
     */
    suspend fun exportRemoteMarkdownMetadata(
        target: MarkdownImageTarget.RemoteUrl,
    ): ImageExportMetadata = withContext(Dispatchers.IO) {
        val mimeType = probeRemoteImageMimeType(target.url)
        val extension = extensionForMimeType(mimeType)
            ?: throw ImageRequestException(ImageRequestFailure.InvalidImage)
        ImageExportMetadata(mimeType = mimeType, fileName = "image.$extension")
    }

    /**
     * 将当前预览的在线 Markdown 图片保存至用户选择的文档 URI。
     *
     * @param target 当前预览的在线图片目标。
     * @param destination 用户确认的目标文档 URI。
     */
    suspend fun saveRemoteMarkdownImage(
        target: MarkdownImageTarget.RemoteUrl,
        destination: Uri,
    ) = withContext(Dispatchers.IO) {
        downloadRemoteImageToUri(url = target.url, destination = destination)
    }

    /**
     * 校验原始文件并生成保存元数据，不信任选图来源声明的 MIME。
     *
     * @param uuid 图片文件 ID。
     * @param prepared 尚未持久化的草稿凭据；历史图片传 null。
     * @return 与原始字节格式一致的 MIME 和带扩展名的默认文件名。
     * @throws ImageRequestException 图片格式无效或文件缺失时抛出。
     */
    suspend fun exportMetadata(uuid: String, prepared: PreparedFile? = null): ImageExportMetadata {
        // 在文件仓库保护范围内检查实际容器，草稿和历史图片都以当前字节为准。
        val inspect: suspend (File) -> ImageExportMetadata = { original ->
            validate(original)
            val mimeType = bounds(original).outMimeType
            val extension = when (mimeType) {
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/heic" -> "heic"
                "image/heif" -> "heif"
                else -> throw ImageRequestException(ImageRequestFailure.InvalidImage)
            }
            ImageExportMetadata(mimeType, "image.$extension")
        }
        // 草稿与历史文件沿用各自的所有权保护，IO 由文件仓库调度。
        return if (prepared != null) mFiles.withPreparedFile(prepared, inspect)
        else mFiles.withFileLease(uuid, inspect)
    }

    /**
     * 用户显式保存图片时复制仓库字节，不导出内部路径。
     *
     * @param uuid 选择器启动前冻结的图片文件 ID。
     * @param destination 用户确认的目标文档 URI。
     * @param prepared 未提交草稿的凭据；历史图片传 null。
     */
    suspend fun save(uuid: String, destination: Uri, prepared: PreparedFile? = null) {
        val copy: suspend (File) -> Unit = { original ->
            val output = mContext.contentResolver.openOutputStream(destination)
                ?: error("Could not save the image")
            output.use { target ->
                original.inputStream().use { fileInputStream -> fileInputStream.copyTo(target) }
            }
        }
        if (prepared != null) mFiles.withPreparedFile(prepared, copy)
        else mFiles.withFileLease(uuid, copy)
    }

    /** 读取已入库图片的实际元数据，历史请求不再依赖发送设置。 */
    private fun describe(uuid: String, file: File, hash: String? = null): LLMImageReference {
        // 以文件实际尺寸计量请求，避免沿用预览缩放后的尺寸。
        val bounds = bounds(file)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw ImageRequestException(ImageRequestFailure.InvalidImage)
        }
        validateSendable(file)
        val rotation =
            runCatching { ExifInterface(file).rotationDegrees }.getOrDefault(defaultValue = 0)
        val swap = rotation == 90 || rotation == 270
        val normalizedHash =
            hash?.trim()?.lowercase()?.takeIf { MarkdownImageUri.isValidSha256(it) }
        return LLMImageReference(
            uuid = uuid,
            mimeType = bounds.outMimeType,
            width = if (swap) bounds.outHeight else bounds.outWidth,
            height = if (swap) bounds.outWidth else bounds.outHeight,
            byteCount = file.length(),
            hash = normalizedHash,
        )
    }

    /** 原图模式与历史读取共用协议支持范围，禁止发送不支持或超过硬上限的文件。 */
    private fun validateSendable(file: File) {
        val bounds = bounds(file)
        if (bounds.outMimeType !in setOf("image/jpeg", "image/png", "image/webp")) {
            throw ImageRequestException(ImageRequestFailure.OriginalUnsupported)
        }
        if (file.length() > MessageImagePolicy.MAX_SEND_BYTES
            || maxOf(bounds.outWidth, bounds.outHeight) > 8000
        ) {
            throw ImageRequestException(ImageRequestFailure.OriginalTooLarge)
        }
    }

    /** 透明图片保留 Alpha；逐步缩小高噪声图片，直到实际文件满足用户上限。 */
    private suspend fun encodeCompressed(
        original: File,
        target: File,
        settings: ImageSendSettings
    ) {
        // 自动模式保留既有采样和质量，自定义模式额外施加宽高包围框。
        val edge =
            if (settings.mode == ImageSendMode.Custom) maxOf(settings.maxWidth, settings.maxHeight)
            else MessageImagePolicy.SEND_LONG_EDGE
        var bitmap =
            decode(original, edge) ?: throw ImageRequestException(ImageRequestFailure.InvalidImage)
        try {
            val (width, height) = settings.fitDimensions(bitmap.width, bitmap.height)
            if (width != bitmap.width || height != bitmap.height) {
                val scaled = bitmap.scale(width, height)
                bitmap.recycle()
                bitmap = scaled
            }
            // 不依赖压缩质量与文件大小单调对应，使用真实编码结果检查预算。
            while (true) {
                currentCoroutineContext().ensureActive()
                FileOutputStream(target).use { output ->
                    val format =
                        if (bitmap.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
                    if (!bitmap.compress(format, 85, output)) throw ImageRequestException(
                        ImageRequestFailure.InvalidImage
                    )
                }
                if (target.length() <= settings.maxBytes) break
                if (maxOf(bitmap.width, bitmap.height) <= 128) throw ImageRequestException(
                    ImageRequestFailure.InvalidImage
                )
                val scaled = bitmap.scale(
                    width = (bitmap.width * 0.75).roundToInt().coerceAtLeast(1),
                    height = (bitmap.height * 0.75).roundToInt().coerceAtLeast(1),
                )
                bitmap.recycle()
                bitmap = scaled
            }
        } finally {
            bitmap.recycle()
        }
    }

    /** 使用所有图片入口共用的格式与资源限制校验原始文件。 */
    private fun validate(file: File) {
        MessageImageValidator.mimeType(file)
    }

    /** 解码和格式限制属于受控资源错误，不能与程序性 require 混淆。 */
    private fun requireValidImage(valid: Boolean) {
        if (!valid) throw ImageRequestException(ImageRequestFailure.InvalidImage)
    }

    /** 将受支持的图像 MIME 映射为文件扩展名。 */
    private fun extensionForMimeType(mimeType: String?): String? = when (mimeType?.lowercase()) {
        "image/jpeg", "image/jpg" -> "jpg"
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        "image/heic" -> "heic"
        "image/heif" -> "heif"
        else -> null
    }

    /** 通过 HEAD/GET 嗅探远程图片的保存 MIME，优先参考服务端声明并在缺失时按扩展名兜底。 */
    private suspend fun probeRemoteImageMimeType(url: String): String {
        val call = mMarkdownHttpClient.client.newCall(
            Request.Builder().url(url).head().build(),
        )
        val headerMime = try {
            withBlockingIoCancellation({ call.cancel() }) {
                call.execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                }
            }
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
        if (extensionForMimeType(headerMime) != null) return requireNotNull(headerMime)
        // 某些图床拒绝 HEAD 或返回泛用类型，按路径扩展名推断兜底，未识别时默认 PNG。
        val lowerPath = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            lowerPath.endsWith(".jpg") || lowerPath.endsWith(".jpeg") -> "image/jpeg"
            lowerPath.endsWith(".webp") -> "image/webp"
            lowerPath.endsWith(".gif") -> "image/gif"
            lowerPath.endsWith(".heic") -> "image/heic"
            lowerPath.endsWith(".heif") -> "image/heif"
            else -> "image/png"
        }
    }

    /** 流式下载在线图片至目标文档 URI，限制最大体积并在协程取消时立即中止网络调用。 */
    private suspend fun downloadRemoteImageToUri(url: String, destination: Uri) {
        // 将协程取消传给在途请求，流式写出时仍需检查实际下载量。
        val call = mMarkdownHttpClient.client.newCall(Request.Builder().url(url).get().build())
        withBlockingIoCancellation({ call.cancel() }) {
            call.execute().use { response ->
                if (!response.isSuccessful) throw ImageRequestException(ImageRequestFailure.Missing)
                val body = response.body ?: throw ImageRequestException(ImageRequestFailure.Missing)
                val output = mContext.contentResolver.openOutputStream(destination)
                    ?: error("Could not save the image")
                output.use { target ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(8192)
                        var copied = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            copied += count
                            requireValidImage(copied <= MessageImagePolicy.MAX_ORIGINAL_BYTES)
                            target.write(buffer, 0, count)
                        }
                    }
                }
            }
        }
    }

    /** 读取像素信息，不分配整图内存。 */
    private fun bounds(file: File): BitmapFactory.Options = BitmapFactory.Options().apply {
        inJustDecodeBounds = true
        BitmapFactory.decodeFile(file.absolutePath, this)
    }

    /**
     * 按气泡展示需求智能解码本地图片并附带真实方向尺寸。
     *
     * - 超长竖图优先区域解码顶部可视窗口，确保显示宽度达到约 640 px 而非被长边压缩；
     * - 超宽全景图适当放宽长边至 1440 px，避免高度过矮发虚；
     * - 常规比例解码至 960 px 长边，JPEG 优先使用 RGB_565 减少一半内存占用。
     */
    private fun decodeForDisplay(file: File): LoadedDisplayImage? {
        val imageBounds = bounds(file)
        if (imageBounds.outWidth <= 0 || imageBounds.outHeight <= 0) return null
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        val rotation = exif?.rotationDegrees ?: 0
        val flipped = exif?.isFlipped == true
        val swap = rotation == 90 || rotation == 270
        val orientedWidth = if (swap) imageBounds.outHeight else imageBounds.outWidth
        val orientedHeight = if (swap) imageBounds.outWidth else imageBounds.outHeight
        val originalSize = MessageImageSize(width = orientedWidth, height = orientedHeight)
        val naturalRatio = originalSize.aspectRatio
        val preferredConfig = if (imageBounds.outMimeType == "image/jpeg") {
            Bitmap.Config.RGB_565
        } else {
            Bitmap.Config.ARGB_8888
        }
        // 超长竖图尝试只解码顶部 1:2 视窗区域，避免整图按长边压缩导致宽度严重失真。
        if (naturalRatio < LONG_PORTRAIT_DECODE_RATIO) {
            val regionBitmap = decodeTopPortraitRegion(
                file = file,
                rawWidth = imageBounds.outWidth,
                rawHeight = imageBounds.outHeight,
                orientedWidth = orientedWidth,
                orientedHeight = orientedHeight,
                rotation = rotation,
                flipped = flipped,
                preferredConfig = preferredConfig,
            )
            if (regionBitmap != null) {
                return LoadedDisplayImage(bitmap = regionBitmap, originalSize = originalSize)
            }
        }
        // 超宽图放宽长边至 1440 px 以保住高度清晰度；其余比例解码至 960 px 长边。
        val targetEdge = if (naturalRatio > WIDE_PANORAMA_DECODE_RATIO) {
            DISPLAY_WIDE_LONG_EDGE_PX
        } else {
            DISPLAY_TARGET_EDGE_PX
        }
        val bitmap = decode(
            file = file,
            edge = targetEdge,
            preferredConfig = preferredConfig,
        ) ?: return null
        return LoadedDisplayImage(bitmap = bitmap, originalSize = originalSize)
    }

    /** 使用 BitmapRegionDecoder 截取超长竖图的顶部可视区域并按目标宽度清晰缩放。 */
    private fun decodeTopPortraitRegion(
        file: File,
        rawWidth: Int,
        rawHeight: Int,
        orientedWidth: Int,
        orientedHeight: Int,
        rotation: Int,
        flipped: Boolean,
        preferredConfig: Bitmap.Config,
    ): Bitmap? {
        // 带镜像翻转的方向组合较少见，直接回退整图解码以简化坐标映射。
        if (flipped) return null
        val cropHeight = (orientedWidth * 2).coerceAtMost(orientedHeight)
        val rawRect = when (rotation) {
            0 -> Rect(0, 0, rawWidth, cropHeight)
            180 -> Rect(0, (rawHeight - cropHeight).coerceAtLeast(0), rawWidth, rawHeight)
            90 -> Rect(0, 0, cropHeight.coerceAtMost(rawWidth), rawHeight)
            270 -> Rect((rawWidth - cropHeight).coerceAtLeast(0), 0, rawWidth, rawHeight)
            else -> return null
        }
        if (rawRect.width() <= 0 || rawRect.height() <= 0) return null
        val decoder = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(file.absolutePath)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
        }.getOrNull() ?: return null
        return try {
            var sample = 1
            while (orientedWidth / (sample * 2) >= DISPLAY_LONG_PORTRAIT_WIDTH_PX) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = preferredConfig
            }
            var bitmap = decoder.decodeRegion(rawRect, options) ?: return null
            if (rotation != 0) {
                val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
                val rotated =
                    Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
                if (rotated !== bitmap) bitmap.recycle()
                bitmap = rotated
            }
            // 将顶部区域精准缩放到气泡清晰宽度，避免超高分辨率原图占用过多堆内存。
            val ratio = DISPLAY_LONG_PORTRAIT_WIDTH_PX.toFloat() / bitmap.width.toFloat()
            if (ratio >= 1f) return bitmap
            val scaled = bitmap.scale(
                width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
                height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
            )
            if (scaled !== bitmap) bitmap.recycle()
            scaled
        } catch (_: Exception) {
            null
        } finally {
            decoder.recycle()
        }
    }

    /** 有界采样后应用全部 EXIF 镜像及旋转方向，最后精确限制长边。 */
    private fun decode(
        file: File,
        edge: Int,
        preferredConfig: Bitmap.Config = Bitmap.Config.ARGB_8888,
    ): Bitmap? {
        val bounds = bounds(file)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        // 自定义上限可达 4096 px，额外约束采样像素，避免原图及旋转副本同时撑满堆内存。
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > edge * 2
            || bounds.outWidth.toLong() * bounds.outHeight / sample / sample > 4096L * 4096
        ) {
            sample *= 2
        }
        var bitmap = BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = preferredConfig
            },
        ) ?: return null
        // ExifInterface 统一表示旋转和水平翻转，涵盖八种方向。
        val exif = runCatching { ExifInterface(file) }.getOrNull()
        val matrix = Matrix().apply {
            if (exif?.isFlipped == true) postScale(-1f, 1f)
            postRotate((exif?.rotationDegrees ?: 0).toFloat())
        }
        val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (oriented !== bitmap) bitmap.recycle()
        bitmap = oriented
        val ratio = edge.toFloat() / maxOf(bitmap.width, bitmap.height)
        if (ratio >= 1f) return bitmap
        val scaled = bitmap.scale(
            width = (bitmap.width * ratio).roundToInt().coerceAtLeast(1),
            height = (bitmap.height * ratio).roundToInt().coerceAtLeast(1),
        )
        if (scaled !== bitmap) bitmap.recycle()
        return scaled
    }

    private companion object {
        const val DISPLAY_TARGET_EDGE_PX = 960
        const val DISPLAY_WIDE_LONG_EDGE_PX = 1440
        const val DISPLAY_LONG_PORTRAIT_WIDTH_PX = 640
        const val LONG_PORTRAIT_DECODE_RATIO = 0.50f
        const val WIDE_PANORAMA_DECODE_RATIO = 2.2f
    }
}
