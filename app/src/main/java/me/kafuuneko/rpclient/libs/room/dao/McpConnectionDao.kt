package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import me.kafuuneko.rpclient.libs.room.entity.McpConnection

/** MCP 连接索引，密钥及工具目录由本机仓库管理。 */
@Dao
interface McpConnectionDao {
    /**
     * 读取用于管理与注册的连接列表。
     *
     * @return 本机保存的 MCP 服务器记录。
     */
    @Query("SELECT * FROM mcp_connections ORDER BY name, id")
    suspend fun all(): List<McpConnection>

    /**
     * 读取当前修订，用于派发前复核。
     *
     * @param id 服务器连接标识。
     * @return 对应的服务器记录，未配置时为空。
     */
    @Query("SELECT * FROM mcp_connections WHERE id = :id")
    suspend fun find(id: String): McpConnection?

    /**
     * 原子替换当前配置。
     *
     * @param row 目标服务器的持久化记录。
     */
    @Upsert
    suspend fun save(row: McpConnection)

    /**
     * 撤销连接及其全部工具。
     *
     * @param id 服务器连接标识。
     */
    @Query("DELETE FROM mcp_connections WHERE id = :id")
    suspend fun delete(id: String)
}
