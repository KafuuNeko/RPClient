package me.kafuuneko.rpclient.libs.backup

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.libs.prompt.preset.SillyTavernImportOptions
import me.kafuuneko.rpclient.libs.prompt.preset.SillyTavernImportStrategy
import me.kafuuneko.rpclient.libs.prompt.preset.SillyTavernPresetCodec
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.story.StoryArchiveCodec
import me.kafuuneko.rpclient.libs.story.StoryArchiveRepository
import org.json.JSONArray
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.createAppModules
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.runtime.AgentApplicationScope
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.appearance.BackgroundPage
import me.kafuuneko.rpclient.libs.appearance.PageBackground
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryRestoreValidator
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.entity.HttpLogChunk
import me.kafuuneko.rpclient.libs.room.entity.HttpRequestLog
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceEntity
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceFields
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.MessageImageRepository
import me.kafuuneko.rpclient.libs.room.repository.PageBackgroundRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.StoryRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import me.kafuuneko.rpclient.libs.search.SearchDatabaseCallback
import me.kafuuneko.rpclient.libs.search.SearchTextCodec
import me.kafuuneko.rpclient.libs.vector.WorldBookVectorDatabase
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** 使用隔离目录和真实 SQLite 验证备份与 Develop 搜索、背景资源的兼容性。 */
@RunWith(AndroidJUnit4::class)
class PortableBackupRepositoryTest {
    private lateinit var mRoot: File
    private lateinit var mContext: Context
    private lateinit var mPrimary: AppDatabase
    private lateinit var mLogs: RequestLogDatabase
    private var mPreviousPresetId = -1L
    private var mPreviousAgentPolicyId = AgentPolicy.BUILTIN_ID

