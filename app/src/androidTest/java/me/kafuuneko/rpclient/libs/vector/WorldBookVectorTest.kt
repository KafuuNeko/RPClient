package me.kafuuneko.rpclient.libs.vector

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonParser
import java.io.File
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.system.measureNanoTime
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.createAppModules
import me.kafuuneko.rpclient.libs.chat.ChatReplyPreparer
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyPreparer
import me.kafuuneko.rpclient.libs.llm.embedding.EmbeddingClient
import me.kafuuneko.rpclient.libs.llm.embedding.VectorException
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingHeaders
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.worldbook.WorldBookGenerationType
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** 隔离的主库、设备库和 HTTP 夹具，验证只有明确授权的文本会离开本地流程。 */
@RunWith(AndroidJUnit4::class)
class WorldBookVectorTest {
    private val mContext: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val mPrimary =
        Room.inMemoryDatabaseBuilder(mContext, AppDatabase::class.java).withTestPersonas().build()
    private val mFile = File(mContext.cacheDir, UUID.randomUUID().toString())
    private val mBooks = LorebookRepository(mPrimary, Gson(), mContext)
    private val mRequests = CopyOnWriteArrayList<List<String>>()
    private val mOptions = VectorOptions("Local", "https://example.invalid/v1", "fixture", null)
    private lateinit var mDatabase: WorldBookVectorDatabase
    private lateinit var mRepository: VectorRepository
    private lateinit var mIndex: VectorIndexManager
    private lateinit var mService: VectorRecallService

    @Volatile
    private var mDimension = 2

    @Volatile
    private var mDelay = 0L

    @Volatile
    private var mCode = 200

    /** 由本地拦截器合成协议响应，禁止访问真实服务。 */
    @Before
    fun open() {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val buffer = Buffer()
            requireNotNull(chain.request().body).writeTo(buffer)
            val request = JsonParser.parseString(buffer.readUtf8()).asJsonObject
            val input = request.getAsJsonArray("input").map { it.asString }
            mRequests.add(input)
            if (mDelay > 0) Thread.sleep(mDelay)
            val data = input.mapIndexed { index, text ->
                val vector = if (text == "unrelated") listOf(
                    0,
                    1
                ) else List(mDimension) { if (it == 0) 1 else 0 }
                mapOf("index" to index, "embedding" to vector)
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(mCode).message("fixture")
                .body(Gson().toJson(mapOf("data" to data)).toResponseBody()).build()
        }.build()
        // 每次重开都重新从磁盘读取端点和已提交的缓存。
        mDatabase =
            Room.databaseBuilder(mContext, WorldBookVectorDatabase::class.java, mFile.path).build()
        mRepository = VectorRepository(mDatabase, EmbeddingClient(http))
        mService = VectorRecallService(mRepository)
        mIndex = VectorIndexManager(mRepository, mBooks)
    }

    /** 先等待任务结束，避免清理文件与异步写入竞争。 */
    @After
    fun close() = runBlocking {
        mIndex.beforeRestore()
        mDatabase.close()
        mPrimary.close()
        mContext.deleteDatabase(mFile.path)
        Unit
    }

    private suspend fun authorize(): VectorSettings {
        val config =
            mRepository.saveProfile(null, mOptions, embeddingHeaders("fixture", "X-Test: value"))
        assertFalse(String(requireNotNull(config.encryptedHeaders)).contains("fixture"))
        val prefs = mRepository.settings().preferences
        assertFalse(prefs.enabled)
        assertFalse(prefs.autoIndex)
        return mRepository.configure(prefs.copy(enabled = true))
    }

    private suspend fun start(book: Long) {
        mIndex.start(mIndex.prepare(setOf(book), rebuild = false))
    }

    private suspend fun enable(enabled: Boolean) =
        mRepository.configure(mRepository.settings().preferences.copy(enabled = enabled))

    private suspend fun entry(book: Long, content: String): LorebookEntry {
        val row = LorebookEntry(
            lorebookId = book, name = "unused", keywords = "[]",
            secondaryKeywords = "[]", order = 1, depth = 0, category = "[]",
            content = content, vectorized = true
        )
        return row.copy(id = mBooks.saveEntry(row))
    }

