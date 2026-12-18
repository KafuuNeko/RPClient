package me.kafuuneko.rpclient.feature.httplog.model

import me.kafuuneko.rpclient.feature.httplog.presentation.HttpLogHeaderItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证 HTTP 日志展示辅助函数的 URL 拆分、重复头部保留及正文格式探测边界。 */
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
    fun analyzeHttpBodyDistinguishesSinglePageJsonPagedJsonSseAndBase64() {
        val minifiedJson = """{"model":"gpt-4o","ok":true}"""
        val singlePage = analyzeHttpBody(
            rawBody = minifiedJson,
            contentType = "application/json; charset=utf-8",
            isBase64 = false,
            hasMore = false,
            page = 0L,
        )
        assertNotNull(singlePage.formattedBody)
        assertTrue(singlePage.isJsonContent)
        assertTrue(singlePage.canOpenJsonViewer)
        assertFalse(singlePage.isEventStream)

        // 已经格式化且与原文一致的 JSON 不再重复提供无变化切换，但仍允许高亮和打开 JSON 查看器。
        val alreadyFormatted = analyzeHttpBody(
            rawBody = singlePage.formattedBody.orEmpty(),
            contentType = "application/json",
            isBase64 = false,
            hasMore = false,
            page = 0L,
        )
        assertNull(alreadyFormatted.formattedBody)
        assertTrue(alreadyFormatted.isJsonContent)
        assertTrue(alreadyFormatted.canOpenJsonViewer)

        // 分页截断的 JSON 保留语法着色，不执行整段美化或跳转 JSON 查看器。
        val pagedJson = analyzeHttpBody(
            rawBody = """{"choices":[{"delta":{"content":"hi""",
            contentType = "application/json",
            isBase64 = false,
            hasMore = true,
            page = 0L,
        )
        assertNull(pagedJson.formattedBody)
        assertTrue(pagedJson.isJsonContent)
        assertFalse(pagedJson.canOpenJsonViewer)

        val sse = analyzeHttpBody(
            rawBody = "event: message\ndata: {}\n\n",
            contentType = "text/event-stream; charset=utf-8",
            isBase64 = false,
            hasMore = false,
            page = 0L,
        )
        assertTrue(sse.isEventStream)
        assertFalse(sse.isJsonContent)
        assertFalse(sse.canOpenJsonViewer)

        val binary = analyzeHttpBody(
            rawBody = "iVBORw0KGgo=",
            contentType = "image/png",
            isBase64 = true,
            hasMore = false,
            page = 0L,
        )
        assertNull(binary.formattedBody)
        assertFalse(binary.isJsonContent)
        assertFalse(binary.isEventStream)
    }

    @Test
    fun formatDurationSecondsAndRawCopyTextHandleEdgeCases() {
        assertEquals("1.42", formatDurationSecondsValue(1_420L))
        assertEquals("2", formatDurationSecondsValue(2_000L))
        assertEquals("12.5", formatDurationSecondsValue(12_540L))
        assertEquals(
            "GET https://example.invalid/\nHost: example.invalid",
            buildRawHttpCopyText(
                rawHead = "GET https://example.invalid/\nHost: example.invalid\r\n",
                rawBody = "",
                isBase64 = false,
            ),
        )
        assertEquals(
            "POST https://example.invalid/\n\n[Base64]\nAQID",
            buildRawHttpCopyText(
                rawHead = "POST https://example.invalid/\n",
                rawBody = "AQID",
                isBase64 = true,
            ),
        )
    }
}
