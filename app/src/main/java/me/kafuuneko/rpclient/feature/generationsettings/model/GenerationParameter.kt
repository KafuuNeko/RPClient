package me.kafuuneko.rpclient.feature.generationsettings.model

import me.kafuuneko.rpclient.libs.llm.model.LLMProviderCapabilities
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider

/** 支持在生成参数设置页通过弹窗快速编辑的模型参数。 */
enum class GenerationParameter {
    Temperature,

    TopP,

    MaxTokens,

    ContextTokens;

    /** 读取指定模型配置当前对应的文本值。 */
    fun valueOf(provider: LLMProvider): String = when (this) {
        Temperature -> provider.temperature.toString()
        TopP -> provider.topP.toString()
        MaxTokens -> provider.maxTokens.toString()
        ContextTokens -> provider.contextTokens.toString()
    }

    /**
     * 校验用户输入并生成更新后的模型配置副本；非法数值或违反上下文约束时返回 null。
     *
     * @param provider 待更新的模型供应商配置。
     * @param rawValue 用户在编辑弹窗中输入的原始字符串。
     * @return 通过校验后的新配置副本，失败返回 null。
     */
    fun updateProviderOrNull(provider: LLMProvider, rawValue: String): LLMProvider? {
        val value = rawValue.trim()
        val capabilities = LLMProviderCapabilities.forProtocol(provider.protocol)
        // 按协议能力与 Token 上下限关系逐项校验，避免写入非法参数。
        return when (this) {
            Temperature -> value.toFloatOrNull()
                ?.takeIf { it.isFinite() && (!provider.sendTemperature || it in capabilities.temperatureRange) }
                ?.let { provider.copy(temperature = it) }

            TopP -> value.toFloatOrNull()
                ?.takeIf { it.isFinite() && (!provider.sendTopP || it in capabilities.topPRange) }
                ?.let { provider.copy(topP = it) }

            MaxTokens -> value.toIntOrNull()
                ?.takeIf { it > 0 && it < provider.contextTokens }
                ?.let { provider.copy(maxTokens = it) }

            ContextTokens -> value.toIntOrNull()
                ?.takeIf { it > provider.maxTokens }
                ?.let { provider.copy(contextTokens = it) }
        }
    }
}
