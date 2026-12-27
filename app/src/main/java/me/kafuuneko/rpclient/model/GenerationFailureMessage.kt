package me.kafuuneko.rpclient.model

import android.content.Context
import androidx.annotation.StringRes
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.agent.runtime.AgentExternalWriteFailure
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.LLMProviderRequestException
import me.kafuuneko.rpclient.libs.llm.UnavailableLLMProviderSelectionException
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.isLocalNetworkPermissionMissing

/** 模型配置引导对话框所需的脱敏展示内容。 */
internal data class ModelSettingsGuideContent(
    val title: String,
    val message: String
)

/** 生成失败在对话弹窗中推荐的下一步处理方向。 */
internal enum class GenerationFailureAction {
    /** 瞬时或运行期波动，适合在弹窗中提供一次原地重试。 */
    Retry,

    /** 模型选型、凭据、路由或模型级参数不匹配，需前往模型配置修改。 */
    ConfigureModel,

    /** 附件或历史内容约束，关闭弹窗后由用户直接调整消息或附件。 */
    DismissOnly,
}

/** 一次生成失败的脱敏提示，重试和模型配置入口可以同时提供。 */
internal data class GenerationFailurePresentation(
    val message: String,
    val modelSettingsGuide: ModelSettingsGuideContent?,
    val action: GenerationFailureAction = GenerationFailureAction.DismissOnly,
)

/** 将生成异常转换为不包含模型服务响应、请求内容或凭据的本地化展示信息。 */
internal fun Throwable.toGenerationFailurePresentation(
    context: Context,
    @StringRes fallbackMessageResId: Int,
): GenerationFailurePresentation? {
    // 只替换会引导重新执行工具的操作，保留契约变更与模型配置等已有指引。
    if (this is AgentExternalWriteFailure) {
        val original = failure.toGenerationFailurePresentation(context, fallbackMessageResId)
        if (original?.action != GenerationFailureAction.Retry) return original
        return GenerationFailurePresentation(
            message = context.getString(R.string.agent_external_write_check_result),
            modelSettingsGuide = null,
        )
    }
    val failure = classifyGenerationFailure(this) ?: return null
    // 仅从已知异常包装读取厂商显示名与网络提示条件，避免展示原始异常详情。
    val providerName = when (this) {
        is LLMProviderRequestException -> providerName
        is UnavailableLLMProviderSelectionException -> providerName
        else -> null
    }
    val mayRequireLocalNetwork = when (this) {
        is LLMProviderRequestException -> mayRequireLocalNetwork
        else -> true
    }
    // 根据安全分类生成本地化文案和对应动作。
    return failure.toGenerationFailurePresentation(
        context = context,
        fallbackMessageResId = fallbackMessageResId,
        providerName = providerName,
        mayRequireLocalNetwork = mayRequireLocalNetwork,
    )
}

/** 创建当前没有可用模型配置时的标准引导内容。 */
internal fun noProviderModelSettingsGuide(context: Context): ModelSettingsGuideContent {
    return ModelSettingsGuideContent(
        title = context.getString(R.string.no_model_provider_title),
        message = context.getString(R.string.no_model_provider_desc),
    )
}

/**
 * 根据失败根因划分主要弹窗动作，网络失败始终允许恢复本次请求。
 * @return 当前失败应呈现的下一步引导动作。
 */
