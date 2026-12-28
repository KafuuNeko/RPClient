package me.kafuuneko.rpclient.libs.room.repository

import android.net.Uri
import java.io.File
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.feature.worldbookedit.model.WorldBookEditForm
import me.kafuuneko.rpclient.libs.character.LorebookArchiveLimitException
import me.kafuuneko.rpclient.libs.character.LorebookCodec
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LorebookRepositoryTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: LorebookRepository

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = LorebookRepository(mAppDatabase = database, mGson = Gson(), mContext = context)
    }

    @After
    fun tearDown() {
        database.close()
    }

    /** 单条归档超过游标窗口时，聊天仍可搜索和触发条目，兼容数据保留在库中。 */
    @Test
    fun chatReadsOversizedEntryWithoutLoadingArchives(): Unit = runBlocking {
        val extra = "x".repeat(1_230_000)
        val draft = LorebookCodec(Gson()).parseLorebook(
            """{"name":"Book","entries":{"0":{"key":["topic"],"content":"abc","vectorized":true,"extensions":{"extra":"$extra"}}}}"""
        )
        val id = repository.saveImport(draft)
        val entry =
            repository.getRuntimeLorebooks().single { it.lorebook.id == id }.entries.single()
        assertEquals("abc", entry.content)
        assertEquals(listOf("topic"), entry.getKeywordList())
        assertTrue(entry.vectorized)
        // 单独读取两列的长度，防止回归测试本身再次把大行装入游标。
        database.openHelper.readableDatabase.query(
            "SELECT length(rawJson), length(extensionsJson) FROM lorebook_entries WHERE id = ?",
            arrayOf(entry.id)
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.getLong(0) > extra.length)
            assertTrue(cursor.getLong(1) > extra.length)
        }
    }

    /** 正文本身超过窗口且结尾恰好为整块时，运行、向量、详情必须取得相同原文。 */
    @Test
    fun largeContentSurvivesRuntimeAndVectorReads(): Unit = runBlocking {
        val content = "文".repeat(786_432)
        val draft = LorebookCodec(Gson()).parseLorebook(
            """{"entries":{"1":{"key":["topic"],"content":"$content","vectorized":true}}}"""
        )
        val book = repository.saveImport(draft)
        val current = repository.getRuntimeLorebooks().single().entries.single()
        assertEquals(content, current.content)
        assertEquals("{}", current.rawJson)

        // 观察、构建、发布复核分别走全量、按书、按主键的向量投影。
        assertEquals(content, repository.observeVectorEntries().first().single().content)
        assertEquals(content, repository.vectorEntries(book).single().content)
        assertEquals(content, repository.vectorEntries(listOf(current.id)).single().content)
        val selected = repository.getVisibleEntries(setOf(current.id), setOf(book))
        assertEquals(content, selected.single().content)
        assertEquals(content, repository.getEntryById(current.id)?.content)
    }

    /** 历史大 JSON 能从文档入口重导入；同一本书超过 ZIP 成员限制时保留原目标文件。 */
    @Test
    fun largeStandaloneExportRoundTripsAndOversizedZipLeavesDestinationIntact() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("worldbook-roundtrip-", ".json", context.cacheDir)
        try {
            val content = "A".repeat(65_536)
            val draft =
                LorebookCodec(Gson()).parseLorebook("""{"name":"Large","entries":{"0":{"content":"$content"}}}""")
            val id =
                repository.saveImport(draft.copy(entries = List(132) { draft.entries.single() }))
            val uri = Uri.fromFile(file)
            repository.exportToUri(id, uri)
            assertTrue(file.length() > 8L * 1024 * 1024)
            val restored = repository.readImportItemsFromUri(uri).drafts.single()
            assertEquals(132, restored.entries.size)
            assertTrue(restored.entries.all { it.content == content })
            // 导出失败必须发生在打开并截断目标之前。
            file.writeText("original")
            val error =
                runCatching { repository.exportArchiveToUri(listOf(id), uri) }.exceptionOrNull()
            assertTrue(error is LorebookArchiveLimitException)
            assertEquals("original", file.readText())
        } finally {
            file.delete()
        }
        Unit
    }

    @Test
    fun deletingLorebookClearsCharacterAssociations() = runBlocking {
        val lorebookId = repository.createLorebook("Linked lorebook")
        val characterId = database.getCharacterDao().insertOrReplace(
            data = Character(
                name = "Character",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
                characterLorebookId = lorebookId,
            ),
        )

        repository.deleteLorebook(lorebookId)

        assertEquals(
            0L,
            database.getCharacterDao().getCharacterById(characterId)?.characterLorebookId,
        )
    }

    @Test
    fun renamingLorebookThroughEditFormPreservesStoredFields() = runBlocking {
        val original = Lorebook(
            name = "Imported",
            description = "Description",
            scanDepth = 8,
            tokenBudget = 320,
            recursiveScanning = true,
            extensionsJson = """{"custom":true}""",
        )
        val lorebookId = repository.saveLorebook(original)
        val stored = repository.getLorebookById(lorebookId)
            ?: error("Lorebook should exist")
        val edited = WorldBookEditForm.from(stored, emptyList())
            .copy(name = "Renamed")
            .toLorebook()

        repository.saveLorebook(edited)

        assertEquals(stored.copy(name = "Renamed"), repository.getLorebookById(lorebookId))
    }
}
