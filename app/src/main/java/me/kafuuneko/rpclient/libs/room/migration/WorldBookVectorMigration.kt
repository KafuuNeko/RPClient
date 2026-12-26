package me.kafuuneko.rpclient.libs.room.migration

import android.database.Cursor
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.JsonSyntaxException
import com.google.gson.Strictness
import me.kafuuneko.rpclient.libs.character.vectorStrategy
import me.kafuuneko.rpclient.libs.room.ChunkSource
import okio.buffer

private const val CHUNK_BYTES = 256 * 1024

/**
 * v6 → v7 在 Room 创建同版本的其他业务表和策略列后，显式回填导入标记。
 * - 按主键分批扫描，两列归档分别限制进入游标的字节数。
 * - 只信任 JSON 布尔值，常驻及无法解析的记录保持关闭。
 */
class WorldBookVectorMigration : AutoMigrationSpec {
    private val mJson = GsonBuilder().setStrictness(Strictness.STRICT).create()

    /**
     * 在结构迁移的同一事务内恢复旧条目的策略，不访问任何设备端点。
     *
     * @param db 执行本次迁移的数据库连接。
     */
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        var last = Long.MIN_VALUE
        while (true) {
            // LIMIT 只限制行数，单条归档也可能超出 Android 的 CursorWindow。
            val ids = mutableListOf<Long>()
            val previous = last
            db.query(
                """
                SELECT id,
                       substr(CAST(rawJson AS BLOB), 1, $CHUNK_BYTES),
                       substr(CAST(extensionsJson AS BLOB), 1, $CHUNK_BYTES)
                FROM lorebook_entries WHERE id > ? AND constant = 0 ORDER BY id LIMIT 128
                """.trimIndent(),
                arrayOf(last),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    last = cursor.getLong(0)
                    if (enabled(db, id = last, cursor = cursor)) ids += last
                }
            }
            // 游标关闭后才写入，避免改变正在遍历的结果集。
            if (last == previous) break
            if (ids.isNotEmpty()) db.execSQL(
                "UPDATE lorebook_entries SET vectorized = 1 WHERE id IN (${ids.joinToString()})"
            )
        }
    }

    /**
     * 独立世界书优先使用根标记，角色卡优先使用扩展标记。
     * - 仅在原文没有 extensions 时读取独立归档，显式空对象不能回退。
     * - 格式损坏仅影响当前条目，数据库读取失败仍由迁移事务处理。
     *
     * @param db 当前迁移事务的连接。
     * @param id 当前条目主键。
     * @param cursor 停在当前条目首块的游标。
     * @return 是否恢复向量策略。
     */
    private fun enabled(db: SupportSQLiteDatabase, id: Long, cursor: Cursor): Boolean {
        try {
            val entry = db.readArchive(id, column = "rawJson", first = cursor.getBlob(1))
                ?: return false
            val rawExtensions = entry.get("extensions")
            if (rawExtensions != null && !rawExtensions.isJsonObject) return false
            val extensions = rawExtensions?.asJsonObject
                ?: db.readArchive(id, column = "extensionsJson", first = cursor.getBlob(2))
                ?: JsonObject()
            val embedded = !entry.has("key") && (entry.has("keys") || entry.has("insertion_order"))
            return entry.vectorStrategy(extensions, embedded)
        } catch (_: JsonSyntaxException) {
            return false
        }
    }

    /**
     * 普通条目直接使用首块，超长归档按主键续读，同一解码器处理跨块的 UTF-8 字符。
     *
     * @param id 当前条目主键。
     * @param column 迁移语句指定的归档列名。
     * @param first 批量查询返回的首块，空字符串的切片可能为 null。
     * @return 严格解析后的归档对象，空白归档返回 null。
     * @throws JsonSyntaxException 归档损坏或根节点不是对象。
     */
    private fun SupportSQLiteDatabase.readArchive(
        id: Long,
        column: String,
        first: ByteArray?,
    ): JsonObject? {
        if (first == null) return null
        if (first.size < CHUNK_BYTES) {
            return mJson.fromJson(first.decodeToString(), JsonObject::class.java)
        }

        // SQLite 的 substr 偏移从 1 开始，长度恰好为整块时还需读取一次空切片。
        var exhausted = false
        val source = ChunkSource { index ->
            if (index == 0) return@ChunkSource first
            if (exhausted) return@ChunkSource null
            query(
                "SELECT substr(CAST($column AS BLOB), ?, $CHUNK_BYTES) FROM lorebook_entries WHERE id = ?",
                arrayOf<Any>(index * CHUNK_BYTES + 1, id),
            ).use { part ->
                check(part.moveToFirst())
                val bytes = part.getBlob(0)
                exhausted = bytes == null || bytes.size < CHUNK_BYTES
                bytes?.takeIf { it.isNotEmpty() }
            }
        }
        // 沿用完整的严格校验，避免跳过损坏的第三方字段后误开启策略。
        return source.buffer().inputStream().reader()
            .use { mJson.fromJson(it, JsonObject::class.java) }
    }
}
