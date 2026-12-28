package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.TEXT_CHUNK_BYTES
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.model.LorebookEntryCount
import me.kafuuneko.rpclient.libs.room.readChunkedText

/** 世界书条目的基础访问接口，不负责触发扫描、预算裁剪或导入兼容转换。 */
@Dao
abstract class LorebookEntryDao : MutableDao<LorebookEntry> {
    /**
     * 供聊天、故事和选择器使用，运行投影不含归档，不能用于保存或导出。
     * @return 按书、顺序和主键排列的只读候选，含正文。
     */
    @Transaction
    open suspend fun getRuntimeEntries(): List<LorebookEntry> = runtimeRows().map { it.runtime() }

    /**
     * 编辑列表只使用元数据，正文和两列归档留给详情页。
     * @param bookId 所属世界书主键。
     * @return 按展示顺序排列的只读摘要，禁止整行回写。
     */
    @Query("$ENTRY_FIELDS FROM lorebook_entries WHERE lorebookId = :bookId ORDER BY `order`, id")
    abstract suspend fun getEntrySummaries(bookId: Long): List<LorebookEntry>

    /**
     * 按书读取带正文的只读条目，供群聊角色书使用。
     * @param bookId 角色关联的世界书主键。
     * @return 按条目顺序排列的运行字段，未过滤禁用状态。
     */
    @Transaction
    open suspend fun getRuntimeEntriesByBook(bookId: Long): List<LorebookEntry> =
        runtimeBookRows(bookId).map { it.runtime() }

    /**
     * 在调用方已筛选的可见范围内读取运行字段。
     * @param ids 单次绑定的条目主键，大集合应使用 [getRuntimeEntriesByIdsChunked]。
     * @return 命中条目的只读正文和策略，未命中的主键忽略。
     */
    @Transaction
    open suspend fun getRuntimeEntriesByIds(ids: List<Long>): List<LorebookEntry> =
        runtimeRowsByIds(ids).map { it.runtime() }

    /**
     * 读取可直接交给编辑器写回的完整条目。
     * @param id 条目主键。
     * @return 包含完整扩展和导入底稿的条目，已删除时返回空。
     */
    @Transaction
    open suspend fun getEntryById(id: Long): LorebookEntry? = archiveRow(id)?.complete()

    /**
     * 角色卡和独立世界书共用完整归档查询，排序与分页导出一致。
     * @param lorebookId 世界书主键。
     * @return 指定书籍的完整条目，含未知导入字段。
     */
    suspend fun getEntriesByLorebookId(lorebookId: Long): List<LorebookEntry> =
        getExportPage(lorebookId, offset = 0, limit = -1)

    /**
     * 分页控制常驻条目数，字段分块另行保证单行能放入游标。
     * @param lorebookId 世界书主键。
     * @param offset 已输出的条目数量。
     * @param limit 本页最大条数，负数表示读取剩余全部。
     * @return 按顺序和主键排列的完整条目。
     */
    @Transaction
    open suspend fun getExportPage(lorebookId: Long, offset: Int, limit: Int): List<LorebookEntry> =
        archivePage(lorebookId, offset, limit).map { it.complete() }

    /**
     * 获取全库完整条目，仅供需要原始归档的调用方使用。
     * @return 按书、顺序和主键排列的完整条目。
     */
    @Transaction
    open suspend fun getAllEntries(): List<LorebookEntry> = archiveRows().map { it.complete() }

    /**
     * 按书分组取得运行数据，供跨书选择使用。
     * @return 所有条目的策略与正文首块。
     */
    @Query("$RUNTIME_ENTRY_SELECT ORDER BY lorebookId, `order`, id")
    protected abstract suspend fun runtimeRows(): List<RuntimeRow>

