package me.kafuuneko.rpclient.libs.agent.runtime

import android.util.LruCache
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript

/** 用户可见的有界预览，绝不接收工具参数、原始结果、签名或认证信息。 */
data class AgentProgress(
    val runId: String,
    val text: String = "",
    val reasoning: String = "",
    val replacingMessageId: Long? = null,
    val scripts: List<ScopedRegexScript> = emptyList(),
    val macros: Map<String, String> = emptyMap()
)

/**
 * 流式预览与持久化账本隔离。
 * - 以 80ms 水位发布合并后的最新状态。
 * - 状态流天然合并慢读者，不逐 Token 写入 Room。
 */
class AgentProgressStore {
    private val mValues = ConcurrentHashMap<String, AgentProgress>()

    // 活动任务独立保存。已完成预览只保留近期结果，不再持有正则和宏配置。
    private val mRecent = object : LruCache<String, AgentProgress>(2 * 1024 * 1024) {
        /**
         * 按正文和推理长度估算字节数，短预览最多保留三十二份。
         *
         * @param key 单聊或群聊的会话键。
         * @param value 该会话最近的生成进度。
         * @return 包含最小占用限制的预估字节数。
         */
        override fun sizeOf(key: String, value: AgentProgress): Int =
            ((value.text.length + value.reasoning.length) * 2).coerceAtLeast(64 * 1024)
    }
    private val mPublishedAt = ConcurrentHashMap<String, Long>()
    private val mSignals = MutableStateFlow(0L)

    /**
     * 订阅当前会话的低成本刷新信号，正文仍在读取时按运行 ID 过滤。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 仅当前会话进度变化时发布的预览流。
     */
    fun observe(conversation: ConversationRef) =
        mSignals.map { mValues[conversation.key] ?: mRecent[conversation.key] }
            .distinctUntilChanged()

    /**
     * 返回当前运行的可展示预览。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runId 所属运行的唯一标识。
     * @return 对应运行的进度快照，未命中时为空。
     */
    fun get(conversation: ConversationRef, runId: String): AgentProgress? =
        (mValues[conversation.key] ?: mRecent[conversation.key])?.takeIf { it.runId == runId }

    /**
     * 同轮首片清空旧请求预览，不把过程说明误拼为最终正文。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runId 所属运行的唯一标识。
     * @param replacingMessageId 原位重生成时被替换的消息主键。
     * @param scripts 本轮固定的正则脚本。
     * @param macros 本轮冻结的宏变量。
     */
    fun begin(
        conversation: ConversationRef,
        runId: String,
        replacingMessageId: Long?,
        scripts: List<ScopedRegexScript>,
        macros: Map<String, String>
    ) {
        mRecent.remove(conversation.key)
        mValues[conversation.key] = AgentProgress(
            runId,
            replacingMessageId = replacingMessageId,
            scripts = scripts,
            macros = macros
        )
        publish(conversation, true)
    }

    /**
     * 追加已由协议层识别的文本或可展示思考，原生签名没有进入本接口的路径。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runId 所属运行的唯一标识。
     * @param text 本次新增的流式文本片段。
     * @param reasoning 当前片段是否属于思考过程。
     */
    fun append(conversation: ConversationRef, runId: String, text: String, reasoning: Boolean) {
        val progress = mValues.compute(conversation.key) { _, previous ->
            val current = previous?.takeIf { it.runId == runId } ?: AgentProgress(runId)
            if (reasoning) current.copy(reasoning = (current.reasoning + text)) else current.copy(
                text = (current.text + text)
            )
        }
        // 首段立即可见，停顿中的响应可能没有后续 Token 触发节流刷新。
        val first = if (reasoning) progress?.reasoning == text else progress?.text == text
        publish(conversation, force = first)
    }

    /**
     * 在轮次结束时补上非流式响应的预览。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runId 所属运行的唯一标识。
     * @param text 当前回复的文本内容。
     * @param reasoning 当前回复的思考内容。
     */
    fun complete(conversation: ConversationRef, runId: String, text: String, reasoning: String) {
        mValues[conversation.key] =
            (mValues[conversation.key]?.takeIf { it.runId == runId } ?: AgentProgress(runId)).copy(
                text = text,
                reasoning = reasoning
            )
        publish(
            conversation,
            true
        )
    }

    /** 任务退出或挂起时转移最后一帧，活动预览始终不受缓存淘汰影响。 */
    internal fun release(conversation: ConversationRef) {
        val key = conversation.key
        mPublishedAt.remove(key)
        val value = mValues[key] ?: return
        mRecent.put(key, value.copy(scripts = emptyList(), macros = emptyMap()))
        mValues.remove(key, value)
        mSignals.update { it + 1 }
    }

    /**
     * 会话删除后释放预览与节流记录，并通知仍在订阅的页面。
     * @param conversation 已删除的单聊或群聊。
     */
    internal fun clear(conversation: ConversationRef) {
        mPublishedAt.remove(conversation.key)
        val cached = mRecent.remove(conversation.key)
        if (mValues.remove(conversation.key) != null || cached != null) mSignals.update { it + 1 }
    }

    /** 整库替换时清空本机预览，避免相同会话 ID 关联旧库正文。 */
    fun clear() {
        mValues.clear()
        mRecent.evictAll()
        mPublishedAt.clear()
        mSignals.update { it + 1 }
    }

    private fun publish(conversation: ConversationRef, force: Boolean) {
        val now = System.nanoTime()
        if (!force && now - (mPublishedAt[conversation.key] ?: 0) < 80_000_000) return
        mPublishedAt[conversation.key] = now
        mSignals.update { it + 1 }
    }
}

/** 仅明确进入正文阶段后才保留可挽救的流式内容。 */
internal data class AgentPartialReply(
    val token: AgentExecutionToken,
    val plan: AgentTurnPlan,
    val content: String
)
