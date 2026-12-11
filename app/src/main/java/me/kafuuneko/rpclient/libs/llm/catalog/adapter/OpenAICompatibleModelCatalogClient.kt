package me.kafuuneko.rpclient.libs.llm.catalog.adapter

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.adapter.applyProviderHeaders
import me.kafuuneko.rpclient.libs.llm.adapter.await
import me.kafuuneko.rpclient.libs.llm.adapter.normalizedBaseUrl
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogClient
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogInvalidResponseException
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * OpenAI Compatible 模型目录适配器。
 *
 * - 保留 OpenRouter 扩展字段和已知本地服务声明的上下文上限。
 * - 只在用户主动检测自定义服务时查询原生接口，目录加载仍使用单一兼容端点。
 */
class OpenAICompatibleModelCatalogClient(
    private val mOkHttpClient: OkHttpClient,
    private val mProvider: LLMProviderConfig
) : LLMModelCatalogClient {
    /**
     * 通过配置的兼容接口读取模型目录。
     * @return 服务的模型列表及可识别的元数据。
     */
    override suspend fun listModels(): List<LLMAvailableModel> {
        return parseOpenAIModelCatalog(
            raw = readModels(),
            includeExtendedMetadata = mProvider.providerType == LLMProviderType.OpenRouter,
        )
    }

    /**
     * 为已配置的模型优先读取可识别的运行窗口。
     * @param modelId 兼容接口使用的模型 ID。
     * @return 已确认的运行窗口或目录上限，缺少元数据时为空。
     */
    override suspend fun detectContextLimit(modelId: String): LLMModelContextLimit? {
        if (mProvider.providerType != LLMProviderType.Custom) {
            return super.detectContextLimit(modelId)
        }

        // 模型目录可以匹配别名以及服务类型；禁用目录的本地服务仍可通过原生列表识别。
        val model = try {
            parseCatalogJsonObject(readModels()).openAIModels()
                .singleOrNull { it.stringOrNull("id") == modelId }
        } catch (error: LLMHttpStatusException) {
            if (error.statusCode != 404 && error.statusCode != 405) throw error
            null
        } catch (_: LLMModelCatalogInvalidResponseException) {
            null
        }
        val catalogLimit = model?.contextLimit(includeExtendedMetadata = false)
        if (catalogLimit?.kind == LLMModelContextLimitKind.Runtime) return catalogLimit

        // 反向代理可能只开放兼容接口；原生端点返回鉴权或网关错误时保留已取得的目录声明。
        val nativeClient = LocalModelContextClient(mOkHttpClient, mProvider)
        return try {
            nativeClient.detect(modelId, model?.stringOrNull("owned_by")) ?: catalogLimit
        } catch (error: LLMHttpStatusException) {
            val nativeProbeUnavailable = error.statusCode in setOf(401, 403, 502, 504)
            if (catalogLimit == null || !nativeProbeUnavailable) throw error
            catalogLimit
        }
    }

    /** 复用兼容模型目录的鉴权和地址规则。 */
    private suspend fun readModels(): String {
        val request = Request.Builder()
            .url("${mProvider.normalizedBaseUrl()}/models")
            .applyOpenAIModelCatalogHeaders(mProvider)
            .build()
        return mOkHttpClient.await(request)
    }
}

/**
 * 为同一个模型服务的兼容目录和原生检测设置鉴权。
 * @param provider 本次使用的模型服务配置。
 * @return 设置鉴权后的请求构建器。
 */
internal fun Request.Builder.applyOpenAIModelCatalogHeaders(
    provider: LLMProviderConfig,
): Request.Builder {
    if (provider.apiKey.isNotBlank()) header("Authorization", "Bearer ${provider.apiKey}")
    return applyProviderHeaders(provider)
}

/**
 * 解析 OpenAI Compatible `/models` 响应。
 *
 * 只有已知提供扩展元数据的模型服务才读取上下文、输出上限和参数列表；普通兼容网关
 * 的同名非标准字段不会被误当成可靠能力声明。
 *
 * @param raw 模型列表响应正文。
 * @param includeExtendedMetadata 当前目录是否使用 OpenRouter 扩展字段。
 * @return 可识别的模型及能力声明。
 */
internal fun parseOpenAIModelCatalog(
    raw: String,
    includeExtendedMetadata: Boolean,
): List<LLMAvailableModel> {
    // 聚合网关可能重复列出同一个模型；选择器只展示首条，重复条目不提供上下文上限。
    val modelsById = parseCatalogJsonObject(raw).openAIModels().groupBy { it.stringOrNull("id") }
    return modelsById.mapNotNull { (id, entries) ->
        if (id == null) return@mapNotNull null
        val item = entries.first()
        LLMAvailableModel(
            id = id,
            displayName = item.stringOrNull("name") ?: id,
            description = item.stringOrNull("description"),
            contextLimit = entries.singleOrNull()?.contextLimit(includeExtendedMetadata),
            maxOutputTokens = if (includeExtendedMetadata) {
                item.objectOrNull("top_provider")?.positiveIntOrNull("max_completion_tokens")
            } else {
                null
            },
            inputModalities = if (includeExtendedMetadata) item.objectOrNull("architecture")
                ?.arrayOrNull("input_modalities")?.toStringSet() else null,
            supportedParameters = if (includeExtendedMetadata) {
                item.arrayOrNull("supported_parameters")?.toStringSet().orEmpty()
            } else {
                emptySet()
            },
        )
    }
}

/** 兼容目录默认以 data 承载模型列表。 */
private fun JsonObject.openAIModels(): List<JsonObject> =
    arrayOrNull("data")?.objects() ?: throw LLMModelCatalogInvalidResponseException()

/** 避免把训练长度和路由目录声明当作本地实例的运行容量。 */
private fun JsonObject.contextLimit(includeExtendedMetadata: Boolean): LLMModelContextLimit? {
    if (includeExtendedMetadata) {
        return positiveIntOrNull("context_length")?.let { tokens ->
            LLMModelContextLimit(tokens, LLMModelContextLimitKind.Model)
        }
    }
    positiveIntOrNull("max_model_len")?.let { tokens ->
        return LLMModelContextLimit(tokens, LLMModelContextLimitKind.Runtime)
    }
    return objectOrNull("meta")?.positiveIntOrNull("n_ctx_train")
        ?.takeIf { stringOrNull("owned_by") == "llamacpp" }
        ?.let { tokens -> LLMModelContextLimit(tokens, LLMModelContextLimitKind.Model) }
}
