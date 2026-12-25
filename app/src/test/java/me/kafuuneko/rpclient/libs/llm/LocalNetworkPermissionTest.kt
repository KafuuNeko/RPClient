package me.kafuuneko.rpclient.libs.llm

import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证 Android 17 局域网地址判定与授权入口状态机。 */
class LocalNetworkPermissionTest {
    /** 本机回环与官方云端域名不要求局域网权限，其余私网与自定义服务保留授权入口。 */
    @Test
    fun localNetworkAddressClassificationCoversCloudLoopbackAndLan() {
        // 同一用户的回环服务不受局域网权限限制。
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://127.0.0.1:11434/v1"
            )
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://127.0.0.2:8080/v1"
            )
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://localhost:8080/v1"
            )
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://api.localhost:8080/v1"
            )
        )
        assertFalse(mayRequireLocalNetworkAccess(LLMProviderType.Custom, "http://[::1]:11434/v1"))

        // 官方云端预设地址走公网，不干扰纯在线用户。
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.ChatGPT,
                "https://api.openai.com/v1"
            )
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.DeepSeek,
                "https://api.deepseek.com/v1"
            )
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                providerType = LLMProviderType.Gemini,
                baseUrl = "https://generativelanguage.googleapis.com",
            ),
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Claude,
                "https://api.anthropic.com"
            )
        )
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.OpenRouter,
                "https://openrouter.ai/api/v1"
            )
        )
        assertFalse(mayRequireLocalNetworkAccess(LLMProviderType.Grok, "https://API.X.AI./v1"))
        assertFalse(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "https://llm.trueopen.ai/v1",
            ),
        )

        // 局域网地址、mDNS、单标签主机及可能走内网分流 DNS 的自定义域名需要保留入口。
        assertTrue(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://192.168.1.20:11434/v1"
            )
        )
        assertTrue(mayRequireLocalNetworkAccess(LLMProviderType.Custom, "192.168.1.20:11434/v1"))
        assertTrue(mayRequireLocalNetworkAccess(LLMProviderType.Custom, "http://10.0.0.8:8000/v1"))
        assertTrue(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://172.16.0.5:8080/v1"
            )
        )
        assertTrue(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://[fd00::1]:11434/v1"
            )
        )
        assertTrue(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "http://mac-mini.local:1234/v1"
            )
        )
        assertTrue(mayRequireLocalNetworkAccess(LLMProviderType.Custom, "http://ollama:11434/v1"))
        assertTrue(
            mayRequireLocalNetworkAccess(
                LLMProviderType.Custom,
                "https://llm.myhome.example/v1"
            )
        )
        assertTrue(mayRequireLocalNetworkAccess(LLMProviderType.Claude, "http://192.168.1.20:8080"))

        // 空地址仅在自定义配置下提前展示局域网授权入口。
        assertTrue(mayRequireLocalNetworkAccess(LLMProviderType.Custom, ""))
        assertFalse(mayRequireLocalNetworkAccess(LLMProviderType.OpenRouter, ""))
    }

    /** 仅对明确的私网 IP、IPv6 本地段与本地域名在对话页前置展示横幅，不干扰公网代理。 */
    @Test
    fun explicitLocalNetworkHostMatchesOnlyUnambiguousLanTargets() {
        // 明确私网与链路本地 IPv4 地址。
        assertTrue(isExplicitLocalNetworkHost("http://10.0.0.1:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://10.255.255.254:8080/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://172.16.0.1:8080/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://172.31.255.254:8080/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://192.168.0.1:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("192.168.1.20:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://169.254.1.10:8080/v1"))

        // 明确 IPv6 ULA、链路本地与私网 IPv4 映射地址。
        assertTrue(isExplicitLocalNetworkHost("http://[fc00::1]:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://[fd12:3456::1]:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://[fe80::1]:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://[febf::1]:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://[::ffff:192.168.1.20]:11434/v1"))

        // mDNS、home.arpa 与局域网单标签主机名。
        assertTrue(isExplicitLocalNetworkHost("http://mac-mini.local:1234/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://ollama.home.arpa:11434/v1"))
        assertTrue(isExplicitLocalNetworkHost("http://ollama:11434/v1"))

        // 回环地址、公网 IP 边界、CGNAT 与多标签公网域名不应在对话页主动弹横幅。
        assertFalse(isExplicitLocalNetworkHost("http://127.0.0.1:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://localhost:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://api.localhost:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://[::1]:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://[::ffff:127.0.0.1]:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://172.15.255.255:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://172.32.0.1:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://192.169.1.1:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://100.64.0.1:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://8.8.8.8:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://[2001:4860:4860::8888]:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://[fe00::1]:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://[fec0::1]:11434/v1"))
        assertFalse(isExplicitLocalNetworkHost("http://[::ffff:8.8.8.8]:8080/v1"))
        assertFalse(isExplicitLocalNetworkHost("https://api.openai.com/v1"))
        assertFalse(isExplicitLocalNetworkHost("https://api.my-public-relay.com/v1"))
        assertFalse(isExplicitLocalNetworkHost(""))
        assertFalse(isExplicitLocalNetworkHost("   "))
    }

    /** 损坏的带协议地址不会变成单标签主机，仍接受省略协议的局域网地址。 */
    @Test
    fun malformedOrUnsupportedSchemesDoNotTriggerLanHintsForCloudProviders() {
        val invalid = listOf(
            "https:",
            "https://",
            "http:",
            "http://",
            "https://api.openai.com:99999/v1",
            "http://[::1]:bad",
            "ftp://example.com/v1",
        )
        // 官方配置编辑中遇到残缺地址时，不提前展示局域网授权。
        for (url in invalid) {
            assertFalse(url, isExplicitLocalNetworkHost(url))
            assertFalse(url, mayRequireLocalNetworkAccess(LLMProviderType.ChatGPT, url))
        }
        // 自定义本地服务仍可省略协议头。
        for (url in listOf("192.168.1.8:11434/v1", "ollama.local:11434")) {
            assertTrue(url, isExplicitLocalNetworkHost(url))
            assertTrue(url, mayRequireLocalNetworkAccess(LLMProviderType.Custom, url))
        }
    }

    /** 永久拒绝后重进页面直接引导至系统设置，已授予或允许说明弹窗时保持原入口。 */
    @Test
    fun localNetworkAccessStateDistinguishesFirstPromptAndPermanentDenial() {
        assertEquals(
            LocalNetworkAccess.Requestable,
            resolveLocalNetworkAccess(
                missing = true,
                showRationale = false,
                denialObserved = false,
            ),
        )
        assertEquals(
            LocalNetworkAccess.Requestable,
            resolveLocalNetworkAccess(
                missing = true,
                showRationale = true,
                denialObserved = true,
            ),
        )
        assertEquals(
            LocalNetworkAccess.SettingsRequired,
            resolveLocalNetworkAccess(
                missing = true,
                showRationale = false,
                denialObserved = true,
            ),
        )
        assertEquals(
            LocalNetworkAccess.Available,
            resolveLocalNetworkAccess(
                missing = false,
                showRationale = false,
                denialObserved = true,
            ),
        )
    }
}
