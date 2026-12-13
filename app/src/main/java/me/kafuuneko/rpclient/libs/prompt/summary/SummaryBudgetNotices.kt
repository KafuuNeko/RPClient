package me.kafuuneko.rpclient.libs.prompt.summary

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** 回复前摘要失败后仍可继续生成的预算提示。 */
internal enum class SummaryBudgetNotice { BudgetTooHigh, Truncated }

/**
 * 在摘要生成器的生命周期内传递跨页面的预算提示。
 * - 单聊、群聊各自持有实例，避免两类会话的相同 ID 互相干扰。
 * - 仅保留近期会话的错误类别，不持有异常、请求或页面回调。
 */
internal class SummaryBudgetNotices {
    private val mPending = MutableStateFlow<Map<Long, SummaryBudgetNotice>>(emptyMap())

    /**
     * 重新打开会话时也能看到后台生成期间出现的预算问题。
     * @param sessionId 当前页面绑定的会话。
     * @return 当前会话尚未关闭的提示，空值表示隐藏。
     */
    fun observe(sessionId: Long) = mPending.map { it[sessionId] }.distinctUntilChanged()

    /**
     * 仅接收能够通过调整输出预算解决的失败。
     * @param sessionId 发生失败的会话。
     * @param error 摘要尝试抛出的异常。
     */
    fun report(sessionId: Long, error: Exception) {
        val notice = when (error) {
            is SummaryOutputBudgetTooHighException -> SummaryBudgetNotice.BudgetTooHigh
            is SummaryOutputTruncatedException -> SummaryBudgetNotice.Truncated
            else -> return
        }
        mPending.update { pending ->
            val next = pending - sessionId + (sessionId to notice)
            if (next.size > 64) next - next.keys.first() else next
        }
    }

    /**
     * 成功提交摘要或用户处理提示后停止展示。
     * @param sessionId 已处理的会话。
     */
    fun clear(sessionId: Long) {
        mPending.update { it - sessionId }
    }
}