    /**
     * 按书读取发言角色的可见正文首块。
     * @param bookId 世界书主键。
     * @return 本书的条目策略与正文首块。
     */
    @Query("$RUNTIME_ENTRY_SELECT WHERE lorebookId = :bookId ORDER BY `order`, id")
    protected abstract suspend fun runtimeBookRows(bookId: Long): List<RuntimeRow>

    /**
     * 通过已授权的条目主键限定候选范围。
     * @param ids 本批条目主键。
     * @return 可见条目中的策略与正文首块。
     */
    @Query("$RUNTIME_ENTRY_SELECT WHERE id IN (:ids) ORDER BY `order`, id")
    protected abstract suspend fun runtimeRowsByIds(ids: List<Long>): List<RuntimeRow>

    /**
     * 编辑详情必须同时读取扩展和底稿的首块。
     * @param id 条目主键。
     * @return 待补全的归档，已删除时返回空。
     */
    @Query("$ARCHIVE_ENTRY_SELECT WHERE id = :id")
    protected abstract suspend fun archiveRow(id: Long): ArchiveRow?

    /**
     * 分页边界与角色卡嵌入式导出的顺序保持一致。
     * @param bookId 世界书主键。
     * @param offset 页首前的条目数量。
     * @param limit 最大条数，负数表示不限。
     * @return 本页条目元数据和各大字段首块。
     */
    @Query("$ARCHIVE_ENTRY_SELECT WHERE lorebookId = :bookId ORDER BY `order`, id LIMIT :limit OFFSET :offset")
    protected abstract suspend fun archivePage(
        bookId: Long,
        offset: Int,
        limit: Int
    ): List<ArchiveRow>

    /**
     * 按书和条目顺序读取归档首块。
     * @return 全库条目元数据和各大字段首块。
     */
    @Query("$ARCHIVE_ENTRY_SELECT ORDER BY lorebookId, `order`, id")
    protected abstract suspend fun archiveRows(): List<ArchiveRow>

    protected class RuntimeRow(@Embedded val entry: LorebookEntry, val contentBytes: ByteArray?)

    protected class ArchiveRow(
        @Embedded val row: RuntimeRow,
        val extensionsBytes: ByteArray?,
        val rawBytes: ByteArray?,
    )

    private fun RuntimeRow.runtime() = entry.copy(
        content = readChunkedText(contentBytes) { contentPart(entry.id, it) },
    )

    private fun ArchiveRow.complete() = row.runtime().copy(
        extensionsJson = readChunkedText(extensionsBytes) { extensionsPart(row.entry.id, it) },
        rawJson = readChunkedText(rawBytes) { rawPart(row.entry.id, it) },
    )

    /**
     * 在调用方的读取事务中续读正文。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(content AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM lorebook_entries WHERE id = :id")
    protected abstract fun contentPart(id: Long, start: Int): ByteArray?

    /**
     * 在调用方的读取事务中续读兼容扩展。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(extensionsJson AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM lorebook_entries WHERE id = :id")
    protected abstract fun extensionsPart(id: Long, start: Int): ByteArray?

    /**
     * 在调用方的读取事务中续读条目导入底稿。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(rawJson AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM lorebook_entries WHERE id = :id")
    protected abstract fun rawPart(id: Long, start: Int): ByteArray?

    /**
     * 当前所有可索引的正文，不读取归档。
     * @return 开启向量索引且未禁用的非常驻条目。
     */
    @Transaction
    open suspend fun vectorEntries(): List<VectorEntry> = vectorRows().map { it.vector() }

    /**
     * 按书固定构建快照。
     * @param book 索引任务指定的世界书主键。
     * @return 按主键排列的合格条目及正文。
     */
    @Transaction
    open suspend fun vectorEntries(book: Long): List<VectorEntry> =
        vectorRows(book).map { it.vector() }

    /**
     * 批次发布前按主键复核正文与启用状态。
     * @param ids 待发布索引的一批条目主键。
     * @return 当前仍符合索引条件的条目及正文。
     */
    @Transaction
    open suspend fun vectorEntries(ids: List<Long>): List<VectorEntry> =
        vectorRows(ids).map { it.vector() }

