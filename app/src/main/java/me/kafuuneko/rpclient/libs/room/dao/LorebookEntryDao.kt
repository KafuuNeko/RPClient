package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.model.LorebookEntryCount

/** 世界书条目的基础访问接口，不负责触发扫描、预算裁剪或导入兼容转换。 */
@Dao
interface LorebookEntryDao : MutableDao<LorebookEntry> {
    /**
     * 只投影可索引正文，避免列表读取大段归档 JSON。
     *
     * @return 随条目变化更新的索引素材。
     */
    @Query("SELECT id, lorebookId, content FROM lorebook_entries WHERE vectorized=1 AND constant=0 AND disabled=0")
    fun observeVectorEntries(): Flow<List<VectorEntry>>

    /**
     * 按本书固定构建快照。
     *
     * @param book 目标世界书标识。
     * @return 当前版本的索引素材。
     */
    @Query("SELECT id, lorebookId, content FROM lorebook_entries WHERE lorebookId=:book AND vectorized=1 AND constant=0 AND disabled=0 ORDER BY id")
    suspend fun vectorEntries(book: Long): List<VectorEntry>

    /**
     * 批次发布前按条目主键复核正文与启用状态。
     *
     * @param ids 待复核的条目标识集合。
     * @return 仍存在的条目及其最新正文。
     */
    @Query("SELECT id, lorebookId, content FROM lorebook_entries WHERE id IN (:ids) AND vectorized=1 AND constant=0 AND disabled=0")
    suspend fun vectorEntries(ids: List<Long>): List<VectorEntry>

    /**
     * 根据世界书 id 查询该世界书下的所有条目。
     *
     * @param lorebookId 世界书 id。
     * @return 按插入顺序和 id 排列的世界书条目列表。
     */
    @Query("SELECT * FROM lorebook_entries WHERE lorebookId = :lorebookId ORDER BY `order` ASC, id ASC")
    suspend fun getEntriesByLorebookId(lorebookId: Long): List<LorebookEntry>

    /**
     * 在导出事务内按与全量查询一致的顺序分页读取。
     * @param lorebookId 世界书 ID。
     * @param offset 已写出的条目数。
     * @param limit 本次最多读取的条目数。
     * @return 当前页的条目。
     */
    @Query("SELECT * FROM lorebook_entries WHERE lorebookId = :lorebookId ORDER BY `order` ASC, id ASC LIMIT :limit OFFSET :offset")
    suspend fun getExportPage(lorebookId: Long, offset: Int, limit: Int): List<LorebookEntry>

    /** 一次查询所有世界书条目，供世界书列表和选择器批量组装数据。 */
    @Query(
        "SELECT * FROM lorebook_entries " +
            "ORDER BY lorebookId ASC, `order` ASC, id ASC"
    )
    suspend fun getAllEntries(): List<LorebookEntry>

    /**
     * 供会话、故事选择器和归档匹配读取条目，跳过两列可能超出游标窗口的归档数据。
     * @return 按书和条目排序的只读投影，不可用于回写条目或导出完整世界书。
     */
    @Query("$RUNTIME_ENTRY_SELECT ORDER BY lorebookId ASC, `order` ASC, id ASC")
    suspend fun getRuntimeEntries(): List<LorebookEntry>

    /**
     * 按关联 ID 读取与 [getRuntimeEntries] 相同的运行字段。
     * @param ids 本批要读取的世界书条目 ID。
     * @return 按条目顺序和主键排序的只读投影。
     */
    @Query("$RUNTIME_ENTRY_SELECT WHERE id IN (:ids) ORDER BY `order` ASC, id ASC")
    suspend fun getRuntimeEntriesByIds(ids: List<Long>): List<LorebookEntry>

    /** 一次聚合所有世界书的条目数量，避免列表页对每本世界书发起独立查询。 */
    @Query(
        "SELECT lorebookId, COUNT(*) AS count FROM lorebook_entries " +
            "GROUP BY lorebookId"
    )
    suspend fun getEntryCounts(): List<LorebookEntryCount>

