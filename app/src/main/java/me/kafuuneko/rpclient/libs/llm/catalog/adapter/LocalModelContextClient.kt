package me.kafuuneko.rpclient.libs.llm.catalog.adapter

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.adapter.JsonMediaType
import me.kafuuneko.rpclient.libs.llm.adapter.await
import me.kafuuneko.rpclient.libs.llm.adapter.normalizedBaseUrl
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogInvalidResponseException
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 读取自托管模型服务的原生上下文元数据。
 *
 * - 已知服务只查询自己的端点，目录未标明服务时尝试能按模型查找的原生列表。
 * - 查询保留反向代理前缀，凭据只发送至已配置服务，并阻止路由端自动加载模型。
 */
internal class LocalModelContextClient(
    client: OkHttpClient,
    private val mProvider: LLMProviderConfig,
) {
    private val mClient = client.newBuilder().followRedirects(false).build()

    /**
     * 检测模型当前可用的上下文窗口。
     * @param modelId 兼容接口使用的模型标识。
     * @param catalogOwner 兼容目录已确认的服务标识。
     * @return 运行状态或模型声明，找不到匹配元数据时为空。
     */
    suspend fun detect(modelId: String, catalogOwner: String?): LLMModelContextLimit? {
        return when (catalogOwner) {
            "llamacpp" -> {
                // 路由模式按模型名转发查询，关闭自动加载避免查询分配显存。
                val url = nativeContextUrl(mProvider.normalizedBaseUrl(), "props").newBuilder()
                    .addQueryParameter("model", modelId)
                    .addQueryParameter("autoload", "false")
                    .build()
                query(url)?.objectOrNull("default_generation_settings")?.positiveIntOrNull("n_ctx")
                    ?.let { tokens ->
                        LLMModelContextLimit(
                            tokens,
                            LLMModelContextLimitKind.Runtime
                        )
                    }
            }

            "koboldcpp" -> {
                val url = nativeContextUrl(
                    mProvider.normalizedBaseUrl(),
                    "api/extra/true_max_context_length"
                )
                query(url)?.positiveIntOrNull("value")?.let { tokens ->
                    LLMModelContextLimit(tokens, LLMModelContextLimitKind.Runtime)
                }
            }

            // 这两个服务的兼容目录未必有专用标识，原生列表需要再次匹配模型。
            else -> detectOllama(modelId) ?: detectLmStudio(modelId)
        }
    }

    /** 先匹配运行中的实例，再查询无需加载模型的详情。 */
    private suspend fun detectOllama(modelId: String): LLMModelContextLimit? {
        val url = nativeContextUrl(mProvider.normalizedBaseUrl(), "api/ps")
        val models = query(url, optionalEndpoint = true)?.arrayOrNull("models")?.objects()
            ?: return null
        findOllamaRunningLimit(models, modelId)?.let { return it }

        val detailsUrl = nativeContextUrl(mProvider.normalizedBaseUrl(), "api/show")
        val payload = JsonObject().apply { addProperty("model", modelId) }
        val details = query(detailsUrl, payload = payload, optionalEndpoint = true) ?: return null
        return readOllamaDeclaredLimit(details)
    }

    /** 通过模型或已加载实例 ID 读取 LM Studio 的原生目录。 */
    private suspend fun detectLmStudio(modelId: String): LLMModelContextLimit? {
        val url = nativeContextUrl(mProvider.normalizedBaseUrl(), "api/v1/models")
        val models = query(url, optionalEndpoint = true)?.arrayOrNull("models")?.objects()
            ?: return null
        return findLmStudioContextLimit(models, modelId)
    }

    /** 原生端点可因旧版本、代理路由或模型未加载而不可用。 */
    private suspend fun query(
        url: HttpUrl,
        payload: JsonObject? = null,
        optionalEndpoint: Boolean = false,
    ): JsonObject? {
        val builder = Request.Builder().url(url).applyOpenAIModelCatalogHeaders(mProvider)
        if (payload != null) builder.post(payload.toString().toRequestBody(JsonMediaType))
        return try {
            parseCatalogJsonObject(mClient.await(builder.build()))
        } catch (error: LLMHttpStatusException) {
            // 代理可能把原生端点重定向到首页或登录页，保持同源探测并继续回退。
            val unsupported = error.statusCode in 300..399 ||
                error.statusCode in setOf(400, 404, 405, 501, 503)
            // 已确认端点的鉴权错误仍交给调用方处理。
            val restricted = optionalEndpoint && error.statusCode in setOf(401, 403)
            if (unsupported || restricted) null else throw error
        } catch (_: LLMModelCatalogInvalidResponseException) {
            null
        }
    }
}

