package me.kafuuneko.rpclient.libs.agent.model

import androidx.sqlite.db.SupportSQLiteDatabase
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRestoreValidator

/**
 * 整库恢复前验证 Agent 元数据及剧情快照。
 * - 不依赖未导出的协议载荷及凭据；恢复时保留摘要但撤销执行资格。
 * - 所有检查先于在线库替换，异常信息仅使用固定诊断文本。
 */
object AgentRestoreValidator {
    /** 校验跨表身份、状态边界和快照；不修改库，供迁移及集成测试复用。 */
    fun validate(db: SupportSQLiteDatabase) {
        db.query("PRAGMA foreign_key_check")
            .use { require(!it.moveToFirst()) { "Invalid agent foreign keys" } }
        // Room 的外键不能表达二选一所有者及运行内的调用归属。
        rejectRows(
            db, """
            SELECT 1 FROM conversation_agent_states WHERE
            NOT ((chatId IS NOT NULL AND groupId IS NULL AND conversationKey = 'single/' || chatId)
            OR (groupId IS NOT NULL AND chatId IS NULL AND conversationKey = 'group/' || groupId))
            OR historyVersion < 0 OR executionEpoch < 0
        """.trimIndent()
        )
        rejectRows(
            db, """
            SELECT 1 FROM agent_policy WHERE id <= 0 OR
            memoryReadOnly NOT IN (0, 1) OR autoPromoteMemory NOT IN (0, 1) OR maxToolRounds <= 0 OR maxToolCalls <= 0
            OR maxModelRequests <= 0 OR maxTotalTokens <= 0 OR toolTimeoutMillis <= 0 OR maxActiveMillis <= 0
            OR compactionWatermarkPercent NOT BETWEEN 1 AND 100 OR maxGroupModelRequests <= 0
            OR maxGroupTotalTokens <= 0 OR maxAutoBatches <= 0 OR maxGroupActiveMillis <= 0
        """.trimIndent()
        )
        db.query("SELECT name, toolOverridesJson FROM agent_policy").use { rows ->
            while (rows.moveToNext()) {
                require(AgentPolicyValidator.validName(rows.getString(0))) { "Invalid agent policy name" }
                AgentPolicyValidator.toolOverrides(rows.getString(1))
            }
        }
        rejectRows(db, invalidRuns)
        validateScenes(db)
        ToolConfigRestoreValidator.validate(db)
    }

