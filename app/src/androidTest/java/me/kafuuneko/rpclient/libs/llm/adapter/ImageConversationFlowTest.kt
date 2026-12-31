package me.kafuuneko.rpclient.libs.llm.adapter

import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onSubscription
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.chat.ChatActivity
import me.kafuuneko.rpclient.feature.chat.ChatViewModel
import me.kafuuneko.rpclient.feature.chat.model.ChatGenerationState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatDialogState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatPage
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiIntent
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiState
import me.kafuuneko.rpclient.feature.groupchat.GroupChatActivity
import me.kafuuneko.rpclient.feature.groupchat.GroupChatViewModel
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatGenerationState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatDialogState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatPage
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiIntent
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.chat.ChatReplyPreparer
import me.kafuuneko.rpclient.libs.chat.ChatSummaryGenerator
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyPreparer
import me.kafuuneko.rpclient.libs.llm.ImageRequestException
import me.kafuuneko.rpclient.libs.llm.ImageRequestFailure
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.Fixture
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.LocalModelServer
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.await
import me.kafuuneko.rpclient.libs.llm.adapter.ConversationFlowFixture.withFixture
import me.kafuuneko.rpclient.libs.llm.model.DEFAULT_LLM_MAX_TOKENS
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.media.CaptionAction
import me.kafuuneko.rpclient.libs.media.CaptionEditorState
import me.kafuuneko.rpclient.libs.media.ImageCaptionEditor
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.deleteTestPersona
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.CharacterLLMProviderAssociation
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.ImageCaptionRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRequestLogRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** 在真实页面、MVI 和持久化链路上回归发送与失败重试，模型服务仅使用设备本机合成响应。 */
@RunWith(AndroidJUnit4::class)
class ImageConversationFlowTest {