internal fun GenerationFailure.toFailureAction(): GenerationFailureAction = when (this) {
    // 模型选择、鉴权或预算问题需要调整配置才能恢复。
    GenerationFailure.NoProvider,
    GenerationFailure.CharacterProviderUnavailable,
    GenerationFailure.SummaryProviderUnavailable,
    GenerationFailure.Unauthorized,
    GenerationFailure.Forbidden,
    is GenerationFailure.PromptBudget -> GenerationFailureAction.ConfigureModel

    // 超时和服务端异常可能自行恢复，可以保留原请求重试。
    is GenerationFailure.HttpFailure -> if (statusCode == 408 || statusCode in 500..599) {
        GenerationFailureAction.Retry
    } else {
        GenerationFailureAction.ConfigureModel
    }

    // 模型能力不足可更换配置，附件自身无法发送时需要用户先处理原消息。
    is GenerationFailure.Image -> when (kind) {
        ImageRequestFailure.CaptionOutputLimit,
        ImageRequestFailure.Caption,
        ImageRequestFailure.Unsupported,
        ImageRequestFailure.UnsupportedDetail -> GenerationFailureAction.ConfigureModel

        ImageRequestFailure.UnsupportedFormat,
        ImageRequestFailure.Missing,
        ImageRequestFailure.InvalidImage,
        ImageRequestFailure.OriginalUnsupported,
        ImageRequestFailure.OriginalTooLarge,
        ImageRequestFailure.TooLarge,
        ImageRequestFailure.TooMany -> GenerationFailureAction.DismissOnly
    }

    GenerationFailure.ContentPolicy,
    GenerationFailure.ConversationBusy, GenerationFailure.AgentCostLimit, GenerationFailure.AgentContractChanged -> GenerationFailureAction.DismissOnly

    GenerationFailure.AgentProtocolFailure,
    GenerationFailure.AgentToolExecutionFailed,
    GenerationFailure.Network,
    GenerationFailure.RateLimited,
    GenerationFailure.RequestFailure,
    is GenerationFailure.EmptyResponse,
    GenerationFailure.Unknown -> GenerationFailureAction.Retry
}

/** 将安全失败分类转换为页面可以直接渲染的本地化展示信息。 */
private fun GenerationFailure.toGenerationFailurePresentation(
    context: Context,
    @StringRes fallbackMessageResId: Int,
    providerName: String?,
    mayRequireLocalNetwork: Boolean,
): GenerationFailurePresentation {
    val needsLocalNetworkGuide =
        this == GenerationFailure.Network
            && mayRequireLocalNetwork
            && context.isLocalNetworkPermissionMissing()
    // 页面正文始终使用固定本地化文案，不读取供应商原始响应。
    val message = toGenerationFailureMessage(
        context = context,
        fallbackMessageResId = fallbackMessageResId,
        providerName = providerName?.takeIf { it.isNotBlank() },
        needsLocalNetworkGuide = needsLocalNetworkGuide,
    )
    val action = toFailureAction()
    // 自定义地址可能只是暂时断网，局域网提示只作为补充入口，继续保留重试动作。
    val guide = when {
        this == GenerationFailure.NoProvider -> noProviderModelSettingsGuide(context)

        needsLocalNetworkGuide -> ModelSettingsGuideContent(
            title = context.getString(R.string.model_request_failed_title),
            message = message,
        )

        this is GenerationFailure.PromptBudget || this is GenerationFailure.Image -> {
            if (action == GenerationFailureAction.ConfigureModel) {
                ModelSettingsGuideContent(
                    title = context.getString(R.string.model_request_failed_title),
                    message = message,
                )
            } else {
                null
            }
        }

        action == GenerationFailureAction.ConfigureModel -> ModelSettingsGuideContent(
            title = context.getString(R.string.model_request_failed_title),
            message = context.getString(R.string.model_request_failed_desc, message),
        )

        else -> null
    }
    return GenerationFailurePresentation(
        message = message,
        modelSettingsGuide = guide,
        action = action,
    )
}

