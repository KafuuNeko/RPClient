package me.kafuuneko.rpclient.libs.vector

import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 查询边界、跨书稳定排序和索引批次的纯算法回归测试。 */
class VectorMathTest {
    /** 先移除完整旧消息，再按 Unicode 边界截取最新一条。 */
    @Test
    fun truncationKeepsNewestWholeCodePoints() {
        assertEquals("二\n一", vectorQuery(listOf("旧", " 一 ", " ", "二"), 2))
        assertEquals("短", vectorQuery(listOf("长".repeat(2000), "短"), 2))
        val long = vectorQuery(listOf("海🌊".repeat(1000)), 1)
        assertFalse(long.contains('�'))
        assertEquals(4095, long.toByteArray().size)
        assertEquals("🌊", long.takeLast(2))
    }

    /** 严格跟随上下文包含 think 块设定过滤或保留推理内容。 */
    @Test
    fun queryRespectsIncludeThinkInContextPreference() {
        val messages = listOf(
            "更早消息",
            "<think>only reasoning</think>",
            "<think>\ninternal plan\n</think>\n\n角色正文",
            "最新提问",
        )
        assertEquals(
            "最新提问\n角色正文\n更早消息",
            vectorQuery(messages, count = 3, includeThinkInContext = false),
        )
        assertEquals(
            "最新提问\n<think>\ninternal plan\n</think>\n\n角色正文",
            vectorQuery(messages, count = 2, includeThinkInContext = true),
        )
    }

    /** 以字节计数，不能把中文字符数当作 UTF-8 长度。 */
    @Test
    fun batchStopsAtEitherLimit() {
        val items = (1..5).associate { it.toString() to "🌊".repeat(4096) }
        assertEquals(listOf(4, 1), vectorBatches(items).map { it.size })
        assertEquals(
            listOf(16, 1),
            vectorBatches((1..17).associate { it.toString() to "a" }).map { it.size })
    }

    /** 高分同书限额之后再做全局排名，低于全局阈值的单本候选仍按自己的阈值判断。 */
    @Test
    fun bookLimitsApplyBeforeGlobalTopK() {
        val first = Lorebook(id = 1, name = "A", vectorEnabled = true, vectorLimit = 1)
        val second = Lorebook(id = 2, name = "B", vectorEnabled = true, vectorThreshold = .5)
        val disabled = first.copy(id = 3, vectorEnabled = false)
        val books = mapOf(1L to first, 2L to first, 3L to second, 4L to disabled, 5L to second)
        val ranking = VectorRanking(floatArrayOf(1f, 0f), .8, 2, books)
        fun row(vararg vector: Float) = CachedEmbedding("s", "h", 2, vector.vectorBlob(), 0)
        ranking.accept(row(.5f, .8660254f), listOf(3L, 5L, 6L))
        ranking.accept(row(1f, 0f), listOf(4L, 2L, 1L))
        assertEquals(listOf(1L, 3L), ranking.result().keys.toList())
    }

    /** 同文跨书按条目竞争，阈值等号保留，损坏的数据和低分不得挤占名额。 */
    @Test
    fun topKIsGlobalAndStable() {
        val ranking = VectorRanking(floatArrayOf(1f, 0f), .5, 3)
        fun row(vararg vector: Float) = CachedEmbedding("s", "h", 2, vector.vectorBlob(), 0)
        ranking.accept(row(.5f, .8660254f), listOf(5L, 1L, 4L, 2L))
        ranking.accept(row(1f, 0f), listOf(99L))
        ranking.accept(row(-1f, 0f), listOf(3L))
        ranking.accept(row(1f), listOf(8L))
        ranking.accept(row(Float.NaN, 0f), listOf(9L))
        ranking.accept(row(1f, 0f).copy(dimension = 3), listOf(10L))
        assertEquals(listOf(99L, 1L, 2L), ranking.result().keys.toList())
        assertEquals(.5, ranking.result().getValue(1L), 0.0)
    }
}
