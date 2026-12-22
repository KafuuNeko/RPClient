package me.kafuuneko.rpclient.libs.room

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
import java.io.File
import me.kafuuneko.rpclient.libs.room.dao.HttpRequestLogDao
import me.kafuuneko.rpclient.libs.room.dao.LLMRequestLogDao
import me.kafuuneko.rpclient.libs.room.entity.HttpLogChunk
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.entity.LLMRequestLog

/**
 * 独立的本地请求日志数据库。
 *
 * 该数据库保存仅在调试模式下产生的原始请求和响应，并由备份规则明确排除；
 * 可丢弃的调试数据不会与业务数据共库。
 */
@Database(
    entities = [LLMRequestLog::class, HttpRequestLog::class, HttpLogChunk::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class RequestLogDatabase : RoomDatabase() {
    abstract fun getLLMRequestLogDao(): LLMRequestLogDao

    /**
     * 提供独立调试库的 HTTP 日志访问入口。
     *
     * @return 请求交换及其正文分块的访问接口。
     */
    abstract fun getHttpRequestLogDao(): HttpRequestLogDao
}

/**
 * 尽力截断请求日志库的 WAL 并按实际 auto_vacuum 模式回收空闲页，减少大日志清理后的磁盘占用滞留。
 * - 不可在打开的数据库事务内部调用，并发占用或内存库时静默跳过。
 */
internal fun RequestLogDatabase.reclaimStorageBestEffort() {
    runCatching {
        val db = openHelper.writableDatabase
        val path = db.path ?: return
        if (path == ":memory:") return
        // 先执行一次截断检查点，让已提交的删除操作落盘。
        checkpointTruncate(db)
        val freePages = queryPragmaLong(db, "PRAGMA freelist_count")
        if (freePages > 0L) {
            when (queryPragmaLong(db, "PRAGMA auto_vacuum")) {
                AUTO_VACUUM_INCREMENTAL -> db.execSQL("PRAGMA incremental_vacuum")
                AUTO_VACUUM_NONE -> {
                    // NONE 模式重写主库前需确认磁盘余量充足，避免低存储设备写爆空间。
                    val dbBytes =
                        queryPragmaLong(db, "PRAGMA page_count") * queryPragmaLong(
                            db,
                            "PRAGMA page_size"
                        )
                    val availableBytes = File(path).parentFile?.usableSpace ?: 0L
                    if (availableBytes >= dbBytes * 2L + MIN_VACUUM_HEADROOM_BYTES) {
                        db.execSQL("VACUUM")
                    }
                }
            }
            checkpointTruncate(db)
        }
    }
}

private fun checkpointTruncate(db: SupportSQLiteDatabase) {
    db.query("PRAGMA wal_checkpoint(TRUNCATE)").use { cursor ->
        cursor.moveToFirst()
    }
}

private fun queryPragmaLong(db: SupportSQLiteDatabase, sql: String): Long {
    return db.query(sql).use { cursor ->
        if (cursor.moveToFirst()) cursor.getLong(0) else 0L
    }
}

private const val AUTO_VACUUM_NONE = 0L
private const val AUTO_VACUUM_INCREMENTAL = 2L
private const val MIN_VACUUM_HEADROOM_BYTES = 64L * 1024L * 1024L
