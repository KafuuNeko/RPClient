package me.kafuuneko.rpclient.libs.llm

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRuntimeException
import me.kafuuneko.rpclient.libs.llm.model.LLMToolProtocolException
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.room.repository.AgentAuthorizationException
import java.io.IOException

/** 当前没有可用于生成的已启用模型配置。 */
class NoEnabledLLMProviderException : IllegalStateException(
    "No enabled LLM provider is configured"
)

/**
 * HTTP 请求失败。
 *
 * [responseDetail] 仅供用户主动开启的请求日志记录原始响应；普通错误提示必须通过
 * [classifyGenerationFailure] 生成，不得直接展示异常消息。
 */
class LLMHttpStatusException(
    val statusCode: Int,
    val responseDetail: String = ""
) : IllegalStateException(
    "HTTP $statusCode: $responseDetail"
) {
    init {
        require(statusCode in 100..599) { "Invalid HTTP status code" }
    }
}

/** 模型请求构建或响应解析失败，原始异常仅作为内部原因保留。 */
class LLMRequestException(cause: Throwable) : IllegalStateException(
    "The model request could not be completed",
    cause
)

/** HTTP 已成功建立后由模型协议返回的失败；普通提示只使用错误码分类。 */
class LLMResponseException(val code: String? = null) : IllegalStateException(
    "The model service could not complete the response"
)

/** 为模型调用异常附加可安全展示的配置名称与网络类型标记，不包含凭据、地址或请求内容。 */
class LLMProviderRequestException(
    val providerName: String,
    val requestCause: Throwable,
    val mayRequireLocalNetwork: Boolean = true,
) : IllegalStateException(
    "The model request failed for the selected configuration",
    requestCause
)

/** 不依赖 Android 资源且只包含安全字段的生成失败分类。 */
sealed class GenerationFailure {
    data class Image(
        val kind: ImageRequestFailure,
        val messageId: Long? = null,
        val imageNumber: Int? = null
    ) : GenerationFailure()

    data object NoProvider : GenerationFailure()

    data object CharacterProviderUnavailable : GenerationFailure()

    data object SummaryProviderUnavailable : GenerationFailure()

    data class PromptBudget(val requiredTokens: Int, val promptBudget: Int) : GenerationFailure()

    data object Unauthorized : GenerationFailure()

    data object Forbidden : GenerationFailure()

    data object RateLimited : GenerationFailure()

    data object ContentPolicy : GenerationFailure()

    data class HttpFailure(val statusCode: Int) : GenerationFailure()

    data object RequestFailure : GenerationFailure()

    data object Network : GenerationFailure()

    data class EmptyResponse(val outputTokenLimitReached: Boolean = false) : GenerationFailure()

    data object AgentCostLimit : GenerationFailure()

    data object AgentProtocolFailure : GenerationFailure()

    data object AgentContractChanged : GenerationFailure()

    data object ConversationBusy : GenerationFailure()

    data object AgentToolExecutionFailed : GenerationFailure()

    data object Unknown : GenerationFailure()
}

/**
 * 将异常归类为安全且可行动的失败；取消返回 null，调用方不得把它显示为错误。
 * @param throwable 生成流程中的原始异常，可能由模型适配层包裹。
 * @return 页面可用于选择提示和操作的安全分类，取消时为空。
 */
