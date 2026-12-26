package me.kafuuneko.rpclient.libs.room

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.kafuuneko.rpclient.libs.llm.model.OPENROUTER_SESSION_AFFINITY_REQUEST_BODY_PATCH_JSON
import me.kafuuneko.rpclient.libs.room.migration.PersonaSchemaMigration
import me.kafuuneko.rpclient.libs.room.migration.appMigrations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseMigrationTest {
    @get:Rule
    val migrationHelper = MigrationTestHelper(
        instrumentation = InstrumentationRegistry.getInstrumentation(),
        databaseClass = AppDatabase::class.java,
    )

    /** 从已发布结构迁移，校验旧归属、角色授权与共享引用。 */
    @Test
    fun regexOwnersSurviveMigrationAndPresetDeletion() {
        val name = "regex-preset-migration"
        val columns = "rowId,characterId,scriptId,sortOrder,scriptName,findRegex,replaceString," +
            "trimStringsJson,placementJson,disabled,markdownOnly,promptOnly,runOnEdit,substituteRegex,minDepth,maxDepth,rawJson"
        val values = "7,'rule','find','replace','[]','[1]',0,1,0,1,0,2,8,'{}'"
        // 使用旧版真实字段写入不同作用域的脚本，保留非默认排序和深度。
        migrationHelper.createDatabase(name, 6).use { db ->
            db.execSQL("INSERT INTO character(id,name,avatar,characterTags,description,personality,scenario,firstMessages,examplesOfDialogue,postHistoryInstructions) VALUES(5,'A','','[]','','','','','','')")
            db.execSQL("INSERT INTO prompt_presets(id,name,createdAt,updatedAt) VALUES(9,'Preset',0,0)")
            db.execSQL("INSERT INTO regex_character_authorizations VALUES(5)")
            db.execSQL("INSERT INTO regex_scripts($columns) VALUES(1,NULL,'global',$values),(2,5,'card',$values)")
        }
        migrationHelper.runMigrationsAndValidate(name, 7, true, *appMigrations).use { db ->
            db.execSQL("PRAGMA foreign_keys=ON")
            val fields = columns.replace("characterId", "groupId")
            db.query("SELECT $fields FROM regex_entries ORDER BY rowId").use { rows ->
                assertEquals(2, rows.count)
                while (rows.moveToNext()) {
                    val global = rows.getLong(0) == 1L
                    assertEquals(if (global) 0L else 1L, rows.getLong(1))
                    assertEquals(if (global) "global" else "card", rows.getString(2))
                    assertEquals(7, rows.getInt(3))
                    assertEquals("find", rows.getString(5))
                    assertEquals(8, rows.getInt(15))
                    assertEquals("{}", rows.getString(16))
                }
            }
            db.query("SELECT regexGroupId FROM character JOIN regex_character_authorizations ON characterId=id WHERE id=5")
                .use {
                    assertEquals(true, it.moveToFirst())
                    assertEquals(1L, it.getLong(0))
                }
            // 删除共享该组的预设不能影响角色或全局。
            db.execSQL("UPDATE prompt_presets SET regexGroupId=1 WHERE id=9")
            db.execSQL("DELETE FROM prompt_presets WHERE id=9")
            db.query("SELECT scriptId FROM regex_entries ORDER BY rowId").use { rows ->
                assertEquals(
                    listOf("global", "card"),
                    generateSequence { if (rows.moveToNext()) rows.getString(0) else null }.toList()
                )
            }
            db.query("PRAGMA foreign_key_check").use { assertFalse(it.moveToFirst()) }
        }
    }

    /** 以真实 v6 表测试跨批迁移、两种归档优先级和非法布尔值。 */
    @Test
    fun vectorStrategyMigratesFromV6InBatches() {
        migrationHelper.createDatabase(DatabaseName, 6).use { db ->
            // 常驻记录不参与扫描，确保有效条目仍能跨过批次边界。
            val sql = db.prepareLegacyLorebook()
            for (id in 1..131) {
                val json = when (id) {
                    1 -> """{"key":[],"vectorized":false,"extensions":{"vectorized":true}}"""
                    2 -> """{"keys":[],"vectorized":true,"extensions":{"vectorized":false}}"""
                    3 -> """{"vectorized":"true"}"""
                    4 -> """{"vectorized":true}"""
                    5 -> """{"vectorized":true,"""
                    6 -> """{"vectorized":true,"extensions":null}"""
                    7 -> """{"keys":[],"vectorized":true,"extensions":{"vectorized":0}}"""
                    8 -> """{"vectorized":true} {}"""
                    129 -> """{"keys":[],"extensions":{"vectorized":true}}"""
                    131 -> """{"vectorized":true}"""
                    else -> "{}"
                }
                db.execSQL(sql, arrayOf<Any>(id, json, if (id == 4) 1 else 0, "{}"))
            }
        }
        // 只有明确启用的非常驻条目可以参与索引。
        migrationHelper.runMigrationsAndValidate(DatabaseName, 7, true, *appMigrations).use { db ->
            db.query("SELECT id FROM lorebook_entries WHERE vectorized=1 ORDER BY id").use { rows ->
                assertEquals(
                    listOf(129, 131),
                    generateSequence { if (rows.moveToNext()) rows.getInt(0) else null }.toList()
                )
            }
        }
    }

    /** 大于游标窗口的旧归档仍须完整解析，保留原文并继续迁移后续条目。 */
    @Test
    fun vectorStrategySurvivesOversizedV6Archives() {
        data class Archive(val raw: String, val stored: String = "{}", val enabled: Boolean)

        // 多字节内容超过常见窗口大小，策略字段位于长值之后。
        val extra = "雪🌙".repeat(450_000)
        val raw = """{"key":[],"extra":"$extra","vectorized":true}"""
        val stored = """{"extra":"$extra","vectorized":true}"""
        val ordinary = """{"vectorized":true}"""
        val archives = listOf(
            Archive(raw, enabled = true),
            Archive("""{"keys":[]}""", stored, enabled = true),
            Archive("""{"keys":[],"extensions":{}}""", stored, enabled = false),
            Archive("$raw!", enabled = false),
            Archive("""{"extra":"$extra${'\n'}","vectorized":true}""", enabled = false),
            Archive(ordinary.padEnd(256 * 1024), enabled = true),
            Archive(ordinary, enabled = true),
        )
        migrationHelper.createDatabase(DatabaseName, 6).use { db ->
            val sql = db.prepareLegacyLorebook()
            archives.forEachIndexed { index, archive ->
                db.execSQL(sql, arrayOf<Any>(index + 1, archive.raw, 0, archive.stored))
            }
        }
        // 由 SQLite 比对完整原文，断言本身也不把大字段装入游标。
        migrationHelper.runMigrationsAndValidate(DatabaseName, 7, true, *appMigrations).use { db ->
            archives.forEachIndexed { index, archive ->
                val id = index + 1
                db.query(
                    "SELECT vectorized FROM lorebook_entries WHERE id = ? AND rawJson = ? AND extensionsJson = ?",
                    arrayOf<Any>(id, archive.raw, archive.stored),
                ).use { row ->
                    assertTrue("Archive changed for entry $id", row.moveToFirst())
                    assertEquals("Strategy for entry $id", archive.enabled, row.getInt(0) == 1)
                }
            }
        }
    }

    /**
     * 创建旧版世界书，按发布版表结构补齐与策略无关的字段。
     *
     * @return 依次绑定条目 ID、原始归档、常驻标记和扩展归档的插入语句。
     */
    private fun SupportSQLiteDatabase.prepareLegacyLorebook(): String {
        execSQL("INSERT INTO lorebooks VALUES(1,'book','',2,0,0,'{}')")
        val fields = mutableListOf<String>()
        val defaults = mutableListOf<String>()
        val supplied = setOf("id", "lorebookId", "rawJson", "constant", "extensionsJson")
        query("PRAGMA table_info(lorebook_entries)").use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(1)
                if (name in supplied) continue
                fields += "`$name`"
                defaults += if (cursor.getString(2) == "TEXT") "''" else "0"
            }
        }
        return "INSERT INTO lorebook_entries (id,lorebookId,rawJson,constant,extensionsJson,${fields.joinToString()}) " +
            "VALUES (?,1,?,?,?,${defaults.joinToString()})"
    }

    @Test
    fun migrate1To2_removesHistoricalLogsAndKeepsBusinessRows() {
        migrationHelper.createDatabase(name = DatabaseName, version = 1).apply {
            execSQL(
                sql = """
                INSERT INTO character (
                    id, name, avatar, characterTags, description, personality, scenario,
                    firstMessages, examplesOfDialogue, postHistoryInstructions
                ) VALUES (101, 'character', '', '[]', 'description', 'personality',
                    'scenario', '[]', '', '')
                """.trimIndent(),
            )
            execSQL(
                sql = """
                INSERT INTO chat_sessions (
                    id, characterId, createTime, latestTime, lorebookEntrySet, title, userNote,
                    userName, userDescription, worldInfoStateJson, autoSummaryPaused
                ) VALUES (202, 101, 1, 2, '[]', 'session', '', 'user', '', '{}', 0)
                """.trimIndent(),
            )
            execSQL(
                sql = """
                INSERT INTO llm_providers (
                    id, name, providerType, protocol, baseUrl, apiKey, model,
                    customHeadersJson, temperature, topP, maxTokens, contextTokens,
                    sendTemperature, sendTopP, promptPostProcessingMode, isEnabled,
                    createTime, updateTime
                ) VALUES (404, 'provider', 'Custom', 'OpenAICompatible',
                    'https://example.invalid', '', 'model', '', 0.8, 1.0, 1200, 8192,
                    1, 1, 0, 1, 4, 4)
                """.trimIndent(),
            )
            execSQL(
                sql = """
                INSERT INTO lorebooks (
                    id, name, description, scanDepth, tokenBudget,
                    recursiveScanning, extensionsJson
                ) VALUES
                    (501, 'legacy-default', '', 2, 25, 0, '{}'),
                    (502, 'explicit-budget', '', 2, 256, 0, '{}')
                """.trimIndent(),
            )
            execSQL(
                sql = """
                INSERT INTO llm_request_logs (
                    id, createTime, providerName, providerType, protocol, model, isStreaming,
                    requestJson, responseJson
                ) VALUES (303, 3, 'provider', 'Custom', 'OpenAICompatible', 'model', 0,
                    '{"prompt":"PRIVATE_SENTINEL_92f1"}',
                    '{"content":"PRIVATE_SENTINEL_92f1"}')
                """.trimIndent(),
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            name = DatabaseName,
            version = 2,
            validateDroppedTables = true,
        )

        migrated.query("SELECT name FROM sqlite_master WHERE type = 'table'").use { cursor ->
            val tableNames = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(0))
            }
            assertFalse(tableNames.contains("llm_request_logs"))
        }
        migrated.query("SELECT name FROM character WHERE id = 101").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("character", cursor.getString(0))
        }
        migrated.query("SELECT title, latestTime FROM chat_sessions WHERE id = 202").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("session", cursor.getString(0))
            assertEquals(2L, cursor.getLong(1))
        }
        migrated.query("SELECT tokenEstimateReservePercent FROM llm_providers WHERE id = 404")
            .use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals(15, cursor.getInt(0))
            }
        migrated.query("SELECT id, tokenBudget FROM lorebooks ORDER BY id").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(501L, cursor.getLong(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals(true, cursor.moveToNext())
            assertEquals(502L, cursor.getLong(0))
            assertEquals(256, cursor.getInt(1))
        }
    }

    @Test
    fun migrate2To3_keepsCharactersAndMigratesOpenRouterPatch() {
        migrationHelper.createDatabase(name = RegexDatabaseName, version = 2).apply {
            execSQL(
                sql = """
                INSERT INTO character (
                    id, name, avatar, characterTags, description, personality, scenario,
                    firstMessages, examplesOfDialogue, postHistoryInstructions, extensionsJson
                ) VALUES (
                    101, 'character', '', '[]', '', '', '', '', '', '',
                    '{"regex_scripts":[{"id":"legacy"}],"vendor":{"kept":true}}'
                )
                """.trimIndent(),
            )
            execSQL(
                sql = """
                INSERT INTO llm_providers (
                    id, name, providerType, protocol, baseUrl, apiKey, model,
                    customHeadersJson, temperature, topP, maxTokens, contextTokens,
                    tokenEstimateReservePercent, sendTemperature, sendTopP,
                    promptPostProcessingMode, isEnabled, createTime, updateTime
                ) VALUES (404, 'provider', 'OpenRouter', 'OpenAICompatible',
                    'https://openrouter.ai/api/v1', '', 'model', '', 0.8, 1.0,
                    1200, 8192, 15, 1, 1, 0, 1, 4, 4)
                """.trimIndent(),
            )
            execSQL(
                sql = """
                INSERT INTO llm_providers (
                    id, name, providerType, protocol, baseUrl, apiKey, model,
                    customHeadersJson, temperature, topP, maxTokens, contextTokens,
                    tokenEstimateReservePercent, sendTemperature, sendTopP,
                    promptPostProcessingMode, isEnabled, createTime, updateTime
                ) VALUES (405, 'custom', 'Custom', 'OpenAICompatible',
                    'https://example.invalid', '', 'model', '', 0.8, 1.0,
                    1200, 8192, 15, 1, 1, 0, 1, 4, 4)
                """.trimIndent(),
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            name = RegexDatabaseName,
            version = 3,
            validateDroppedTables = true,
        )

        // 表结构已由 Room 校验；这里只验证旧数据保留及自定义迁移行为。
        migrated.query("SELECT extensionsJson FROM character WHERE id = 101").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(true, cursor.getString(0).contains("regex_scripts"))
        }
        migrated.query("SELECT COUNT(*) FROM character_llm_provider_associations").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(0L, cursor.getLong(0))
        }
        migrated.query(
            query = "SELECT id, requestBodyPatchJson FROM llm_providers WHERE id IN (404, 405) ORDER BY id",
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(404L, cursor.getLong(0))
            assertEquals(
                OPENROUTER_SESSION_AFFINITY_REQUEST_BODY_PATCH_JSON,
                cursor.getString(1),
            )
            assertEquals(true, cursor.moveToNext())
            assertEquals(405L, cursor.getLong(0))
            assertEquals("{}", cursor.getString(1))
        }
    }

    @Test
    fun migrate3To4_addsTokenUsageStorageWithoutSensitivePayloadColumns() {
        migrationHelper.createDatabase(name = TokenUsageDatabaseName, version = 3).apply {
            execSQL(
                sql = """
                INSERT INTO llm_providers (
                    id, name, providerType, protocol, baseUrl, apiKey, model,
                    customHeadersJson, requestBodyPatchJson, temperature, topP,
                    maxTokens, contextTokens, tokenEstimateReservePercent,
                    sendTemperature, sendTopP, promptPostProcessingMode,
                    isEnabled, createTime, updateTime
                ) VALUES (
                    404, 'existing-openai-compatible', 'ChatGPT', 'OpenAICompatible',
                    'https://proxy.example.invalid/v1', '', 'model', '', '{}',
                    0.8, 1.0, 1200, 8192, 15, 1, 1, 0, 1, 4, 4
                ), (
                    405, 'existing-gemini', 'Gemini', 'Gemini',
                    'https://generativelanguage.googleapis.com', '', 'model', '', '{}',
                    0.8, 1.0, 1200, 8192, 15, 1, 1, 0, 1, 4, 4
                ), (
                    406, 'existing-anthropic', 'Claude', 'AnthropicMessages',
                    'https://api.anthropic.com', '', 'model', '', '{}',
                    0.8, 1.0, 1200, 8192, 15, 1, 0, 0, 1, 4, 4
                )
                """.trimIndent(),
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            name = TokenUsageDatabaseName,
            version = 4,
            validateDroppedTables = true,
        )

        // 表结构由 Room 校验，额外约束统计表不得保存敏感载荷。
        migrated.query("PRAGMA table_info(llm_token_usage_records)").use { cursor ->
            val columnNames = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
            assertFalse(columnNames.contains("requestJson"))
            assertFalse(columnNames.contains("responseJson"))
            assertFalse(columnNames.contains("apiKey"))
            assertFalse(columnNames.contains("baseUrl"))
        }
        migrated.query(
            query = """
            SELECT id, useServerReportedUsage, localTokenEstimatorType, imageInputSetting, imageTokenEstimatorType
            FROM llm_providers
            WHERE id IN (404, 405, 406)
            ORDER BY id
            """.trimIndent(),
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(404L, cursor.getLong(0))
            assertEquals(0, cursor.getInt(1))
            assertEquals("Automatic", cursor.getString(2))
            assertEquals("Auto", cursor.getString(3))
            assertEquals("Automatic", cursor.getString(4))
            assertEquals(true, cursor.moveToNext())
            assertEquals(405L, cursor.getLong(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals("Automatic", cursor.getString(2))
            assertEquals("Auto", cursor.getString(3))
            assertEquals("Automatic", cursor.getString(4))
            assertEquals(true, cursor.moveToNext())
            assertEquals(406L, cursor.getLong(0))
            assertEquals(1, cursor.getInt(1))
            assertEquals("Automatic", cursor.getString(2))
            assertEquals("Auto", cursor.getString(3))
            assertEquals("Automatic", cursor.getString(4))
        }

        // 验证 message_images 表及其字段在 3→4 迁移中正确生成
        migrated.query("PRAGMA table_info(message_images)").use { cursor ->
            val columnNames = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
            assertEquals(setOf("messageType", "messageId", "position", "imageUuid"), columnNames)
        }
    }

    /** 外观表升级必须保留现有文件索引，不给旧用户自动设置背景。 */
    @Test
    fun migrate4To5_preservesFilesAndStartsWithThemeBackgrounds() {
        migrationHelper.createDatabase(name = "app-background-migration-test", version = 4).apply {
            execSQL("INSERT INTO files (uuid, hash, mimeType) VALUES ('existing-avatar', 'avatar-hash', 'image/png')")
            close()
        }
        val migrated = migrationHelper.runMigrationsAndValidate(
            name = "app-background-migration-test",
            version = 5,
            validateDroppedTables = true,
        )
        migrated.query("SELECT hash FROM files WHERE uuid = 'existing-avatar'").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals("avatar-hash", cursor.getString(0))
        }
        migrated.query("PRAGMA table_info(character)").use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(cursor.getColumnIndexOrThrow("name")) == "backgroundFileUuid") found =
                    true
            }
            assertEquals(true, found)
        }
        migrated.query("SELECT COUNT(*) FROM page_backgrounds").use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(0, cursor.getInt(0))
        }
        // 一次 4→5 升级后即可保存无图透明度，所有附加模糊列默认关闭。
        migrated.execSQL(
            sql = """
            INSERT INTO page_backgrounds (page, fileUuid, blur, scrim, opacity, focalX, focalY)
            VALUES ('chat', NULL, 25, 0.25, 1.0, 0.5, 0.5)
        """.trimIndent(),
        )
        migrated.query("SELECT followGeneral, useCharacterBackground FROM page_backgrounds")
            .use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
                assertEquals(0, cursor.getInt(1))
            }
        migrated.query("SELECT topBarBlur, bottomBarBlur, bubbleBlur, contentBlur FROM page_backgrounds")
            .use { cursor ->
                assertEquals(true, cursor.moveToFirst())
                repeat(times = 4) { value -> assertEquals(0, cursor.getInt(value)) }
            }
    }

    @Test
    fun migrate5To6_discardsAmbiguousAnthropicCacheDetailsAndPreservesTotals() {
        // 旧 Anthropic 缓存列混合读写；其他协议的读取统计仍然有效。
        val databaseName = "app-cache-usage-migration-test"
        migrationHelper.createDatabase(name = databaseName, version = 5).apply {
            execSQL(
                sql = """
                INSERT INTO llm_token_usage_records (
                    id, createTime, providerName, providerType, protocol, apiHost, apiPort,
                    requestedModel, effectiveModel, isStreaming, inputTokens, outputTokens,
                    inputTokenSource, outputTokenSource, cachedInputTokens, durationMs
                ) VALUES (
                    1, 1, 'Claude', 'Claude', 'AnthropicMessages', 'example.invalid', 443,
                    'claude-model', 'claude-model', 1, 6000, 100,
                    'ProviderReported', 'ProviderReported', 5000, 1000
                ), (
                    2, 2, 'OpenAI', 'ChatGPT', 'OpenAICompatible', 'example.invalid', 443,
                    'other-model', 'other-model', 0, 8000, 200,
                    'ProviderReported', 'ProviderReported', 4000, 2000
                )
                """.trimIndent(),
            )
            close()
        }
        val migrated = migrationHelper.runMigrationsAndValidate(
            name = databaseName,
            version = 6,
            validateDroppedTables = true,
            migrations = arrayOf(PersonaSchemaMigration),
        )

        // 缓存细分无法还原时保持未知，不丢失请求本身或输入输出总量。
        migrated.query(
            "SELECT inputTokens, outputTokens, cachedInputTokens, cacheCreationInputTokens FROM llm_token_usage_records ORDER BY id",
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(6000L, cursor.getLong(0))
            assertEquals(100L, cursor.getLong(1))
            assertEquals(true, cursor.isNull(2))
            assertEquals(true, cursor.isNull(3))
            assertEquals(true, cursor.moveToNext())
            assertEquals(8000L, cursor.getLong(0))
            assertEquals(200L, cursor.getLong(1))
            assertEquals(4000L, cursor.getLong(2))
            assertEquals(true, cursor.isNull(3))
            assertEquals(false, cursor.moveToNext())
        }
        // 新版本可以独立保存缓存读写，创建缓存不再表现为缓存命中。
        migrated.execSQL(
            "UPDATE llm_token_usage_records SET cachedInputTokens = 0, cacheCreationInputTokens = 5000 WHERE id = 1",
        )
        migrated.query(
            "SELECT SUM(inputTokens), SUM(cachedInputTokens), SUM(cacheCreationInputTokens) FROM llm_token_usage_records",
        ).use { cursor ->
            assertEquals(true, cursor.moveToFirst())
            assertEquals(14000L, cursor.getLong(0))
            assertEquals(4000L, cursor.getLong(1))
            assertEquals(5000L, cursor.getLong(2))
        }
        migrated.close()
    }

    private companion object {
        const val DatabaseName = "app-migration-test"
        const val RegexDatabaseName = "app-regex-migration-test"
        const val TokenUsageDatabaseName = "app-token-usage-migration-test"
    }
}