    private suspend fun recall(
        entries: List<LorebookEntry>,
        turn: VectorRecallTurn? = VectorRecallTurn()
    ) =
        mService.recall(turn, entries, WorldBookGenerationType.Normal) {
            listOf(
                "old",
                "海港",
                "",
                "码头"
            )
        }

    /**
     * 队列结束与 Room 发布新索引分别到达，等待两者同时满足断言。
     *
     * @param book 被观察的世界书。
     * @param ready 已完成索引的条目数。
     * @param pending 仍待索引的条目数。
     */
    private suspend fun awaitIndex(book: Long, ready: Int, pending: Int = 0) {
        withTimeout(8000) {
            mIndex.statuses().first { statuses ->
                val status = statuses[book] ?: return@first false
                !status.running && status.ready == ready && status.pending == pending && status.failed == 0
            }
        }
    }

    /** 同地址不同模型分别持有缓存；切换、删除和旧确认都不能静默改发正文。 */
    @Test
    fun switchingProfilesKeepsIndexesAndRevokesPermissions() = runBlocking {
        val first = authorize()
        val original = requireNotNull(first.profile)
        val book = mBooks.createLorebook("port")
        val item = entry(book, "harbor")
        start(book)
        awaitIndex(book, ready = 1)
        val stale = mIndex.prepare(setOf(book), rebuild = true)
        val other = mRepository.saveProfile(
            source = original, options = mOptions.copy(name = "B", model = "alternate"),
            headers = null, duplicate = true,
        )
        assertNotEquals(original.spaceId, other.spaceId)
        assertEquals(1, mIndex.pendingBooks(other))
        assertEquals(0, mIndex.pendingBooks(original))
        val count = mRequests.size
        // 创建新连接不改变默认项；切换后旧确认和新查询都不得提交。
        mRepository.select(first.revision, other)
        mIndex.start(stale)
        awaitIndex(book, ready = 0, pending = 1)
        assertFalse(mRepository.settings().preferences.enabled)
        assertFalse(recall(listOf(item)).queried)
        val second = mRepository.settings()
        mRepository.select(second.revision, original)
        awaitIndex(book, ready = 1)
        assertEquals(count, mRequests.size)
        // 手动重建会重送正文，删除默认连接后保留其他配置但不自动选中。
        mIndex.start(mIndex.prepare(setOf(book), rebuild = true))
        awaitIndex(book, ready = 1)
        assertEquals(count + 1, mRequests.size)
        mRepository.delete(mRepository.settings().revision, original)
        val catalog = mRepository.catalog()
        assertEquals(null, catalog.settings.profile)
        assertEquals(other.profileId, catalog.profiles.single().profileId)
        assertEquals(0L, mDatabase.vectors().payloadBytes())
    }

    /** 只有已授权且本次保存的正文可以自动上传，排队后编辑的内容不能顶替用户确认的批次。 */
    @Test
    fun automaticIndexIsScopedAndIndependentOfChat() = runBlocking {
        val first = authorize()
        val book = mBooks.createLorebook("port")
        val a = entry(book, "harbor")
        val b = entry(book, "private")
        mIndex.afterSave(book, a.id)
        assertEquals(1, mRequests.size)
        val prefs = first.preferences.copy(enabled = false, autoIndex = true)
        mRepository.configure(prefs)
        mIndex.afterSave(book, a.id)
        awaitIndex(book, ready = 1, pending = 1)
        assertEquals(listOf("harbor"), mRequests.last())
        assertFalse(recall(listOf(a)).queried)
        // 同文复用，不补建未明确保存的条目。
        mIndex.afterSave(book, a.id)
        awaitIndex(book, ready = 1, pending = 1)
        val pending = mIndex.prepare(setOf(book), rebuild = false)
        mBooks.updateEntryContent(b.id, "changed")
        mIndex.start(pending)
        awaitIndex(book, ready = 1, pending = 1)
        assertEquals(2, mRequests.size)
        // 单本禁用既不发自动索引也不参与发言时的候选收集。
        val disabled = Lorebook(id = book, name = "port", vectorEnabled = false)
        mBooks.saveLorebook(disabled)
        mIndex.afterSave(book, b.id)
        val active = enable(true)
        val result = mService.recall(
            turn = VectorRecallTurn(), entries = listOf(a), type = WorldBookGenerationType.Normal,
            books = mapOf(book to disabled),
        ) { listOf("query") }
        assertFalse(result.queried)
        assertEquals(2, mRequests.size)
        mRepository.revoke()
        assertTrue(active.preferences.autoIndex)
        assertFalse(mRepository.settings().preferences.autoIndex)
    }