/** 将安全失败分类转换为不包含原始响应的本地化错误消息。 */
private fun GenerationFailure.toGenerationFailureMessage(
    context: Context,
    @StringRes fallbackMessageResId: Int,
    providerName: String?,
    needsLocalNetworkGuide: Boolean,
): String = when (this) {
    GenerationFailure.AgentCostLimit -> context.getString(R.string.agent_cost_limit)
    GenerationFailure.AgentProtocolFailure -> context.getString(R.string.agent_protocol_failure)
    GenerationFailure.AgentContractChanged -> context.getString(R.string.agent_contract_changed)
    GenerationFailure.ConversationBusy -> context.getString(R.string.generation_already_running)
    GenerationFailure.AgentToolExecutionFailed -> context.getString(R.string.agent_tool_execution_failed)
    // 附件失败给出可处理的限制提示，避免引用文件路径或请求内容。
    is GenerationFailure.Image -> {
        val resource = when (kind) {
            ImageRequestFailure.CaptionOutputLimit -> R.string.image_caption_output_limit
            ImageRequestFailure.Caption -> R.string.image_caption_failure
            ImageRequestFailure.Unsupported -> R.string.image_error_unsupported
            ImageRequestFailure.UnsupportedDetail -> R.string.image_error_detail
            ImageRequestFailure.UnsupportedFormat -> R.string.image_error_provider_format
            ImageRequestFailure.Missing -> R.string.image_error_missing
            ImageRequestFailure.InvalidImage -> R.string.image_error_invalid
            ImageRequestFailure.OriginalUnsupported -> R.string.image_error_original_format
            ImageRequestFailure.OriginalTooLarge -> R.string.image_error_original_large
            ImageRequestFailure.TooLarge -> R.string.image_error_large
            ImageRequestFailure.TooMany -> R.string.image_error_count
        }
        if (kind == ImageRequestFailure.Caption) {
            context.getString(resource, messageId ?: 0L, imageNumber ?: 0)
        } else context.getString(resource)
    }

    GenerationFailure.NoProvider -> context.getString(R.string.generation_error_no_provider)
    GenerationFailure.CharacterProviderUnavailable -> providerName?.let { text ->
        context.getString(R.string.generation_error_character_provider_unavailable_named, text)
    } ?: context.getString(R.string.generation_error_character_provider_unavailable)

    GenerationFailure.SummaryProviderUnavailable -> providerName?.let { text ->
        context.getString(R.string.generation_error_summary_provider_unavailable_named, text)
    } ?: context.getString(R.string.generation_error_summary_provider_unavailable)

    is GenerationFailure.PromptBudget -> context.getString(
        R.string.generation_error_prompt_budget,
        requiredTokens,
        promptBudget,
    )

    // 服务商显示名和 HTTP 状态码足以帮助定位服务端失败。
    GenerationFailure.Unauthorized -> providerName?.let { text ->
        context.getString(R.string.generation_error_unauthorized_named, text)
    } ?: context.getString(R.string.generation_error_unauthorized)

    GenerationFailure.Forbidden -> providerName?.let { text ->
        context.getString(R.string.generation_error_forbidden_named, text)
    } ?: context.getString(R.string.generation_error_forbidden)

    GenerationFailure.RateLimited -> providerName?.let { text ->
        context.getString(R.string.generation_error_rate_limited_named, text)
    } ?: context.getString(R.string.generation_error_rate_limited)

    GenerationFailure.ContentPolicy -> providerName?.let { text ->
        context.getString(R.string.generation_error_content_policy_named, text)
    } ?: context.getString(R.string.generation_error_content_policy)

    GenerationFailure.RequestFailure -> providerName?.let { text ->
        context.getString(R.string.generation_error_request_failed_named, text)
    } ?: context.getString(fallbackMessageResId)

    is GenerationFailure.HttpFailure -> providerName?.let { text ->
        context.getString(R.string.generation_error_http_named, text, statusCode)
    } ?: context.getString(R.string.generation_error_http, statusCode)

    // 仅在当前系统缺少权限且服务可能走局域网时提示授权。
    GenerationFailure.Network -> context.getString(
        if (needsLocalNetworkGuide) {
            R.string.generation_error_network_lan_hint
        } else {
            R.string.generation_error_network
        },
    )

    is GenerationFailure.EmptyResponse -> context.getString(R.string.generation_error_empty_response)
    GenerationFailure.Unknown -> context.getString(fallbackMessageResId)
}
