package me.kafuuneko.rpclient.feature.httplog.model

import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogHeaderItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证 HTTP 日志展示辅助函数的 URL 拆分、重复头部保留、正文分块投影与格式探测边界。 */
class HttpLogFormatterTest {
    @Test
    fun parseHttpLogUrlSplitsSchemeHostPortAndQuery() {
        val standard = parseHttpLogUrl("https://api.openai.com/v1/chat/completions?stream=true")
        assertEquals("https", standard.scheme)
        assertEquals("api.openai.com", standard.host)
        assertEquals("/v1/chat/completions?stream=true", standard.path)

        val localPort = parseHttpLogUrl("http://127.0.0.1:11434/api/tags")
        assertEquals("http", localPort.scheme)
        assertEquals("127.0.0.1:11434", localPort.host)
        assertEquals("/api/tags", localPort.path)

        val fallback = parseHttpLogUrl("not a valid url")
        assertEquals("", fallback.scheme)
        assertEquals("", fallback.host)
        assertEquals("not a valid url", fallback.path)
    }

    @Test
    fun parseHttpHeadersPreservesOrderDuplicatesAndValueColons() {
        val raw = "Cookie: a=1\r\nDate: Fri, 18 Dec 2026 12:34:56 GMT\r\nCookie: b=2\r\n\r\n"
        val headers = parseHttpHeaders(raw)
        assertEquals(
            listOf(
                HttpLogHeaderItem(name = "Cookie", value = "a=1"),
                HttpLogHeaderItem(name = "Date", value = "Fri, 18 Dec 2026 12:34:56 GMT"),
                HttpLogHeaderItem(name = "Cookie", value = "b=2"),
            ),
            headers,
        )
        assertEquals("b=2", extractHeaderValue(headers, "cookie"))
    }

    @Test
    fun analyzeHttpBodyDistinguishesCompleteJsonTruncatedJsonSseAndBinary() {
        val minifiedJson = """{"model":"gpt-4o","ok":true}"""
        val complete = analyzeHttpBody(
            rawBody = minifiedJson,
            contentType = "application/json; charset=utf-8",
            isBinary = false,
            hasMore = false,
            rawBytes = minifiedJson.length.toLong(),
        )
        assertNotNull(complete.formattedBody)
        assertTrue(complete.isJsonContent)
        assertTrue(complete.canOpenJsonViewer)
        assertFalse(complete.isEventStream)

        // 已经格式化且与原文一致的 JSON 不再提供无变化切换，但仍允许高亮和打开 JSON 查看器。
        val alreadyFormatted = analyzeHttpBody(
            rawBody = complete.formattedBody.orEmpty(),
            contentType = "application/json",
            isBinary = false,
            hasMore = false,
            rawBytes = 128L,
        )
        assertNull(alreadyFormatted.formattedBody)
        assertTrue(alreadyFormatted.isJsonContent)
        assertTrue(alreadyFormatted.canOpenJsonViewer)

        // 预览截断但传输体积处于安全预算内的 JSON 仍允许点击按需读取完整树视图。
        val truncatedWithinBudget = analyzeHttpBody(
            rawBody = """{"choices":[{"delta":{"content":"hi""",
            contentType = "application/json",
            isBinary = false,
            hasMore = true,
            rawBytes = 256_000L,
        )
        assertNull(truncatedWithinBudget.formattedBody)
        assertTrue(truncatedWithinBudget.isJsonContent)
        assertTrue(truncatedWithinBudget.canOpenJsonViewer)

        // 超出 JSON 查看器预算的超大载荷关闭查看器入口，引导用户通过文件导出。
        val truncatedTooLarge = analyzeHttpBody(
            rawBody = """{"image":"AAAA""",
            contentType = "application/json",
            isBinary = false,
            hasMore = true,
            rawBytes = 2_097_152L,
        )
        assertFalse(truncatedTooLarge.canOpenJsonViewer)

        val sse = analyzeHttpBody(
            rawBody = "event: message\ndata: {}\n\n",
            contentType = "text/event-stream; charset=utf-8",
            isBinary = false,
            hasMore = false,
            rawBytes = 32L,
        )
        assertTrue(sse.isEventStream)
        assertFalse(sse.isJsonContent)
        assertFalse(sse.canOpenJsonViewer)

        val binary = analyzeHttpBody(
            rawBody = "",
            contentType = "image/png",
            isBinary = true,
            hasMore = false,
            rawBytes = 4096L,
        )
        assertNull(binary.formattedBody)
        assertFalse(binary.isJsonContent)
        assertFalse(binary.isEventStream)
    }

    @Test
    fun buildHttpBodyBlocksPreservesFullTextAndProjectsJsonTokensWithinBounds() {
        val longValue = "x".repeat(3000)
        val json = """{"first":"$longValue","count":42}"""
        val blocks = buildHttpBodyBlocks(text = json, isJsonContent = true)
        assertTrue(blocks.size >= 2)
        assertEquals(json, blocks.joinToString(separator = "") { block -> block.text })
        blocks.forEach { block ->
            block.jsonTokens.forEach { token ->
                assertTrue(token.start in 0 until block.text.length)
                assertTrue(token.end in (token.start + 1)..block.text.length)
            }
        }
    }

    /** KB 切换到整数精度后，末尾的零仍属于有效数字。 */
    @Test
    fun formatDurationAndByteSizeProduceCompactUnits() {
        assertEquals("1.42", formatDurationSecondsValue(1_420L))
        assertEquals("2", formatDurationSecondsValue(2_000L))
        assertEquals("12.5", formatDurationSecondsValue(12_540L))
        assertEquals("0 B", formatByteSize(0L))
        assertEquals("512 B", formatByteSize(512L))
        assertEquals("1.5 KB", formatByteSize(1_536L))
        assertEquals("90 KB", formatByteSize(90L * 1024))
        assertEquals("100 KB", formatByteSize(100L * 1024))
        assertEquals("1000 KB", formatByteSize(1000L * 1024))
        assertEquals("128 KB", formatByteSize(131_072L))
        assertEquals("2.5 MB", formatByteSize(2_621_440L))
    }
}