    /** 测试失败保持原连接；改名不丢失缓存，批量构建不重复处理同文。 */
    @Test
    fun failedProbeAndRenamePreserveTheDefaultSpace() = runBlocking {
        val config = authorize()
        val first = mBooks.createLorebook("one")
        val second = mBooks.createLorebook("two")
        entry(first, "shared")
        entry(second, "shared")
        mIndex.start(mIndex.prepare(setOf(first, second), rebuild = false))
        awaitIndex(first, ready = 1)
        awaitIndex(second, ready = 1)
        assertEquals(2, mRequests.size)
        // 故障不能将未经验证的新服务发布成默认连接。
        mCode = 401
        val error = runCatching {
            mRepository.saveProfile(config.profile, mOptions.copy(model = "bad"), null)
        }.exceptionOrNull()
        assertEquals(VectorFailure.Unauthorized, (error as VectorException).failure)
        assertEquals(config.spaceId, mRepository.settings().spaceId)
        mCode = 200
        val renamed = mRepository.saveProfile(config.profile, mOptions.copy(name = "renamed"), null)
        assertEquals(config.spaceId, renamed.spaceId)
        assertEquals(0, mIndex.pendingBooks(renamed))
        assertTrue(mRepository.settings().preferences.enabled)
    }

    /** 同文复用和当前范围投影独立，恢复或改写相同 ID 时不能复用旧正文。 */
    @Test
    fun incrementalIndexAndScopedRecall() = runBlocking {
        val book = mBooks.createLorebook("one")
        val a = entry(book, "  harbor  ")
        val b = entry(book, "harbor")
        val c = entry(book, "unrelated")
        val other = entry(mBooks.createLorebook("two"), "harbor")
        val config = authorize()
        assertTrue(recall(listOf(a)).pending)
        assertEquals(listOf(listOf("RPClient embedding test")), mRequests.toList())
        start(book)
        withTimeout(8000) { mIndex.statuses().first { it[book]?.completed == true } }
        assertEquals(listOf("harbor", "unrelated"), mRequests.last())
        // 无真实回复用途、无可用条目和关闭查询均不能发起网络请求。
        recall(listOf(a), turn = null)
        recall(listOf(b.copy(disabled = true), a.copy(delayUntilRecursion = true)))
        enable(false)
        recall(listOf(a))
        enable(true)
        assertEquals(2, mRequests.size)
        val turn = VectorRecallTurn()
        val first = recall(listOf(a, b, c, other), turn)
        assertEquals(listOf(a.id, b.id, other.id), first.scores.keys.toList())
        assertEquals(listOf(other.id), recall(listOf(other), turn).scores.keys.toList())
        assertEquals(listOf("码头\n海港"), mRequests.last())
        assertEquals(3, mRequests.size)

        // 偏好更新不更换空间，正文更新只重建改写的条目。
        val updated = mRepository.configure(mRepository.settings().preferences.copy(limit = 1))
        assertEquals(config.spaceId, updated.spaceId)
        mBooks.updateEntryContent(a.id, "changed")
        assertTrue(recall(listOf(a.copy(content = "changed"))).pending)
        assertEquals(3, mRequests.size)
        start(book)
        withTimeout(8000) {
            while (mRequests.size < 4) delay(10)
            mIndex.statuses().first { it[book]?.completed == true }
        }
        assertEquals(listOf("changed"), mRequests.last())
        mCode = 429
        assertEquals(VectorFailure.RateLimited, recall(listOf(b)).failure)
        mCode = 200
        mDimension = 3
        assertEquals(VectorFailure.Dimension, recall(listOf(b)).failure)
        assertFalse(mRepository.settings().preferences.enabled)
    }

