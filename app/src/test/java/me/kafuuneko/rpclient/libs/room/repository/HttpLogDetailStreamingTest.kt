package me.kafuuneko.rpclient.libs.room.repository

import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证 HTTP 日志连续预览、解压截断代理对边界及无损流式 Base64 编码。 */
class HttpLogDetailStreamingTest {
    @Test
    fun readHttpLogPreviewDecompressesGzipAndProtectsSurrogateBoundary() {
        val rawText = "a".repeat(9) + "🙂" + "tail"
        val gzipped = ByteArrayOutputStream().use { out ->
            GZIPOutputStream(out).use { gzip -> gzip.write(rawText.toByteArray(Charsets.UTF_8)) }
            out.toByteArray()
        }
        val chunks = listOf(
            gzipped.copyOfRange(0, gzipped.size / 2),
            gzipped.copyOfRange(gzipped.size / 2, gzipped.size),
        )
        val log =
            sampleLog(responseHeaders = "Content-Type: text/plain; charset=utf-8\r\nContent-Encoding: gzip\r\n")

        // 截断上限恰好落在 10 个 UTF-16 字符（emoji 高代理项位置）时应回退一格避免半个代理对。
        val truncated = readHttpLogPreview(
            log = log,
            response = true,
            maxChars = 10,
            rawBytes = gzipped.size.toLong(),
            chunk = chunks::getOrNull,
        )
        assertFalse(truncated.binary)
        assertTrue(truncated.hasMore)
        assertEquals("a".repeat(9), truncated.body)

        // 预算充足时应完整返回解码后的全部字符且标记无更多内容。
        val full = readHttpLogPreview(
            log = log,
            response = true,
            maxChars = 64,
            rawBytes = gzipped.size.toLong(),
            chunk = chunks::getOrNull,
        )
        assertFalse(full.binary)
        assertFalse(full.hasMore)
        assertEquals(rawText, full.body)
        assertEquals(rawText, readFullHttpTextIfWithin(log, true, 64, chunks::getOrNull))
        assertNull(readFullHttpTextIfWithin(log, true, 5, chunks::getOrNull))
    }

    @Test
    fun readHttpLogPreviewMarksBinaryAndCorruptGzipAsBinaryWithoutLoadingText() {
        val imageBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        val binaryLog = sampleLog(responseHeaders = "Content-Type: image/png\r\n")
        val binaryPreview = readHttpLogPreview(
            log = binaryLog,
            response = true,
            maxChars = 64,
            rawBytes = imageBytes.size.toLong(),
            chunk = { index -> if (index == 0) imageBytes else null },
        )
        assertTrue(binaryPreview.binary)
        assertEquals("", binaryPreview.body)
        assertEquals(4L, binaryPreview.rawBytes)

        // 损坏的 gzip 流降级为二进制原始文件导出，不抛出未捕获异常。
        val corruptLog =
            sampleLog(responseHeaders = "Content-Type: application/json\r\nContent-Encoding: gzip\r\n")
        val corruptPreview = readHttpLogPreview(
            log = corruptLog,
            response = true,
            maxChars = 64,
            rawBytes = imageBytes.size.toLong(),
            chunk = { index -> if (index == 0) imageBytes else null },
        )
        assertTrue(corruptPreview.binary)
        assertEquals("", corruptPreview.body)

        // PDF 应直接归类为二进制响应，避免调试预览尝试按 UTF-8 文本解码。
        val pdfBytes = "%PDF-1.7\n".toByteArray(Charsets.US_ASCII)
        val pdfLog = sampleLog(responseHeaders = "Content-Type: application/pdf\r\n")
        val pdfPreview = readHttpLogPreview(
            log = pdfLog,
            response = true,
            maxChars = 64,
            rawBytes = pdfBytes.size.toLong(),
            chunk = { index -> if (index == 0) pdfBytes else null },
        )
        assertTrue(pdfPreview.binary)
        assertEquals("", pdfPreview.body)
    }

    @Test
    fun streamBase64HttpBodyChunksMatchesSingleShotBase64AcrossIrregularChunks() {
        val payload = ByteArray(7_001) { index -> (index * 31).toByte() }
        // 刻意使用非 3 字节倍数的分块大小，验证流式 Base64 不会在中间插入非法填充。
        val chunks = listOf(
            payload.copyOfRange(0, 1_000),
            payload.copyOfRange(1_000, 3_505),
            payload.copyOfRange(3_505, 7_001),
        )
        val output = ByteArrayOutputStream()
        streamBase64HttpBodyChunks(chunk = chunks::getOrNull, output = output)
        val streamedBase64 = output.toString(Charsets.US_ASCII.name())
        val expectedBase64 = Base64.getEncoder().encodeToString(payload)
        assertEquals(expectedBase64, streamedBase64)
        assertArrayEquals(payload, Base64.getDecoder().decode(streamedBase64))
    }

    private fun sampleLog(responseHeaders: String): HttpRequestLog = HttpRequestLog(
        id = 1L,
        startedAt = 1_760_000_000_000L,
        method = "POST",
        url = "https://example.invalid/api",
        requestHeaders = "",
        protocol = "h2",
        status = 200,
        message = "OK",
        responseHeaders = responseHeaders,
        durationMillis = 100L,
        error = null,
    )
}