    /** 编辑已有图片后直接进入单聊设置，摘要回退至未覆盖该图片的上一版且仍可保存。 */
    @Test
    fun chatCaptionEditRestoresPreviousSummary() = runBlocking {
        withFixture { fixture ->
            val koin = GlobalContext.get()
            val chats = koin.get<ChatRepository>()
            val id = chats.createSessionWithFirstMessage(
                characterId = fixture.characters.first(),
                title = "Caption history",
                userNote = "",
                lorebookEntryIds = emptyList(),
                firstMessageContent = null,
            )
            try {
                // 在图片消息的前后各建一版摘要，验证只回退受影响的版本。
                val first = chats.createMessage(
                    sessionId = id,
                    source = ChatMessage.Source.User,
                    content = "First"
                )
                chats.saveSummary(sessionId = id, content = "Earlier", coveredMessageId = first)
                val file = koin.get<MessageImageRuntime>()
                    .prepareArchive("photo", fixture.image.inputStream())
                val message = chats.createUserMessageWithImages(
                    sessionId = id,
                    content = "",
                    images = listOf(MessageImageInput.Prepared(file)),
                )
                chats.saveSummary(
                    sessionId = id,
                    content = "Stale",
                    coveredMessageId = message.key.messageId
                )
                val intent = Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<ChatActivity>(intent).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    fun state() = vm.uiStateFlow.value as? ChatUiState.Normal
                    await { state()?.settingsState?.summary?.text == "Stale" }
                    // 串行提交编辑和打开设置，中间不重载会话。
                    editCaption(file.file.uuid) { vm.emit(ChatUiIntent.ImageAction(it)) }
                    vm.emit(ChatUiIntent.OpenChatSettings)
                    await { state()?.page == ChatPage.Settings }
                    assertEquals("Earlier", chats.getLatestSummary(id)?.content)
                    assertEquals("Earlier", state()?.settingsState?.summary?.text)
                    assertEquals("Earlier", state()?.session?.summarize)
                    assertFalse(requireNotNull(state()).settingsState.canResummarize)
                    vm.emit(ChatUiIntent.ChangeSummary("Updated"))
                    vm.emit(ChatUiIntent.SaveSettings)
                    await("single summary saved") { chats.getLatestSummary(id)?.content == "Updated" }
                }
            } finally {
                chats.deleteSession(id)
            }
        }
    }

    /** 群聊唯一摘要被撤回后，从空白手写的摘要应绑定当前末条消息。 */
    @Test
    fun groupCaptionEditClearsCoveredSummary() = runBlocking {
        withFixture { fixture ->
            val koin = GlobalContext.get()
            val groups = koin.get<GroupChatRepository>()
            val id = groups.createSession(
                title = "Caption history",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
            )
            try {
                // 旧摘要完整覆盖本次编辑的图片。
                val file = koin.get<MessageImageRuntime>()
                    .prepareArchive("photo", fixture.image.inputStream())
                val message = groups.createUserMessageWithImages(
                    sessionId = id,
                    content = "",
                    images = listOf(MessageImageInput.Prepared(file)),
                    speakerNameSnapshot = "User",
                )
                val last = message.key.messageId
                groups.saveSummary(sessionId = id, content = "Stale", coveredMessageId = last)
                val intent = Intent(fixture.context, GroupChatActivity::class.java)
                    .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<GroupChatActivity>(intent).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    fun state() = vm.uiStateFlow.value as? GroupChatUiState.Normal
                    await { state()?.settingsState?.summary?.text == "Stale" }
                    // 即刻进入设置，确保空白摘要和后续提交的并发基线一致。
                    editCaption(file.file.uuid) { vm.emit(GroupChatUiIntent.ImageAction(it)) }
                    vm.emit(GroupChatUiIntent.OpenSettings)
                    await { state()?.page == GroupChatPage.Settings }
                    val summaries = fixture.db.getGroupChatSummaryDao()
                    assertNull(summaries.getLatest(id))
                    assertEquals("", state()?.settingsState?.summary?.text)
                    assertFalse(requireNotNull(state()).settingsState.canResummarize)
                    vm.emit(GroupChatUiIntent.ChangeSummary("Updated"))
                    vm.emit(GroupChatUiIntent.SaveSettings)
                    await("group summary saved") { summaries.getLatest(id)?.content == "Updated" }
                    assertEquals(last, summaries.getLatest(id)?.coveredMessageId)
                }
            } finally {
                groups.deleteSession(id)
            }
        }
    }

    /**
     * 从查看器保存历史附件描述后直接返回聊天页。
     *
     * @param uuid 已持久化的图片标识。
     * @param emit 当前页面的图片操作入口。
     */
    private fun editCaption(uuid: String, emit: (MessageImageAction) -> Unit) {
        emit(MessageImageAction.Preview(ids = listOf(uuid), index = 0))
        emit(CaptionAction.Open)
        emit(CaptionAction.Change("Revised caption"))
        emit(CaptionAction.Save)
        emit(MessageImageAction.ClosePreview)
    }

    /** 历史图可直发，新图先尝试识图。已确认的手填描述不触发网络。 */
    @Test
    fun newImageFailureFallsBackOnlyWhenSupported() = runBlocking {
        withFixture { fixture ->
            val koin = GlobalContext.get()
            val chats = koin.get<ChatRepository>()
            val runtime = koin.get<MessageImageRuntime>()
            val preparer = koin.get<ChatReplyPreparer>()
            val provider = requireNotNull(koin.get<LLMRepository>().getSelectedProvider())
            val session = fixture.db.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1, latestTime = 1,
                    lorebookEntrySet = "[]", title = "Fallback test", userNote = "",
                )
            )
            try {
                AppModel.imageCaptionEnabled = true
                AppModel.imageCaptionLLMProvider = 0L
                val file = runtime.prepareArchive("blue", fixture.image.inputStream())
                val message = chats.createUserMessageWithImages(
                    session,
                    "",
                    listOf(MessageImageInput.Prepared(file))
                )
                val id = message.key.messageId
                // 同一个附件作为历史时直接发送，作为当前新图时先尝试识图。
                val history = preparer.prepare(sessionId = session)
                assertEquals(1, history.request.messages.sumOf { it.images.size })
                assertTrue(fixture.server.requests.isEmpty())
                fixture.server.failNext = true
                val retry = preparer.prepare(sessionId = session, newUserMessageId = id)
                assertEquals(1, retry.request.messages.sumOf { it.images.size })
                assertEquals(1, fixture.server.requests.size)
                // 已明确不支持图片时拒绝静默跳过，并在错误中定位消息和附件。
                fixture.db.getLLMProviderDao()
                    .update(provider.copy(imageInputSetting = ImageInputSetting.Unsupported))
                val error = runCatching { preparer.prepare(sessionId = session) }.exceptionOrNull()
                assertTrue(error is ImageRequestException)
                error as ImageRequestException
                assertEquals(ImageRequestFailure.Caption, error.failure)
                assertEquals(id, error.messageId)
                assertEquals(1, error.imageNumber)
                assertEquals(1, fixture.server.requests.size)
                verifyDraftDescription(fixture, session)
            } finally {
                chats.deleteSession(session)
            }
        }
    }

    /** 从真实附件记录到最终请求，描述和原图都应使用原消息里的位置。 */
    @Test
    fun mixedDescriptionAndRawHistoryKeepOriginalPositions() = runBlocking {
        withFixture { fixture ->
            val koin = GlobalContext.get()
            val chats = koin.get<ChatRepository>()
            val runtime = koin.get<MessageImageRuntime>()
            val session = fixture.db.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1, latestTime = 1,
                    lorebookEntrySet = "[]", title = "Mixed history", userNote = "",
                )
            )
            try {
                // 第一张保存手写描述，第二张作为历史原图直接发送。
                AppModel.imageCaptionEnabled = true
                val red = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                red.eraseColor(Color.RED)
                val bytes = ByteArrayOutputStream()
                red.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                red.recycle()
                val first = runtime.prepareArchive("red", bytes.toByteArray().inputStream())
                val second = runtime.prepareArchive("blue", fixture.image.inputStream())
                val link = "![sea](rpclient://image/${second.file.hash})"
                chats.createUserMessageWithImages(
                    session,
                    "![](rpclient://image/${first.file.hash}) and $link then $link",
                    listOf(
                        MessageImageInput.Prepared(first, caption = "Red image"),
                        MessageImageInput.Prepared(second),
                    ),
                )
                // 同一原图只发送一次，重复引用保留原序号且无需额外识图。
                val built = koin.get<ChatReplyPreparer>().prepare(sessionId = session)
                val message = built.request.messages.single { it.images.isNotEmpty() }
                assertEquals(second.file.uuid, message.images.single().uuid)
                assertTrue(message.content.contains("[Image 1: Red image]"))
                assertEquals(2, message.content.split("[Image 2: sea]").size - 1)
                assertTrue(fixture.server.requests.isEmpty())
            } finally {
                chats.deleteSession(session)
            }
        }
    }

    /** 草稿说明只交给提交的附件，保存后不再依赖草稿状态。 */
    private suspend fun verifyDraftDescription(fixture: Fixture, session: Long) {
        val koin = GlobalContext.get()
        val editor = koin.get<ImageCaptionEditor>()
        val file =
            koin.get<MessageImageRuntime>().prepareArchive("draft", fixture.image.inputStream())
        val uuid = file.file.uuid
        var state: CaptionEditorState? = null
        suspend fun dispatch(action: CaptionAction) {
            editor.handle(action, uuid, draft = true, state = state) { state = it }
        }
        dispatch(CaptionAction.Open)
        assertEquals(null, state?.modelName)
        dispatch(CaptionAction.Change("My draft"))
        dispatch(CaptionAction.Save)
        val input = MessageImageInput.Prepared(value = file, caption = editor.draft(uuid))
        editor.release(uuid)
        val row = koin.get<ChatRepository>().createUserMessageWithImages(session, "", listOf(input))
        assertEquals("My draft", row.images.single().image.caption)
        assertEquals("manual", row.images.single().image.captionSource)
        assertTrue(editor.draft(uuid).isEmpty())
        assertEquals(1, fixture.server.requests.size)
    }

    /** 纯文本追问必须补齐两种历史身份，端点按实际解码像素返回说明。 */
    @Test
    fun captionHistoryUsesVisionBytesAndPersistsResults() = runBlocking {
        withFixture { fixture ->
            val koin = GlobalContext.get()
            val chats = koin.get<ChatRepository>()
            val presets = koin.get<PromptPresetRepository>()
            val models = koin.get<LLMRepository>()
            val runtime = koin.get<MessageImageRuntime>()
            val main = requireNotNull(models.getSelectedProvider())
            val oldPreset = AppModel.activePromptPresetId
            val preset = presets.create(name = "Caption fixture", description = "")
            val session = fixture.db.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = fixture.characters.first(), createTime = 1, latestTime = 1,
                    lorebookEntrySet = "[]", title = "Caption test", userNote = ""
                )
            )
            val vision = LocalModelServer()
            val visionId = models.saveProvider(
                main.copy(
                    id = 0L,
                    name = "Vision",
                    baseUrl = "http://127.0.0.1:${vision.port}",
                    model = "vision",
                    imageInputSetting = ImageInputSetting.Supported,
                    systemPrompt = "HIDDEN",
                    requestBodyPatchJson = """{"extra":"HIDDEN"}""",
                )
            )
            try {
                // 两个独立端点，识图配置不得污染聊天配置。
                fixture.db.getLLMProviderDao()
                    .update(main.copy(imageInputSetting = ImageInputSetting.Unsupported))
                AppModel.currentLLMProvider = main.id
                AppModel.imageCaptionLLMProvider = visionId
                vision.answerChatCompletion = ::describeFixtureImage
                presets.savePrompt(preset, 1, PromptType.ImageCaptionPrompt, "Describe fixture")
                presets.savePrompt(
                    preset,
                    2,
                    PromptType.ImageCaptionItem,
                    "Photo {{index}} = {{caption}}"
                )
                presets.activate(preset)
                val user = runtime.prepareArchive("blue", fixture.image.inputStream())
                val reference = "![](rpclient://image/${user.file.hash})"
                val first = chats.createUserMessageWithImages(
                    session,
                    "$reference and $reference",
                    listOf(MessageImageInput.Prepared(user))
                )
                val second = chats.createMessage(session, ChatMessage.Source.Char, "original")
                val red = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
                red.eraseColor(Color.RED)
                val bytes = ByteArrayOutputStream()
                red.compress(Bitmap.CompressFormat.PNG, 100, bytes)
                red.recycle()
                val role = runtime.prepareArchive("red", bytes.toByteArray().inputStream())
                chats.editMessageWithImages(
                    session,
                    second,
                    "",
                    listOf(MessageImageInput.Prepared(role))
                )

                // 旧附件没有任何描述。只提交纯文字，保留角色纯图和重复引用。
                AppModel.imageCaptionEnabled = true
                sendChatMessageAndAwaitReply(fixture, chats, session, "Compare the pictures")
                assertEquals(2, vision.requests.size)
                val payload = fixture.server.requests.single()
                assertFalse(payload.contains("image_url"))
                assertTrue(payload.contains("Photo 1 = Blue image"))
                assertTrue(payload.contains("Photo 1 = Red image"))
                assertTrue(payload.contains("[Image 1] and [Image 1]"))
                assertFalse(payload.contains(user.file.hash))
                val rows = chats.getMessagesWithImages(listOf(first.key.messageId, second))
                assertEquals(
                    listOf("Blue image", "Red image"),
                    rows.map { it.images.single().image.caption })
                verifyCaptionReuse(session, fixture, rows.first().images.single().image.imageUuid)
                assertEquals(2, vision.requests.size)
                verifyCaptionSummaries(session)
                verifyPreviewCancellation(
                    rows.first().images.single().image.imageUuid,
                    vision,
                    main.maxTokens
                )
                assertEquals(4, vision.requests.size)
                verifyCacheLifetime(fixture, session, user.file.hash, first.key.messageId)
            } finally {
                vision.close()
                presets.activate(oldPreset)
                presets.delete(preset)
                models.deleteProvider(visionId)
                chats.deleteSession(session)
            }
        }
    }

    /** 缓存命中和手动覆盖必须保持不同消息的独立性。 */
    private suspend fun verifyCaptionReuse(session: Long, fixture: Fixture, uuid: String) {
        val koin = GlobalContext.get()
        val captions = koin.get<ImageCaptionRepository>()
        val attachment = requireNotNull(captions.find(uuid))
        captions.save(original = attachment, text = "Manual", automatic = false)
        val file =
            koin.get<MessageImageRuntime>().prepareArchive("again", fixture.image.inputStream())
        val chats = koin.get<ChatRepository>()
        val repeated =
            chats.createUserMessageWithImages(session, "", listOf(MessageImageInput.Prepared(file)))
        val built = koin.get<ChatReplyPreparer>()
            .prepare(sessionId = session, newUserMessageId = repeated.key.messageId)
        val text = built.request.messages.joinToString { it.content }
        assertTrue(text.contains("Photo 1 = Blue image"))
        assertTrue(text.contains("Photo 1 = Manual"))
        assertTrue(built.request.messages.all { it.images.isEmpty() })
    }

    /** 两种摘要复用已保存说明，摘要模型不具备图片输入能力。 */
    private suspend fun verifyCaptionSummaries(session: Long) {
        val koin = GlobalContext.get()
        val generator = koin.get<ChatSummaryGenerator>()
        val templates = koin.get<PromptPresetRepository>().getActiveSnapshot()
        for (mode in listOf(SummaryMode.Raw, SummaryMode.Classic)) {
            AppModel.summaryMode = mode.persistedValue
            val candidate =
                generator.generate(sessionId = session, manual = true, templates = templates)
            assertTrue(candidate != null)
        }
    }

    /** 手动识图返回后先预览，取消不会覆盖手写内容。 */
    private suspend fun verifyPreviewCancellation(
        uuid: String,
        vision: LocalModelServer,
        maxTokens: Int
    ) {
        val koin = GlobalContext.get()
        val editor = koin.get<ImageCaptionEditor>()
        var state: CaptionEditorState? = null
        suspend fun dispatch(action: CaptionAction) {
            editor.handle(action, uuid, draft = false, state = state) { state = it }
        }
        dispatch(CaptionAction.Open)
        assertEquals("Manual", state?.text)
        // 复现推理已用完输出预算的响应。失败不清空草稿，日志保留原因并移除图片载荷。
        val previousDebug = AppModel.debugModeEnabled
        val previousAnswer = vision.answerChatCompletion
        try {
            AppModel.debugModeEnabled = true
            vision.answerChatCompletion = {
                """{"choices":[{"message":{"content":"","reasoning_content":"thinking"},"finish_reason":"length"}]}"""
            }
            dispatch(CaptionAction.ConfirmRecognition(true))
            dispatch(CaptionAction.Recognize)
            assertEquals(R.string.image_caption_output_limit, state?.error)
            assertEquals("Manual", state?.text)
            val logs = koin.get<LLMRequestLogRepository>()
            val latest = logs.getLogOverviews(previewLength = 128, limit = 1).single()
            assertEquals("vision", latest.model)
            val logged = requireNotNull(logs.getRequestJson(latest.id))
            assertEquals(maxTokens, JSONObject(logged).getInt("max_tokens"))
            assertFalse(logged.contains("iVBORw0KGgo"))
            assertTrue(logs.getResponseJson(latest.id).orEmpty().contains("length"))
        } finally {
            AppModel.debugModeEnabled = previousDebug
            vision.answerChatCompletion = previousAnswer
        }
        dispatch(CaptionAction.ConfirmRecognition(true))
        dispatch(CaptionAction.Recognize)
        assertEquals("Blue image", state?.text)
        dispatch(CaptionAction.Close)
        assertEquals("Manual", koin.get<ImageCaptionRepository>().find(uuid)?.image?.caption)
    }

    /** 首个附件删除后同内容的另一个文件仍可复用缓存，最后一个文件删除后同步清理。 */
    private suspend fun verifyCacheLifetime(
        fixture: Fixture,
        session: Long,
        hash: String,
        first: Long
    ) {
        val chats = GlobalContext.get().get<ChatRepository>()
        fun count(): Int = fixture.db.openHelper.readableDatabase.query(
            "SELECT COUNT(*) FROM image_caption_cache WHERE fileHash = ?",
            arrayOf(hash),
        ).use {
            it.moveToFirst()
            it.getInt(0)
        }
        chats.deleteMessage(first)
        assertTrue(count() > 0)
        chats.deleteMessagesBySessionId(session)
        assertEquals(0, count())
    }

    /** 从视觉协议体解码真实字节，不按请求次序伪造识图结果。 */
    private fun describeFixtureImage(payload: JSONObject): String {
        val messages = payload.getJSONArray("messages")
        require(messages.length() == 1 && !payload.toString().contains("HIDDEN"))
        val user = messages.getJSONObject(0)
        require(user.getString("role") == "user")
        val content = user.getJSONArray("content")
        require(
            content.length() == 2 && content.getJSONObject(0)
                .getString("text") == "Describe fixture"
        )
        val url = content.getJSONObject(1).getJSONObject("image_url").getString("url")
        val bytes = Base64.decode(url.substringAfter(','), Base64.DEFAULT)
        val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        val color = when (image.getPixel(0, 0)) {
            Color.BLUE -> "Blue"
            Color.RED -> "Red"
            else -> error("Unexpected pixel")
        }
        image.recycle()
        return """{"choices":[{"message":{"content":"$color image"},"finish_reason":"stop"}]}"""
    }

    /** 非流式兼容响应的空白推理字段应回退至其他有内容的字段。 */
    @Test
    fun nonStreamingOpenAIResponseFallsBackFromBlankReasoningFields() = runBlocking {
        withFixture { fixture ->
            // 网关混用多个字段名时，空白占位不应覆盖有效推理。
            fixture.server.chatCompletionResponse = """
                {"choices":[{"message":{
                    "reasoning_content":"\n","reasoning":" ","reasoningContent":"Plan","content":"Reply"
                },"finish_reason":"stop"}]}
            """.trimIndent()
            val response = GlobalContext.get().get<LLMRepository>().generateWithSelectedProvider(
                request = LLMGenerationRequest(
                    messages = listOf(LLMMessage(role = LLMMessageRole.User, content = "Prompt")),
                    includeReasoningInContent = true,
                ),
            )
            assertEquals("Plan", response.reasoningContent)
            assertEquals("<think>\nPlan\n</think>\n\nReply", response.content)
        }
    }

    /** 摘要预算已用尽上下文时保留设置指引，本轮单聊回复仍能落库。 */
    @Test
    fun chatReplyContinuesWhenTheSummaryBudgetLeavesNoInputSpace() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val id = fixture.db.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Summary budget",
                    userNote = "",
                ),
            )
            try {
                // 保留可摘要历史，但摘要输出配置恰好占满当前模型的上下文。
                configureReplySummary(responseTokens = 8_192)
                chats.createMessage(
                    sessionId = id,
                    source = ChatMessage.Source.User,
                    content = "An earlier turn. ".repeat(80),
                )
                ActivityScenario.launch<ChatActivity>(
                    Intent(fixture.context, ChatActivity::class.java)
                        .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    await("chat initialization") { vm.uiStateFlow.value is ChatUiState.Normal }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Send the next reply"))
                    vm.emit(ChatUiIntent.SendMessage)
                    // 请求只发送普通回复，刷新后的会话仍提供可关闭的摘要设置提示。
                    await("reply and summary budget notice") {
                        val state =
                            vm.uiStateFlow.value as? ChatUiState.Normal ?: return@await false
                        state.conversationState.generationState == ChatGenerationState.Idle &&
                            state.conversationState.summaryBudgetNoticeResId ==
                            R.string.summary_output_budget_too_high_title
                    }
                    assertEquals(1, fixture.server.requests.size)
                    assertTrue(
                        chats.getAllChatMessagesBySessionId(id)
                            .any { it.source == ChatMessage.Source.Char })
                    vm.emit(ChatUiIntent.DismissSummaryBudgetNotice)
                    await("notice dismissed") {
                        (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.summaryBudgetNoticeResId == null
                    }
                }
            } finally {
                chats.deleteSession(id)
            }
        }
    }

    /** 截断的自动摘要不能写入群聊记忆，也不能在同一批次中重复尝试。 */
    @Test
    fun groupBatchDoesNotRetryTruncatedSummaryForLaterSpeakers() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val groups = GlobalContext.get().get<GroupChatRepository>()
            val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                data = GroupChatSession(
                    title = "Summary truncation",
                    createTime = 1,
                    latestTime = 1,
                    userName = "User",
                    userDescription = "",
                    activationStrategy = GroupChatSession.ActivationStrategy.List,
                ),
            )
            try {
                // 只让首个请求返回额度终止，随后两位成员都应直接完成各自的回复。
                configureReplySummary(responseTokens = 400)
                fixture.server.truncateAtRequest = 1
                fixture.characters.forEachIndexed { index, characterId ->
                    fixture.db.getGroupChatMemberDao().insertOrReplace(
                        data = GroupChatMember(
                            sessionId = id,
                            characterId = characterId,
                            sortOrder = index,
                        ),
                    )
                }
                groups.createMessage(
                    sessionId = id,
                    source = GroupChatMessage.Source.User,
                    content = "An earlier turn. ".repeat(80),
                    speakerCharacterId = null,
                    speakerNameSnapshot = "User",
                )
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    await("group chat initialization") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Send the next group reply"))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    // 等待两位发言者都已结束，再核对请求次数与保留的失败指引。
                    await("both group replies") {
                        val state =
                            vm.uiStateFlow.value as? GroupChatUiState.Normal ?: return@await false
                        state.conversationState.generationState == GroupChatGenerationState.Idle &&
                            groups.getMessageCount(id) == 4
                    }
                    assertEquals(3, fixture.server.requests.size)
                    val state = vm.uiStateFlow.value as GroupChatUiState.Normal
                    assertEquals(
                        R.string.summary_token_limit_title,
                        state.conversationState.summaryBudgetNoticeResId,
                    )
                    assertNull(fixture.db.getGroupChatSummaryDao().getLatest(id))
                    assertEquals(400, AppModel.summaryResponseTokens)
                }
            } finally {
                groups.deleteSession(id)
            }
        }
    }

    /** 旧摘要堵住首次构建时，单聊仍可用独立摘要模型缩短记忆并完成回复。 */
    @Test
    fun chatPreReplySummaryRecoversFromOriginalRequestOverflow() = runBlocking {
        withFixture(contextTokens = 2_048) { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val llm = GlobalContext.get().get<LLMRepository>()
            val summaryProviderId = llm.saveProvider(
                provider = LLMProvider(
                    name = "Compact summary fixture",
                    providerType = LLMProviderType.Custom,
                    protocol = LLMProviderProtocol.OpenAICompatible,
                    baseUrl = "http://127.0.0.1:${fixture.server.port}",
                    model = "fixture-summary",
                    contextTokens = 16_384,
                    maxTokens = 4_096,
                ),
            )
            val sessionId = fixture.db.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Original request overflow",
                    userNote = "",
                ),
            )
            val previousInjectionPosition = AppModel.summaryInjectionPosition
            try {
                AppModel.summaryInjectionPosition =
                    SummaryInjectionPosition.BeforeMain.persistedValue
                AppModel.summaryLLMProvider = summaryProviderId
                configureReplySummary(responseTokens = 1_000)
                val oldBoundary = chats.createMessage(
                    sessionId = sessionId,
                    source = ChatMessage.Source.User,
                    content = "Previously summarized turn",
                )
                // 旧摘要属于回复的必留输入，但独立摘要模型有足够窗口重写它。
                chats.saveSummary(
                    sessionId = sessionId,
                    content = "OVERSIZED_MEMORY " + "Earlier summary detail token sequence. ".repeat(
                        350
                    ),
                    coveredMessageId = oldBoundary,
                )
                val newBoundary = chats.createMessage(
                    sessionId = sessionId,
                    source = ChatMessage.Source.User,
                    content = "Uncovered history",
                )
                fixture.server.responseAtRequest[1] =
                    """{"choices":[{"message":{"content":"COMPACT_MEMORY"},"finish_reason":"stop"}]}"""

                val currentInput = "Keep this new user message verbatim"
                sendChatMessageAndAwaitReply(fixture, chats, sessionId, currentInput)

                // 请求按摘要、回复的顺序发送，本次用户消息保留原文和自己的历史边界。
                assertEquals(2, fixture.server.requests.size)
                val (summaryRequest, replyRequest) = fixture.server.requests
                assertEquals("fixture-summary", JSONObject(summaryRequest).getString("model"))
                assertTrue("OVERSIZED_MEMORY" in summaryRequest)
                assertTrue("Uncovered history" in summaryRequest)
                assertFalse(currentInput in summaryRequest)
                assertTrue("COMPACT_MEMORY" in replyRequest)
                assertTrue(currentInput in replyRequest)
                assertEquals(newBoundary, chats.getLatestSummary(sessionId)?.coveredMessageId)
            } finally {
                AppModel.summaryInjectionPosition = previousInjectionPosition
                chats.deleteSession(sessionId)
                llm.deleteProvider(summaryProviderId)
            }
        }
    }

    /** 回复前生成的候选摘要超出单聊回复模型预算时，不得落库且应使用原请求继续完成当前及后续回复。 */
    @Test
    fun chatPreReplySummaryExceedingReplyBudgetFallsBackWithoutPersisting() = runBlocking {
        withFixture(contextTokens = 2_048) { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val llm = GlobalContext.get().get<LLMRepository>()
            val summaryProviderId = llm.saveProvider(
                provider = LLMProvider(
                    name = "Large summary fixture",
                    providerType = LLMProviderType.Custom,
                    protocol = LLMProviderProtocol.OpenAICompatible,
                    baseUrl = "http://127.0.0.1:${fixture.server.port}",
                    model = "fixture-summary",
                    contextTokens = 16_384,
                    maxTokens = 4_096,
                ),
            )
            val id = fixture.db.getChatSessionDao().insertOrReplace(
                ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Pre-reply summary overflow",
                    userNote = "",
                ),
            )
            try {
                // 摘要模型窗口远大于回复模型，首轮生成的超长摘要足以让 2048 窗口回复模型超预算。
                AppModel.summaryLLMProvider = summaryProviderId
                configureReplySummary(responseTokens = 3_000)
                val oversizedSummary = "Oversized summary detail token sequence. ".repeat(350)
                fixture.server.responseAtRequest[1] =
                    """{"choices":[{"message":{"content":${JSONObject.quote(oversizedSummary)}},"finish_reason":"stop"}]}"""
                chats.createMessage(
                    sessionId = id,
                    source = ChatMessage.Source.User,
                    content = "An earlier turn. ".repeat(40),
                )
                ActivityScenario.launch<ChatActivity>(
                    Intent(fixture.context, ChatActivity::class.java)
                        .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    await("chat initialization") { vm.uiStateFlow.value is ChatUiState.Normal }
                    vm.emit(ChatUiIntent.ChangeInputDraft("First reply after overflow summary"))
                    vm.emit(ChatUiIntent.SendMessage)
                    await("first reply committed") {
                        val state =
                            vm.uiStateFlow.value as? ChatUiState.Normal ?: return@await false
                        state.conversationState.generationState == ChatGenerationState.Idle &&
                            chats.getAllChatMessagesBySessionId(id)
                                .count { it.source == ChatMessage.Source.Char } == 1
                    }
                    // 候选摘要未写入数据库，后续一轮关闭自动摘要后仍可正常完成回复。
                    assertNull(chats.getLatestSummary(id))
                    assertEquals(2, fixture.server.requests.size)

                    AppModel.autoSummaryEnabled = false
                    vm.emit(ChatUiIntent.ChangeInputDraft("Second reply remains unblocked"))
                    vm.emit(ChatUiIntent.SendMessage)
                    await("second reply committed") {
                        val state =
                            vm.uiStateFlow.value as? ChatUiState.Normal ?: return@await false
                        state.conversationState.generationState == ChatGenerationState.Idle &&
                            chats.getAllChatMessagesBySessionId(id)
                                .count { it.source == ChatMessage.Source.Char } == 2
                    }
                    assertNull(chats.getLatestSummary(id))
                }
            } finally {
                chats.deleteSession(id)
                llm.deleteProvider(summaryProviderId)
            }
        }
    }

    /** 群聊候选摘要即使满足首位成员预算，只要超出本批剩余成员预算就不得落库。 */
    @Test
    fun groupPreReplySummaryExceedingRemainingSpeakerBudgetFallsBackWithoutPersisting() =
        runBlocking {
            withFixture(contextTokens = 16_384) { fixture ->
                val groups = GlobalContext.get().get<GroupChatRepository>()
                val llm = GlobalContext.get().get<LLMRepository>()
                val tightProviderId = llm.saveProvider(
                    provider = LLMProvider(
                        name = "Tight speaker fixture",
                        providerType = LLMProviderType.Custom,
                        protocol = LLMProviderProtocol.OpenAICompatible,
                        baseUrl = "http://127.0.0.1:${fixture.server.port}",
                        model = "fixture-tight",
                        contextTokens = 2_048,
                        maxTokens = 512,
                    ),
                )
                val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                    data = GroupChatSession(
                        title = "Group pre-reply summary overflow",
                        createTime = 1,
                        latestTime = 1,
                        userName = "User",
                        userDescription = "",
                        activationStrategy = GroupChatSession.ActivationStrategy.List,
                    ),
                )
                try {
                    // 首位成员与摘要共用 16384 窗口，第二位成员使用 2048 窗口，超长摘要会阻塞第二位成员。
                    fixture.db.getCharacterLLMProviderAssociationDao().insertOrReplace(
                        data = CharacterLLMProviderAssociation(
                            characterId = fixture.characters.last(),
                            llmProviderId = tightProviderId,
                        ),
                    )
                    configureReplySummary(responseTokens = 3_000)
                    val oversizedSummary = "Oversized group summary detail sequence. ".repeat(350)
                    fixture.server.responseAtRequest[1] =
                        """{"choices":[{"message":{"content":${JSONObject.quote(oversizedSummary)}},"finish_reason":"stop"}]}"""
                    fixture.characters.forEachIndexed { index, characterId ->
                        fixture.db.getGroupChatMemberDao().insertOrReplace(
                            data = GroupChatMember(
                                sessionId = id,
                                characterId = characterId,
                                sortOrder = index,
                            ),
                        )
                    }
                    groups.createMessage(
                        sessionId = id,
                        source = GroupChatMessage.Source.User,
                        content = "An earlier group turn. ".repeat(40),
                        speakerCharacterId = null,
                        speakerNameSnapshot = "User",
                    )
                    ActivityScenario.launch<GroupChatActivity>(
                        Intent(fixture.context, GroupChatActivity::class.java)
                            .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                    ).use { scenario ->
                        lateinit var vm: GroupChatViewModel
                        scenario.onActivity {
                            vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                        }
                        await("group chat initialization") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                        vm.emit(GroupChatUiIntent.ChangeInputDraft("Send group message"))
                        vm.emit(GroupChatUiIntent.SendMessage)
                        await("both group speakers replied") {
                            val state =
                                vm.uiStateFlow.value as? GroupChatUiState.Normal
                                    ?: return@await false
                            state.conversationState.generationState == GroupChatGenerationState.Idle &&
                                groups.getMessageCount(id) == 4
                        }
                        // 候选摘要未写入数据库，且本批第二位成员不会重复发起摘要请求。
                        assertEquals(3, fixture.server.requests.size)
                        assertNull(fixture.db.getGroupChatSummaryDao().getLatest(id))
                    }
                } finally {
                    groups.deleteSession(id)
                    llm.deleteProvider(tightProviderId)
                }
            }
        }

    /** 首位成员写入长回复后导致暂存候选摘要超出下一位成员预算时，应放弃提交并让下一位按原请求成功回复。 */
    @Test
    fun groupPreReplySummaryExceedingBudgetAfterEarlierSpeakerReplyFallsBackWithoutPersisting() =
        runBlocking {
            withFixture(contextTokens = 16_384) { fixture ->
                val groups = GlobalContext.get().get<GroupChatRepository>()
                val llm = GlobalContext.get().get<LLMRepository>()
                val secondProviderId = llm.saveProvider(
                    provider = LLMProvider(
                        name = "Second speaker 4k fixture",
                        providerType = LLMProviderType.Custom,
                        protocol = LLMProviderProtocol.OpenAICompatible,
                        baseUrl = "http://127.0.0.1:${fixture.server.port}",
                        model = "fixture-4k",
                        contextTokens = 4_096,
                        maxTokens = 1_024,
                    ),
                )
                val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                    data = GroupChatSession(
                        title = "Group dynamic reply overflow",
                        createTime = 1,
                        latestTime = 1,
                        userName = "User",
                        userDescription = "",
                        activationStrategy = GroupChatSession.ActivationStrategy.List,
                    ),
                )
                try {
                    // 候选摘要在首位发言前仍能装入第二位成员 3072 输入预算，但首位写入长回复后会共同超限。
                    fixture.db.getCharacterLLMProviderAssociationDao().insertOrReplace(
                        data = CharacterLLMProviderAssociation(
                            characterId = fixture.characters.last(),
                            llmProviderId = secondProviderId,
                        ),
                    )
                    configureReplySummary(responseTokens = 3_000)
                    val summaryMarker = "CANDIDATE_SUMMARY_MARKER"
                    val candidateSummary =
                        "$summaryMarker " + "summary detail token sequence ".repeat(320)
                    val replyMarker = "SPEAKER_A_LONG_REPLY"
                    val longFirstReply =
                        "$replyMarker " + "detailed narrative reply words ".repeat(450)
                    fixture.server.responseAtRequest[1] =
                        """{"choices":[{"message":{"content":${JSONObject.quote(candidateSummary)}},"finish_reason":"stop"}]}"""
                    fixture.server.responseAtRequest[2] =
                        """{"choices":[{"message":{"content":${JSONObject.quote(longFirstReply)}},"finish_reason":"stop"}]}"""
                    fixture.characters.forEachIndexed { index, characterId ->
                        fixture.db.getGroupChatMemberDao().insertOrReplace(
                            data = GroupChatMember(
                                sessionId = id,
                                characterId = characterId,
                                sortOrder = index,
                            ),
                        )
                    }
                    groups.createMessage(
                        sessionId = id,
                        source = GroupChatMessage.Source.User,
                        content = "An earlier group turn. ".repeat(40),
                        speakerCharacterId = null,
                        speakerNameSnapshot = "User",
                    )
                    ActivityScenario.launch<GroupChatActivity>(
                        Intent(fixture.context, GroupChatActivity::class.java)
                            .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                    ).use { scenario ->
                        lateinit var vm: GroupChatViewModel
                        scenario.onActivity {
                            vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                        }
                        await("group chat initialization") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                        vm.emit(GroupChatUiIntent.ChangeInputDraft("Trigger dynamic overflow check"))
                        vm.emit(GroupChatUiIntent.SendMessage)
                        await("both group speakers replied after dynamic fallback") {
                            val state =
                                vm.uiStateFlow.value as? GroupChatUiState.Normal
                                    ?: return@await false
                            state.conversationState.generationState == GroupChatGenerationState.Idle &&
                                groups.getMessageCount(id) == 4
                        }
                        // 首位使用暂存候选，第二位按实际历史校验超限后回退原摘要且整批不落库。
                        assertEquals(3, fixture.server.requests.size)
                        assertTrue(summaryMarker in fixture.server.requests[1])
                        assertFalse(summaryMarker in fixture.server.requests[2])
                        assertTrue(replyMarker in fixture.server.requests[2])
                        assertNull(fixture.db.getGroupChatSummaryDao().getLatest(id))
                    }
                } finally {
                    groups.deleteSession(id)
                    llm.deleteProvider(secondProviderId)
                }
            }
        }

    /** 群聊多成员批次中，最后一位成员按实际历史通过候选摘要预算校验后应提交落库。 */
    @Test
    fun groupPreReplySummaryPersistsAfterLastSpeakerFitsActualHistory() = runBlocking {
        withFixture(contextTokens = 16_384) { fixture ->
            val groups = GlobalContext.get().get<GroupChatRepository>()
            val llm = GlobalContext.get().get<LLMRepository>()
            val secondProviderId = llm.saveProvider(
                provider = LLMProvider(
                    name = "Second speaker comfortable 4k fixture",
                    providerType = LLMProviderType.Custom,
                    protocol = LLMProviderProtocol.OpenAICompatible,
                    baseUrl = "http://127.0.0.1:${fixture.server.port}",
                    model = "fixture-4k-ok",
                    contextTokens = 4_096,
                    maxTokens = 1_024,
                ),
            )
            val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                data = GroupChatSession(
                    title = "Group deferred summary commit",
                    createTime = 1,
                    latestTime = 1,
                    userName = "User",
                    userDescription = "",
                    activationStrategy = GroupChatSession.ActivationStrategy.List,
                ),
            )
            try {
                fixture.db.getCharacterLLMProviderAssociationDao().insertOrReplace(
                    data = CharacterLLMProviderAssociation(
                        characterId = fixture.characters.last(),
                        llmProviderId = secondProviderId,
                    ),
                )
                configureReplySummary(responseTokens = 1_024)
                val summaryText = "VERIFIED_DEFERRED_GROUP_SUMMARY"
                fixture.server.responseAtRequest[1] =
                    """{"choices":[{"message":{"content":${JSONObject.quote(summaryText)}},"finish_reason":"stop"}]}"""
                fixture.characters.forEachIndexed { index, characterId ->
                    fixture.db.getGroupChatMemberDao().insertOrReplace(
                        data = GroupChatMember(
                            sessionId = id,
                            characterId = characterId,
                            sortOrder = index,
                        ),
                    )
                }
                val earlierId = groups.createMessage(
                    sessionId = id,
                    source = GroupChatMessage.Source.User,
                    content = "An earlier group turn. ".repeat(40),
                    speakerCharacterId = null,
                    speakerNameSnapshot = "User",
                )
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    await("group chat initialization") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Confirm deferred summary commit"))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    await("both group speakers replied and summary committed") {
                        val state =
                            vm.uiStateFlow.value as? GroupChatUiState.Normal ?: return@await false
                        state.conversationState.generationState == GroupChatGenerationState.Idle &&
                            groups.getMessageCount(id) == 4
                    }
                    assertEquals(3, fixture.server.requests.size)
                    assertTrue(summaryText in fixture.server.requests[1])
                    assertTrue(summaryText in fixture.server.requests[2])
                    val saved = fixture.db.getGroupChatSummaryDao().getLatest(id)
                    assertEquals(summaryText, saved?.content)
                    assertEquals(earlierId, saved?.coveredMessageId)
                }
            } finally {
                groups.deleteSession(id)
                llm.deleteProvider(secondProviderId)
            }
        }
    }

    /** 按条数触发的 Classic 群聊摘要在一个历史槽位内保留真正覆盖的消息。 */
    @Test
    fun groupClassicSummaryByMessageCountUsesItsOnlySlotForTheCoveredMessage() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val groups = GlobalContext.get().get<GroupChatRepository>()
            val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                data = GroupChatSession(
                    title = "Group classic summary by count",
                    createTime = 1,
                    latestTime = 1,
                    activationStrategy = GroupChatSession.ActivationStrategy.List,
                ),
            )
            val previousTrigger = AppModel.summaryTriggerMessageCount
            try {
                // 一轮图文上下文只允许保留一条历史，摘要必须选用户输入而非刚生成的回复。
                AppModel.autoSummaryEnabled = true
                AppModel.summaryMode = SummaryMode.Classic.persistedValue
                AppModel.summaryTriggerMessageCount = 2
                AppModel.maxPromptHistoryMessages = 1
                fixture.db.getGroupChatMemberDao().insertOrReplace(
                    data = GroupChatMember(
                        sessionId = id,
                        characterId = fixture.characters.first(),
                        sortOrder = 0,
                    ),
                )
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    await("group chat initialization") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    val userMessage = "First group clue"
                    vm.emit(GroupChatUiIntent.ChangeInputDraft(userMessage))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    await("classic group summary saved") {
                        fixture.db.getGroupChatSummaryDao().getLatest(id) != null
                    }
                    val messages = requireNotNull(groups.getGroupChatData(id)).messages
                    assertEquals(2, fixture.server.requests.size)
                    val summaryRequest = fixture.server.requests.last()
                    assertTrue(userMessage in summaryRequest)
                    assertFalse(messages.last().content in summaryRequest)
                    assertEquals(
                        messages.first().id,
                        fixture.db.getGroupChatSummaryDao().getLatest(id)?.coveredMessageId,
                    )
                }
            } finally {
                AppModel.summaryTriggerMessageCount = previousTrigger
                groups.deleteSession(id)
            }
        }
    }

    /** 群聊续写前的 Classic 摘要保留当前角色卡，末条原文供正式回复使用。 */
    @Test
    fun groupClassicSummaryBeforeContinueExcludesLatestMessageAndChecksBudget() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val groups = GlobalContext.get().get<GroupChatRepository>()
            val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                data = GroupChatSession(
                    title = "Group classic summary before continue",
                    createTime = 1,
                    latestTime = 1,
                    userName = "User",
                    userDescription = "",
                    activationStrategy = GroupChatSession.ActivationStrategy.List,
                ),
            )
            try {
                // 使用 Classic 摘要并预留足够空间，验证无触发用户消息的续写也会保护末条原文。
                configureReplySummary(responseTokens = 400)
                AppModel.summaryMode = SummaryMode.Classic.persistedValue
                fixture.characters.forEachIndexed { index, characterId ->
                    fixture.db.getGroupChatMemberDao().insertOrReplace(
                        data = GroupChatMember(
                            sessionId = id,
                            characterId = characterId,
                            sortOrder = index,
                        ),
                    )
                }
                val earlier = "Earlier group clue"
                val latest = "Latest assistant opening"
                val earlierId = groups.createMessage(
                    sessionId = id,
                    source = GroupChatMessage.Source.User,
                    content = earlier + " An earlier group turn.".repeat(80),
                    speakerCharacterId = null,
                    speakerNameSnapshot = "User",
                )
                groups.createMessage(
                    sessionId = id,
                    source = GroupChatMessage.Source.Character,
                    content = latest,
                    speakerCharacterId = fixture.characters.last(),
                    speakerNameSnapshot = "Fixture 1",
                )
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    await("group chat initialization") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    vm.emit(GroupChatUiIntent.ContinueLast)
                    await("group continue reply") {
                        val state =
                            vm.uiStateFlow.value as? GroupChatUiState.Normal ?: return@await false
                        state.conversationState.generationState == GroupChatGenerationState.Idle &&
                            fixture.server.requests.size == 2
                    }
                    val (summaryRequest, replyRequest) = fixture.server.requests
                    // 默认 Swap 模式应继续使用原发言者的卡片，即使末条原文已移出摘要历史。
                    assertTrue("Fixture 1 character description" in summaryRequest)
                    assertFalse("Fixture 0 character description" in summaryRequest)
                    assertTrue(earlier in summaryRequest)
                    assertFalse(latest in summaryRequest)
                    assertTrue(latest in replyRequest)
                    assertFalse(earlier in replyRequest)
                    assertEquals(
                        earlierId,
                        fixture.db.getGroupChatSummaryDao().getLatest(id)?.coveredMessageId,
                    )
                }
            } finally {
                groups.deleteSession(id)
            }
        }
    }

    /** 按条数和手动触发的群聊 Classic 摘要都不能覆盖被 Prompt 正则移除的消息。 */
    @Test
    fun groupClassicSummaryRejectsFilteredBoundaryForMessageCountAndManualTriggers() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val koin = GlobalContext.get()
            val groups = koin.get<GroupChatRepository>()
            val id = groups.createSession(
                title = "Group classic summary coverage",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.Pooled,
                allowSelfResponses = false,
            )
            val previousTrigger = AppModel.summaryTriggerMessageCount
            val statusOnly = "STATUS_ONLY"
            try {
                // 保留本地状态消息，仅在构建模型请求时过滤正文。
                val characterId = fixture.characters.first()
                fixture.bindCharacterScript(
                    characterId = characterId,
                    enabled = false,
                    script = RegexScript(
                        id = "remove-status-only",
                        scriptName = "Remove status message from prompt",
                        findRegex = "^STATUS_ONLY$",
                        replaceString = "",
                        placement = listOf(RegexPlacement.UserInput.value),
                        promptOnly = true,
                    ),
                )
                // 经典摘要只继承公共链，显式选择角色的组作为本群共有规则。
                val selection = fixture.regex.settings(RegexDestination(RegexOwnerType.Group, id))
                val shared =
                    requireNotNull(selection.characters.single { it.id == characterId }.groupId)
                fixture.regex.save(selection, listOf(shared), enabled = true)
                assertFalse(fixture.db.getRegexScriptDao().isCharacterAuthorized(characterId))
                AppModel.summaryMode = SummaryMode.Classic.persistedValue
                AppModel.summaryTriggerMessageCount = 3
                AppModel.autoSummaryEnabled = true
                groups.createMessage(
                    sessionId = id,
                    source = GroupChatMessage.Source.User,
                    content = "Earlier group clue",
                    speakerCharacterId = null,
                    speakerNameSnapshot = "User",
                )
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    fun state() = vm.uiStateFlow.value as? GroupChatUiState.Normal
                    await("group chat initialization") { state() != null }

                    // 首次发送把状态消息放在自动摘要的目标边界，成员回复仍应正常完成。
                    vm.emit(GroupChatUiIntent.ChangeInputDraft(statusOnly))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    await("group reply and message-count summary check") {
                        groups.getMessageCount(id) == 3 &&
                            state()?.conversationState?.generationState == GroupChatGenerationState.Idle
                    }
                    assertEquals(1, fixture.server.requests.size)
                    assertNull(fixture.db.getGroupChatSummaryDao().getLatest(id))

                    // 手动摘要以末条消息为边界，等本轮提示发出再检查草稿和请求记录。
                    groups.createMessage(
                        sessionId = id,
                        source = GroupChatMessage.Source.User,
                        content = statusOnly,
                        speakerCharacterId = null,
                        speakerNameSnapshot = "User",
                    )
                    withTimeout(timeMillis = 30_000) {
                        vm.viewEventFlow.onSubscription {
                            vm.emit(GroupChatUiIntent.SummarizeNow)
                        }.first()
                    }
                    await("manual summary completion") {
                        state()?.page == GroupChatPage.Settings &&
                            state()?.dialogState == GroupChatDialogState.None
                    }
                    assertFalse(checkNotNull(state()).settingsState.summary.hasChanges)
                    assertEquals(1, fixture.server.requests.size)
                }
            } finally {
                AppModel.summaryTriggerMessageCount = previousTrigger
                groups.deleteSession(id)
            }
        }
    }

    /** 单聊按条数与手动触发的 Classic 摘要都不能覆盖被正则移除的消息。 */
    @Test
    fun chatClassicSummaryRejectsFilteredBoundaryForMessageCountAndManualTriggers() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val koin = GlobalContext.get()
            val chats = koin.get<ChatRepository>()
            val characterId = fixture.characters.first()
            val sessionId = chats.createSession(
                characterId = characterId,
                title = "Chat classic summary coverage",
                userNote = "",
                lorebookEntryIds = emptyList(),
            )
            val previousTrigger = AppModel.summaryTriggerMessageCount
            val statusOnly = "STATUS_ONLY"
            try {
                // 保留一条能通过 Prompt 校验的历史，使被过滤的目标边界成为唯一拒绝原因。
                fixture.bindCharacterScript(
                    characterId = characterId,
                    enabled = true,
                    script = RegexScript(
                        id = "remove-status-only",
                        scriptName = "Remove status message from prompt",
                        findRegex = "^STATUS_ONLY$",
                        replaceString = "",
                        placement = listOf(RegexPlacement.UserInput.value),
                        promptOnly = true,
                    ),
                )
                AppModel.summaryMode = SummaryMode.Classic.persistedValue
                AppModel.summaryTriggerMessageCount = 3
                AppModel.autoSummaryEnabled = true
                chats.createMessage(
                    sessionId = sessionId,
                    source = ChatMessage.Source.User,
                    content = "Earlier chat clue",
                )

                val intent = Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, sessionId.toString())
                ActivityScenario.launch<ChatActivity>(intent).use { scenario ->
                    lateinit var vm: ChatViewModel
                    scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                    fun state() = vm.uiStateFlow.value as? ChatUiState.Normal
                    await("chat initialization") { state() != null }

                    // 先观察到按条数摘要已启动，再等待结束，避免把回复完成误判为摘要完成。
                    withTimeout(timeMillis = 30_000) {
                        vm.uiStateFlow.onSubscription {
                            vm.emit(ChatUiIntent.ChangeInputDraft(statusOnly))
                            vm.emit(ChatUiIntent.SendMessage)
                        }.filterIsInstance<ChatUiState.Normal>()
                            .first { it.dialogState == ChatDialogState.Summarizing }
                    }
                    await("message-count summary completion") {
                        state()?.dialogState == ChatDialogState.None
                    }
                    assertEquals(1, fixture.server.requests.size)
                    assertTrue("Earlier chat clue" in fixture.server.requests.single())
                    assertNull(chats.getLatestSummary(sessionId))

                    // 手动摘要以末条为边界，必须给出错误提示并保持已保存摘要和草稿不变。
                    chats.createMessage(
                        sessionId = sessionId,
                        source = ChatMessage.Source.User,
                        content = statusOnly,
                    )
                    withTimeout(timeMillis = 30_000) {
                        vm.viewEventFlow.onSubscription {
                            vm.emit(ChatUiIntent.SummarizeNow)
                        }.first()
                    }
                    await("manual summary completion") {
                        state()?.page == ChatPage.Settings && state()?.dialogState == ChatDialogState.None
                    }
                    assertFalse(checkNotNull(state()).settingsState.summary.hasChanges)
                    assertEquals(1, fixture.server.requests.size)
                    assertNull(chats.getLatestSummary(sessionId))
                }
            } finally {
                AppModel.summaryTriggerMessageCount = previousTrigger
                chats.deleteSession(sessionId)
            }
        }
    }

    /** Classic 摘要放不下覆盖边界时，正式回复仍发送原有历史。 */
    @Test
    fun classicSummaryBeforeReplyRequiresEarlierHistoryInItsBudget() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val sessionId = chats.createSession(
                characterId = fixture.characters.first(),
                title = "Classic summary before reply",
                userNote = "",
                lorebookEntryIds = emptyList(),
            )
            try {
                // 正式回复的预算可容纳历史，摘要模型的输出预留只给短消息留下空间。
                configureReplySummary(responseTokens = 5_800)
                AppModel.summaryMode = SummaryMode.Classic.persistedValue
                val earlier = "Earlier story clue"
                val pending = "Current user turn"
                chats.createMessage(
                    sessionId = sessionId,
                    source = ChatMessage.Source.User,
                    content = earlier + " Earlier scene.".repeat(1_200),
                )

                // 无有效摘要可提交时，直接发送先前构建且保留原文的回复。
                sendChatMessageAndAwaitReply(fixture, chats, sessionId, pending)
                assertNull(chats.getLatestSummary(sessionId))
                val replyRequest = fixture.server.requests.single()
                assertTrue(earlier in replyRequest)
                assertTrue(pending in replyRequest)
            } finally {
                chats.deleteSession(sessionId)
            }
        }
    }

    /** 有效的 Classic 摘要覆盖已发送的历史，待回复消息只进入正式回复。 */
    @Test
    fun classicSummaryBeforeReplySavesCoveredHistoryAndKeepsThePendingTurn() = runBlocking {
        withFixture(contextTokens = 8_192) { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val sessionId = chats.createSession(
                characterId = fixture.characters.first(),
                title = "Classic summary coverage",
                userNote = "",
                lorebookEntryIds = emptyList(),
            )
            try {
                // 为摘要留出可用输入空间，让覆盖边界和待回复消息能在两次请求中区分。
                configureReplySummary(responseTokens = 400)
                AppModel.summaryMode = SummaryMode.Classic.persistedValue
                val earlier = "Earlier story clue"
                val pending = "Current user turn"
                val earlierId = chats.createMessage(
                    sessionId = sessionId,
                    source = ChatMessage.Source.User,
                    content = earlier + " An earlier turn.".repeat(80),
                )

                // 覆盖位置推进到进入摘要的原文，正式回复使用新摘要和待回复消息。
                sendChatMessageAndAwaitReply(fixture, chats, sessionId, pending)
                assertEquals(2, fixture.server.requests.size)
                val (summaryRequest, replyRequest) = fixture.server.requests
                assertTrue(earlier in summaryRequest)
                assertFalse(pending in summaryRequest)
                assertTrue(pending in replyRequest)
                assertFalse(earlier in replyRequest)
                assertEquals(earlierId, chats.getLatestSummary(sessionId)?.coveredMessageId)
            } finally {
                chats.deleteSession(sessionId)
            }
        }
    }

    /** 内容过滤终止的 Responses 摘要不提交记忆，原有历史仍用于正式回复。 */
    @Test
    fun filteredResponsesSummaryDoesNotAdvanceCoverageBeforeReply() = runBlocking {
        withFixture(
            protocol = LLMProviderProtocol.OpenAIResponses,
            contextTokens = 8_192
        ) { fixture ->
            val chats = GlobalContext.get().get<ChatRepository>()
            val sessionId = chats.createSession(
                characterId = fixture.characters.first(),
                title = "Filtered summary before reply",
                userNote = "",
                lorebookEntryIds = emptyList(),
            )
            try {
                // 第一次请求返回带部分正文的过滤终态，第二次交付正常回复。
                configureReplySummary(responseTokens = 400)
                fixture.server.filterResponsesAtRequest = 1
                val earlier = "Earlier story clue"
                chats.createMessage(
                    sessionId = sessionId,
                    source = ChatMessage.Source.User,
                    content = earlier + " An earlier turn.".repeat(80),
                )

                // 验证过滤只影响摘要，正常回复沿用摘要之前的历史窗口。
                sendChatMessageAndAwaitReply(fixture, chats, sessionId, "Send the normal reply")
                assertEquals(2, fixture.server.requests.size)
                assertTrue(earlier in fixture.server.requests.first())
                assertTrue(earlier in fixture.server.requests.last())
                assertNull(chats.getLatestSummary(sessionId))
            } finally {
                chats.deleteSession(sessionId)
            }
        }
    }

    /**
     * 通过单聊发送意图等待正式回复落库。
     * @param fixture 提供设备上下文的测试环境。
     * @param chats 查询本轮回复的仓库。
     * @param sessionId 测试会话 ID。
     * @param text 用户本轮输入。
     */
    private suspend fun sendChatMessageAndAwaitReply(
        fixture: Fixture,
        chats: ChatRepository,
        sessionId: Long,
        text: String,
    ) {
        val intent = Intent(fixture.context, ChatActivity::class.java)
            .putExtra(ChatActivity.EXTRA_SESSION_ID, sessionId.toString())
        ActivityScenario.launch<ChatActivity>(intent).use { scenario ->
            // 等页面恢复会话后从同一入口提交输入及发送意图。
            lateinit var viewModel: ChatViewModel
            scenario.onActivity { viewModel = ViewModelProvider(it)[ChatViewModel::class.java] }
            await("chat initialization") { viewModel.uiStateFlow.value is ChatUiState.Normal }
            viewModel.emit(ChatUiIntent.ChangeInputDraft(text))
            viewModel.emit(ChatUiIntent.SendMessage)

            // 等待角色回复落库后再关闭页面，避免生命周期取消仍在执行的请求。
            await("assistant reply") {
                chats.getAllChatMessagesBySessionId(sessionId)
                    .any { it.source == ChatMessage.Source.Char && it.content.isNotBlank() }
            }
        }
    }

    /** 让本机测试请求在当前回合按占比触发 Raw 摘要。 */
    private fun configureReplySummary(responseTokens: Int) {
        AppModel.autoSummaryEnabled = true
        AppModel.summaryByContextEnabled = true
        AppModel.summaryTriggerContextPercent = 1
        AppModel.summaryMode = SummaryMode.Raw.persistedValue
        AppModel.summaryResponseTokens = responseTokens
    }

    /** 输入落库时切换身份，Raw 摘要仍应复用发送开始时的身份。 */
    @Test
    fun chatSendFreezesPersonaThroughRawSummary() = runBlocking {
        verifyPersonaSnapshot(SummaryMode.Raw)
    }

    /** 从普通单聊入口走通新协议、原始历史摘要及人设切换。 */
    @Test
    fun interactionsChatSendAndRawSummaryUseTheSelectedProtocol() = runBlocking {
        verifyPersonaSnapshot(SummaryMode.Raw, LLMProviderProtocol.GeminiInteractions)
    }

    /** Classic 摘要重建 Prompt 时也不得重新查询本轮有效身份。 */
    @Test
    fun chatSendFreezesPersonaThroughClassicSummary() = runBlocking {
        verifyPersonaSnapshot(SummaryMode.Classic)
    }

    /** 与角色设置页共用建组、绑定和授权流程。 */
    private suspend fun Fixture.bindCharacterScript(
        characterId: Long,
        enabled: Boolean,
        script: RegexScript,
    ) {
        val group = regex.create(script.scriptName, listOf(script))
        createdGroups += group
        val original = regex.settings(RegexDestination(RegexOwnerType.Character, characterId))
        regex.save(original, listOf(group), enabled)
    }

    /**
     * 在用户消息提交与请求构建之间制造确定的身份切换，验证实际发出的内容。
     * @param mode 本轮自动摘要采用的模式。
     */
    private suspend fun verifyPersonaSnapshot(
        mode: SummaryMode,
        protocol: LLMProviderProtocol = LLMProviderProtocol.OpenAICompatible,
    ) = withFixture(protocol) { fixture ->
        val koin = GlobalContext.get()
        val personas = koin.get<UserPersonaRepository>()
        val chats = koin.get<ChatRepository>()
        val dao = fixture.db.getUserPersonaDao()
        val first = dao.insert(UserPersona(name = "Alpha", description = "alpha-persona-marker"))
        val second = dao.insert(UserPersona(name = "Beta", description = "beta-persona-marker"))
        val id = fixture.db.getChatSessionDao().insertOrReplace(
            ChatSession(
                characterId = fixture.characters.first(), createTime = 1, latestTime = 1,
                lorebookEntrySet = "[]", title = "Persona snapshot", userNote = "",
                userPersonaId = first, userName = null, userDescription = null,
            )
        )
        val oldMode = AppModel.summaryMode
        val oldTrigger = AppModel.summaryTriggerMessageCount
        val sql = fixture.db.openHelper.writableDatabase
        try {
            // 限定到本次会话，在 Source 正则完成后、Prompt 读取前确定地切换绑定。
            sql.execSQL(
                """CREATE TRIGGER test_persona_switch AFTER INSERT ON chat_messages
                WHEN NEW.sessionId = $id AND NEW.source = 'User'
                BEGIN UPDATE chat_sessions SET userPersonaId = $second WHERE id = $id; END"""
            )
            fixture.bindCharacterScript(
                characterId = fixture.characters.first(),
                enabled = true,
                script = RegexScript(
                    id = "persona-snapshot", scriptName = "Persona snapshot",
                    findRegex = "identity|A blue square is visible\\.",
                    replaceString = "{{user}}:{{persona}}",
                    placement = listOf(
                        RegexPlacement.UserInput.value,
                        RegexPlacement.AiResponse.value
                    ),
                ),
            )
            AppModel.autoSummaryEnabled = true
            AppModel.summaryMode = mode.persistedValue
            AppModel.summaryTriggerMessageCount = 1
            // Classic 的单条历史窗口应选中覆盖边界，保留新回复的原文。
            if (mode == SummaryMode.Classic) AppModel.maxPromptHistoryMessages = 1
            ActivityScenario.launch<ChatActivity>(
                Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString())
            ).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { vm = ViewModelProvider(it)[ChatViewModel::class.java] }
                await("chat initialization") { vm.uiStateFlow.value is ChatUiState.Normal }
                vm.emit(ChatUiIntent.ChangeInputDraft("identity"))
                vm.emit(ChatUiIntent.SendMessage)
                await("$mode summary commit") { chats.getLatestSummary(id) != null }
                // 请求、输出正则和摘要必须同用 Alpha，即使持久化绑定已经成为 Beta。
                val messages = chats.getAllChatMessagesBySessionId(id)
                assertEquals(messages.first().id, chats.getLatestSummary(id)?.coveredMessageId)
                assertEquals(second, chats.getSessionById(id)!!.userPersonaId)
                assertEquals(
                    "Alpha:alpha-persona-marker",
                    messages.first { it.source == ChatMessage.Source.User }.content
                )
                assertEquals(
                    "Alpha:alpha-persona-marker",
                    messages.first { it.source == ChatMessage.Source.Char }.content
                )
                assertTrue(fixture.server.requests.size >= 2)
                val usage = fixture.db.getLLMTokenUsageDao().getRecentRecords(0L, 20)
                    .filter { it.providerId == AppModel.currentLLMProvider }
                assertTrue(usage.size >= 2)
                assertTrue(usage.all { it.protocol == protocol })
                assertTrue(fixture.server.requests.all { "alpha-persona-marker" in it && "beta-persona-marker" !in it })
                await("$mode summary dialog dismissal") { (vm.uiStateFlow.value as? ChatUiState.Normal)?.dialogState == ChatDialogState.None }
                AppModel.autoSummaryEnabled = false
                vm.emit(ChatUiIntent.ChangeInputDraft("identity"))
                vm.emit(ChatUiIntent.SendMessage)
                await("reply using newly selected persona") {
                    chats.getAllChatMessagesBySessionId(id)
                        .count { it.source == ChatMessage.Source.Char } == 2
                }
                assertEquals(
                    "Beta:beta-persona-marker",
                    chats.getAllChatMessagesBySessionId(id)
                        .last { it.source == ChatMessage.Source.User }.content
                )
            }
        } finally {
            // 释放测试触发器并恢复摘要偏好，不改变用户的默认身份选择。
            sql.execSQL("DROP TRIGGER IF EXISTS test_persona_switch")
            AppModel.summaryMode = oldMode
            AppModel.summaryTriggerMessageCount = oldTrigger
            chats.deleteSession(id)
            personas.deleteTestPersona(first)
            personas.deleteTestPersona(second)
        }
    }

    @Test
    fun chatPureImageRetryHistoryAndSummaryUseOnePersistedUserMessage() = runBlocking {
        withFixture { fixture ->
            fixture.server.failNext = true
            val id = fixture.db.getChatSessionDao().insertOrReplace(
                data = ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Image flow test",
                    userNote = "",
                    userName = "User",
                    userDescription = "",
                ),
            )
            val repository = GlobalContext.get().get<ChatRepository>()
            ActivityScenario.launch<ChatActivity>(
                Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString()),
            ).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { chatActivity ->
                    vm = ViewModelProvider(chatActivity)[ChatViewModel::class.java]
                }
                withTimeout(timeMillis = 30_000) {
                    vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>().first()
                }
                vm.emit(ChatUiIntent.ImageAction(MessageImageAction.Choose(editing = false)))
                withTimeout(timeMillis = 30_000) {
                    vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                        .first { normal -> normal.imageState.draft.size == 1 && !normal.imageState.loadState.isBusy }
                }
                // Activity 配置重建复用 ViewModel，内存中的文字和图片草稿仍然保留。
                vm.emit(ChatUiIntent.ChangeInputDraft("unsent draft"))
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.inputDraft == "unsent draft" }
                scenario.recreate()
                scenario.onActivity { chatActivity ->
                    assertTrue(
                        vm === ViewModelProvider(
                            chatActivity
                        )[ChatViewModel::class.java]
                    )
                }
                val draftState = vm.uiStateFlow.value as ChatUiState.Normal
                assertEquals("unsent draft", draftState.conversationState.inputDraft)
                assertEquals(1, draftState.imageState.draft.size)
                vm.emit(ChatUiIntent.ChangeInputDraft(""))
                val provider =
                    fixture.db.getLLMProviderDao().getProviderById(AppModel.currentLLMProvider)!!
                fixture.db.getLLMProviderDao()
                    .update(provider.copy(imageInputSetting = ImageInputSetting.Unsupported))
                vm.emit(ChatUiIntent.SendMessage)
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.generationState is ChatGenerationState.Failed }
                val rejected = vm.uiStateFlow.value as ChatUiState.Normal
                assertFalse((rejected.conversationState.generationState as ChatGenerationState.Failed).canRetryReply)
                assertEquals(draftState.imageState.draft, rejected.imageState.draft)
                assertTrue(fixture.server.requests.isEmpty())
                fixture.db.getLLMProviderDao().update(provider)
                vm.emit(ChatUiIntent.SendMessage)
                await { ((vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.generationState as? ChatGenerationState.Failed)?.canRetryReply == true }
                val committed = repository.getMessagesWithImages(
                    repository.getAllChatMessagesBySessionId(id).map { message -> message.id })
                val failureDialog =
                    (vm.uiStateFlow.value as ChatUiState.Normal).dialogState as? ChatDialogState.GenerationFailure
                assertTrue(failureDialog?.canRetry == true)
                vm.emit(ChatUiIntent.RetryGeneration)
                await {
                    repository.getAllChatMessagesBySessionId(id)
                        .any { message -> message.source == ChatMessage.Source.Char }
                }
                assertEquals(
                    1,
                    repository.getAllChatMessagesBySessionId(id)
                        .count { message -> message.source == ChatMessage.Source.User },
                )
                val retried =
                    repository.getMessagesWithImages(committed.map { messageWithImages -> messageWithImages.key.messageId })
                assertEquals(committed, retried)
                assertTrue(fixture.server.requests.take(2).all { text -> "data:image/" in text })
                // 后续文字轮次仍然携带历史图片；手动摘要读取图片，成功后不再永久携带旧图。
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.generationState == ChatGenerationState.Idle }
                vm.emit(ChatUiIntent.ChangeInputDraft("Continue"))
                vm.emit(ChatUiIntent.SendMessage)
                await {
                    repository.getAllChatMessagesBySessionId(id)
                        .count { message -> message.source == ChatMessage.Source.Char } == 2
                }
                assertTrue("data:image/" in fixture.server.requests.last())
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.generationState == ChatGenerationState.Idle }
                vm.emit(ChatUiIntent.SummarizeNow)
                await("manual summary draft") {
                    val state = vm.uiStateFlow.value as? ChatUiState.Normal
                    state?.settingsState?.summary?.hasChanges == true &&
                        state.dialogState == ChatDialogState.None
                }
                assertEquals(null, repository.getLatestSummary(id))
                vm.emit(ChatUiIntent.SaveSettings)
                await("saved manual summary") { repository.getLatestSummary(id) != null }
                assertTrue("data:image/" in fixture.server.requests.last())
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.dialogState == ChatDialogState.None }
                delay(timeMillis = 400)
                screenshot("chat-images.png")
                vm.emit(ChatUiIntent.ChangeInputDraft("After summary"))
                vm.emit(ChatUiIntent.SendMessage)
                await {
                    repository.getAllChatMessagesBySessionId(id)
                        .count { message -> message.source == ChatMessage.Source.Char } == 3
                }
                assertFalse("data:image/" in fixture.server.requests.last())
                assertEquals(
                    1,
                    repository.getMessagesWithImages(
                        repository.getAllChatMessagesBySessionId(id).map { message -> message.id })
                        .sumOf { messageWithImages -> messageWithImages.images.size },
                )
                scenario.recreate()
            }
        }
    }

    @Test
    fun groupPureImageRunsTwoSpeakersWithTheSameAttachmentInSmallHistoryWindow() = runBlocking {
        verifyGroupImageFlow(LLMProviderProtocol.OpenAICompatible)
    }

    /** 新协议群聊的图像发言、流式重试与原位重生成复用相同的业务回归。 */
    @Test
    fun interactionsGroupImageStreamingPreservesMembersAndRetryHistory() = runBlocking {
        verifyGroupImageFlow(LLMProviderProtocol.GeminiInteractions)
    }

    /** 摘要覆盖末条图文后，空发送仍须给接话角色提供同一条原始消息。 */
    @Test
    fun groupReplyWithoutNewInputKeepsSummarizedImageAndText() = runBlocking {
        withFixture { fixture ->
            val koin = GlobalContext.get()
            val group = koin.get<GroupChatRepository>()
            val id = group.createSession(
                title = "Image summary reply",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
            )
            try {
                // 直接建立已保存的图文和摘要，让首个 HTTP 请求就是无新输入的接话。
                val avatar = koin.get<MessageImageRuntime>()
                    .prepareArchive(
                        owner = "summary-reply-image",
                        input = fixture.image.inputStream()
                    )
                val message = group.createUserMessageWithImages(
                    sessionId = id,
                    content = "Original image caption",
                    images = listOf(MessageImageInput.Prepared(avatar)),
                    speakerNameSnapshot = "User",
                )
                group.saveSummary(id, "Previously stored memory", message.key.messageId)

                val launchIntent = Intent(fixture.context, GroupChatActivity::class.java)
                    .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<GroupChatActivity>(launchIntent).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    await { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    vm.emit(GroupChatUiIntent.SendMessage)
                    await { fixture.server.requests.isNotEmpty() }
                    val request = fixture.server.requests.first()
                    assertTrue("Original image caption" in request)
                    assertTrue("data:image/" in request)
                    await {
                        group.getMessageCount(id) == 3 &&
                            (vm.uiStateFlow.value as? GroupChatUiState.Normal)
                                ?.conversationState?.generationState == GroupChatGenerationState.Idle
                    }
                }
            } finally {
                group.deleteSession(id)
            }
        }
    }

    private suspend fun verifyGroupImageFlow(protocol: LLMProviderProtocol) {
        withFixture(protocol) { fixture ->
            val interactions = protocol == LLMProviderProtocol.GeminiInteractions
            AppModel.streamEnabled = interactions
            val historyField = if (interactions) "input" else "messages"
            val imageMarker = if (interactions) "\"type\":\"image\"" else "data:image/"
            val repository = GlobalContext.get().get<GroupChatRepository>()
            val id = fixture.db.getGroupChatSessionDao().insertOrReplace(
                data = GroupChatSession(
                    title = "Group image test",
                    createTime = 1,
                    latestTime = 1,
                    userName = "User",
                    userDescription = "",
                    activationStrategy = GroupChatSession.ActivationStrategy.List,
                ),
            )
            fixture.characters.forEachIndexed { index, character ->
                fixture.db.getGroupChatMemberDao()
                    .insertOrReplace(
                        GroupChatMember(
                            sessionId = id,
                            characterId = character,
                            sortOrder = index
                        )
                    )
            }
            // 单条历史窗口也必须为第二位角色保留触发本轮的图片消息。
            AppModel.maxPromptHistoryMessages = 1
            ActivityScenario.launch<GroupChatActivity>(
                Intent(fixture.context, GroupChatActivity::class.java)
                    .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
            ).use { scenario ->
                lateinit var vm: GroupChatViewModel
                scenario.onActivity { groupChatActivity ->
                    vm = ViewModelProvider(groupChatActivity)[GroupChatViewModel::class.java]
                }
                withTimeout(timeMillis = 30_000) {
                    vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>().first()
                }
                vm.emit(GroupChatUiIntent.ImageAction(MessageImageAction.Choose(editing = false)))
                withTimeout(timeMillis = 30_000) {
                    vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                        .first { normal -> normal.imageState.draft.size == 1 && !normal.imageState.loadState.isBusy }
                }
                // Activity 配置重建复用 ViewModel，内存中的文字和图片草稿仍然保留。
                vm.emit(GroupChatUiIntent.ChangeInputDraft("unsent draft"))
                await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.inputDraft == "unsent draft" }
                scenario.recreate()
                scenario.onActivity { groupChatActivity ->
                    assertTrue(
                        vm === ViewModelProvider(
                            groupChatActivity
                        )[GroupChatViewModel::class.java]
                    )
                }
                val draftState = vm.uiStateFlow.value as GroupChatUiState.Normal
                assertEquals("unsent draft", draftState.conversationState.inputDraft)
                assertEquals(1, draftState.imageState.draft.size)
                vm.emit(GroupChatUiIntent.ChangeInputDraft(""))
                fixture.server.failAtRequest = 2
                vm.emit(GroupChatUiIntent.SendMessage)
                await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState is GroupChatGenerationState.Failed }
                val failed =
                    (vm.uiStateFlow.value as GroupChatUiState.Normal).conversationState.generationState as GroupChatGenerationState.Failed
                assertTrue(failed.canRetryReply)
                assertEquals(
                    1,
                    repository.getGroupChatData(id)!!.messages.count { message -> message.source == GroupChatMessage.Source.Character },
                )
                val session = repository.getSessionById(id)!!
                fixture.db.getGroupChatSessionDao().update(session.copy(autoModeEnabled = true))
                fixture.server.stallAtRequest = 4
                vm.emit(GroupChatUiIntent.RetryGeneration)
                vm.emit(GroupChatUiIntent.RetryGeneration)
                // 同一 Job 中 B 恢复成功后进入 AutoMode，第四个请求必须已释放旧图保护。
                await { fixture.server.requests.size == 4 }
                assertEquals(
                    1,
                    repository.getGroupChatData(id)!!.messages.count { message -> message.source == GroupChatMessage.Source.User },
                )
                assertTrue(fixture.server.requests.take(3).all { text -> imageMarker in text })
                assertFalse(imageMarker in fixture.server.requests[3])
                vm.emit(GroupChatUiIntent.StopGeneration)
                await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState == GroupChatGenerationState.Idle }
                assertEquals(
                    2,
                    repository.getGroupChatData(id)!!.messages.count { message -> message.source == GroupChatMessage.Source.Character },
                )
                // 停止后的新批次使用不支持图片的模型，已退出历史窗口的旧图不能阻断请求。
                fixture.db.getGroupChatSessionDao().update(session.copy(autoModeEnabled = false))
                val provider =
                    fixture.db.getLLMProviderDao().getProviderById(AppModel.currentLLMProvider)!!
                fixture.db.getLLMProviderDao()
                    .update(provider.copy(imageInputSetting = ImageInputSetting.Unsupported))
                vm.emit(GroupChatUiIntent.SendMessage)
                await { fixture.server.requests.size >= 5 }
                await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState == GroupChatGenerationState.Idle }
                assertTrue(fixture.server.requests.drop(3).all { text -> imageMarker !in text })
                // 续写和重生成重试时保留各自模式，重生成在成功前必须保留原历史。
                for (regenerate in listOf(false, true)) {
                    val before = repository.getGroupChatData(id)!!.messages
                    val replies =
                        before.count { message -> message.source == GroupChatMessage.Source.Character }
                    fixture.server.failNext = true
                    if (regenerate) vm.emit(GroupChatUiIntent.RegenerateMessage(before.last().id))
                    else vm.emit(GroupChatUiIntent.ContinueLast)
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState is GroupChatGenerationState.Failed }
                    if (regenerate) assertEquals(before, repository.getGroupChatData(id)!!.messages)
                    val failedRequest =
                        JSONObject(fixture.server.requests.last()).getJSONArray(historyField)
                            .toString()
                    vm.emit(GroupChatUiIntent.RetryGeneration)
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState == GroupChatGenerationState.Idle }
                    assertEquals(
                        failedRequest,
                        JSONObject(fixture.server.requests.last()).getJSONArray(historyField)
                            .toString(),
                    )
                    assertEquals(
                        replies + if (regenerate) 0 else 1,
                        repository.getGroupChatData(id)!!.messages.count { message -> message.source == GroupChatMessage.Source.Character },
                    )
                }
                screenshot("group-images.png")
            }
            repository.deleteSession(id)
        }
    }

    /** 在自动群聊中切换共用偏好，验证草稿及历史输出的取消、落库与发言归属。 */
    @Test
    fun groupImpersonationKeepsDraftAndCommitsOnlyUserTurns() = runBlocking {
        withFixture { fixture ->
            val group = GlobalContext.get().get<GroupChatRepository>()
            val presets = GlobalContext.get().get<PromptPresetRepository>()
            val id = group.createSession(
                title = "Writing fixture",
                userName = "Alex",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = true,
            )
            val oldOutput = AppModel.impersonationOutput
            val oldPreset = AppModel.activePromptPresetId
            val presetId = presets.create(name = "Group writing fixture", description = "")
            try {
                // 实际保存并激活独立模板，确保两条生成路径都读取当前预设的新键。
                val prompts = listOf(
                    PromptType.GroupImpersonation to "GROUP_ONLY {{user}} | all={{group}} | active={{groupNotMuted}}",
                    PromptType.GroupUserWriting to "GROUP_DRAFT_ONLY {{user}} | all={{group}} | active={{groupNotMuted}}\n[{{draft}}]",
                    PromptType.Impersonation to "SINGLE_IMPERSONATION",
                    PromptType.UserWriting to "SINGLE_WRITING",
                )
                prompts.forEachIndexed { index, (type, content) ->
                    presets.savePrompt(presetId, index + 1L, type, content)
                }
                presets.activate(presetId)
                group.updateMemberMuted(id, fixture.characters.last(), true)
                group.updateSession(requireNotNull(group.getSessionById(id)).copy(autoModeEnabled = true))
                val original = "I see {{user}}: "
                val intent = Intent(fixture.context, GroupChatActivity::class.java)
                    .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<GroupChatActivity>(intent).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    fun conversation() =
                        (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState
                    await { conversation() != null }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft(original))
                    val before = group.getSessionById(id)?.worldInfoStateJson
                    // 持续连接只返回一部分文字；停止后续写保留在输入框，群聊没有新增轮次。
                    AppModel.streamEnabled = true
                    AppModel.impersonationOutput = "draft"
                    fixture.server.stallAfterDelta = "<think>private</think>more"
                    vm.emit(GroupChatUiIntent.ImpersonateUser)
                    await("streamed draft") { conversation()?.inputDraft == original + "more" }
                    vm.emit(GroupChatUiIntent.ToggleWritingReasoning)
                    await("separate reasoning") {
                        (conversation()?.generationState as? GroupChatGenerationState.Impersonating)?.writing?.reasoningDetail == "private"
                    }
                    vm.emit(GroupChatUiIntent.StopGeneration)
                    await { conversation()?.generationState == GroupChatGenerationState.Idle }
                    assertEquals(original + "more", conversation()?.inputDraft)
                    assertEquals(0, group.getMessageCount(id))
                    assertEquals(before, group.getSessionById(id)?.worldInfoStateJson)
                    assertTrue(original in fixture.server.requests.single())

                    // 历史模式中断时只保存已收到的用户正文，群成员不能冒名接话。
                    AppModel.impersonationOutput = "message"
                    fixture.server.stallAfterDelta = "Alex: partial\nFixture 0: intrusion"
                    vm.emit(GroupChatUiIntent.ImpersonateUser)
                    await("streamed user preview") {
                        (conversation()?.generationState as? GroupChatGenerationState.Impersonating)?.preview != null
                    }
                    assertEquals(0, group.getMessageCount(id))
                    vm.emit(GroupChatUiIntent.StopGeneration)
                    await { conversation()?.generationState == GroupChatGenerationState.Idle }
                    val partial = requireNotNull(group.getLatestMessage(id))
                    assertEquals(GroupChatMessage.Source.User, partial.source)
                    assertEquals("Alex", partial.speakerNameSnapshot)
                    assertEquals(null, partial.speakerCharacterId)
                    assertEquals("partial", partial.content)
                    // 关闭流式后，从设置页再代写一次；每次点击只允许一次模型请求。
                    AppModel.streamEnabled = false
                    vm.emit(GroupChatUiIntent.OpenSettings)
                    vm.emit(GroupChatUiIntent.ImpersonateUser)
                    await("complete user turn") {
                        group.getMessageCount(id) == 2 && conversation()?.generationState == GroupChatGenerationState.Idle
                    }
                    assertEquals("A blue square is visible.", group.getLatestMessage(id)?.content)
                    assertEquals(original + "more", conversation()?.inputDraft)
                    // 空输入只使用身份提示词，仍按原输出设置回填输入框。
                    fixture.server.failNext = true
                    vm.emit(GroupChatUiIntent.ImpersonateUser)
                    await("failed user turn") { conversation()?.generationState is GroupChatGenerationState.Failed }
                    assertEquals(2, group.getMessageCount(id))
                    assertEquals(original + "more", conversation()?.inputDraft)
                    AppModel.impersonationOutput = "draft"
                    vm.emit(GroupChatUiIntent.DismissDialog)
                    vm.emit(GroupChatUiIntent.ChangeInputDraft(""))
                    vm.emit(GroupChatUiIntent.ImpersonateUser)
                    await("fresh draft") {
                        conversation()?.inputDraft == "A blue square is visible." &&
                            conversation()?.generationState == GroupChatGenerationState.Idle
                    }
                    assertEquals(2, group.getMessageCount(id))
                    assertEquals(5, fixture.server.requests.size)
                    assertTrue(fixture.server.requests.all { "GROUP_ONLY Alex | all=Fixture 0, Fixture 1 | active=Fixture 0" in it })
                    assertTrue("GROUP_DRAFT_ONLY Alex | all=Fixture 0, Fixture 1 | active=Fixture 0" in fixture.server.requests[0])
                    assertFalse("GROUP_DRAFT_ONLY" in fixture.server.requests[4])
                    assertFalse(
                        fixture.server.requests.subList(1, 4).any { "GROUP_DRAFT_ONLY" in it })
                    assertFalse(fixture.server.requests.any { "SINGLE_" in it })
                    assertFalse(original in fixture.server.requests[1])
                }
            } finally {
                AppModel.impersonationOutput = oldOutput
                presets.activate(oldPreset)
                presets.delete(presetId)
                group.deleteSession(id)
            }
        }
    }

    /** 设置页续写追加原角色发言，重生成失败保留正文，重试成功后只替换一条回复。 */
    @Test
    fun groupSettingsContinuesAndRetriesLatestReplyWithoutLosingTheOriginal() = runBlocking {
        withFixture { fixture ->
            val group = GlobalContext.get().get<GroupChatRepository>()
            val id = group.createSession(
                title = "Settings fixture",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
            )
            try {
                val speaker = fixture.characters.first()
                group.createMessage(
                    id,
                    GroupChatMessage.Source.Character,
                    "Initial reply",
                    speaker,
                    "Alice"
                )
                val intent = Intent(fixture.context, GroupChatActivity::class.java)
                    .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString())
                ActivityScenario.launch<GroupChatActivity>(intent).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity {
                        vm = ViewModelProvider(it)[GroupChatViewModel::class.java]
                    }
                    fun state() = vm.uiStateFlow.value as? GroupChatUiState.Normal
                    await { state() != null }

                    // 从设置中带着新场景续写，回到对话时保留原角色和输入草稿。
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("unsent"))
                    vm.emit(GroupChatUiIntent.OpenSettings)
                    vm.emit(GroupChatUiIntent.ChangeScenario("Test island"))
                    vm.emit(GroupChatUiIntent.ContinueLast)
                    // 占位记录可能先于生成状态出现，必须等完整正文落库后再触发重生成。
                    await("completed group continuation") {
                        group.getMessageCount(id) == 2 &&
                            group.getLatestCharacterMessage(id)?.content == "A blue square is visible." &&
                            state()?.conversationState?.generationState == GroupChatGenerationState.Idle
                    }
                    val latest = requireNotNull(group.getLatestCharacterMessage(id))
                    assertEquals(speaker, latest.speakerCharacterId)
                    assertEquals(GroupChatPage.Conversation, state()?.page)
                    assertEquals("unsent", state()?.conversationState?.inputDraft)
                    assertEquals("Test island", group.getSessionById(id)?.scenario)

                    // 固定目标正文，失败后检查原消息仍在，重试成功更新同一个 ID。
                    group.editMessageWithImages(
                        id,
                        latest.id,
                        "Original before retry",
                        images = emptyList()
                    )
                    fixture.server.failNext = true
                    vm.emit(GroupChatUiIntent.OpenSettings)
                    vm.emit(GroupChatUiIntent.RegenerateLast)
                    await { state()?.conversationState?.generationState is GroupChatGenerationState.Failed }
                    assertEquals("Original before retry", group.getMessageById(latest.id)?.content)
                    vm.emit(GroupChatUiIntent.RetryGeneration)
                    await { state()?.conversationState?.generationState == GroupChatGenerationState.Idle }
                    assertEquals(2, group.getMessageCount(id))
                    assertEquals(
                        "A blue square is visible.",
                        group.getMessageById(latest.id)?.content
                    )
                    assertFalse("Original before retry" in fixture.server.requests.last())
                }
            } finally {
                group.deleteSession(id)
            }
        }
    }

    /** 真实群聊编辑保存只处理新图，取消编辑不删除旧图，查看器读取入库版本。 */
    @Test
    fun groupEditingSavesNewImagesAndKeepsExistingAttachments() = runBlocking {
        withFixture { fixture ->
            val repository = GlobalContext.get().get<GroupChatRepository>()
            val files = GlobalContext.get().get<FileRepository>()
            val runtime = GlobalContext.get().get<MessageImageRuntime>()
            val id = repository.createSession(
                title = "Image edit test",
                userName = "User",
                userDescription = "",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
            )
            try {
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity { groupChatActivity ->
                        vm = ViewModelProvider(groupChatActivity)[GroupChatViewModel::class.java]
                    }
                    await { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    vm.emit(GroupChatUiIntent.ImageAction(MessageImageAction.Choose()))
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.imageState?.let { messageImageState -> messageImageState.draft.size == 1 && !messageImageState.loadState.isBusy } == true }
                    vm.emit(GroupChatUiIntent.SendMessage)
                    await { repository.getGroupChatData(id)!!.messages.count { message -> message.source == GroupChatMessage.Source.Character } == 2 }
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState == GroupChatGenerationState.Idle }
                    val message =
                        repository.getGroupChatData(id)!!.messages.single { message -> message.source == GroupChatMessage.Source.User }
                    val original = repository
                        .getMessagesWithImages(listOf(message.id))
                        .single()
                        .images
                        .single()
                        .image
                        .imageUuid
                    val originalBytes = requireNotNull(files.getFile(original)).readBytes()
                    // 已有图片不能因修改设置而重新压缩；新图在编辑保存时才固定尺寸。
                    AppModel.imageSendSettings = ImageSendSettings(
                        mode = ImageSendMode.Custom,
                        maxFileKiB = 64,
                        maxWidth = 128,
                        maxHeight = 128,
                    ).encode()
                    vm.emit(GroupChatUiIntent.StartEditMessage(message.id))
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.editingMessageId == message.id }
                    vm.emit(GroupChatUiIntent.ChangeEditingMessageDraft("edited"))
                    vm.emit(GroupChatUiIntent.ImageAction(MessageImageAction.Choose(editing = true)))
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.imageState?.let { messageImageState -> messageImageState.editing.size == 2 && !messageImageState.loadState.isBusy } == true }
                    assertEquals(
                        1,
                        repository.getMessagesWithImages(listOf(message.id)).single().images.size
                    )
                    vm.emit(GroupChatUiIntent.SaveEditingMessage)
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.editingMessageId == null }
                    val edited = repository.getMessagesWithImages(listOf(message.id)).single()
                    assertEquals("edited", edited.content)
                    assertEquals(2, edited.images.size)
                    assertEquals(original, edited.images.first().image.imageUuid)
                    assertTrue(originalBytes.contentEquals(requireNotNull(files.getFile(original)).readBytes()))
                    val refs = runtime.references(listOf(edited)).getValue(message.id)
                    assertTrue(refs.last().width <= 128 && refs.last().height <= 128)
                    vm.emit(
                        uiIntent = GroupChatUiIntent.ImageAction(
                            action = MessageImageAction.Preview(
                                ids = edited.images.map { messageImageWithFile ->
                                    messageImageWithFile.image.imageUuid
                                },
                                index = 1,
                            ),
                        ),
                    )
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.imageState?.preview?.bitmap != null }
                    delay(timeMillis = 200)
                    screenshot("group-image-viewer.png")
                    vm.emit(GroupChatUiIntent.ImageAction(MessageImageAction.ClosePreview))
                    vm.emit(GroupChatUiIntent.StartEditMessage(message.id))
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.editingMessageId == message.id }
                    vm.emit(
                        GroupChatUiIntent.ImageAction(
                            MessageImageAction.Remove(
                                uuid = original,
                                editing = true
                            )
                        )
                    )
                    vm.emit(GroupChatUiIntent.CancelEditingMessage)
                    await { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.editingMessageId == null }
                    assertEquals(
                        edited,
                        repository.getMessagesWithImages(listOf(message.id)).single()
                    )
                }
            } finally {
                repository.deleteSession(id)
            }
        }
    }

    /** 直接触发 MVI 验证预留的角色图片能力；界面不开放新增入口，模拟服务端接收 assistant 图片。 */
    @Test
    fun chatCharacterImageEditingFlowsIntoPromptAndCancelPreservesAttachment() = runBlocking {
        withFixture { fixture ->
            val repository = GlobalContext.get().get<ChatRepository>()
            val id = fixture.db.getChatSessionDao().insertOrReplace(
                data = ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Character image",
                    userNote = "",
                    userName = "User",
                    userDescription = "",
                ),
            )
            val messageId = repository.createMessage(id, ChatMessage.Source.Char, "reply")
            ActivityScenario.launch<ChatActivity>(
                Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString()),
            ).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { chatActivity ->
                    vm = ViewModelProvider(chatActivity)[ChatViewModel::class.java]
                }
                await { vm.uiStateFlow.value is ChatUiState.Normal }
                // 角色消息从无图变为纯图，写回时不得改成 User 或丢弃新附件。
                vm.emit(ChatUiIntent.StartEditMessage(messageId.toString()))
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.editingMessageId == messageId.toString() }
                vm.emit(ChatUiIntent.ChangeEditingMessageDraft(""))
                vm.emit(ChatUiIntent.ImageAction(MessageImageAction.Choose(editing = true)))
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.imageState?.let { messageImageState -> messageImageState.editing.size == 1 && !messageImageState.loadState.isBusy } == true }
                screenshot("chat-character-image-edit.png")
                vm.emit(ChatUiIntent.SaveEditingMessage)
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.editingMessageId == null }
                val saved = repository.getMessagesWithImages(listOf(messageId)).single()
                assertEquals(ChatMessage.Source.Char.name, saved.source)
                assertEquals("", saved.content)
                val uuid = saved.images.single().image.imageUuid
                // 放弃删除草稿不影响持久化图片，下一轮请求仍读取角色的图片。
                vm.emit(ChatUiIntent.StartEditMessage(messageId.toString()))
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.editingMessageId != null }
                vm.emit(
                    ChatUiIntent.ImageAction(
                        MessageImageAction.Remove(
                            uuid = uuid,
                            editing = true
                        )
                    )
                )
                vm.emit(ChatUiIntent.CancelEditingMessage)
                await { (vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.editingMessageId == null }
                assertEquals(saved, repository.getMessagesWithImages(listOf(messageId)).single())
                vm.emit(ChatUiIntent.ChangeInputDraft("Continue"))
                vm.emit(ChatUiIntent.SendMessage)
                await {
                    repository.getAllChatMessagesBySessionId(id)
                        .count { message -> message.source == ChatMessage.Source.Char } == 2
                }
                assertAssistantPlaceholder(fixture.server.requests.last())
            }
        }
    }

    /** 绕过界面入口验证群聊预留能力，保留发言者快照并向模拟服务端发送角色图片占位。 */
    @Test
    fun groupCharacterImageEditingPreservesSpeakerAndFlowsIntoPrompt() = runBlocking {
        withFixture { fixture ->
            val repository = GlobalContext.get().get<GroupChatRepository>()
            val id = repository.createSession(
                title = "Character image",
                userName = "User",
                userDescription = "",
                characterIds = fixture.characters,
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
            )
            try {
                val original = GroupChatMessage(
                    sessionId = id,
                    createTime = 1,
                    source = GroupChatMessage.Source.Character,
                    content = "reply",
                    speakerCharacterId = fixture.characters.first(),
                    speakerNameSnapshot = "Fixture 0",
                    generationBatchId = "original-batch",
                )
                val messageId = fixture.db.getGroupChatMessageDao().insertOrReplace(original)
                ActivityScenario.launch<GroupChatActivity>(
                    Intent(fixture.context, GroupChatActivity::class.java)
                        .putExtra(GroupChatActivity.EXTRA_SESSION_ID, id.toString()),
                ).use { scenario ->
                    lateinit var vm: GroupChatViewModel
                    scenario.onActivity { groupChatActivity ->
                        vm = ViewModelProvider(groupChatActivity)[GroupChatViewModel::class.java]
                    }
                    await("group ready") { vm.uiStateFlow.value is GroupChatUiState.Normal }
                    // 从已有角色回复添加图片，附件与空正文必须共同提交。
                    vm.emit(GroupChatUiIntent.StartEditMessage(messageId))
                    await("group editing target") { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.editingMessageId == messageId }
                    vm.emit(GroupChatUiIntent.ChangeEditingMessageDraft(""))
                    vm.emit(GroupChatUiIntent.ImageAction(MessageImageAction.Choose(editing = true)))
                    await("group image picked") { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.imageState?.let { messageImageState -> messageImageState.editing.size == 1 && !messageImageState.loadState.isBusy } == true }
                    screenshot("group-character-image-edit.png")
                    vm.emit(GroupChatUiIntent.SaveEditingMessage)
                    await("group edit saved") { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.editingMessageId == null }
                    assertEquals(
                        original.copy(id = messageId, content = ""),
                        repository.getMessageById(messageId)
                    )
                    assertEquals(
                        1,
                        repository.getMessagesWithImages(listOf(messageId)).single().images.size
                    )
                    // 正常发言读取同一份角色附件，不用 User 来源伪装历史。
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Continue"))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    await("group generated reply") { repository.getGroupChatData(id)!!.messages.count { message -> message.source == GroupChatMessage.Source.Character } >= 2 }
                    await("group idle") { (vm.uiStateFlow.value as? GroupChatUiState.Normal)?.conversationState?.generationState == GroupChatGenerationState.Idle }
                    assertAssistantPlaceholder(fixture.server.requests.first())
                    verifyGroupCaptionReuse(fixture, id)
                }
            } finally {
                repository.deleteSession(id)
            }
        }
    }

    /** 两位发言者接话时共用同一历史角色图，只识别一次。 */
    private suspend fun verifyGroupCaptionReuse(fixture: Fixture, sessionId: Long) {
        val koin = GlobalContext.get()
        AppModel.imageCaptionEnabled = true
        AppModel.imageCaptionLLMProvider = 0L
        val preparer = koin.get<GroupChatReplyPreparer>()
        val templates = koin.get<PromptPresetRepository>().getActiveSnapshot()
        val before = fixture.server.requests.size
        repeat(2) { index ->
            val prepared = preparer.prepare(
                sessionId = sessionId,
                templates = templates,
                generationMode = GroupChatGenerationMode.Normal,
                contextMember = { members -> members[index] },
            )
            val messages = prepared.result.request.messages
            assertTrue(messages.all { it.images.isEmpty() })
            assertTrue(messages.any { it.content.contains("[Image 1: A blue square is visible.]") })
        }
        assertEquals(before + 1, fixture.server.requests.size)
    }

    /** 核对最终 HTTP 请求中的角色与图片块，避免只验证数据库中有附件。 */
    private fun assertAssistantPlaceholder(payload: String) {
        val messages = JSONObject(payload).getJSONArray("messages")
        assertFalse(payload.contains("image_url"))
        assertTrue((0 until messages.length()).any { index ->
            val message = messages.getJSONObject(index)
            message.getString("role") == "assistant" && message.optString("content")
                .contains("No description available")
        })
    }

    @Test
    fun stoppingAnImageStreamClosesTheRequestAndPreservesTheUserImage() = runBlocking {
        withFixture { fixture ->
            val repository = GlobalContext.get().get<ChatRepository>()
            val id = fixture.db.getChatSessionDao().insertOrReplace(
                data = ChatSession(
                    characterId = fixture.characters.first(),
                    createTime = 1,
                    latestTime = 1,
                    lorebookEntrySet = "[]",
                    title = "Cancel image test",
                    userNote = "",
                    userName = "User",
                    userDescription = "",
                ),
            )
            AppModel.streamEnabled = true
            fixture.server.stallNext = true
            ActivityScenario.launch<ChatActivity>(
                Intent(fixture.context, ChatActivity::class.java)
                    .putExtra(ChatActivity.EXTRA_SESSION_ID, id.toString()),
            ).use { scenario ->
                lateinit var vm: ChatViewModel
                scenario.onActivity { chatActivity ->
                    vm = ViewModelProvider(chatActivity)[ChatViewModel::class.java]
                }
                withTimeout(timeMillis = 30_000) {
                    vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>().first()
                }
                vm.emit(ChatUiIntent.ImageAction(MessageImageAction.Choose(editing = false)))
                withTimeout(timeMillis = 30_000) {
                    vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                        .first { normal -> normal.imageState.draft.size == 1 && !normal.imageState.loadState.isBusy }
                }
                // 服务端保持 SSE 开启却不返回下一行，停止必须主动关闭 socket。
                vm.emit(ChatUiIntent.SendMessage)
                await { fixture.server.requests.isNotEmpty() }
                vm.emit(ChatUiIntent.StopGeneration)
                withTimeout(timeMillis = 5_000) {
                    while ((vm.uiStateFlow.value as? ChatUiState.Normal)?.conversationState?.generationState != ChatGenerationState.Idle) delay(
                        timeMillis = 50
                    )
                    while (File(fixture.context.cacheDir, "image-requests").listFiles()
                            .orEmpty()
                            .isNotEmpty()
                    ) delay(timeMillis = 50)
                }
                val messages = repository.getAllChatMessagesBySessionId(id)
                assertEquals(
                    1,
                    messages.count { message -> message.source == ChatMessage.Source.User })
                assertEquals(
                    1,
                    repository.getMessagesWithImages(messages.map { message -> message.id })
                        .sumOf { messageWithImages -> messageWithImages.images.size },
                )
            }
        }
    }

    /** 只截取本测试创建的合成对话，供布局验收。 */
    private fun screenshot(name: String) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val target = File(instrumentation.targetContext.getExternalFilesDir(null), name)
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            target.outputStream()
                .use { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output) }
            bitmap.recycle()
        }
    }
}

