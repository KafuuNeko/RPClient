package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import me.kafuuneko.rpclient.libs.room.entity.HttpLogChunk
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.model.HttpLogOverview

/** 由 OkHttp 工作线程或 IO 协程同步访问，确保同次交换的分块顺序。 */
@Dao
interface HttpRequestLogDao {
    /**
     * 创建一次交换并返回单调递增的日志标识。
     *
     * @param log 新请求的初始记录。
     * @return 数据库分配的交换标识。
     */
    @Insert
    fun insert(log: HttpRequestLog): Long

    /**
     * 更新已存在的交换，清空后迟到的响应不会重新创建记录。
     *
     * @param log 包含最新响应或错误信息的交换记录。
     */
    @Update
    fun update(log: HttpRequestLog)

    /**
     * 追加一个有界字节块。
     *
     * @param chunk 带方向和顺序的正文分块。
     */
    @Insert
    fun append(chunk: HttpLogChunk)

    /**
     * 读取一页摘要，后续页按标识定位，避免新请求插入导致重复。
     *
     * @param before 分页查询的标识上界，不含边界记录。
     * @param limit 单页最多读取的记录数。
     * @return 按最新记录优先排列的日志摘要。
     */
    @Query(
        """
        SELECT id, startedAt, method, url, status, durationMillis, error IS NOT NULL AS failed
        FROM http_logs WHERE id < :before ORDER BY id DESC LIMIT :limit
    """
    )
    fun page(before: Long, limit: Int): List<HttpLogOverview>

    /**
     * 按成功状态（2xx 且无异常）读取一页摘要。
     *
     * @param before 分页查询的标识上界，不含边界记录。
     * @param limit 单页最多读取的记录数。
     * @return 按最新记录优先排列的日志摘要。
     */
    @Query(
        """
        SELECT id, startedAt, method, url, status, durationMillis, error IS NOT NULL AS failed
        FROM http_logs
        WHERE id < :before AND error IS NULL AND status >= 200 AND status < 300
        ORDER BY id DESC LIMIT :limit
    """
    )
    fun pageSuccess(before: Long, limit: Int): List<HttpLogOverview>

    /**
     * 按异常状态（网络错误或 4xx/5xx 响应）读取一页摘要。
     *
     * @param before 分页查询的标识上界，不含边界记录。
     * @param limit 单页最多读取的记录数。
     * @return 按最新记录优先排列的日志摘要。
     */
    @Query(
        """
        SELECT id, startedAt, method, url, status, durationMillis, error IS NOT NULL AS failed
        FROM http_logs
        WHERE id < :before AND (error IS NOT NULL OR status >= 400)
        ORDER BY id DESC LIMIT :limit
    """
    )
    fun pageFailed(before: Long, limit: Int): List<HttpLogOverview>

    /**
     * 检查当前库中是否存在任意一条 HTTP 调试日志。
     *
     * @return 当前是否至少存在一条日志。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM http_logs LIMIT 1)")
    fun hasAny(): Boolean

    /**
     * 按需读取完整头部与失败信息。
     *
     * @param id 请求交换标识。
     * @return 对应的完整记录，已清理时为空。
     */
    @Query("SELECT * FROM http_logs WHERE id = :id")
    fun find(id: Long): HttpRequestLog?

    /**
     * 只读取当前所需的单个正文块。
     *
     * @param id 请求交换标识。
     * @param response 是否读取响应侧。
     * @param position 所需正文块的位置。
     * @return 对应的原始字节，分块不存在时为空。
     */
    @Query("SELECT bytes FROM http_log_chunks WHERE logId = :id AND response = :response AND position = :position")
    fun chunk(id: Long, response: Boolean, position: Int): ByteArray?

    /**
     * 统计指定交换单侧已录制的原始传输字节总数，不读取具体内容。
     *
     * @param id 请求交换标识。
     * @param response 是否统计响应侧。
     * @return 已记录的原始字节总数。
     */
    @Query("SELECT COALESCE(SUM(LENGTH(bytes)), 0) FROM http_log_chunks WHERE logId = :id AND response = :response")
    fun totalBytes(id: Long, response: Boolean): Long

    /**
     * 仅保留最近的指定条数，返回实际删除的记录条数。
     *
     * @param limit 要保留的最新交换数量。
     * @return 实际清理的交换数。
     */
    @Query("DELETE FROM http_logs WHERE id NOT IN (SELECT id FROM http_logs ORDER BY id DESC LIMIT :limit)")
    fun prune(limit: Int): Int

    /** 清空 HTTP 日志及关联的全部正文。 */
    @Query("DELETE FROM http_logs")
    fun deleteAll()
}
