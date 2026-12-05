package me.kafuuneko.rpclient.libs.prompt.summary

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.LLMResponseException
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationResponse
import me.kafuuneko.rpclient.libs.llm.model.isOutputIncomplete
import me.kafuuneko.rpclient.libs.llm.model.isOutputTokenLimitReached

/** 摘要明确耗尽输出额度，当前批次的正文不得进入草稿或记忆。 */
internal class SummaryOutputTruncatedException :
    IllegalStateException("Summary output token limit reached")

/** 拒绝截断正文，仅明确的额度停止原因可以触发预算调整。 */
internal fun LLMGenerationResponse.requireCompleteSummaryOutput() {
    if (isOutputTokenLimitReached()) throw SummaryOutputTruncatedException()
    if (isOutputIncomplete()) throw LLMResponseException("incomplete_summary")
}

/** 在页面的摘要协程内等待预算决定，让取消、草稿快照和提交沿用同一任务。 */
internal class SummaryBudgetRetry(
    private val persistBudget: (Int) -> Unit = { AppModel.summaryResponseTokens = it },
) {
    private var pendingDecision: CompletableDeferred<Boolean>? = null

    /** 只接受当前对话框的首次决定。 */
    fun resolve(accepted: Boolean) {
        pendingDecision?.complete(accepted)
    }

    /**
     * 每次尝试都用新预算重建完整请求。仅当翻倍后仍为输入留下超过一半的上下文时询问。
     * @param onPrompt 展示预算建议或恢复摘要界面；回调为空时，额度耗尽直接终止本次摘要。
     * @param generate 根据本次输出预算重新选择输入并生成摘要。
     */
    suspend fun <T> run(
        initialBudget: Int,
        contextTokens: Int,
        onPrompt: ((Int?) -> Unit)?,
        generate: suspend (Int) -> T,
    ): T {
        var budget = initialBudget
        while (true) {
            try {
                return generate(budget)
            } catch (error: Exception) {
                // Repository 可能先拒绝空正文，此时从包装异常中取回服务端停止原因。
                if (error !is SummaryOutputTruncatedException) {
                    val failure = classifyGenerationFailure(error)
                    if (failure !is GenerationFailure.EmptyResponse || !failure.outputTokenLimitReached) throw error
                }
            }
            val prompt = onPrompt ?: throw SummaryOutputTruncatedException()
            // 用整数交叉相乘保留奇数上下文的精确边界。
            val doubled = budget.toLong() * 2
            if (doubled <= 0 || doubled * 2 >= contextTokens) throw SummaryOutputTruncatedException()
            val proposed = doubled.toInt()
            if (!awaitDecision(proposed, prompt)) throw SummaryOutputTruncatedException()
            currentCoroutineContext().ensureActive()
            persistBudget(proposed)
            budget = proposed
        }
    }

    /** 生命周期取消也会清除待答复状态，避免旧对话框恢复已结束的任务。 */
    private suspend fun awaitDecision(proposed: Int, onPrompt: (Int?) -> Unit): Boolean {
        val decision = CompletableDeferred<Boolean>()
        pendingDecision = decision
        try {
            onPrompt(proposed)
            return decision.await()
        } finally {
            pendingDecision = null
            onPrompt(null)
        }
    }
}
