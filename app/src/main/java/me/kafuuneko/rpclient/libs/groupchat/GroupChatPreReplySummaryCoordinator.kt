package me.kafuuneko.rpclient.libs.groupchat

import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException

/**
 * 协调群聊单次发言批次内的回复前自动摘要生成、逐成员实际历史预算校验与延迟落库。
 *
 * - 候选摘要先暂存在批次状态中，不提前写入数据库；
 * - 每位成员轮到发言时，先用暂存候选和最新历史试算，避免旧摘要超预算时提前中断；
 * - 候选摘要导致 [PromptBudgetExceededException] 时立即丢弃候选并回退至原请求；
 * - 仅在整批最后一位成员的实际请求通过预算校验后再提交落库。
 *
 * @property mHasFixedBoundary 本批次是否因触发用户消息而固定了摘要覆盖边界。
 */
internal class GroupChatPreReplySummaryCoordinator<TCandidate : Any>(
    private val mHasFixedBoundary: Boolean,
) {
    private var mCanSummarize = true
    private var mPendingCandidate: TCandidate? = null

    /**
     * 为当前发言成员解析最终请求，必要时生成候选摘要或在最后一位成员通过实际历史校验后提交。
     *
     * @param eligibleForSummary 根据请求对应的会话快照判断当前成员能否使用自动摘要。
     * @param shouldTrigger 根据原请求判断当前成员是否达到自动摘要开关与上下文占比阈值。
     * @param isLastSpeaker 当前成员是否为本批次最后一位发言者。
     * @param hasCandidates 查询当前是否存在可供回复前摘要的历史候选。
     * @param generate 生成尚未落库的候选摘要；失败或无候选时返回 null。
     * @param build 按实际历史构建请求，null 表示读取已保存摘要，超预算时抛出 [PromptBudgetExceededException]。
     * @param commit 将通过整批校验的候选摘要写入数据库；快照冲突或失败时返回 false。
     * @return 最终用于本次模型调用的请求。
     * @throws PromptBudgetExceededException 必须使用已保存摘要构建请求时，原请求也超出预算。
     */
    suspend fun <TRequest : Any> resolve(
        eligibleForSummary: (TRequest) -> Boolean,
        shouldTrigger: (TRequest) -> Boolean,
        isLastSpeaker: Boolean,
        hasCandidates: suspend () -> Boolean,
        generate: suspend () -> TCandidate?,
        build: suspend (TCandidate?) -> TRequest,
        commit: suspend (TCandidate) -> Boolean,
    ): TRequest {
        // 仅在需要决定是否触发摘要时先构建原请求；有暂存候选时直接用它试算。
        var original: TRequest? = null
        var candidate = mPendingCandidate
        if (candidate == null) {
            val initial = build(null)
            original = initial
            if (!mCanSummarize || !eligibleForSummary(initial) || !shouldTrigger(initial)) {
                return initial
            }
            if (!hasCandidates()) {
                mCanSummarize = !mHasFixedBoundary
                return initial
            }
            candidate = generate()
            if (candidate == null) {
                mCanSummarize = false
                return initial
            }
            mPendingCandidate = candidate
        }

        // 使用当前成员包含前序回复在内的真实历史试算候选摘要预算，超限时丢弃候选。
        val rebuilt = try {
            build(candidate)
        } catch (_: PromptBudgetExceededException) {
            mPendingCandidate = null
            mCanSummarize = false
            return original ?: build(null)
        }
        // 试算使用最新的会话快照，期间暂停自动摘要时应丢弃尚未提交的候选。
        if (!eligibleForSummary(rebuilt)) {
            mPendingCandidate = null
            return original ?: build(null)
        }
        if (!isLastSpeaker) return rebuilt

        // 最后一位成员的实际请求通过预算校验后再提交落库，避免保存阻塞后续发言的摘要。
        mPendingCandidate = null
        val committed = commit(candidate)
        mCanSummarize = committed && !mHasFixedBoundary
        return if (committed) rebuilt else original ?: build(null)
    }
}
