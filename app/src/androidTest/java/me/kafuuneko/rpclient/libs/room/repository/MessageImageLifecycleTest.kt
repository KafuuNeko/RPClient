package me.kafuuneko.rpclient.libs.room.repository

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.chat.ChatArchiveCodec
import me.kafuuneko.rpclient.libs.chat.ChatArchiveImageStore
import me.kafuuneko.rpclient.libs.chat.ChatArchiveRepository
import me.kafuuneko.rpclient.libs.media.MessageImageRuntime
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.deleteTestPersona
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageKey
import me.kafuuneko.rpclient.libs.room.model.MessageType
import me.kafuuneko.rpclient.libs.room.model.PreparedFile
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 使用独立私有目录和真实 Room 验证跨存储提交，避免测试修改应用已有原图。 */
@RunWith(AndroidJUnit4::class)
class MessageImageLifecycleTest {
    private lateinit var database: AppDatabase
    private lateinit var files: FileRepository
    private lateinit var images: MessageImageRepository
    private lateinit var chat: ChatRepository
    private lateinit var group: GroupChatRepository
    private lateinit var characters: CharacterRepository
    private lateinit var directory: File
    private lateinit var context: Context
    private var characterId = 0L
    private var sessionId = 0L
    private var groupId = 0L

    @Before
        /** 创建隔离的数据库、目录和最小消息父记录。 */
    fun setUp() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        directory = File(base.cacheDir, "image-lifecycle-${UUID.randomUUID()}").apply { mkdirs() }
        context = object : ContextWrapper(base) {
            override fun getDir(name: String, mode: Int): File =
                File(directory, name).apply { mkdirs() }
        }
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).withTestPersonas()
            .build()
        files = FileRepository(context, database)
        images = MessageImageRepository(database, files)
        chat = ChatRepository(
            mAppDatabase = database,
            mMemory = MemoryRepository(database),
            mPersonas = UserPersonaRepository(database, files), mGson = Gson(), mImages = images,
            mScenes = SceneStateRepository(
                database,
                AgentRunRepository(database, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        group = GroupChatRepository(
            mAppDatabase = database,
            mMemory = MemoryRepository(database),
            mPersonas = UserPersonaRepository(database, files), mGson = Gson(), mImages = images,
            mScenes = SceneStateRepository(
                database,
                AgentRunRepository(database, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        characters = CharacterRepository(
            mAppDatabase = database,
            mMemory = MemoryRepository(database),
            mGson = Gson(),
            mRegexCodec = RegexScriptCodec(Gson()),
            mImages = images,
        )
        // 独立创建单聊与群聊，测试两套自增 ID 空间的附件隔离。
        characterId = characters.saveCharacter(
            character = Character(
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
        sessionId = database.getChatSessionDao().insertOrReplace(
            data = ChatSession(
                characterId = characterId,
                createTime = 1,
                latestTime = 1,
                lorebookEntrySet = "[]",
                title = "test",
                userNote = "",
                userName = "user",
                userDescription = "",
            ),
        )
        groupId = database.getGroupChatSessionDao().insertOrReplace(
            data = GroupChatSession(
                title = "test",
                createTime = 1,
                latestTime = 1,
                userName = "user",
                userDescription = "",
            ),
        )
    }

    @After
        /** 关闭数据库并释放本测试独占目录。 */
    fun tearDown() {
        database.close()
        directory.deleteRecursively()
    }

    /** 验证切换、删除默认项和删除最后一项时，三类会话及文件引用的实际结果。 */
    @Test
    fun deletingPersonasPreservesChatNamesAndReplacesTheLastPersona() = runBlocking {
        val personas = UserPersonaRepository(database, files)
        val first = personas.active().id
        personas.rename(first, "Alice")
        personas.describe(first, "First")
        val second = personas.create("Bea")
        personas.describe(second, "Second")
        val avatar = files.saveFile("avatar".toByteArray(), "image/png")
        personas.setAvatar(second, avatar)

        // 从真实仓库创建会话，开场白中的姓名和会话发言者一致。
        val otherCharacter = characters.saveCharacter(
            requireNotNull(characters.getCharacterById(characterId)).copy(
                id = 0L,
                name = "Other"
            )
        )
        val single = chat.createSessionWithFirstMessage(
            characterId = characterId,
            title = "Chat",
            userNote = "",
            lorebookEntryIds = emptyList(),
            firstMessageContent = "Hello Alice",
            userPersonaId = first,
        )
        val multi = group.createSession(
            title = "Group",
            characterIds = listOf(characterId, otherCharacter),
            activationStrategy = GroupChatSession.ActivationStrategy.Manual,
            allowSelfResponses = false,
            userPersonaId = -1L,
        )
        val stories = StoryRepository(database)
        val storyId = stories.createStoryWithConfiguration(
            "Story",
            emptyList(),
            emptyList(),
            userPersonaId = second
        )
        val story = requireNotNull(stories.getStory(storyId))
        assertEquals("Alice", chat.getSessionById(single)?.userName)
        assertEquals("Bea", group.getSessionById(multi)?.userName)
        group.createMessage(multi, GroupChatMessage.Source.User, "Hello", null, "Bea")

        // 绑定另一个人设仅改变继承的描述；删除后原名称、显式描述和消息仍在。
        chat.selectPersona(single, second)
        val switched = requireNotNull(chat.getSessionById(single))
        assertNull(switched.userDescription)
        assertEquals("Alice", personas.resolve(switched).name)
        assertEquals("Second", personas.resolve(switched).description)
        group.updateSession(
            requireNotNull(group.getSessionById(multi)).copy(
                userPersonaId = second,
                userName = null,
                userDescription = "Custom"
            )
        )
        assertTrue(personas.deleteTestPersona(second))
        assertNull(files.getFileEntity(avatar))
        assertEquals(first, personas.active().id)
        val detached = requireNotNull(chat.getSessionById(single))
        assertEquals(-1L, detached.userPersonaId)
        assertEquals("Alice", detached.userName)
        assertEquals("First", personas.resolve(detached).description)
        val groupData = requireNotNull(group.getGroupChatData(multi))
        assertEquals(-1L, groupData.session.userPersonaId)
        assertEquals("Bea", groupData.persona.name)
        assertEquals("Custom", groupData.persona.description)
        assertEquals("Bea", groupData.messages.single().speakerNameSnapshot)
        assertEquals(
            story.copy(userPersonaId = -1L, revision = story.revision + 1),
            stories.getStory(storyId)
        )

        // 删除最后一项得到新的真实身份，已解绑的会话跟随它，且历史发言名保持不变。
        assertTrue(personas.deleteTestPersona(first))
        val replacement = personas.active()
        assertNotEquals(first, replacement.id)
        assertEquals("You", replacement.name)
        assertEquals("", replacement.description)
        assertNull(replacement.avatarFileUuid)
        assertEquals(listOf(replacement.id), personas.selection().options.map { it.id })
        assertEquals("Alice", personas.resolve(detached).name)
        assertEquals("", personas.resolve(detached).description)
        assertFalse(personas.deleteTestPersona(first))
        assertEquals(replacement, personas.active())
    }

    /** 同图由角色和人设分别保存时，各 UUID 的释放只影响自己的索引。 */
    @Test
    fun personaAvatarChangesPreserveIndependentOwnersOfSameImage() = runBlocking {
        val personas = UserPersonaRepository(database, files)
        val first = personas.active().id
        val second = personas.create("Mira")
        val bytes = "shared avatar".toByteArray()
        val characterAvatar = files.saveFile(bytes, "image/png")
        val firstAvatar = files.saveFile(bytes, "image/png")
        val secondAvatar = files.saveFile(bytes, "image/png")
        val hash = requireNotNull(files.getFileEntity(characterAvatar)).hash
        assertEquals(3, setOf(characterAvatar, firstAvatar, secondAvatar).size)
        assertEquals(hash, files.getFileEntity(firstAvatar)?.hash)
        assertEquals(hash, files.getFileEntity(secondAvatar)?.hash)

        // 各入口持有自己的 UUID，内容相同的三个索引指向同一物理文件。
        val character = requireNotNull(characters.getCharacterById(characterId))
        characters.saveCharacter(character.copy(avatar = characterAvatar))
        personas.setAvatar(first, firstAvatar)
        personas.setAvatar(second, secondAvatar)
        assertEquals(3, database.getFileDao().countByHash(hash))

        // 替换、清空第一个人设头像后，角色和第二个人设继续持有原图。
        val replacement = files.saveFile("replacement avatar".toByteArray(), "image/png")
        personas.setAvatar(first, replacement)
        assertEquals(replacement, personas.get(first).avatarFileUuid)
        assertNull(files.getFileEntity(firstAvatar))
        assertEquals(2, database.getFileDao().countByHash(hash))
        personas.setAvatar(first, null)
        assertNull(personas.get(first).avatarFileUuid)
        assertNull(files.getFile(replacement))
        assertNotNull(files.getFile(characterAvatar))

        // 删除角色先释放其 UUID；最后清空第二个人设才回收原图。
        characters.deleteCharactersWithSessions(
            listOf(characterId),
            chatsConfirmed = true,
            lorebookId = null
        )
        assertNull(files.getFileEntity(characterAvatar))
        assertEquals(1, database.getFileDao().countByHash(hash))
        files.withFileLease(secondAvatar) { file ->
            assertEquals("shared avatar", file.readText())
        }
        personas.setAvatar(second, null)
        assertNull(files.getFileEntity(secondAvatar))
        assertEquals(0, database.getFileDao().countByHash(hash))
        assertFalse(File(directory, "repository/$hash").exists())
    }

    /** 准备的是不解码的原始字节；实际图片格式检查属于 MEDIA 阶段。 */
    private suspend fun prepared(bytes: String = "same original"): PreparedFile =
        files.prepareStream("draft", ByteArrayInputStream(bytes.toByteArray()), "image/png")

    /** 抛错路径必须真实拒绝操作，不能只验证 DAO 调用次数。 */
    private suspend fun rejected(block: suspend () -> Unit) {
        val failure = runCatching { block() }.exceptionOrNull()
        assertNotNull("Expected operation to fail", failure)
    }

    /** 附件检测必须区分群聊同 ID 消息，并反映移除后的实际关联。 */
    @Test
    fun archiveImageDetectionUsesStoredTypeAndCurrentAttachments() = runBlocking {
        val archive = ChatArchiveRepository(
            mPersonas = UserPersonaRepository(database, files),
            mContext = context,
            mAppDatabase = database,
            mCodec = ChatArchiveCodec(Gson()),
            mFiles = files,
            mImages = MessageImageRuntime(context, files),
            mImageStore = ChatArchiveImageStore(context),
        )
        assertFalse(archive.hasImages(sessionId))
        val single = chat.createUserMessageWithImages(sessionId, "text", emptyList())
        val groupImage = group.createUserMessageWithImages(
            sessionId = groupId,
            content = "",
            images = listOf(MessageImageInput.Prepared(prepared())),
            speakerNameSnapshot = "user",
        )
        // 两套消息自增 ID 重叠时，单聊导出不能匹配群聊附件。
        assertEquals(single.key.messageId, groupImage.key.messageId)
        assertFalse(archive.hasImages(sessionId))
        chat.editMessageWithImages(
            sessionId = sessionId,
            messageId = single.key.messageId,
            content = "",
            images = listOf(MessageImageInput.Prepared(prepared())),
        )
        assertTrue(archive.hasImages(sessionId))
        assertFalse(archive.hasImages(Long.MAX_VALUE))
        // 编辑移除最后一张图片后，导出恢复纯文字行为。
        chat.editMessageWithImages(sessionId, single.key.messageId, "text again", emptyList())
        assertFalse(archive.hasImages(sessionId))
    }

    /** 自动摘要覆盖图文提问、手动摘要又覆盖旧回复后，单聊重生成仍能取回同一份原始输入。 */
    @Test
    fun singleRegenerationRestoresSummarizedInputAndImages() = runBlocking {
        val image = prepared()
        val user = chat.createUserMessageWithImages(
            sessionId = sessionId,
            content = "What is in this image?",
            images = listOf(MessageImageInput.Prepared(image)),
        )
        val replyId = chat.createMessage(sessionId, ChatMessage.Source.Char, "Old reply")
        chat.saveSummary(sessionId, "Question memory", user.key.messageId)

        // 两种摘要边界分别覆盖普通读取与 loadRegenerationPromptHistory 提前返回路径。
        for (boundary in listOf(user.key.messageId, replyId)) {
            if (boundary == replyId) chat.saveSummary(sessionId, "Reply memory", replyId)
            for (window in listOf(0, 1)) {
                val history = chat.getPromptHistoryContext(
                    sessionId = sessionId, excludedMessageId = replyId, maxHistoryMessages = window,
                )
                assertEquals("Question memory", history.summary)
                assertEquals(1, history.totalMessageCount)
                val restored = history.messages.single()
                assertEquals(user.key, restored.key)
                assertEquals(user.content, restored.content)
                assertEquals(image.file.uuid, restored.images.single().image.imageUuid)
            }
        }
        assertEquals("Old reply", chat.getMessageById(replyId)?.content)
    }

    /** 群聊重生成和原位重试不依赖调用方额外传参，也能保留已被摘要覆盖的图文提问。 */
    @Test
    fun groupRegenerationRestoresSummarizedInputAndImages() = runBlocking {
        val image = prepared()
        val user = group.createUserMessageWithImages(
            sessionId = groupId, content = "What is in this image?",
            images = listOf(MessageImageInput.Prepared(image)), speakerNameSnapshot = "User",
        )
        val replyId = group.createMessage(
            sessionId = groupId, source = GroupChatMessage.Source.Character, content = "Old reply",
            speakerCharacterId = characterId, speakerNameSnapshot = "Character",
        )
        val reply = requireNotNull(group.getMessageById(replyId))
        group.saveSummary(groupId, "Question memory", user.key.messageId)

        // 摘要覆盖回复后也只能使用较早记忆，并恢复提问的正文和附件。
        for (boundary in listOf(user.key.messageId, replyId)) {
            if (boundary == replyId) group.saveSummary(groupId, "Reply memory", replyId)
            for (window in listOf(0, 1)) {
                val history = requireNotNull(
                    group.getGroupChatPromptData(
                        sessionId = groupId, maxHistoryMessages = window, replacingReply = reply,
                    )
                )
                assertEquals("Question memory", history.data.summary?.content)
                assertEquals(1, history.totalMessageCount)
                assertEquals(user.key.messageId, history.data.messages.single().id)
                val restored = history.messageImages.single()
                assertEquals(user.key, restored.key)
                assertEquals(user.content, restored.content)
                assertEquals(image.file.uuid, restored.images.single().image.imageUuid)
            }
        }
        assertEquals("Old reply", group.getMessageById(replyId)?.content)
    }

    /** 单聊概览只描述最新普通消息的附件，忽略摘要与同 ID 的群聊图片。 */
    @Test
    fun singleOverviewTracksImagesOfLatestOrdinaryMessage() = runBlocking {
        assertFalse(chat.getSessionOverviews().single().latestMessageHasImages)
        group.createUserMessageWithImages(
            groupId,
            "",
            listOf(MessageImageInput.Prepared(prepared())),
            "user"
        )
        chat.createUserMessageWithImages(sessionId, "text", emptyList())
        assertFalse(chat.getSessionOverviews().single().latestMessageHasImages)
        // 纯图正文保持原值，由展示层根据结构化标记生成本地化文案。
        val image = chat.createUserMessageWithImages(
            sessionId,
            "",
            listOf(MessageImageInput.Prepared(prepared()))
        )
        chat.saveSummary(sessionId, "summary", image.key.messageId)
        val overview = chat.getSessionOverviews().single()
        assertEquals("", overview.latestMessageContent)
        assertTrue(overview.latestMessageHasImages)
        assertEquals(2, overview.messageCount)
        // 较旧附件仍存在时，新文字回复必须使用自己的正文和图片标记。
        chat.createMessage(sessionId, ChatMessage.Source.Char, "reply")
        val latest = chat.getSessionOverviews().single()
        assertEquals("reply", latest.latestMessageContent)
        assertFalse(latest.latestMessageHasImages)
    }

    /** 群聊概览保持类型隔离，并在图片之后出现新文字消息时更新预览标记。 */
    @Test
    fun groupOverviewTracksImagesOfLatestMessage() = runBlocking {
        assertFalse(group.getSessionOverviews().single().latestMessageHasImages)
        chat.createUserMessageWithImages(
            sessionId,
            "",
            listOf(MessageImageInput.Prepared(prepared()))
        )
        group.createUserMessageWithImages(groupId, "text", emptyList(), "user")
        assertFalse(group.getSessionOverviews().single().latestMessageHasImages)
        // 单聊同 ID 图片不影响群聊；本群聊新增纯图消息后才返回含图标记。
        group.createUserMessageWithImages(
            groupId,
            "",
            listOf(MessageImageInput.Prepared(prepared())),
            "user"
        )
        val overview = group.getSessionOverviews().single()
        assertEquals("", overview.latestMessageContent)
        assertTrue(overview.latestMessageHasImages)
        assertEquals(2, overview.messageCount)
        group.createUserMessageWithImages(groupId, "next text", emptyList(), "user")
        val latest = group.getSessionOverviews().single()
        assertEquals("next text", latest.latestMessageContent)
        assertFalse(latest.latestMessageHasImages)
    }

    @Test
    fun cancellingBlockedInputClosesStreamAndRemovesStaging() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val closed = CountDownLatch(1)
        val input = object : InputStream() {
            override fun read(): Int {
                entered.complete(Unit)
                check(closed.await(5, TimeUnit.SECONDS))
                return -1
            }

            override fun close() {
                closed.countDown()
            }
        }
        // read 只有收到 close 才返回，验证取消不依赖下一次 ensureActive。
        val worker = launch(Dispatchers.IO) {
            files.prepareStream("blocked", input, "image/png")
        }
        try {
            withTimeout(timeMillis = 2_000) {
                entered.await()
                worker.cancelAndJoin()
            }
            assertEquals(0L, closed.count)
            assertTrue(
                File(directory, "repository/staging").listFiles()
                    .orEmpty()
                    .isEmpty(),
            )
        } finally {
            input.close()
            worker.cancelAndJoin()
        }
    }

    /** 分支创建后同一毫秒发送的消息也必须进入最近历史。 */
    @Test
    fun immediateInputStaysAtEndOfBranchedHistory() = runBlocking {
        val dao = database.getChatMessageDao()
        val old = ChatMessage(
            sessionId = sessionId,
            createTime = 1L,
            source = ChatMessage.Source.User,
            content = "old"
        )
        val ids = dao.insertOrReplaceAll(List(12) { old.copy(createTime = it.toLong()) })
        val branch = chat.createBranchSession(sessionId, ids.last(), "branch", createTime = 1000L)
        val latest =
            dao.insertOrReplace(old.copy(sessionId = branch, createTime = 1000L, content = "new"))
        val window =
            dao.getLatestMessagesAfterId(sessionId = branch, coveredMessageId = 0L, limit = 1)
        assertEquals(latest, window.single().id)
    }

    @Test
        /** 验证分支拥有独立引用，删除源会话后仍可读取原图。 */
    fun branchOwnsIndependentReferencesAndSurvivesSourceDeletion() = runBlocking {
        val first = prepared()
        val second = prepared()
        val message = chat.createUserMessageWithImages(
            sessionId = sessionId,
            content = "",
            images = listOf(
                MessageImageInput.Prepared(first),
                MessageImageInput.Prepared(second),
            ),
        )
        assertEquals(2, database.getFileDao().countByHash(first.file.hash))
        // 复制后再删除源会话，读取结果证明文件所有权已经独立。
        val branch = chat.createBranchSession(sessionId, message.key.messageId, "branch")
        val copied =
            chat.getChatPageData(sessionId = branch, pageSize = 10).page.messageImages.single()
        assertEquals(
            listOf(0, 1),
            copied.images.map { messageImageWithFile -> messageImageWithFile.image.position })
        assertNotEquals(
            message.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
            copied.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
        )
        chat.deleteSession(sessionId)
        copied.images.forEach { image ->
            files.withFileLease(image.image.imageUuid) { file ->
                assertEquals(
                    "same original",
                    file.readText()
                )
            }
        }
        assertEquals(2, database.getFileDao().countByHash(first.file.hash))
        chat.deleteSession(branch)
        assertFalse(File(directory, "repository/${first.file.hash}").exists())
    }

    @Test
        /** 验证图文编辑的排序、替换、移除与摘要失效。 */
    fun editReordersReplacesAndInvalidatesCoveredSummary() = runBlocking {
        val a = prepared("a")
        val b = prepared("b")
        val message = chat.createUserMessageWithImages(
            sessionId = sessionId,
            content = "before",
            images = listOf(
                MessageImageInput.Prepared(a),
                MessageImageInput.Prepared(b),
            ),
        )
        // 原样保存保留摘要，单独调换附件顺序才撤销其覆盖。
        chat.saveSummary(sessionId, "summary", message.key.messageId)
        chat.editMessageWithImages(
            sessionId, message.key.messageId, "before",
            listOf(MessageImageInput.Existing(a.file.uuid), MessageImageInput.Existing(b.file.uuid))
        )
        assertNotNull(chat.getLatestSummary(sessionId))
        val edited = chat.editMessageWithImages(
            sessionId = sessionId,
            messageId = message.key.messageId,
            content = "before",
            images = listOf(
                MessageImageInput.Existing(b.file.uuid),
                MessageImageInput.Existing(a.file.uuid),
            ),
        )
        assertEquals(
            listOf(b.file.uuid, a.file.uuid),
            edited.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
        )
        assertNull(database.getChatMessageDao().getLatestSummaryBySessionId(sessionId))
        chat.saveSummary(sessionId, "replacement summary", message.key.messageId)
        val replacement = prepared("replacement")
        chat.editMessageWithImages(
            sessionId = sessionId,
            messageId = message.key.messageId,
            content = "before",
            images = listOf(MessageImageInput.Prepared(replacement)),
        )
        assertNull(chat.getLatestSummary(sessionId))
        assertNull(files.getFileEntity(a.file.uuid))
        rejected { chat.editMessageWithImages(sessionId, message.key.messageId, "", emptyList()) }
        assertEquals("before", chat.getMessageById(message.key.messageId)?.content)
        chat.editMessageWithImages(sessionId, message.key.messageId, "text", emptyList())
        assertNull(files.getFileEntity(replacement.file.uuid))
    }

    @Test
        /** 验证关系写入失败后整体回滚并能使用同一草稿重试。 */
    fun failedRelationInsertRollsBackMessageAndFilesAndKeepsDraft() = runBlocking {
        val original = prepared()
        val survivor = chat.createUserMessageWithImages(
            sessionId,
            "kept",
            listOf(MessageImageInput.Prepared(original))
        )
        val retry = prepared()
        // 人为模拟关系提交失败；原图已经发布但数据库必须整体回滚。
        database.openHelper.writableDatabase.execSQL(
            sql = "CREATE TRIGGER fail_images BEFORE INSERT ON message_images BEGIN SELECT RAISE(ABORT, 'test'); END",
        )
        rejected {
            chat.createUserMessageWithImages(
                sessionId,
                "failed",
                listOf(MessageImageInput.Prepared(retry))
            )
        }
        assertEquals(1, chat.getMessageCountBySessionId(sessionId))
        assertNull(files.getFileEntity(retry.file.uuid))
        assertNotNull(files.restorePrepared("draft", retry.handle))
        files.withFileLease(original.file.uuid) { file ->
            assertEquals(
                "same original",
                file.readText()
            )
        }
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_images")
        chat.createUserMessageWithImages(
            sessionId,
            "retry",
            listOf(MessageImageInput.Prepared(retry))
        )
        rejected {
            chat.createUserMessageWithImages(
                sessionId,
                "duplicate",
                listOf(MessageImageInput.Prepared(retry))
            )
        }
        assertEquals(2, chat.getMessageCountBySessionId(sessionId))
        chat.deleteMessage(survivor.key.messageId)
        assertNotNull(files.getFile(retry.file.uuid))
    }

    @Test
        /** 验证父消息、摘要边界、会话及既有图片所有权检查。 */
    fun invalidParentAndForeignAttachmentCannotCommit() = runBlocking {
        val a = prepared()
        val message =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(a)))
        val foreign = group.createUserMessageWithImages(groupId, "group", emptyList(), "user")
        rejected {
            group.editMessageWithImages(
                sessionId = groupId,
                messageId = foreign.key.messageId,
                content = "",
                images = listOf(MessageImageInput.Existing(a.file.uuid)),
            )
        }
        // 提交失败不得提前持久化新草稿的文件索引。
        val b = prepared("b")
        rejected {
            chat.editMessageWithImages(
                sessionId,
                Long.MAX_VALUE,
                "",
                listOf(MessageImageInput.Prepared(b))
            )
        }
        rejected {
            chat.editMessageWithImages(
                sessionId = Long.MAX_VALUE,
                messageId = message.key.messageId,
                content = "",
                images = listOf(MessageImageInput.Existing(a.file.uuid)),
            )
        }
        val summaryMessage = chat.createMessage(
            sessionId = sessionId,
            source = ChatMessage.Source.Summary,
            content = "summary",
            coveredMessageId = message.key.messageId,
        )
        rejected {
            chat.editMessageWithImages(
                sessionId,
                summaryMessage,
                "",
                listOf(MessageImageInput.Prepared(b))
            )
        }
        assertNull(files.getFileEntity(b.file.uuid))
        assertNotNull(files.restorePrepared("draft", b.handle))
        assertEquals(
            1,
            chat.getMessagesWithImages(listOf(message.key.messageId)).single().images.size
        )
    }

    /** 旁白附件使用普通图文事务，编辑保留来源与引用，移除时正确回收文件。 */
    @Test
    fun narratorImagesUseSharedEditingAndCleanup() = runBlocking {
        val singleId = chat.createMessage(sessionId, ChatMessage.Source.System, "narrator")
        val groupMessageId = group.createMessage(
            sessionId = groupId,
            source = GroupChatMessage.Source.System,
            content = "narrator",
            speakerCharacterId = null,
            speakerNameSnapshot = "Narrator",
        )
        val singleFile = prepared("single narrator")
        val groupFile = prepared("group narrator")
        // 底层不按角色限制附件；单聊与群聊仍拥有各自的消息及文件引用。
        chat.editMessageWithImages(
            sessionId,
            singleId,
            "",
            listOf(MessageImageInput.Prepared(singleFile))
        )
        group.editMessageWithImages(
            groupId,
            groupMessageId,
            "",
            listOf(MessageImageInput.Prepared(groupFile))
        )
        val single = chat.editMessageWithImages(
            sessionId = sessionId,
            messageId = singleId,
            content = "edited",
            images = listOf(MessageImageInput.Existing(singleFile.file.uuid)),
        )
        val multi = group.editMessageWithImages(
            sessionId = groupId,
            messageId = groupMessageId,
            content = "edited",
            images = listOf(MessageImageInput.Existing(groupFile.file.uuid)),
        )
        assertEquals(ChatMessage.Source.System.name, single.source)
        assertEquals(GroupChatMessage.Source.System.name, multi.source)
        assertEquals(singleFile.file.uuid, single.images.single().image.imageUuid)
        assertEquals(groupFile.file.uuid, multi.images.single().image.imageUuid)
        // 普通消息移除附件时同步清理文件索引和物理文件，不留下孤立引用。
        chat.editMessageWithImages(sessionId, singleId, "text only", emptyList())
        group.editMessageWithImages(groupId, groupMessageId, "text only", emptyList())
        assertNull(files.getFileEntity(singleFile.file.uuid))
        assertNull(files.getFileEntity(groupFile.file.uuid))
        assertFalse(File(directory, "repository/${singleFile.file.hash}").exists())
        assertFalse(File(directory, "repository/${groupFile.file.hash}").exists())
    }

    /** 角色图文编辑保留来源，支持纯图、排序和删除，同时失效覆盖的旧摘要。 */
    @Test
    fun characterImageEditsPreserveRoleAndInvalidateSummary() = runBlocking {
        val id = chat.createMessage(sessionId, ChatMessage.Source.Char, "reply")
        val a = prepared("a")
        val b = prepared("b")
        chat.editMessageWithImages(
            sessionId = sessionId,
            messageId = id,
            content = "",
            images = listOf(
                MessageImageInput.Prepared(a),
                MessageImageInput.Prepared(b),
            ),
        )
        chat.saveSummary(sessionId, "stale summary", id)
        // 保留附件沿用 UUID，正文为空时仍然是角色的纯图消息。
        val edited = chat.editMessageWithImages(
            sessionId = sessionId,
            messageId = id,
            content = "",
            images = listOf(
                MessageImageInput.Existing(b.file.uuid),
                MessageImageInput.Existing(a.file.uuid),
            ),
        )
        assertEquals(ChatMessage.Source.Char.name, edited.source)
        assertEquals(
            listOf(b.file.uuid, a.file.uuid),
            edited.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
        )
        assertNull(chat.getLatestSummary(sessionId))
        rejected { chat.editMessageWithImages(sessionId, id, "", emptyList()) }
        assertEquals(edited, chat.getMessagesWithImages(listOf(id)).single())
        // 真正保存移除才释放引用；其他消息的附件仍不能挪用。
        val other = chat.createMessage(sessionId, ChatMessage.Source.Char, "other")
        rejected {
            chat.editMessageWithImages(
                sessionId,
                other,
                "",
                listOf(MessageImageInput.Existing(a.file.uuid))
            )
        }
        chat.editMessageWithImages(sessionId, id, "text only", emptyList())
        assertNull(files.getFileEntity(a.file.uuid))
        assertNull(files.getFileEntity(b.file.uuid))
        assertEquals(ChatMessage.Source.Char, chat.getMessageById(id)!!.source)
    }

    @Test
        /** 验证单聊保护覆盖整个批次，确认后的级联删除仍隔离不同类型的附件。 */
    fun groupTruncationAndCharacterCascadeRespectSessionAndType() = runBlocking {
        val a = prepared()
        val single =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(a)))
        val b = prepared()
        val kept = group.createUserMessageWithImages(
            groupId,
            "",
            listOf(MessageImageInput.Prepared(b)),
            "user"
        )
        assertEquals(single.key.messageId, kept.key.messageId)
        val c = prepared("remove")
        val replyId = group.createMessage(
            sessionId = groupId,
            source = GroupChatMessage.Source.Character,
            content = "Reply to regenerate",
            speakerCharacterId = characterId,
            speakerNameSnapshot = "Character",
        )
        group.createUserMessageWithImages(
            groupId,
            "",
            listOf(MessageImageInput.Prepared(c)),
            "user"
        )
        val anotherGroup = database.getGroupChatSessionDao().insertOrReplace(
            data = GroupChatSession(
                title = "other",
                createTime = 1,
                latestTime = 1,
                userName = "u",
                userDescription = "",
            ),
        )
        val d = prepared("other session")
        group.createUserMessageWithImages(
            anotherGroup,
            "",
            listOf(MessageImageInput.Prepared(d)),
            "user"
        )
        // 按会话截断后，再走角色级联删除验证两种类型隔离。
        val reply = requireNotNull(group.getMessageById(replyId))
        val version = requireNotNull(group.regenerationVersion(reply))
        group.commitRegeneration(reply, version) { truncate -> truncate() }
        assertNull(files.getFileEntity(c.file.uuid))
        assertNotNull(files.getFileEntity(d.file.uuid))

        val unlinkedId = characters.saveCharacter(
            checkNotNull(characters.getCharacterById(characterId)).copy(id = 0L),
        )
        val selected = listOf(unlinkedId, characterId)
        // 即使先选中的是无对话角色，未确认时也必须保留整个批次及单聊附件。
        assertNull(
            characters.deleteCharactersWithSessions(
                ids = selected,
                chatsConfirmed = false,
                lorebookId = null
            )
        )
        assertNotNull(characters.getCharacterById(unlinkedId))
        assertNotNull(characters.getCharacterById(characterId))
        assertNotNull(database.getChatSessionDao().getSessionById(sessionId))
        assertNotNull(files.getFileEntity(a.file.uuid))

        assertEquals(
            listOf(sessionId),
            characters.deleteCharactersWithSessions(
                ids = selected,
                chatsConfirmed = true,
                lorebookId = null
            )
        )
        assertNull(characters.getCharacterById(unlinkedId))
        assertNull(characters.getCharacterById(characterId))
        assertNull(database.getChatSessionDao().getSessionById(sessionId))
        assertNull(files.getFileEntity(a.file.uuid))
        files.withFileLease(b.file.uuid) { file -> assertEquals("same original", file.readText()) }
        group.deleteSession(groupId)
        assertNull(files.getFileEntity(b.file.uuid))
        assertNotNull(files.getFileEntity(d.file.uuid))
    }

    @Test
        /** 仅有关联群聊的角色也需要确认，世界书随角色一起等待确认。 */
    fun groupChatConfirmationDefersCharacterAndLorebookDeletion() = runBlocking {
        val lorebookDao = database.getLorebookDao()
        val lorebookId = lorebookDao.insertOrReplace(Lorebook(name = "linked"))
        val memberId = characters.saveCharacter(
            checkNotNull(characters.getCharacterById(characterId))
                .copy(id = 0L, characterLorebookId = lorebookId),
        )
        val members = database.getGroupChatMemberDao()
        members.insertOrReplace(
            GroupChatMember(
                sessionId = groupId,
                characterId = memberId,
                sortOrder = 0
            )
        )

        // 该角色没有单聊，群聊成员关系仍应阻止未确认的删除。
        val ids = listOf(memberId)
        assertNull(
            characters.deleteCharactersWithSessions(
                ids = ids,
                chatsConfirmed = false,
                lorebookId = lorebookId
            )
        )
        assertEquals(lorebookId, characters.getCharacterById(memberId)?.characterLorebookId)
        assertNotNull(lorebookDao.getLorebookById(lorebookId))
        assertEquals(memberId, members.getMembers(groupId).single().characterId)

        // 允许删除角色和世界书后，群聊会话仍然保留。
        assertEquals(
            emptyList<Long>(),
            characters.deleteCharactersWithSessions(
                ids = ids,
                chatsConfirmed = true,
                lorebookId = lorebookId
            )
        )
        assertNull(characters.getCharacterById(memberId))
        assertNull(lorebookDao.getLorebookById(lorebookId))
        assertTrue(members.getMembers(groupId).isEmpty())
        assertNotNull(database.getGroupChatSessionDao().getSessionById(groupId))
    }

    @Test
        /** 验证读取租约保护删除中的原图及并发新引用。 */
    fun leaseProtectsBytesAcrossDeleteAndConcurrentSave() = runBlocking {
        val a = prepared()
        val message =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(a)))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reader = async(Dispatchers.IO) {
            // 不同实例也应共享目录租约；取消读者时 finally 必须释放保护。
            FileRepository(context, database).withFileLease(a.file.uuid) { file ->
                entered.complete(Unit)
                release.await()
                assertEquals("same original", file.readText())
            }
        }
        entered.await()
        chat.deleteMessage(message.key.messageId)
        assertTrue(File(directory, "repository/${a.file.hash}").exists())
        val b = prepared()
        val replacement =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(b)))
        release.complete(Unit)
        reader.await()
        assertNotNull(files.getFile(b.file.uuid))
        chat.deleteMessage(replacement.key.messageId)
        assertFalse(File(directory, "repository/${a.file.hash}").exists())
    }

    @Test
        /** 验证提交与返回之间取消仍保留已提交消息和原图。 */
    fun cancellationAfterTransactionStartsKeepsCommittedResource() = runBlocking {
        val a = prepared()
        // 在不可取消的短事务内部取消调用方，模拟提交成功但结果未返回。
        val worker = launch(Dispatchers.IO) {
            val caller = currentCoroutineContext()[Job]!!
            images.mutate(listOf(a)) {
                val id = chat.createMessage(sessionId, ChatMessage.Source.User, "committed")
                images.replaceInTransaction(
                    mutation = this,
                    key = MessageKey(MessageType.Single, id),
                    sessionId = sessionId,
                    inputs = listOf(MessageImageInput.Prepared(a)),
                )
                caller.cancel()
            }
        }
        worker.join()
        assertTrue(worker.isCancelled)
        assertEquals(1, chat.getMessageCountBySessionId(sessionId))
        files.releasePrepared(a)
        assertNull(files.restorePrepared("draft", a.handle))
        files.withFileLease(a.file.uuid) { file -> assertEquals("same original", file.readText()) }
    }

    @Test
        /** 验证流式上限、准备失败、恢复清理与头像索引保护。 */
    fun preparationLimitFailureCleanupAndRecoveryKeepAvatarIndex() = runBlocking {
        rejected {
            files.prepareStream(
                ownerId = "draft",
                input = ByteArrayInputStream(ByteArray(20)),
                mimeType = "image/png",
                maxBytes = 10,
            )
        }
        rejected {
            files.prepareStream(
                ownerId = "draft",
                input = object : InputStream() {
                    override fun read(): Int = throw java.io.IOException("test")
                },
                mimeType = "image/png",
            )
        }
        assertTrue(
            File(directory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
        val avatar = files.saveFile(File(directory, "avatar").apply { writeText("avatar") })
        val draft = prepared("recover")
        assertNull(files.restorePrepared("wrong owner", draft.handle))
        val recovered = FileRepository(context, database).restorePrepared("draft", draft.handle)
        assertEquals(draft, recovered)
        // 模拟崩溃留下的无索引 hash 和不完整旧草稿。
        val orphan = File(directory, "repository/${"a".repeat(64)}").apply { writeText("orphan") }
        val abandoned = File(directory, "repository/staging/abandoned").apply {
            writeText("partial")
            setLastModified(1)
        }
        files.cleanupAbandonedFiles()
        assertFalse(orphan.exists())
        assertFalse(abandoned.exists())
        assertNotNull(files.getFile(avatar))
        assertNotNull(files.restorePrepared("draft", draft.handle))
        files.releasePrepared(draft)
        assertNull(files.restorePrepared("draft", draft.handle))
    }

    @Test
        /** 验证跨查询参数上限的批量读取及图文分页边界。 */
    fun batchReadAndPaginationKeepWholeMessages() = runBlocking {
        val ids = database.getChatMessageDao().insertOrReplaceAll(
            data = (0..1004).map { value ->
                ChatMessage(
                    sessionId = sessionId,
                    createTime = 10,
                    source = ChatMessage.Source.User,
                    content = "$value"
                )
            },
        )
        val a = prepared()
        chat.editMessageWithImages(sessionId, ids.last(), "", listOf(MessageImageInput.Prepared(a)))
        // 超过单批参数上限后，结果仍按调用方顺序且保留完整附件。
        val snapshot = chat.getMessagesWithImages(ids.reversed())
        assertEquals(
            ids.reversed(),
            snapshot.map { messageWithImages -> messageWithImages.key.messageId })
        assertEquals(a.file.uuid, snapshot.first().images.single().image.imageUuid)
        val latest = chat.getChatPageData(sessionId = sessionId, pageSize = 2).page
        assertEquals(ids.takeLast(2), latest.messages.map { message -> message.id })
        assertEquals(a.file.uuid, latest.messageImages.last().images.single().image.imageUuid)
        val before = latest.messages.first()
        val previous = chat.getMessagePageBefore(
            sessionId = sessionId,
            beforeCreateTime = before.createTime,
            beforeMessageId = before.id,
            pageSize = 2,
        )
        assertEquals(ids.dropLast(2).takeLast(2), previous.messages.map { message -> message.id })
        assertEquals(1005, previous.totalMessageCount)
        chat.deleteMessagesBySessionId(sessionId)
        assertNull(files.getFileEntity(a.file.uuid))
    }

    @Test
        /** 验证取消读取者后释放最后一个物理文件保护。 */
    fun cancelledLeaseReleasesLastPhysicalReference() = runBlocking {
        val a = prepared()
        val message =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(a)))
        val entered = CompletableDeferred<Unit>()
        val reader = launch(Dispatchers.IO) {
            files.withFileLease(a.file.uuid) {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        entered.await()
        chat.deleteMessage(message.key.messageId)
        assertTrue(File(directory, "repository/${a.file.hash}").exists())
        reader.cancelAndJoin()
        assertFalse(File(directory, "repository/${a.file.hash}").exists())
    }

    @Test
        /** 验证删除回滚与损坏暂存的提交拒绝。 */
    fun failedDeletionRollsBackRelationsAndCorruptDraftCannotPublish() = runBlocking {
        val a = prepared()
        val message =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(a)))
        // 文件索引删除失败时，附件关系和消息删除也必须一起回滚。
        database.openHelper.writableDatabase.execSQL(
            sql = "CREATE TRIGGER fail_delete BEFORE DELETE ON files BEGIN SELECT RAISE(ABORT, 'test'); END",
        )
        rejected { chat.deleteMessage(message.key.messageId) }
        assertEquals(
            a.file.uuid,
            chat
                .getMessagesWithImages(listOf(message.key.messageId))
                .single()
                .images
                .single()
                .image
                .imageUuid,
        )
        files.withFileLease(a.file.uuid) { file -> assertEquals("same original", file.readText()) }
        database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_delete")
        val damaged = prepared("abcd")
        File(directory, "repository/staging/${damaged.handle}").writeText("dcba")
        rejected {
            chat.createUserMessageWithImages(
                sessionId,
                "",
                listOf(MessageImageInput.Prepared(damaged))
            )
        }
        assertNull(files.getFileEntity(damaged.file.uuid))
        assertFalse(File(directory, "repository/${damaged.file.hash}").exists())
        files.releasePrepared(damaged)
    }

    @Test
        /** 验证群聊图片编辑失效摘要，纯图片不被当作空生成占位删除。 */
    fun groupImageEditInvalidatesSummaryAndPureImageIsNotEmptyPlaceholder() = runBlocking {
        val a = prepared()
        val b = prepared("second")
        val message = group.createUserMessageWithImages(
            sessionId = groupId,
            content = "",
            images = listOf(
                MessageImageInput.Prepared(a),
                MessageImageInput.Prepared(b),
            ),
            speakerNameSnapshot = "user",
        )
        // 图片顺序变化也必须失效覆盖摘要，不能只比较正文。
        group.saveSummary(groupId, "summary", message.key.messageId)
        val edited = group.editMessageWithImages(
            sessionId = groupId,
            messageId = message.key.messageId,
            content = "",
            images = listOf(
                MessageImageInput.Existing(b.file.uuid),
                MessageImageInput.Existing(a.file.uuid),
            ),
        )
        assertEquals(
            listOf(b.file.uuid, a.file.uuid),
            edited.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
        )
        assertNull(database.getGroupChatSummaryDao().getLatest(groupId))
        val c = prepared("single")
        val single =
            chat.createUserMessageWithImages(sessionId, "", listOf(MessageImageInput.Prepared(c)))
        chat.commitGenerationResult(
            sessionId = sessionId,
            messageId = single.key.messageId,
            source = ChatMessage.Source.User,
            content = "",
            deleteEmptyPlaceholder = true,
            worldInfoStateJson = "{}",
        )
        assertNotNull(chat.getMessageById(single.key.messageId))
        assertNotNull(files.getFileEntity(c.file.uuid))
        val page = requireNotNull(group.getGroupChatPageData(sessionId = groupId, pageSize = 1))
        assertEquals(1, page.data.messages.size)
        assertEquals(2, page.messageImages.single().images.size)
        group.deleteMessage(message.key.messageId)
        assertNull(files.getFileEntity(a.file.uuid))
    }

    @Test
        /** 验证普通用户消息的非空约束与生成占位例外。 */
    fun textOnlyEntryRejectsEmptyUserMessageButGenerationPlaceholderRemainsAvailable() =
        runBlocking {
            rejected { chat.createMessage(sessionId, ChatMessage.Source.User, "") }
            rejected {
                group.createMessage(
                    sessionId = groupId,
                    source = me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage.Source.User,
                    content = "",
                    speakerCharacterId = null,
                    speakerNameSnapshot = "user",
                )
            }
            assertEquals(0, chat.getMessageCountBySessionId(sessionId))
            assertEquals(0, group.getMessageCount(groupId))
            val placeholder = chat.createGenerationPlaceholder(sessionId, ChatMessage.Source.User)
            chat.commitGenerationResult(
                sessionId = sessionId,
                messageId = placeholder,
                source = ChatMessage.Source.User,
                content = "",
                deleteEmptyPlaceholder = true,
                worldInfoStateJson = "{}",
            )
            assertNull(chat.getMessageById(placeholder))
        }

    @Test
        /** 验证共享 hash 的并发保存和回收不会破坏仍存在的引用。 */
    fun concurrentSharedHashWritersAndCollectorsKeepRemainingReferences() = runBlocking {
        val survivor = prepared()
        chat.createUserMessageWithImages(
            sessionId,
            "",
            listOf(MessageImageInput.Prepared(survivor))
        )
        coroutineScope {
            (0 until 8).map {
                async(Dispatchers.IO) {
                    val draft = prepared()
                    val message = chat.createUserMessageWithImages(
                        sessionId = sessionId,
                        content = "",
                        images = listOf(MessageImageInput.Prepared(draft)),
                    )
                    chat.deleteMessage(message.key.messageId)
                }
            }.awaitAll()
        }
        assertEquals(1, database.getFileDao().countByHash(survivor.file.hash))
        files.withFileLease(survivor.file.uuid) { file ->
            assertEquals(
                "same original",
                file.readText()
            )
        }
    }
}
