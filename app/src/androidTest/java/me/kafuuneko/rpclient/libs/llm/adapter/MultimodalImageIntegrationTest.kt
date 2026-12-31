package me.kafuuneko.rpclient.libs.llm.adapter

import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations

import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import java.io.ByteArrayInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.Random
import java.util.UUID
import kotlin.concurrent.thread
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.groupchat.GroupChatSummaryPromptBuilder
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.LLMClientFactory
import me.kafuuneko.rpclient.libs.llm.model.LLMContentBlock
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.llm.model.LLMStreamEvent
import me.kafuuneko.rpclient.libs.llm.model.messageWithBlocks
import me.kafuuneko.rpclient.libs.media.CreateImageDocumentContract
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageCoordinator
import me.kafuuneko.rpclient.libs.media.MarkdownImageHttpClient
import me.kafuuneko.rpclient.libs.media.MarkdownImageTarget
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.prompt.FormattedHistoryBuilder
import me.kafuuneko.rpclient.libs.prompt.macro.PromptMacroResolver
import me.kafuuneko.rpclient.libs.prompt.model.UnavailablePromptImage
import me.kafuuneko.rpclient.libs.prompt.request.PromptRequestFinalizer
import me.kafuuneko.rpclient.libs.prompt.summary.SummaryPromptBuilder
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.MessageImageRepository
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.buffer
import okio.source
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 使用真实 Android 解码、Room、临时 HTTP 文件和 OkHttp 写出验证端到端协议；不访问外网。 */
@RunWith(AndroidJUnit4::class)
class MultimodalImageIntegrationTest {
    private lateinit var mDirectory: File
    private lateinit var mContext: Context
    private lateinit var mDatabase: AppDatabase
    private lateinit var mLogDatabase: RequestLogDatabase
    private lateinit var mFiles: FileRepository
    private lateinit var mMedia: MessageImageRuntime
    private lateinit var mChat: ChatRepository
    private lateinit var mLogs: LLMRequestLogRepository
    private var mSessionId = 0L
    private var mPreviousDebug = false

