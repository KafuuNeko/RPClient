package me.kafuuneko.rpclient.feature.vectorsettings.model

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingUrl

/**
 * 常用向量化服务平台预设，新建端点时一键填入兼容 OpenAI 协议的标准地址与推荐模型。
 *
 * - 内置平台均兼容标准 `/embeddings` 协议（`encoding_format = "float"` 与整型 `index` 响应）。
 * - 默认维度留空，交由服务端按模型原生维度返回并在测试保存时自动记录。
 */
enum class VectorProviderPreset(
    @param:StringRes val labelRes: Int?,
    val fallbackLabel: String,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
) {
    OpenAI(
        labelRes = null,
        fallbackLabel = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        defaultModel = "text-embedding-3-small",
        suggestedModels = listOf(
            "text-embedding-3-small",
            "text-embedding-3-large",
        ),
    ),

    SiliconFlow(
        labelRes = R.string.vector_preset_siliconflow,
        fallbackLabel = "SiliconFlow",
        baseUrl = "https://api.siliconflow.cn/v1",
        defaultModel = "BAAI/bge-m3",
        suggestedModels = listOf(
            "BAAI/bge-m3",
            "Qwen/Qwen3-Embedding-8B",
            "BAAI/bge-large-zh-v1.5",
        ),
    ),

    OpenRouter(
        labelRes = null,
        fallbackLabel = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        defaultModel = "openai/text-embedding-3-small",
        suggestedModels = listOf(
            "openai/text-embedding-3-small",
            "google/gemini-embedding-001",
            "qwen/qwen3-embedding-8b",
            "baai/bge-m3",
        ),
    ),

    DashScope(
        labelRes = R.string.vector_preset_dashscope,
        fallbackLabel = "DashScope",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultModel = "text-embedding-v4",
        suggestedModels = listOf(
            "text-embedding-v4",
            "text-embedding-v3",
        ),
    ),

    Zhipu(
        labelRes = R.string.vector_preset_zhipu,
        fallbackLabel = "Zhipu AI",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        defaultModel = "embedding-3",
        suggestedModels = listOf(
            "embedding-3",
            "embedding-2",
        ),
    ),

    Mistral(
        labelRes = null,
        fallbackLabel = "Mistral",
        baseUrl = "https://api.mistral.ai/v1",
        defaultModel = "mistral-embed",
        suggestedModels = listOf(
            "mistral-embed",
        ),
    ),

    Ollama(
        labelRes = null,
        fallbackLabel = "Ollama",
        baseUrl = "http://127.0.0.1:11434/v1",
        defaultModel = "bge-m3",
        suggestedModels = listOf(
            "bge-m3",
            "nomic-embed-text",
            "mxbai-embed-large",
        ),
    ),

    Custom(
        labelRes = R.string.preset_custom,
        fallbackLabel = "",
        baseUrl = "",
        defaultModel = "",
        suggestedModels = emptyList(),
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
