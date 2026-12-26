package me.kafuuneko.rpclient.libs.room

import okio.Buffer
import okio.Source
import okio.Timeout

/**
 * 将数据库分块按需拼接成连续的字节流，供解码器跨块读取。
 * - 仅保留当前块，提前关闭时无需扫描剩余记录。
 * - 调用方负责在同一数据快照内完成读取。
 *
 * @param mChunk 按从零开始的序号读取非空分块，到达末尾时返回 null。
 */
internal class ChunkSource(private val mChunk: (Int) -> ByteArray?) : Source {
    private val mPending = Buffer()
    private var mPosition = 0

    /**
     * 按需从数据库分块读取内容，避免一次装入整个载荷。
     *
     * @param sink 接收数据的缓冲区。
     * @param byteCount 本次最多读取的字节数。
     * @return 实际读取长度，结束时为负一。
     */
    override fun read(sink: Buffer, byteCount: Long): Long {
        if (byteCount == 0L) return 0L
        if (mPending.exhausted()) mPending.write(mChunk(mPosition++) ?: return -1L)
        return mPending.read(sink, byteCount)
    }

    /**
     * 声明本地分块读取不使用网络超时。
     *
     * @return 本地读取的超时策略。
     */
    override fun timeout() = Timeout.NONE

    /** 释放尚未消费的数据缓冲。 */
    override fun close() = mPending.clear()
}