/**
 * 从兼容地址派生同源的原生端点，保留反向代理前缀。
 * @param baseUrl 用户填写的兼容 API 地址。
 * @param path 适配器定义的原生接口路径。
 * @return 绑定在已配置服务的原生接口地址。
 */
internal fun nativeContextUrl(baseUrl: String, path: String): HttpUrl {
    val base = baseUrl.toHttpUrl()
    val prefix = base.encodedPath.trimEnd('/').removeSuffix("/v1")
    return base.newBuilder().encodedPath("$prefix/$path").query(null).fragment(null).build()
}

/** 匹配 Ollama 实例，允许服务端的默认标签和命名空间写全。 */
internal fun findOllamaRunningLimit(
    models: List<JsonObject>,
    modelId: String,
): LLMModelContextLimit? {
    val name = modelId.ollamaCanonicalName()
    val instance = models.singleOrNull { model ->
        val runningName = model.stringOrNull("model") ?: model.stringOrNull("name")
        runningName?.ollamaCanonicalName() == name
    }
    return instance?.positiveIntOrNull("context_length")?.let { tokens ->
        LLMModelContextLimit(tokens, LLMModelContextLimitKind.Runtime)
    }
}

/** 缺少运行实例时，使用 Modelfile 配置或架构声明作为建议。 */
internal fun readOllamaDeclaredLimit(details: JsonObject): LLMModelContextLimit? {
    val configured = details.stringOrNull("parameters")?.lineSequence()
        ?.mapNotNull { line ->
            val match = ollamaContextParameter.matchEntire(line.trim()) ?: return@mapNotNull null
            match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }
        }
        ?.lastOrNull()
    // 部分旧版接口只返回架构专用字段，使用唯一字段时也保留声明来源。
    val modelInfo = details.objectOrNull("model_info")
    val architecture = modelInfo?.stringOrNull("general.architecture")
    val contextKey = architecture?.let { "$it.context_length" }
        ?: modelInfo?.keySet()?.singleOrNull { key ->
            key.endsWith(".context_length") && key.count { it == '.' } == 1
        }
    val tokens = configured ?: contextKey?.let { modelInfo?.positiveIntOrNull(it) }
    return tokens?.let { LLMModelContextLimit(it, LLMModelContextLimitKind.Model) }
}

/** 优先采用匹配实例的运行窗口；轮换到多个实例时使用可一致确认的长度。 */
internal fun findLmStudioContextLimit(
    models: List<JsonObject>,
    modelId: String,
): LLMModelContextLimit? {
    // 只使用明确对应的 LLM 条目，模型可能以加载时设置的实例别名被选中。
    val model = models.singleOrNull { item ->
        item.stringOrNull("type") == "llm" && (
            item.stringOrNull("key") == modelId ||
                item.loadedInstances().any { it.stringOrNull("id") == modelId }
            )
    } ?: return null
    val instances = model.loadedInstances()
    val matching = instances.filter { it.stringOrNull("id") == modelId }.ifEmpty { instances }
    val widths = matching.map { it.objectOrNull("config")?.positiveIntOrNull("context_length") }
    val runningTokens = widths.distinct().singleOrNull()
    if (runningTokens != null) return LLMModelContextLimit(
        runningTokens,
        LLMModelContextLimitKind.Runtime
    )

    // 多实例窗口不同或字段缺失时，模型上限仍可作为带来源的建议。
    return model.positiveIntOrNull("max_context_length")?.let { tokens ->
        LLMModelContextLimit(tokens, LLMModelContextLimitKind.Model)
    }
}

private fun JsonObject.loadedInstances(): List<JsonObject> =
    arrayOrNull("loaded_instances")?.objects().orEmpty()

private fun String.ollamaCanonicalName(): String {
    val name = removePrefix("library/")
    return if (':' in name.substringAfterLast('/')) name else "$name:latest"
}

private val ollamaContextParameter = Regex("""num_ctx\s+(\d+)""")
