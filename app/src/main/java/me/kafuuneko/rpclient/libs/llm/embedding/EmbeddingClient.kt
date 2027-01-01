package me.kafuuneko.rpclient.libs.llm.embedding

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.Strictness
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.adapter.JsonMediaType
import me.kafuuneko.rpclient.libs.llm.adapter.LLMResponseTooLargeException
import me.kafuuneko.rpclient.libs.llm.adapter.await
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogInvalidResponseException
import me.kafuuneko.rpclient.libs.llm.catalog.adapter.parseOpenAIModelCatalog
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import kotlin.time.Duration.Companion.milliseconds

internal const val MAX_DIMENSION = 4096

/** 可跨网络边界传递的失败分类，禁止携带原始异常。 */
enum class VectorFailure {
    InvalidSettings, Credentials, Unauthorized, Forbidden, RateLimited, Input, TooLong,
    Timeout, Network, InvalidResponse, Dimension, Changed, Storage, Cancelled
}

/** 仅保留失败分类与可公开的 HTTP 状态码，丢弃请求、响应及异常原文。 */
internal class VectorException(
    val failure: VectorFailure,
    val httpStatus: Int? = null,
) : Exception(failure.name)

/** 将用户指定的服务根路径和完整地址归一到唯一的实际请求地址。 */
internal fun embeddingUrl(value: String): String? {
    val raw = value.trim()
    if (!raw.startsWith("https://", true) && !raw.startsWith("http://", true)) return null
    if ('\\' in raw || '@' in raw.substringAfter("://").substringBefore('/') ||
        raw.any { it.isISOControl() }
    ) return null
    val url = raw.toHttpUrlOrNull() ?: return null
    if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.query != null || url.fragment != null
    ) return null
    val path = url.encodedPath.trimEnd('/').removeSuffix("/embeddings")
    return url.newBuilder().encodedPath("$path/embeddings").build().toString()
}

/**
 * 从规范化的向量请求地址派生同源目录，保留自建网关的完整路径前缀。
 * @param url 已由 [embeddingUrl] 校验的向量化地址。
 * @return 服务商专用目录或兼容协议的通用目录。
 */
internal fun embeddingCatalogUrl(url: String): String {
    val base = url.removeSuffix("/embeddings")
    return when (base) {
        // OpenRouter 的通用目录默认只返回文本输出模型。
        "https://openrouter.ai/api/v1" -> "$base/embeddings/models"
        "https://api.siliconflow.cn/v1", "https://api.siliconflow.com/v1" ->
            "$base/models?sub_type=embedding"

        else -> "$base/models"
    }
}

/** 自定义认证覆盖同名默认值，传输层头和最终请求地址由客户端控制。 */
internal fun embeddingHeaders(key: String, custom: String): Headers {
    val headers = Headers.Builder()
    if (key.isNotBlank()) headers.set("Authorization", "Bearer " + key.trim())
    // 允许自定义认证覆盖同名头，保留由客户端控制的地址和报文格式。
    for (line in custom.lines().filter { it.isNotBlank() }) {
        val name = line.substringBefore(':').trim()
        require(':' in line && name.matches(Regex("[a-zA-Z0-9_-]+")))
        require(
            name.lowercase() !in setOf(
                "host",
                "content-length",
                "content-type",
                "transfer-encoding",
                "connection",
                "accept-encoding"
            )
        )
        headers.set(name, line.substringAfter(':').trim())
    }
    return headers.build()
}

/**
 * 非流式向量协议客户端。
 * - 与聊天共用连接池和取消逻辑，关闭重定向和失败重试，沿用共享客户端的 HTTP 调试日志。
 * - 严格校验整批响应，按输入顺序交付单位向量。
 */
class EmbeddingClient(shared: OkHttpClient) {
    private val mClient = shared.newBuilder()
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(60, TimeUnit.SECONDS).build()
    private val mQuery = mClient.newBuilder()
        .callTimeout(QUERY_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS).build()
    private val mJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    /**
     * 查询模型目录，使用向量请求相同的重定向限制和错误正文保护。
     *
     * @param url 已规范化的向量化地址。
     * @param headers 与本次编辑目标绑定的请求头。
     * @return 优先展示名称含向量化标记的模型，保留无法从名称推断能力的别名。
     */
    internal suspend fun listModels(url: String, headers: Headers): List<LLMAvailableModel> {
        val request = Request.Builder()
            .url(embeddingCatalogUrl(url))
            .headers(headers)
            .get()
            .build()
        // 目录与向量请求使用同一响应上限，但错误由目录选择器统一分类。
        val raw = try {
            mClient.await(request = request, maxBytes = MAX_RESPONSE, includeErrorBody = false)
        } catch (_: LLMResponseTooLargeException) {
            throw LLMModelCatalogInvalidResponseException()
        }
        currentCoroutineContext().ensureActive()
        // 通用目录没有统一的能力字段，名称只用于排序，保存时再验证真实向量。
        return parseOpenAIModelCatalog(raw = raw, includeExtendedMetadata = false)
            .sortedByDescending { model ->
                model.id.contains("embed", ignoreCase = true) ||
                    model.displayName.contains("embed", ignoreCase = true)
            }
    }

