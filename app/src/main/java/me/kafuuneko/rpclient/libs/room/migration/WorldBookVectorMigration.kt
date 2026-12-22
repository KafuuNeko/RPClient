package me.kafuuneko.rpclient.libs.room.migration

import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import com.google.gson.Strictness
import me.kafuuneko.rpclient.libs.character.vectorStrategy

/**
 * v6 → v7 在 Room 创建同版本的其他业务表和策略列后，显式回填导入标记。
 * - 按主键分批扫描，避免一次加载全部原始 JSON。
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
            // 游标关闭后才写入，避免改变正在遍历的结果集。
            val ids = mutableListOf<Long>()
            val previous = last
            db.query(
                "SELECT id, rawJson, extensionsJson FROM lorebook_entries " +
                    "WHERE id > ? AND constant = 0 ORDER BY id LIMIT 128",
                arrayOf(last),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    last = cursor.getLong(0)
                    if (enabled(cursor.getString(1), cursor.getString(2))) ids += last
                }
            }
            if (last == previous) break
            if (ids.isNotEmpty()) db.execSQL(
                "UPDATE lorebook_entries SET vectorized = 1 WHERE id IN (${ids.joinToString()})"
            )
        }
    }

    /** 独立世界书使用 key，角色卡使用 keys，旧的跨格式导出可能同时带有两者。 */
    private fun enabled(raw: String, stored: String): Boolean = runCatching {
        val entry = mJson.fromJson(raw, JsonObject::class.java) ?: return false
        val extensions = entry.getAsJsonObject("extensions")
            ?: mJson.fromJson(stored, JsonObject::class.java) ?: JsonObject()
        val embedded = !entry.has("key") && (entry.has("keys") || entry.has("insertion_order"))
        entry.vectorStrategy(extensions, embedded)
    }.getOrDefault(false)
}