    /** 已有缓存的条目手动重建返回 413 输入错误时，旧向量继续保留，但状态必须报告失败且撤销完成标记。 */
    @Test
    fun manualRebuildInputErrorIsNotMaskedByExistingCache() = runBlocking {
        authorize()
        val book = mBooks.createLorebook("rebuild-failure")
        val item = entry(book, "harbor")
        start(book)
        withTimeout(8000) { mIndex.statuses().first { it[book]?.completed == true } }

        // 模拟手动重建时服务端返回 413，状态需保留旧缓存同时暴露本次输入错误。
        mCode = 413
        mIndex.start(mIndex.prepare(setOf(book), rebuild = true))
        val failedStatus = withTimeout(8000) {
            mIndex.statuses().first { statuses ->
                val status = statuses[book] ?: return@first false
                !status.running && status.failure == VectorFailure.Input
            }.getValue(book)
        }
        assertEquals(1, failedStatus.ready)
        assertEquals(0, failedStatus.failed)
        assertFalse(failedStatus.completed)

        // 修改条目正文后指纹变化，不应沿用旧内容的重建失败标记。
        mBooks.updateEntryContent(item.id, "updated harbor")
        val editedStatus = withTimeout(8000) {
            mIndex.statuses().first { statuses ->
                val status = statuses[book] ?: return@first false
                status.pending == 1 && status.failure == null
            }.getValue(book)
        }
        assertEquals(0, editedStatus.ready)
        assertFalse(editedStatus.completed)
    }

    /** 超长条目不上传，查询期间关闭开关或切换空间均不能使用旧响应。 */
    @Test
    fun changesWhileInFlightDiscardOldResults() = runBlocking {
        val config = authorize()
        val book = mBooks.createLorebook("changing")
        val valid = entry(book, "port")
        entry(book, "界".repeat(6000))
        start(book)
        withTimeout(8000) {
            mIndex.statuses().first {
                val status = it[book]
                status?.ready == 1 && status.failed == 1 && !status.running
            }
        }
        assertEquals(listOf("port"), mRequests.last())

        // 等待夹具收到请求后，模拟用户在另一页关闭召回。
        mDelay = 500
        val waiting = async { recall(listOf(valid)) }
        withTimeout(4000) { while (mRequests.size < 3) delay(10) }
        enable(false)
        assertEquals(VectorFailure.Changed, waiting.await().failure)

        // 修改模型时旧构建已经发出，返回的向量不能发布到新空间。
        mBooks.updateEntryContent(valid.id, "new text")
        start(book)
        withTimeout(4000) { while (mRequests.size < 4) delay(10) }
        mRepository.saveProfile(config.profile, mOptions.copy(model = "new"), null)
        val changed = mRepository.settings().preferences
        assertFalse(changed.enabled)
        assertFalse(changed.autoIndex)
        mIndex.beforeRestore()
        assertEquals(0L, mDatabase.vectors().payloadBytes())
    }

    /** 取消、重开、恢复撤权和手动重置分别验证批次与空间边界。 */
    @Test
    fun cancelKeepsCommittedBatchesAndRestoreRevokes() = runBlocking {
        val config = authorize()
        val book = mBooks.createLorebook("batch")
        val entries = (1..18).map { entry(book, "input-$it") }
        mDelay = 350
        start(book)
        withTimeout(8000) { while (mRequests.size < 3) delay(10) }
        mIndex.cancel(book)
        withTimeout(8000) { mIndex.statuses().first { it[book]?.running == false } }
        mDelay = 0
        mDatabase.close()
        open()
        assertEquals(16, mIndex.statuses().first().getValue(book).ready)
        start(book)
        withTimeout(8000) { mIndex.statuses().first { it[book]?.completed == true } }
        assertEquals(2, mRequests.last().size)
        // 撤权不删除缓存，重新授权后可以复用。
        mIndex.beforeRestore()
        val restored = mRepository.settings()
        assertFalse(restored.preferences.enabled)
        assertTrue(recall(entries).scores.isEmpty())
        val enabled = enable(true)
        assertEquals(5, recall(entries).scores.size)
        val reset = mRepository.reset(enabled.revision)
        assertNotEquals(config.spaceId, reset.spaceId)
        assertTrue(recall(entries).pending)
        val changed =
            mRepository.saveProfile(
                reset.profile,
                mOptions.copy(url = "https://other.invalid"),
                null
            )
        assertFalse(mRepository.settings().preferences.enabled)
        assertTrue(changed.encryptedHeaders == null)
    }

