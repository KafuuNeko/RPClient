package me.kafuuneko.rpclient.libs.agent

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.joinReasoningSegments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 验证 Agent 流式预览的跨轮思考保留、终帧兜底及按运行 ID 隔离的近期缓存。 */
class AgentProgressStoreTest {
    private val mSingle = ConversationRef.Single(chatId = 1L)
    private val mOtherSingle = ConversationRef.Single(chatId = 2L)

    @Test
    fun sameRunNextRequestClearsBodyTextButPreservesAndAppendsReasoning() {
        val store = AgentProgressStore()
        // 首轮请求流式输出思考与过程文本，随后结束准备调用工具。
        store.begin(
            conversation = mSingle,
            runId = "run-1",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        store.append(
            conversation = mSingle,
            runId = "run-1",
            text = "First thought.",
            reasoning = true
        )
        store.append(
            conversation = mSingle,
            runId = "run-1",
            text = "Interim text",
            reasoning = false
        )
        store.complete(
            conversation = mSingle,
            runId = "run-1",
            text = "Interim text",
            reasoning = "First thought.",
        )

        // 同次运行进入第二轮模型请求：正文预览必须清空，首轮思考不能被清空。
        store.begin(
            conversation = mSingle,
            runId = "run-1",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        val afterSecondBegin = requireNotNull(store.get(conversation = mSingle, runId = "run-1"))
        assertEquals("", afterSecondBegin.text)
        assertEquals("First thought.", afterSecondBegin.reasoning)

        // 第二轮补充新思考后应与首轮分段拼接，终帧无新思考时仍保留全部历史思考。
        store.append(
            conversation = mSingle,
            runId = "run-1",
            text = "\nSecond thought.",
            reasoning = true
        )
        store.append(
            conversation = mSingle,
            runId = "run-1",
            text = "Final reply.",
            reasoning = false
        )
        val midSecond = requireNotNull(store.get(conversation = mSingle, runId = "run-1"))
        assertEquals("First thought.\n\nSecond thought.", midSecond.reasoning)
        assertEquals("Final reply.", midSecond.text)

        store.complete(
            conversation = mSingle,
            runId = "run-1",
            text = "Final reply.",
            reasoning = "Second thought.",
        )
        val afterSecondComplete = requireNotNull(store.get(conversation = mSingle, runId = "run-1"))
        assertEquals("First thought.\n\nSecond thought.", afterSecondComplete.reasoning)
        assertEquals("Final reply.", afterSecondComplete.text)
    }

    @Test
    fun completeWithBlankReasoningPreservesStreamedReasoning() {
        val store = AgentProgressStore()
        store.begin(
            conversation = mSingle,
            runId = "run-stream",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        store.append(
            conversation = mSingle,
            runId = "run-stream",
            text = "Streamed ",
            reasoning = true
        )
        store.append(
            conversation = mSingle,
            runId = "run-stream",
            text = "reasoning.",
            reasoning = true
        )
        // 模拟终帧省略思考摘要的场景，已接收的流式思考不得被空串冲掉。
        store.complete(
            conversation = mSingle,
            runId = "run-stream",
            text = "Done.",
            reasoning = "",
        )
        assertEquals(
            "Streamed reasoning.",
            store.get(conversation = mSingle, runId = "run-stream")?.reasoning,
        )
    }

    @Test
    fun resumingReleasedRunRestoresPreviousReasoning() {
        val store = AgentProgressStore()
        store.begin(
            conversation = mSingle,
            runId = "run-wait",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        store.append(
            conversation = mSingle,
            runId = "run-wait",
            text = "Before ask_user.",
            reasoning = true
        )
        store.complete(
            conversation = mSingle,
            runId = "run-wait",
            text = "",
            reasoning = "Before ask_user.",
        )
        store.release(conversation = mSingle)

        // 等待恢复使用相同 runId 再次 begin，应继承挂起前的思考并在后续轮次追加。
        store.begin(
            conversation = mSingle,
            runId = "run-wait",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        assertEquals(
            "Before ask_user.",
            store.get(conversation = mSingle, runId = "run-wait")?.reasoning
        )
        store.append(
            conversation = mSingle,
            runId = "run-wait",
            text = "After answer.",
            reasoning = true
        )
        assertEquals(
            "Before ask_user.\n\nAfter answer.",
            store.get(conversation = mSingle, runId = "run-wait")?.reasoning,
        )
    }

    @Test
    fun newerRunInSameConversationDoesNotEvictPreviousRunRecentReasoning() {
        val store = AgentProgressStore()
        // 模拟群聊或连续发言：先完成 run-1 并释放到近期缓存，再立即开始 run-2。
        store.begin(
            conversation = mSingle,
            runId = "run-1",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        store.complete(
            conversation = mSingle,
            runId = "run-1",
            text = "Reply 1",
            reasoning = "Thought 1"
        )
        store.release(conversation = mSingle)

        store.begin(
            conversation = mSingle,
            runId = "run-2",
            replacingMessageId = null,
            scripts = emptyList(),
            macros = emptyMap(),
        )
        store.complete(
            conversation = mSingle,
            runId = "run-2",
            text = "Reply 2",
            reasoning = "Thought 2"
        )
        store.release(conversation = mSingle)

        assertEquals("Thought 1", store.get(conversation = mSingle, runId = "run-1")?.reasoning)
        assertEquals("Thought 2", store.get(conversation = mSingle, runId = "run-2")?.reasoning)

        // 仅清理目标会话的缓存，不影响其他会话的近期预览。
        store.complete(
            conversation = mOtherSingle,
            runId = "run-other",
            text = "Other",
            reasoning = "Other thought"
        )
        store.release(conversation = mOtherSingle)
        store.clear(conversation = mSingle)

        assertNull(store.get(conversation = mSingle, runId = "run-1"))
        assertNull(store.get(conversation = mSingle, runId = "run-2"))
        assertEquals(
            "Other thought",
            store.get(conversation = mOtherSingle, runId = "run-other")?.reasoning
        )
    }

    @Test
    fun recentEvictionPreservesActiveRunsAcrossConversations() {
        val store = AgentProgressStore()
        // 活动运行不占用近期缓存，其他会话的连续完成不应挤掉它。
        store.complete(
            conversation = mSingle,
            runId = "live",
            text = "writing",
            reasoning = "live thought"
        )
        for (id in 1L..1000L) {
            val group = ConversationRef.Group(groupId = id)
            store.complete(
                conversation = group,
                runId = "done",
                text = "reply",
                reasoning = "thought $id"
            )
            store.release(conversation = group)
        }
        // 淘汰预览必须同时释放会话索引，避免短预览的数量限制只作用于正文。
        assertEquals(32, store.recentConversationCount)
        assertNull(store.get(conversation = ConversationRef.Group(groupId = 968L), runId = "done"))
        assertEquals(
            "thought 969",
            store.get(
                conversation = ConversationRef.Group(groupId = 969L),
                runId = "done"
            )?.reasoning
        )
        assertEquals("live thought", store.get(conversation = mSingle, runId = "live")?.reasoning)
    }

    /** 淘汰同会话的旧运行不能清除新运行的订阅入口。 */
    @Test
    fun evictingOlderRunKeepsLatestConversationPreview(): Unit = runBlocking {
        val store = AgentProgressStore()
        store.complete(conversation = mSingle, runId = "old", text = "", reasoning = "old")
        store.release(mSingle)
        // 填满缓存后再结束同一会话的新运行，让本次写入恰好淘汰旧运行。
        for (id in 1L..31L) {
            val group = ConversationRef.Group(groupId = id)
            store.complete(conversation = group, runId = "done", text = "", reasoning = "done")
            store.release(group)
        }
        store.complete(conversation = mSingle, runId = "new", text = "", reasoning = "new")
        store.release(mSingle)
        // 按运行查询和按会话订阅使用不同的入口，二者都应看到正确的结果。
        assertNull(store.get(conversation = mSingle, runId = "old"))
        assertEquals("new", store.observe(mSingle).first()?.runId)
        assertEquals(32, store.recentConversationCount)
    }

    /** 超出全部预算的单条预览在写入时立即淘汰，不能留下索引。 */
    @Test
    fun oversizedPreviewReleasesConversationIndex() {
        val store = AgentProgressStore()
        store.complete(
            conversation = mSingle,
            runId = "oversized",
            text = "x".repeat(1024 * 1024),
            reasoning = "extra",
        )
        store.release(mSingle)
        assertNull(store.get(conversation = mSingle, runId = "oversized"))
        assertEquals(0, store.recentConversationCount)
    }

    @Test
    fun joinReasoningSegmentsHandlesBlankAndNewlineBoundaries() {
        assertEquals("Round 1", joinReasoningSegments(previous = "", current = "Round 1"))
        assertEquals("Round 1", joinReasoningSegments(previous = "Round 1", current = "   \n"))
        assertEquals("Round 2", joinReasoningSegments(previous = "  ", current = "Round 2"))
        assertEquals(
            "Round 1\n\nRound 2",
            joinReasoningSegments(previous = "Round 1\n", current = "\nRound 2")
        )
    }
}
