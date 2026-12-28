package me.kafuuneko.rpclient.libs.room

import java.io.Reader
import okio.buffer

/** 同一行可能同时包含正文、扩展和底稿，每列只把首块放入查询窗口。 */
internal const val TEXT_CHUNK_BYTES = 256 * 1024

/**
 * 在调用方的读事务中还原 SQLite 非空文本列。
 *
 * - 短字段直接解码首块，普通列表不为每行追加查询。
 * - SQLite 的 BLOB 偏移从一开始。按字节续读，用同一解码器处理跨块的多字节字符。
 * - 空字符串在部分 SQLite 版本上切片为空值；整块结尾需要再探测一次。
 *
 * @param first 与元数据一起查出的首块。
 * @param readPart 按起始字节读取同一行的下一块。
 * @return 完整的 UTF-8 文本。
 */
internal fun readChunkedText(first: ByteArray?, readPart: (Int) -> ByteArray?): String {
    if (first == null) return ""
    if (first.size < TEXT_CHUNK_BYTES) return first.decodeToString()

    return chunkedTextReader(first, readPart).use { it.readText() }
}

/**
 * 将首块与后续 SQLite 切片接入同一解码器。迁移可直接流式解析，无需生成整份底稿字符串。
 * @param first 非空的首块。
 * @param readPart 按从一开始的字节位置续读。
 * @return 由调用方关闭的 UTF-8 字符流。
 */
internal fun chunkedTextReader(first: ByteArray, readPart: (Int) -> ByteArray?): Reader {
    // 末块可能比请求长度短，后续读取应直接报告流结束。
    var exhausted = first.size < TEXT_CHUNK_BYTES
    val source = ChunkSource { index ->
        if (index == 0) return@ChunkSource first
        if (exhausted) return@ChunkSource null
        val bytes = readPart(index * TEXT_CHUNK_BYTES + 1)
        exhausted = bytes == null || bytes.size < TEXT_CHUNK_BYTES
        bytes?.takeIf { it.isNotEmpty() }
    }
    return source.buffer().inputStream().reader(Charsets.UTF_8)
}
