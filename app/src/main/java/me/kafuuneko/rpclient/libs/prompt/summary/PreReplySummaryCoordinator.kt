package me.kafuuneko.rpclient.libs.prompt.summary

import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException

/**
 * 协调单聊和群聊的回复前自动摘要，按实际请求校验候选摘要并决定是否提交。
 *
 * - 原请求超预算也可以触发摘要，使用较短的候选摘要重新校验。
 * - 群聊按成员实际收到的历史试算候选，直到本批最后一位成员通过校验才提交。
 * - 候选摘要导致预算或附件校验失败时，丢弃候选并恢复原请求的结果。
 *
 * @property mHasFixedBoundary 本批次是否因触发用户消息而固定了摘要覆盖边界。
 */
internal class PreReplySummaryCoordinator<TCandidate : Any>(
    private val mHasFixedBoundary: Boolean,
) {
    private var mCanSummarize = true
    private var mPendingCandidate: TCandidate? = null

    /**
     * 为当前回复选择请求，必要时生成或重用候选摘要并在批次结束前提交。
     *
     * @param summaryEnabled 是否开启按上下文占比触发的自动摘要。
     * @param eligibleForSummary 判断当前会话及回复是否允许摘要。原请求超预算时参数为空，由调用方查询会话状态。
     * @param shouldTrigger 构建成功的原请求是否达到上下文占比阈值。
     * @param isLastSpeaker 当前是否为本批次最后一条回复，单聊始终为 true。
     * @param hasCandidates 查询当前是否存在可供回复前摘要的历史候选。
     * @param generate 生成尚未落库的候选摘要；失败或无候选时返回 null。
     * @param build 按实际历史构建请求，null 表示读取已保存摘要，超预算时抛出 [PromptBudgetExceededException]。
     * @param commit 将通过整批校验的候选摘要写入数据库；快照冲突或失败时返回 false。
     * @return 最终用于本次模型调用的请求。
     * @throws PromptBudgetExceededException 回退后原请求仍超出预算时抛出原始预算错误。
     */
    suspend fun <TRequest : Any> resolve(
        summaryEnabled: () -> Boolean,
        eligibleForSummary: suspend (TRequest?) -> Boolean,
        shouldTrigger: (TRequest) -> Boolean,
        isLastSpeaker: Boolean,
        hasCandidates: suspend () -> Boolean,
        generate: suspend () -> TCandidate?,
        build: suspend (TCandidate?) -> TRequest,
        commit: suspend (TCandidate) -> Boolean,
    ): TRequest {
        // 有暂存候选时直接用它试算。首次构建的预算错误保留至回退，避免过早中断摘要。
        var original: Result<TRequest>? = null
        var candidate = mPendingCandidate
        if (candidate == null) {
            val initial = try {
                Result.success(build(null))
            } catch (error: PromptBudgetExceededException) {
                Result.failure(error)
            }
            original = initial
            if (!mCanSummarize || !summaryEnabled()) return initial.getOrThrow()
            val request = initial.getOrNull()
            val meetsThreshold = request == null || shouldTrigger(request)
            if (!meetsThreshold || !eligibleForSummary(request)) {
                return initial.getOrThrow()
            }
            if (!hasCandidates()) {
                mCanSummarize = !mHasFixedBoundary
                return initial.getOrThrow()
            }
            candidate = generate()
            if (candidate == null) {
                mCanSummarize = false
                return initial.getOrThrow()
            }
            mPendingCandidate = candidate
        }

        // 压缩后的历史可能重新纳入原请求裁掉的附件。校验失败时沿用原请求的结果。
        val rebuilt = try {
            build(candidate)
        } catch (error: Exception) {
            if (error !is PromptBudgetExceededException && error !is ImageRequestException) throw error
            mPendingCandidate = null
            mCanSummarize = false
            return original?.getOrThrow() ?: build(null)
        }
        // 试算使用最新的会话快照，期间暂停自动摘要时应丢弃尚未提交的候选。
        if (!eligibleForSummary(rebuilt)) {
            mPendingCandidate = null
            return original?.getOrThrow() ?: build(null)
        }
        if (!isLastSpeaker) return rebuilt

        // 最后一位成员的实际请求通过预算校验后再提交落库，避免保存阻塞后续发言的摘要。
        mPendingCandidate = null
        val committed = commit(candidate)
        mCanSummarize = committed && !mHasFixedBoundary
        return if (committed) rebuilt else original?.getOrThrow() ?: build(null)
    }
}

/**
 * 将候选摘要的可恢复失败交还调用方，让协调器沿用原回复请求。
 * @param onFailure 处理预算、图片或持久化失败。
 * @param attempt 生成或提交候选摘要的操作。
 * @return 操作结果，或失败时的空值。
 */
internal suspend fun <T> attemptPreReplySummary(
    onFailure: suspend (Exception) -> Unit,
    attempt: suspend () -> T,
): T? = try {
    attempt()
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    onFailure(error)
    null
}