    /** 校验成功后撤销不可恢复的运行引用，整库备份不会携带本机检查点。 */
    fun prepareForRestore(db: SupportSQLiteDatabase) {
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM agent_runs WHERE id IN ($invalidRuns)")
            validate(db)
            // 不将未备份的协议历史当作可续接状态，防止恢复后重发副作用。
            db.execSQL("UPDATE agent_runs SET state = 'Interrupted', activeConversationKey = NULL WHERE activeConversationKey IS NOT NULL")
            db.execSQL("UPDATE agent_runs SET checkpointKey = NULL, checkpointDigest = NULL, expiresAt = NULL")
            db.execSQL("UPDATE tool_invocations SET state = 'UnknownOutcome' WHERE state = 'Dispatching'")
            db.execSQL("UPDATE tool_invocations SET state = 'Failed' WHERE state IN ('Prepared', 'AwaitingUser')")
            db.execSQL("UPDATE tool_invocations SET checkpointKey = NULL, resultDigest = NULL")
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** 以运行作为清理单位，避免部分损坏的步骤或调用残留为可用的历史记录。 */
    private val invalidRuns = """
            SELECT r.id FROM agent_runs r JOIN conversation_agent_states p USING (conversationKey)
            WHERE r.messageId IS NOT NULL AND
            ((p.chatId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM chat_messages m WHERE m.id = r.messageId AND m.sessionId = p.chatId AND m.source = 'Char'))
            OR (p.groupId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM group_chat_messages m WHERE m.id = r.messageId AND m.sessionId = p.groupId AND m.source = 'Character')))
            UNION
            SELECT id FROM agent_runs WHERE state NOT IN
            ('Preparing','RequestingModel','ExecutingTools','WaitingForUser','Committing','Cancelling','Completed','Failed','Cancelled','Interrupted','Expired')
            OR (state IN ('Completed','Failed','Cancelled','Interrupted','Expired') AND activeConversationKey IS NOT NULL)
            OR (state NOT IN ('Completed','Failed','Cancelled','Interrupted','Expired')
                AND (activeConversationKey IS NULL OR activeConversationKey != conversationKey))
            OR historyVersion < 0 OR executionEpoch < 0 OR activeMillis < 0
            OR toolRounds < 0 OR toolCalls < 0 OR modelRequests < 0 OR totalTokens < 0
            OR untrustedExternalOutput NOT IN (0, 1)
            UNION
            SELECT runId FROM agent_steps WHERE ordinal < 0 OR kind NOT IN ('Model','Tools','Compaction')
            OR estimatedTokens < 0 OR actualTokens < 0
            UNION
            SELECT i.runId FROM tool_invocations i JOIN agent_steps s ON s.id = i.stepId
            WHERE i.runId != s.runId OR i.ordinal < 0 OR i.contractVersion < 1
            OR i.state NOT IN ('Prepared','Dispatching','AwaitingUser','Completed','Failed','UnknownOutcome')
            OR i.writeDisposition NOT IN ('Proposed','Committed')
            UNION
            SELECT runId FROM tool_invocations WHERE proposalOutcome IS NOT NULL AND
            (writeDisposition IS NOT 'Proposed' OR proposalOutcome NOT IN ('Applied','EvidenceRejected','PolicyRejected','Conflict'))
            UNION
            SELECT runId FROM tool_invocations WHERE length(id) != 64 OR id GLOB '*[^a-f0-9]*'
            OR length(definitionDigest) != 64 OR definitionDigest GLOB '*[^a-f0-9]*'
            OR length(argumentsDigest) != 64 OR argumentsDigest GLOB '*[^a-f0-9]*'
            OR length(displaySummary) > 240 OR (toolId NOT IN ('roll_dice','calculate','update_scene_state') AND displaySummary IS NOT NULL)
        """.trimIndent()

    private fun validateScenes(db: SupportSQLiteDatabase) {
        // 核验修订记录关联的生效消息仍属于同一会话，防止跨会话脏引用。
        rejectRows(
            db, """
            SELECT 1 FROM scene_state_revisions r JOIN conversation_agent_states p USING (conversationKey)
            WHERE r.revision <= 0 OR r.effectiveAfterMessageId < 0 OR (r.effectiveAfterMessageId > 0 AND
            ((p.chatId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM chat_messages m WHERE m.id = r.effectiveAfterMessageId AND m.sessionId = p.chatId))
            OR (p.groupId IS NOT NULL AND NOT EXISTS (SELECT 1 FROM group_chat_messages m WHERE m.id = r.effectiveAfterMessageId AND m.sessionId = p.groupId))))
        """.trimIndent()
        )
        rejectRows(
            db,
            "SELECT 1 FROM scene_state_revisions WHERE undoRevision < -1 OR undoRevision >= revision"
        )
        // 核验当前剧情快照与最新修订号一致，并校验全部快照 JSON 结构合法。
        rejectRows(
            db, """
            SELECT 1 FROM scene_states s WHERE s.revision < 0 OR (s.revision = 0 AND s.stateJson != '{}')
            OR (s.revision > 0 AND NOT EXISTS (SELECT 1 FROM scene_state_revisions r
                WHERE r.conversationKey = s.conversationKey AND r.revision = s.revision AND r.stateJson = s.stateJson))
        """.trimIndent()
        )
        rejectRows(
            db, """
            SELECT 1 FROM scene_state_revisions r JOIN scene_states s USING (conversationKey)
            WHERE r.revision > s.revision
        """.trimIndent()
        )
        listOf("scene_states", "scene_state_revisions").forEach { table ->
            db.query("SELECT stateJson FROM $table").use { rows ->
                while (rows.moveToNext()) SceneStateCodec.normalize(rows.getString(0))
            }
        }
    }

    private fun rejectRows(db: SupportSQLiteDatabase, sql: String) {
        db.query(sql).use { require(!it.moveToFirst()) { "Invalid agent backup metadata" } }
    }
}
