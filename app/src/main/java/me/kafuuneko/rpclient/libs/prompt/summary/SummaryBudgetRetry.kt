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

/**
 * 在发起摘要的协程内协调输出预算确认与重试。
 *
 * - 每个预算都沿用该任务的摘要快照重建请求。
 * - 仅将已经生成完整摘要的预算写回全局设置。
 */
internal class SummaryBudgetRetry(
    private val mPersistBudget: (initial: Int, confirmed: Int) -> Unit = { initial, confirmed ->
        if (AppModel.summaryResponseTokens == initial) AppModel.summaryResponseTokens = confirmed
    },
) {
    private var mPendingDecision: CompletableDeferred<Boolean>? = null

    /**
     * 只接受当前对话框的首次决定。
     * @param accepted 用户是否接受预算建议。
     */
    fun resolve(accepted: Boolean) {
        mPendingDecision?.complete(accepted)
    }

    /**
     * 每次尝试都用新预算重建完整请求。仅当翻倍后仍为输入留下超过一半的上下文时询问。
     * @param initialBudget 本轮首选的摘要输出预算。
     * @param contextTokens 摘要模型的上下文上限。
     * @param onPrompt 展示预算建议或恢复摘要界面；回调为空时，额度耗尽直接终止本次摘要。
     * @param generate 根据本次输出预算重选输入，生成并校验摘要；没有可摘要内容时返回空。
     * @return 完整有效的摘要结果，或没有可摘要内容时的空值。
     */
    suspend fun <T : Any> run(
        initialBudget: Int,
        contextTokens: Int,
        onPrompt: ((Int?) -> Unit)?,
        generate: suspend (Int) -> T?,
    ): T? {
        var budget = initialBudget
        while (true) {
            val result = try {
                generate(budget)
            } catch (error: Exception) {
                // Repository 可能先拒绝空正文，此时从包装异常中取回服务端停止原因。
                if (error !is SummaryOutputTruncatedException) {
                    val failure = classifyGenerationFailure(error)
                    if (failure !is GenerationFailure.EmptyResponse || !failure.outputTokenLimitReached) throw error
                }
                val prompt = onPrompt ?: throw SummaryOutputTruncatedException()
                // 用整数交叉相乘保留奇数上下文的精确边界。
                val doubled = budget.toLong() * 2
                if (doubled <= 0 || doubled * 2 >= contextTokens) throw SummaryOutputTruncatedException()
                val proposed = doubled.toInt()
                if (!awaitDecision(proposed, prompt)) throw SummaryOutputTruncatedException()
                currentCoroutineContext().ensureActive()
                budget = proposed
                continue
            } ?: return null
            // 成功生成完整摘要后才应用用户确认的预算。
            currentCoroutineContext().ensureActive()
            if (budget != initialBudget) mPersistBudget(initialBudget, budget)
            return result
        }
    }

    /** 生命周期取消也会清除待答复状态，避免旧对话框恢复已结束的任务。 */
    private suspend fun awaitDecision(proposed: Int, onPrompt: (Int?) -> Unit): Boolean {
        val decision = CompletableDeferred<Boolean>()
        mPendingDecision = decision
        try {
            onPrompt(proposed)
            return decision.await()
        } finally {
            mPendingDecision = null
            onPrompt(null)
        }
    }
}
