package me.kafuuneko.rpclient.libs.llm.catalog.adapter

import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.llm.LLMHttpStatusException
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalModelContextClientTest {
    @Test
    fun llamaRuntimeWinsOverTrainingLimitAndUsesSameProxyPrefix() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = catalogClient(
            responses = mapOf(
                "/proxy/v1/models" to llamaCatalog,
                "/proxy/props" to """{"default_generation_settings":{"n_ctx":16384},"total_slots":4}""",
            ),
            requests = requests,
        )

        assertEquals(
            LLMModelContextLimit(16384, LLMModelContextLimitKind.Runtime),
            client.detectContextLimit("owner/model"),
        )
        assertEquals(
            listOf("/proxy/v1/models", "/proxy/props"),
            requests.map { it.url.encodedPath })
        val probe = requests.last()
        assertEquals("owner/model", probe.url.queryParameter("model"))
        assertEquals("false", probe.url.queryParameter("autoload"))
        assertEquals("Bearer test-key", probe.header("Authorization"))
    }

    /** llama.cpp 原生端点被代理重定向时，回退到同源目录中的模型上限。 */
    @Test
    fun redirectedLlamaPropsFallsBackToCatalogLimit() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = catalogClient(
            responses = mapOf("/proxy/v1/models" to llamaCatalog),
            requests = requests,
            responseCodes = mapOf("/proxy/props" to 302),
        )

        assertEquals(
            LLMModelContextLimit(131072, LLMModelContextLimitKind.Model),
            client.detectContextLimit("owner/model"),
        )
        assertEquals(
            listOf("/proxy/v1/models", "/proxy/props"),
            requests.map { it.url.encodedPath })
    }

    /** Ollama 猜测端点被重定向时，继续探测原地址上的 LM Studio 原生目录。 */
    @Test
    fun redirectedOllamaProbeContinuesToLmStudio() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = catalogClient(
            responses = mapOf(
                "/proxy/api/v1/models" to """
                    {"models":[{"type":"llm","key":"model","max_context_length":131072}]}
                """.trimIndent(),
            ),
            requests = requests,
            responseCodes = mapOf("/proxy/api/ps" to 302),
        )

        assertEquals(
            LLMModelContextLimit(131072, LLMModelContextLimitKind.Model),
            client.detectContextLimit("model"),
        )
        assertEquals(
            listOf("/proxy/v1/models", "/proxy/api/ps", "/proxy/api/v1/models"),
            requests.map { it.url.encodedPath },
        )
    }

    @Test
    fun missingLlamaInstanceOnlyOffersTrainingLimit() = runBlocking {
        val client = catalogClient(responses = mapOf("/proxy/v1/models" to llamaCatalog))
        assertEquals(
            LLMModelContextLimit(131072, LLMModelContextLimitKind.Model),
            client.detectContextLimit("owner/model"),
        )
    }

    @Test
    fun restrictedLlamaPropsKeepsTheTrainingLimitFromThePublicDirectory() = runBlocking {
        for (status in listOf(401, 403, 502, 504)) {
            val client = catalogClient(
                responses = mapOf("/proxy/v1/models" to llamaCatalog),
                responseCodes = mapOf("/proxy/props" to status),
            )
            assertEquals(
                LLMModelContextLimit(131072, LLMModelContextLimitKind.Model),
                client.detectContextLimit("owner/model"),
            )
        }
    }

    @Test
    fun restrictedLlamaPropsWithoutCatalogMetadataReportsTheAuthFailure() = runBlocking {
        for (status in listOf(403, 502, 504)) {
            val client = catalogClient(
                responses = mapOf(
                    "/proxy/v1/models" to """{"data":[{"id":"owner/model","owned_by":"llamacpp"}]}""",
                ),
                responseCodes = mapOf("/proxy/props" to status),
            )
            val error = runCatching { client.detectContextLimit("owner/model") }.exceptionOrNull()
            assertEquals(status, (error as? LLMHttpStatusException)?.statusCode)
        }
    }

    @Test
    fun selectsOllamaRunningInstanceWithTheMatchingTag() = runBlocking {
        val client = catalogClient(
            responses = mapOf(
                "/proxy/api/ps" to """
                    {"models":[
                        {"model":"test:small","context_length":4096},
                        {"model":"test:latest","context_length":32768}
                    ]}
                """.trimIndent(),
            ),
        )
        assertEquals(
            LLMModelContextLimit(32768, LLMModelContextLimitKind.Runtime),
            client.detectContextLimit("test"),
        )
    }

    @Test
    fun unloadedOllamaModelOffersConfiguredLimitWithoutGeneration() = runBlocking {
        val requests = mutableListOf<Request>()
        val client = catalogClient(
            responses = mapOf(
                "/proxy/api/ps" to """{"models":[{"model":"other","context_length":4096}]}""",
                "/proxy/api/show" to """
                    {
                        "parameters":"temperature 0.7\nnum_ctx 8192",
                        "model_info":{"general.architecture":"llama","llama.context_length":131072}
                    }
                """.trimIndent(),
            ),
            requests = requests,
        )
        assertEquals(
            LLMModelContextLimit(8192, LLMModelContextLimitKind.Model),
            client.detectContextLimit("test:small"),
        )
        assertEquals("POST", requests.last().method)
        assertEquals("/proxy/api/show", requests.last().url.encodedPath)
    }

    @Test
    fun lmStudioUsesTheInstanceIdAndDoesNotGuessBetweenInstances() = runBlocking {
        val client = catalogClient(
            responses = mapOf(
                "/proxy/api/v1/models" to """
                    {"models":[{
                        "type":"llm","key":"model","max_context_length":131072,
                        "loaded_instances":[
                            {"id":"small","config":{"context_length":8192}},
                            {"id":"large","config":{"context_length":32768}}
                        ]
                    }]}
                """.trimIndent(),
            ),
        )
        assertEquals(
            LLMModelContextLimit(32768, LLMModelContextLimitKind.Runtime),
            client.detectContextLimit("large"),
        )
        assertEquals(
            LLMModelContextLimit(131072, LLMModelContextLimitKind.Model),
            client.detectContextLimit("model"),
        )
        assertNull(client.detectContextLimit("other"))
    }

    @Test
    fun koboldUsesTheAllocatedWindow() = runBlocking {
        val client = catalogClient(
            responses = mapOf(
                "/proxy/v1/models" to """{"data":[{"id":"kobold/model","owned_by":"koboldcpp"}]}""",
                "/proxy/api/extra/true_max_context_length" to """{"value":16384}""",
            ),
        )
        assertEquals(
            LLMModelContextLimit(16384, LLMModelContextLimitKind.Runtime),
            client.detectContextLimit("kobold/model"),
        )
    }

    /** 在网络边界记录 URL 与认证，并返回服务的实际响应形状。 */
    private fun catalogClient(
        responses: Map<String, String>,
        requests: MutableList<Request> = mutableListOf(),
        responseCodes: Map<String, Int> = emptyMap(),
    ): OpenAICompatibleModelCatalogClient {
        // 原生端点和兼容目录可由代理配置成不同的权限。
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            val path = request.url.encodedPath
            val body = responses[path]
            val statusCode = responseCodes[path] ?: if (body == null) 404 else 200
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(statusCode)
                .message("HTTP $statusCode")
                .apply {
                    if (statusCode in 300..399) header("Location", "https://login.example/")
                }
                .body(body.orEmpty().toResponseBody())
                .build()
        }.build()
        return OpenAICompatibleModelCatalogClient(
            mOkHttpClient = http,
            mProvider = LLMProviderConfig(
                name = "Local models",
                providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible,
                baseUrl = "https://models.example/proxy/v1/",
                apiKey = "test-key",
                model = "test",
            ),
        )
    }

    private val llamaCatalog = """
        {"data":[{"id":"owner/model","owned_by":"llamacpp","meta":{"n_ctx_train":131072}}]}
    """.trimIndent()
}