fun classifyGenerationFailure(throwable: Throwable): GenerationFailure? {
    if (throwable is CancellationException) return null
    return when (throwable) {
        // 解包模型适配层异常，保留上层原本可以处理的结构化原因。
        is LLMProviderRequestException -> classifyGenerationFailure(throwable.requestCause)
        is AgentCostLimitException -> GenerationFailure.AgentCostLimit
        is LLMToolProtocolException -> GenerationFailure.AgentProtocolFailure
        is AgentAuthorizationException -> GenerationFailure.AgentContractChanged
        is AgentRuntimeException -> when (throwable.code) {
            "conversation_busy" -> GenerationFailure.ConversationBusy
            "empty_final_content" -> GenerationFailure.EmptyResponse()
            ToolErrorCode.TOOL_CONTRACT_CHANGED, ToolErrorCode.TOOL_AUTHORIZATION_REVOKED, "provider_changed", "provider_disabled", "provider_missing",
            "regex_changed", "waiting_call_changed", "waiting_call_missing" -> GenerationFailure.AgentContractChanged

            else -> GenerationFailure.AgentToolExecutionFailed
        }

        is ImageRequestException -> GenerationFailure.Image(
            throwable.failure,
            throwable.messageId,
            throwable.imageNumber
        )

        is NoEnabledLLMProviderException -> GenerationFailure.NoProvider
        is UnavailableLLMProviderSelectionException -> when (throwable.scope) {
            LLMProviderSelectionScope.Character -> GenerationFailure.CharacterProviderUnavailable
            LLMProviderSelectionScope.Summary -> GenerationFailure.SummaryProviderUnavailable
        }

        is PromptBudgetExceededException -> GenerationFailure.PromptBudget(
            requiredTokens = throwable.requiredTokens.coerceIn(
                minimumValue = 0,
                maximumValue = MaxReportedTokenCount
            ),
            promptBudget = throwable.promptBudget.coerceIn(
                minimumValue = 0,
                maximumValue = MaxReportedTokenCount
            ),
        )

        // 服务端错误只使用稳定的状态码和已知错误码，避免透传响应中的诊断信息。
        is LLMHttpStatusException -> when {
            throwable.statusCode == 401 -> GenerationFailure.Unauthorized
            throwable.statusCode == 403 -> GenerationFailure.Forbidden
            throwable.statusCode == 429 -> GenerationFailure.RateLimited
            throwable.isContentPolicyRejection() -> GenerationFailure.ContentPolicy
            else -> GenerationFailure.HttpFailure(throwable.statusCode)
        }

        is LLMResponseException -> knownProtocolFailure(throwable.code)
            ?: GenerationFailure.RequestFailure

        is LLMRequestException -> {
            val cause = throwable.cause
            if (cause is ImageRequestException || cause is LLMToolProtocolException) {
                classifyGenerationFailure(cause)
            } else {
                GenerationFailure.RequestFailure
            }
        }

        is IOException,
        is SecurityException -> GenerationFailure.Network

        is LLMEmptyResponseException -> GenerationFailure.EmptyResponse(throwable.outputTokenLimitReached)
        else -> GenerationFailure.Unknown
    }
}

/** 流式与完整响应共用同一份错误码白名单，未知值不得作为诊断信息向上传递。 */
internal fun knownProtocolFailure(code: String?): GenerationFailure? =
    when (code?.trim()?.lowercase()) {
        "invalid_api_key", "authentication_error", "authentication", "unauthenticated" -> GenerationFailure.Unauthorized
        "permission_denied" -> GenerationFailure.Forbidden
        "rate_limit_exceeded", "insufficient_quota", "quota_exceeded", "resource_exhausted", "too_many_requests" -> GenerationFailure.RateLimited
        in CONTENT_POLICY_ERROR_CODES -> GenerationFailure.ContentPolicy
        else -> null
    }

private const val MaxReportedTokenCount = 100_000_000

private val CONTENT_POLICY_ERROR_CODES = setOf(
    "content_policy",
    "content_policy_violation",
    "content_filter",
    "content_filtered",
    "moderation_blocked",
    "safety_violation",
)

/** 仅根据 HTTP 400/422 响应中的结构化错误码识别内容政策拒绝，不读取或透传原始消息正文。 */
private fun LLMHttpStatusException.isContentPolicyRejection(): Boolean {
    if (statusCode != 400 && statusCode != 422) return false
    if (responseDetail.isBlank()) return false
    val payload = runCatching {
        JsonParser.parseString(responseDetail).takeIf { it.isJsonObject }?.asJsonObject
    }.getOrNull() ?: return false
    val errorObject = payload.get("error")?.takeIf { it.isJsonObject }?.asJsonObject
    val errorCodes = listOfNotNull(
        errorObject?.primitiveStringOrNull("code"),
        errorObject?.primitiveStringOrNull("type"),
        payload.primitiveStringOrNull("code"),
    )
    return errorCodes.any { code -> code.trim().lowercase() in CONTENT_POLICY_ERROR_CODES }
}

private fun JsonObject.primitiveStringOrNull(name: String): String? {
    val element = get(name) ?: return null
    return element.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
}
