package me.kafuuneko.rpclient.libs.room.migration

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** 主库和暂存恢复库共用同一条显式迁移链。 */
val appMigrations = arrayOf<Migration>(PersonaSchemaMigration, RegexGroupMigration)

/** 将发布版角色归属转换为普通组。Room 在同一事务中验证完整 v7 结构。 */
object RegexGroupMigration : Migration(6, 7) {
    /**
     * 将旧脚本归组后补齐同一发布版本的业务表，任一校验失败时回滚整个迁移。
     *
     * @param db 当前升级事务中的数据库。
     */
    override fun migrate(db: SupportSQLiteDatabase) {
        check(db.count("PRAGMA foreign_key_check(regex_scripts)") == 0)
        val grants = db.count("SELECT characterId FROM regex_character_authorizations")
        createGroups(db)
        copyEntries(db)
        check(db.count("SELECT characterId FROM regex_character_authorizations") == grants)
        addBusinessColumns(db)
        createToolsAndMemory(db)
        WorldBookVectorMigration().onPostMigrate(db)
        check(db.count("PRAGMA foreign_key_check") == 0)
    }

    private fun SupportSQLiteDatabase.count(sql: String) = query(sql).use { it.count }

    /**
     * 为发布版中持有脚本的每个角色创建独立分组，以角色主键保留同名角色的归属。
     * @param db 当前升级事务，后续迁移脚本时复用已写入的角色绑定。
     */
    private fun createGroups(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE regex_groups (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, name TEXT NOT NULL, sortOrder INTEGER NOT NULL, revision INTEGER NOT NULL DEFAULT 1)")
        // 直接给父表加可空外键，避免重建时级联删除聊天记录。
        for (table in listOf("character", "prompt_presets")) {
            db.execSQL("ALTER TABLE $table ADD COLUMN regexGroupId INTEGER DEFAULT NULL REFERENCES regex_groups(id) ON DELETE SET NULL")
            db.execSQL("CREATE INDEX index_${table}_regexGroupId ON $table(regexGroupId)")
        }
        for (table in listOf("chat_sessions", "group_chat_sessions", "stories")) {
            db.execSQL("ALTER TABLE $table ADD COLUMN enabledRegexGroupIds TEXT NOT NULL DEFAULT '[]'")
        }
        db.execSQL("ALTER TABLE stories ADD COLUMN regexEnabled INTEGER NOT NULL DEFAULT 0")

        // 角色指针本身就是迁移映射，同名角色也各自获得独立组。
        db.query("SELECT id, name FROM character WHERE id IN (SELECT characterId FROM regex_scripts) ORDER BY id")
            .use { cursor ->
                val insert =
                    db.compileStatement("INSERT INTO regex_groups(name,sortOrder) VALUES (?,?)")
                insert.use {
                    while (cursor.moveToNext()) {
                        val id = cursor.getLong(0)
                        insert.bindString(1, cursor.getString(1).trim().ifEmpty { "#$id" })
                        insert.bindLong(2, cursor.position.toLong())
                        val group = insert.executeInsert()
                        check(group > 0)
                        db.execSQL(
                            "UPDATE character SET regexGroupId=? WHERE id=?",
                            arrayOf(group, id)
                        )
                    }
                }
            }
    }

