package me.kafuuneko.rpclient.libs.llm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 验证已知官方服务商 Base URL 到 API Key 创建页的域名匹配与安全边界。 */
class KnownProviderApiKeyUrlTest {
    /** 官方云端服务地址忽略大小写、路径前缀与末尾斜杠，稳定命中对应控制台创建页。 */
    @Test
    fun resolvesOfficialProviderCreationPages() {
        assertEquals(
            "https://platform.openai.com/api-keys",
            resolveKnownProviderApiKeyUrl("https://api.openai.com/v1"),
        )
        assertEquals(
            "https://aistudio.google.com/apikey",
            resolveKnownProviderApiKeyUrl("https://generativelanguage.googleapis.com"),
        )
        assertEquals(
            "https://aistudio.google.com/apikey",
            resolveKnownProviderApiKeyUrl("https://generativelanguage.googleapis.com/v1"),
        )
        assertEquals(
            "https://console.anthropic.com/settings/keys",
            resolveKnownProviderApiKeyUrl("https://api.anthropic.com/v1/"),
        )
        assertEquals(
            "https://platform.deepseek.com/api_keys",
            resolveKnownProviderApiKeyUrl("https://api.deepseek.com"),
        )
        assertEquals(
            "https://platform.deepseek.com/api_keys",
            resolveKnownProviderApiKeyUrl("https://api.deepseek.com/v1"),
        )
        assertEquals(
            "https://console.x.ai",
            resolveKnownProviderApiKeyUrl("https://API.X.AI./v1"),
        )
        assertEquals(
            "https://openrouter.ai/keys",
            resolveKnownProviderApiKeyUrl("https://openrouter.ai/api/v1"),
        )
        assertEquals(
            "https://platform.trueopen.ai",
            resolveKnownProviderApiKeyUrl("https://llm.trueopen.ai/v1"),
        )
        assertEquals(
            "https://platform.trueopen.ai",
            resolveKnownProviderApiKeyUrl("llm.trueopen.ai/v1"),
        )
    }

    /** 自定义反代、仿冒域名、非默认端口、本地地址与畸形输入均不展示官方创建入口。 */
    @Test
    fun ignoresCustomProxiesSpoofedHostsAndMalformedUrls() {
        val unsupported = listOf(
            "",
            "   ",
            "https://my-proxy.example.com/v1",
            "https://api.openai.com.evil.example/v1",
            "https://evil.api.openai.com/v1",
            "https://api.openai.com:8443/v1",
            "ftp://api.openai.com/v1",
            "http://127.0.0.1:11434/v1",
            "http://192.168.1.20:8080/v1",
            "https://",
            "https:",
        )
        unsupported.forEach { baseUrl ->
            assertNull(baseUrl, resolveKnownProviderApiKeyUrl(baseUrl))
        }
    }
}