    /**
     * 发送完整批次的向量化请求，并返回与输入顺序一致的单位向量列表。
     *
     * - 仅实时召回查询（`query = true`）启用短超时并转换为 [VectorFailure.Timeout] 供上层降级；外部协程取消始终原样抛出。
     * - 请求体中的 `dimensions` 用于要求服务端降维，`expected` 用于校验实际返回维度是否与当前向量空间一致。
     *
     * @param url 完整的 Embeddings 接口地址。
     * @param model 目标向量模型标识。
     * @param dimensions 随请求发送的可选目标维度；为空时不附带 `dimensions` 字段。
     * @param headers 已组装认证与自定义项的 HTTP 请求头。
     * @param texts 待向量化的非空文本列表，返回结果严格保持该顺序。
     * @param expected 解码阶段要求匹配的向量维度；连通性测试可为空以探测服务端默认维度，其他调用使用已校验维度。
     * @param query 是否属于聊天前的实时召回查询，决定是否启用短超时保护。
     * @return 与 [texts] 一一对应的单位长度向量列表。
     * @throws VectorException 当 HTTP 状态异常、响应过大或格式非法、维度失配或查询超时时抛出分类失败。
     * @throws CancellationException 当外部调用协程被取消时原样传播。
     */
    internal suspend fun embed(
        url: String, model: String, dimensions: Int?, headers: Headers,
        texts: List<String>, expected: Int? = dimensions, query: Boolean = false,
    ): List<FloatArray> {
        try {
            // 固定浮点编码，避免兼容服务默认返回 base64。
            val payload = JsonObject().apply {
                addProperty("model", model)
                addProperty("encoding_format", "float")
                dimensions?.let { addProperty("dimensions", it) }
                add("input", JsonArray().apply { texts.forEach { add(it) } })
            }
            val request = Request.Builder().url(url).headers(headers)
                .post(payload.toString().toRequestBody(JsonMediaType)).build()
            // 包括在共享调度器中的排队时间。错误体可能包含服务端回显。
            val raw = if (query) {
                withTimeoutOrNull(QUERY_TIMEOUT_MILLIS.milliseconds) {
                    mQuery.await(request, MAX_RESPONSE, includeErrorBody = false)
                } ?: throw VectorException(VectorFailure.Timeout)
            } else {
                mClient.await(request, MAX_RESPONSE, includeErrorBody = false)
            }
            currentCoroutineContext().ensureActive()
            return decode(raw, texts.size, expected)
        } catch (error: CancellationException) {
            throw error
        } catch (error: VectorException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            val failure = when (error) {
                is LLMHttpStatusException -> when (error.statusCode) {
                    401 -> VectorFailure.Unauthorized
                    403 -> VectorFailure.Forbidden
                    429 -> VectorFailure.RateLimited
                    400, 413, 422 -> VectorFailure.Input
                    else -> VectorFailure.Network
                }

                is LLMResponseTooLargeException -> VectorFailure.InvalidResponse
                is InterruptedIOException -> VectorFailure.Timeout
                is IOException -> VectorFailure.Network
                else -> VectorFailure.InvalidResponse
            }
            throw VectorException(
                failure = failure,
                httpStatus = (error as? LLMHttpStatusException)?.statusCode
            )
        }
    }

    /** 索引必须构成完整排列，归一化前验证浮点范围和维度。 */
    private fun decode(raw: String, size: Int, expected: Int?): List<FloatArray> {
        val data = mJson.fromJson(raw, JsonObject::class.java).getAsJsonArray("data")
        require(data.size() == size && size > 0)
        val vectors = arrayOfNulls<FloatArray>(size)
        var dimension = 0
        for (item in data) {
            // 不接受字符串索引或截断小数索引。
            val row = item.asJsonObject
            val index =
                row.getAsJsonPrimitive("index").also { require(it.isNumber) }.asString.toInt()
            require(index in vectors.indices && vectors[index] == null)
            val values = row.getAsJsonArray("embedding")
            if (values.size() > MAX_DIMENSION) throw VectorException(VectorFailure.Dimension)
            require(values.size() > 0)
            if (dimension == 0) dimension = values.size()
            require(values.size() == dimension)
            val vector = FloatArray(dimension) {
                val number = values[it].asJsonPrimitive
                require(number.isNumber)
                number.asFloat.also { value -> require(value.isFinite()) }
            }
            val norm = sqrt(vector.sumOf { it.toDouble() * it })
            require(norm > 0 && norm.isFinite())
            vectors[index] = FloatArray(dimension) { (vector[it] / norm).toFloat() }
        }
        // 单个异常元素不能将整个空间错误标记为维度变化。
        if (expected != null && dimension != expected) throw VectorException(VectorFailure.Dimension)
        return vectors.requireNoNulls().toList()
    }

    private companion object {
        const val QUERY_TIMEOUT_MILLIS = 5_000L
        const val MAX_RESPONSE = 4 * 1024 * 1024
    }
}