    /**
     * 将发布版脚本迁入按组存储的新表。
     * - 保留原有行号和顺序，仅空角色标识归入全局组。
     * - 逐行核验归属后再移除旧表，映射缺失时由迁移事务回滚。
     * @param db 当前迁移事务使用的数据库。
     */
    private fun copyEntries(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE regex_entries (
                rowId INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, groupId INTEGER NOT NULL,
                scriptId TEXT NOT NULL, sortOrder INTEGER NOT NULL, scriptName TEXT NOT NULL,
                findRegex TEXT NOT NULL, replaceString TEXT NOT NULL, trimStringsJson TEXT NOT NULL,
                placementJson TEXT NOT NULL, disabled INTEGER NOT NULL, markdownOnly INTEGER NOT NULL,
                promptOnly INTEGER NOT NULL, runOnEdit INTEGER NOT NULL, substituteRegex INTEGER NOT NULL,
                minDepth INTEGER, maxDepth INTEGER, rawJson TEXT NOT NULL)
        """.trimIndent()
        )
        db.execSQL("CREATE INDEX index_regex_entries_groupId_sortOrder_rowId ON regex_entries(groupId,sortOrder,rowId)")
        // 只有发布版显式的 NULL 可以映射到全局，缺失指针将触发 NOT NULL 回滚。
        val fields =
            "rowId,scriptId,sortOrder,scriptName,findRegex,replaceString,trimStringsJson," +
                "placementJson,disabled,markdownOnly,promptOnly,runOnEdit,substituteRegex,minDepth,maxDepth,rawJson"
        db.execSQL(
            """
            INSERT INTO regex_entries($fields, groupId)
            SELECT $fields, CASE WHEN characterId IS NULL THEN 0
                ELSE (SELECT regexGroupId FROM character WHERE id=characterId) END
            FROM regex_scripts
        """.trimIndent()
        )
        // 逐行核验映射，覆盖同名、重复脚本以及全局行。
        check(
            db.count(
                """
            SELECT s.rowId FROM regex_scripts s LEFT JOIN regex_entries e USING(rowId)
            LEFT JOIN character c ON c.id=s.characterId LEFT JOIN regex_groups g ON g.id=e.groupId
            WHERE e.groupId IS NULL OR (s.characterId IS NULL AND e.groupId<>0)
                OR (s.characterId IS NOT NULL AND (g.id IS NULL OR g.id IS NOT c.regexGroupId))
        """.trimIndent()
            ) == 0
        )
        db.execSQL("DROP TABLE regex_scripts")
    }

    /**
     * 补齐向量检索、记忆、工具与图片元数据，旧会话保留升级前的生成行为。
     * @param db 正在升级的发布版数据库。
     */
    private fun addBusinessColumns(db: SupportSQLiteDatabase) {
        // 空策略沿用全局设置，已有条目默认不参与向量检索。
        db.execSQL("ALTER TABLE `lorebooks` ADD COLUMN `vectorEnabled` INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE `lorebooks` ADD COLUMN `vectorThreshold` REAL DEFAULT NULL")
        db.execSQL("ALTER TABLE `lorebooks` ADD COLUMN `vectorLimit` INTEGER DEFAULT NULL")
        db.execSQL("ALTER TABLE `lorebook_entries` ADD COLUMN `vectorized` INTEGER NOT NULL DEFAULT 0")
        // 旧会话允许继承角色记忆，普通召回和工具运行仍需显式启用。
        db.execSQL("ALTER TABLE `chat_sessions` ADD COLUMN `inheritCharacterMemory` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `chat_sessions` ADD COLUMN `recallMemoryInNormalChat` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `chat_sessions` ADD COLUMN `agentEnabled` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `llm_providers` ADD COLUMN `toolCallingSetting` TEXT NOT NULL DEFAULT 'Auto'")
        db.execSQL("ALTER TABLE `group_chat_sessions` ADD COLUMN `inheritCharacterMemory` INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE `group_chat_sessions` ADD COLUMN `recallMemoryInNormalChat` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `group_chat_sessions` ADD COLUMN `agentEnabled` INTEGER NOT NULL DEFAULT 0")
        // 旧用量和图片没有可追溯的运行或识图来源。
        db.execSQL("ALTER TABLE `llm_token_usage_records` ADD COLUMN `agentRunId` TEXT DEFAULT NULL")
        db.execSQL("ALTER TABLE `message_images` ADD COLUMN `caption` TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE `message_images` ADD COLUMN `captionSource` TEXT NOT NULL DEFAULT 'none'")
        db.execSQL("ALTER TABLE `message_images` ADD COLUMN `captionRevision` INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE `message_images` ADD COLUMN `imageOrigin` TEXT NOT NULL DEFAULT 'unknown'")
    }

    /** 保持工具、运行、剧情和记忆表的创建顺序，在迁移末尾统一检查外键。 */
    private fun createToolsAndMemory(db: SupportSQLiteDatabase) {
        createToolCatalog(db)
        createAgentRuns(db)
        createAgentSteps(db)
        createAgentState(db)
        createMemories(db)
        createMemoryHistory(db)
        migrateImageFiles(db)
    }

    /** 建立外部连接和工具目录，内置工具只存覆盖配置。 */
    private fun createToolCatalog(db: SupportSQLiteDatabase) {
        // MCP 与自定义工具各自保存连接配置。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `mcp_connections` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `host` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                `credentialRef` TEXT,
                `displayUrl` TEXT NOT NULL DEFAULT '',
                `transport` TEXT NOT NULL DEFAULT 'streamable_http',
                PRIMARY KEY(`id`)
            )
        """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tool_connections` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `configJson` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
        """.trimIndent()
        )
        // 连接被移除后保留工具定义，名称在目录内唯一。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tool_definitions` (
                `id` TEXT NOT NULL,
                `name` TEXT NOT NULL,
                `description` TEXT NOT NULL,
                `parametersJson` TEXT NOT NULL,
                `mappingJson` TEXT NOT NULL,
                `connectionId` TEXT,
                `kind` TEXT NOT NULL,
                `enabled` INTEGER NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`connectionId`) REFERENCES `tool_connections`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
            )
        """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_definitions_connectionId` ON `tool_definitions` (`connectionId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tool_definitions_name` ON `tool_definitions` (`name`)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `builtin_tool_overrides` (
                `toolId` TEXT NOT NULL,
                `configJson` TEXT NOT NULL,
                PRIMARY KEY(`toolId`)
            )
        """.trimIndent()
        )
    }

    /** 建立会话运行记录和等待恢复所需的检查点。 */
    private fun createAgentRuns(db: SupportSQLiteDatabase) {
        // 活动会话键唯一，历史运行不再占用该键。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `agent_runs` (
                `id` TEXT NOT NULL,
                `conversationKey` TEXT NOT NULL,
                `activeConversationKey` TEXT,
                `state` TEXT NOT NULL,
                `characterId` INTEGER,
                `personaId` INTEGER,
                `historyFingerprint` TEXT NOT NULL,
                `executionEpoch` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `batchId` TEXT,
                `activeMillis` INTEGER NOT NULL,
                `toolRounds` INTEGER NOT NULL,
                `toolCalls` INTEGER NOT NULL,
                `modelRequests` INTEGER NOT NULL,
                `totalTokens` INTEGER NOT NULL,
                `messageId` INTEGER,
                `outcomeCode` TEXT,
                `expiresAt` INTEGER,
                `untrustedExternalOutput` INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`conversationKey`) REFERENCES `conversation_agent_states`(`conversationKey`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`characterId`) REFERENCES `character`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL ,
                FOREIGN KEY(`personaId`) REFERENCES `user_personas`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
            )
        """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_runs_conversationKey_messageId` ON `agent_runs` (`conversationKey`, `messageId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agent_runs_activeConversationKey` ON `agent_runs` (`activeConversationKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_runs_characterId` ON `agent_runs` (`characterId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_agent_runs_personaId` ON `agent_runs` (`personaId`)")
        // 检查点随运行一同删除，避免遗留可恢复数据。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `agent_run_checkpoints` (
                `runId` TEXT NOT NULL,
                `slot` TEXT NOT NULL,
                `payload` BLOB NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`runId`,
                `slot`),
                FOREIGN KEY(`runId`) REFERENCES `agent_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
    }

    /** 保存运行中的步骤和每一步的工具调用顺序。 */
    private fun createAgentSteps(db: SupportSQLiteDatabase) {
        // 步骤归属运行，随所属运行清理。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `agent_steps` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `runId` TEXT NOT NULL,
                `ordinal` INTEGER NOT NULL,
                `kind` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `requestId` TEXT,
                `completedAt` INTEGER,
                `estimatedTokens` INTEGER NOT NULL,
                `actualTokens` INTEGER,
                `outcomeCode` TEXT,
                FOREIGN KEY(`runId`) REFERENCES `agent_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agent_steps_runId_ordinal` ON `agent_steps` (`runId`, `ordinal`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_agent_steps_requestId` ON `agent_steps` (`requestId`)")
        // 同一步内按序号区分多次同名工具调用。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `tool_invocations` (
                `id` TEXT NOT NULL,
                `runId` TEXT NOT NULL,
                `stepId` INTEGER NOT NULL,
                `ordinal` INTEGER NOT NULL,
                `remoteCallId` TEXT,
                `toolId` TEXT NOT NULL,
                `contractVersion` INTEGER NOT NULL,
                `definitionDigest` TEXT NOT NULL,
                `argumentsDigest` TEXT NOT NULL,
                `state` TEXT NOT NULL,
                `confirmationGranted` INTEGER NOT NULL,
                `awaitingKind` TEXT,
                `displaySummary` TEXT,
                `createdAt` INTEGER NOT NULL,
                `completedAt` INTEGER,
                `writeDisposition` TEXT,
                `proposalOutcome` TEXT,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`runId`) REFERENCES `agent_runs`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`stepId`) REFERENCES `agent_steps`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_tool_invocations_runId` ON `tool_invocations` (`runId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tool_invocations_stepId_ordinal` ON `tool_invocations` (`stepId`, `ordinal`)")
    }

    /** 创建运行策略、会话归属和剧情状态历史。 */
    private fun createAgentState(db: SupportSQLiteDatabase) {
        // 策略独立保存，供多个会话复用。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `agent_policy` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `name` TEXT NOT NULL,
                `toolOverridesJson` TEXT NOT NULL,
                `memoryReadOnly` INTEGER NOT NULL,
                `autoPromoteMemory` INTEGER NOT NULL,
                `maxToolRounds` INTEGER NOT NULL,
                `maxToolCalls` INTEGER NOT NULL,
                `maxModelRequests` INTEGER NOT NULL,
                `maxTotalTokens` INTEGER NOT NULL,
                `toolTimeoutMillis` INTEGER NOT NULL,
                `maxActiveMillis` INTEGER NOT NULL,
                `compactionWatermarkPercent` INTEGER NOT NULL,
                `maxGroupModelRequests` INTEGER NOT NULL,
                `maxGroupTotalTokens` INTEGER NOT NULL,
                `maxAutoBatches` INTEGER NOT NULL,
                `maxGroupActiveMillis` INTEGER NOT NULL,
                `mcpGrantsJson` TEXT NOT NULL DEFAULT '{}',
                `skipExternalConfirmation` INTEGER NOT NULL DEFAULT 1,
                `allowPrivateNetworkAccess` INTEGER NOT NULL DEFAULT 0
            )
        """.trimIndent()
        )
        // 单聊和群聊共用会话键，任一宿主删除都要清理关联状态。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `conversation_agent_states` (
                `conversationKey` TEXT NOT NULL,
                `chatId` INTEGER,
                `groupId` INTEGER,
                `executionEpoch` INTEGER NOT NULL,
                PRIMARY KEY(`conversationKey`),
                FOREIGN KEY(`chatId`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`groupId`) REFERENCES `group_chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_conversation_agent_states_chatId` ON `conversation_agent_states` (`chatId`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_conversation_agent_states_groupId` ON `conversation_agent_states` (`groupId`)")
        // 当前剧情和修订历史分别存储，便于回滚。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `scene_states` (
                `conversationKey` TEXT NOT NULL,
                `revision` INTEGER NOT NULL,
                `stateJson` TEXT NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                PRIMARY KEY(`conversationKey`),
                FOREIGN KEY(`conversationKey`) REFERENCES `conversation_agent_states`(`conversationKey`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `scene_state_revisions` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `conversationKey` TEXT NOT NULL,
                `revision` INTEGER NOT NULL,
                `effectiveAfterMessageId` INTEGER NOT NULL,
                `stateJson` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `undoRevision` INTEGER NOT NULL,
                FOREIGN KEY(`conversationKey`) REFERENCES `scene_states`(`conversationKey`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_scene_state_revisions_conversationKey_revision` ON `scene_state_revisions` (`conversationKey`, `revision`)")
    }

    /** 建立角色、单聊及群聊共享的记忆表和检索索引。 */
    private fun createMemories(db: SupportSQLiteDatabase) {
        // 同一条记录通过宿主外键限定归属，群内私有记忆还绑定成员关系。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `memories` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `scope` TEXT NOT NULL,
                `ownerKey` TEXT NOT NULL,
                `characterId` INTEGER,
                `chatSessionId` INTEGER,
                `groupSessionId` INTEGER,
                `privateCharacterId` INTEGER,
                `overrideCharacterMemoryId` INTEGER,
                `uuid` TEXT NOT NULL,
                `personaId` INTEGER,
                `subjectKey` TEXT NOT NULL,
                `factKey` TEXT NOT NULL,
                `slotKey` TEXT NOT NULL,
                `currentRevision` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `body` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `importance` INTEGER NOT NULL DEFAULT 50,
                `pinned` INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(`characterId`) REFERENCES `character`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`chatSessionId`) REFERENCES `chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`groupSessionId`) REFERENCES `group_chat_sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`privateCharacterId`) REFERENCES `character`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`personaId`) REFERENCES `user_personas`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`overrideCharacterMemoryId`) REFERENCES `memories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL ,
                FOREIGN KEY(`groupSessionId`,
                `privateCharacterId`) REFERENCES `group_chat_members`(`sessionId`,
                `characterId`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        // 分别覆盖按宿主、发言者、人设与覆盖关系查询的路径。
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_memories_uuid` ON `memories` (`uuid`)")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_memories_ownerKey_slotKey_subjectKey_factKey` ON `memories` (`ownerKey`, `slotKey`, `subjectKey`, `factKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_ownerKey_status_pinned_importance` ON `memories` (`ownerKey`, `status`, `pinned`, `importance`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_groupSessionId_privateCharacterId` ON `memories` (`groupSessionId`, `privateCharacterId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_characterId` ON `memories` (`characterId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_chatSessionId` ON `memories` (`chatSessionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_groupSessionId` ON `memories` (`groupSessionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_personaId` ON `memories` (`personaId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_privateCharacterId` ON `memories` (`privateCharacterId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memories_overrideCharacterMemoryId` ON `memories` (`overrideCharacterMemoryId`)")
    }

    /** 建立不可变修订与可追溯证据的关联。 */
    private fun createMemoryHistory(db: SupportSQLiteDatabase) {
        // 修订号在条目内唯一，楼层索引用于消息重生成时回退。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `memory_revisions` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `effectiveAfterMessageId` INTEGER NOT NULL,
                `entryId` INTEGER NOT NULL,
                `revision` INTEGER NOT NULL,
                `overrideCharacterMemoryUuid` TEXT,
                `snapshotPersonaId` INTEGER,
                `snapshotPrivateCharacterId` INTEGER,
                `origin` TEXT NOT NULL,
                `reason` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `body` TEXT NOT NULL,
                `kind` TEXT NOT NULL,
                `status` TEXT NOT NULL,
                `importance` INTEGER NOT NULL DEFAULT 50,
                `pinned` INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(`entryId`) REFERENCES `memories`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_memory_revisions_entryId_revision` ON `memory_revisions` (`entryId`, `revision`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_revisions_entryId_effectiveAfterMessageId` ON `memory_revisions` (`entryId`, `effectiveAfterMessageId`)")
        // 来源绑定具体修订，消息或摘要删除时只清理对应证据。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `memory_sources` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `revisionId` INTEGER NOT NULL,
                `sourceKind` TEXT NOT NULL,
                `confidence` TEXT NOT NULL,
                `valid` INTEGER NOT NULL,
                `sourceKey` TEXT NOT NULL,
                `chatMessageId` INTEGER,
                `groupMessageId` INTEGER,
                `groupSummaryId` INTEGER,
                `authorKey` TEXT NOT NULL,
                `fingerprint` TEXT NOT NULL,
                `quote` TEXT NOT NULL,
                `rangeStart` INTEGER,
                `rangeEnd` INTEGER,
                `originRef` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                FOREIGN KEY(`revisionId`) REFERENCES `memory_revisions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`chatMessageId`) REFERENCES `chat_messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`groupMessageId`) REFERENCES `group_chat_messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE ,
                FOREIGN KEY(`groupSummaryId`) REFERENCES `group_chat_summaries`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
        """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_sources_revisionId_sourceKey` ON `memory_sources` (`revisionId`, `sourceKey`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_sources_chatMessageId` ON `memory_sources` (`chatMessageId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_sources_groupMessageId` ON `memory_sources` (`groupMessageId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_memory_sources_groupSummaryId` ON `memory_sources` (`groupSummaryId`)")
    }

    /** 创建识图缓存并迁移文件索引。 */
    private fun migrateImageFiles(db: SupportSQLiteDatabase) {
        // 图片内容、模型配置和指令共同决定缓存能否复用。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `image_caption_cache` (
                `fileHash` TEXT NOT NULL,
                `configFingerprint` TEXT NOT NULL,
                `instructionHash` TEXT NOT NULL,
                `caption` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `lastUsedAt` INTEGER NOT NULL,
                PRIMARY KEY(`fileHash`,
                `configFingerprint`,
                `instructionHash`)
            )
        """.trimIndent()
        )
        // 重建文件表时原样保留主键、哈希和类型，之后恢复查询索引。
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `_new_files` (
                `uuid` TEXT NOT NULL,
                `hash` TEXT NOT NULL,
                `mimeType` TEXT,
                PRIMARY KEY(`uuid`)
            )
        """.trimIndent()
        )
        db.execSQL("INSERT INTO `_new_files` (`uuid`,`hash`,`mimeType`) SELECT `uuid`,`hash`,`mimeType` FROM `files`")
        db.execSQL("DROP TABLE `files`")
        db.execSQL("ALTER TABLE `_new_files` RENAME TO `files`")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_files_hash` ON `files` (`hash`)")
    }
}
