package me.kafuuneko.rpclient.libs.media

import java.io.Closeable
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.llm.model.LLMImageReference
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy

/**
 * 单次连续运行共享的工具图片，HTTP 与 MCP 使用同一份解码预算。
 * - 按原始内容去重，串行解码以限制峰值内存。
 * - 文件仅由当前协程中的引用访问，暂停、取消或结束均释放。
 */
internal class ToolImageSession(
    private val mRuntime: MessageImageRuntime,
    var enabled: Boolean,
) : AbstractCoroutineContextElement(Key), Closeable {
    companion object Key : CoroutineContext.Key<ToolImageSession>

    private val mLock = Mutex()
    private val mImages = mutableMapOf<String, LLMImageReference>()
    private val mFiles = mutableMapOf<LLMImageReference, File>()

    /**
     * 无效或超限的图片只保留原工具结果，不影响同批文本。
     *
     * @param bytes 工具返回的原始图片字节。
     * @return 本轮可用的图片引用，无法接收时为空。
     */
    suspend fun prepare(bytes: ByteArray): LLMImageReference? = withContext(Dispatchers.IO) {
        if (!enabled || bytes.isEmpty() || bytes.size > MessageImagePolicy.MAX_ORIGINAL_BYTES) return@withContext null
        mLock.withLock {
            val key = MessageDigest.getInstance("SHA-256").digest(bytes).contentToString()
            mImages[key]?.let { return@withLock it }
            if (mImages.size >= MessageImagePolicy.MAX_IMAGES_PER_REQUEST) return@withLock null
            // 在切回调用协程前接管文件，取消也不会遗失已创建的资源。
            try {
                val (reference, file) = mRuntime.prepareToolImage(bytes)
                mFiles[reference] = file
                mImages[key] = reference
                reference
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }

    /**
     * 请求编码阶段只读取本轮已经登记的临时文件。
     *
     * @param reference 编码器请求的图片引用。
     * @return 本轮登记的临时文件，未登记时为空。
     */
    fun file(reference: LLMImageReference): File? = mFiles[reference]

    /** 释放本轮临时图片。 */
    override fun close() {
        mFiles.values.forEach { it.delete() }
        mFiles.clear()
        mImages.clear()
    }
}
