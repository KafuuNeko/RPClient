package me.kafuuneko.rpclient.libs.room.repository

import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.entity.HttpLogChunk
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.model.HttpLogOverview
import me.kafuuneko.rpclient.libs.room.reclaimStorageBestEffort

/**
 * 独立的 HTTP 调试日志仓库。
 * - 只在调试模式下接收原始字节，不经过模型日志的清洗及截断。
 * - 插入和淘汰共用事务，正文通过外键跟随日志生命周期。
 */
class HttpRequestLogRepository(private val mDatabase: RequestLogDatabase) {
    private val mDao = mDatabase.getHttpRequestLogDao()

    /** 开始记录一次交换，关闭调试时不创建记录。 */
    internal fun start(log: HttpRequestLog): Long? {
        if (!AppModel.debugModeEnabled) return null
        return mDatabase.runInTransaction<Long> {
            val id = mDao.insert(log)
            if (AppModel.debugLogAutoPruneEnabled) mDao.prune(MAX_LOGS)
            id
        }
    }

    /** 同步响应头或终态，不能复活已清除的记录。 */
    internal fun update(log: HttpRequestLog) {
        if (AppModel.debugModeEnabled) mDao.update(log)
    }

    /** 按响应消费进度追加原始字节。 */
    internal fun append(chunk: HttpLogChunk) {
        if (AppModel.debugModeEnabled) mDao.append(chunk)
    }

    /**
     * 开启自动淘汰时独立保留最近的 HTTP 请求，并在实际删除记录后尽力回收磁盘空间。
     *
     * @param maxCount 自动淘汰后最多保留的记录数。
     * @return 本次实际淘汰的日志数。
     */
    fun pruneOldLogsIfEnabled(maxCount: Int = MAX_LOGS): Int {
        require(maxCount > 0) { "maxCount must be positive." }
        if (!AppModel.debugLogAutoPruneEnabled) return 0
        val deletedCount = mDatabase.runInTransaction<Int> {
            if (!AppModel.debugLogAutoPruneEnabled) return@runInTransaction 0
            mDao.prune(maxCount)
        }
        if (deletedCount > 0) mDatabase.reclaimStorageBestEffort()
        return deletedCount
    }

    /**
     * 检查是否存在任意 HTTP 调试日志，用于区分筛选空态与整体空态。
     *
     * @return 当前是否至少存在一条日志。
     */
    fun hasAny(): Boolean = mDao.hasAny()

    /**
     * 读取分页摘要。
     *
     * @param before 分页查询的标识上界，不含边界记录。
     * @param limit 单页最多读取的记录数。
     * @return 按最新记录优先排列的日志摘要。
     */
    fun page(before: Long, limit: Int): List<HttpLogOverview> = mDao.page(before, limit)

    /**
     * 读取成功（2xx 且无异常）请求的分页摘要。
     *
     * @param before 分页查询的标识上界，不含边界记录。
     * @param limit 单页最多读取的记录数。
     * @return 按最新记录优先排列的日志摘要。
     */
    fun pageSuccess(before: Long, limit: Int): List<HttpLogOverview> =
        mDao.pageSuccess(before, limit)

    /**
     * 读取失败（异常或 4xx/5xx）请求的分页摘要。
     *
     * @param before 分页查询的标识上界，不含边界记录。
     * @param limit 单页最多读取的记录数。
     * @return 按最新记录优先排列的日志摘要。
     */
    fun pageFailed(before: Long, limit: Int): List<HttpLogOverview> = mDao.pageFailed(before, limit)

    /**
     * 加载所选请求或响应的头部和一页正文。
     *
     * @param id 请求交换标识。
     * @param response 是否查看响应侧。
     * @param page 目标正文页。
     * @return 包含头部与指定正文页的详情。
     */
    fun detail(id: Long, response: Boolean, page: Long): HttpLogDetail =
        inspect(id, response, page).detail

    /**
     * 加载所选交换的完整元信息、头部与单页正文，供调试详情页结构化展示。
     *
     * @param id 请求交换标识。
     * @param response 是否查看响应侧。
     * @param page 目标正文页。
     * @return 结构化详情及当前页的读取结果。
     */
    fun inspect(id: Long, response: Boolean, page: Long): HttpLogInspection {
        val log = requireNotNull(mDao.find(id)) { "HTTP log $id is unavailable." }
        val detail = readHttpLogDetail(log, response, page) { position ->
            mDao.chunk(id, response, position)
        }
        return HttpLogInspection(log = log, detail = detail)
    }

    /**
     * 按最大字符上限读取连续预览快照与传输字节数，不将超大载荷或二进制内容装入内存。
     *
     * @param id 请求交换标识。
     * @param response 是否查看响应侧。
     * @param maxChars 允许解码的最大字符数。
     * @return 有限长度的预览和实际传输字节数。
     */
    fun preview(id: Long, response: Boolean, maxChars: Int): HttpLogPreview {
        val log = requireNotNull(mDao.find(id)) { "HTTP log $id is unavailable." }
        val rawBytes = mDao.totalBytes(id = id, response = response)
        return readHttpLogPreview(
            log = log,
            response = response,
            maxChars = maxChars,
            rawBytes = rawBytes,
        ) { position ->
            mDao.chunk(id, response, position)
        }
    }

    /**
     * 在字符预算内读取单侧完整解码文本，超出上限或二进制内容返回 null。
     *
     * @param id 请求交换标识。
     * @param response 是否读取响应侧。
     * @param maxChars 可接受的完整正文字符上限。
     * @return 完整文本，超限或二进制载荷时为空。
     */
    fun readFullTextIfWithin(id: Long, response: Boolean, maxChars: Int): String? {
        val log = mDao.find(id) ?: return null
        return readFullHttpTextIfWithin(
            log = log,
            response = response,
            maxChars = maxChars,
        ) { position ->
            mDao.chunk(id, response, position)
        }
    }

    /** 供导出仓库读取单条日志元数据。 */
    internal fun findLog(id: Long): HttpRequestLog? = mDao.find(id)

    /** 供导出仓库按序号顺序拉取单个原始分块。 */
    internal fun readChunk(id: Long, response: Boolean, position: Int): ByteArray? =
        mDao.chunk(id = id, response = response, position = position)

    /** 供导出仓库查询单侧原始字节总数。 */
    internal fun totalBytes(id: Long, response: Boolean): Long =
        mDao.totalBytes(id = id, response = response)

    /** 仅清除 HTTP 日志及正文并尽力截断 WAL 与回收空闲页，保留模型日志。 */
    fun clear() {
        mDao.deleteAll()
        mDatabase.reclaimStorageBestEffort()
    }

    private companion object {
        const val MAX_LOGS = 150
    }
}
