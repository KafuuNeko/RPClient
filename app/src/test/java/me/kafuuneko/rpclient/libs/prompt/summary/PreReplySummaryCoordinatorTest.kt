package me.kafuuneko.rpclient.libs.prompt.summary

import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

/** 验证原请求尚未通过校验时的摘要触发，以及候选失败时的回退规则。 */
class PreReplySummaryCoordinatorTest {

    /** 原请求超预算时，候选摘要可腾出发送本轮回复所需的空间。 */
    @Test
    fun initialBudgetFailureCanTriggerSummary() = runBlocking {
        val coordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        val checkedRequests = mutableListOf<String?>()
        val saved = mutableListOf<String>()

        val result = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { request ->
                checkedRequests += request
                true
            },
            shouldTrigger = { error("An over-budget request has already reached the threshold") },
            isLastSpeaker = true,
            hasCandidates = { true },
            generate = { "short summary" },
            build = { summary ->
                if (summary == null) {
                    throw PromptBudgetExceededException(
                        requiredTokens = 3_400,
                        promptBudget = 3_072
                    )
                }
                "reply with $summary"
            },
            commit = { summary -> saved.add(summary) },
        )

        // 先检查会话仍允许摘要，再依据通过预算的实际请求决定提交。
        assertEquals("reply with short summary", result)
        assertEquals(listOf(null, result), checkedRequests)
        assertEquals(listOf("short summary"), saved)
    }

    /** 候选重新纳入缺失附件时，保留可发送的原请求并丢弃候选。 */
    @Test
    fun missingAttachmentInCandidateKeepsOriginalRequest() = runBlocking {
        val coordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        val result = coordinator.resolve(
            summaryEnabled = { true },
            eligibleForSummary = { true },
            shouldTrigger = { true },
            isLastSpeaker = true,
            hasCandidates = { true },
            generate = { "short summary" },
            build = { summary ->
                // 只有候选请求才重新纳入被原请求裁掉的图片。
                if (summary != null) throw ImageRequestException(ImageRequestFailure.Missing)
                "original reply"
            },
            commit = { error("A request with a missing attachment must not commit a summary") },
        )

        assertEquals("original reply", result)
    }

    /** 无可发送的候选时保留原预算诊断，避免把试算失败呈现为本轮回复的错误。 */
    @Test
    fun failedCandidateKeepsOriginalBudgetError() = runBlocking {
        val coordinator = PreReplySummaryCoordinator<String>(mHasFixedBoundary = true)
        val original = PromptBudgetExceededException(requiredTokens = 3_400, promptBudget = 3_072)

        val failure = try {
            coordinator.resolve<String>(
                summaryEnabled = { true },
                eligibleForSummary = { true },
                shouldTrigger = { true },
                isLastSpeaker = true,
                hasCandidates = { true },
                generate = { "short summary" },
                build = { summary ->
                    if (summary == null) throw original
                    throw ImageRequestException(ImageRequestFailure.Missing)
                },
                commit = { error("The failed candidate must not be committed") },
            )
            error("Expected the original budget error")
        } catch (error: PromptBudgetExceededException) {
            error
        }

        // 原请求也无法发送时，保留它的预算信息供界面引导用户调整配置。
        assertSame(original, failure)
    }
}
