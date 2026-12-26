package me.kafuuneko.rpclient.libs.llm

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 已知官方云端模型服务主机到其 API Key 创建页的固定映射，不包含第三方反代。 */
private val mKnownProviderApiKeyUrls = mapOf(
    "api.openai.com" to "https://platform.openai.com/api-keys",
    "generativelanguage.googleapis.com" to "https://aistudio.google.com/apikey",
    "api.anthropic.com" to "https://console.anthropic.com/settings/keys",
    "api.deepseek.com" to "https://platform.deepseek.com/api_keys",
    "api.x.ai" to "https://console.x.ai",
    "openrouter.ai" to "https://openrouter.ai/keys",
    "llm.trueopen.ai" to "https://platform.trueopen.ai",
)

/**
 * 按已知官方服务主机解析对应的 API Key 创建页面地址。
 *
 * - 仅接受标准 `http`/`https` 协议及默认端口，防止自定义端口或反代地址误匹配官方控制台。
 * - 兼容大小写、末尾点号与不同 API 路径前缀（如 `/v1`）。
 *
 * @param baseUrl 用户或预设填写的模型服务基础地址。
 * @return 命中已知官方主机时返回对应控制台创建页地址，否则返回 null。
 */
internal fun resolveKnownProviderApiKeyUrl(baseUrl: String): String? {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return null
    val hasScheme = "://" in trimmed ||
        trimmed.startsWith(prefix = "http:", ignoreCase = true) ||
        trimmed.startsWith(prefix = "https:", ignoreCase = true)
    // 兼容用户省略协议头的写法，同时拒绝明确的非 HTTP(S) 协议或畸形地址。
    val parsed = trimmed.toHttpUrlOrNull() ?: if (hasScheme) {
        null
    } else {
        "https://$trimmed".toHttpUrlOrNull()
    } ?: return null
    if (parsed.port != HttpUrl.defaultPort(parsed.scheme)) return null
    val normalizedHost = parsed.host.removeSuffix(".").lowercase()
    return mKnownProviderApiKeyUrls[normalizedHost]
}
