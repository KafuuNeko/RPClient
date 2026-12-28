package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.withTransaction
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.json.JsonResourceLimitException
import me.kafuuneko.rpclient.libs.llm.adapter.ImageLogSanitizer
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.entity.LLMRequestLog
import me.kafuuneko.rpclient.libs.room.model.LLMRequestLogOverview
import me.kafuuneko.rpclient.libs.room.reclaimStorageBestEffort

/**
 * 调试请求日志仓库。
 *
 * - 只有开启 [AppModel.debugModeEnabled] 时才写入原始请求与响应内容；
 * - 开启 [AppModel.debugLogAutoPruneEnabled] 时，写入后在同一事务内淘汰超限的旧记录，最多保留 [MAX_RETAINED_LOGS] 条；
 * - 关闭自动淘汰时不执行裁剪，保留全部已有与新增日志；
 * - 批量裁剪或清空日志后尽力截断 WAL 并回收空闲页，减少磁盘占用滞留。
 */
class LLMRequestLogRepository(
    private val mRequestLogDatabase: RequestLogDatabase
) {
    private val mLLMRequestLogDao = mRequestLogDatabase.getLLMRequestLogDao()

    /**
     * 从已展示的末条记录继续向前读取。按时间和主键同时定位，后台插入不移动分页边界。
     * @param previewLength 请求和响应的预览长度。
     * @param limit 本次最多返回的记录数。
     * @param before 上一页最后展示的排序键，首页为空。
     * @return 时间和主键降序的日志摘要。
     */
    suspend fun getLogOverviews(
        previewLength: Int,
        limit: Int,
        before: RequestLogBoundary? = null,
    ): List<LLMRequestLogOverview> {
        return mLLMRequestLogDao.getLogOverviews(
            previewLength = previewLength,
            limit = limit,
            beforeTime = before?.createTime,
            beforeId = before?.id,
        )
    }

    /** 按需读取单条日志的完整请求 JSON。 */
    suspend fun getRequestJson(id: Long): String? {
        return loadPayload(id, request = true)
    }

    /** 按需读取单条日志的完整响应 JSON。 */
    suspend fun getResponseJson(id: Long): String? {
        return loadPayload(id, request = false)
    }

    /** 在同一事务内拼接 UTF-8 字节，保留代理对和 NUL，避免与清空操作交错。 */
    private suspend fun loadPayload(id: Long, request: Boolean): String? =
        mRequestLogDatabase.withTransaction {
            val result = ByteArrayOutputStream()
            var start = 1
            // 单次查询只返回小片段，数据库窗口不受完整正文大小影响。
            while (true) {
                currentCoroutineContext().ensureActive()
                val chunk = if (request) {
                    mLLMRequestLogDao.getRequestJsonChunk(id, start, CHUNK_SIZE)
                } else {
                    mLLMRequestLogDao.getResponseJsonChunk(id, start, CHUNK_SIZE)
                } ?: return@withTransaction null
                if (result.size().toLong() + chunk.size > MAX_READ_BYTES) {
                    throw JsonResourceLimitException()
                }
                result.write(chunk)
                if (chunk.size < CHUNK_SIZE) break
                start += CHUNK_SIZE
            }
            result.toString(Charsets.UTF_8.name())
        }

    /**
     * 条件写入一次完整请求与响应；非调试模式直接返回 0。
     *
     * - 脱敏与预算裁剪在事务外执行，避免正则处理占用数据库写锁；
     * - 开启 [AppModel.debugLogAutoPruneEnabled] 时，在同一写事务内裁剪超出 [MAX_RETAINED_LOGS] 的旧记录。
     *
     * @param provider 本次请求对应的模型供应商配置
     * @param model 实际请求的模型名称
     * @param isStreaming 是否为流式请求
     * @param requestJson 待保存的原始请求 JSON
     * @param responseJson 待保存的原始响应 JSON
     * @return 新写入记录的主键 ID；非调试模式返回 0
     */
    suspend fun saveLog(
        provider: LLMProviderConfig,
        model: String,
        isStreaming: Boolean,
        requestJson: String,
        responseJson: String,
    ): Long {
        if (!AppModel.debugModeEnabled) return 0L
        // 脱敏和截断放在事务外完成，避免大载荷正则处理阻塞并发写入。
        val sanitizedRequest = ImageLogSanitizer.sanitizeLog(requestJson)
        val sanitizedResponse = ImageLogSanitizer.sanitizeLog(responseJson)
        return mRequestLogDatabase.withTransaction {
            val insertedId = mLLMRequestLogDao.insertOrReplace(
                data = LLMRequestLog(
                    providerName = provider.name,
                    providerType = provider.providerType,
                    protocol = provider.protocol,
                    model = model,
                    isStreaming = isStreaming,
                    requestJson = sanitizedRequest,
                    responseJson = sanitizedResponse,
                ),
            )
            // 仅在启用自动淘汰时裁剪旧记录，关闭后保留全部日志。
            if (AppModel.debugLogAutoPruneEnabled) {
                mLLMRequestLogDao.pruneOldLogs(MAX_RETAINED_LOGS)
            }
            insertedId
        }
    }

    /**
     * 当自动淘汰开关开启时，立即清理超出上限的旧日志并尽力回收空间。
     *
     * @param maxCount 允许保留的最新日志条数上限，默认使用 [MAX_RETAINED_LOGS]
     * @return 实际淘汰的日志条数；开关关闭时直接返回 0
     */
    suspend fun pruneOldLogsIfEnabled(maxCount: Int = MAX_RETAINED_LOGS): Int {
        require(maxCount > 0) { "maxCount must be positive." }
        if (!AppModel.debugLogAutoPruneEnabled) return 0
        val deletedCount = mRequestLogDatabase.withTransaction {
            // 进入写事务后再次确认开关，避免用户快速关闭后仍误删历史日志。
            if (!AppModel.debugLogAutoPruneEnabled) return@withTransaction 0
            mLLMRequestLogDao.pruneOldLogs(maxCount)
        }
        if (deletedCount > 0) mRequestLogDatabase.reclaimStorageBestEffort()
        return deletedCount
    }

    /** 清空本地调试日志，并尽力截断 WAL 与回收空闲页。 */
    suspend fun deleteAll() {
        mLLMRequestLogDao.deleteAll()
        mRequestLogDatabase.reclaimStorageBestEffort()
    }

    companion object {
        /** 开启自动淘汰时最多保留的请求日志条数。 */
        const val MAX_RETAINED_LOGS = 150

        private const val CHUNK_SIZE = 65_536
        private const val MAX_READ_BYTES = 16_777_216
    }
}

/** 同一毫秒内多次请求仍按唯一日志主键稳定翻页。 */
data class RequestLogBoundary(val createTime: Long, val id: Long)