    /** 预览失败不能解除另一个仍在读取图片的任务对发送按钮的保护。 */
    @Test
    @SdkSuppress(minSdkVersion = 29)
    fun previewFailureMustNotUnlockAnActiveImagePick() = runBlocking {
        val pipe = ParcelFileDescriptor.createPipe()
        val opened = CompletableDeferred<Unit>()
        val provider = object : ContentProvider() {
            override fun onCreate() = true
            override fun getType(uri: Uri) = "image/png"
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor? = null

            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?,
            ) = 0

            override fun openAssetFile(uri: Uri, mode: String): AssetFileDescriptor {
                opened.complete(Unit)
                return AssetFileDescriptor(pipe[0], 0, AssetFileDescriptor.UNKNOWN_LENGTH)
            }
        }
        val resolver = ContentResolver.wrap(provider)
        val providerContext = object : ContextWrapper(mContext) {
            override fun getContentResolver() = resolver
        }
        val files = FileRepository(providerContext, mDatabase)
        val coordinator =
            MessageImageCoordinator(MessageImageRuntime(providerContext, files), files) {}
        coordinator.choose(editing = false)
        val pick = async(start = CoroutineStart.UNDISPATCHED) {
            coordinator.handle(MessageImageAction.Picked(listOf(Uri.parse("content://audit/blocked-image"))))
        }
        try {
            // 管道保持打开但不提供字节，稳定模拟等待云端资源的选择任务。
            withTimeout(timeMillis = 5_000) { opened.await() }
            assertTrue(coordinator.state.loadState.isBusy)
            assertTrue(pick.isActive)
            coordinator.handle(
                MessageImageAction.Preview(
                    ids = listOf("missing-history-image"),
                    index = 0
                )
            )
            assertTrue(
                "Preview error incorrectly unlocked sending while pick still runs",
                coordinator.state.loadState.isBusy
            )
            assertTrue(pick.isActive)
            assertFalse(requireNotNull(coordinator.state.preview).loading)
            assertNull(coordinator.state.errorResId)
            assertTrue(runCatching { coordinator.draftInputs() }.exceptionOrNull() is IllegalStateException)
            // 保存元数据失败同样不能结束选图；实际选图结束后由自身收尾解锁。
            assertNull(coordinator.beginSave())
            assertTrue(coordinator.state.loadState.isBusy)
        } finally {
            pipe[1].close()
            withTimeout(timeMillis = 5_000) { pick.await() }
            coordinator.releaseDrafts()
        }
        assertFalse(coordinator.state.loadState.isBusy)
    }

    /** 切换编辑目标后丢弃上一条消息的选图结果。 */
    @Test
    fun switchingEditorRejectsPickerResultFromPreviousMessage() = runBlocking {
        val coordinator = MessageImageCoordinator(mMedia, mFiles) {}
        coordinator.startEditing(listOf("message-a-image"))
        coordinator.choose(editing = true)
        coordinator.startEditing(listOf("message-b-image"))
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(fixture()))))
        assertEquals(listOf("message-b-image"), coordinator.state.editing)
        assertEquals(R.string.image_edit_ended, coordinator.state.errorResId)
    }

    /** 旧选图任务取消时不得清除新消息的处理状态。 */
    @Test
    fun switchingEditorCancelsOldPickWithoutClearingNewProcessingState() = runBlocking {
        val coordinator = MessageImageCoordinator(mMedia, mFiles) {}
        val lockDraft = mMedia.prepare("lock", Uri.fromFile(fixture()))
        val locked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        // 用真实文件仓库的锁暂停准备，稳定覆盖 A 未完成时切换到 B 的窗口。
        val holder = async {
            mFiles.withPreparedFile(lockDraft) {
                locked.complete(Unit)
                release.await()
            }
        }
        try {
            withTimeout(timeMillis = 5_000) {
                locked.await()
                coordinator.startEditing(emptyList())
                coordinator.choose(editing = true)
                val oldPick = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(fixture()))))
                }
                assertTrue(coordinator.state.loadState.isBusy)
                coordinator.startEditing(listOf("message-b-image"))
                coordinator.choose(editing = true)
                val newPick = async(start = CoroutineStart.UNDISPATCHED) {
                    coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(fixture()))))
                }
                oldPick.join()
                assertTrue(oldPick.isCancelled)
                assertTrue(coordinator.state.loadState.isBusy)
                assertEquals(listOf("message-b-image"), coordinator.state.editing)
                release.complete(Unit)
                newPick.await()
                assertEquals(2, coordinator.state.editing.size)
                assertFalse(coordinator.state.loadState.isBusy)
            }
        } finally {
            release.complete(Unit)
            holder.await()
            coordinator.releaseDrafts()
            mFiles.releasePrepared(lockDraft)
        }
    }

    /** 隔离图片目录和请求日志，建立可实际发送图文的单聊环境。 */
    @Before
    fun setUp() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        mDirectory = File(base.cacheDir, "image-wire-${UUID.randomUUID()}").apply { mkdirs() }
        mContext = object : ContextWrapper(base) {
            override fun getDir(name: String, mode: Int) = File(mDirectory, name).apply { mkdirs() }
            override fun getCacheDir() = File(mDirectory, "cache").apply { mkdirs() }
        }
        // 隔离所有数据库和磁盘目录，不读取或修改用户聊天。
        mDatabase =
            Room.inMemoryDatabaseBuilder(mContext, AppDatabase::class.java).withTestPersonas()
                .build()
        mLogDatabase =
            Room.inMemoryDatabaseBuilder(mContext, RequestLogDatabase::class.java).build()
        mFiles = FileRepository(mContext, mDatabase)
        mMedia = MessageImageRuntime(mContext, mFiles) { ImageSendSettings() }
        mChat = ChatRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mPersonas = UserPersonaRepository(mDatabase, mFiles),
            mGson = Gson(),
            mImages = MessageImageRepository(mDatabase, mFiles),
            mScenes = SceneStateRepository(
                mDatabase,
                AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        mLogs = LLMRequestLogRepository(mLogDatabase)
        val characterId = mDatabase.getCharacterDao().insertOrReplace(
            data = Character(
                name = "test",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "",
                examplesOfDialogue = "",
                postHistoryInstructions = "",
            ),
        )
        mSessionId = mDatabase.getChatSessionDao().insertOrReplace(
            data = ChatSession(
                characterId = characterId,
                createTime = 1,
                latestTime = 1,
                lorebookEntrySet = "[]",
                title = "test",
                userNote = "",
                userName = "test",
                userDescription = "",
            ),
        )
        mPreviousDebug = AppModel.debugModeEnabled
        AppModel.debugModeEnabled = true
    }

    /** 恢复调试开关并释放两个测试库和图片目录。 */
    @After
    fun tearDown() {
        AppModel.debugModeEnabled = mPreviousDebug
        mDatabase.close()
        mLogDatabase.close()
        mDirectory.deleteRecursively()
    }

    /** 创建公开的合成色块图片，不使用用户素材。 */
    private fun fixture(jpeg: Boolean = false): File {
        val bitmap = Bitmap.createBitmap(320, 160, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(if (jpeg) Color.RED else Color.argb(128, 20, 120, 220))
        return File(mDirectory, UUID.randomUUID().toString()).also { file ->
            file.outputStream().use { output ->
                bitmap.compress(
                    if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG,
                    90,
                    output,
                )
            }
            bitmap.recycle()
        }
    }

    /** 无扩展名图床按下载内容确定格式，取消和失效链接均不得留下暂存。 */
    @Test
    fun remoteSaveUsesOneVerifiedDownloadAndCleansCancelledSnapshots(): Unit = runBlocking {
        val bytes = fixture(jpeg = true).readBytes()
        var requests = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("GET", chain.request().method)
            requests++
            val body = if (requests <= 2) bytes else "<html>expired</html>".toByteArray()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val runtime = MessageImageRuntime(mContext, mFiles, MarkdownImageHttpClient(client))
        val coordinator = MessageImageCoordinator(runtime, mFiles) {}
        val target = MarkdownImageTarget.RemoteUrl("https://example.org/preview")
        coordinator.handle(MessageImageAction.PreviewMarkdown(target))

        // 首次取消后重新保存，写出必须复用已经确认的同一份字节。
        val first = requireNotNull(coordinator.beginSave())
        assertEquals("image.jpg", first.fileName)
        assertTrue(coordinator.claimSave(first))
        coordinator.handle(MessageImageAction.SaveResult(null))

        // 重建期间错过首次通知，恢复时只能领取一次，同名的旧事件也不能领取新快照。
        val next = requireNotNull(coordinator.beginSave())
        assertEquals("image/jpeg", next.mimeType)
        assertFalse(coordinator.claimSave(first))
        assertTrue(coordinator.claimSave(requireNotNull(coordinator.pendingSaveLaunch)))
        assertFalse(coordinator.claimSave(next))
        val output = File(mDirectory, "download.jpg")
        coordinator.handle(MessageImageAction.SaveResult(Uri.fromFile(output)))
        assertTrue(output.readBytes().contentEquals(bytes))
        assertEquals(2, requests)

        // HTTP 成功但正文是错误页时不应打开系统选择器。
        assertNull(coordinator.beginSave())
        assertTrue(mContext.cacheDir.resolve("image-requests").listFiles().orEmpty().isEmpty())
    }

    /** 新图片只在提交时处理；修改设置不能改变历史字节，删除最后引用后没有发送副本残留。 */
    @Test
    fun committedImagesKeepTheirBytesAcrossSettingsChangesAndDeleteCompletely() = runBlocking {
        val original = fixture(jpeg = true)
        ExifInterface(original).apply {
            setAttribute(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_ROTATE_90.toString()
            )
            saveAttributes()
        }
        var settings = ImageSendSettings(ImageSendMode.Original)
        val runtime = MessageImageRuntime(mContext, mFiles) { settings }
        val prepared = runtime.prepare("settings", Uri.fromFile(original))
        val saved =
            runtime.submitWithHashMap(listOf(MessageImageInput.Prepared(prepared))) { items, _ ->
                mChat.createUserMessageWithImages(
                    mSessionId,
                    "",
                    items.filterIsInstance<MessageImageInput.Prepared>()
                )
            }
        val reference = runtime
            .references(listOf(saved))
            .getValue(saved.key.messageId)
            .single()
        assertEquals(160, reference.width)
        assertEquals(320, reference.height)
        runtime.withSendFile(reference) { file ->
            assertTrue(
                original.readBytes().contentEquals(file.readBytes())
            )
        }
        // 新设置只影响下一次提交，不改变已保存图片的方向、尺寸和字节。
        settings = ImageSendSettings(
            mode = ImageSendMode.Custom,
            maxFileKiB = 64,
            maxWidth = 128,
            maxHeight = 256
        )
        assertEquals(
            reference,
            runtime
                .references(listOf(saved))
                .getValue(saved.key.messageId)
                .single(),
        )
        val next = runtime.prepare("settings", Uri.fromFile(original))
        val compressed =
            runtime.submitWithHashMap(listOf(MessageImageInput.Prepared(next))) { items, _ ->
                mChat.createUserMessageWithImages(
                    mSessionId,
                    "",
                    items.filterIsInstance<MessageImageInput.Prepared>()
                )
            }
        val custom = runtime
            .references(listOf(compressed))
            .getValue(compressed.key.messageId)
            .single()
        assertEquals(128, custom.width)
        assertEquals(256, custom.height)
        val stored = requireNotNull(mFiles.getFile(custom.uuid))
        assertFalse(original.readBytes().contentEquals(stored.readBytes()))
        val destination = File(mDirectory, "saved.jpg")
        runtime.save(custom.uuid, Uri.fromFile(destination))
        assertTrue(stored.readBytes().contentEquals(destination.readBytes()))
        assertTrue(
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
        assertTrue(
            mContext
                .cacheDir
                .listFiles()
                .orEmpty()
                .isEmpty(),
        )
        mChat.deleteMessage(compressed.key.messageId)
        assertFalse(stored.exists())
        mChat.deleteMessage(saved.key.messageId)
        assertTrue(
            File(mDirectory, "repository").listFiles().orEmpty().none { file -> file.isFile })
    }

    /** 原图发送限制在提交时检查；失败保留草稿，切换压缩后可重试且不保留源图。 */
    @Test
    fun compressionFailureKeepsDraftAndSuccessfulRetryStoresOnlyFinalBytes() = runBlocking {
        val bitmap = Bitmap.createBitmap(1024, 1024, Bitmap.Config.ARGB_8888)
        val random = Random(42)
        bitmap.setPixels(IntArray(1024 * 1024) { random.nextInt() }, 0, 1024, 0, 0, 1024, 1024)
        val original = File(mDirectory, "noise.png")
        original.outputStream()
            .use { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output) }
        bitmap.recycle()
        assertTrue(original.length() > 2L * 1024 * 1024)
        var settings = ImageSendSettings(ImageSendMode.Original)
        val runtime = MessageImageRuntime(mContext, mFiles) { settings }
        val coordinator = MessageImageCoordinator(runtime, mFiles) {}
        coordinator.choose(editing = false)
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(original))))
        val source = coordinator.draftInputs().single().value
        assertEquals(1, coordinator.state.draft.size)
        // 选图不预生成发送文件；失败不能创建空消息或丢失用户草稿。
        val failure = runCatching {
            coordinator.submitWithRewrites { items, _ ->
                mChat.createUserMessageWithImages(
                    sessionId = mSessionId,
                    content = "",
                    images = items.filterIsInstance<MessageImageInput.Prepared>(),
                )
            }
        }.exceptionOrNull() as ImageRequestException
        assertEquals(ImageRequestFailure.OriginalTooLarge, failure.failure)
        assertEquals(listOf(source.file.uuid), coordinator.state.draft)
        assertFalse(coordinator.state.loadState.isBusy)
        assertTrue(mChat.getMessagesBySessionId(mSessionId).isEmpty())
        settings = ImageSendSettings(
            mode = ImageSendMode.Custom,
            maxFileKiB = 64,
            maxWidth = 1024,
            maxHeight = 1024
        )
        val saved = coordinator.submitWithRewrites { items, _ ->
            mChat.createUserMessageWithImages(
                mSessionId,
                "",
                items.filterIsInstance<MessageImageInput.Prepared>()
            )
        }
        val reference = runtime
            .references(listOf(saved))
            .getValue(saved.key.messageId)
            .single()
        assertTrue(reference.byteCount <= 64 * 1024L)
        assertTrue(reference.width < 1024 && reference.height < 1024)
        runtime.withSendFile(reference) { file ->
            val decoded = BitmapFactory.decodeFile(file.absolutePath)
            assertTrue(decoded.hasAlpha())
            decoded.recycle()
        }
        assertTrue(coordinator.state.draft.isEmpty())
        assertNull(mFiles.getFileEntity(source.file.uuid))
        assertFalse(File(mDirectory, "repository/${source.file.hash}").exists())
        assertTrue(
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
        assertTrue(
            mContext
                .cacheDir
                .listFiles()
                .orEmpty()
                .isEmpty(),
        )
    }

    /** 单次提交冻结设置；历史请求不读取设置，批量处理失败释放已经完成的处理结果。 */
    @Test
    fun submissionFreezesSettingsAndFailedBatchLeavesOnlySourceDrafts() = runBlocking {
        val first = mMedia.prepare("batch", Uri.fromFile(fixture(jpeg = true)))
        val second = mMedia.prepare("batch", Uri.fromFile(fixture()))
        var reads = 0
        val runtime = MessageImageRuntime(mContext, mFiles) {
            reads++
            ImageSendSettings(
                mode = ImageSendMode.Custom,
                maxFileKiB = 64,
                maxWidth = if (reads == 1) 128 else 256,
                maxHeight = 128,
            )
        }
        val inputs = listOf(first, second).map(MessageImageInput::Prepared)
        val saved = runtime.submitWithHashMap(inputs) { items, _ ->
            mChat.createUserMessageWithImages(
                mSessionId,
                "",
                items.filterIsInstance<MessageImageInput.Prepared>()
            )
        }
        val refs = runtime.references(listOf(saved)).getValue(saved.key.messageId)
        assertEquals(1, reads)
        assertTrue(refs.all { image -> image.width <= 128 && image.height <= 128 })
        // 第二张在处理时失败，第一张的新结果也必须清理，源草稿仍可重试。
        val good = mMedia.prepare("failure", Uri.fromFile(fixture()))
        val bad = mFiles.prepareStream(
            "failure",
            ByteArrayInputStream("invalid".toByteArray()),
            "image/png"
        )
        var committed = false
        assertTrue(
            runCatching {
                runtime.submitWithHashMap(
                    listOf(
                        good,
                        bad
                    ).map(MessageImageInput::Prepared)
                ) { _, _ ->
                    committed = true
                }
            }.isFailure,
        )
        assertFalse(committed)
        val staging = File(mDirectory, "repository/staging").listFiles()
            .orEmpty()
            .map { file -> file.name }
            .toSet()
        assertEquals(
            setOf(good.handle, "${good.handle}.meta", bad.handle, "${bad.handle}.meta"),
            staging
        )
        mFiles.releasePrepared(good)
        mFiles.releasePrepared(bad)
    }

    /** 在写入最终文件时取消，半成品和索引不能残留，也不能影响仍可重试的源草稿。 */
    @Test
    fun cancelledFileGenerationRemovesPartialOutputAndKeepsSourceDraft() = runBlocking {
        val source = mMedia.prepare("cancel", Uri.fromFile(fixture()))
        val started = CompletableDeferred<Unit>()
        val job = async {
            mFiles.prepareGenerated("cancel") { target ->
                target.writeText("partial image")
                started.complete(Unit)
                awaitCancellation()
            }
        }
        // 等半成品实际写入后再取消，覆盖生成过程中的文件清理。
        withTimeout(timeMillis = 5_000) { started.await() }
        job.cancelAndJoin()
        assertEquals(
            setOf(source.handle, "${source.handle}.meta"),
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .map { file -> file.name }
                .toSet(),
        )
        assertNull(mFiles.getFileEntity(source.file.uuid))
        mFiles.releasePrepared(source)
        assertTrue(
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
    }

    /** 编辑只处理新图；事务失败或取消编辑保留原消息，成功才回收移除项。 */
    @Test
    fun editingKeepsExistingBytesAndRollsBackBeforeReleasingRemovedImages() = runBlocking {
        var settings = ImageSendSettings(ImageSendMode.Original)
        val runtime = MessageImageRuntime(mContext, mFiles) { settings }
        val coordinator = MessageImageCoordinator(runtime, mFiles) {}
        coordinator.choose(editing = false)
        coordinator.handle(
            MessageImageAction.Picked(
                listOf(
                    Uri.fromFile(fixture(jpeg = true)),
                    Uri.fromFile(fixture())
                )
            )
        )
        val saved = coordinator.submitWithRewrites { items, _ ->
            mChat.createUserMessageWithImages(
                mSessionId,
                "old",
                items.filterIsInstance<MessageImageInput.Prepared>()
            )
        }
        val ids = saved.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid }
        val removed = requireNotNull(mFiles.getFile(ids[0]))
        val retained = requireNotNull(mFiles.getFile(ids[1])).readBytes()
        settings = ImageSendSettings(
            mode = ImageSendMode.Custom,
            maxFileKiB = 64,
            maxWidth = 128,
            maxHeight = 128
        )
        coordinator.startEditing(ids)
        coordinator.handle(MessageImageAction.Remove(uuid = ids[0], editing = true))
        coordinator.choose(editing = true)
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(fixture(jpeg = true)))))
        val added = coordinator
            .editingInputs()
            .filterIsInstance<MessageImageInput.Prepared>()
            .single()
            .value
        // 让事务在附件替换之后失败，验证正文、关系和旧文件一起回滚。
        mDatabase.openHelper.writableDatabase.execSQL(
            sql = "CREATE TRIGGER fail_edit BEFORE UPDATE ON chat_messages BEGIN SELECT RAISE(ABORT, 'test'); END",
        )
        assertTrue(
            runCatching {
                coordinator.submitWithRewrites(editing = true) { items, _ ->
                    mChat.editMessageWithImages(
                        sessionId = mSessionId,
                        messageId = saved.key.messageId,
                        content = "new",
                        images = items,
                    )
                }
            }.isFailure,
        )
        mDatabase.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_edit")
        assertEquals("old", mChat.getMessageById(saved.key.messageId)!!.content)
        assertEquals(
            ids,
            mChat.getMessagesWithImages(listOf(saved.key.messageId))
                .single().images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
        )
        assertTrue(removed.exists())
        assertEquals(
            setOf(added.handle, "${added.handle}.meta"),
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .map { file -> file.name }
                .toSet(),
        )
        val edited = coordinator.submitWithRewrites(editing = true) { items, _ ->
            mChat.editMessageWithImages(mSessionId, saved.key.messageId, "new", items)
        }
        assertFalse(removed.exists())
        assertEquals(ids[1], edited.images.first().image.imageUuid)
        assertTrue(retained.contentEquals(requireNotNull(mFiles.getFile(ids[1])).readBytes()))
        assertTrue(
            runtime
                .references(listOf(edited))
                .getValue(saved.key.messageId)
                .last()
                .width <= 128,
        )
        assertTrue(
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
        coordinator.startEditing(edited.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid })
        coordinator.handle(MessageImageAction.Remove(uuid = ids[1], editing = true))
        coordinator.choose(editing = true)
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(fixture()))))
        coordinator.cancelEditing()
        assertTrue(retained.contentEquals(requireNotNull(mFiles.getFile(ids[1])).readBytes()))
        assertEquals(edited, mChat.getMessagesWithImages(listOf(saved.key.messageId)).single())
        assertTrue(
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
        mChat.deleteSession(mSessionId)
        assertTrue(
            File(mDirectory, "repository").listFiles().orEmpty().none { file -> file.isFile })
    }

    /** 保存文档类型必须来自真实字节，且草稿和历史图片导出均保留原图。 */
    @Test
    fun originalExportUsesActualFormatForDraftAndHistory() = runBlocking {
        for (jpeg in listOf(false, true)) {
            val original = fixture(jpeg)
            // 故意声明错误类型，确保导出不信任选择器或文件索引的 MIME。
            val prepared = mFiles.prepareStream(
                "export",
                ByteArrayInputStream(original.readBytes()),
                "image/webp"
            )
            val metadata = mMedia.exportMetadata(prepared.file.uuid, prepared)
            val expectedMime = if (jpeg) "image/jpeg" else "image/png"
            val expectedName = if (jpeg) "image.jpg" else "image.png"
            assertEquals(expectedMime, metadata.mimeType)
            assertEquals(expectedName, metadata.fileName)
            val intent = CreateImageDocumentContract().createIntent(mContext, metadata)
            assertEquals(expectedMime, intent.type)
            assertEquals(expectedName, intent.getStringExtra(Intent.EXTRA_TITLE))
            val draftDestination = File(mDirectory, "draft-$expectedName")
            mMedia.save(prepared.file.uuid, Uri.fromFile(draftDestination), prepared)
            assertTrue(original.readBytes().contentEquals(draftDestination.readBytes()))
            // 持久化后使用文件租约重新识别并保存，不能误导出 JPEG/PNG 发送缓存。
            mChat.createUserMessageWithImages(
                mSessionId,
                "",
                listOf(MessageImageInput.Prepared(prepared))
            )
            assertEquals(metadata, mMedia.exportMetadata(prepared.file.uuid))
            val historyDestination = File(mDirectory, "history-$expectedName")
            mMedia.save(prepared.file.uuid, Uri.fromFile(historyDestination))
            assertTrue(original.readBytes().contentEquals(historyDestination.readBytes()))
        }
    }

    /** 保存内存草稿原图，结束编辑后拒绝迟到的选图结果。 */
    @Test
    fun inMemoryDraftSavesOriginalAndRejectsResultsAfterEditingEnds() = runBlocking {
        val coordinator = MessageImageCoordinator(mMedia, mFiles) {}
        val original = fixture()
        coordinator.choose(editing = false)
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(original))))
        val uuid = coordinator.state.draft.single()
        // 新 ViewModel 不接纳原页面尚未交付的选择结果，也不恢复旧暂存。
        val fresh = MessageImageCoordinator(mMedia, mFiles) {}
        fresh.handle(MessageImageAction.Picked(listOf(Uri.fromFile(original))))
        assertTrue(fresh.state.draft.isEmpty())
        assertEquals(R.string.image_prepare_failed, fresh.state.errorResId)
        assertFalse(fresh.state.loadState.isBusy)
        // 成功或取消的回调都会消费归属，重复结果不能继续往草稿追加附件。
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(original))))
        assertEquals(listOf(uuid), coordinator.state.draft)
        coordinator.choose(editing = false)
        coordinator.handle(MessageImageAction.Picked(emptyList()))
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(original))))
        assertEquals(listOf(uuid), coordinator.state.draft)
        coordinator.handle(MessageImageAction.Preview(ids = listOf(uuid), index = 0))
        val metadata = requireNotNull(coordinator.beginSave())
        assertEquals("image/png", metadata.mimeType)
        assertEquals("image.png", metadata.fileName)
        // 系统保存期间切换预览，返回的 URI 仍必须接收原先选中的原图。
        coordinator.handle(
            MessageImageAction.Preview(
                ids = listOf("another-missing-image"),
                index = 0
            )
        )
        val destination = File(mDirectory, "saved-original.png")
        coordinator.handle(MessageImageAction.SaveResult(Uri.fromFile(destination)))
        assertTrue(original.readBytes().contentEquals(destination.readBytes()))
        // 同一页面取消编辑后，迟到的选择结果不应污染未发送的草稿。
        coordinator.startEditing(emptyList())
        coordinator.choose(editing = true)
        coordinator.cancelEditing()
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(original))))
        assertEquals(listOf(uuid), coordinator.state.draft)
        assertEquals(R.string.image_edit_ended, coordinator.state.errorResId)
        coordinator.releaseDrafts()
        assertTrue(
            File(mContext.getDir("repository", Context.MODE_PRIVATE), "staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
    }

    /** 历史缓存淘汰和引用释放后，仍可查看草稿与编辑中的缩略图。 */
    @Test
    fun visibleDraftAndEditingThumbnailsSurviveHistoryEvictionAndReferenceRelease() = runBlocking {
        val coordinator = MessageImageCoordinator(mMedia, mFiles) {}
        coordinator.choose(editing = false)
        coordinator.handle(MessageImageAction.Picked(listOf(Uri.fromFile(fixture()))))
        val draft = coordinator.state.draft.single()
        val prepared = mMedia.prepare("editing", Uri.fromFile(fixture()))
        val saved = mChat.createUserMessageWithImages(
            mSessionId,
            "edit",
            listOf(MessageImageInput.Prepared(prepared))
        )
        val editing = saved.images.single().image.imageUuid
        coordinator.startEditing(listOf(editing))
        coordinator.handle(MessageImageAction.Load(editing))
        // 缺图也是已完成的缓存项，滚动超过历史目标时不应淘汰任何受保护图片。
        repeat(times = 80) { value -> coordinator.handle(MessageImageAction.Load("missing-history-$value")) }
        assertNotNull(coordinator.state.thumbnails[draft])
        assertNotNull(coordinator.state.thumbnails[editing])
        coordinator.handle(MessageImageAction.RegisterDisplay(editing))
        coordinator.handle(MessageImageAction.RegisterDisplay(editing))
        coordinator.cancelEditing()
        coordinator.handle(MessageImageAction.ReleaseDisplay(editing))
        repeat(times = 80) { value -> coordinator.handle(MessageImageAction.Load("more-history-$value")) }
        assertNotNull(coordinator.state.thumbnails[editing])
        // 最后一个显示引用释放后恢复回收，原图所有权始终属于历史消息。
        coordinator.handle(MessageImageAction.ReleaseDisplay(editing))
        repeat(times = 80) { value -> coordinator.handle(MessageImageAction.Load("last-history-$value")) }
        assertFalse(coordinator.state.thumbnails.containsKey(editing))
        assertTrue(coordinator.state.thumbnails.size <= 64)
        assertNotNull(mFiles.getFileEntity(editing))
        coordinator.handle(MessageImageAction.RegisterDisplay(editing))
        assertNotNull(coordinator.state.thumbnails[editing])
        coordinator.handle(MessageImageAction.ReleaseDisplay(editing))
        coordinator.releaseDrafts()
    }

    /** 候选图片按可用、缺失和无效分别处理，保留可发送的附件。 */
    @Test
    fun candidatePreparationKeepsReadyImagesAndClassifiesMissingAndInvalidAttachments() =
        runBlocking {
            val ready = mMedia.prepare("ready", Uri.fromFile(fixture()))
            val invalidFile = File(mDirectory, "damaged").apply { writeText("not an image") }
            val invalid = mFiles.prepareFile("invalid", Uri.fromFile(invalidFile))
            val saved = mChat.createUserMessageWithImages(
                sessionId = mSessionId,
                content = "",
                images = listOf(
                    MessageImageInput.Prepared(ready),
                    MessageImageInput.Prepared(invalid),
                ),
            )
            val snapshot = saved.copy(
                images = saved.images + saved.images.first().copy(
                    image = saved.images.first().image.copy(position = 2),
                    file = null,
                ),
            )
            // 每个附件的失败独立收集，未知程序错误不会在 Runtime 被 blanket catch 吞掉。
            val candidates = mMedia.prepareCandidates(listOf(snapshot))
            assertEquals(
                listOf(ready.file.uuid),
                candidates.references.getValue(saved.key.messageId).map { image -> image.uuid },
            )
            val failures = candidates.unavailable.getValue(saved.key.messageId)
            assertEquals(
                listOf(1, 2),
                failures.map { unavailablePromptImage -> unavailablePromptImage.position })
            assertEquals(
                listOf(ImageRequestFailure.InvalidImage, ImageRequestFailure.Missing),
                failures.map { unavailablePromptImage -> unavailablePromptImage.failure },
            )
            assertTrue(runCatching { mMedia.references(listOf(snapshot)) }.exceptionOrNull() is ImageRequestException)
        }

    /** 准备候选图片时保留取消语义，避免误报附件缺失。 */
    @Test
    fun cancelledCandidatePreparationDoesNotTurnCancellationIntoMissingImage() = runBlocking {
        val prepared = mMedia.prepare("cancel", Uri.fromFile(fixture()))
        val saved = mChat.createUserMessageWithImages(
            mSessionId,
            "",
            listOf(MessageImageInput.Prepared(prepared))
        )
        val attempt = async(start = CoroutineStart.UNDISPATCHED) {
            currentCoroutineContext().cancel()
            mMedia.prepareCandidates(listOf(saved))
        }
        assertTrue(runCatching { attempt.await() }.exceptionOrNull() is CancellationException)
        assertEquals(1, mMedia.references(listOf(saved)).getValue(saved.key.messageId).size)
    }

    /** 单聊和群聊摘要只校验所选消息前缀内的附件。 */
    @Test
    fun bothSummaryBuildersRejectOnlyMissingImagesWithinTheSelectedPrefix() = runBlocking {
        val session = mChat.getSessionById(mSessionId)!!
        val character = mDatabase.getCharacterDao().getCharacterById(session.characterId)!!
        val provider = LLMProvider(
            name = "test",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.invalid",
            model = "unknown",
            contextTokens = 100_000,
        )
        val messages = (1L..3L).map { id ->
            ChatMessage(
                id = id,
                sessionId = mSessionId,
                createTime = id,
                source = ChatMessage.Source.User,
                content = "text",
            )
        }
        val unavailable = UnavailablePromptImage(
            messageId = 3,
            uuid = "missing",
            position = 0,
            failure = ImageRequestFailure.Missing,
        )
        val history = FormattedHistoryBuilder()
        val single = SummaryPromptBuilder(
            mMacroResolver = PromptMacroResolver(history),
            mHistoryBuilder = history,
            mRequestFinalizer = PromptRequestFinalizer(),
        )
        val baseline =
            single.buildWithSelection("user", "", character, session, "", messages, provider)
        val outside = single.buildWithSelection(
            userName = "user",
            userDescription = "",
            character = character,
            session = session,
            existingSummary = "",
            messages = messages,
            provider = provider,
            unavailableImages = mapOf(3L to listOf(unavailable)),
        )
        assertEquals(baseline, outside)
        assertTrue(
            runCatching {
                single.buildWithSelection(
                    userName = "user",
                    userDescription = "",
                    character = character,
                    session = session,
                    existingSummary = "",
                    messages = messages,
                    provider = provider,
                    unavailableImages = mapOf(1L to listOf(unavailable.copy(messageId = 1))),
                )
            }.exceptionOrNull() is ImageRequestException,
        )
        // 群聊采用自己的 Builder，选择边界和资源错误仍应遵循相同规则。
        val group = GroupChatSummaryPromptBuilder()
        val groupSession = GroupChatSession(
            title = "group",
            createTime = 1,
            latestTime = 1,
            userName = "user",
            userDescription = "",
        )
        val groupMessages = messages.map { message ->
            GroupChatMessage(
                id = message.id,
                sessionId = 1,
                createTime = message.createTime,
                source = GroupChatMessage.Source.User,
                content = message.content,
                speakerNameSnapshot = "user",
            )
        }
        val groupBaseline =
            group.buildWithSelection(groupSession, listOf("character"), "", groupMessages, provider)
        val groupOutside = group.buildWithSelection(
            session = groupSession,
            memberNames = listOf("character"),
            existingSummary = "",
            messages = groupMessages,
            provider = provider,
            unavailableImages = mapOf(3L to listOf(unavailable)),
        )
        assertEquals(groupBaseline, groupOutside)
        assertTrue(
            runCatching {
                group.buildWithSelection(
                    session = groupSession,
                    memberNames = listOf("character"),
                    existingSummary = "",
                    messages = groupMessages,
                    provider = provider,
                    unavailableImages = mapOf(1L to listOf(unavailable.copy(messageId = 1))),
                )
            }.exceptionOrNull() is ImageRequestException,
        )
    }

    /** 图片数量或请求体积超限时在发送前拒绝并释放临时文件。 */
    @Test
    fun requestByteAndImageCountLimitsRejectBeforeNetworkAndReleaseTemporaryFiles() = runBlocking {
        val prepared = mMedia.prepare("limits", Uri.fromFile(fixture()))
        val saved = mChat.createUserMessageWithImages(
            mSessionId,
            "",
            listOf(MessageImageInput.Prepared(prepared))
        )
        val reference = mMedia
            .references(listOf(saved))
            .getValue(saved.key.messageId)
            .single()
        val provider = LLMProviderConfig(
            name = "test",
            providerType = LLMProviderType.Custom,
            protocol = LLMProviderProtocol.OpenAICompatible,
            baseUrl = "https://example.invalid",
            model = "test",
        )
        // 直接检验最终 JSON 写出，超大扩展字段也不能绕过限制。
        for (count in listOf(1, 13)) {
            val codec = MultimodalWireCodec(provider)
            val message = messageWithBlocks(
                LLMMessageRole.User,
                List(count) { LLMContentBlock.Image(reference) })
            val payload = JSONObject().put(
                "messages",
                JSONArray().put(
                    JSONObject().put(
                        "content",
                        codec.content(message),
                    ),
                ),
            )
            if (count == 1) payload.put("extension", "x".repeat(16 * 1024 * 1024))
            val failure = runCatching {
                codec.prepare(
                    payload,
                    LLMGenerationRequest(listOf(message)),
                    mMedia
                )
            }.exceptionOrNull()
            assertTrue(failure is ImageRequestException)
            assertEquals(
                if (count == 1) ImageRequestFailure.TooLarge else
                    ImageRequestFailure.TooMany,
                (failure as ImageRequestException).failure,
            )
            assertTrue(
                File(mContext.cacheDir, "image-requests").listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
        }
        // 各协议无论在编码前还是编码后拒绝非法地址，都不能遗留请求文件。
        val request = LLMGenerationRequest(
            messages = listOf(
                element = messageWithBlocks(
                    role = LLMMessageRole.User,
                    blocks = listOf(LLMContentBlock.Image(reference)),
                ),
            ),
        )
        for (protocol in LLMProviderProtocol.entries) {
            val invalidProvider = provider.copy(protocol = protocol, baseUrl = "invalid-address")
            val invalidClient = LLMClientFactory(
                mOkHttpClient = OkHttpClient(),
                mLLMRequestLogRepository = mLogs,
                mImageRuntime = mMedia,
            ).create(invalidProvider)
            assertTrue(runCatching { invalidClient.generate(request) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(
                File(mContext.cacheDir, "image-requests").listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
            assertTrue(runCatching {
                invalidClient.streamGenerate(request).toList()
            }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(
                File(mContext.cacheDir, "image-requests").listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
        }
    }

    /** 拒绝损坏图片和动图后释放草稿文件。 */
    @Test
    fun invalidAndAnimatedImagesReleaseTheirDrafts() = runBlocking {
        // 伪扩展名与 GIF 动画不能作为第一帧悄悄发送。
        for (bytes in listOf(
            "not an image".toByteArray(),
            "GIF89a".toByteArray() + ByteArray(40)
        )) {
            val original =
                File(mDirectory, UUID.randomUUID().toString() + ".png").apply { writeBytes(bytes) }
            assertTrue(runCatching { mMedia.prepare("invalid", Uri.fromFile(original)) }.isFailure)
            assertTrue(
                File(mContext.getDir("repository", Context.MODE_PRIVATE), "staging").listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
        }
    }

    /** 各协议关闭调试仍正常返回正文，流式请求不能在中途开启时补存空日志。 */
    @Test
    fun allProtocolsSkipDebugWorkWhenDisabledAtRequestStart() = runBlocking {
        val request =
            LLMGenerationRequest(messages = listOf(LLMMessage(LLMMessageRole.User, "text")))
        for (protocol in LLMProviderProtocol.entries) for (stream in listOf(false, true))
            for (enableDuringRequest in listOf(false, true)) {
                mLogs.deleteAll()
                AppModel.debugModeEnabled = false
                val http = OkHttpClient.Builder().addInterceptor { chain ->
                    // 在请求已开始后切换偏好，检验流式记录器没有被懒创建或补录。
                    if (enableDuringRequest) AppModel.debugModeEnabled = true
                    Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                        .code(200).message("OK")
                        .body(
                            response(
                                protocol,
                                stream
                            ).toResponseBody("application/json".toMediaType())
                        )
                        .build()
                }.build()
                val provider = LLMProviderConfig(
                    name = "test", providerType = LLMProviderType.Custom, protocol = protocol,
                    baseUrl = "https://example.invalid", model = "test",
                )
                val client = LLMClientFactory(http, mLogs).create(provider)
                val content = if (stream) {
                    client.streamGenerate(request).toList().filterIsInstance<LLMStreamEvent.Delta>()
                        .joinToString("") { it.content }
                } else client.generate(request).content
                assertEquals("ok", content)
                // 非流式正文无需额外采集，可在保存时开启；流式必须有完整的采集起点。
                val expectedLogs = if (!stream && enableDuringRequest) 1 else 0
                assertEquals(expectedLogs, mLogs.getLogOverviews(24, 50).size)
            }
    }

    /** 验证各协议流式和非流式请求的图文编码，日志中不能保留图片字节。 */
    @Test
    fun allProtocolsWriteTextPureImageAndMixedImagesForBothModesWithoutLoggingBytes() =
        runBlocking {
            val prepared = mMedia.prepare("test", Uri.fromFile(fixture()))
            val saved = mChat.createUserMessageWithImages(
                mSessionId,
                "",
                listOf(MessageImageInput.Prepared(prepared))
            )
            val reference = mMedia
                .references(listOf(saved))
                .getValue(saved.key.messageId)
                .single()
            // 穷举用户与角色、各协议、两种传输和三类内容，检查实际请求字节及角色。
            for (protocol in LLMProviderProtocol.entries) for (stream in listOf(false, true))
                for (role in listOf(
                    LLMMessageRole.User,
                    LLMMessageRole.Assistant
                )) for (count in 0..2) {
                    var payload = ""
                    val http = OkHttpClient.Builder().addInterceptor { chain ->
                        payload = Buffer().also { buffer -> chain.request().body!!.writeTo(buffer) }
                            .readUtf8()
                        Response.Builder()
                            .request(chain.request())
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(
                                response(
                                    protocol,
                                    stream
                                ).toResponseBody("application/json".toMediaType())
                            )
                            .build()
                    }.build()
                    val provider = LLMProviderConfig(
                        name = "test",
                        providerType = LLMProviderType.Custom,
                        protocol = protocol,
                        baseUrl = "https://example.invalid",
                        model = "test",
                    )
                    val client = LLMClientFactory(
                        mOkHttpClient = http,
                        mLLMRequestLogRepository = mLogs,
                        mImageRuntime = mMedia,
                    ).create(provider)
                    val blocks = (0 until count).flatMap { index ->
                        listOf(LLMContentBlock.Image(reference)) + if (count == 2) listOf(
                            LLMContentBlock.Text("after-$index")
                        ) else emptyList()
                    }
                    val message = if (count == 0) LLMMessage(role, "text") else messageWithBlocks(
                        role,
                        blocks
                    )
                    val request =
                        LLMGenerationRequest(messages = listOf(message), isPromptFinalized = true)
                    if (stream) client.streamGenerate(request).toList() else assertEquals(
                        "ok",
                        client.generate(request).content,
                    )
                    val json = JSONObject(payload)
                    val messagesKey = when (protocol) {
                        LLMProviderProtocol.Gemini -> "contents"
                        LLMProviderProtocol.GeminiInteractions, LLMProviderProtocol.OpenAIResponses -> "input"
                        else -> "messages"
                    }
                    val messageJson = json.getJSONArray(messagesKey).getJSONObject(0)
                    val expectedRole = if (role == LLMMessageRole.User) "user"
                    else if (protocol == LLMProviderProtocol.Gemini) "model" else "assistant"
                    if (protocol == LLMProviderProtocol.GeminiInteractions) {
                        assertEquals(
                            if (role == LLMMessageRole.User) "user_input" else "model_output",
                            messageJson.getString("type")
                        )
                        assertFalse(json.getBoolean("store"))
                        assertFalse(json.has("tools"))
                    } else assertEquals(expectedRole, messageJson.getString("role"))
                    val contentKey =
                        if (protocol == LLMProviderProtocol.Gemini) "parts" else "content"
                    if (count > 0) {
                        val content = messageJson.getJSONArray(contentKey)
                        assertEquals(if (count == 2) 4 else 1, content.length())
                        val first = content.getJSONObject(0)
                        val encoded = when (protocol) {
                            LLMProviderProtocol.OpenAICompatible -> first
                                .getJSONObject("image_url")
                                .getString("url")
                                .substringAfter("base64,")

                            LLMProviderProtocol.OpenAIResponses -> first.getString("image_url")
                                .substringAfter("base64,")

                            LLMProviderProtocol.GeminiInteractions -> first.getString("data")
                            LLMProviderProtocol.Gemini -> first.getJSONObject("inlineData")
                                .getString("data")

                            LLMProviderProtocol.AnthropicMessages -> first.getJSONObject("source")
                                .getString("data")
                        }
                        assertEquals(
                            reference.byteCount,
                            Base64.getDecoder()
                                .decode(encoded)
                                .size
                                .toLong(),
                        )
                        val logId = mLogs.getLogOverviews(previewLength = 10, limit = 1)
                            .single().id
                        assertFalse(mLogs.getRequestJson(logId)!!.contains(encoded))
                        assertTrue(
                            mLogs.getRequestJson(logId)!!.contains("cannot be replayed directly")
                        )
                    }
                    assertTrue(
                        File(mContext.cacheDir, "image-requests").listFiles()
                            .orEmpty()
                            .isEmpty(),
                    )
                }
        }

    /** 按方向和透明度生成受限尺寸的发送副本并保留原图。 */
    @Test
    fun exifOrientationsAndTransparencyUseBoundedSendVersionsAndPreserveOriginal() = runBlocking {
        for (orientation in 1..8) {
            val original = fixture(jpeg = true)
            ExifInterface(original).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            val bytes = original.readBytes()
            val prepared = mMedia.prepare("test", Uri.fromFile(original))
            val saved = mChat.createUserMessageWithImages(
                mSessionId,
                "",
                listOf(MessageImageInput.Prepared(prepared))
            )
            val ref = mMedia
                .references(listOf(saved))
                .getValue(saved.key.messageId)
                .single()
            assertEquals(if (orientation in 5..8) 160 else 320, ref.width)
            assertEquals(if (orientation in 5..8) 320 else 160, ref.height)
            assertTrue(mFiles.withFileLease(ref.uuid) { file ->
                file.readBytes().contentEquals(bytes)
            })
        }
        // 透明 PNG 保持 Alpha；解码不是简单把扩展名当 MIME。
        val png = mMedia.prepare("test", Uri.fromFile(fixture()))
        val preview = mMedia.load(png.file.uuid, png)!!
        assertTrue(Color.alpha(preview.getPixel(0, 0)) in 120..135)
        preview.recycle()
        mFiles.releasePrepared(png)
    }

    @Test
    fun nativeResponsesCloseIdleSocketsAndReleaseImageFilesOnCancelAndCompletion() = runBlocking {
        verifyIdleSocket(LLMProviderProtocol.OpenAIResponses, "/v1/responses")
    }

    /** Interactions 的交互级终态和用户停止都应释放连接与临时图像请求文件。 */
    @Test
    fun interactionsReleasesSocketAndImageFile() = runBlocking {
        verifyIdleSocket(LLMProviderProtocol.GeminiInteractions, "/v1/interactions")
    }

    private suspend fun verifyIdleSocket(protocol: LLMProviderProtocol, path: String) =
        coroutineScope {
            val prepared = mMedia.prepare("responses", Uri.fromFile(fixture()))
            val saved = mChat.createUserMessageWithImages(
                mSessionId,
                "",
                listOf(MessageImageInput.Prepared(prepared))
            )
            val reference = mMedia
                .references(listOf(saved))
                .getValue(saved.key.messageId)
                .single()
            val request = LLMGenerationRequest(
                messages = listOf(
                    element = messageWithBlocks(
                        role = LLMMessageRole.User,
                        blocks = listOf(LLMContentBlock.Image(reference)),
                    ),
                ),
            )
            // 真正保持 HTTP 连接开启，分别检查用户停止和收到终态后的主动关闭。
            for (cancel in listOf(true, false)) {
                val body = if (cancel) "" else response(
                    protocol = protocol,
                    stream = true
                )
                IdleGenerationServer(path, body).use { server ->
                    val provider = LLMProviderConfig(
                        name = "test",
                        providerType = LLMProviderType.ChatGPT,
                        protocol = protocol,
                        baseUrl = "http://127.0.0.1:${server.port}/v1",
                        model = "test",
                    )
                    val client = LLMClientFactory(
                        mOkHttpClient = OkHttpClient(),
                        mLLMRequestLogRepository = mLogs,
                        mImageRuntime = mMedia,
                    ).create(provider)
                    val connected = CompletableDeferred<Unit>()
                    val events = mutableListOf<LLMStreamEvent>()
                    val job = async {
                        client.streamGenerate(request).collect { event ->
                            events += event
                            if (event == LLMStreamEvent.Connected) connected.complete(Unit)
                        }
                    }
                    try {
                        withTimeout(timeMillis = 5_000) {
                            connected.await()
                            if (cancel) job.cancelAndJoin() else job.await()
                            server.closed.await()
                        }
                        assertEquals(
                            !cancel,
                            events.any { event -> event is LLMStreamEvent.Finished })
                        assertTrue(
                            File(mContext.cacheDir, "image-requests").listFiles()
                                .orEmpty()
                                .isEmpty(),
                        )
                        assertEquals(
                            1,
                            mMedia.references(listOf(saved)).getValue(saved.key.messageId).size
                        )
                    } finally {
                        job.cancelAndJoin()
                    }
                }
            }
        }

    /** 移除附件后旧引用不能发送，旧输入快照也不能再提交摘要。 */
    @Test
    fun missingFilesAndConcurrentImageEditsRejectRequestsAndSummaryCommit() = runBlocking {
        val prepared = mMedia.prepare("test", Uri.fromFile(fixture()))
        val saved = mChat.createUserMessageWithImages(
            mSessionId,
            "old",
            listOf(MessageImageInput.Prepared(prepared))
        )
        val snapshot = mChat.getSummaryInputSnapshot(mSessionId, listOf(saved.key.messageId))
        val reference = mMedia
            .references(listOf(saved))
            .getValue(saved.key.messageId)
            .single()
        // 模拟取得摘要快照和发送引用后，用户在另一处移除了原附件。
        mChat.editMessageWithImages(mSessionId, saved.key.messageId, "edited", emptyList())
        assertNotNull(
            runCatching {
                mChat.saveSummary(
                    sessionId = mSessionId,
                    content = "stale",
                    coveredMessageId = saved.key.messageId,
                    expectedSnapshot = snapshot,
                )
            }.exceptionOrNull(),
        )
        assertNotNull(runCatching { mMedia.withSendFile(reference) { file -> file.length() } }.exceptionOrNull())
        assertEquals(null, mChat.getLatestSummary(mSessionId))
    }

    private fun response(protocol: LLMProviderProtocol, stream: Boolean): String = when (protocol) {
        LLMProviderProtocol.GeminiInteractions -> if (stream) {
            listOf(
                """{"event_type":"step.start","index":0,"step":{"type":"model_output"}}""",
                """{"event_type":"step.delta","index":0,"delta":{"type":"text","text":"ok"}}""",
                """{"event_type":"step.stop","index":0}""",
                """{"event_type":"interaction.completed","interaction":{"status":"completed"}}""",
            ).joinToString(separator = "\n\n", postfix = "\n\n") { "data: $it" }
        } else """{"status":"completed","steps":[{"type":"model_output","content":[{"type":"text","text":"ok"}]}]}"""

        LLMProviderProtocol.OpenAIResponses -> {
            val response =
                """{"id":"resp_test","status":"completed","model":"test","output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"ok"}]}]}"""
            if (stream) "event: response.completed\ndata: {\"type\":\"response.completed\",\"response\":$response}\n\n" else response
        }

        LLMProviderProtocol.OpenAICompatible -> if (stream) "data: {\"choices\":[{\"delta\":{\"content\":\"ok\"}}]}\n\ndata: [DONE]\n\n"
        else """{"choices":[{"message":{"content":"ok"},"finish_reason":"stop"}]}"""

        LLMProviderProtocol.Gemini -> if (stream) "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"ok\"}]},\"finishReason\":\"STOP\"}]}\n\n"
        else """{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""

        LLMProviderProtocol.AnthropicMessages -> if (stream) "data: {\"type\":\"content_block_delta\",\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\ndata: {\"type\":\"message_stop\"}\n\n"
        else """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""
    }

    /** 仅监听设备回环地址，响应发送后等待客户端关闭，验证传输资源的真实释放。 */
    private class IdleGenerationServer(path: String, body: String) : AutoCloseable {
        private val mSocket = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = mSocket.localPort
        val closed = CompletableDeferred<Unit>()
        private val mWorker = thread(isDaemon = true, name = "responses-http-fixture") {
            try {
                mSocket.accept().use { client ->
                    client.soTimeout = 8_000
                    val input = client
                        .getInputStream()
                        .source()
                        .buffer()
                    check(input.readUtf8LineStrict() == "POST $path HTTP/1.1")
                    var length = 0L
                    while (true) {
                        val header = input.readUtf8LineStrict()
                        if (header.isEmpty()) break
                        if (header.startsWith(
                                prefix = "Content-Length:",
                                ignoreCase = true
                            )
                        ) length = header
                            .substringAfter(':')
                            .trim()
                            .toLong()
                    }
                    // 消费包含真实 Base64 的请求体，才发出连接成功与最终事件。
                    val payload = JSONObject(input.readUtf8(length))
                    check(!payload.getBoolean("store") && payload.getBoolean("stream"))
                    client.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n$body".toByteArray())
                        flush()
                    }
                    check(input.exhausted())
                    closed.complete(Unit)
                }
            } catch (error: Throwable) {
                closed.completeExceptionally(error)
            }
        }

        /** 测试失败时同样关闭监听端口，后台读操作另有有界超时。 */
        override fun close() {
            mSocket.close()
            mWorker.join(1_000)
        }
    }
}
