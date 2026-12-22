package me.kafuuneko.rpclient.libs.vector

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.PriorityQueue
import kotlin.math.abs
import me.kafuuneko.rpclient.libs.llm.embedding.MAX_DIMENSION
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.utils.stripThinkBlocks

/** 使用确定的 UTF-8 正文键，避免条目改写或恢复后误用相同 ID 的向量。 */
internal fun vectorHash(text: String): String {
    val alphabet = "0123456789abcdef"
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return buildString(64) {
        for (byte in digest) {
            append(alphabet[(byte.toInt() and 255) shr 4])
            append(alphabet[byte.toInt() and 15])
        }
    }
}

/**
 * 消息按时间正序输入，查询按从新到旧拼接。
 * - 当上下文不包含 think 块时先剥离推理段，避免纯思考消息占用近期窗口名额。
 * - 优先保留完整的近期消息，单条超限时跳过开头的 UTF-8 续字节。
 */
internal fun vectorQuery(
    messages: List<String>,
    count: Int,
    includeThinkInContext: Boolean = false,
): String {
    val recent = messages.asReversed().asSequence()
        .map { if (includeThinkInContext) it.trim() else it.stripThinkBlocks() }
        .filter { it.isNotEmpty() }.take(count).toList()
    val parts = mutableListOf<String>()
    var remaining = 4096
    for (text in recent) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.size > remaining) {
            // 只截断最新一条超长消息，跳过 UTF-8 续字节以保留完整字符。
            if (parts.isNotEmpty()) break
            var offset = bytes.size - remaining
            while (bytes[offset].toInt() and 0xc0 == 0x80) offset++
            return String(bytes, offset, bytes.size - offset, Charsets.UTF_8)
        }
        parts += text
        remaining -= bytes.size + 1
    }
    return parts.joinToString("\n")
}

/** 输入必须已按正文去重并移除超长段落，按数量和字节双重限制打包。 */
internal fun vectorBatches(texts: Map<String, String>): List<Map<String, String>> {
    val batches = mutableListOf<Map<String, String>>()
    var batch = linkedMapOf<String, String>()
    var bytes = 0
    for ((hash, text) in texts) {
        val size = text.toByteArray().size
        require(size in 1..MAX_INPUT_BYTES)
        // 先提交已有整段，再从下一批开始放入将导致超限的正文。
        if (batch.size == 16 || bytes + size > 64 * 1024) {
            batches += batch
            batch = linkedMapOf()
            bytes = 0
        }
        batch[hash] = text
        bytes += size
    }
    if (batch.isNotEmpty()) batches += batch
    return batches
}

internal const val MAX_INPUT_BYTES = 16 * 1024

/** 小端 Float32 是本机缓存的固定格式。 */
internal fun FloatArray.vectorBlob(): ByteArray {
    val bytes = ByteBuffer.allocate(size * 4).order(ByteOrder.LITTLE_ENDIAN)
    bytes.asFloatBuffer().put(this)
    return bytes.array()
}

/**
 * 对有独立上限的世界书先保留书内候选，再按会话的总上限合并。
 * - 同文只算一次点积，候选仍按条目分别竞争。
 * - 同分淘汰较大 ID，结果不依赖 SQLite 的读取顺序。
 */
internal class VectorRanking(
    private val mQuery: FloatArray,
    private val mThreshold: Double,
    private val mLimit: Int,
    private val mBookByEntry: Map<Long, Lorebook> = emptyMap(),
) {
    private data class Hit(val id: Long, val score: Double)

    private val mOrder = compareBy<Hit> { it.score }.thenByDescending { it.id }
    private val mHeap = PriorityQueue(mLimit, mOrder)
    private val mBookHeaps = mutableMapOf<Long, PriorityQueue<Hit>>()
    private val mValues = FloatArray(mQuery.size)

    /**
     * 拒绝损坏的长度、维度、非有限数和非单位向量。
     *
     * @param row 当前内容的向量缓存。
     * @param ids 共享该正文的候选条目标识。
     */
    fun accept(row: CachedEmbedding, ids: List<Long>) {
        if (row.dimension !in 1..MAX_DIMENSION || row.dimension != mQuery.size ||
            row.vectorBlob.size != row.dimension * 4
        ) return
        // 批量解码到本轮共享的工作区，避免在 Android 上逐维调用 FloatBuffer.get。
        ByteBuffer.wrap(row.vectorBlob).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(mValues)
        var dot = 0.0
        var norm = 0.0
        for (i in mQuery.indices) {
            val value = mValues[i].toDouble()
            norm += value * value
            dot += value * mQuery[i]
        }
        if (!dot.isFinite() || abs(norm - 1) > 0.00001) return
        // 阈值包含等号；相似度不参与后续关键词分组打分。
        val score = dot.coerceIn(-1.0, 1.0)
        for (id in ids) offer(id, score)
    }

    /** 先在各自的书内筛选，避免一本书占满全局名额后又被单本上限裁掉。 */
    private fun offer(id: Long, score: Double) {
        val book = mBookByEntry[id]
        if (book?.vectorEnabled == false) return
        val custom = book?.takeIf { it.vectorEnabled == true }
        val threshold = custom?.vectorThreshold?.takeIf { it in 0.0..1.0 } ?: mThreshold
        if (score < threshold) return
        val limit = custom?.vectorLimit?.coerceIn(1, mLimit) ?: mLimit
        val heap = if (custom == null || limit == mLimit) mHeap else {
            mBookHeaps.getOrPut(custom.id) { PriorityQueue(limit, mOrder) }
        }
        heap.offer(Hit(id, score))
        if (heap.size > limit) heap.poll()
    }

    /**
     * 返回相似度降序、ID 升序的稳定快照。
     *
     * @return 按相似度排序的条目得分。
     */
    fun result(): Map<Long, Double> =
        (mHeap + mBookHeaps.values.flatten()).sortedWith(mOrder.reversed())
            .take(mLimit).associate { it.id to it.score }
}
