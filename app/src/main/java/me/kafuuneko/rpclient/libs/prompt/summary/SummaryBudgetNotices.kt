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
 * - 每个实例只保留最近 64 个会话的错误类别和关闭状态，不持有异常、请求或页面回调。
 * - 用户关闭提示后，Agent 同类失败保持静默，摘要成功或失败原因变化后可再次提示。
 */
internal class SummaryBudgetNotices {
    private data class Entry(val notice: SummaryBudgetNotice, val dismissed: Boolean = false)

    private val mPending = MutableStateFlow<Map<Long, Entry>>(emptyMap())

    /**
     * 重新打开会话时也能看到后台生成期间出现的预算问题。
     * @param sessionId 当前页面绑定的会话。
     * @return 当前会话尚未关闭的提示，空值表示隐藏。
     */
    fun observe(sessionId: Long) = mPending.map { pending ->
        pending[sessionId]?.takeUnless { it.dismissed }?.notice
    }.distinctUntilChanged()

    /**
     * 仅接收能够通过调整输出预算解决的失败。
     * @param sessionId 发生失败的会话。
     * @param error 摘要尝试抛出的异常。
     * @param redisplayDismissed 普通聊天再次失败时允许重显已关闭的同类提示。
     */
    fun report(sessionId: Long, error: Exception, redisplayDismissed: Boolean) {
        val notice = when (error) {
            is SummaryOutputBudgetTooHighException -> SummaryBudgetNotice.BudgetTooHigh
            is SummaryOutputTruncatedException -> SummaryBudgetNotice.Truncated
            else -> return
        }
        mPending.update { pending ->
            // 同类后台失败不覆盖关闭状态，原因变化时按新问题展示。
            if (!redisplayDismissed && pending[sessionId]?.notice == notice) return@update pending
            val next = pending - sessionId + (sessionId to Entry(notice))
            if (next.size > 64) next - next.keys.first() else next
        }
    }

    /**
     * 隐藏横幅并保留原因，离开会话或打开设置后也不重复打扰。
     * @param sessionId 用户关闭提示的会话。
     */
    fun dismiss(sessionId: Long) {
        mPending.update { pending ->
            val entry = pending[sessionId] ?: return@update pending
            pending + (sessionId to entry.copy(dismissed = true))
        }
    }

    /**
     * 摘要成功后清除问题和关闭状态，允许后续新问题重新提示。
     * @param sessionId 已处理的会话。
     */
    fun clear(sessionId: Long) {
        mPending.update { it - sessionId }
    }
}
