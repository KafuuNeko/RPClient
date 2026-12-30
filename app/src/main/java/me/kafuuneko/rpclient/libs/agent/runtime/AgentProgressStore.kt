package me.kafuuneko.rpclient.libs.agent.runtime

import androidx.collection.LruCache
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
    val macros: Map<String, String> = emptyMap(),
)

/**
 * 流式预览与持久化账本隔离。
 * - 以 80ms 水位发布合并后的最新状态，避免逐 Token 写入 Room。
 * - 同一次运行跨模型请求轮次时只清空正文预览，按轮次累计保留思考内容。
 * - 已结束运行的预览按会话与运行 ID 共同索引，防止后续运行立刻覆盖上一条任务卡的思考记录。
 */
class AgentProgressStore {
    private val mValues = ConcurrentHashMap<String, ActiveProgressState>()
    private val mLatestRecentRunIds = ConcurrentHashMap<String, String>()

    /** 持有近期运行索引的会话数，用于核对索引是否随预览一起释放。 */
    internal val recentConversationCount: Int get() = mLatestRecentRunIds.size

    // 活动任务独立保存。已完成预览只保留近期结果，不再持有正则和宏配置。
    private val mRecent = object : LruCache<RecentProgressKey, AgentProgress>(RECENT_CACHE_BYTES) {
        /**
         * 按正文和推理长度估算字节数，短预览最多保留三十二份。
         *
         * @param key 会话键与运行标识组成的缓存键。
         * @param value 该次运行最近的生成进度。
         * @return 包含最小占用限制的预估字节数。
         */
        override fun sizeOf(key: RecentProgressKey, value: AgentProgress): Int =
            ((value.text.length + value.reasoning.length) * 2).coerceAtLeast(MIN_ENTRY_BYTES)

        /**
         * 淘汰或恢复运行时只清理仍指向该运行的索引，同一键更新时保留索引。
         * @param evicted 是否因容量限制移除。
         * @param key 被移除的会话和运行。
         * @param oldValue 原预览。
         * @param newValue 同一运行的替代预览，彻底移除时为空。
         */
        override fun entryRemoved(
            evicted: Boolean,
            key: RecentProgressKey,
            oldValue: AgentProgress,
            newValue: AgentProgress?,
        ) {
            if (newValue == null) mLatestRecentRunIds.remove(key.conversationKey, key.runId)
        }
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
        mSignals.map { latestProgress(conversation.key) }
            .distinctUntilChanged()

    /**
     * 返回当前运行的可展示预览。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runId 所属运行的唯一标识。
     * @return 对应运行的进度快照，未命中时为空。
     */
    fun get(conversation: ConversationRef, runId: String): AgentProgress? =
        mValues[conversation.key]?.takeIf { it.runId == runId }?.toProgress()
            ?: mRecent[RecentProgressKey(conversationKey = conversation.key, runId = runId)]

    /**
     * 开启新运行或同运行的下一轮模型请求预览。
     * - 每轮清空旧请求正文预览，避免中间过程说明误拼进最终正文。
     * - 同一次运行跨轮或等待恢复后保留并累计已有思考内容，不清空其他历史运行的近期缓存。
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
        macros: Map<String, String>,
    ) {
        val conversationKey = conversation.key
        val cacheKey = RecentProgressKey(conversationKey = conversationKey, runId = runId)
        // 先在活动映射中原子承接已有思考，再移除对应的近期缓存，避免并发读取出现空窗。
        mValues.compute(conversationKey) { _, previous ->
            val existing = previous?.takeIf { it.runId == runId }
            val sealedReasoning = if (existing != null) {
                joinReasoningSegments(
                    previous = existing.sealedReasoning,
                    current = existing.currentReasoning,
                )
            } else {
                mRecent[cacheKey]?.reasoning.orEmpty()
            }
            ActiveProgressState(
                runId = runId,
                text = "",
                sealedReasoning = sealedReasoning,
                currentReasoning = "",
                replacingMessageId = replacingMessageId,
                scripts = scripts,
                macros = macros,
            )
        }
        mRecent.remove(cacheKey)
        publish(conversation = conversation, force = true)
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
        val state = mValues.compute(conversation.key) { _, previous ->
            val current = previous?.takeIf { it.runId == runId } ?: ActiveProgressState(runId)
            if (reasoning) {
                current.copy(currentReasoning = current.currentReasoning + text)
            } else {
                current.copy(text = current.text + text)
            }
        }
        // 本轮首段有效内容立即可见，停顿中的响应可能没有后续 Token 触发节流刷新。
        val first = if (reasoning) {
            val trimmedIncoming = text.trimStart('\n', '\r')
            text.isNotBlank() && state?.currentReasoning?.trimStart('\n', '\r') == trimmedIncoming
        } else {
            state?.text == text
        }
        publish(conversation = conversation, force = first)
    }

    /**
     * 在轮次结束时补上非流式响应的预览，并在终帧省略推理摘要时保留本轮已流式接收的思考内容。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param runId 所属运行的唯一标识。
     * @param text 当前回复的文本内容。
     * @param reasoning 当前回复的思考内容。
     */
    fun complete(conversation: ConversationRef, runId: String, text: String, reasoning: String) {
        mValues.compute(conversation.key) { _, previous ->
            val current = previous?.takeIf { it.runId == runId } ?: ActiveProgressState(runId)
            // 部分协议或网关的终帧可能省略思考摘要，此时保留本轮已流式接收的思考文本。
            val resolvedReasoning = if (reasoning.isNotBlank()) {
                reasoning
            } else {
                current.currentReasoning.takeIf { it.isNotBlank() }.orEmpty()
            }
            current.copy(
                text = text,
                currentReasoning = resolvedReasoning,
            )
        }
        publish(conversation = conversation, force = true)
    }

    /** 任务退出或挂起时转移最后一帧，活动预览始终不受缓存淘汰影响。 */
    internal fun release(conversation: ConversationRef) {
        val key = conversation.key
        mPublishedAt.remove(key)
        val value = mValues[key] ?: return
        val snapshot = value.toProgress().copy(scripts = emptyList(), macros = emptyMap())
        // 超大条目可能在 put 返回前就被淘汰。先登记索引，转移期间仍由活动条目提供预览。
        mLatestRecentRunIds[key] = value.runId
        mRecent.put(RecentProgressKey(conversationKey = key, runId = value.runId), snapshot)
        mValues.remove(key, value)
        mSignals.update { it + 1 }
    }

    /**
     * 会话删除后释放预览与节流记录，并通知仍在订阅的页面。
     *
     * @param conversation 已删除的单聊或群聊。
     */
    internal fun clear(conversation: ConversationRef) {
        val key = conversation.key
        mPublishedAt.remove(key)
        mLatestRecentRunIds.remove(key)
        var removed = mValues.remove(key) != null
        // 按会话键清理该会话在近期缓存中的全部运行记录，不影响其他会话。
        mRecent.snapshot().keys.forEach { cacheKey ->
            if (cacheKey.conversationKey == key && mRecent.remove(cacheKey) != null) {
                removed = true
            }
        }
        if (removed) mSignals.update { it + 1 }
    }

    /** 整库替换时清空本机预览，避免相同会话 ID 关联旧库正文。 */
    fun clear() {
        mValues.clear()
        mLatestRecentRunIds.clear()
        mRecent.evictAll()
        mPublishedAt.clear()
        mSignals.update { it + 1 }
    }

    private fun latestProgress(conversationKey: String): AgentProgress? {
        mValues[conversationKey]?.let { return it.toProgress() }
        val latestRunId = mLatestRecentRunIds[conversationKey] ?: return null
        return mRecent[RecentProgressKey(conversationKey = conversationKey, runId = latestRunId)]
    }

    private fun publish(conversation: ConversationRef, force: Boolean) {
        val now = System.nanoTime()
        if (!force && now - (mPublishedAt[conversation.key] ?: 0) < PUBLISH_INTERVAL_NANOS) return
        mPublishedAt[conversation.key] = now
        mSignals.update { it + 1 }
    }

    private data class RecentProgressKey(
        val conversationKey: String,
        val runId: String,
    )

    private data class ActiveProgressState(
        val runId: String,
        val text: String = "",
        val sealedReasoning: String = "",
        val currentReasoning: String = "",
        val replacingMessageId: Long? = null,
        val scripts: List<ScopedRegexScript> = emptyList(),
        val macros: Map<String, String> = emptyMap(),
    ) {
        fun toProgress(): AgentProgress = AgentProgress(
            runId = runId,
            text = text,
            reasoning = joinReasoningSegments(
                previous = sealedReasoning,
                current = currentReasoning,
            ),
            replacingMessageId = replacingMessageId,
            scripts = scripts,
            macros = macros,
        )
    }

    private companion object {
        const val RECENT_CACHE_BYTES = 2 * 1024 * 1024
        const val MIN_ENTRY_BYTES = 64 * 1024
        const val PUBLISH_INTERVAL_NANOS = 80_000_000L
    }
}

/** 将同一运行多轮产生的思考文本以空行分隔拼接，忽略纯空白分段。 */
internal fun joinReasoningSegments(previous: String, current: String): String {
    val prior = previous.trim()
    if (prior.isEmpty()) return current
    if (current.isBlank()) return previous
    val next = current.trimStart('\n', '\r')
    return "$prior\n\n$next"
}

/** 仅明确进入正文阶段后才保留可挽救的流式内容。 */
internal data class AgentPartialReply(
    val token: AgentExecutionToken,
    val plan: AgentTurnPlan,
    val content: String,
)
