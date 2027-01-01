package me.kafuuneko.rpclient.feature.vectorsettings.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingUrl

/**
 * 常用向量化服务平台预设，新建端点时一键填入兼容 OpenAI 协议的标准地址。
 *
 * - 内置平台均兼容标准 `/embeddings` 协议（`encoding_format = "float"` 与整型 `index` 响应）。
 * - 默认维度留空，交由服务端按模型原生维度返回并在测试保存时自动记录。
 */
enum class VectorProviderPreset(
    @param:StringRes val labelRes: Int?,
    val fallbackLabel: String,
    val baseUrl: String,
) {
    OpenAI(
        labelRes = null,
        fallbackLabel = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
    ),

    SiliconFlow(
        labelRes = R.string.vector_preset_siliconflow,
        fallbackLabel = "SiliconFlow",
        baseUrl = "https://api.siliconflow.cn/v1",
    ),

    OpenRouter(
        labelRes = null,
        fallbackLabel = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
    ),

    DashScope(
        labelRes = R.string.vector_preset_dashscope,
        fallbackLabel = "DashScope",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
    ),

    Zhipu(
        labelRes = R.string.vector_preset_zhipu,
        fallbackLabel = "Zhipu AI",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
    ),

    Mistral(
        labelRes = null,
        fallbackLabel = "Mistral",
        baseUrl = "https://api.mistral.ai/v1",
    ),

    Ollama(
        labelRes = null,
        fallbackLabel = "Ollama",
        baseUrl = "http://127.0.0.1:11434/v1",
    ),

    Custom(
        labelRes = R.string.preset_custom,
        fallbackLabel = "",
        baseUrl = "",
    );

    companion object {
        /**
         * 根据规范化后的请求地址匹配对应的内置平台；不匹配时归入自定义预设。
         *
         * @param normalizedAddress 经 [embeddingUrl] 规范化后的请求地址，为空表示地址未填写或无效。
         * @return 命中的平台预设；未命中内置地址时返回 [Custom]。
         */
        fun matchByAddress(normalizedAddress: String?): VectorProviderPreset {
            if (normalizedAddress.isNullOrBlank()) return Custom
            return entries.firstOrNull { preset ->
                preset != Custom && embeddingUrl(preset.baseUrl) == normalizedAddress
            } ?: Custom
        }
    }
}
