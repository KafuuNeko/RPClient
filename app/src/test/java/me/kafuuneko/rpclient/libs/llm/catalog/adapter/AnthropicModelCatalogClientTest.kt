package me.kafuuneko.rpclient.libs.llm.catalog.adapter

import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogInvalidResponseException
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimitKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AnthropicModelCatalogClientTest {
    @Test
    fun responseExposesNextCursorOnlyWhenMorePagesExist() {
        val page = parseAnthropicModelCatalogPage(
            raw = """
                {
                  "data": [
                    {
                      "id": "claude-model",
                      "display_name": "Claude Model",
                      "max_input_tokens": 200000,
                      "max_tokens": 8192
                    }
                  ],
                  "has_more": true,
                  "last_id": "cursor"
                }
            """.trimIndent(),
        )

        assertEquals("claude-model", page.models.single().id)
        assertEquals("Claude Model", page.models.single().displayName)
        assertEquals(200000, page.models.single().contextLimit?.tokens)
        assertEquals(LLMModelContextLimitKind.Input, page.models.single().contextLimit?.kind)
        assertEquals(8192, page.models.single().maxOutputTokens)
        assertEquals("cursor", page.nextAfterId)
    }

    @Test
    fun finalPageDoesNotReuseLastId() {
        val page = parseAnthropicModelCatalogPage(
            raw = """
                {
                  "data": [],
                  "has_more": false,
                  "last_id": "ignored"
                }
            """.trimIndent(),
        )

        assertNull(page.nextAfterId)
    }

    @Test(expected = LLMModelCatalogInvalidResponseException::class)
    fun missingCursorOnNonFinalPageIsRejected() {
        parseAnthropicModelCatalogPage("""{"data":[],"has_more":true}""")
    }
}
