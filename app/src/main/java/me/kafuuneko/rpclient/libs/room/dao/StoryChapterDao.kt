package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.TEXT_CHUNK_BYTES
import me.kafuuneko.rpclient.libs.room.entity.StoryChapter
import me.kafuuneko.rpclient.libs.room.model.StoryChapterOverview
import me.kafuuneko.rpclient.libs.room.readChunkedText

/** Story 章节内容、轻量大纲、排序和乐观锁写入接口。 */
@Dao
abstract class StoryChapterDao : MutableDao<StoryChapter> {
    /**
     * 章节主键冲突必须中止，避免 REPLACE 将并发修改静默覆盖。
     * @param data 含正文和续写引导的待插入章节。
     * @return 已保存章节的主键。
     */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insert(data: StoryChapter): Long

    /**
     * 按主键读取同一修订版本的章节与正文。
     * @param id 章节主键。
     * @return 可直接编辑的完整章节，不存在时返回空。
     */
    @Transaction
    open suspend fun getById(id: Long): StoryChapter? = chapterRow(id)?.complete()

    /**
     * 编辑器未指定章节时按最近活动时间选择。
     * @param storyId 故事主键。
     * @return 最近的完整章节，无章节时返回空。
     */
    @Transaction
    open suspend fun getLatestByStoryId(storyId: Long): StoryChapter? =
        latestRow(storyId)?.complete()

    /**
     * 归档保留未分卷、分卷和卷内顺序，只有超长的字段需要额外查询。
     * @param storyId 故事主键。
     * @return 用于导出的有序完整章节。
     */
    @Transaction
    open suspend fun getByStoryId(storyId: Long): List<StoryChapter> =
        chapterRows(storyId).map { it.complete() }

    /**
     * 读取指定章节的修订号及正文首块。
     * @param id 章节主键。
     * @return 待补全的章节，不存在时返回空。
     */
    @Query("$CHAPTER_SELECT WHERE chapter.id = :id")
    protected abstract suspend fun chapterRow(id: Long): ChapterRow?

    /**
     * 最近活动时间相同时以主键决定初始章节。
     * @param storyId 故事主键。
     * @return 最近章节及正文、续写引导的首块，无章节时返回空。
     */
    @Query("$CHAPTER_SELECT WHERE storyId = :storyId ORDER BY latestTime DESC, id DESC LIMIT 1")
    protected abstract suspend fun latestRow(storyId: Long): ChapterRow?

    /**
     * 在同一查询中取得归档顺序和各章首块。
     * @param storyId 故事主键。
     * @return 按目录顺序排列的章节元数据及首块。
     */
    @Query("$CHAPTER_SELECT $CHAPTER_ORDER")
    protected abstract suspend fun chapterRows(storyId: Long): List<ChapterRow>

    /**
     * 在调用方的读取事务中续读正文。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(content AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM story_chapters WHERE id = :id")
    protected abstract fun contentPart(id: Long, start: Int): ByteArray?

    /**
     * 在调用方的读取事务中续读续写引导。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(continuationGuidance AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM story_chapters WHERE id = :id")
    protected abstract fun guidancePart(id: Long, start: Int): ByteArray?

    protected class ChapterRow(
        @Embedded val chapter: StoryChapter,
        val contentBytes: ByteArray?,
        val guidanceBytes: ByteArray?,
    )

    private fun ChapterRow.complete() = chapter.copy(
        content = readChunkedText(contentBytes) { contentPart(chapter.id, it) },
        continuationGuidance = readChunkedText(guidanceBytes) { guidancePart(chapter.id, it) },
    )

    /**
     * 目录仅传递长度及修订号，按归档相同的分卷顺序展示。
     * @param storyId 故事主键。
     * @return 不含正文与续写引导的有序大纲。
     */
    @Query(
        """
        SELECT chapter.id,
               chapter.storyId,
               chapter.volumeId,
               chapter.title,
               LENGTH(chapter.content) AS contentCharacterCount,
               chapter.sortOrder,
               chapter.contentRevision,
               chapter.latestTime
        FROM story_chapters AS chapter
        $CHAPTER_ORDER
        """
    )
    abstract suspend fun getOverviewsByStoryId(storyId: Long): List<StoryChapterOverview>

    /**
     * 改名、移动和保存草稿只需归属、位置和修订号。
     * @param id 章节主键。
     * @return 结构与修订快照，章节不存在时返回空。
     */
    @Query("SELECT id, storyId, volumeId, sortOrder, contentRevision FROM story_chapters WHERE id = :id")
    abstract suspend fun getPosition(id: Long): ChapterPosition?

    /**
     * 拖动整本目录时校验章节归属，不计算正文长度。
     * @param storyId 故事主键。
     * @return 所有章节的位置快照，不保证顺序。
     */
    @Query("SELECT id, storyId, volumeId, sortOrder, contentRevision FROM story_chapters WHERE storyId = :storyId")
    abstract suspend fun getPositions(storyId: Long): List<ChapterPosition>

    /**
     * 只读取容器内的排序信息，不随章节数量加载正文。
     * @param storyId 故事主键。
     * @param volumeId 分卷主键，空表示未分卷。
     * @return 按卷内顺序和主键排列的位置快照。
     */
    @Query(
        """
        SELECT id, storyId, volumeId, sortOrder, contentRevision FROM story_chapters
        WHERE storyId = :storyId
          AND ((:volumeId IS NULL AND volumeId IS NULL) OR volumeId = :volumeId)
        ORDER BY sortOrder ASC, id ASC
        """
    )
    abstract suspend fun getByContainer(storyId: Long, volumeId: Long?): List<ChapterPosition>

