package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.entity.LLMRequestLog
import me.kafuuneko.rpclient.libs.room.model.LLMRequestLogOverview

/** 本地 LLM 调试日志的数据库访问接口。 */
@Dao
interface LLMRequestLogDao : MutableDao<LLMRequestLog> {
    /**
     * 按时间和主键从新到旧翻页，避免后台插入导致重复。
     * @param previewLength 请求与响应的最大预览字符数。
     * @param limit 每批最多返回的条数。
     * @param beforeTime 末条可见记录的时间，首页为空。
     * @param beforeId 时间相同时使用的排他主键。
     * @return 固定长度预览及元数据。
     */
    @Query(
        """
        SELECT id,
               createTime,
               providerName,
               protocol,
               model,
               isStreaming,
               SUBSTR(requestJson, 1, :previewLength) AS requestPreview,
               SUBSTR(responseJson, 1, :previewLength) AS responsePreview
        FROM llm_request_logs
        WHERE :beforeTime IS NULL OR createTime < :beforeTime
           OR (createTime = :beforeTime AND id < :beforeId)
        ORDER BY createTime DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getLogOverviews(
        previewLength: Int,
        limit: Int,
        beforeTime: Long? = null,
        beforeId: Long? = null,
    ): List<LLMRequestLogOverview>

    /** 按 UTF-8 字节偏移读取有界请求片段，避免整列装入 CursorWindow。 */
    @Query("SELECT SUBSTR(CAST(requestJson AS BLOB), :start, :length) FROM llm_request_logs WHERE id = :id")
    suspend fun getRequestJsonChunk(id: Long, start: Int, length: Int): ByteArray?

    /** 按 UTF-8 字节偏移读取有界响应片段。 */
    @Query("SELECT SUBSTR(CAST(responseJson AS BLOB), :start, :length) FROM llm_request_logs WHERE id = :id")
    suspend fun getResponseJsonChunk(id: Long, start: Int, length: Int): ByteArray?

    /**
     * 仅保留按时间倒序排列的最新 [maxCount] 条日志，淘汰其余更早记录。
     *
     * @param maxCount 自动淘汰后最多保留的记录数。
     * @return 本次实际淘汰的日志数。
     */
    @Query(
        """
        DELETE FROM llm_request_logs
        WHERE id NOT IN (
            SELECT id
            FROM llm_request_logs
            ORDER BY createTime DESC, id DESC
            LIMIT :maxCount
        )
        """
    )
    suspend fun pruneOldLogs(maxCount: Int): Int

    /** 清空全部调试日志。 */
    @Query("DELETE FROM llm_request_logs")
    suspend fun deleteAll()
}
