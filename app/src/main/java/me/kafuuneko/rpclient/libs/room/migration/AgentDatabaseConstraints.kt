package me.kafuuneko.rpclient.libs.room.migration

import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Agent 消息删除同步清理与历史变更时钟。
 * - 删除单聊或群聊消息时同步清理其关联运行。
 * - 普通消息编辑同样推进历史版本，避免 Agent 使用过期上下文提交。
 */
object AgentDatabaseConstraints : RoomDatabase.Callback() {
    /** 新建数据库时安装消息触发器。 */
    override fun onCreate(db: SupportSQLiteDatabase) = install(db)

    /** 打开已有库时同步消息触发器。 */
    override fun onOpen(db: SupportSQLiteDatabase) = install(db)

    /** 安装固定表名的幂等触发器，不接收用户可控 SQL 标识符。 */
    fun install(db: SupportSQLiteDatabase) {
        // 旧开发库沿用同一版本，打开时卸载已由运行仓库和恢复入口承担的写入校验。
        listOf("policy", "run", "invocation").forEach { name ->
            listOf("insert", "update").forEach { action ->
                db.execSQL("DROP TRIGGER IF EXISTS agent_${name}_$action")
            }
        }
        installHistoryClock(db, "chat", "single/")
        installHistoryClock(db, "group_chat", "group/")
    }

    private fun installHistoryClock(db: SupportSQLiteDatabase, family: String, prefix: String) {
        // 物理删除正文时同步移除其任务卡与调用索引，不能把旧消息 ID 关联到后续导入的正文。
        db.execSQL(
            """
            CREATE TRIGGER IF NOT EXISTS agent_${family}_message_delete
            AFTER DELETE ON ${family}_messages
            BEGIN DELETE FROM agent_runs WHERE messageId = OLD.id
                AND conversationKey = '$prefix' || OLD.sessionId; END
        """.trimIndent()
        )
        // 更新消息时同时失效旧归属和新归属；普通路径无需读取或初始化 Agent 策略。
        listOf("INSERT", "UPDATE", "DELETE").forEach { action ->
            val owners = when (action) {
                "INSERT" -> "'$prefix' || NEW.sessionId"
                "DELETE" -> "'$prefix' || OLD.sessionId"
                else -> "'$prefix' || NEW.sessionId, '$prefix' || OLD.sessionId"
            }
            db.execSQL(
                """
                CREATE TRIGGER IF NOT EXISTS agent_${family}_history_${action.lowercase()}
                AFTER $action ON ${family}_messages
                BEGIN UPDATE conversation_agent_states SET historyVersion = historyVersion + 1
                WHERE conversationKey IN ($owners); END
            """.trimIndent()
            )
        }
    }
}
