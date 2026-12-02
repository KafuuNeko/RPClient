package me.kafuuneko.rpclient.libs.memory

import androidx.sqlite.db.SupportSQLiteDatabase
import java.security.MessageDigest

/** 暂存库的记忆收尾器。外键由 SQLite 校验，仓库负责校验宿主与修订归属。 */
object MemoryRestoreValidator {
    /**
     * 验证宿主身份和当前修订，撤回原文已被玩家编辑的来源。
     * @param db 已通过 Room 结构验证的暂存主库
     * @param onInvalidated 仅在有证据失效时通知恢复报告
     */
    fun validate(db: SupportSQLiteDatabase, onInvalidated: (Int) -> Unit = {}) {
        db.beginTransaction()
        try {
            // 外键能验证所有者存在，但不能表达互斥宿主列与槽位身份。
            reject(
                db, """SELECT 1 FROM memories m WHERE
                (characterId IS NOT NULL) + (chatSessionId IS NOT NULL) + (groupSessionId IS NOT NULL) != 1
                OR scope NOT IN ('Character', 'Chat', 'Group')
                OR ownerKey IS NOT CASE scope WHEN 'Character' THEN 'character:' || characterId
                    WHEN 'Chat' THEN 'chat:' || chatSessionId WHEN 'Group' THEN 'group:' || groupSessionId END
                OR slotKey != COALESCE(personaId, 0) || '/' || COALESCE(privateCharacterId, 0)
                OR (characterId IS NOT NULL AND (privateCharacterId IS NOT NULL OR overrideCharacterMemoryId IS NOT NULL))
                OR (chatSessionId IS NOT NULL AND privateCharacterId IS NOT NULL AND privateCharacterId IS NOT
                    (SELECT characterId FROM chat_sessions WHERE id = m.chatSessionId))
                OR NOT EXISTS (SELECT 1 FROM memory_revisions r WHERE r.entryId = m.id
                    AND r.revision = m.currentRevision AND r.body = m.body AND r.kind = m.kind AND r.status = m.status
                    AND r.importance = m.importance AND r.pinned = m.pinned AND r.snapshotPersonaId IS m.personaId
                    AND r.snapshotPrivateCharacterId IS m.privateCharacterId)"""
            )
            reject(
                db,
                """SELECT 1 FROM memories m JOIN memories base ON base.id = m.overrideCharacterMemoryId
                WHERE base.characterId IS NULL OR base.subjectKey != m.subjectKey OR base.factKey != m.factKey
                OR (base.personaId IS NOT NULL AND base.personaId IS NOT m.personaId)
                OR base.characterId IS NOT COALESCE(m.privateCharacterId,
                    (SELECT characterId FROM chat_sessions WHERE id = m.chatSessionId))"""
            )
            reject(
                db, """SELECT 1 FROM memory_sources WHERE valid NOT IN (0, 1)
                OR sourceKind NOT IN ('ChatMessage','ChatSummary','GroupMessage','GroupSummary','External','UserEdit','PromotedSnapshot')
                OR (chatMessageId IS NOT NULL) != (sourceKind IN ('ChatMessage','ChatSummary'))
                OR (groupMessageId IS NOT NULL) != (sourceKind = 'GroupMessage')
                OR (groupSummaryId IS NOT NULL) != (sourceKind = 'GroupSummary')"""
            )
            reject(
                db,
                """SELECT 1 FROM memory_revisions WHERE kind NOT IN ('fact','event','preference','promise','relationship','clue')
                OR status NOT IN ('Active','Disputed','Invalidated') OR importance NOT BETWEEN 0 AND 100
                OR revision < 1 OR pinned NOT IN (0, 1) OR length(trim(body)) = 0"""
            )
            // 消息主键只在各自的表内唯一，分别检查三类本地来源的真实归属。
            val changed = checkMessages(db, "chat_messages", "chatMessageId", single = true) +
                checkMessages(db, "group_chat_messages", "groupMessageId", single = false) +
                checkMessages(db, "group_chat_summaries", "groupSummaryId", single = false)
            db.setTransactionSuccessful()
            if (changed > 0) onInvalidated(changed)
        } finally {
            db.endTransaction()
        }
    }

    /** 指纹变动仅撤回对应证据；没有其余有效来源的当前事实转为待核验。 */
    private fun checkMessages(
        db: SupportSQLiteDatabase,
        table: String,
        column: String,
        single: Boolean
    ): Int {
        val owner = if (single) "m.chatSessionId" else "m.groupSessionId"
        val membership =
            if (single) "chat_sessions c WHERE c.id" else "group_chat_members c WHERE c.sessionId"
        val from = """FROM memory_sources s JOIN $table msg ON msg.id = s.$column
            JOIN memory_revisions r ON r.id = s.revisionId JOIN memories m ON m.id = r.entryId"""
        reject(
            db, """SELECT 1 $from WHERE s.valid = 1 AND $owner IS NOT msg.sessionId AND
            (m.characterId IS NULL OR NOT EXISTS
            (SELECT 1 FROM $membership = msg.sessionId AND c.characterId = m.characterId))"""
        )
        // 先关闭游标再修改来源，避免同一连接边遍历边更新造成跳行。
        val stale = mutableListOf<Pair<Long, Long>>()
        db.query("SELECT s.id, r.id, s.fingerprint, msg.content $from WHERE s.valid = 1")
            .use { rows ->
                while (rows.moveToNext()) {
                    if (rows.getString(2) != fingerprint(rows.getString(3))) stale += rows.getLong(0) to rows.getLong(
                        1
                    )
                }
            }
        stale.forEach { (id, _) ->
            db.execSQL(
                "UPDATE memory_sources SET valid = 0, quote = '', fingerprint = '', rangeStart = NULL, rangeEnd = NULL WHERE id = ?",
                arrayOf(id)
            )
        }
        // 同一版有多份证据时，保留仍有依据的记忆。
        stale.map { it.second }.distinct().forEach { revision ->
            db.execSQL(
                """UPDATE memory_revisions SET status = 'Disputed' WHERE id = ? AND status = 'Active'
                AND NOT EXISTS (SELECT 1 FROM memory_sources WHERE revisionId = ? AND valid = 1)""",
                arrayOf(revision, revision)
            )
            db.execSQL(
                """UPDATE memories SET status = 'Disputed' WHERE EXISTS (SELECT 1 FROM memory_revisions r
                WHERE r.id = ? AND r.entryId = memories.id AND r.revision = memories.currentRevision AND r.status = 'Disputed')""",
                arrayOf(revision)
            )
        }
        return stale.size
    }

    private fun reject(db: SupportSQLiteDatabase, query: String) {
        db.query("$query LIMIT 1")
            .use { require(!it.moveToFirst()) { "Invalid memory identity or revision" } }
    }

    /**
     * 计算消息正文 SHA-256 指纹，只用于本地一致性检查，不把正文写入诊断日志。
     *
     * @param body 原始消息或摘要正文
     * @return 小写十六进制编码的 SHA-256 指纹串
     */
    fun fingerprint(body: String): String =
        MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

}
