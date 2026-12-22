package me.kafuuneko.rpclient.feature.generationsettings.presentation

import me.kafuuneko.rpclient.feature.generationsettings.model.GenerationParameter
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.llm.model.supportsSampling
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider

/** 生成参数设置页状态树，管理当前激活模型的采样参数、Token 限制与后处理模式。 */
sealed class GenerationSettingsUiState {
    data object None : GenerationSettingsUiState()

    data class Normal(
        /** 当前正在编辑的对话模型摘要。 */
        val provider: GenerationProviderSummary,
        /** 当前模型的温度、Top P 与上下文/最大输出 Token 快照。 */
        val parameters: GenerationParametersState,
        /** 当前模型的 Prompt 后处理模式。 */
        val postProcessingMode: PromptPostProcessingMode,
        /** 当前互斥展示的数值编辑弹窗状态。 */
        val dialogState: GenerationSettingsDialogState = GenerationSettingsDialogState.None,
    ) : GenerationSettingsUiState()

    data class Finished(val previous: GenerationSettingsUiState) : GenerationSettingsUiState()

    companion object {
        /**
         * 构造页面结束状态，避免重复包裹 [Finished] 造成递归渲染。
         *
         * @param previous 退出前最后一次可渲染的状态。
         * @return 保留原画面的结束状态。
         */
        fun finished(previous: GenerationSettingsUiState): GenerationSettingsUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 生成参数页顶部展示的当前对话模型脱敏摘要。 */
data class GenerationProviderSummary(
    val id: Long,
    val name: String,
    val providerType: LLMProviderType,
    val model: String,
    val isEnabled: Boolean,
)

/** 当前对话模型的生成参数快照。 */
data class GenerationParametersState(
    val temperature: Float,
    val topP: Float,
    val maxTokens: Int,
    val contextTokens: Int,
    val supportsSampling: Boolean = true,
)

/** 生成参数设置页互斥弹窗状态。 */
sealed class GenerationSettingsDialogState {
    data object None : GenerationSettingsDialogState()

    data class EditParameter(
        val parameter: GenerationParameter,
        val draftValue: String,
    ) : GenerationSettingsDialogState()
}

/** 校验最大生成 Token 是否大于等于上下文总 Token 限制。 */
internal fun GenerationSettingsDialogState.EditParameter.hasInvalidTokenRelationship(
    provider: LLMProvider,
): Boolean {
    val value = draftValue.toIntOrNull() ?: return false
    return when (parameter) {
        GenerationParameter.MaxTokens -> value >= provider.contextTokens
        GenerationParameter.ContextTokens -> value <= provider.maxTokens
        GenerationParameter.Temperature, GenerationParameter.TopP -> false
    }
}

/** 将模型供应商实体映射为顶部摘要模型。 */
internal fun LLMProvider.toProviderSummary(): GenerationProviderSummary {
    return GenerationProviderSummary(
        id = id,
        name = name,
        providerType = providerType,
        model = model,
        isEnabled = isEnabled,
    )
}

/** 将模型供应商实体映射为生成参数展示状态。 */
internal fun LLMProvider.toGenerationParametersState(): GenerationParametersState {
    return GenerationParametersState(
        temperature = temperature,
        topP = topP,
        maxTokens = maxTokens,
        contextTokens = contextTokens,
        supportsSampling = protocol.supportsSampling,
    )
}
