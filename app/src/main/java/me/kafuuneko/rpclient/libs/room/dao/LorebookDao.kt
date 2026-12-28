package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.TEXT_CHUNK_BYTES
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.readChunkedText

/** 世界书主体的基础访问接口；条目及角色绑定的一致性由 LorebookRepository 维护。 */
@Dao
abstract class LorebookDao : MutableDao<Lorebook> {
    /**
     * 列表和触发逻辑仅读取策略，不允许用该结果覆盖书籍详情。
     * @return 按主键倒序的只读书目，描述和扩展使用占位值。
     */
    @Query("$BOOK_FIELDS FROM lorebooks ORDER BY id DESC")
    abstract suspend fun getRuntimeBooks(): List<Lorebook>

    /**
     * 按书检查策略，不加载描述和第三方扩展。
     * @param id 世界书主键。
     * @return 不含描述和扩展的策略，记录不存在时返回空。
     */
    @Query("$BOOK_FIELDS FROM lorebooks WHERE id = :id")
    abstract suspend fun getRuntimeBook(id: Long): Lorebook?

    /**
     * 按主键倒序读取完整书籍，包含导入时保留的未知字段。
     * @return 完整书籍列表，不含条目。
     */
    @Transaction
    open suspend fun getAllLorebooks(): List<Lorebook> = bookRows().map { it.complete() }

    /**
     * 编辑及导出在同一事务内取回书籍原始扩展。
     * @param id 世界书主键。
     * @return 可用于保存的完整书籍，记录不存在时返回空。
     */
    @Transaction
    open suspend fun getLorebookById(id: Long): Lorebook? = bookRow(id)?.complete()

    /**
     * 读取书目及各列首块，完整内容由事务方法补齐。
     * @return 按主键倒序的书籍及描述和扩展的字节首块。
     */
    @Query("$BOOK_SELECT ORDER BY id DESC")
    protected abstract suspend fun bookRows(): List<BookRow>

    /**
     * 按主键固定书籍元数据及扩展的首块。
     * @param id 世界书主键。
     * @return 待补全的书籍，记录不存在时返回空。
     */
    @Query("$BOOK_SELECT WHERE id = :id")
    protected abstract suspend fun bookRow(id: Long): BookRow?

    /**
     * 在调用方的读取事务中续读兼容扩展。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(extensionsJson AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM lorebooks WHERE id = :id")
    protected abstract fun extensionsPart(id: Long, start: Int): ByteArray?

    /**
     * 在调用方的读取事务中续读书籍描述。
     * @param id 当前记录主键。
     * @param start SQLite 字节起点，从一开始。
     * @return 未解码的切片，到达末尾时为空。
     */
    @Query("SELECT substr(CAST(description AS BLOB), :start, $TEXT_CHUNK_BYTES) FROM lorebooks WHERE id = :id")
    protected abstract fun descriptionPart(id: Long, start: Int): ByteArray?

    protected class BookRow(
        @Embedded val book: Lorebook,
        val descriptionBytes: ByteArray?,
        val extensionsBytes: ByteArray?,
    )

    private fun BookRow.complete() = book.copy(
        description = readChunkedText(descriptionBytes) { descriptionPart(book.id, it) },
        extensionsJson = readChunkedText(extensionsBytes) { extensionsPart(book.id, it) },
    )

    /**
     * 修改世界书名称。
     *
     * @param id 世界书 id。
     * @param name 新的世界书名称。
     */
    @Query("UPDATE lorebooks SET name = :name WHERE id = :id")
    abstract suspend fun updateLorebookName(id: Long, name: String)

    /**
     * 根据世界书 id 删除世界书。
     *
     * @param id 世界书 id。
     */
    @Query("DELETE FROM lorebooks WHERE id = :id")
    abstract suspend fun deleteLorebookById(id: Long)
}

private const val BOOK_FIELDS = """
    SELECT id, name, scanDepth, tokenBudget, recursiveScanning, vectorEnabled, vectorThreshold,
           vectorLimit, '' AS description, '{}' AS extensionsJson
"""

private const val BOOK_SELECT = """
    $BOOK_FIELDS,
    substr(CAST(description AS BLOB), 1, $TEXT_CHUNK_BYTES) AS descriptionBytes,
    substr(CAST(extensionsJson AS BLOB), 1, $TEXT_CHUNK_BYTES) AS extensionsBytes
    FROM lorebooks
"""
