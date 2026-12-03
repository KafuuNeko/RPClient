package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import me.kafuuneko.rpclient.libs.room.entity.McpConnection

/** MCP 连接索引，密钥及工具目录由本机仓库管理。 */
@Dao
interface McpConnectionDao {
    /** 读取用于管理与注册的连接列表。 */
    @Query("SELECT * FROM mcp_connections ORDER BY name, id")
    suspend fun all(): List<McpConnection>

    /** 读取当前修订，用于派发前复核。 */
    @Query("SELECT * FROM mcp_connections WHERE id = :id")
    suspend fun find(id: String): McpConnection?

    /** 原子替换当前配置。 */
    @Upsert
    suspend fun save(row: McpConnection)

    /** 撤销连接及其全部工具。 */
    @Query("DELETE FROM mcp_connections WHERE id = :id")
    suspend fun delete(id: String)
}
