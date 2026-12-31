package me.kafuuneko.rpclient.libs.backup

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import android.util.Base64
import androidx.sqlite.db.SupportSQLiteDatabase
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.BLOB_KEY
import me.kafuuneko.rpclient.libs.backup.BackupArchiveFormat.TABLE_ROWS_KEY
import me.kafuuneko.rpclient.libs.room.TEXT_CHUNK_BYTES
import me.kafuuneko.rpclient.libs.room.readChunkedText
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 编解码业务结构与无损数据行，排除可重建的搜索数据并校验暂存库完整性。 */
internal object BackupDatabaseCodec {
    private const val MAX_PRUNE_ROUNDS = 8

    // 这些表都以 id 为主键，列为非空 TEXT。备份还需原始扩展，不能使用运行时空值投影。
    private val mChunkedColumns = mapOf(
        "story_chapters" to setOf("content", "continuationGuidance"),
        "lorebooks" to setOf("extensionsJson", "description"),
        "lorebook_entries" to setOf("content", "extensionsJson", "rawJson"),
    )

    /**
     * 保留 Room 所需的空表与约束定义，FTS 影子表和运行期搜索维护触发器不参与导出。
     *
     * @param db 正在导出的源数据库。
     * @return 包含数据库版本与可重建对象定义的备份结构。
     */
    fun schemaJson(db: SupportSQLiteDatabase): JSONObject {
        val objects = JSONArray()
        // 不序列化 SQLite 自建表，避免恢复时与引擎创建的结构冲突。
        db.query(
            "SELECT type, name, tbl_name, sql FROM sqlite_master " +
                "WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' " +
                "AND name NOT IN ('android_metadata', 'room_master_table') " +
                "AND tbl_name != 'room_master_table' " +
                "ORDER BY CASE type WHEN 'table' THEN 0 ELSE 1 END, name", emptyArray()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val type = cursor.getString(0)
                val name = cursor.getString(1)
                val tableName = cursor.getString(2)
                if (name != "android_metadata" && tableName != "android_metadata" &&
                    !name.startsWith("search_chunks_fts_") && !isSearchMaintenanceTrigger(
                        type,
                        name
                    )
                ) {
                    objects.put(
                        JSONObject()
                            .put("type", type)
                            .put("name", name)
                            .put("table", tableName)
                            .put("sql", cursor.getString(3))
                    )
                }
            }
        }
        return JSONObject().put("userVersion", db.version).put("objects", objects)
    }

    /**
     * 列出需要保存业务数据行的表，排除设备本地状态。
     *
     * @param db 正在导出的源数据库。
     * @return 按表名升序排列的待导出表清单。
     */
    fun tableNames(db: SupportSQLiteDatabase): List<String> {
        val result = mutableListOf<String>()
        db.query(
            "SELECT name FROM sqlite_master WHERE type='table' " +
                "AND name NOT LIKE 'sqlite_%' " +
                "AND name NOT IN ('android_metadata', 'room_master_table') ORDER BY name",
            emptyArray()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)
                // 表结构仍需完整保留，检查点和缓存的内容只属于当前设备。
                if (!isLocalOnlyDataTable(name)) {
                    result += name
                }
            }
        }
        return result
    }

    /**
     * 导出与恢复共用本机数据边界，避免将运行检查点和派生数据带到其他设备。
     * @param table 归档或 SQLite 提供的表名。
     * @return 是否属于搜索索引、图片说明缓存或智能体运行检查点。
     */
    fun isLocalOnlyDataTable(table: String): Boolean = table in setOf(
        "search_sources",
        "search_chunks",
        "search_progress",
        "search_chunks_fts",
        "image_caption_cache",
        "agent_run_checkpoints"
    ) || table.startsWith("search_chunks_fts_")

    /** 搜索维护触发器由运行时按需安装，Room 的全文索引同步触发器仍随结构恢复。 */
    private fun isSearchMaintenanceTrigger(type: String, name: String): Boolean =
        type == "trigger" && (name.startsWith("search_source_") || name.startsWith("search_meta_"))

    /**
     * 按可选条件读取原始行，保留整数、浮点数、空值和 BLOB 类型。
     * @param db 当前备份快照。
     * @param table 快照中的业务表名。
     * @param whereColumn 等值筛选列，为空时读取整表。
     * @param value 筛选列的绑定值。
     * @return 匹配的完整记录，保留原始列名。
     */
    fun readRows(
        db: SupportSQLiteDatabase,
        table: String,
        whereColumn: String? = null,
        value: Any? = null
    ): JSONArray = JSONArray().apply {
        queryRows(db, table, whereColumn, value) { put(it) }
    }

    /**
     * 逐行读取业务表，避免整表载入内存。
     * @param db 当前备份快照。
     * @param table 快照中的业务表名。
     * @param action 在游标前进前消费一条已补全的记录。
     */
    fun forEachRow(db: SupportSQLiteDatabase, table: String, action: (JSONObject) -> Unit) {
        queryRows(db, table, null, null, action)
    }

    /**
     * 两种导出入口共用同一投影与正文读取策略，所有值通过绑定参数传递。
     * @param db 当前备份快照。
     * @param table 快照中的业务表名。
     * @param whereColumn 等值筛选列，为空时读取整表。
     * @param value 筛选列的绑定值。
     * @param action 在游标前进前消费一条已补全的记录。
     */
    private fun queryRows(
        db: SupportSQLiteDatabase,
        table: String,
        whereColumn: String?,
        value: Any?,
        action: (JSONObject) -> Unit
    ) {
        val suffix = if (whereColumn == null) "" else " WHERE " + quote(whereColumn) + " = ?"
        val chunked = mChunkedColumns[table].orEmpty()
        val projection = if (chunked.isEmpty()) "*" else db.chunkedProjection(table, chunked)
        val sql = "SELECT $projection FROM " + quote(table) + suffix
        val arguments: Array<Any?> = if (whereColumn == null) emptyArray() else arrayOf(value)
        db.query(sql, arguments).use { cursor ->
            // 在同一备份快照内补全大字段，续读失败必须中止整个导出。
            if (chunked.isEmpty()) {
                while (cursor.moveToNext()) action(rowJson(cursor))
                return
            }
            val idIndex = cursor.getColumnIndexOrThrow("id")
            while (cursor.moveToNext()) {
                val row = JSONObject()
                for (index in 0 until cursor.columnCount) {
                    val name = cursor.getColumnName(index)
                    val field = if (name in chunked) {
                        val id = cursor.getLong(idIndex)
                        readChunkedText(cursor.getBlob(index)) { start ->
                            db.readTextPart(table, name, id, start)
                        }
                    } else cursorValue(cursor, index)
                    row.put(name, field)
                }
                action(row)
            }
        }
    }

    /**
     * 从实际库结构生成列清单，兼容不同版本的快照，未分块的字段保留原始类型。
     * @param table 当前快照中的表名。
     * @param chunked 此表需要按字节分块的文本列。
     * @return 保留列名和顺序的查询投影。
     */
    private fun SupportSQLiteDatabase.chunkedProjection(
        table: String,
        chunked: Set<String>
    ): String {
        val columns = query("PRAGMA table_info(${quote(table)})").use { schema ->
            buildList { while (schema.moveToNext()) add(schema.getString(1)) }
        }
        return columns.joinToString { name ->
            val column = quote(name)
            if (name in chunked) "substr(CAST($column AS BLOB), 1, $TEXT_CHUNK_BYTES) AS $column"
            else column
        }
    }

    /**
     * 续读同一主键的非空文本列，不能把记录缺失误判为文本结束。
     * @param table 归档所属的表。
     * @param column 要续读的文本列。
     * @param id 当前记录主键。
     * @param start 从一开始的字节偏移。
     * @return 下一个片段，空片段表示已到末尾。
     */
    private fun SupportSQLiteDatabase.readTextPart(
        table: String,
        column: String,
        id: Long,
        start: Int,
    ): ByteArray? {
        val sql = "SELECT substr(CAST(${quote(column)} AS BLOB), ?, $TEXT_CHUNK_BYTES) " +
            "FROM ${quote(table)} WHERE id = ?"
        return query(sql, arrayOf<Any>(start, id)).use { part ->
            check(part.moveToFirst())
            part.getBlob(0)
        }
    }

    /** 读取游标当前行，保留 SQLite 的列类型及空值。 */
    fun rowJson(cursor: Cursor): JSONObject = JSONObject().apply {
        for (index in 0 until cursor.columnCount) {
            put(cursor.getColumnName(index), cursorValue(cursor, index))
        }
    }

    /**
     * 收集功能文档携带的无损行；不把私有附件中的 JSON 当作业务记录。
     *
     * @param root 解包后的业务文档根目录。
     * @return 按表名分组的原始记录。
     */
    fun collectTableRows(root: File): Map<String, List<JSONObject>> {
        val result = linkedMapOf<String, MutableList<JSONObject>>()
        fun collect(document: JSONObject) {
            val tableRows = document.optJSONObject(TABLE_ROWS_KEY) ?: return
            val keys = tableRows.keys()
            while (keys.hasNext()) {
                val table = keys.next()
                if (isLocalOnlyDataTable(table)) continue
                val rows = tableRows.getJSONArray(table)
                val target = result.getOrPut(table) { mutableListOf() }
                rows.objects().forEach { target.add(it) }
            }
        }
        // 业务文档解析失败必须终止恢复，不能跳过记录后替换当前数据。
        root.walkTopDown()
            .filter { it.isFile && (it.extension == "json" || it.extension == "jsonl") }
            .forEach { file ->
                val path = file.relativeTo(root).invariantSeparatorsPath
                if (path.startsWith("app-data/private-files/")) return@forEach
                if (file.extension == "json") {
                    collect(JSONObject(file.readText(Charsets.UTF_8)))
                } else {
                    file.forEachLine(Charsets.UTF_8) { line ->
                        if (line.isNotBlank()) collect(JSONObject(line))
                    }
                }
            }
        return result.mapValues { it.value.toList() }
    }

    /** 根据旧版 schema 将安全文件名映射回原表名。 */
    fun readLegacyRows(snapshot: File): Map<String, List<JSONObject>> {
        val schema = JSONObject(File(snapshot, "schema.json").readText(Charsets.UTF_8))
        val objects = schema.optJSONArray("objects") ?: JSONArray()
        val result = linkedMapOf<String, MutableList<JSONObject>>()
        File(snapshot, "tables").listFiles().orEmpty()
            .filter { it.isFile && it.extension == "jsonl" }.forEach { file ->
                val table = tableNameForFile(objects, file.nameWithoutExtension)
                if (table == "android_metadata"
                    || table == "room_master_table"
                    || isLocalOnlyDataTable(table)
                ) return@forEach
                file.forEachLine(Charsets.UTF_8) { line ->
                    if (line.isNotBlank()) result.getOrPut(table) { mutableListOf() }
                        .add(JSONObject(line))
                }
            }
        return result.mapValues { it.value.toList() }
    }

    /**
     * 重建暂存数据库，导入原始行后恢复索引、触发器并验证外键。
     *
     * @param schema 备份中的数据库版本与对象定义。
     * @param tableRows 按表名分组的备份数据行。
     * @param destination 暂存库路径，已有文件会被删除。
     * @param onPruned 提供回调时允许清理可裁剪的孤立记录，并通过回调报告清理结果。
     * @throws IllegalStateException 备份缺少对象清单或包含不支持的对象类型。
     * @throws IllegalArgumentException 对象定义与类型不符、数据表未知或重建后的完整性校验失败。
     */
    fun reconstructDatabase(
        schema: JSONObject,
        tableRows: Map<String, List<JSONObject>>,
        destination: File,
        onPruned: ((String) -> Unit)? = null
    ) {
        val objects = schema.optJSONArray("objects") ?: error("Database schema is invalid.")
        objects.objects().forEach { item ->
            val type = item.getString("type")
            val prefix = when (type) {
                "table" -> Regex("(?is)^CREATE\\s+(?:VIRTUAL\\s+)?TABLE\\s+")
                "index" -> Regex("(?is)^CREATE\\s+(?:UNIQUE\\s+)?INDEX\\s+")
                "trigger" -> Regex("(?is)^CREATE\\s+TRIGGER\\s+")
                "view" -> Regex("(?is)^CREATE\\s+VIEW\\s+")
                else -> error("Unsupported schema object type")
            }
            require(
                prefix.containsMatchIn(
                    item.getString("sql").trim()
                )
            ) { "Invalid schema definition" }
        }
        val allowedTables = mutableSetOf<String>()
        for (index in 0 until objects.length()) {
            val item = objects.getJSONObject(index)
            if (item.optString("type") == "table" && item.optString("name") != "android_metadata" &&
                item.optString("name") != "room_master_table"
            ) {
                allowedTables.add(item.optString("name"))
            }
        }
        val unknownTable = tableRows.keys.firstOrNull {
            it != "room_master_table" && it !in allowedTables
        }
        require(unknownTable == null) { "Backup contains rows for an unknown table: " + unknownTable }
        destination.parentFile?.mkdirs()
        if (destination.exists()) destination.delete()
        val db = SQLiteDatabase.openOrCreateDatabase(destination, null)
        try {
            db.execSQL("PRAGMA foreign_keys=OFF")
            for (index in 0 until objects.length()) {
                val item = objects.getJSONObject(index)
                if (item.optString("type") != "table") continue
                val name = item.optString("name")
                // android_metadata 由 Android 打开数据库时创建，不从归档重复创建。
                if (name != "android_metadata" && name != "room_master_table" &&
                    !name.startsWith("search_chunks_fts_") &&
                    !sqliteTableExists(db, name)
                ) {
                    db.execSQL(item.getString("sql"))
                }
            }
            db.beginTransaction()
            try {
                tableRows.forEach { (table, rows) ->
                    if (table != "room_master_table" && !isLocalOnlyDataTable(table)) {
                        insertRows(db, table, rows)
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // 搜索数据保持为空，普通约束与 Room 的 FTS 同步结构按 schema 正常创建。
            for (index in 0 until objects.length()) {
                val item = objects.getJSONObject(index)
                if (item.optString("type") != "table" &&
                    item.optString("name") != "room_master_table" &&
                    item.optString("table") != "android_metadata" &&
                    item.optString("table") != "room_master_table" &&
                    !isSearchMaintenanceTrigger(item.optString("type"), item.optString("name"))
                ) {
                    db.execSQL(item.getString("sql"))
                }
            }
            db.version = schema.optInt("userVersion", 0)
            db.execSQL("PRAGMA foreign_keys=ON")
            // 手工删除父级文件后，指向它的子记录按外键语义一并移除，并写入日志。
            if (onPruned != null) pruneForeignKeyViolations(db, onPruned)
            db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                require(cursor.moveToFirst() && cursor.getString(0) == "ok") {
                    "Reconstructed database failed SQLite integrity validation."
                }
            }
            db.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                require(!cursor.moveToFirst()) {
                    "Reconstructed database contains invalid foreign-key references."
                }
            }
        } finally {
            db.close()
        }
    }

    private val mMemoryTables = setOf("memories", "memory_revisions", "memory_sources")

    /** 反复删除缺少父记录的行，直到外键检查通过；级联子记录由外键动作处理。 */
    private fun pruneForeignKeyViolations(db: SQLiteDatabase, report: (String) -> Unit) {
        // 人设绑定错误交给整体恢复校验，不能通过删除会话来修剪这类引用。
        repeat(MAX_PRUNE_ROUNDS) {
            val violations = mutableListOf<Pair<String, Long>>()
            db.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val table = cursor.getString(0)
                    val parent = cursor.getString(2)
                    require(table !in mMemoryTables && parent !in mMemoryTables) {
                        "Backup contains an invalid authoritative memory reference."
                    }
                    require(table != "user_personas" && parent != "user_personas") {
                        "Backup contains an invalid user persona reference in $table."
                    }
                    if (!cursor.isNull(1)) violations.add(cursor.getString(0) to cursor.getLong(1))
                }
            }
            if (violations.isEmpty()) return
            // 违反外键的成员行可能仍是私有记忆的有效父行，防止普通修剪级联删除权威数据。
            val memoriesBefore = memoryRowCounts(db)
            violations.forEach { (table, rowId) ->
                db.execSQL("DELETE FROM " + quote(table) + " WHERE rowid = ?", arrayOf<Any>(rowId))
            }
            require(memoryRowCounts(db) == memoriesBefore) {
                "Repairing the backup would delete authoritative memories."
            }
            report(
                "Removed " + violations.size + " row(s) whose parent record is missing, in: " +
                    violations.map { it.first }.distinct().joinToString()
            )
        }
    }

    /** 比较暂存库修剪前后的权威数据行数，旧备份可以没有记忆表。 */
    private fun memoryRowCounts(db: SQLiteDatabase): List<Long> =
        mMemoryTables.filter { sqliteTableExists(db, it) }.map { table ->
            db.rawQuery("SELECT COUNT(*) FROM " + quote(table), null).use { cursor ->
                check(cursor.moveToFirst()) { "Could not count staged memories." }
                cursor.getLong(0)
            }
        }

    /** 保留每列的 SQLite 类型，通过绑定参数写入业务行。 */
    private fun insertRows(db: SQLiteDatabase, table: String, rows: List<JSONObject>) {
        // 列名来自归档，必须引用为标识符；值统一绑定，不能拼入 SQL。
        rows.forEach { row ->
            val columns = mutableListOf<String>()
            val values = mutableListOf<Any?>()
            val keys = row.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                columns.add(key)
                values.add(jsonValue(row.get(key)))
            }
            if (columns.isNotEmpty()) {
                val sql = "INSERT INTO " + quote(table) + " (" +
                    columns.joinToString(",") { quote(it) } + ") VALUES (" +
                    columns.joinToString(",") { "?" } + ")"
                val statement = db.compileStatement(sql)
                try {
                    values.forEachIndexed { index, value -> bind(statement, index + 1, value) }
                    statement.executeInsert()
                } finally {
                    statement.close()
                }
            }
        }
    }

    private fun tableNameForFile(objects: JSONArray, safeName: String): String {
        for (index in 0 until objects.length()) {
            val item = objects.getJSONObject(index)
            if (item.optString("type") == "table" && safeTableName(item.optString("name")) == safeName) {
                return item.optString("name")
            }
        }
        error("Archive references an unknown database table: " + safeName)
    }

    private fun sqliteTableExists(db: SQLiteDatabase, table: String): Boolean {
        db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(table))
            .use {
                return it.moveToFirst()
            }
    }

    private fun cursorValue(cursor: Cursor, index: Int): Any? = when (cursor.getType(index)) {
        Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
        Cursor.FIELD_TYPE_STRING -> cursor.getString(index)
        Cursor.FIELD_TYPE_BLOB -> JSONObject().put(
            BLOB_KEY,
            Base64.encodeToString(cursor.getBlob(index), Base64.NO_WRAP)
        )

        else -> JSONObject.NULL
    }

    private fun jsonValue(value: Any?): Any? {
        if (value == null || value === JSONObject.NULL) return null
        if (value is JSONObject && value.has(BLOB_KEY)) return Base64.decode(
            value.getString(
                BLOB_KEY
            ), Base64.DEFAULT
        )
        return value
    }

    private fun bind(statement: SQLiteStatement, index: Int, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> statement.bindNull(index)
            is ByteArray -> statement.bindBlob(index, value)
            is Boolean -> statement.bindLong(index, if (value) 1 else 0)
            is Int -> statement.bindLong(index, value.toLong())
            is Long -> statement.bindLong(index, value)
            is Double -> statement.bindDouble(index, value)
            is Float -> statement.bindDouble(index, value.toDouble())
            else -> statement.bindString(index, value.toString())
        }
    }

    private fun safeTableName(name: String) = name.replace(Regex("[^A-Za-z0-9_.-]"), "_")

    private fun quote(value: String) = "\"" + value.replace("\"", "\"\"") + "\""
}
