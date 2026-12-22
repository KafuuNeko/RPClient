package me.kafuuneko.rpclient.libs.vector

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.llm.embedding.VectorException
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookGenerationType
import me.kafuuneko.rpclient.libs.prompt.worldbook.allowsGenerationType
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry

/** 传入构建器的只读结果，不持有原文、端点或向量。 */
data class VectorRecall(
    val scores: Map<Long, Double> = emptyMap(),
    val pending: Boolean = false,
    val failure: VectorFailure? = null,
    val queried: Boolean = false,
)

/** 真实回复专用。原请求与候选摘要试算共用一次调用，绝不跨发言者复用。 */
internal class VectorRecallTurn {
    private var mKey: Pair<String, String>? = null
    private var mResult: Result<FloatArray>? = null

    /**
     * 试算历史变化时不重发，也不能把旧快照命中结果带到新边界。
     *
     * @param space 当前模型的向量空间。
     * @param text 本轮查询正文。
     * @param request 尚无相同查询时的向量获取操作。
     * @return 与本次空间和正文匹配的查询向量。
     */
    suspend fun once(space: String, text: String, request: suspend () -> FloatArray): FloatArray {
        val key = space to vectorHash(text)
        if (mKey == null) {
            mKey = key
            mResult = runCatching { request() }
        }
        if (key != mKey) throw VectorException(VectorFailure.Changed)
        return checkNotNull(mResult).getOrThrow()
    }
}

/**
 * 单聊与群聊共享的语义召回服务。
 * - 只在真实回复且存在已授权的本地候选时提交近期文本。
 * - 网络或本机缓存异常仅影响本次语义路径，用户取消仍终止生成。
 */
class VectorRecallService internal constructor(private val mRepository: VectorRepository) {
    /** 调用方只传入本次实际可见的消息正文，未指定回复用途时连配置也不读取。 */
    internal suspend fun recall(
        turn: VectorRecallTurn?,
        entries: List<LorebookEntry>,
        type: WorldBookGenerationType,
        books: Map<Long, Lorebook> = emptyMap(),
        includeThinkInContext: Boolean = false,
        messages: () -> List<String>,
    ): VectorRecall {
        if (turn == null || type == WorldBookGenerationType.Impersonate ||
            entries.none { it.vectorized }
        ) return VectorRecall()
        return withContext(Dispatchers.IO) {
            try {
                // 摘要与角色卡等静态扫描源不进入查询文本。
                val snapshot = mRepository.settings()
                if (snapshot.needsRetest) return@withContext VectorRecall(failure = VectorFailure.Dimension)
                val prefs = snapshot.preferences
                if (!prefs.enabled || !snapshot.ready) return@withContext VectorRecall()
                val bookByEntry = mutableMapOf<Long, Lorebook>()
                val candidates = entries.asSequence()
                    .filter { books[it.lorebookId]?.vectorEnabled != false }
                    .filter { it.vectorized && !it.constant && !it.disabled && !it.delayUntilRecursion }
                    .filter { it.content.isNotBlank() && it.allowsGenerationType(type) }
                    .onEach { entry -> books[entry.lorebookId]?.let { bookByEntry[entry.id] = it } }
                    .groupBy({ vectorHash(it.content.trim()) }, { it.id })
                if (candidates.isEmpty()) return@withContext VectorRecall()
                val text = vectorQuery(messages(), prefs.recent, includeThinkInContext)
                if (text.isEmpty()) return@withContext VectorRecall()
                val keys = mRepository.available(snapshot, candidates.keys)
                if (keys.isEmpty()) return@withContext VectorRecall(pending = true)

                // 试算复用查询向量，但每次均以最新条目快照重新排名。
                val query = turn.once(snapshot.spaceId, text) {
                    mRepository.embed(snapshot, listOf(text), query = true).single()
                }
                val ranking = VectorRanking(query, prefs.threshold, prefs.limit, bookByEntry)
                mRepository.scan(snapshot, keys) { row ->
                    ranking.accept(
                        row,
                        candidates.getValue(row.contentHash)
                    )
                }
                mRepository.checkCurrent(snapshot, query = true)
                VectorRecall(
                    ranking.result(),
                    pending = keys.size < candidates.size,
                    queried = true
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                VectorRecall(
                    failure = (error as? VectorException)?.failure ?: VectorFailure.Storage
                )
            }
        }
    }
}
