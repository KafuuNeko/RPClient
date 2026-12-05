package me.kafuuneko.rpclient.libs.prompt.summary

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.llm.LLMEmptyResponseException
import me.kafuuneko.rpclient.libs.llm.LLMProviderRequestException
import me.kafuuneko.rpclient.libs.llm.LLMResponseException
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationResponse
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryBudgetRetryTest {
    private fun response(reason: String) = LLMGenerationResponse(
        content = "partial", model = "test", provider = LLMProviderType.Custom,
        finishReason = reason, rawResponse = "",
    )

    @Test
    fun confirmedTruncationsRebuildWithSavedBudgetUntilComplete() = runBlocking {
        val saved = mutableListOf<Int>()
        val attempts = mutableListOf<Int>()
        val prompts = mutableListOf<Int?>()
        val retry = SummaryBudgetRetry { saved.add(it) }

        // 依次模拟有部分正文和推理耗尽预算导致的空正文，两次确认均须先写设置。
        val result = retry.run(128, 2049, { proposed ->
            prompts.add(proposed)
            if (proposed != null) retry.resolve(true)
        }) { budget ->
            attempts.add(budget)
            when (budget) {
                128 -> response("length").requireCompleteSummaryOutput()
                256 -> {
                    assertEquals(256, saved.last())
                    throw LLMProviderRequestException("summary", LLMEmptyResponseException(true))
                }

                else -> assertEquals(512, saved.last())
            }
            "complete"
        }
        assertEquals("complete", result)
        assertEquals(listOf(128, 256, 512), attempts)
        assertEquals(listOf(256, 512), saved)
        assertEquals(listOf(256, null, 512, null), prompts)
    }

    @Test
    fun doubledBudgetMustBeStrictlyBelowHalfOfActualContext() = runBlocking {
        for (context in listOf(1023, 1024, 1025)) {
            val proposals = mutableListOf<Int>()
            val retry = SummaryBudgetRetry { error("Declining must preserve settings") }
            val error = runCatching {
                retry.run(256, context, { proposed ->
                    if (proposed != null) {
                        proposals.add(proposed)
                        retry.resolve(false)
                    }
                }) { response("max_output_tokens").requireCompleteSummaryOutput() }
            }.exceptionOrNull()
            assertTrue(error is SummaryOutputTruncatedException)
            assertEquals(if (context == 1025) listOf(512) else emptyList<Int>(), proposals)
        }
    }

    @Test
    fun secondTruncationAtThresholdEndsWithoutAnotherOffer() = runBlocking {
        val saved = mutableListOf<Int>()
        val attempts = mutableListOf<Int>()
        val retry = SummaryBudgetRetry { saved.add(it) }
        val error = runCatching {
            retry.run(128, 1024, { if (it != null) retry.resolve(true) }) {
                attempts.add(it)
                response("MAX_TOKENS").requireCompleteSummaryOutput()
            }
        }.exceptionOrNull()
        assertTrue(error is SummaryOutputTruncatedException)
        assertEquals(listOf(128, 256), attempts)
        assertEquals(listOf(256), saved)
    }

    @Test
    fun decliningDoesNotPersistOrRetry() = runBlocking {
        val retry = SummaryBudgetRetry { error("Unexpected change") }
        val attempts = mutableListOf<Int>()
        val error = runCatching {
            retry.run(128, 1024, { proposed ->
                if (proposed != null) {
                    retry.resolve(false)
                    retry.resolve(true)
                }
            }) {
                attempts.add(it)
                throw LLMEmptyResponseException(true)
            }
        }.exceptionOrNull()
        assertTrue(error is SummaryOutputTruncatedException)
        assertEquals(listOf(128), attempts)
    }

    @Test
    fun replyPreflightStopsAfterTruncatedSummaryWithoutChangingTheBudget() = runBlocking {
        val retry = SummaryBudgetRetry { error("Preflight must preserve settings") }
        val attempts = mutableListOf<Int>()
        val error = runCatching {
            retry.run(initialBudget = 128, contextTokens = 1024, onPrompt = null) { budget ->
                attempts.add(budget)
                response("length").requireCompleteSummaryOutput()
            }
        }.exceptionOrNull()
        assertTrue(error is SummaryOutputTruncatedException)
        assertEquals(listOf(128), attempts)
    }

    @Test
    fun unrelatedIncompleteAndEmptyResultsKeepOriginalFailure() = runBlocking {
        val retry = SummaryBudgetRetry { error("Unexpected change") }
        val incomplete =
            runCatching { response("incomplete").requireCompleteSummaryOutput() }.exceptionOrNull()
        assertTrue(incomplete is LLMResponseException)
        for (failure in listOf(requireNotNull(incomplete), LLMEmptyResponseException(false))) {
            val error = runCatching {
                retry.run(128, 1024, { error("Unexpected prompt") }) { throw failure }
            }.exceptionOrNull()
            assertSame(failure, error)
        }
    }

    @Test
    fun cancellingWhilePromptIsOpenReleasesTaskWithoutSaving() = runBlocking {
        val retry = SummaryBudgetRetry { error("Unexpected change") }
        val shown = CompletableDeferred<Unit>()
        val prompts = mutableListOf<Int?>()
        val job = launch {
            retry.run(128, 1024, {
                prompts.add(it)
                if (it != null) shown.complete(Unit)
            }) { throw SummaryOutputTruncatedException() }
        }
        shown.await()
        job.cancelAndJoin()
        retry.resolve(true)
        assertEquals(listOf(256, null), prompts)
        assertTrue(job.isCancelled)
    }
}