    /** 根据多个条目 ID 批量读取世界书条目，保持关联查询为固定次数。 */
    @Query(
        "SELECT * FROM lorebook_entries WHERE id IN (:ids) " +
            "ORDER BY `order` ASC, id ASC"
    )
    suspend fun getEntriesByIds(ids: List<Long>): List<LorebookEntry>

    /**
     * 根据条目 id 查询世界书条目。
     *
     * @param id 世界书条目 id。
     * @return 匹配的世界书条目；如果不存在则返回 null。
     */
    @Query("SELECT * FROM lorebook_entries WHERE id = :id")
    suspend fun getEntryById(id: Long): LorebookEntry?

    /**
     * 修改世界书条目的正文内容。
     *
     * @param id 世界书条目 id。
     * @param content 新的条目正文内容。
     */
    @Query("UPDATE lorebook_entries SET content = :content WHERE id = :id")
    suspend fun updateEntryContent(id: Long, content: String)

    /**
     * 只修改条目的全局禁用状态，避免读出整行后回写时覆盖并发更新的其他字段。
     *
     * @return 实际更新的行数。
     */
    @Query("UPDATE lorebook_entries SET disabled = :disabled WHERE id = :id")
    suspend fun updateEntryDisabled(id: Long, disabled: Boolean): Int

    /**
     * 根据条目 id 删除世界书条目。
     *
     * @param id 世界书条目 id。
     */
    @Query("DELETE FROM lorebook_entries WHERE id = :id")
    suspend fun deleteEntryById(id: Long)

    /** 限定世界书归属后批量删除条目，避免跨书误删。 */
    @Query("DELETE FROM lorebook_entries WHERE lorebookId = :lorebookId AND id IN (:ids)")
    suspend fun deleteEntriesByIds(lorebookId: Long, ids: List<Long>)

    /**
     * 清空指定世界书下的所有条目。
     *
     * 注意：该方法只删除条目，不删除世界书本体。
     *
     * @param lorebookId 世界书 id。
     */
    @Query("DELETE FROM lorebook_entries WHERE lorebookId = :lorebookId")
    suspend fun deleteEntriesByLorebookId(lorebookId: Long)
}

/**
 * 分批读取故事关联条目的运行字段，避免大量关联超出 SQLite 的绑定参数上限。
 * @param ids 选中的世界书条目 ID，允许重复。
 * @return 跨批次去重并按条目顺序和主键排序的只读投影。
 */
suspend fun LorebookEntryDao.getRuntimeEntriesByIdsChunked(ids: List<Long>): List<LorebookEntry> {
    val distinctIds = ids.distinct()
    if (distinctIds.isEmpty()) return emptyList()
    return distinctIds
        .chunked(SQLITE_IN_QUERY_BATCH_SIZE)
        .flatMap { getRuntimeEntriesByIds(it) }
        .sortedWith(compareBy<LorebookEntry> { it.order }.thenBy { it.id })
}

/** 两列空 JSON 仅用于复用条目模型，运行期查询不加载原始扩展和完整归档。 */
private const val RUNTIME_ENTRY_SELECT = """
    SELECT id, lorebookId, name, keywords, secondaryKeywords, constant, `order`, depth,
           category, content, disabled, position, role, probability, ignoreBudget, scanDepth,
           selectiveLogic, matchWholeWords, caseSensitive, useGroupScoring, `group`,
           groupOverride, groupWeight, preventRecursion, delayUntilRecursion, sticky, cooldown,
           delay, outletName, triggers, matchPersonaDescription, matchCharacterDescription,
           matchCharacterPersonality, matchCharacterDepthPrompt, matchScenario, matchCreatorNotes,
           '{}' AS extensionsJson, '{}' AS rawJson, vectorized
    FROM lorebook_entries
"""

/** 为绑定参数留出余量，避免接近 SQLite 的 999 项上限。 */
private const val SQLITE_IN_QUERY_BATCH_SIZE = 900

/** 本机向量索引只使用当前正文。 */
data class VectorEntry(val id: Long, val lorebookId: Long, val content: String)