    /** 所有数据库和文件均位于本项测试的临时目录。 */
    @Before
    fun setUp() {
        mPreviousPresetId = AppModel.activePromptPresetId
        mPreviousAgentPolicyId = AppModel.activeAgentPolicyId
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        mRoot = File(base.cacheDir, "portable-test-${UUID.randomUUID()}").apply { mkdirs() }
        // 同时重定向偏好、文件和数据库路径，避免恢复演练覆盖宿主应用数据。
        mContext = object : ContextWrapper(base) {
            override fun getDataDir(): File = mRoot
            override fun getFilesDir(): File = File(mRoot, "files").apply { mkdirs() }
            override fun getCacheDir(): File = File(mRoot, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir(): File = File(mRoot, "no_backup").apply { mkdirs() }
            override fun getDir(name: String, mode: Int): File =
                File(mRoot, "app_$name").apply { mkdirs() }

            override fun getDatabasePath(name: String): File =
                (if (File(name).isAbsolute) File(name) else File(
                    mRoot,
                    "databases/$name"
                )).also { file ->
                    file.parentFile?.mkdirs()
                }
        }
        File(mRoot, "shared_prefs").mkdirs()
        openPrimaryDatabase()
        mLogs = Room.databaseBuilder(
            context = base,
            klass = RequestLogDatabase::class.java,
            name = mContext.getDatabasePath("request_logs.sqlite").path,
        ).build()
    }

    /** 关闭测试库后只清理测试创建的目录。 */
    @After
    fun tearDown() {
        AppModel.activePromptPresetId = mPreviousPresetId
        AppModel.activeAgentPolicyId = mPreviousAgentPolicyId
        mPrimary.close()
        mLogs.close()
        mRoot.deleteRecursively()
    }

    /** 真实文件导入后，跨字节边界的章节和世界书必须一起通过备份替换与重开。 */
    @Test
    fun largeChapterAndLorebookSurviveBackupRestore(): Unit = runBlocking {
        val gson = Gson()
        val archives = StoryArchiveRepository(mContext, mPrimary, StoryArchiveCodec(gson))
        val stories = StoryRepository(mPrimary)
        val content = "文".repeat(1_048_576) + "🌙"
        val text = File(mRoot, "long.txt").apply { writeText(content) }
        val draft = archives.readTextImportFromUri(Uri.fromFile(text))
        val story = archives.saveImport(draft, "Long story")
        val chapter = requireNotNull(stories.getStoryEditorData(story)).currentChapter
        assertEquals(content, chapter.content)
        assertEquals(content, stories.getChapter(story, chapter.id)?.content)

        // 两类故事导出分别按章、按整书查询，不能仅修复编辑页。
        val target = Uri.fromFile(File(mRoot, "story.json"))
        archives.exportArchiveToUri(story, target)
        assertEquals(
            content,
            archives.readArchiveImportFromUri(target).ungroupedChapters.single().content
        )
        archives.exportTextToUri(story, Uri.fromFile(text), markdown = false)
        assertTrue(text.readText().contains(content))

        // 书籍扩展与条目底稿都大于常见游标窗口，同时保留未知根字段。
        val extra = "海".repeat(720_000)
        val source = File(mRoot, "world.json").apply {
            writeText("""{"name":"Sea","extensions":{"info":"$extra"},"entries":{"0":{"content":"wave","custom":42,"extensions":{"note":"$extra"}}}}""")
        }
        val books = LorebookRepository(mPrimary, gson, mContext)
        val bookId = books.importFromUri(Uri.fromFile(source))
        val backup =
            PortableBackupRepository(
                mContext,
                mPrimary,
                BackupArchiveRepository(mContext, mPrimary)
            )
        val zip = Uri.fromFile(File(mRoot, "big.zip"))
        backup.exportArchive(zip)
        backup.restoreArchive(zip)
        openPrimaryDatabase()

        // 断言恢复库的业务值，不能仅检查文件是否生成。
        assertEquals(content, StoryRepository(mPrimary).getChapter(story, chapter.id)?.content)
        val book = requireNotNull(mPrimary.getLorebookDao().getLorebookById(bookId))
        val entry = mPrimary.getLorebookEntryDao().getEntriesByLorebookId(bookId).single()
        assertEquals(extra, JSONObject(book.extensionsJson).getString("info"))
        assertEquals(extra, JSONObject(entry.extensionsJson).getString("note"))
        assertEquals(42, JSONObject(entry.rawJson).getInt("custom"))
    }

    /** 验证跨表导入在末尾失败时回滚，复制后脚本归属独立且不会自动激活。 */
    @Test
    fun importAndCopyAreAtomicAndIsolated() = runBlocking {
        val presets = PromptPresetRepository(mPrimary)
        val parsed = SillyTavernPresetCodec(RegexScriptCodec(Gson())).parse(
            """{"prompts":[{"identifier":"main","content":"core"},{"identifier":"x","content":"module"}],
                "extensions":{"regex_scripts":[{"id":"dup","findRegex":"a"},{"id":"dup","findRegex":"b"}]}}""",
            "Template"
        )
        val options = SillyTavernImportOptions(
            "Template",
            SillyTavernImportStrategy.ExtractToWorldBook,
            true,
            "Modules"
        )
        // 在最后一步注入失败，预设、覆盖项和世界书必须一起撤销。
        val db = mPrimary.openHelper.writableDatabase
        db.execSQL("CREATE TRIGGER reject_script BEFORE INSERT ON regex_entries BEGIN SELECT RAISE(ABORT,'reject'); END")
        assertTrue(runCatching { presets.importSillyTavernPreset(parsed, options) }.isFailure)
        db.execSQL("DROP TRIGGER reject_script")
        for (table in listOf(
            "prompt_presets",
            "prompt_preset_entries",
            "lorebooks",
            "lorebook_entries",
            "regex_groups", "regex_entries"
        )) {
            db.query("SELECT * FROM $table").use { assertFalse(it.moveToFirst()) }
        }
        // 成功后只在新作用域归一化冲突 ID，副本保留顺序但重建行主键。
        val before = AppModel.activePromptPresetId
        val imported = presets.importSillyTavernPreset(parsed, options)
        val rows = presetScripts(imported.presetId)
        assertEquals(2, rows.map { it.scriptId }.distinct().size)
        assertEquals(
            "module",
            mPrimary.getLorebookEntryDao()
                .getEntriesByLorebookId(requireNotNull(imported.lorebookId)).single().content
        )
        val copy = presets.create(imported.presetId, "Copy", "")
        assertEquals(before, AppModel.activePromptPresetId)
        presets.delete(imported.presetId)
        assertTrue(presetScripts(imported.presetId).isEmpty())
        val copied = presetScripts(copy)
        assertEquals(
            rows.map { it.copy(rowId = 0, groupId = copied.first().groupId) },
            copied.map { it.copy(rowId = 0) })
        val merged = presets.importSillyTavernPreset(
            parsed,
            options.copy(strategy = SillyTavernImportStrategy.MergeIntoPreset, importRegex = false)
        )
        assertEquals(0, merged.regexCount)
        assertEquals(null, merged.lorebookId)
        assertTrue(presetScripts(merged.presetId).isEmpty())
    }

    private suspend fun presetScripts(id: Long) =
        mPrimary.getPromptPresetDao().getPreset(id)?.regexGroupId?.let { group ->
            mPrimary.getRegexScriptDao().entries(listOf(group))
        }.orEmpty()

    /** 脚本使用独立标准数组往返，手工删除来源预设时只跳过孤立文件。 */
    @Test
    fun regexScopesRoundTripAndMissingPresetIsSkipped() = runBlocking {
        val id = PromptPresetRepository(mPrimary).create(name = "Preset-2026", description = "")
        val character = mPrimary.getCharacterDao().insertOrReplace(
            Character(
                name = "Alice", avatar = "", characterTags = "[]", description = "",
                personality = "", scenario = "", firstMessages = "", examplesOfDialogue = "",
                postHistoryInstructions = ""
            )
        )
        val gson = Gson()
        val regex = RegexScriptRepository(mContext, gson, mPrimary, RegexScriptCodec(gson))

        // 全局替换不能删除预设和角色脚本，未授权的角色脚本只保存不执行。
        suspend fun bind(type: RegexOwnerType, ownerId: Long): Long {
            val key = type.name
            val group = regex.create(key, listOf(RegexScript(key, key, key, "replacement")))
            val settings = regex.settings(RegexDestination(type, ownerId))
            regex.save(settings, listOf(group), enabled = false)
            return group
        }

        val presetGroup = bind(RegexOwnerType.Preset, id)
        val characterGroup = bind(RegexOwnerType.Character, character)
        regex.updateScripts(RegexScriptTarget(groupId = 0)) {
            listOf(RegexScript("Global", "Global", "Global", "replacement"))
        }
        val chatId = mPrimary.getChatSessionDao().insertOrReplace(
            ChatSession(
                characterId = character,
                createTime = 1,
                latestTime = 1,
                title = "test",
                userNote = "",
                lorebookEntrySet = "[]"
            )
        )
        assertEquals(
            listOf("Global", "Preset"),
            regex.chat(chatId, id).map { it.script.id })
        val settings = regex.settings(RegexDestination(RegexOwnerType.Character, character))
        regex.save(settings, listOf(characterGroup), enabled = true)
        assertEquals(
            listOf("Global", "Preset", "Character"),
            regex.chat(chatId, id).map { it.script.id })

        // 检查归档路径及正文，排除写错文件再被错误恢复抵消的情况。
        val repository =
            PortableBackupRepository(
                mContext,
                mPrimary,
                BackupArchiveRepository(mContext, mPrimary)
            )
        val archive = File(mRoot, "regex.zip")
        val uri = Uri.fromFile(archive)
        repository.exportArchive(uri)
        val unpacked = File(mRoot, "regex-unpacked").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, uri, unpacked)
        fun ids(path: String): List<String> {
            val array = JSONArray(File(unpacked, path).readText())
            return List(array.length()) { array.getJSONObject(it).getString("id") }
        }
        assertEquals(listOf("Global"), ids("regex/global-scripts.json"))
        assertEquals(
            listOf("Preset"),
            ids(
                "regex/groups/" + presetScripts(id)
                    .single().groupId + ".json"
            )
        )
        listOf(0L, presetGroup, characterGroup).forEach { group ->
            regex.updateScripts(RegexScriptTarget(group)) { emptyList() }
        }
        repository.restoreArchive(uri)
        openPrimaryDatabase()
        val dao = mPrimary.getRegexScriptDao()
        assertEquals("Global", dao.getGlobalScripts().single().scriptId)
        assertEquals("Preset", presetScripts(id).single().scriptId)
        assertEquals("Character", dao.getCharacterScripts(character).single().scriptId)

        // 缺失父记录不能导致整个备份失败，也不能将专属脚本降级为全局。
        File(unpacked, "tables/prompt_presets.jsonl").writeText("")
        zipDirectory(unpacked, archive)
        val report = BackupReport()
        PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        ).restoreArchive(uri, report)
        openPrimaryDatabase()
        assertTrue(report.text().contains("missing regex owner"))
        assertTrue(presetScripts(id).isEmpty())
        assertEquals("Global", mPrimary.getRegexScriptDao().getGlobalScripts().single().scriptId)
    }

    /** 备份只保存业务行与文件，搜索派生数据不导出，完整恢复后默认关闭加速。 */
    @Test
    fun roundTripPreservesBusinessBackgroundAndPrivateFilesWithoutSearchData() = runBlocking {
        val presets = PromptPresetRepository(mPrimary)
        val presetId = presets.create(name = "Backup template", description = "Whole-set copy")
        presets.savePrompt(presetId, 1, PromptType.Main, "")
        presets.savePrompt(presetId, 2, PromptType.StoryMain, "\n  {{char}} custom story  \n")
        presets.activate(presetId)
        File(
            mRoot,
            "shared_prefs/" + AppModel.kotprefName + ".xml"
        ).writeText(
            """<map><long name="activePromptPresetId" value="$presetId" /><long name="activeAgentPolicyId" value="999" /></map>""",
        )
        val db = mPrimary.openHelper.writableDatabase
        db.execSQL(sql = "INSERT INTO search_chunks(rowid, kind, sourceId, parentId, revision, position, tokens) VALUES(42, 1, 7, 3, 1, 0, 'hello world')")
        db.execSQL("INSERT OR REPLACE INTO search_progress(kind, cursor, complete) VALUES(-2, 2, 1)")
        db.execSQL(
            sql = "INSERT INTO search_progress(kind, cursor, complete) VALUES(-1, ?, 1)",
            bindArgs = arrayOf(SearchTextCodec.FORMAT_VERSION),
        )
        for (kind in 1..3) db.execSQL(
            sql = "INSERT INTO search_progress(kind, cursor, complete) VALUES(?, 7, 1)",
            bindArgs = arrayOf(kind),
        )
        db.execSQL("INSERT INTO search_sources(kind, sourceId, parentId, revision, indexedRevision, deleted, dirty, changedTime) VALUES(1, 7, 3, 1, 1, 0, 0, 0)")
        SearchDatabaseCallback.onOpen(db)
        db.execSQL("CREATE TABLE backup_probe(id INTEGER PRIMARY KEY, payload BLOB, note TEXT)")
        db.execSQL("INSERT INTO backup_probe VALUES(9, X'010203', NULL)")
        // 背景文件通过实际仓库提交，验证新增关系表和附件索引不会丢失。
        val files = FileRepository(mContext, mPrimary)
        val prepared = files.prepareStream(
            "backup-test",
            ByteArrayInputStream("background".toByteArray()),
            "image/png"
        )
        PageBackgroundRepository(mPrimary, files).save(
            PageBackground(
                page = BackgroundPage.Story,
                blur = 37
            ), prepared
        )
        File(mContext.filesDir, "manifest.json").writeText("private file")
        val archive = File(mRoot, "snapshot.zip")
        PortableBackupRepository(
            mContext = mContext,
            mDatabase = mPrimary,
            mLegacyRepository = BackupArchiveRepository(
                mContext = mContext,
                mDatabase = mPrimary,
            ),
        ).exportArchive(Uri.fromFile(archive))
        ZipFile(archive).use { zip ->
            // 词条、来源、进度和 FTS 物理存储都可重建，不进入备份的数据文件。
            assertTrue(zip.entries().asSequence().none { it.name.contains("search_chunks_fts") })
            assertTrue(zip.getEntry("tables/search_chunks.jsonl") == null)
            assertTrue(zip.getEntry("tables/search_sources.jsonl") == null)
            assertTrue(zip.getEntry("tables/search_progress.jsonl") == null)
            assertTrue(zip.getEntry("manifest.json") != null)
            assertTrue(zip.entries().asSequence().none { it.name.contains("room_master_table") })
            val schemaEntry = zip.getEntry("app-data/database-schema.json")
            val schema =
                JSONObject(zip.getInputStream(schemaEntry).bufferedReader().use { it.readText() })
            assertTrue(
                schema.getJSONArray("objects").let { objects ->
                    (0 until objects.length()).none {
                        val name = objects.getJSONObject(it).optString("name")
                        name == "room_master_table" || name.startsWith("search_source_")
                            || name.startsWith("search_meta_")
                    }
                }
            )
        }
        presets.delete(presetId)
        db.execSQL("DELETE FROM search_chunks")
        db.execSQL("DELETE FROM backup_probe")
        File(mContext.filesDir, "manifest.json").writeText("changed")
        PortableBackupRepository(
            mContext = mContext,
            mDatabase = mPrimary,
            mLegacyRepository = BackupArchiveRepository(
                mContext = mContext,
                mDatabase = mPrimary,
            ),
        ).restoreArchive(Uri.fromFile(archive))
        openPrimaryDatabase()
        // 正文与 SP 选择分别随完整备份恢复，空串不能变回默认值。
        val restoredPreset = PromptPresetRepository(mPrimary).getDetail(presetId).snapshot
        assertTrue(
            File(mRoot, "shared_prefs/" + AppModel.kotprefName + ".xml").readText()
                .contains("value=\"$presetId\"")
        )
        assertEquals(presetId, restoredPreset.presetId)
        assertTrue(
            File(mRoot, "shared_prefs/" + AppModel.kotprefName + ".xml").readText()
                .contains("""name="activeAgentPolicyId" value="${AgentPolicy.BUILTIN_ID}""""),
        )
        assertEquals(3L, restoredPreset.revision)
        assertEquals("", restoredPreset.mainPrompt)
        assertEquals("\n  {{char}} custom story  \n", restoredPreset.storyMainPrompt)
        // 空检索结构仍须通过 Room 校验；之前的启用状态也不会随归档恢复。
        val restored = mPrimary.openHelper.writableDatabase
        restored.query("SELECT docid FROM search_chunks_fts WHERE search_chunks_fts MATCH 'hello'")
            .use { cursor ->
                assertFalse(cursor.moveToFirst())
            }
        restored.query("SELECT cursor FROM search_progress WHERE kind = -2").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(0L, cursor.getLong(0))
        }
        restored.query("SELECT (SELECT COUNT(*) FROM search_chunks), (SELECT COUNT(*) FROM search_sources)")
            .use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0L, cursor.getLong(0))
                assertEquals(0L, cursor.getLong(1))
            }
        restored.query("SELECT hex(payload), note FROM backup_probe WHERE id = 9").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("010203", cursor.getString(0))
            assertTrue(cursor.isNull(1))
        }
        assertEquals(
            "background",
            File(mContext.getDir("repository", 0), prepared.file.hash).readText()
        )
        assertEquals("private file", File(mContext.filesDir, "manifest.json").readText())
        assertTrue(FileRepository(mContext, mPrimary).getFileEntity(prepared.file.uuid) != null)
    }

    /** 无效归档必须在关闭或覆盖任何当前数据库之前拒绝。 */
    @Test
    fun invalidArchiveLeavesLiveDataReadable() = runBlocking {
        mPrimary.openHelper.writableDatabase.execSQL("CREATE TABLE backup_probe(value TEXT)")
        mPrimary.openHelper.writableDatabase.execSQL("INSERT INTO backup_probe VALUES('unchanged')")
        val archive = File(mRoot, "invalid.zip").apply { writeText("invalid archive") }
        val result = runCatching {
            PortableBackupRepository(
                mContext = mContext,
                mDatabase = mPrimary,
                mLegacyRepository = BackupArchiveRepository(
                    mContext = mContext,
                    mDatabase = mPrimary,
                ),
            ).restoreArchive(Uri.fromFile(archive))
        }
        assertTrue(result.isFailure)
        // 沿用恢复前的连接读取探针，确保拒绝归档时没有关闭或替换当前库。
        mPrimary.openHelper.readableDatabase.query("SELECT value FROM backup_probe").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("unchanged", cursor.getString(0))
        }
    }

    /** FTS4 暂存库正确通过完整性校验，恢复准备后仅保留可供手动重建的空结构。 */
    @Test
    fun stagedFtsDatabasePassesValidationAndStartsWithSearchDisabled() {
        val staged = File(mRoot, "staged-fts.sqlite")
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val candidate = Room.databaseBuilder(base, AppDatabase::class.java, staged.path).build()
        try {
            candidate.openHelper.writableDatabase.execSQL(
                sql = "INSERT INTO search_chunks(rowid, kind, sourceId, parentId, revision, position, tokens) " +
                    "VALUES(42, 1, 7, 3, 1, 0, 'hello world')",
            )
            candidate.openHelper.writableDatabase.execSQL("INSERT INTO search_progress(kind, cursor, complete) VALUES(-2, 2, 1)")
        } finally {
            candidate.close()
        }

        BackupDatabaseValidator.preparePrimaryForRestore(mContext, staged)

        // 重新打开暂存库，核对旧索引和构建进度都已失效。
        val reopened = Room.databaseBuilder(base, AppDatabase::class.java, staged.path).build()
        try {
            reopened.openHelper.readableDatabase.query(
                query = "SELECT docid FROM search_chunks_fts WHERE search_chunks_fts MATCH 'hello'",
            ).use { cursor ->
                assertFalse(cursor.moveToFirst())
            }
            reopened.openHelper.readableDatabase.query("SELECT cursor FROM search_progress WHERE kind = -2")
                .use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(0L, cursor.getLong(0))
                }
        } finally {
            reopened.close()
        }
    }

    /** 高版本备份不能触发应用的降级重建，也不能提前关闭当前连接。 */
    @Test
    fun futureDatabaseVersionLeavesLiveDataReadable() = runBlocking {
        assertRejectedBeforeReplacement("app-data/database-schema.json") { text ->
            JSONObject(text).put("userVersion", 999).toString()
        }
    }

    /** 结构错误的行不能被静默跳过，否则会产生不完整恢复。 */
    @Test
    fun malformedRowsLeaveLiveDataReadable() = runBlocking {
        assertRejectedBeforeReplacement("tables/backup_probe.jsonl") { "not json\n" }
    }

    /** 两种 Gemini 协议可以绑定同一模型，跨整库备份后仍按各自协议及高级配置发送。 */
    @Test
    fun geminiProtocolsRemainDistinctAcrossRestore() = runBlocking {
        val legacy = LLMProvider(
            name = "legacy",
            providerType = LLMProviderType.Gemini,
            protocol = LLMProviderProtocol.Gemini,
            baseUrl = "https://example.invalid",
            model = "same",
            requestBodyPatchJson = """{"generationConfig":{"thinkingConfig":{"includeThoughts":true}}}""",
        )
        val native = legacy.copy(
            name = "native", protocol = LLMProviderProtocol.GeminiInteractions,
            baseUrl = "https://example.invalid/v1", requestBodyPatchJson = "{}",
        )
        val legacyId = mPrimary.getLLMProviderDao().insertOrReplace(legacy)
        val nativeId = mPrimary.getLLMProviderDao().insertOrReplace(native)
        val repository = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        val uri = Uri.fromFile(File(mRoot, "gemini.zip"))
        // 先移除在线行，再恢复并重新打开 Room，避免误读原库数据。
        repository.exportArchive(uri)
        mPrimary.getLLMProviderDao().deleteProviderById(nativeId)
        mPrimary.getLLMProviderDao().deleteProviderById(legacyId)
        repository.restoreArchive(uri)
        openPrimaryDatabase()
        assertEquals(
            legacy.copy(id = legacyId),
            mPrimary.getLLMProviderDao().getProviderById(legacyId)
        )
        assertEquals(
            native.copy(id = nativeId),
            mPrimary.getLLMProviderDao().getProviderById(nativeId)
        )
    }

    /** 同一安装内完整恢复保留 HTTP 凭据与业务配置，撤销活动运行并清空旧检查点。 */
    @Test
    fun sameDeviceRestoreStopsRunsAndRetainsHttpCredentials() = runBlocking {
        val application = koinApplication {
            androidContext(mContext)
            modules(createAppModules(), module {
                single<AppDatabase> { mPrimary }
                single<RequestLogDatabase> { mLogs }
            })
        }
        try {
            val koin = application.koin
            val manager = koin.get<AgentRunManager>()
            manager.stopAll()
            val credentials = koin.get<ToolCredentialRepository>()
            val reference = credentials.save("private-http-fixture-key")
            val configurations = koin.get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(),
                "Backup HTTP",
                HttpToolConfigCodec.encode(
                    HttpToolConnection(
                        "https://example.com",
                        authMode = "Bearer",
                        credentialRef = reference
                    )
                )
            )
            configurations.save(connection)
            val tool = configurations.template(false).copy(connectionId = connection.id)
            configurations.save(tool)
            val character = mPrimary.getCharacterDao().insertOrReplace(
                Character(
                    name = "Agent backup",
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "[]",
                    examplesOfDialogue = "",
                    postHistoryInstructions = ""
                )
            )
            val chat = mPrimary.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = character,
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Backup",
                    userNote = "",
                    userPersonaId = 1
                )
            )
            val conversation = ConversationRef.Single(chat)
            val runs = koin.get<AgentRunRepository>()
            runs.setEnabled(conversation = conversation, enabled = true)
            val overrides = """{"http.${tool.id}":true,"ask_user":false}"""
            val policyId =
                runs.savePolicy(AgentPolicy(name = "Backup policy", toolOverridesJson = overrides))
            runs.activatePolicy(policyId)
            File(mRoot, "shared_prefs/" + AppModel.kotprefName + ".xml")
                .writeText("""<map><long name="activeAgentPolicyId" value="$policyId" /></map>""")
            mPrimary.withTransaction {
                koin.get<SceneStateRepository>().applyAgentProposal(
                    conversation,
                    0,
                    listOf(SceneStateChange(listOf("location"), JsonPrimitive("rain"))),
                    0
                )
            }
            val token = runs.start(conversation, character, 1)
            runs.checkpoint(
                token,
                JsonObject().apply { addProperty("fixture", "private-checkpoint-fixture") })
            assertEquals(
                "private-checkpoint-fixture",
                runs.readCheckpoint(token.runId)?.get("fixture")?.asString
            )
            mPrimary.getAgentRunDao().updateRun(
                requireNotNull(runs.get(token.runId)).copy(
                    state = AgentRunState.WaitingForUser,
                    expiresAt = System.currentTimeMillis() + 60_000
                )
            )
            // 完整备份保留连接引用，恢复时仍可读取同一安装中的密文。
            val archive = File(mRoot, "http-agent.zip")
            val backup = koin.get<PortableBackupRepository>()
            backup.exportArchive(Uri.fromFile(archive))
            ZipFile(archive).use { zip ->
                // 检查点数据经过加密，直接检查归档路径才能发现误导出的密文行。
                assertNull(zip.getEntry("tables/agent_run_checkpoints.jsonl"))
                zip.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
                    val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                    assertFalse(text.contains("private-checkpoint-fixture"))
                }
            }
            backup.restoreArchive(Uri.fromFile(archive))
            openPrimaryDatabase()
            assertEquals(connection, mPrimary.getToolConfigDao().connection(connection.id))
            assertEquals(tool.id, mPrimary.getToolConfigDao().tools().single().id)
            val restoredCredentials = ToolCredentialRepository(mContext)
            assertEquals("private-http-fixture-key", restoredCredentials.read(reference))
            // 引用本身不能重建已经删除的本机密文。
            credentials.delete(reference)
            assertNull(restoredCredentials.read(reference))
            val restored = requireNotNull(mPrimary.getAgentRunDao().run(token.runId))
            assertEquals(AgentRunState.Interrupted, restored.state)
            assertNull(restored.activeConversationKey)
            assertNull(
                AgentRunRepository(
                    mPrimary,
                    BuiltinToolRegistrations.catalog.defaultToolIds
                ).readCheckpoint(token.runId)
            )
            val restoredPolicy = requireNotNull(mPrimary.getAgentRunDao().policy(policyId))
            assertEquals("Backup policy", restoredPolicy.name)
            assertEquals(overrides, restoredPolicy.toolOverridesJson)
            assertTrue(
                File(mRoot, "shared_prefs/" + AppModel.kotprefName + ".xml").readText()
                    .contains("""name="activeAgentPolicyId" value="$policyId""""),
            )
            assertTrue(
                requireNotNull(
                    mPrimary.getSceneStateDao().get(conversation.key)
                ).stateJson.contains("rain")
            )
        } finally {
            application.koin.get<AgentApplicationScope>().scope.cancel()
            application.close()
        }
    }

    /** 全量恢复同时保留三类归属、开关和修订，损坏的记忆行会在替换主库前被拒绝。 */
    @Test
    fun memoryBackupRoundTripRejectsTamperedCurrentSnapshot() = runBlocking {
        val character = mPrimary.getCharacterDao().insertOrReplace(
            Character(
                name = "Archivist", avatar = "", characterTags = "[]", description = "",
                personality = "", scenario = "", firstMessages = "", examplesOfDialogue = "",
                postHistoryInstructions = ""
            )
        )
        val reader = mPrimary.getCharacterDao().insertOrReplace(
            requireNotNull(mPrimary.getCharacterDao().getCharacterById(character))
                .copy(id = 0, name = "Reader")
        )
        val single = mPrimary.getChatSessionDao().insertOrReplace(
            ChatSession(
                characterId = character, createTime = 1, latestTime = 1, lorebookEntrySet = "[]",
                title = "Archive", userNote = "", agentEnabled = true
            )
        )
        val group = mPrimary.getGroupChatSessionDao().insertOrReplace(
            GroupChatSession(title = "Group archive", createTime = 1, latestTime = 1)
        )
        mPrimary.getGroupChatMemberDao().insertOrIgnore(GroupChatMember(group, reader, 0))
        val memories = MemoryRepository(mPrimary)
        val common = memories.save(MemoryTarget.Character(character), MemoryDraft("Original"))
        val updated =
            memories.save(common.target, MemoryDraft("Common memory", pinned = true), common.ref, 1)
        val local = memories.save(
            MemoryTarget.Chat(single),
            MemoryDraft("Local memory", privateCharacterId = character)
        )
        val shared = memories.save(MemoryTarget.Group(group), MemoryDraft("Group memory"))
        val private = memories.save(
            shared.target,
            MemoryDraft("Private memory", privateCharacterId = reader),
        )
        memories.updateSettings(local.target, inherit = false, recall = true)
        val originalText = "The lighthouse is green."
        val sourceId = mPrimary.getChatMessageDao().insertOrReplace(
            ChatMessage(
                sessionId = single,
                createTime = 1,
                source = ChatMessage.Source.Char,
                content = originalText
            )
        )
        val derived = memories.saveAgent(
            local.target, MemoryDraft("Green lighthouse"), null, 0,
            listOf(
                MemorySourceFields(
                    revisionId = 0,
                    sourceKind = "ChatMessage",
                    confidence = "Observed",
                    sourceKey = "single/$single/$sourceId",
                    chatMessageId = sourceId,
                    createdAt = 1,
                    quote = originalText,
                    fingerprint = MemoryRestoreValidator.fingerprint(originalText)
                )
            )
        )
        val archive = File(mRoot, "memories.zip")
        val backup = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        backup.exportArchive(Uri.fromFile(archive))
        // 破坏归档快照后验证当前数据库仍可读，再使用原包执行真正的替换。
        val unpacked = File(mRoot, "unpacked-memories").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        val badRows = File(unpacked, "tables/memories.jsonl")
        val rows = badRows.readLines().map(::JSONObject)
        rows.single { it.getLong("id") == updated.ref.id }.put("body", "Inconsistent snapshot")
        badRows.writeText(rows.joinToString("\n", postfix = "\n"))
        val badArchive = File(mRoot, "invalid-memories.zip")
        zipDirectory(unpacked, badArchive)
        assertTrue(runCatching { backup.restoreArchive(Uri.fromFile(badArchive)) }.isFailure)
        assertEquals(
            "Common memory",
            memories.history(updated.target, updated.ref).first().fields.content.body
        )
        // 父角色文件缺失只能报错，普通外键修剪不得通过移除成员级联掉其私有记忆。
        val originalRows = File(unpacked, "tables/memories.jsonl")
        ZipFile(archive).use { zip ->
            zip.getInputStream(zip.getEntry("tables/memories.jsonl")).use { source ->
                originalRows.outputStream().use(source::copyTo)
            }
        }
        assertTrue(File(unpacked, "characters/Reader-$reader.json").delete())
        zipDirectory(unpacked, badArchive)
        assertTrue(runCatching { backup.restoreArchive(Uri.fromFile(badArchive)) }.isFailure)
        assertEquals(
            "Private memory",
            memories.history(private.target, private.ref).first().fields.content.body
        )
        // 保留记忆与索引原样，只编辑用户能直接打开的聊天 JSONL。
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        val transcript = File(unpacked, "chats").listFiles().orEmpty().single()
        val original = transcript.readText()
        assertTrue(original.contains(originalText))
        transcript.writeText(original.replace(originalText, "The lighthouse is red."))
        zipDirectory(unpacked, badArchive)
        memories.delete(updated.target, updated.ref, 2)
        val report = BackupReport()
        backup.restoreArchive(Uri.fromFile(badArchive), report)
        openPrimaryDatabase()
        assertTrue(report.text().contains("[WARN] Invalidated 1 memory sources"))
        assertEquals(
            "The lighthouse is red.",
            mPrimary.getChatMessageDao().getMessageById(sourceId)?.content
        )
        val restored = MemoryRepository(mPrimary)
        val changed = restored.history(local.target, derived.ref).first()
        assertFalse(changed.sources.single().valid)
        assertEquals("Disputed", changed.fields.content.status)
        assertEquals(
            listOf("Common memory", "Original"),
            restored.history(updated.target, updated.ref).map { it.fields.content.body })
        assertEquals(
            "UserEdit",
            restored.history(local.target, local.ref).first().sources.single().sourceKind
        )
        assertEquals(
            "Group memory",
            restored.history(shared.target, shared.ref).first().fields.content.body
        )
        assertTrue(requireNotNull(mPrimary.getChatSessionDao().getSessionById(single)).agentEnabled)
        assertFalse(restored.targetInfo(local.target).inherit)
        assertTrue(restored.targetInfo(local.target).recall)
    }

    /** 含剧情的单聊与群聊必须在分配新主键前拒绝歧义，原库始终可读。 */
    @Test
    fun duplicateConversationOrSceneBoundaryIsRejectedBeforeReplacement(): Unit = runBlocking {
        // 原会话有独立剧情，正文用于区分复制后改过的会话。
        val character = mPrimary.getCharacterDao().insertOrReplace(
            Character(
                name = "Archivist",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "[]",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
            )
        )
        val files = FileRepository(mContext, mPrimary)
        val runs = AgentRunRepository(mPrimary, BuiltinToolRegistrations.catalog.defaultToolIds)
        val scenes = SceneStateRepository(mPrimary, runs)
        val chats = ChatRepository(
            mPrimary, Gson(), MessageImageRepository(mPrimary, files),
            UserPersonaRepository(mPrimary, files), MemoryRepository(mPrimary), scenes
        )
        val id = chats.createSession(
            character,
            "Scene archive",
            "",
            lorebookEntryIds = emptyList(),
            userPersonaId = 1
        )
        val conversation = ConversationRef.Single(id)
        val floor = chats.createMessage(id, ChatMessage.Source.User, "Original message")
        mPrimary.withTransaction {
            runs.ensureConversationState(conversation)
            scenes.applyAgentProposal(
                conversation = conversation,
                expectedRevision = 0,
                changes = listOf(SceneStateChange(listOf("location"), JsonPrimitive("tower"))),
                boundary = floor,
            )
        }
        // 群聊与单聊允许使用相同的数字主键，但分别检查各自的消息及剧情。
        val group = mPrimary.getGroupChatSessionDao().insertOrReplace(
            GroupChatSession(title = "Group archive", createTime = 1, latestTime = 1)
        )
        mPrimary.getGroupChatMemberDao().insertOrIgnore(GroupChatMember(group, character, 0))
        val message = mPrimary.getGroupChatMessageDao().insertOrReplace(
            GroupChatMessage(
                sessionId = group, createTime = 1, source = GroupChatMessage.Source.User,
                content = "Original message", speakerNameSnapshot = "User",
            )
        )
        val groupConversation = ConversationRef.Group(group)
        mPrimary.withTransaction {
            runs.ensureConversationState(groupConversation)
            scenes.applyAgentProposal(
                conversation = groupConversation,
                expectedRevision = 0,
                changes = listOf(SceneStateChange(listOf("location"), JsonPrimitive("bridge"))),
                boundary = message,
            )
        }
        val backup = PortableBackupRepository(
            mContext, mPrimary, BackupArchiveRepository(mContext, mPrimary)
        )
        val archive = File(mRoot, "scene.zip")
        backup.exportArchive(Uri.fromFile(archive))
        val unpacked = File(mRoot, "scene-archive").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)

        // 只复制可编辑的文档，不改变通用表。每次拒绝后继续使用同一原库。
        for (directory in listOf("chats", "group-chats")) {
            checkDuplicateSceneDocuments(backup, unpacked, directory)
            assertEquals(
                "Original message",
                mPrimary.getChatMessageDao().getMessagesBySessionId(id).single().content
            )
            assertTrue(scenes.get(conversation).stateJson.contains("tower"))
            assertTrue(scenes.get(ConversationRef.Group(group)).stateJson.contains("bridge"))
        }
        // 原件未复制时可以完成替库，两个会话保留各自的剧情。
        backup.restoreArchive(Uri.fromFile(archive))
        openPrimaryDatabase()
        val dao = mPrimary.getSceneStateDao()
        assertTrue(requireNotNull(dao.get(conversation.key)).stateJson.contains("tower"))
        assertTrue(requireNotNull(dao.get(ConversationRef.Group(group).key)).stateJson.contains("bridge"))
    }

    private suspend fun checkDuplicateSceneDocuments(
        backup: PortableBackupRepository, unpacked: File, directory: String
    ) {
        val transcript = File(unpacked, directory).listFiles().orEmpty().single()
        val original = transcript.readText()
        assertTrue(original.contains("Original message"))
        val invalid = File(mRoot, "ambiguous.zip")
        suspend fun expectRejection(reason: String) {
            zipDirectory(unpacked, invalid)
            val error =
                runCatching { backup.restoreArchive(Uri.fromFile(invalid)) }.exceptionOrNull()
            assertTrue(
                error.toString(),
                error is IllegalArgumentException && error.message.orEmpty().contains(reason)
            )
        }

        // 不论副本排在原件前后，同一个原始 ID 都已无法安全归属。
        for (name in listOf("000-copy.jsonl", "zzz-copy.jsonl")) {
            val copy = File(transcript.parentFile, name)
            copy.writeText(original.replace("Original message", "Different message"))
            expectRejection("Ambiguous conversation owner")
            assertTrue(copy.delete())
        }
        // 仅复制消息时会话仍然唯一，剧情边界仍需单独检查。
        val line = original.lineSequence().single { it.contains("Original message") }
        transcript.appendText("\n" + line.replace("Original message", "Different message") + "\n")
        expectRejection("Ambiguous scene boundary")
        transcript.writeText(original)
    }

    /** 恢复手工修改的开关时，删除中间消息后仍须保留幸存楼层对应的剧情。 */
    @Test
    fun editedBooleanAndRemovedMiddleMessageRestoreWithSceneHistory(): Unit = runBlocking {
        val character = mPrimary.getCharacterDao().insertOrReplace(
            Character(
                name = "Archivist",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "[]",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
            )
        )
        val files = FileRepository(mContext, mPrimary)
        val runs = AgentRunRepository(mPrimary, BuiltinToolRegistrations.catalog.defaultToolIds)
        val scenes = SceneStateRepository(mPrimary, runs)
        val chats = ChatRepository(
            mPrimary, Gson(), MessageImageRepository(mPrimary, files),
            UserPersonaRepository(mPrimary, files), MemoryRepository(mPrimary), scenes
        )
        val id = chats.createSession(
            character,
            "Scene archive",
            "",
            lorebookEntryIds = emptyList(),
            userPersonaId = 1
        )
        val conversation = ConversationRef.Single(id)
        val first = chats.createMessage(id, ChatMessage.Source.User, "Before")
        val middle = chats.createMessage(id, ChatMessage.Source.Char, "Removed")
        val last = chats.createMessage(id, ChatMessage.Source.User, "After")
        mPrimary.withTransaction {
            runs.ensureConversationState(conversation)
            scenes.applyAgentProposal(
                conversation,
                0,
                listOf(SceneStateChange(listOf("location"), JsonPrimitive("gate"))),
                middle
            )
            scenes.applyAgentProposal(
                conversation,
                1,
                listOf(SceneStateChange(listOf("location"), JsonPrimitive("tower"))),
                last
            )
        }
        chats.deleteMessage(middle)

        // 归档允许手工改开关的 JSON 布尔值，剧情旧锚点仍必须对应幸存的楼层。
        val backup = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        val archive = File(mRoot, "scene.zip")
        backup.exportArchive(Uri.fromFile(archive))
        val unpacked = File(mRoot, "scene-archive").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        val transcript = File(unpacked, "chats").listFiles().orEmpty().single()
        val lines = transcript.readLines().toMutableList()
        val header = JSONObject(lines.first())
        header.getJSONObject("rpclient_backup").getJSONObject("session").put("agentEnabled", true)
        lines[0] = header.toString()
        transcript.writeText(lines.joinToString("\n", postfix = "\n"))
        zipDirectory(unpacked, archive)
        backup.restoreArchive(Uri.fromFile(archive))
        openPrimaryDatabase()
        assertTrue(requireNotNull(mPrimary.getChatSessionDao().getSessionById(id)).agentEnabled)
        assertEquals(
            listOf(first, last),
            mPrimary.getChatMessageDao().getMessagesBySessionId(id).map { it.id })
        assertEquals(
            listOf(first, last),
            mPrimary.getSceneStateDao().revisions(conversation.key)
                .map { it.effectiveAfterMessageId })
        assertTrue(
            requireNotNull(
                mPrimary.getSceneStateDao().get(conversation.key)
            ).stateJson.contains("tower")
        )
    }

    /** 群记忆提升后离群，再走完整 ZIP 导出与数据库替换恢复也不能丢失证据或失败。 */
    @Test
    fun promotedMemoryRestoresAfterLeavingSourceGroup() = runBlocking {
        // 建立可实际移出一人的群聊，来源完全使用群消息而非用户独立确认。
        val characters = listOf("Departing", "Remaining", "Other").map { name ->
            mPrimary.getCharacterDao().insertOrReplace(
                Character(
                    name = name,
                    avatar = "",
                    characterTags = "[]",
                    description = "",
                    personality = "",
                    scenario = "",
                    firstMessages = "",
                    examplesOfDialogue = "",
                    postHistoryInstructions = "",
                )
            )
        }
        val files = FileRepository(mContext, mPrimary)
        val memories = MemoryRepository(mPrimary)
        val groups = GroupChatRepository(
            mPrimary,
            Gson(),
            MessageImageRepository(mPrimary, files),
            UserPersonaRepository(mPrimary, files),
            memories,
            mScenes = SceneStateRepository(
                mPrimary,
                AgentRunRepository(mPrimary, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        val group = mPrimary.getGroupChatSessionDao()
            .insertOrReplace(GroupChatSession(title = "Source", createTime = 1, latestTime = 1))
        mPrimary.getGroupChatMemberDao().insertOrReplaceAll(characters.mapIndexed { index, id ->
            GroupChatMember(
                group,
                id,
                index
            )
        })
        val message = mPrimary.getGroupChatMessageDao().insertOrReplace(
            GroupChatMessage(
                sessionId = group, createTime = 1, source = GroupChatMessage.Source.User,
                content = "Original group evidence", speakerNameSnapshot = "User",
            )
        )
        val source = memories.save(
            MemoryTarget.Group(group),
            MemoryDraft("Promoted fact", privateCharacterId = characters.first())
        )
        val revision = mPrimary.getMemoryDao().revisions(source.ref.id).single()
        mPrimary.openHelper.writableDatabase.execSQL(
            "DELETE FROM memory_sources WHERE revisionId = ?",
            arrayOf(revision.id)
        )
        mPrimary.getMemoryDao().insertSources(
            listOf(
                MemorySourceEntity(
                    fields = MemorySourceFields(
                        revisionId = revision.id,
                        sourceKind = "GroupMessage",
                        confidence = "Observed",
                        sourceKey = "group/$message",
                        groupMessageId = message,
                        fingerprint = MemoryRestoreValidator.fingerprint("Original group evidence"),
                        quote = "Original group evidence",
                        createdAt = 1,
                    )
                )
            )
        )
        val promoted = memories.promote(source.target, source.ref, 1, characters.first())
        groups.removeMember(group, characters.first(), expectedMemoryCount = 1)

        // 真实备份恢复会重新执行整库业务校验；先删除在线条目以验证归档确实还原了它。
        val archive = File(mRoot, "promoted-after-removal.zip")
        val backup = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        backup.exportArchive(Uri.fromFile(archive))
        memories.delete(promoted.target, promoted.ref, 1)
        backup.restoreArchive(Uri.fromFile(archive))
        openPrimaryDatabase()
        val restored = MemoryRepository(mPrimary).history(promoted.target, promoted.ref).single()
        assertEquals("Promoted fact", restored.fields.content.body)
        assertEquals("PromotedSnapshot", restored.sources.single().sourceKind)
        assertEquals("Original group evidence", restored.sources.single().quote)
        assertNull(restored.sources.single().groupMessageId)
        assertTrue(
            mPrimary.getGroupChatMemberDao().getMembers(group)
                .none { it.characterId == characters.first() })
        assertEquals(
            "Original group evidence",
            mPrimary.getGroupChatMessageDao().getMessageById(message)?.content
        )
        MemoryRestoreValidator.validate(mPrimary.openHelper.writableDatabase)
    }

    /** 完整备份保留多开场白的空段与空白，旧 v3 未带扩展的角色仍可恢复。 */
    @Test
    fun characterGreetingsRoundTripWithoutLosingLocalSegments() = runBlocking {
        val greetings = listOf(
            "  Hello\n<START> Second🙂 <START><START> Third <START>",
            "<START>Second",
            "Legacy hello",
            ""
        )
        val database = mPrimary.openHelper.writableDatabase
        // 同时保留备用开场白，确认附加主开场白不会被合并到另一个业务字段。
        greetings.forEachIndexed { index, firstMessages ->
            database.execSQL(
                "INSERT INTO character(id, name, avatar, characterTags, description, personality, scenario, " +
                    "firstMessages, examplesOfDialogue, postHistoryInstructions, alternateGreetings) " +
                    "VALUES(?, ?, '', '[]', '', '', '', ?, '', '', ?)",
                arrayOf<Any>(index + 1, "Greeting-$index", firstMessages, "[\"Alternate\"]")
            )
        }
        val archive = File(mRoot, "greetings.zip")
        val repository = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        repository.exportArchive(Uri.fromFile(archive))
        val unpacked = File(mRoot, "unpacked-greetings").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        val legacyCard = File(unpacked, "characters/Greeting-2-3.json")
        val legacyDocument = JSONObject(legacyCard.readText())
        legacyDocument.getJSONObject("rpclient_backup").remove("additionalFirstMessages")
        legacyCard.writeText(legacyDocument.toString())
        zipDirectory(unpacked, archive)

        // 经过真实数据库替换与重新打开后验证原始字段，避免仅验证序列化表面结构。
        repository.restoreArchive(Uri.fromFile(archive))
        openPrimaryDatabase()
        mPrimary.openHelper.readableDatabase.query(
            "SELECT firstMessages, alternateGreetings FROM character ORDER BY id"
        ).use { cursor ->
            greetings.forEach { expected ->
                assertTrue(cursor.moveToNext())
                assertEquals(expected, cursor.getString(0))
                assertEquals("[\"Alternate\"]", cursor.getString(1))
            }
            assertFalse(cursor.moveToNext())
        }
    }

    /** 超大模型正文和原始 HTTP 凭据不进入归档，也不影响业务备份的成功。 */
    @Test
    fun requestLogsAreExcludedFromPortableBackup() = runBlocking {
        val database = mLogs.openHelper.writableDatabase
        database.execSQL(
            "INSERT INTO llm_request_logs VALUES(7, 1, 'test', 'Custom', 'OpenAICompatible', " +
                "'model', 0, CAST(zeroblob(16777217) AS TEXT), 'private-model-response')"
        )
        seedHttpLog()
        val archive = File(mRoot, "without-logs.zip")
        PortableBackupRepository(mContext, mPrimary, BackupArchiveRepository(mContext, mPrimary))
            .exportArchive(Uri.fromFile(archive))

        // 直接检查压缩包，避免恢复端过滤旧日志掩盖导出泄漏。
        ZipFile(archive).use { zip ->
            zip.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
                assertFalse(entry.name.contains("request-log") || entry.name.contains("request_logs"))
                val text = zip.getInputStream(entry).bufferedReader().use { it.readText() }
                assertFalse(text.contains("private-model-response") || text.contains("private-http"))
            }
        }
    }

    /** 旧版清单中的日志项无需解压或校验，业务文件仍须通过原有摘要检查。 */
    @Test
    fun legacyChecksumManifestSkipsOnlyRequestLogs() {
        val stage = File(mRoot, "legacy-manifest").apply { mkdirs() }
        val schema = File(stage, "schema.json").apply { writeText("{}") }
        val manifest = JSONObject().put(
            schema.name, JSONObject().put("size", schema.length())
                .put("sha256", BackupArchiveFiles.sha256(schema))
        )
        val oldLogs = listOf(
            "database/request-logs/schema.json",
            "database/request-logs/tables/llm_request_logs.jsonl",
            "app-data/request-log-schema.json",
            "app-data/request-logs.jsonl",
        )
        // 兼容两种旧目录布局，日志条目的清单信息不再用于恢复。
        oldLogs.forEach { path ->
            File(stage, path).apply { parentFile!!.mkdirs() }.writeText("obsolete")
            manifest.put(path, JSONObject())
        }
        val archive = File(mRoot, "legacy-manifest.zip")
        zipDirectory(stage, archive)
        val unpacked = File(mRoot, "legacy-extracted").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        assertTrue(oldLogs.none { File(unpacked, it).exists() })
        BackupArchiveFiles.validateChecksums(unpacked, manifest)
        File(unpacked, schema.name).writeText("[]")
        assertTrue(runCatching {
            BackupArchiveFiles.validateChecksums(
                unpacked,
                manifest
            )
        }.isFailure)
    }

    /** 旧归档即使携带不可解析的日志，也必须恢复业务数据并保留当前两类日志。 */
    @Test
    fun legacyRequestLogsAreIgnoredAndLocalLogsStayOpen() = runBlocking {
        val archive = File(mRoot, "legacy-logs.zip")
        val repository =
            PortableBackupRepository(
                mContext,
                mPrimary,
                BackupArchiveRepository(mContext, mPrimary)
            )
        File(mContext.filesDir, "probe").writeText("from archive")
        repository.exportArchive(Uri.fromFile(archive))
        val unpacked = File(mRoot, "unpacked").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        File(unpacked, "app-data/request-log-schema.json").writeText("invalid schema")
        File(unpacked, "request-logs").mkdirs()
        File(unpacked, "request-logs/llm_request_logs.jsonl").writeText("invalid log")
        zipDirectory(unpacked, archive)

        // 归档创建后才产生的本地日志必须保留，防止误用空库替换。
        File(mContext.filesDir, "probe").writeText("local")
        val id = seedHttpLog()
        mLogs.openHelper.writableDatabase.execSQL(
            "INSERT INTO llm_request_logs VALUES(7, 1, 'test', 'Custom', 'OpenAICompatible', " +
                "'model', 0, 'local request', 'local response')"
        )
        repository.restoreArchive(Uri.fromFile(archive))
        assertEquals("from archive", File(mContext.filesDir, "probe").readText())
        assertTrue(mLogs.isOpen)
        val http = mLogs.getHttpRequestLogDao()
        assertEquals("private-http-header", http.find(id)?.requestHeaders)
        assertEquals("private-http-body", http.chunk(id, false, 0)?.decodeToString())
        val model = mLogs.getLLMRequestLogDao()
        assertEquals("local response", model.getResponseJsonChunk(7, 1, 32)?.decodeToString())
    }

    private fun seedHttpLog(): Long {
        val dao = mLogs.getHttpRequestLogDao()
        val id = dao.insert(
            HttpRequestLog(
                startedAt = 1, method = "POST", url = "https://example.invalid",
                requestHeaders = "private-http-header",
            )
        )
        // 请求头和正文分表保存，恢复时需同时验证两处日志的处理结果。
        dao.append(
            HttpLogChunk(
                id,
                response = false,
                position = 0,
                bytes = "private-http-body".toByteArray()
            )
        )
        return id
    }

    /** 手动编辑角色卡、删除另一个角色文件后，恢复结果必须以文件内容为准。 */
    @Test
    fun editedAndDeletedCharacterFilesAreHonoured() = runBlocking {
        val db = mPrimary.openHelper.writableDatabase
        val columns = "id, name, avatar, characterTags, description, personality, scenario, " +
            "firstMessages, examplesOfDialogue, postHistoryInstructions"
        db.execSQL("INSERT INTO character($columns) VALUES(5, 'Alice', '', '[]', 'desc', '', '', 'Hello', '', '')")
        db.execSQL("INSERT INTO character($columns) VALUES(6, 'Bob', '', '[]', 'desc', '', '', 'Hello', '', '')")
        db.execSQL("UPDATE character SET firstMessages = 'Hello<START>Second<START>Third' WHERE id = 5")
        db.execSQL(
            "INSERT INTO chat_sessions(id, characterId, createTime, latestTime, lorebookEntrySet, title, " +
                "userNote, userName, userDescription, worldInfoStateJson, autoSummaryPaused, includeCharacterExamples, userPersonaId) " +
                "VALUES(15, 5, 1, 2, '', 'Alice chat', '', 'User', '', '{}', 0, 0, 1)"
        )
        db.execSQL(
            "INSERT INTO chat_sessions(id, characterId, createTime, latestTime, lorebookEntrySet, title, " +
                "userNote, userName, userDescription, worldInfoStateJson, autoSummaryPaused, includeCharacterExamples, userPersonaId) " +
                "VALUES(16, 6, 1, 2, '', 'Bob chat', '', 'User', '', '{}', 0, 1, 1)"
        )
        val archive = File(mRoot, "snapshot.zip")
        val repository = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        repository.exportArchive(Uri.fromFile(archive))
        val unpacked = File(mRoot, "unpacked").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        val cards = File(unpacked, "characters").listFiles().orEmpty()
        val alice = cards.first { it.name.startsWith("Alice-") }
        val bob = cards.first { it.name.startsWith("Bob-") }
        // 直接修改压缩包中的角色卡，保留其余索引以检验恢复时的取值优先级。
        val card = JSONObject(alice.readText())
        card.getJSONObject("data").put("name", "Alicia")
        card.getJSONObject("data").put("first_mes", "Edited first")
        alice.writeText(card.toString())
        assertTrue(bob.delete())
        zipDirectory(unpacked, archive)

        val report = BackupReport()
        repository.restoreArchive(Uri.fromFile(archive), report)
        openPrimaryDatabase()
        mPrimary.openHelper.readableDatabase.query("SELECT id, name, firstMessages FROM character ORDER BY id")
            .use {
                assertTrue(it.moveToFirst())
                assertEquals(5L, it.getLong(0))
                assertEquals("Alicia", it.getString(1))
                assertEquals("Edited first<START>Second<START>Third", it.getString(2))
                assertFalse(it.moveToNext())
            }
        assertTrue(report.text().isNotBlank())
        mPrimary.openHelper.readableDatabase.query(
            "SELECT title, includeCharacterExamples FROM chat_sessions ORDER BY id"
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("Alice chat", cursor.getString(0))
            assertEquals(0, cursor.getInt(1))
            assertFalse(cursor.moveToNext())
        }
        assertTrue(report.text().contains("chat skipped", ignoreCase = true))
    }

    /** 完整归档应保存独立默认项、三个入口的绑定及两个覆盖列的原始状态。 */
    @Test
    fun personaBindingsAndNullableOverridesSurviveRestore() = runBlocking {
        val personas = UserPersonaRepository(mPrimary, FileRepository(mContext, mPrimary))
        val initial = personas.active().id
        val second = personas.create("Mira")
        personas.describe(second, "Archivist")
        val character = mPrimary.getCharacterDao().insertOrReplace(
            Character(
                name = "Guide",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "Welcome",
                examplesOfDialogue = "",
                postHistoryInstructions = ""
            )
        )
        val session = ChatSession(
            characterId = character, createTime = 1, latestTime = 1,
            title = "original", lorebookEntrySet = "[]", userNote = "", userPersonaId = second,
            userDescription = " {{user}} "
        )
        val chat = mPrimary.getChatSessionDao().insertOrReplace(session)
        // 用跟随默认人设的会话区分未设置、空描述和显式别名。
        val alias = mPrimary.getChatSessionDao().insertOrReplace(
            session.copy(
                title = "alias",
                userPersonaId = -1L,
                userName = "  Alias  ",
                userDescription = ""
            )
        )
        val group = mPrimary.getGroupChatSessionDao().insertOrReplace(
            GroupChatSession(
                title = "Group",
                createTime = 1,
                latestTime = 1,
                userPersonaId = initial,
                userName = "Captain"
            )
        )
        val writer = StoryRepository(mPrimary)
        val story = writer.createStoryWithConfiguration(
            "Story",
            emptyList(),
            emptyList(),
            userPersonaId = second
        )
        val disabled = writer.createStory("Other")
        val backup = PortableBackupRepository(
            mContext,
            mPrimary,
            BackupArchiveRepository(mContext, mPrimary)
        )
        val uri = Uri.fromFile(File(mRoot, "personas.zip"))
        backup.exportArchive(uri)
        personas.select(initial)
        personas.describe(second, "changed")
        backup.restoreArchive(uri)
        openPrimaryDatabase()
        val dao = mPrimary.getUserPersonaDao()
        val restoredPersonas = UserPersonaRepository(mPrimary, FileRepository(mContext, mPrimary))
        assertEquals(second, dao.active().id)
        assertEquals("Archivist", dao.active().description)
        val chats = mPrimary.getChatSessionDao()
        val inherited = requireNotNull(chats.getSessionById(chat))
        assertEquals(null, inherited.userName)
        assertEquals(" {{user}} ", inherited.userDescription)
        assertEquals("Mira", restoredPersonas.resolve(inherited).name)
        val overridden = requireNotNull(chats.getSessionById(alias))
        assertEquals(-1L, overridden.userPersonaId)
        assertEquals("  Alias  ", overridden.userName)
        assertEquals("", overridden.userDescription)
        assertEquals("Archivist", restoredPersonas.resolve(overridden).description)
        dao.select(initial)
        assertEquals(dao.active().description, restoredPersonas.resolve(overridden).description)
        assertEquals("  Alias  ", restoredPersonas.resolve(overridden).name)
        val restoredGroup =
            mPrimary.getGroupChatSessionDao().getAllSessions().single { it.id == group }
        assertEquals(initial, restoredGroup.userPersonaId)
        assertEquals("Captain", restoredGroup.userName)
        assertEquals(null, restoredGroup.userDescription)
        assertEquals(second, mPrimary.getStoryDao().getStory(story)?.userPersonaId)
        assertEquals(-1L, mPrimary.getStoryDao().getStory(disabled)?.userPersonaId)
    }

    /** 完整恢复保留同图的独立 UUID，恢复后清空人设头像仍可读取角色头像。 */
    @Test
    fun personaAvatarRestorePreservesIndependentFileReferences() = runBlocking {
        val files = FileRepository(mContext, mPrimary)
        val personas = UserPersonaRepository(mPrimary, files)
        val personaId = personas.active().id
        val bytes = "shared avatar".toByteArray()
        val personaAvatar = files.saveFile(bytes, "image/png")
        val characterAvatar = files.saveFile(bytes, "image/png")
        assertNotEquals(personaAvatar, characterAvatar)
        personas.setAvatar(personaId, personaAvatar)
        val characterId = mPrimary.getCharacterDao().insertOrReplace(
            Character(
                name = "Guide", avatar = characterAvatar, characterTags = "[]",
                description = "", personality = "", scenario = "", firstMessages = "",
                examplesOfDialogue = "", postHistoryInstructions = ""
            )
        )

        // 两处引用在完整归档中保留各自的 UUID，共享的图片字节仅存一份。
        val backup = PortableBackupRepository(
            mContext, mPrimary, BackupArchiveRepository(mContext, mPrimary)
        )
        val uri = Uri.fromFile(File(mRoot, "persona-avatars.zip"))
        backup.exportArchive(uri)
        backup.restoreArchive(uri)
        openPrimaryDatabase()
        val restored = FileRepository(mContext, mPrimary)
        assertEquals(personaAvatar, mPrimary.getUserPersonaDao().get(personaId).avatarFileUuid)
        assertEquals(
            characterAvatar,
            mPrimary.getCharacterDao().getCharacterById(characterId)?.avatar
        )
        val hash = requireNotNull(restored.getFileEntity(personaAvatar)).hash
        assertEquals(hash, restored.getFileEntity(characterAvatar)?.hash)
        assertEquals(2, mPrimary.getFileDao().countByHash(hash))

        // 使用恢复后的仓库清空头像，角色索引及原图均应保留。
        UserPersonaRepository(mPrimary, restored).setAvatar(personaId, null)
        assertNull(mPrimary.getUserPersonaDao().get(personaId).avatarFileUuid)
        assertNull(restored.getFileEntity(personaAvatar))
        assertEquals(1, mPrimary.getFileDao().countByHash(hash))
        assertArrayEquals(bytes, requireNotNull(restored.getFile(characterAvatar)).readBytes())
    }

    /** 新旧格式都必须覆盖停机、替换初始化及替换成功后的清理失败。 */
    @Test
    fun shutdownFailuresRequireRestartForBothArchiveFormats() = runBlocking {
        // 同一份隔离主库分别导出可编辑归档和旧 SQLite 快照。
        val portable = File(mRoot, "portable.zip")
        PortableBackupRepository(mContext, mPrimary, BackupArchiveRepository(mContext, mPrimary))
            .exportArchive(Uri.fromFile(portable))
        mPrimary.close()
        val directory = File(mRoot, "legacy")
        val snapshot = File(directory, "database/primary.sqlite")
        mContext.getDatabasePath("primary.sqlite").copyTo(snapshot)
        File(directory, "manifest.json").writeText(
            JSONObject()
                .put("format", "rpclient-backup").put("version", 1)
                .put("databaseSha256", BackupArchiveFiles.sha256(snapshot)).toString()
        )
        val legacy = File(mRoot, "legacy.zip")
        zipDirectory(directory, legacy)

        // 每轮都重建 Room 和后台管理器，避免上一轮停机状态干扰测试。
        for (archive in listOf(portable, legacy)) {
            for (stage in RestoreFailure.entries) {
                openPrimaryDatabase()
                try {
                    verifyShutdownFailure(archive, stage, legacy = archive == legacy)
                } finally {
                    mPrimary.close()
                }
            }
        }
    }

    private enum class RestoreFailure { Before, Replace, After }

    /** 在真实生命周期中注入失败，核验重启标记、原始原因及数据库关闭时机。 */
    private suspend fun verifyShutdownFailure(
        archive: File,
        stage: RestoreFailure,
        legacy: Boolean
    ) {
        mPrimary.openHelper.writableDatabase
        val failure = IOException("Restore fixture")
        var calls = 0
        val application = koinApplication {
            androidContext(mContext)
            modules(createAppModules(), module {
                single<AppDatabase> { mPrimary }
                single<RequestLogDatabase> { mLogs }
                single {
                    AgentDataLifecycle({
                        // 生命周期只在进入停机和完成清理时分别取一次管理器。
                        calls++
                        if (stage == RestoreFailure.Before || calls == 2) throw failure
                        if (stage == RestoreFailure.Replace) {
                            // 仅删除本测试刚校验的暂存文件，让替换器在关库前的预检失败。
                            val prefix = if (legacy) "backup-restore-" else "portable-restore-"
                            val directory = mContext.cacheDir.listFiles().orEmpty()
                                .single { it.name.startsWith(prefix) }
                            val path = if (legacy) "database/primary.sqlite" else "primary.sqlite"
                            check(File(directory, path).delete())
                        }
                        get<AgentRunManager>()
                    }, get(), get(), get(), get(), get(), get(), get(), get())
                }
            })
        }
        try {
            // 直接调用两种格式的公开入口，避免旧包被上层重复解压。
            val uri = Uri.fromFile(archive)
            val error = runCatching {
                if (legacy) application.koin.get<BackupArchiveRepository>().restoreArchive(uri)
                else application.koin.get<PortableBackupRepository>().restoreArchive(uri)
            }.exceptionOrNull()
            assertTrue("$stage: $error", error is BackupRestoreException && error.restartRequired)
            assertEquals(if (stage == RestoreFailure.After) 2 else 1, calls)
            if (stage == RestoreFailure.Replace) {
                assertEquals("Restore source is missing.", error?.cause?.message)
            } else {
                assertSame(failure, error?.cause)
                assertTrue(
                    BackupReport().statusMessage(requireNotNull(error))
                        .contains("File read or write failed")
                )
            }
            assertEquals(stage != RestoreFailure.After, mPrimary.isOpen)
        } finally {
            application.koin.get<AgentApplicationScope>().scope.cancel()
            application.koin.get<WorldBookVectorDatabase>().close()
            application.close()
        }
    }

    /** 已标明回滚状态的异常不应被重新包装而丢失诊断。 */
    @Test
    fun shutdownPreservesExistingRestartException() = runBlocking {
        val original = BackupRestoreException("Fixture rollback", restartRequired = true)
        val failure = runCatching { finishRestoreAfterIndexStop(null) { throw original } }
        assertSame(original, failure.exceptionOrNull())
    }

    /** 替换中途失败时，回滚快照必须包含关闭前仍位于 WAL 的已提交数据。 */
    @Test
    fun rollbackPreservesCommittedWalRows() = runBlocking {
        val database = mPrimary.openHelper.writableDatabase
        database.execSQL("CREATE TABLE backup_probe(value TEXT)")
        database.execSQL("INSERT INTO backup_probe VALUES('committed before close')")
        val staged = File(mRoot, "staged.sqlite").apply { writeText("replacement") }
        val other = File(mRoot, "other").apply { writeText("other replacement") }
        val blocker = File(mRoot, "blocked-parent").apply { writeText("not a directory") }
        // 先替换数据库，再通过不可写入的第二个目标确定性触发回滚。
        val result = runCatching {
            BackupDataReplacer.replace(
                rollback = File(mRoot, "rollback"),
                replacements = listOf(
                    BackupReplacement(
                        source = staged,
                        target = mContext.getDatabasePath("primary.sqlite"),
                        isDatabase = true,
                    ),
                    BackupReplacement(other, File(blocker, "child")),
                ),
            ) { mPrimary.close() }
        }
        assertTrue(result.exceptionOrNull() is BackupRestoreException)
        openPrimaryDatabase()
        mPrimary.openHelper.readableDatabase.query("SELECT value FROM backup_probe").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("committed before close", cursor.getString(0))
        }
    }

    /** 修改归档内文件后重新打包，确认结构错误会在覆盖当前数据之前被拒绝。 */
    private suspend fun assertRejectedBeforeReplacement(
        path: String,
        transform: (String) -> String
    ) {
        val archive = File(mRoot, "snapshot.zip")
        val repository = PortableBackupRepository(
            mContext = mContext,
            mDatabase = mPrimary,
            mLegacyRepository = BackupArchiveRepository(
                mContext = mContext,
                mDatabase = mPrimary,
            ),
        )
        mPrimary.openHelper.writableDatabase.execSQL("CREATE TABLE backup_probe(value TEXT)")
        mPrimary.openHelper.writableDatabase.execSQL("INSERT INTO backup_probe VALUES('unchanged')")
        repository.exportArchive(Uri.fromFile(archive))
        val unpacked = File(mRoot, "unpacked").apply { mkdirs() }
        BackupArchiveFiles.extractArchive(mContext, Uri.fromFile(archive), unpacked)
        // 只替换目标文件，确保恢复失败来自待验证的归档内容。
        val changed = File(unpacked, path)
        changed.writeText(transform(changed.readText()))
        zipDirectory(unpacked, archive)
        assertTrue(runCatching { repository.restoreArchive(Uri.fromFile(archive)) }.isFailure)
        mPrimary.openHelper.readableDatabase.query("SELECT value FROM backup_probe").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("unchanged", cursor.getString(0))
        }
    }

    private fun openPrimaryDatabase() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        mPrimary = Room.databaseBuilder(
            base,
            AppDatabase::class.java,
            mContext.getDatabasePath("primary.sqlite").path
        ).withTestPersonas()
            .addCallback(SearchDatabaseCallback)
            .build()
    }

    /** 把解包目录重新压成 ZIP，模拟用户用外部工具编辑后的归档。 */
    private fun zipDirectory(directory: File, target: File) {
        ZipOutputStream(target.outputStream()).use { zip ->
            directory.walkTopDown().drop(1).forEach { file ->
                val name = file.relativeTo(directory).invariantSeparatorsPath
                zip.putNextEntry(ZipEntry(if (file.isDirectory) "$name/" else name))
                if (file.isFile) file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
    }
}