    /**
     * 选择允许构建向量索引的非常驻条目。
     * @return 全库可索引条目的正文首块及标识。
     */
    @Query(VECTOR_SELECT)
    protected abstract suspend fun vectorRows(): List<VectorRow>

    /**
     * 固定单本书的向量索引候选。
     * @param book 待构建的世界书主键。
     * @return 书内待索引的正文首块及标识。
     */
    @Query("$VECTOR_SELECT AND lorebookId = :book ORDER BY id")
    protected abstract suspend fun vectorRows(book: Long): List<VectorRow>

    /**
     * 发布前按本批主键复核索引候选。
     * @param ids 待复核的条目主键。
     * @return 本批仍可索引的正文首块及标识。
     */
    @Query("$VECTOR_SELECT AND id IN (:ids)")
    protected abstract suspend fun vectorRows(ids: List<Long>): List<VectorRow>

    protected class VectorRow(val id: Long, val lorebookId: Long, val contentBytes: ByteArray?)

    private fun VectorRow.vector() = VectorEntry(
        id = id,
        lorebookId = lorebookId,
        content = readChunkedText(contentBytes) { contentPart(id, it) },
    )

    /**
     * 仅读取主关键词，不加载条目正文及兼容底稿。
     * @param id 条目主键。
     * @return 主关键词的 JSON 数组，条目不存在时返回空。
     */
    @Query("SELECT keywords FROM lorebook_entries WHERE id = :id")
    abstract suspend fun getKeywords(id: Long): String?

    /**
     * 仅更新主关键词，保留其他字段的并发修改。
     * @param id 条目主键。
     * @param json 已序列化的主关键词数组。
     * @return 匹配到的行数，零表示条目已删除。
     */
    @Query("UPDATE lorebook_entries SET keywords = :json WHERE id = :id")
    abstract suspend fun updateKeywords(id: Long, json: String): Int

    /**
     * 仅读取次要关键词，不加载条目正文及兼容底稿。
     * @param id 条目主键。
     * @return 次要关键词的 JSON 数组，条目不存在时返回空。
     */
    @Query("SELECT secondaryKeywords FROM lorebook_entries WHERE id = :id")
    abstract suspend fun getSecondaryKeywords(id: Long): String?

    /**
     * 仅更新次要关键词，保留其他字段的并发修改。
     * @param id 条目主键。
     * @param json 已序列化的次要关键词数组。
     * @return 匹配到的行数，零表示条目已删除。
     */
    @Query("UPDATE lorebook_entries SET secondaryKeywords = :json WHERE id = :id")
    abstract suspend fun updateSecondaryKeywords(id: Long, json: String): Int

    /**
     * 仅读取分类标签，不加载条目正文及兼容底稿。
     * @param id 条目主键。
     * @return 分类标签的 JSON 数组，条目不存在时返回空。
     */
    @Query("SELECT category FROM lorebook_entries WHERE id = :id")
    abstract suspend fun getCategory(id: Long): String?

    /**
     * 仅更新分类标签，保留其他字段的并发修改。
     * @param id 条目主键。
     * @param json 已序列化的分类标签数组。
     * @return 匹配到的行数，零表示条目已删除。
     */
    @Query("UPDATE lorebook_entries SET category = :json WHERE id = :id")
    abstract suspend fun updateCategory(id: Long, json: String): Int

    /**
     * 一次聚合所有世界书的条目数量，避免列表页对每本世界书发起独立查询。
     * @return 非空世界书的主键及各自条目数。
     */
    @Query(
        "SELECT lorebookId, COUNT(*) AS count FROM lorebook_entries " +
            "GROUP BY lorebookId"
    )
    abstract suspend fun getEntryCounts(): List<LorebookEntryCount>

