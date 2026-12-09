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
import me.kafuuneko.rpclient.libs.llm.model.isOutputIncomplete
import me.kafuuneko.rpclient.libs.llm.model.isOutputTokenLimitReached
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryBudgetRetryTest {
    private fun response(reason: String?) = LLMGenerationResponse(
        content = "partial", model = "test", provider = LLMProviderType.Custom,
        finishReason = reason, rawResponse = "",
    )

    @Test
    fun confirmedRetriesOnlySaveTheBudgetThatCompletesTheSummary() = runBlocking {
        val saved = mutableListOf<Int>()
        val attempts = mutableListOf<Int>()
        val prompts = mutableListOf<Int?>()
        val retry = SummaryBudgetRetry { _, confirmed -> saved.add(confirmed) }

        // 部分正文和推理耗尽预算导致的空正文均需重试，只有完整结果才更新设置。
        val result = retry.run(128, 2049, { proposed ->
            prompts.add(proposed)
            if (proposed != null) retry.resolve(true)
        }) { budget ->
            attempts.add(budget)
            assertTrue(saved.isEmpty())
            when (budget) {
                128 -> response("length").requireCompleteSummaryOutput()
                256 -> throw LLMProviderRequestException("summary", LLMEmptyResponseException(true))
            }
            "complete"
        }
        assertEquals("complete", result)
        assertEquals(listOf(128, 256, 512), attempts)
        assertEquals(listOf(512), saved)
        assertEquals(listOf(256, null, 512, null), prompts)
    }

    @Test
    fun doubledBudgetMustBeStrictlyBelowHalfOfActualContext() = runBlocking {
        for (context in listOf(1023, 1024, 1025)) {
            val proposals = mutableListOf<Int>()
            val retry = SummaryBudgetRetry { _, _ -> error("Declining must preserve settings") }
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
        val retry = SummaryBudgetRetry { _, confirmed -> saved.add(confirmed) }
        val error = runCatching {
            retry.run(128, 1024, { if (it != null) retry.resolve(true) }) {
                attempts.add(it)
                response("MAX_TOKENS").requireCompleteSummaryOutput()
            }
        }.exceptionOrNull()
        assertTrue(error is SummaryOutputTruncatedException)
        assertEquals(listOf(128, 256), attempts)
        assertTrue(saved.isEmpty())
    }

    @Test
    fun rejectedBudgetAndEmptyRetryLeaveTheSettingUntouched() = runBlocking {
        val retry =
            SummaryBudgetRetry { _, _ -> error("An unsuccessful retry must preserve settings") }
        val rejection = LLMResponseException("invalid max_tokens")
        val confirm: (Int?) -> Unit = { if (it != null) retry.resolve(true) }
        // 两次试用均未生成完整摘要，服务拒绝与候选为空都不能提交新设置。
        val failure = runCatching {
            retry.run<String>(
                initialBudget = 128,
                contextTokens = 1024,
                onPrompt = confirm
            ) { budget ->
                if (budget == 128) throw SummaryOutputTruncatedException()
                throw rejection
            }
        }.exceptionOrNull()
        assertSame(rejection, failure)

        val absent = retry.run<String>(
            initialBudget = 128,
            contextTokens = 1024,
            onPrompt = confirm
        ) { budget ->
            if (budget == 128) throw SummaryOutputTruncatedException()
            null
        }
        assertNull(absent)
    }

    @Test
    fun decliningDoesNotPersistOrRetry() = runBlocking {
        val retry = SummaryBudgetRetry { _, _ -> error("Unexpected change") }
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
        val retry = SummaryBudgetRetry { _, _ -> error("Preflight must preserve settings") }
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

    /** 被过滤或因上下文窗口而停止的正文不能进入摘要，也不会触发预算重试。 */
    @Test
    fun providerInterruptionReasonsRejectPartialSummaryWithoutIncreasingBudget() = runBlocking {
        val reasons = listOf(
            "incomplete",
            "content_filter",
            " SAFETY ",
            "RECITATION",
            "BLOCKLIST",
            "PROHIBITED_CONTENT",
            "SPII",
            "LANGUAGE",
            "refusal",
            "model_context_window_exceeded",
        )
        val retry = SummaryBudgetRetry { _, _ -> error("Unexpected budget change") }
        // 逐项通过实际摘要校验，预算有空间翻倍时也不得询问或重试。
        for (reason in reasons) {
            val partial = response(reason)
            assertTrue(reason, partial.isOutputIncomplete())
            assertFalse(reason, partial.isOutputTokenLimitReached())
            val error = runCatching {
                retry.run(128, 1024, { error("Unexpected budget prompt for $reason") }) {
                    partial.requireCompleteSummaryOutput()
                }
            }.exceptionOrNull()
            assertTrue(reason, error is LLMResponseException)
        }
    }

    /** 正常结束或兼容服务省略原因时可保存摘要。 */
    @Test
    fun normalAndUnspecifiedStopReasonsAllowSummary() {
        for (reason in listOf("stop", "STOP", "end_turn", "completed", null)) {
            val complete = response(reason)
            assertFalse(complete.isOutputIncomplete())
            assertFalse(complete.isOutputTokenLimitReached())
            complete.requireCompleteSummaryOutput()
        }
    }

    @Test
    fun unrelatedIncompleteAndEmptyResultsKeepOriginalFailure() = runBlocking {
        val retry = SummaryBudgetRetry { _, _ -> error("Unexpected change") }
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
        val retry = SummaryBudgetRetry { _, _ -> error("Unexpected change") }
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