/** 共享本机模型、临时角色和真实页面的测试环境，各用例退出时恢复原有偏好。 */
internal object ConversationFlowFixture {
    /** 等待异步状态并保留失败阶段，避免超时只能定位到协程调度器。 */
    internal suspend fun await(
        description: String = "state update",
        condition: suspend () -> Boolean
    ) {
        try {
            withTimeout(timeMillis = 30_000) {
                while (!condition()) delay(timeMillis = 50)
            }
        } catch (error: TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $description", error)
        }
    }

    /** 测试仅创建并清理自己拥有的实体，所有偏好在 finally 中恢复。 */
    internal suspend fun withFixture(
        protocol: LLMProviderProtocol = LLMProviderProtocol.OpenAICompatible,
        contextTokens: Int = 100_000,
        block: suspend (Fixture) -> Unit,
    ) {
        val koin = GlobalContext.get()
        val db = koin.get<AppDatabase>()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val server = LocalModelServer()
        val llm = koin.get<LLMRepository>()
        val providerId = llm.saveProvider(
            provider = LLMProvider(
                name = "Image flow fixture",
                providerType = LLMProviderType.Custom,
                protocol = protocol,
                baseUrl = if (protocol == LLMProviderProtocol.GeminiInteractions) "http://127.0.0.1:${server.port}/gateway/v1" else "http://127.0.0.1:${server.port}",
                model = "fixture",
                contextTokens = contextTokens,
                maxTokens = minOf(DEFAULT_LLM_MAX_TOKENS, contextTokens / 4),
            ),
        )
        val characters = mutableListOf<Long>()
        val image = File(context.cacheDir, "image-flow-fixture.png")
        val fixture = Fixture(
            context = context,
            db = db,
            characters = characters,
            server = server,
            image = image,
            regex = koin.get(),
        )
        // 经由真实 Choose → Activity 回调登记选择归属，仅替换外部系统选择器的结果。
        val pickerIntent =
            ActivityResultContracts.PickMultipleVisualMedia(maxItems = 4).createIntent(
                context = context,
                input = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        val pickerMonitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != pickerIntent.action) return null
                return Instrumentation.ActivityResult(
                    Activity.RESULT_OK,
                    Intent().setData(Uri.fromFile(image))
                )
            }
        }
        instrumentation.addMonitor(pickerMonitor)
        val oldCaptionEnabled = AppModel.imageCaptionEnabled
        val oldVisionProvider = AppModel.imageCaptionLLMProvider
        AppModel.imageCaptionEnabled = false
        val old = listOf(
            AppModel.currentLLMProvider,
            AppModel.summaryLLMProvider,
            AppModel.streamEnabled,
            AppModel.autoSummaryEnabled,
            AppModel.maxPromptHistoryMessages,
            AppModel.imageSendSettings,
        )
        val previousSummaryByContext = AppModel.summaryByContextEnabled
        val previousSummaryContextPercent = AppModel.summaryTriggerContextPercent
        val previousSummaryMode = AppModel.summaryMode
        val previousSummaryResponseTokens = AppModel.summaryResponseTokens
        val previousSummaryMaxMessages = AppModel.summaryMaxMessagesPerRequest
        try {
            // 准备隔离的角色、模型和图片，不依赖设备上现有的测试资料。
            repeat(times = 2) { index ->
                val id = db.getCharacterDao().insertOrReplace(
                    data = Character(
                        name = "Fixture $index",
                        avatar = "",
                        characterTags = "[]",
                        description = "Fixture $index character description",
                        personality = "",
                        scenario = "",
                        firstMessages = "",
                        examplesOfDialogue = "",
                        postHistoryInstructions = "",
                    ),
                )
                characters += id
                db.getCharacterLLMProviderAssociationDao().insertOrReplace(
                    data = CharacterLLMProviderAssociation(
                        characterId = id,
                        llmProviderId = providerId,
                    ),
                )
            }
            Bitmap.createBitmap(256, 128, Bitmap.Config.ARGB_8888).also { bitmap ->
                bitmap.eraseColor(Color.BLUE)
                image.outputStream()
                    .use { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output) }
                bitmap.recycle()
            }
            AppModel.currentLLMProvider = providerId
            AppModel.summaryLLMProvider = providerId
            AppModel.streamEnabled = false
            AppModel.autoSummaryEnabled = false
            // 默认使用可容纳于测试模型窗口的 Raw 摘要，个别用例可覆盖这些配置。
            AppModel.summaryByContextEnabled = false
            AppModel.summaryMode = SummaryMode.Raw.persistedValue
            AppModel.summaryMaxMessagesPerRequest = 0
            AppModel.summaryResponseTokens = minOf(1_000, contextTokens / 4)
            AppModel.maxPromptHistoryMessages = 100
            AppModel.imageSendSettings = ImageSendSettings().encode()
            block(fixture)
        } finally {
            AppModel.imageCaptionEnabled = oldCaptionEnabled
            AppModel.imageCaptionLLMProvider = oldVisionProvider
            instrumentation.removeMonitor(pickerMonitor)
            AppModel.currentLLMProvider = old[0] as Long
            AppModel.summaryLLMProvider = old[1] as Long
            AppModel.streamEnabled = old[2] as Boolean
            AppModel.autoSummaryEnabled = old[3] as Boolean
            AppModel.maxPromptHistoryMessages = old[4] as Int
            AppModel.imageSendSettings = old[5] as String
            AppModel.summaryByContextEnabled = previousSummaryByContext
            AppModel.summaryTriggerContextPercent = previousSummaryContextPercent
            AppModel.summaryMode = previousSummaryMode
            AppModel.summaryResponseTokens = previousSummaryResponseTokens
            AppModel.summaryMaxMessagesPerRequest = previousSummaryMaxMessages
            koin.get<AgentDataLifecycle>()
                .deleteCharacters(characters.toList(), chatsConfirmed = true)
            // 普通正则组独立于角色存在，只清理本次测试创建的组。
            if (fixture.createdGroups.isNotEmpty()) {
                fixture.regex.catalog().filter { it.id in fixture.createdGroups }
                    .forEach { fixture.regex.delete(it) }
            }
            llm.deleteProvider(providerId)
            image.delete()
            server.close()
        }
    }

    internal data class Fixture(
        val context: Context, val db: AppDatabase,
        val characters: List<Long>, val server: LocalModelServer, val image: File,
        val regex: RegexScriptRepository,
    ) {
        val createdGroups = mutableListOf<Long>()
    }

    /** 只监听设备回环地址，返回固定文本并记录合成测试请求。 */
    internal class LocalModelServer : AutoCloseable {
        private val mSocket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = mSocket.localPort
        val requests = CopyOnWriteArrayList<String>()

        @Volatile
        var failNext = false

        @Volatile
        var failAtRequest = -1

        @Volatile
        var truncateAtRequest = -1

        @Volatile
        var filterResponsesAtRequest = -1

        @Volatile
        var chatCompletionResponse: String? = null

        val responseAtRequest = ConcurrentHashMap<Int, String>()
        var answerChatCompletion: ((JSONObject) -> String)? = null

        @Volatile
        var stallAfterDelta: String? = null

        @Volatile
        var stallNext = false

        @Volatile
        var stallAtRequest = -1
        private val mWorker = thread(isDaemon = true, name = "image-model-fixture") {
            while (!mSocket.isClosed) {
                try {
                    mSocket.accept().use { client ->
                        val input = DataInputStream(client.getInputStream())
                        val route = input.readLine()
                        var length = 0
                        while (true) {
                            val line = ByteArrayOutputStream()
                            while (true) {
                                val byte = input.read()
                                if (byte < 0 || byte == 10) break
                                line.write(byte)
                            }
                            val header = line.toString("UTF-8").trim()
                            if (header.isEmpty()) break
                            if (header.startsWith(
                                    prefix = "Content-Length:",
                                    ignoreCase = true
                                )
                            ) length = header
                                .substringAfter(':')
                                .trim()
                                .toInt()
                        }
                        val body = ByteArray(length)
                        input.readFully(body)
                        requests += body.toString(Charsets.UTF_8)
                        val delta = stallAfterDelta
                        if (stallNext || requests.size == stallAtRequest || delta != null) {
                            stallAfterDelta = null
                            stallNext = false
                            client.getOutputStream().apply {
                                write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                                if (delta != null) {
                                    val event =
                                        """{"choices":[{"delta":{"content":${JSONObject.quote(delta)}}}]}"""
                                    write("data: $event\n\n".toByteArray())
                                }
                                flush()
                            }
                            client.soTimeout = 10_000
                            input.read()
                            return@use
                        }
                        val failure =
                            failNext.also { failNext = false } || requests.size == failAtRequest
                        val finishReason =
                            if (requests.size == truncateAtRequest) "length" else "stop"
                        val response =
                            if (failure) """{"error":{"message":"fixture failure"}}""" else """{"choices":[{"message":{"content":"A blue square is visible."},"finish_reason":"$finishReason"}]}"""
                        // 按真实协议端点返回对应格式，走错端点时解码会失败。
                        val interactions = route == "POST /gateway/v1/interactions HTTP/1.1"
                        val streaming =
                            interactions && JSONObject(body.toString(Charsets.UTF_8)).getBoolean("stream")
                        val responseBody = when {
                            failure -> response
                            interactions -> interactionsReply(streaming)
                            route == "POST /responses HTTP/1.1" ->
                                responsesReply(filtered = requests.size == filterResponsesAtRequest)

                            else -> answerChatCompletion?.invoke(JSONObject(requests.last()))
                                ?: responseAtRequest[requests.size] ?: chatCompletionResponse
                                ?: response
                        }
                        val bytes = responseBody.toByteArray()
                        val mimeType =
                            if (streaming && !failure) "text/event-stream" else "application/json"
                        client.getOutputStream().apply {
                            val status = if (failure) "503 Service Unavailable" else "200 OK"
                            write("HTTP/1.1 $status\r\nContent-Type: $mimeType\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                            write(bytes)
                            flush()
                        }
                    }
                } catch (_: IOException) {
                    if (mSocket.isClosed) break
                }
            }
        }

        /**
         * 构造非空的模型输出，覆盖内容部分返回时的终态检查。
         * @param filtered 是否返回内容过滤终态。
         * @return Responses 协议的 JSON 响应正文。
         */
        private fun responsesReply(filtered: Boolean): String {
            val status = if (filtered) "incomplete" else "completed"
            val details =
                if (filtered) ""","incomplete_details":{"reason":"content_filter"}""" else ""
            val text = if (filtered) "Partial filtered summary." else "Normal fixture reply."
            return """
                {
                    "id":"resp_fixture",
                    "status":"$status"$details,
                    "output":[{"type":"message","role":"assistant","content":[{"type":"output_text","text":"$text"}]}]
                }
            """.trimIndent()
        }

        /** 相同的合成回复经原生 JSON 和有终态的 SSE 两条链路交付。 */
        private fun interactionsReply(stream: Boolean): String {
            val text = """{"type":"text","text":"A blue square is visible."}"""
            if (!stream) return """{"status":"completed","steps":[{"type":"model_output","content":[$text]}]}"""
            return listOf(
                """{"event_type":"step.start","index":0,"step":{"type":"model_output"}}""",
                """{"event_type":"step.delta","index":0,"delta":$text}""",
                """{"event_type":"step.stop","index":0}""",
                """{"event_type":"interaction.completed","interaction":{"status":"completed"}}""",
            ).joinToString(separator = "\n\n", postfix = "\n\n") { "data: $it" }
        }

        /** 释放回环端口，并等待工作线程结束。 */
        override fun close() {
            mSocket.close()
            mWorker.join(1000)
        }
    }
}