    /**
     * 修改世界书条目的正文内容。
     *
     * @param id 世界书条目 id。
     * @param content 新的条目正文内容。
     */
    @Query("UPDATE lorebook_entries SET content = :content WHERE id = :id")
    abstract suspend fun updateEntryContent(id: Long, content: String)

    /**
     * 只修改条目的全局禁用状态，避免读出整行后回写时覆盖并发更新的其他字段。
     *
     * @param id 条目主键。
     * @param disabled 是否全局禁用该条目。
     * @return 实际更新的行数。
     */
    @Query("UPDATE lorebook_entries SET disabled = :disabled WHERE id = :id")
    abstract suspend fun updateEntryDisabled(id: Long, disabled: Boolean): Int

    /**
     * 根据条目 id 删除世界书条目。
     *
     * @param id 世界书条目 id。
     */
    @Query("DELETE FROM lorebook_entries WHERE id = :id")
    abstract suspend fun deleteEntryById(id: Long)

    /**
     * 限定世界书归属后批量删除条目，避免跨书误删。
     * @param lorebookId 限定删除范围的世界书主键。
     * @param ids 本批待删除的条目主键。
     */
    @Query("DELETE FROM lorebook_entries WHERE lorebookId = :lorebookId AND id IN (:ids)")
    abstract suspend fun deleteEntriesByIds(lorebookId: Long, ids: List<Long>)

    /**
     * 清空指定世界书下的所有条目。
     *
     * 注意：该方法只删除条目，不删除世界书本体。
     *
     * @param lorebookId 世界书 id。
     */
    @Query("DELETE FROM lorebook_entries WHERE lorebookId = :lorebookId")
    abstract suspend fun deleteEntriesByLorebookId(lorebookId: Long)
}

/**
 * 分批读取会话或故事关联条目的运行字段，避免大量关联超出 SQLite 的绑定参数上限。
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

/** 共用运行字段清单；仅归档投影附带两列 JSON 首块。 */
private const val ENTRY_FIELDS = """
    SELECT id, lorebookId, name, keywords, secondaryKeywords, constant, `order`, depth,
           category, '' AS content, disabled, position, role, probability, ignoreBudget, scanDepth,
           selectiveLogic, matchWholeWords, caseSensitive, useGroupScoring, `group`,
           groupOverride, groupWeight, preventRecursion, delayUntilRecursion, sticky, cooldown,
           delay, outletName, triggers, matchPersonaDescription, matchCharacterDescription,
           matchCharacterPersonality, matchCharacterDepthPrompt, matchScenario, matchCreatorNotes,
           '{}' AS extensionsJson, '{}' AS rawJson, vectorized
"""

private const val ENTRY_WITH_CONTENT = """
    $ENTRY_FIELDS, substr(CAST(content AS BLOB), 1, $TEXT_CHUNK_BYTES) AS contentBytes
"""

private const val RUNTIME_ENTRY_SELECT = "$ENTRY_WITH_CONTENT FROM lorebook_entries"

private const val ARCHIVE_ENTRY_SELECT = """
    $ENTRY_WITH_CONTENT,
    substr(CAST(extensionsJson AS BLOB), 1, $TEXT_CHUNK_BYTES) AS extensionsBytes,
    substr(CAST(rawJson AS BLOB), 1, $TEXT_CHUNK_BYTES) AS rawBytes
    FROM lorebook_entries
"""

private const val VECTOR_SELECT = """
    SELECT id, lorebookId, substr(CAST(content AS BLOB), 1, $TEXT_CHUNK_BYTES) AS contentBytes
    FROM lorebook_entries WHERE vectorized = 1 AND constant = 0 AND disabled = 0
"""

/** 为绑定参数留出余量，避免接近 SQLite 的 999 项上限。 */
private const val SQLITE_IN_QUERY_BATCH_SIZE = 900

/** 本机向量索引只使用当前正文。 */
data class VectorEntry(val id: Long, val lorebookId: Long, val content: String)