    /**
     * 统计故事内的全部章节。
     * @param storyId 故事主键。
     * @return 含未分卷章节的总数。
     */
    @Query("SELECT COUNT(*) FROM story_chapters WHERE storyId = :storyId")
    abstract suspend fun countByStoryId(storyId: Long): Int

    /**
     * 修改标题，不推进正文修订号。
     * @param id 章节主键。
     * @param storyId 限定归属的故事主键。
     * @param title 新标题。
     * @param latestTime 本次编辑时间戳（毫秒）。
     * @return 匹配归属的行数。
     */
    @Query(
        """
        UPDATE story_chapters
        SET title = :title,
            latestTime = :latestTime
        WHERE id = :id AND storyId = :storyId
        """
    )
    abstract suspend fun rename(
        id: Long,
        storyId: Long,
        title: String,
        latestTime: Long,
    ): Int

    /**
     * 仅在正文版本未变时更新正文并递增修订号。
     * @param id 章节主键。
     * @param storyId 限定归属的故事主键。
     * @param expectedRevision 编辑时的正文修订号。
     * @param content 保存后的章节正文。
     * @param latestTime 本次编辑时间戳（毫秒）。
     * @return 实际写入的行数，零表示归属或修订号不匹配。
     */
    @Query(
        """
        UPDATE story_chapters
        SET content = :content,
            contentRevision = contentRevision + 1,
            latestTime = :latestTime
        WHERE id = :id
          AND storyId = :storyId
          AND contentRevision = :expectedRevision
        """
    )
    abstract suspend fun updateContent(
        id: Long,
        storyId: Long,
        expectedRevision: Long,
        content: String,
        latestTime: Long,
    ): Int

    /**
     * 在同一修订中保存正文与续写引导。
     * @param id 章节主键。
     * @param storyId 限定归属的故事主键。
     * @param expectedRevision 编辑时的正文修订号。
     * @param content 保存后的章节正文。
     * @param continuationGuidance 新的续写引导。
     * @param latestTime 本次编辑时间戳（毫秒）。
     * @return 实际写入的行数，零表示归属或修订号不匹配。
     */
    @Query(
        """
        UPDATE story_chapters
        SET content = :content,
            continuationGuidance = :continuationGuidance,
            contentRevision = contentRevision + 1,
            latestTime = :latestTime
        WHERE id = :id
          AND storyId = :storyId
          AND contentRevision = :expectedRevision
        """
    )
    abstract suspend fun updateDraft(
        id: Long,
        storyId: Long,
        expectedRevision: Long,
        content: String,
        continuationGuidance: String,
        latestTime: Long,
    ): Int

    /**
     * 同步更新章节归卷与排序。
     * @param id 章节主键。
     * @param storyId 限定归属的故事主键。
     * @param volumeId 目标卷，空表示移出分卷。
     * @param sortOrder 目标容器内的排序值。
     * @return 匹配归属的行数。
     */
    @Query(
        """
        UPDATE story_chapters
        SET volumeId = :volumeId,
            sortOrder = :sortOrder
        WHERE id = :id AND storyId = :storyId
        """
    )
    abstract suspend fun updateLocation(
        id: Long,
        storyId: Long,
        volumeId: Long?,
        sortOrder: Int,
    ): Int

    /**
     * 调整同一容器内的顺序。
     * @param id 章节主键。
     * @param storyId 限定归属的故事主键。
     * @param sortOrder 调整后的排序值。
     * @return 匹配归属的行数。
     */
    @Query(
        """
        UPDATE story_chapters
        SET sortOrder = :sortOrder
        WHERE id = :id AND storyId = :storyId
        """
    )
    abstract suspend fun updateSortOrder(id: Long, storyId: Long, sortOrder: Int): Int

    /**
     * 按故事归属删除章节。
     * @param id 章节主键。
     * @param storyId 限定归属的故事主键。
     * @return 实际删除的行数。
     */
    @Query("DELETE FROM story_chapters WHERE id = :id AND storyId = :storyId")
    abstract suspend fun deleteById(id: Long, storyId: Long): Int
}

/** 结构操作使用的章节位置与乐观锁快照。 */
data class ChapterPosition(
    val id: Long,
    val storyId: Long,
    val volumeId: Long?,
    val sortOrder: Int,
    val contentRevision: Long,
)

private const val CHAPTER_SELECT = """
    SELECT chapter.id, chapter.storyId, chapter.volumeId, chapter.title, chapter.sortOrder,
           chapter.contentRevision, chapter.createTime, chapter.latestTime,
           '' AS content, '' AS continuationGuidance,
           substr(CAST(chapter.content AS BLOB), 1, $TEXT_CHUNK_BYTES) AS contentBytes,
           substr(CAST(chapter.continuationGuidance AS BLOB), 1, $TEXT_CHUNK_BYTES) AS guidanceBytes
    FROM story_chapters AS chapter
"""

private const val CHAPTER_ORDER = """
        LEFT JOIN story_volumes AS volume ON volume.id = chapter.volumeId
        WHERE chapter.storyId = :storyId
        ORDER BY CASE WHEN chapter.volumeId IS NULL THEN 0 ELSE 1 END ASC,
                 COALESCE(volume.sortOrder, chapter.sortOrder) ASC,
                 CASE WHEN chapter.volumeId IS NULL THEN 0 ELSE chapter.sortOrder END ASC,
                 chapter.id ASC
"""
