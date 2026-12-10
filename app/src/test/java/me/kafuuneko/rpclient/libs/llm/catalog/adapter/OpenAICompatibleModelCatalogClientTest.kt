package me.kafuuneko.rpclient.libs.llm.catalog.adapter

import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogInvalidResponseException
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpenAICompatibleModelCatalogClientTest {
    @Test
    fun standardResponseKeepsModelIdsWithoutAssumingCapabilities() {
        val models = parseOpenAIModelCatalog(
            raw = """
                {
                  "object": "list",
                  "data": [
                    {"id": "chat-model", "owned_by": "provider"},
                    {"id": "embedding-model", "owned_by": "provider"}
                  ]
                }
            """.trimIndent(),
            includeExtendedMetadata = false,
        )

        assertEquals(listOf("chat-model", "embedding-model"), models.map { it.id })
        assertNull(models.first().contextLimit)
        assertEquals(emptySet<String>(), models.first().supportedParameters)
    }

    @Test
    fun openRouterExtensionsArePreservedWhenRequested() {
        val model = parseOpenAIModelCatalog(
            raw = """
                {
                  "data": [
                    {
                      "id": "author/model",
                      "name": "Readable Model",
                      "description": "Description",
                      "context_length": 128000,
                      "supported_parameters": ["temperature", "top_p"],
                      "top_provider": {"max_completion_tokens": 8192}
                    }
                  ]
                }
            """.trimIndent(),
            includeExtendedMetadata = true,
        ).single()

        assertEquals("Readable Model", model.displayName)
        assertEquals(128000, model.contextLimit?.tokens)
        assertEquals(LLMModelContextLimitKind.Model, model.contextLimit?.kind)
        assertEquals(8192, model.maxOutputTokens)
        assertEquals(setOf("temperature", "top_p"), model.supportedParameters)
    }

    @Test
    fun vllmServedLimitRequiresAValidInteger() {
        val models = parseOpenAIModelCatalog(
            raw = """
                {
                  "data": [
                    {"id": "valid", "max_model_len": 32768},
                    {"id": "fractional", "max_model_len": 2048.5},
                    {"id": "overflow", "max_model_len": 4294971392},
                    {"id": "undeclared", "context_length": 8192}
                  ]
                }
            """.trimIndent(),
            includeExtendedMetadata = false,
        )

        assertEquals(32768, models.first().contextLimit?.tokens)
        assertEquals(LLMModelContextLimitKind.Runtime, models.first().contextLimit?.kind)
        models.drop(1).forEach { assertNull(it.contextLimit) }
    }

    @Test
    fun duplicateIdsKeepOnePickerEntryWithoutAnAmbiguousContextLimit() {
        val models = parseOpenAIModelCatalog(
            raw = """
                {
                  "data": [
                    {"id": "shared", "name": "First route", "max_model_len": 8192},
                    {"id": "unique", "max_model_len": 32768},
                    {"id": "shared", "name": "Second route", "max_model_len": 16384}
                  ]
                }
            """.trimIndent(),
            includeExtendedMetadata = false,
        )

        assertEquals(listOf("shared", "unique"), models.map { it.id })
        assertEquals("First route", models.first().displayName)
        assertNull(models.first().contextLimit)
        assertEquals(32768, models.last().contextLimit?.tokens)
    }

    @Test(expected = LLMModelCatalogInvalidResponseException::class)
    fun missingDataArrayIsRejected() {
        parseOpenAIModelCatalog(raw = "{}", includeExtendedMetadata = false)
    }
}
