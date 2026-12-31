package me.kafuuneko.rpclient.libs.room.repository

import android.content.Context
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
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
    private lateinit var mDatabase: AppDatabase
    private lateinit var mFiles: FileRepository
    private lateinit var mImages: MessageImageRepository
    private lateinit var mChat: ChatRepository
    private lateinit var mGroup: GroupChatRepository
    private lateinit var mCharacters: CharacterRepository
    private lateinit var mDirectory: File
    private lateinit var mContext: Context
    private var mCharacterId = 0L
    private var mSessionId = 0L
    private var mGroupId = 0L

    @Before
        /** 创建隔离的数据库、目录和最小消息父记录。 */
    fun setUp() = runBlocking {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        mDirectory = File(base.cacheDir, "image-lifecycle-${UUID.randomUUID()}").apply { mkdirs() }
        mContext = object : ContextWrapper(base) {
            override fun getDir(name: String, mode: Int): File =
                File(mDirectory, name).apply { mkdirs() }
        }
        mDatabase =
            Room.inMemoryDatabaseBuilder(mContext, AppDatabase::class.java).withTestPersonas()
                .build()
        mFiles = FileRepository(mContext, mDatabase)
        mImages = MessageImageRepository(mDatabase, mFiles)
        mChat = ChatRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mPersonas = UserPersonaRepository(mDatabase, mFiles), mGson = Gson(), mImages = mImages,
            mScenes = SceneStateRepository(
                mDatabase,
                AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        mGroup = GroupChatRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mPersonas = UserPersonaRepository(mDatabase, mFiles), mGson = Gson(), mImages = mImages,
            mScenes = SceneStateRepository(
                mDatabase,
                AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        mCharacters = CharacterRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mGson = Gson(),
            mRegexCodec = RegexScriptCodec(Gson()),
            mImages = mImages,
        )
        // 独立创建单聊与群聊，测试两套自增 ID 空间的附件隔离。
        mCharacterId = mCharacters.saveCharacter(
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
        mSessionId = mDatabase.getChatSessionDao().insertOrReplace(
            data = ChatSession(
                characterId = mCharacterId,
                createTime = 1,
                latestTime = 1,
                lorebookEntrySet = "[]",
                title = "test",
                userNote = "",
                userName = "user",
                userDescription = "",
            ),
        )
        mGroupId = mDatabase.getGroupChatSessionDao().insertOrReplace(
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
        mDatabase.close()
        mDirectory.deleteRecursively()
    }

    /** 验证切换、删除默认项和删除最后一项时，三类会话及文件引用的实际结果。 */
    @Test
    fun deletingPersonasPreservesChatNamesAndReplacesTheLastPersona() = runBlocking {
        val personas = UserPersonaRepository(mDatabase, mFiles)
        val first = personas.active().id
        personas.rename(first, "Alice")
        personas.describe(first, "First")
        val second = personas.create("Bea")
        personas.describe(second, "Second")
        val avatar = mFiles.saveFile("avatar".toByteArray(), "image/png")
        personas.setAvatar(second, avatar)

        // 从真实仓库创建会话，开场白中的姓名和会话发言者一致。
        val otherCharacter = mCharacters.saveCharacter(
            requireNotNull(mCharacters.getCharacterById(mCharacterId)).copy(
                id = 0L,
                name = "Other"
            )
        )
        val single = mChat.createSessionWithFirstMessage(
            characterId = mCharacterId,
            title = "Chat",
            userNote = "",
            lorebookEntryIds = emptyList(),
            firstMessageContent = "Hello Alice",
            userPersonaId = first,
        )
        val multi = mGroup.createSession(
            title = "Group",
            characterIds = listOf(mCharacterId, otherCharacter),
            activationStrategy = GroupChatSession.ActivationStrategy.Manual,
            allowSelfResponses = false,
            userPersonaId = -1L,
        )
        val stories = StoryRepository(mDatabase)
        val storyId = stories.createStoryWithConfiguration(
            "Story",
            emptyList(),
            emptyList(),
            userPersonaId = second
        )
        val story = requireNotNull(stories.getStory(storyId))
        assertEquals("Alice", mChat.getSessionById(single)?.userName)
        assertEquals("Bea", mGroup.getSessionById(multi)?.userName)
        mGroup.createMessage(multi, GroupChatMessage.Source.User, "Hello", null, "Bea")

        // 绑定另一个人设仅改变继承的描述；删除后原名称、显式描述和消息仍在。
        mChat.selectPersona(single, second)
        val switched = requireNotNull(mChat.getSessionById(single))
        assertNull(switched.userDescription)
        assertEquals("Alice", personas.resolve(switched).name)
        assertEquals("Second", personas.resolve(switched).description)
        mGroup.updateSession(
            requireNotNull(mGroup.getSessionById(multi)).copy(
                userPersonaId = second,
                userName = null,
                userDescription = "Custom"
            )
        )
        assertTrue(personas.deleteTestPersona(second))
        assertNull(mFiles.getFileEntity(avatar))
        assertEquals(first, personas.active().id)
        val detached = requireNotNull(mChat.getSessionById(single))
        assertEquals(-1L, detached.userPersonaId)
        assertEquals("Alice", detached.userName)
        assertEquals("First", personas.resolve(detached).description)
        val groupData = requireNotNull(mGroup.getGroupChatData(multi))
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
        val personas = UserPersonaRepository(mDatabase, mFiles)
        val first = personas.active().id
        val second = personas.create("Mira")
        val bytes = "shared avatar".toByteArray()
        val characterAvatar = mFiles.saveFile(bytes, "image/png")
        val firstAvatar = mFiles.saveFile(bytes, "image/png")
        val secondAvatar = mFiles.saveFile(bytes, "image/png")
        val hash = requireNotNull(mFiles.getFileEntity(characterAvatar)).hash
        assertEquals(3, setOf(characterAvatar, firstAvatar, secondAvatar).size)
        assertEquals(hash, mFiles.getFileEntity(firstAvatar)?.hash)
        assertEquals(hash, mFiles.getFileEntity(secondAvatar)?.hash)

        // 各入口持有自己的 UUID，内容相同的三个索引指向同一物理文件。
        val character = requireNotNull(mCharacters.getCharacterById(mCharacterId))
        mCharacters.saveCharacter(character.copy(avatar = characterAvatar))
        personas.setAvatar(first, firstAvatar)
        personas.setAvatar(second, secondAvatar)
        assertEquals(3, mDatabase.getFileDao().countByHash(hash))

        // 替换、清空第一个人设头像后，角色和第二个人设继续持有原图。
        val replacement = mFiles.saveFile("replacement avatar".toByteArray(), "image/png")
        personas.setAvatar(first, replacement)
        assertEquals(replacement, personas.get(first).avatarFileUuid)
        assertNull(mFiles.getFileEntity(firstAvatar))
        assertEquals(2, mDatabase.getFileDao().countByHash(hash))
        personas.setAvatar(first, null)
        assertNull(personas.get(first).avatarFileUuid)
        assertNull(mFiles.getFile(replacement))
        assertNotNull(mFiles.getFile(characterAvatar))

        // 删除角色先释放其 UUID；最后清空第二个人设才回收原图。
        mCharacters.deleteCharactersWithSessions(
            listOf(mCharacterId),
            chatsConfirmed = true,
            lorebookId = null
        )
        assertNull(mFiles.getFileEntity(characterAvatar))
        assertEquals(1, mDatabase.getFileDao().countByHash(hash))
        mFiles.withFileLease(secondAvatar) { file ->
            assertEquals("shared avatar", file.readText())
        }
        personas.setAvatar(second, null)
        assertNull(mFiles.getFileEntity(secondAvatar))
        assertEquals(0, mDatabase.getFileDao().countByHash(hash))
        assertFalse(File(mDirectory, "repository/$hash").exists())
    }

    /** 准备的是不解码的原始字节；实际图片格式检查属于 MEDIA 阶段。 */
    private suspend fun prepared(bytes: String = "same original"): PreparedFile =
        mFiles.prepareStream("draft", ByteArrayInputStream(bytes.toByteArray()), "image/png")

    /** 抛错路径必须真实拒绝操作，不能只验证 DAO 调用次数。 */
    private suspend fun rejected(block: suspend () -> Unit) {
        val failure = runCatching { block() }.exceptionOrNull()
        assertNotNull("Expected operation to fail", failure)
    }

    /** 附件检测必须区分群聊同 ID 消息，并反映移除后的实际关联。 */
    @Test
    fun archiveImageDetectionUsesStoredTypeAndCurrentAttachments() = runBlocking {
        val archive = ChatArchiveRepository(
            mPersonas = UserPersonaRepository(mDatabase, mFiles),
            mContext = mContext,
            mAppDatabase = mDatabase,
            mCodec = ChatArchiveCodec(Gson()),
            mFiles = mFiles,
            mImages = MessageImageRuntime(mContext, mFiles),
            mImageStore = ChatArchiveImageStore(mContext),
        )
        assertFalse(archive.hasImages(mSessionId))
        val single = mChat.createUserMessageWithImages(mSessionId, "text", emptyList())
        val groupImage = mGroup.createUserMessageWithImages(
            sessionId = mGroupId,
            content = "",
            images = listOf(MessageImageInput.Prepared(prepared())),
            speakerNameSnapshot = "user",
        )
        // 两套消息自增 ID 重叠时，单聊导出不能匹配群聊附件。
        assertEquals(single.key.messageId, groupImage.key.messageId)
        assertFalse(archive.hasImages(mSessionId))
        mChat.editMessageWithImages(
            sessionId = mSessionId,
            messageId = single.key.messageId,
            content = "",
            images = listOf(MessageImageInput.Prepared(prepared())),
        )
        assertTrue(archive.hasImages(mSessionId))
        assertFalse(archive.hasImages(Long.MAX_VALUE))
        // 编辑移除最后一张图片后，导出恢复纯文字行为。
        mChat.editMessageWithImages(mSessionId, single.key.messageId, "text again", emptyList())
        assertFalse(archive.hasImages(mSessionId))
    }

    /** 自动摘要覆盖图文提问、手动摘要又覆盖旧回复后，单聊重生成仍能取回同一份原始输入。 */
    @Test
    fun singleRegenerationRestoresSummarizedInputAndImages() = runBlocking {
        val image = prepared()
        val user = mChat.createUserMessageWithImages(
            sessionId = mSessionId,
            content = "What is in this image?",
            images = listOf(MessageImageInput.Prepared(image)),
        )
        val replyId = mChat.createMessage(mSessionId, ChatMessage.Source.Char, "Old reply")
        mChat.saveSummary(mSessionId, "Question memory", user.key.messageId)

        // 两种摘要边界分别覆盖普通读取与 loadRegenerationPromptHistory 提前返回路径。
        for (boundary in listOf(user.key.messageId, replyId)) {
            if (boundary == replyId) mChat.saveSummary(mSessionId, "Reply memory", replyId)
            for (window in listOf(0, 1)) {
                val history = mChat.getPromptHistoryContext(
                    sessionId = mSessionId,
                    excludedMessageId = replyId,
                    maxHistoryMessages = window,
                )
                assertEquals("Question memory", history.summary)
                assertEquals(1, history.totalMessageCount)
                val restored = history.messages.single()
                assertEquals(user.key, restored.key)
                assertEquals(user.content, restored.content)
                assertEquals(image.file.uuid, restored.images.single().image.imageUuid)
            }
        }
        assertEquals("Old reply", mChat.getMessageById(replyId)?.content)
    }

    /** 群聊重生成和原位重试不依赖调用方额外传参，也能保留已被摘要覆盖的图文提问。 */
    @Test
    fun groupRegenerationRestoresSummarizedInputAndImages() = runBlocking {
        val image = prepared()
        val user = mGroup.createUserMessageWithImages(
            sessionId = mGroupId, content = "What is in this image?",
            images = listOf(MessageImageInput.Prepared(image)), speakerNameSnapshot = "User",
        )
        val replyId = mGroup.createMessage(
            sessionId = mGroupId, source = GroupChatMessage.Source.Character, content = "Old reply",
            speakerCharacterId = mCharacterId, speakerNameSnapshot = "Character",
        )
        val reply = requireNotNull(mGroup.getMessageById(replyId))
        mGroup.saveSummary(mGroupId, "Question memory", user.key.messageId)

        // 摘要覆盖回复后也只能使用较早记忆，并恢复提问的正文和附件。
        for (boundary in listOf(user.key.messageId, replyId)) {
            if (boundary == replyId) mGroup.saveSummary(mGroupId, "Reply memory", replyId)
            for (window in listOf(0, 1)) {
                val history = requireNotNull(
                    mGroup.getGroupChatPromptData(
                        sessionId = mGroupId, maxHistoryMessages = window, replacingReply = reply,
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
        assertEquals("Old reply", mGroup.getMessageById(replyId)?.content)
    }

    /** 单聊概览只描述最新普通消息的附件，忽略摘要与同 ID 的群聊图片。 */
    @Test
    fun singleOverviewTracksImagesOfLatestOrdinaryMessage() = runBlocking {
        assertFalse(mChat.getSessionOverviews().single().latestMessageHasImages)
        mGroup.createUserMessageWithImages(
            mGroupId,
            "",
            listOf(MessageImageInput.Prepared(prepared())),
            "user"
        )
        mChat.createUserMessageWithImages(mSessionId, "text", emptyList())
        assertFalse(mChat.getSessionOverviews().single().latestMessageHasImages)
        // 纯图正文保持原值，由展示层根据结构化标记生成本地化文案。
        val image = mChat.createUserMessageWithImages(
            mSessionId,
            "",
            listOf(MessageImageInput.Prepared(prepared()))
        )
        mChat.saveSummary(mSessionId, "summary", image.key.messageId)
        val overview = mChat.getSessionOverviews().single()
        assertEquals("", overview.latestMessageContent)
        assertTrue(overview.latestMessageHasImages)
        assertEquals(2, overview.messageCount)
        // 较旧附件仍存在时，新文字回复必须使用自己的正文和图片标记。
        mChat.createMessage(mSessionId, ChatMessage.Source.Char, "reply")
        val latest = mChat.getSessionOverviews().single()
        assertEquals("reply", latest.latestMessageContent)
        assertFalse(latest.latestMessageHasImages)
    }

    /** 群聊概览保持类型隔离，并在图片之后出现新文字消息时更新预览标记。 */
    @Test
    fun groupOverviewTracksImagesOfLatestMessage() = runBlocking {
        assertFalse(mGroup.getSessionOverviews().single().latestMessageHasImages)
        mChat.createUserMessageWithImages(
            mSessionId,
            "",
            listOf(MessageImageInput.Prepared(prepared()))
        )
        mGroup.createUserMessageWithImages(mGroupId, "text", emptyList(), "user")
        assertFalse(mGroup.getSessionOverviews().single().latestMessageHasImages)
        // 单聊同 ID 图片不影响群聊；本群聊新增纯图消息后才返回含图标记。
        mGroup.createUserMessageWithImages(
            mGroupId,
            "",
            listOf(MessageImageInput.Prepared(prepared())),
            "user"
        )
        val overview = mGroup.getSessionOverviews().single()
        assertEquals("", overview.latestMessageContent)
        assertTrue(overview.latestMessageHasImages)
        assertEquals(2, overview.messageCount)
        mGroup.createUserMessageWithImages(mGroupId, "next text", emptyList(), "user")
        val latest = mGroup.getSessionOverviews().single()
        assertEquals("next text", latest.latestMessageContent)
        assertFalse(latest.latestMessageHasImages)
    }

    /** 取消阻塞中的图片读取时关闭输入流并移除暂存文件。 */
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
            mFiles.prepareStream("blocked", input, "image/png")
        }
        try {
            withTimeout(timeMillis = 2_000) {
                entered.await()
                worker.cancelAndJoin()
            }
            assertEquals(0L, closed.count)
            assertTrue(
                File(mDirectory, "repository/staging").listFiles()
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
        val dao = mDatabase.getChatMessageDao()
        val old = ChatMessage(
            sessionId = mSessionId,
            createTime = 1L,
            source = ChatMessage.Source.User,
            content = "old"
        )
        val ids = dao.insertOrReplaceAll(List(12) { old.copy(createTime = it.toLong()) })
        val branch = mChat.createBranchSession(mSessionId, ids.last(), "branch", createTime = 1000L)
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
        val message = mChat.createUserMessageWithImages(
            sessionId = mSessionId,
            content = "",
            images = listOf(
                MessageImageInput.Prepared(first),
                MessageImageInput.Prepared(second),
            ),
        )
        assertEquals(2, mDatabase.getFileDao().countByHash(first.file.hash))
        // 复制后再删除源会话，读取结果证明文件所有权已经独立。
        val branch = mChat.createBranchSession(mSessionId, message.key.messageId, "branch")
        val copied =
            mChat.getChatPageData(sessionId = branch, pageSize = 10).page.messageImages.single()
        assertEquals(
            listOf(0, 1),
            copied.images.map { messageImageWithFile -> messageImageWithFile.image.position })
        assertNotEquals(
            message.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
            copied.images.map { messageImageWithFile -> messageImageWithFile.image.imageUuid },
        )
        mChat.deleteSession(mSessionId)
        copied.images.forEach { image ->
            mFiles.withFileLease(image.image.imageUuid) { file ->
                assertEquals(
                    "same original",
                    file.readText()
                )
            }
        }
        assertEquals(2, mDatabase.getFileDao().countByHash(first.file.hash))
        mChat.deleteSession(branch)
        assertFalse(File(mDirectory, "repository/${first.file.hash}").exists())
    }

    @Test
        /** 验证图文编辑的排序、替换、移除与摘要失效。 */
    fun editReordersReplacesAndInvalidatesCoveredSummary() = runBlocking {
        val a = prepared("a")
        val b = prepared("b")
        val message = mChat.createUserMessageWithImages(
            sessionId = mSessionId,
            content = "before",
            images = listOf(
                MessageImageInput.Prepared(a),
                MessageImageInput.Prepared(b),
            ),
        )
        // 原样保存保留摘要，单独调换附件顺序才撤销其覆盖。
        mChat.saveSummary(mSessionId, "summary", message.key.messageId)
        mChat.editMessageWithImages(
            mSessionId, message.key.messageId, "before",
            listOf(MessageImageInput.Existing(a.file.uuid), MessageImageInput.Existing(b.file.uuid))
        )
        assertNotNull(mChat.getLatestSummary(mSessionId))
        val edited = mChat.editMessageWithImages(
            sessionId = mSessionId,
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
        assertNull(mDatabase.getChatMessageDao().getLatestSummaryBySessionId(mSessionId))
        mChat.saveSummary(mSessionId, "replacement summary", message.key.messageId)
        val replacement = prepared("replacement")
        mChat.editMessageWithImages(
            sessionId = mSessionId,
            messageId = message.key.messageId,
            content = "before",
            images = listOf(MessageImageInput.Prepared(replacement)),
        )
        assertNull(mChat.getLatestSummary(mSessionId))
        assertNull(mFiles.getFileEntity(a.file.uuid))
        rejected { mChat.editMessageWithImages(mSessionId, message.key.messageId, "", emptyList()) }
        assertEquals("before", mChat.getMessageById(message.key.messageId)?.content)
        mChat.editMessageWithImages(mSessionId, message.key.messageId, "text", emptyList())
        assertNull(mFiles.getFileEntity(replacement.file.uuid))
    }

    @Test
        /** 验证关系写入失败后整体回滚并能使用同一草稿重试。 */
    fun failedRelationInsertRollsBackMessageAndFilesAndKeepsDraft() = runBlocking {
        val original = prepared()
        val survivor = mChat.createUserMessageWithImages(
            mSessionId,
            "kept",
            listOf(MessageImageInput.Prepared(original))
        )
        val retry = prepared()
        // 人为模拟关系提交失败；原图已经发布但数据库必须整体回滚。
        mDatabase.openHelper.writableDatabase.execSQL(
            sql = "CREATE TRIGGER fail_images BEFORE INSERT ON message_images BEGIN SELECT RAISE(ABORT, 'test'); END",
        )
        rejected {
            mChat.createUserMessageWithImages(
                mSessionId,
                "failed",
                listOf(MessageImageInput.Prepared(retry))
            )
        }
        assertEquals(1, mChat.getMessageCountBySessionId(mSessionId))
        assertNull(mFiles.getFileEntity(retry.file.uuid))
        assertNotNull(mFiles.restorePrepared("draft", retry.handle))
        mFiles.withFileLease(original.file.uuid) { file ->
            assertEquals(
                "same original",
                file.readText()
            )
        }
        mDatabase.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_images")
        mChat.createUserMessageWithImages(
            mSessionId,
            "retry",
            listOf(MessageImageInput.Prepared(retry))
        )
        rejected {
            mChat.createUserMessageWithImages(
                mSessionId,
                "duplicate",
                listOf(MessageImageInput.Prepared(retry))
            )
        }
        assertEquals(2, mChat.getMessageCountBySessionId(mSessionId))
        mChat.deleteMessage(survivor.key.messageId)
        assertNotNull(mFiles.getFile(retry.file.uuid))
    }

    @Test
        /** 验证父消息、摘要边界、会话及既有图片所有权检查。 */
    fun invalidParentAndForeignAttachmentCannotCommit() = runBlocking {
        val a = prepared()
        val message =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(a)))
        val foreign = mGroup.createUserMessageWithImages(mGroupId, "group", emptyList(), "user")
        rejected {
            mGroup.editMessageWithImages(
                sessionId = mGroupId,
                messageId = foreign.key.messageId,
                content = "",
                images = listOf(MessageImageInput.Existing(a.file.uuid)),
            )
        }
        // 提交失败不得提前持久化新草稿的文件索引。
        val b = prepared("b")
        rejected {
            mChat.editMessageWithImages(
                mSessionId,
                Long.MAX_VALUE,
                "",
                listOf(MessageImageInput.Prepared(b))
            )
        }
        rejected {
            mChat.editMessageWithImages(
                sessionId = Long.MAX_VALUE,
                messageId = message.key.messageId,
                content = "",
                images = listOf(MessageImageInput.Existing(a.file.uuid)),
            )
        }
        val summaryMessage = mChat.createMessage(
            sessionId = mSessionId,
            source = ChatMessage.Source.Summary,
            content = "summary",
            coveredMessageId = message.key.messageId,
        )
        rejected {
            mChat.editMessageWithImages(
                mSessionId,
                summaryMessage,
                "",
                listOf(MessageImageInput.Prepared(b))
            )
        }
        assertNull(mFiles.getFileEntity(b.file.uuid))
        assertNotNull(mFiles.restorePrepared("draft", b.handle))
        assertEquals(
            1,
            mChat.getMessagesWithImages(listOf(message.key.messageId)).single().images.size
        )
    }

    /** 旁白附件使用普通图文事务，编辑保留来源与引用，移除时正确回收文件。 */
    @Test
    fun narratorImagesUseSharedEditingAndCleanup() = runBlocking {
        val singleId = mChat.createMessage(mSessionId, ChatMessage.Source.System, "narrator")
        val groupMessageId = mGroup.createMessage(
            sessionId = mGroupId,
            source = GroupChatMessage.Source.System,
            content = "narrator",
            speakerCharacterId = null,
            speakerNameSnapshot = "Narrator",
        )
        val singleFile = prepared("single narrator")
        val groupFile = prepared("group narrator")
        // 底层不按角色限制附件；单聊与群聊仍拥有各自的消息及文件引用。
        mChat.editMessageWithImages(
            mSessionId,
            singleId,
            "",
            listOf(MessageImageInput.Prepared(singleFile))
        )
        mGroup.editMessageWithImages(
            mGroupId,
            groupMessageId,
            "",
            listOf(MessageImageInput.Prepared(groupFile))
        )
        val single = mChat.editMessageWithImages(
            sessionId = mSessionId,
            messageId = singleId,
            content = "edited",
            images = listOf(MessageImageInput.Existing(singleFile.file.uuid)),
        )
        val multi = mGroup.editMessageWithImages(
            sessionId = mGroupId,
            messageId = groupMessageId,
            content = "edited",
            images = listOf(MessageImageInput.Existing(groupFile.file.uuid)),
        )
        assertEquals(ChatMessage.Source.System.name, single.source)
        assertEquals(GroupChatMessage.Source.System.name, multi.source)
        assertEquals(singleFile.file.uuid, single.images.single().image.imageUuid)
        assertEquals(groupFile.file.uuid, multi.images.single().image.imageUuid)
        // 普通消息移除附件时同步清理文件索引和物理文件，不留下孤立引用。
        mChat.editMessageWithImages(mSessionId, singleId, "text only", emptyList())
        mGroup.editMessageWithImages(mGroupId, groupMessageId, "text only", emptyList())
        assertNull(mFiles.getFileEntity(singleFile.file.uuid))
        assertNull(mFiles.getFileEntity(groupFile.file.uuid))
        assertFalse(File(mDirectory, "repository/${singleFile.file.hash}").exists())
        assertFalse(File(mDirectory, "repository/${groupFile.file.hash}").exists())
    }

    /** 角色图文编辑保留来源，支持纯图、排序和删除，同时失效覆盖的旧摘要。 */
    @Test
    fun characterImageEditsPreserveRoleAndInvalidateSummary() = runBlocking {
        val id = mChat.createMessage(mSessionId, ChatMessage.Source.Char, "reply")
        val a = prepared("a")
        val b = prepared("b")
        mChat.editMessageWithImages(
            sessionId = mSessionId,
            messageId = id,
            content = "",
            images = listOf(
                MessageImageInput.Prepared(a),
                MessageImageInput.Prepared(b),
            ),
        )
        mChat.saveSummary(mSessionId, "stale summary", id)
        // 保留附件沿用 UUID，正文为空时仍然是角色的纯图消息。
        val edited = mChat.editMessageWithImages(
            sessionId = mSessionId,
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
        assertNull(mChat.getLatestSummary(mSessionId))
        rejected { mChat.editMessageWithImages(mSessionId, id, "", emptyList()) }
        assertEquals(edited, mChat.getMessagesWithImages(listOf(id)).single())
        // 真正保存移除才释放引用；其他消息的附件仍不能挪用。
        val other = mChat.createMessage(mSessionId, ChatMessage.Source.Char, "other")
        rejected {
            mChat.editMessageWithImages(
                mSessionId,
                other,
                "",
                listOf(MessageImageInput.Existing(a.file.uuid))
            )
        }
        mChat.editMessageWithImages(mSessionId, id, "text only", emptyList())
        assertNull(mFiles.getFileEntity(a.file.uuid))
        assertNull(mFiles.getFileEntity(b.file.uuid))
        assertEquals(ChatMessage.Source.Char, mChat.getMessageById(id)!!.source)
    }

    @Test
        /** 验证单聊保护覆盖整个批次，确认后的级联删除仍隔离不同类型的附件。 */
    fun groupTruncationAndCharacterCascadeRespectSessionAndType() = runBlocking {
        val a = prepared()
        val single =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(a)))
        val b = prepared()
        val kept = mGroup.createUserMessageWithImages(
            mGroupId,
            "",
            listOf(MessageImageInput.Prepared(b)),
            "user"
        )
        assertEquals(single.key.messageId, kept.key.messageId)
        val c = prepared("remove")
        val replyId = mGroup.createMessage(
            sessionId = mGroupId,
            source = GroupChatMessage.Source.Character,
            content = "Reply to regenerate",
            speakerCharacterId = mCharacterId,
            speakerNameSnapshot = "Character",
        )
        mGroup.createUserMessageWithImages(
            mGroupId,
            "",
            listOf(MessageImageInput.Prepared(c)),
            "user"
        )
        val anotherGroup = mDatabase.getGroupChatSessionDao().insertOrReplace(
            data = GroupChatSession(
                title = "other",
                createTime = 1,
                latestTime = 1,
                userName = "u",
                userDescription = "",
            ),
        )
        val d = prepared("other session")
        mGroup.createUserMessageWithImages(
            anotherGroup,
            "",
            listOf(MessageImageInput.Prepared(d)),
            "user"
        )
        // 按会话截断后，再走角色级联删除验证两种类型隔离。
        val reply = requireNotNull(mGroup.getMessageById(replyId))
        val version = requireNotNull(mGroup.regenerationVersion(reply))
        mGroup.commitRegeneration(reply, version) { truncate -> truncate() }
        assertNull(mFiles.getFileEntity(c.file.uuid))
        assertNotNull(mFiles.getFileEntity(d.file.uuid))

        val unlinkedId = mCharacters.saveCharacter(
            checkNotNull(mCharacters.getCharacterById(mCharacterId)).copy(id = 0L),
        )
        val selected = listOf(unlinkedId, mCharacterId)
        // 即使先选中的是无对话角色，未确认时也必须保留整个批次及单聊附件。
        assertNull(
            mCharacters.deleteCharactersWithSessions(
                ids = selected,
                chatsConfirmed = false,
                lorebookId = null
            )
        )
        assertNotNull(mCharacters.getCharacterById(unlinkedId))
        assertNotNull(mCharacters.getCharacterById(mCharacterId))
        assertNotNull(mDatabase.getChatSessionDao().getSessionById(mSessionId))
        assertNotNull(mFiles.getFileEntity(a.file.uuid))

        assertEquals(
            listOf(mSessionId),
            mCharacters.deleteCharactersWithSessions(
                ids = selected,
                chatsConfirmed = true,
                lorebookId = null
            )
        )
        assertNull(mCharacters.getCharacterById(unlinkedId))
        assertNull(mCharacters.getCharacterById(mCharacterId))
        assertNull(mDatabase.getChatSessionDao().getSessionById(mSessionId))
        assertNull(mFiles.getFileEntity(a.file.uuid))
        mFiles.withFileLease(b.file.uuid) { file -> assertEquals("same original", file.readText()) }
        mGroup.deleteSession(mGroupId)
        assertNull(mFiles.getFileEntity(b.file.uuid))
        assertNotNull(mFiles.getFileEntity(d.file.uuid))
    }

    @Test
        /** 仅有关联群聊的角色也需要确认，世界书随角色一起等待确认。 */
    fun groupChatConfirmationDefersCharacterAndLorebookDeletion() = runBlocking {
        val lorebookDao = mDatabase.getLorebookDao()
        val lorebookId = lorebookDao.insertOrReplace(Lorebook(name = "linked"))
        val memberId = mCharacters.saveCharacter(
            checkNotNull(mCharacters.getCharacterById(mCharacterId))
                .copy(id = 0L, characterLorebookId = lorebookId),
        )
        val members = mDatabase.getGroupChatMemberDao()
        members.insertOrReplace(
            GroupChatMember(
                sessionId = mGroupId,
                characterId = memberId,
                sortOrder = 0
            )
        )

        // 该角色没有单聊，群聊成员关系仍应阻止未确认的删除。
        val ids = listOf(memberId)
        assertNull(
            mCharacters.deleteCharactersWithSessions(
                ids = ids,
                chatsConfirmed = false,
                lorebookId = lorebookId
            )
        )
        assertEquals(lorebookId, mCharacters.getCharacterById(memberId)?.characterLorebookId)
        assertNotNull(lorebookDao.getLorebookById(lorebookId))
        assertEquals(memberId, members.getMembers(mGroupId).single().characterId)

        // 允许删除角色和世界书后，群聊会话仍然保留。
        assertEquals(
            emptyList<Long>(),
            mCharacters.deleteCharactersWithSessions(
                ids = ids,
                chatsConfirmed = true,
                lorebookId = lorebookId
            )
        )
        assertNull(mCharacters.getCharacterById(memberId))
        assertNull(lorebookDao.getLorebookById(lorebookId))
        assertTrue(members.getMembers(mGroupId).isEmpty())
        assertNotNull(mDatabase.getGroupChatSessionDao().getSessionById(mGroupId))
    }

    @Test
        /** 验证读取租约保护删除中的原图及并发新引用。 */
    fun leaseProtectsBytesAcrossDeleteAndConcurrentSave() = runBlocking {
        val a = prepared()
        val message =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(a)))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reader = async(Dispatchers.IO) {
            // 不同实例也应共享目录租约；取消读者时 finally 必须释放保护。
            FileRepository(mContext, mDatabase).withFileLease(a.file.uuid) { file ->
                entered.complete(Unit)
                release.await()
                assertEquals("same original", file.readText())
            }
        }
        entered.await()
        mChat.deleteMessage(message.key.messageId)
        assertTrue(File(mDirectory, "repository/${a.file.hash}").exists())
        val b = prepared()
        val replacement =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(b)))
        release.complete(Unit)
        reader.await()
        assertNotNull(mFiles.getFile(b.file.uuid))
        mChat.deleteMessage(replacement.key.messageId)
        assertFalse(File(mDirectory, "repository/${a.file.hash}").exists())
    }

    @Test
        /** 验证提交与返回之间取消仍保留已提交消息和原图。 */
    fun cancellationAfterTransactionStartsKeepsCommittedResource() = runBlocking {
        val a = prepared()
        // 在不可取消的短事务内部取消调用方，模拟提交成功但结果未返回。
        val worker = launch(Dispatchers.IO) {
            val caller = currentCoroutineContext()[Job]!!
            mImages.mutate(listOf(a)) {
                val id = mChat.createMessage(mSessionId, ChatMessage.Source.User, "committed")
                mImages.replaceInTransaction(
                    mutation = this,
                    key = MessageKey(MessageType.Single, id),
                    sessionId = mSessionId,
                    inputs = listOf(MessageImageInput.Prepared(a)),
                )
                caller.cancel()
            }
        }
        worker.join()
        assertTrue(worker.isCancelled)
        assertEquals(1, mChat.getMessageCountBySessionId(mSessionId))
        mFiles.releasePrepared(a)
        assertNull(mFiles.restorePrepared("draft", a.handle))
        mFiles.withFileLease(a.file.uuid) { file -> assertEquals("same original", file.readText()) }
    }

    @Test
        /** 验证流式上限、准备失败、恢复清理与头像索引保护。 */
    fun preparationLimitFailureCleanupAndRecoveryKeepAvatarIndex() = runBlocking {
        rejected {
            mFiles.prepareStream(
                ownerId = "draft",
                input = ByteArrayInputStream(ByteArray(20)),
                mimeType = "image/png",
                maxBytes = 10,
            )
        }
        rejected {
            mFiles.prepareStream(
                ownerId = "draft",
                input = object : InputStream() {
                    override fun read(): Int = throw IOException("test")
                },
                mimeType = "image/png",
            )
        }
        assertTrue(
            File(mDirectory, "repository/staging").listFiles()
                .orEmpty()
                .isEmpty(),
        )
        val avatar = mFiles.saveFile(File(mDirectory, "avatar").apply { writeText("avatar") })
        val draft = prepared("recover")
        assertNull(mFiles.restorePrepared("wrong owner", draft.handle))
        val recovered = FileRepository(mContext, mDatabase).restorePrepared("draft", draft.handle)
        assertEquals(draft, recovered)
        // 模拟崩溃留下的无索引 hash 和不完整旧草稿。
        val orphan = File(mDirectory, "repository/${"a".repeat(64)}").apply { writeText("orphan") }
        val abandoned = File(mDirectory, "repository/staging/abandoned").apply {
            writeText("partial")
            setLastModified(1)
        }
        mFiles.cleanupAbandonedFiles()
        assertFalse(orphan.exists())
        assertFalse(abandoned.exists())
        assertNotNull(mFiles.getFile(avatar))
        assertNotNull(mFiles.restorePrepared("draft", draft.handle))
        mFiles.releasePrepared(draft)
        assertNull(mFiles.restorePrepared("draft", draft.handle))
    }

    @Test
        /** 验证跨查询参数上限的批量读取及图文分页边界。 */
    fun batchReadAndPaginationKeepWholeMessages() = runBlocking {
        val ids = mDatabase.getChatMessageDao().insertOrReplaceAll(
            data = (0..1004).map { value ->
                ChatMessage(
                    sessionId = mSessionId,
                    createTime = 10,
                    source = ChatMessage.Source.User,
                    content = "$value"
                )
            },
        )
        val a = prepared()
        mChat.editMessageWithImages(
            mSessionId,
            ids.last(),
            "",
            listOf(MessageImageInput.Prepared(a))
        )
        // 超过单批参数上限后，结果仍按调用方顺序且保留完整附件。
        val snapshot = mChat.getMessagesWithImages(ids.reversed())
        assertEquals(
            ids.reversed(),
            snapshot.map { messageWithImages -> messageWithImages.key.messageId })
        assertEquals(a.file.uuid, snapshot.first().images.single().image.imageUuid)
        val latest = mChat.getChatPageData(sessionId = mSessionId, pageSize = 2).page
        assertEquals(ids.takeLast(2), latest.messages.map { message -> message.id })
        assertEquals(a.file.uuid, latest.messageImages.last().images.single().image.imageUuid)
        val before = latest.messages.first()
        val previous = mChat.getMessagePageBefore(
            sessionId = mSessionId,
            beforeCreateTime = before.createTime,
            beforeMessageId = before.id,
            pageSize = 2,
        )
        assertEquals(ids.dropLast(2).takeLast(2), previous.messages.map { message -> message.id })
        assertEquals(1005, previous.totalMessageCount)
        mChat.deleteMessagesBySessionId(mSessionId)
        assertNull(mFiles.getFileEntity(a.file.uuid))
    }

    @Test
        /** 验证取消读取者后释放最后一个物理文件保护。 */
    fun cancelledLeaseReleasesLastPhysicalReference() = runBlocking {
        val a = prepared()
        val message =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(a)))
        val entered = CompletableDeferred<Unit>()
        val reader = launch(Dispatchers.IO) {
            mFiles.withFileLease(a.file.uuid) {
                entered.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        // 等读取租约生效后删除消息，文件应保留到读取任务取消。
        entered.await()
        mChat.deleteMessage(message.key.messageId)
        assertTrue(File(mDirectory, "repository/${a.file.hash}").exists())
        reader.cancelAndJoin()
        assertFalse(File(mDirectory, "repository/${a.file.hash}").exists())
    }

    @Test
        /** 验证删除回滚与损坏暂存的提交拒绝。 */
    fun failedDeletionRollsBackRelationsAndCorruptDraftCannotPublish() = runBlocking {
        val a = prepared()
        val message =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(a)))
        // 文件索引删除失败时，附件关系和消息删除也必须一起回滚。
        mDatabase.openHelper.writableDatabase.execSQL(
            sql = "CREATE TRIGGER fail_delete BEFORE DELETE ON files BEGIN SELECT RAISE(ABORT, 'test'); END",
        )
        rejected { mChat.deleteMessage(message.key.messageId) }
        assertEquals(
            a.file.uuid,
            mChat
                .getMessagesWithImages(listOf(message.key.messageId))
                .single()
                .images
                .single()
                .image
                .imageUuid,
        )
        mFiles.withFileLease(a.file.uuid) { file -> assertEquals("same original", file.readText()) }
        mDatabase.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_delete")
        val damaged = prepared("abcd")
        File(mDirectory, "repository/staging/${damaged.handle}").writeText("dcba")
        rejected {
            mChat.createUserMessageWithImages(
                mSessionId,
                "",
                listOf(MessageImageInput.Prepared(damaged))
            )
        }
        assertNull(mFiles.getFileEntity(damaged.file.uuid))
        assertFalse(File(mDirectory, "repository/${damaged.file.hash}").exists())
        mFiles.releasePrepared(damaged)
    }

    @Test
        /** 验证群聊图片编辑失效摘要，纯图片不被当作空生成占位删除。 */
    fun groupImageEditInvalidatesSummaryAndPureImageIsNotEmptyPlaceholder() = runBlocking {
        val a = prepared()
        val b = prepared("second")
        val message = mGroup.createUserMessageWithImages(
            sessionId = mGroupId,
            content = "",
            images = listOf(
                MessageImageInput.Prepared(a),
                MessageImageInput.Prepared(b),
            ),
            speakerNameSnapshot = "user",
        )
        // 图片顺序变化也必须失效覆盖摘要，不能只比较正文。
        mGroup.saveSummary(mGroupId, "summary", message.key.messageId)
        val edited = mGroup.editMessageWithImages(
            sessionId = mGroupId,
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
        assertNull(mDatabase.getGroupChatSummaryDao().getLatest(mGroupId))
        val c = prepared("single")
        val single =
            mChat.createUserMessageWithImages(mSessionId, "", listOf(MessageImageInput.Prepared(c)))
        mChat.commitGenerationResult(
            sessionId = mSessionId,
            messageId = single.key.messageId,
            source = ChatMessage.Source.User,
            content = "",
            deleteEmptyPlaceholder = true,
            worldInfoStateJson = "{}",
        )
        assertNotNull(mChat.getMessageById(single.key.messageId))
        assertNotNull(mFiles.getFileEntity(c.file.uuid))
        val page = requireNotNull(mGroup.getGroupChatPageData(sessionId = mGroupId, pageSize = 1))
        assertEquals(1, page.data.messages.size)
        assertEquals(2, page.messageImages.single().images.size)
        mGroup.deleteMessage(message.key.messageId)
        assertNull(mFiles.getFileEntity(a.file.uuid))
    }

    @Test
        /** 验证普通用户消息的非空约束与生成占位例外。 */
    fun textOnlyEntryRejectsEmptyUserMessageButGenerationPlaceholderRemainsAvailable() =
        runBlocking {
            rejected { mChat.createMessage(mSessionId, ChatMessage.Source.User, "") }
            rejected {
                mGroup.createMessage(
                    sessionId = mGroupId,
                    source = GroupChatMessage.Source.User,
                    content = "",
                    speakerCharacterId = null,
                    speakerNameSnapshot = "user",
                )
            }
            assertEquals(0, mChat.getMessageCountBySessionId(mSessionId))
            assertEquals(0, mGroup.getMessageCount(mGroupId))
            // 生成占位允许暂时为空，结束时仍应清除没有正文的占位记录。
            val placeholder = mChat.createGenerationPlaceholder(mSessionId, ChatMessage.Source.User)
            mChat.commitGenerationResult(
                sessionId = mSessionId,
                messageId = placeholder,
                source = ChatMessage.Source.User,
                content = "",
                deleteEmptyPlaceholder = true,
                worldInfoStateJson = "{}",
            )
            assertNull(mChat.getMessageById(placeholder))
        }

    @Test
        /** 验证共享 hash 的并发保存和回收不会破坏仍存在的引用。 */
    fun concurrentSharedHashWritersAndCollectorsKeepRemainingReferences() = runBlocking {
        val survivor = prepared()
        mChat.createUserMessageWithImages(
            mSessionId,
            "",
            listOf(MessageImageInput.Prepared(survivor))
        )
        // 并发创建并删除同内容的附件，保留最早消息对物理文件的引用。
        coroutineScope {
            (0 until 8).map {
                async(Dispatchers.IO) {
                    val draft = prepared()
                    val message = mChat.createUserMessageWithImages(
                        sessionId = mSessionId,
                        content = "",
                        images = listOf(MessageImageInput.Prepared(draft)),
                    )
                    mChat.deleteMessage(message.key.messageId)
                }
            }.awaitAll()
        }
        assertEquals(1, mDatabase.getFileDao().countByHash(survivor.file.hash))
        mFiles.withFileLease(survivor.file.uuid) { file ->
            assertEquals(
                "same original",
                file.readText()
            )
        }
    }
}
