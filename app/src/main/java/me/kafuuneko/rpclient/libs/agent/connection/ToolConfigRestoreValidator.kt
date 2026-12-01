package me.kafuuneko.rpclient.libs.agent.connection

import androidx.sqlite.db.SupportSQLiteDatabase
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition

/**
 * 整库替换前的 HTTP 配置校验边界。
 * - 与编辑器共享连接、工具、绑定关系和内置覆盖的完整契约校验。
 * - 只检查暂存数据库，不读取或恢复本机凭据正文。
 */
object ToolConfigRestoreValidator {
    /**
     * 与编辑器共享完整契约校验，非法 URL、明文认证、不兼容绑定或未知参数覆写均直接阻断恢复。
     *
     * @param db 替换在线库之前的暂存数据库。
     */
    fun validate(db: SupportSQLiteDatabase) {
        // 先校验并索引连接方法，供后续工具绑定兼容性校验复用。
        val connectionMethods = mutableMapOf<String, String>()
        db.query("SELECT id, name, enabled, configJson FROM tool_connections").use { rows ->
            while (rows.moveToNext()) {
                val enabled = rows.getInt(2)
                require(enabled in 0..1) { "Invalid HTTP connection metadata" }
                val row = ToolConnection(
                    id = rows.getString(0),
                    name = rows.getString(1),
                    configJson = rows.getString(3),
                    enabled = enabled == 1,
                )
                val (_, config) = ToolConfigCodec.checkedConnection(row)
                connectionMethods[row.id] = config.method
            }
        }
        // 外键由 Room 和 foreign_key_check 校验；这里验证可执行契约、内置名称冲突与参数绑定兼容性。
        val catalog = BuiltinToolRegistrations.catalog
        db.query("SELECT id, name, description, parametersJson, mappingJson, connectionId, kind, enabled FROM tool_definitions")
            .use { rows ->
                while (rows.moveToNext()) {
                    val enabled = rows.getInt(7)
                    require(enabled in 0..1) { "Invalid HTTP tool metadata" }
                    val row = ToolDefinition(
                        id = rows.getString(0),
                        name = rows.getString(1),
                        description = rows.getString(2),
                        parametersJson = rows.getString(3),
                        mappingJson = rows.getString(4),
                        connectionId = if (rows.isNull(5)) null else rows.getString(5),
                        kind = rows.getString(6),
                        enabled = enabled == 1,
                    )
                    val checked = ToolConfigCodec.checkedTool(row, catalog.reservedNames)
                    ToolConfigCodec.validateBindings(
                        checked.schema,
                        checked.mapping,
                        row.connectionId?.let(connectionMethods::get)
                    )
                }
            }
        // 按内置工具真实参数 Schema 完整校验稀疏覆盖，防止恢复后运行期加载崩溃。
        db.query("SELECT toolId, configJson FROM builtin_tool_overrides").use { rows ->
            while (rows.moveToNext()) {
                val toolId = rows.getString(0)
                val specification =
                    requireNotNull(catalog.find(toolId)) { "Unknown built-in tool override" }.specification
                BuiltinToolOverrideCodec.validateForSchema(
                    id = toolId,
                    schema = specification.prompt.parameters,
                    editableDefaults = specification.editableDefaults,
                    value = ToolConfigCodec.parse(rows.getString(1)),
                )
            }
        }
    }
}
