package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 可备份的 MCP 服务器连接索引。
 * - 完整 URL（含查询参数）、认证凭据与目录快照留在设备私有目录。
 * - 仅保存展示用脱敏地址、传输方式与局域网标记，真实网络放行仍以本机密文绑定为准。
 */
@Entity(tableName = "mcp_connections")
data class McpConnection(
    @PrimaryKey val id: String,
    val name: String,
    val host: String,
    val enabled: Boolean,
    val credentialRef: String?,
    @ColumnInfo(defaultValue = "''") val displayUrl: String = "",
    @ColumnInfo(defaultValue = "'streamable_http'") val transport: String = "streamable_http",
    @ColumnInfo(defaultValue = "0") val allowLocal: Boolean = false,
)