    /** 走真实的单聊与群聊准备器，验证旧回复、摘要、代写和非当前成员的私有世界书不会进入请求。 */
    @Test
    fun preparersUseOnlyCurrentMessagesAndSpeakerScope() = runBlocking {
        val app = koinApplication {
            androidContext(mContext)
            modules(createAppModules(), module {
                single<AppDatabase> { mPrimary }
                single<VectorRecallService> { mService }
            })
        }
        try {
            authorize()
            val book = mBooks.createLorebook("visible")
            val visible = entry(book, "harbor")
            val other = entry(mBooks.createLorebook("private"), "harbor")
            start(book)
            withTimeout(8000) { mIndex.statuses().first { it[book]?.completed == true } }

            // 两名成员引用相同的向量，但激活只能落在本轮发言者的条目上。
            val actor = Character(
                id = 1, name = "Alice", avatar = "", characterTags = "[]", description = "profile",
                personality = "", scenario = "", firstMessages = "[]", examplesOfDialogue = "",
                postHistoryInstructions = "", characterLorebookId = book,
            )
            mPrimary.getCharacterDao().insertOrReplace(actor)
            mPrimary.getCharacterDao().insertOrReplace(
                actor.copy(
                    id = 2,
                    name = "Bob",
                    characterLorebookId = other.lorebookId
                )
            )
            val provider = LLMProvider(
                name = "test",
                model = "test",
                baseUrl = "https://example.invalid",
                providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible
            )
            checkSingle(app.koin.get(), provider, visible)
            checkGroup(app.koin.get(), provider, visible, other)
        } finally {
            app.close()
        }
    }

    /** 单聊重生成排除旧回复；重复读取检查结果、摘要和代写均不增加查询。 */
    private suspend fun checkSingle(
        preparer: ChatReplyPreparer,
        provider: LLMProvider,
        entry: LorebookEntry
    ) {
        val templates = PromptTemplateSnapshot.defaults()
        mPrimary.getChatSessionDao().insertOrReplace(
            ChatSession(
                id = 1, characterId = 1, createTime = 1, latestTime = 2,
                title = "chat", userNote = "", lorebookEntrySet = "[${entry.id}]"
            )
        )
        mPrimary.getChatMessageDao().insertOrReplaceAll(
            listOf(
                ChatMessage(1, 1, 1, ChatMessage.Source.User, "pier"),
                ChatMessage(2, 1, 2, ChatMessage.Source.System, "system"),
                ChatMessage(3, 1, 3, ChatMessage.Source.Char, "replaced")
            )
        )
        val request = preparer.prepare(
            sessionId = 1, generationMode = PromptGenerationMode.Regenerate, excludedMessageId = 3,
            templates = templates, providerOverride = provider, vectorTurn = VectorRecallTurn(),
        )
        assertEquals(listOf("pier"), mRequests.last())
        assertTrue(request.inspection.vectorRows().single().included)
        val count = mRequests.size
        preparer.prepare(
            sessionId = 1,
            templates = templates,
            providerOverride = provider,
            summaryInstruction = "summarize"
        )
        preparer.prepare(
            sessionId = 1, templates = templates, providerOverride = provider,
            generationMode = PromptGenerationMode.Impersonate, userWritingDraft = "private"
        )
        assertEquals(count, mRequests.size)

        // 端点出错仍能生成普通关键词请求。
        mCode = 401
        mBooks.saveEntry(entry.copy(keywords = """["pier"]""", scanDepth = 3))
        val fallback = preparer.prepare(
            sessionId = 1,
            templates = templates,
            providerOverride = provider,
            vectorTurn = VectorRecallTurn()
        )
        assertEquals(VectorFailure.Unauthorized, fallback.inspection.vectorRecall.failure)
        assertTrue(fallback.request.messages.any { it.content.contains("harbor") })
        mCode = 200
    }

