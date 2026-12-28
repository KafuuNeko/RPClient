package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.chibatching.kotpref.Kotpref
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.llm.adapter.trySaveLog
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.entity.LLMRequestLog
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LLMRequestLogRepositoryTest {
    private lateinit var database: RequestLogDatabase
    private lateinit var repository: LLMRequestLogRepository
    private var previousDebugMode = false
    private var previousAutoPrune = true

    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        Kotpref.init(context)
        previousDebugMode = AppModel.debugModeEnabled
        previousAutoPrune = AppModel.debugLogAutoPruneEnabled
        AppModel.debugModeEnabled = true
        AppModel.debugLogAutoPruneEnabled = true
        database = Room.inMemoryDatabaseBuilder(context, RequestLogDatabase::class.java).build()
        repository = LLMRequestLogRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
        AppModel.debugModeEnabled = previousDebugMode
        AppModel.debugLogAutoPruneEnabled = previousAutoPrune
    }

    /** 同毫秒页边界与后台新日志并存时，不能重复或跳过旧记录。 */
    @Test
    fun insertsBetweenPagesDoNotShiftTheLastVisibleLog() = runBlocking {
        val log = LLMRequestLog(
            createTime = 10L,
            providerName = "fixture",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            model = "model",
            isStreaming = false,
            requestJson = "{}",
            responseJson = "{}",
        )
        val dao = database.getLLMRequestLogDao()
        val ids = dao.insertOrReplaceAll(listOf(log.copy(createTime = 9L), log, log, log))
        val first = repository.getLogOverviews(previewLength = 8, limit = 2)
        // 新记录比已显示页更新，继续滚动只应读到其余旧日志。
        dao.insertOrReplace(log.copy(createTime = 11L))
        val last = first.last()
        val next = repository.getLogOverviews(
            previewLength = 8,
            limit = 2,
            before = RequestLogBoundary(createTime = last.createTime, id = last.id),
        )
        assertEquals(ids.reversed(), (first + next).map { it.id })
    }

    @Test
    fun saveReadAndDelete_persistsRawRequestAndResponse() = runBlocking {
        val sentinel = "PRIVATE_SENTINEL_92f1"
        val requestJson = """{"messages":[{"role":"user","content":"$sentinel"}]}"""
        val responseJson = """{"choices":[{"message":{"content":"$sentinel"}}]}"""
        val id = repository.saveLog(
            provider = LLMProviderConfig(
                name = "Local",
                providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible,
                baseUrl = "https://example.invalid",
                model = "model",
            ),
            model = "model",
            isStreaming = false,
            requestJson = requestJson,
            responseJson = responseJson,
        )

        val logs = repository.getLogOverviews(previewLength = 24, limit = 50)
        assertTrue(id > 0)
        assertEquals(1, logs.size)
        assertEquals(requestJson.take(24), logs.single().requestPreview)
        assertEquals(responseJson.take(24), logs.single().responsePreview)
        assertEquals(requestJson, repository.getRequestJson(id))
        assertEquals(responseJson, repository.getResponseJson(id))

        repository.deleteAll()
        assertTrue(repository.getLogOverviews(previewLength = 24, limit = 50).isEmpty())
        assertEquals(null, repository.getRequestJson(id))
        assertEquals(null, repository.getResponseJson(id))
    }

    @Test
    fun saveLog_doesNotPersistWhenDebugModeIsDisabled() = runBlocking {
        AppModel.debugModeEnabled = false

        val id = repository.saveLog(
            provider = LLMProviderConfig(
                name = "Local",
                providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible,
                baseUrl = "https://example.invalid",
                model = "model",
            ),
            model = "model",
            isStreaming = false,
            requestJson = "raw request",
            responseJson = "raw response",
        )

        assertEquals(0L, id)
        assertTrue(repository.getLogOverviews(previewLength = 24, limit = 50).isEmpty())
    }

    /** 普通模式不求值日志正文，已取消的调用也不能进入挂起的收尾阶段。 */
    @Test
    fun disabledDebug_skipsSerializationAndCancellableContextSwitch() = runBlocking {
        AppModel.debugModeEnabled = false
        val provider = LLMProviderConfig(
            name = "Local",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.invalid",
            model = "model",
        )
        var serialized = false
        var returned = false
        // 取消后若执行了 withContext，调用将无法自然到达 returned 赋值。
        val job = launch {
            currentCoroutineContext().cancel()
            repository.trySaveLog(provider, "model", true, "{}", responseJson = {
                serialized = true
                "{}"
            })
            returned = true
        }
        job.join()
        assertTrue(returned)
        assertEquals(false, serialized)
        assertTrue(repository.getLogOverviews(previewLength = 24, limit = 50).isEmpty())
    }

    /** 调试开启时仍能在取消后的收尾阶段求值并保存已采集正文。 */
    @Test
    fun enabledDebug_savesLazyPayloadAfterCancellation() = runBlocking {
        val provider = LLMProviderConfig(
            name = "Local",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.invalid",
            model = "model",
        )
        var serializations = 0
        // 与流式取消路径相同，调用前已经取消，只有局部写入仍受保护。
        val job = launch {
            currentCoroutineContext().cancel()
            repository.trySaveLog(provider, "model", true, "{}", responseJson = {
                serializations++
                "[{\"content\":\"partial\"}]"
            })
        }
        job.join()
        val saved = repository.getLogOverviews(previewLength = 24, limit = 50).single()
        assertEquals(1, serializations)
        assertEquals("[{\"content\":\"partial\"}]", repository.getResponseJson(saved.id))
    }

    /** 大于数据库窗口的正文必须通过分块读取，摘要与 UTF-8 正文均可独立读取。 */
    @Test
    fun largeLog_roundTripsAcrossCursorChunksAndPreviews() = runBlocking {
        val content = "中😀\n".repeat(350_000)
        val request = "{\"content\":\"" + content.replace("\n", "\\n") + "\"}"
        val provider = LLMProviderConfig(
            name = "Local",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.invalid",
            model = "model",
        )
        // 该合成数据超过常见 CursorWindow 容量，但仍处于新录制预算内。
        val id = repository.saveLog(provider, "model", false, request, request)
        assertEquals(request, repository.getRequestJson(id))
        assertEquals(request, repository.getResponseJson(id))
        val preview = repository.getLogOverviews(previewLength = 16, limit = 1).single()
        val prefix = request.substring(0, request.offsetByCodePoints(0, 16))
        assertEquals(prefix, preview.requestPreview)
        assertEquals(prefix, preview.responsePreview)
    }

    /** 非法历史原文中的 NUL 不能让 SQLite 文本 SUBSTR 静默丢失后半段。 */
    @Test
    fun rawLog_keepsEmbeddedNulAndUnicode() = runBlocking {
        val raw = "prefix\u0000" + "中😀".repeat(20_000) + "suffix"
        val id = repository.saveLog(
            provider = LLMProviderConfig(
                name = "Local",
                providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible,
                baseUrl = "https://example.invalid",
                model = "model",
            ),
            model = "model",
            isStreaming = false,
            requestJson = raw,
            responseJson = raw,
        )
        assertEquals(raw, repository.getRequestJson(id))
        assertEquals(raw, repository.getResponseJson(id))
    }

    /** 开启自动淘汰时，连续写入超出上限的日志后仅保留最新的 150 条。 */
    @Test
    fun saveLog_prunesOldLogsBeyondRetentionLimitWhenEnabled() = runBlocking {
        AppModel.debugLogAutoPruneEnabled = true
        val provider = testProvider()
        val total = LLMRequestLogRepository.MAX_RETAINED_LOGS + 5
        val insertedIds = (1..total).map { index ->
            repository.saveLog(
                provider = provider,
                model = "model",
                isStreaming = false,
                requestJson = """{"index":$index}""",
                responseJson = """{"reply":$index}""",
            )
        }
        val overviews =
            repository.getLogOverviews(previewLength = 64, limit = total + 10)
        assertEquals(LLMRequestLogRepository.MAX_RETAINED_LOGS, overviews.size)
        // 最早的 5 条应被淘汰，最新写入的 150 条保持倒序存在。
        assertEquals(
            insertedIds.takeLast(LLMRequestLogRepository.MAX_RETAINED_LOGS).reversed(),
            overviews.map { it.id })
        assertEquals(null, repository.getRequestJson(insertedIds.first()))
    }

    /** 关闭自动淘汰时，不裁剪旧日志，主动调用裁剪接口也直接跳过。 */
    @Test
    fun saveLog_retainsAllLogsWhenAutoPruneIsDisabled() = runBlocking {
        AppModel.debugLogAutoPruneEnabled = false
        val provider = testProvider()
        val total = LLMRequestLogRepository.MAX_RETAINED_LOGS + 5
        repeat(total) { index ->
            repository.saveLog(
                provider = provider,
                model = "model",
                isStreaming = false,
                requestJson = """{"index":$index}""",
                responseJson = """{"reply":$index}""",
            )
        }
        assertEquals(0, repository.pruneOldLogsIfEnabled())
        val overviews =
            repository.getLogOverviews(previewLength = 64, limit = total + 10)
        assertEquals(total, overviews.size)
    }

    /** 从关闭重新开启自动淘汰后，调用裁剪应立即删除已超限的最旧记录。 */
    @Test
    fun pruneOldLogsIfEnabled_trimsExcessLogsWhenReEnabled() = runBlocking {
        AppModel.debugLogAutoPruneEnabled = false
        val provider = testProvider()
        val total = LLMRequestLogRepository.MAX_RETAINED_LOGS + 5
        val insertedIds = (1..total).map { index ->
            repository.saveLog(
                provider = provider,
                model = "model",
                isStreaming = false,
                requestJson = """{"index":$index}""",
                responseJson = """{"reply":$index}""",
            )
        }
        AppModel.debugLogAutoPruneEnabled = true
        val deletedCount = repository.pruneOldLogsIfEnabled()
        val overviews =
            repository.getLogOverviews(previewLength = 64, limit = total + 10)
        assertEquals(5, deletedCount)
        assertEquals(LLMRequestLogRepository.MAX_RETAINED_LOGS, overviews.size)
        assertEquals(
            insertedIds.takeLast(LLMRequestLogRepository.MAX_RETAINED_LOGS).reversed(),
            overviews.map { it.id })
    }

    private fun testProvider(): LLMProviderConfig {
        return LLMProviderConfig(
            name = "Local",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.invalid",
            model = "model",
        )
    }
}