    /** 群聊下一位发言者看到本批新提交的历史，但不能命中前一位发言者的专属条目。 */
    private suspend fun checkGroup(
        preparer: GroupChatReplyPreparer,
        provider: LLMProvider,
        first: LorebookEntry,
        second: LorebookEntry
    ) {
        mPrimary.getGroupChatSessionDao().insertOrReplace(GroupChatSession(1, "group", 1, 1))
        mPrimary.getGroupChatMemberDao()
            .insertOrReplaceAll(listOf(GroupChatMember(1, 1, 0), GroupChatMember(1, 2, 1)))
        val user = GroupChatMessage(
            1,
            1,
            1,
            GroupChatMessage.Source.User,
            "dock",
            speakerNameSnapshot = "User"
        )
        mPrimary.getGroupChatMessageDao().insertOrReplace(user)
        // 固定群聊历史，只切换本轮发言者，验证候选来自各自关联的世界书。
        suspend fun speak(id: Long) = preparer.prepare(
            sessionId = 1, templates = PromptTemplateSnapshot.defaults(),
            generationMode = GroupChatGenerationMode.Normal, providerOverride = provider,
            vectorTurn = VectorRecallTurn(),
        ) { members -> members.first { it.character.id == id } }
        assertEquals(setOf(first.id), speak(1).result.inspection.vectorRecall.scores.keys)
        assertEquals(listOf("dock"), mRequests.last())
        mPrimary.getGroupChatMessageDao().insertOrReplace(
            user.copy(
                id = 2,
                createTime = 2,
                content = "hello",
                source = GroupChatMessage.Source.Character,
                speakerCharacterId = 1,
                speakerNameSnapshot = "Alice"
            )
        )
        assertEquals(setOf(second.id), speak(2).result.inspection.vectorRecall.scores.keys)
        assertEquals(listOf("hello\ndock"), mRequests.last())
    }

    /** 实机测量文件库重开后的首次扫描和热读 p95，不包含网络、日志和条目导入。 */
    @Test
    fun measureLocalScan() = runBlocking {
        val vector = FloatArray(1536).apply { this[0] = 1f }
        val blob = vector.vectorBlob()
        val now = System.currentTimeMillis()
        mDimension = 1536
        val config = authorize()
        val rows = (1..2000).map {
            CachedEmbedding(
                config.spaceId,
                vectorHash("body-$it"),
                1536,
                blob,
                now
            )
        }
        for (count in listOf(100, 500, 2000)) {
            // 冷读重开 Room 文件，系统页缓存仍由 Android 管理。
            val ids = rows.take(count)
                .mapIndexed { index, row -> row.contentHash to listOf(index.toLong()) }.toMap()
            mDatabase.vectors().insert(rows.take(count))
            mDatabase.close()
            open()
            val times = (0..20).map {
                measureNanoTime {
                    val available = mRepository.available(config, ids.keys)
                    val ranking = VectorRanking(vector, .6, 5)
                    mRepository.scan(config, available) {
                        ranking.accept(
                            it,
                            ids.getValue(it.contentHash)
                        )
                    }
                    assertEquals(listOf(0L, 1L, 2L, 3L, 4L), ranking.result().keys.toList())
                } / 1_000_000.0
            }
            val disk = listOf(
                mFile,
                File(mFile.path + "-wal"),
                File(mFile.path + "-shm")
            ).sumOf { it.length() }
            Log.i(
                "WorldBookScan",
                "count=$count coldMs=${times.first()} p95Ms=${
                    times.drop(1).sorted()[18]
                } diskBytes=$disk"
            )
        }
    }
}
