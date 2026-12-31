package me.kafuuneko.rpclient.libs.memory

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSummary
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceEntity
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceFields
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.MessageImageRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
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

/** 使用真实 SQLite 验证隔离、事务回滚、来源清理及历史分支。 */
@RunWith(AndroidJUnit4::class)
class MemoryRepositoryTest {
    private val mContext = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var mDatabase: AppDatabase
    private lateinit var mMemory: MemoryRepository
    private lateinit var mChat: ChatRepository
    private lateinit var mGroupChat: GroupChatRepository
    private var mCharA = 0L
    private var mCharB = 0L
    private var mSession = 0L
    private var mGroup = 0L

    @Before
    fun setup(): Unit = runBlocking {
        // 初始化具有正式外键与人设数据的内存数据库。
        mDatabase = Room.inMemoryDatabaseBuilder(mContext, AppDatabase::class.java)
            .withTestPersonas()
            .allowMainThreadQueries()
            .build()
        mMemory = MemoryRepository(mDatabase)
        val files = FileRepository(mContext, mDatabase)
        val images = MessageImageRepository(mDatabase, files)
        val personas = UserPersonaRepository(mDatabase, files)
        mChat = ChatRepository(
            mAppDatabase = mDatabase,
            mGson = Gson(),
            mImages = images,
            mPersonas = personas,
            mMemory = mMemory,
            mScenes = SceneStateRepository(
                mDatabase,
                AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        mGroupChat = GroupChatRepository(
            mDatabase,
            Gson(),
            images,
            personas,
            mMemory,
            SceneStateRepository(
                mDatabase,
                AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
            )
        )
        // 创建同名角色卡、单聊会话和群聊成员基线数据。
        mCharA = mDatabase.getCharacterDao().insertOrReplace(character("Same name"))
        mCharB = mDatabase.getCharacterDao().insertOrReplace(character("Same name"))
        mSession = mDatabase.getChatSessionDao().insertOrReplace(
            ChatSession(
                characterId = mCharA,
                createTime = 1,
                latestTime = 1,
                lorebookEntrySet = "[]",
                title = "Single",
                userNote = "",
                userPersonaId = 1,
            ),
        )
        mGroup = mDatabase.getGroupChatSessionDao().insertOrReplace(
            GroupChatSession(
                title = "Group",
                createTime = 1,
                latestTime = 1,
                userPersonaId = 1,
            ),
        )
        mDatabase.getGroupChatMemberDao().insertOrReplaceAll(
            listOf(GroupChatMember(mGroup, mCharA, 0), GroupChatMember(mGroup, mCharB, 1)),
        )
    }

    @After
    fun close() = mDatabase.close()

    /** 删除只清理当前绑定的记忆，包含失效条目、私有条目及全部历史证据。 */
    @Test
    fun personaDeletionCoversOnlyCurrentBindings() = runBlocking {
        val personas = UserPersonaRepository(mDatabase, FileRepository(mContext, mDatabase))
        val id = personas.active().id
        val otherId = mDatabase.getUserPersonaDao().insert(UserPersona(name = "Other"))
        val character = MemoryTarget.Character(mCharA)
        val dao = mDatabase.getMemoryDao()
        // 解除绑定后历史仍引用旧人设，该条目和其他人设的条目都应保留。
        val shared = mMemory.save(character, MemoryDraft("Shared", personaId = id))
        mMemory.changeScope(
            target = character,
            ref = shared.ref,
            expectedRevision = 1,
            personaId = null,
            privateId = null,
        )
        val other = mMemory.save(character, MemoryDraft("Other", personaId = otherId))
        val bound = mMemory.save(character, MemoryDraft("Original", personaId = id))
        mMemory.save(
            target = character, draft = MemoryDraft("Revised", personaId = id),
            ref = bound.ref, expectedRevision = 1,
        )
        val local = mMemory.save(
            target = MemoryTarget.Chat(mSession),
            draft = MemoryDraft(body = "Old", status = MemoryStatus.Invalidated, personaId = id),
        )
        val privateEntry = mMemory.save(
            target = MemoryTarget.Group(mGroup),
            draft = MemoryDraft(body = "Private", personaId = id, privateCharacterId = mCharB),
        )
        // 记录真实修订主键，确认删除后没有遗留证据，也没有影响其他人设。
        val preview = requireNotNull(personas.previewDeletion(id))
        val expected = listOf(bound.ref.id, local.ref.id, privateEntry.ref.id)
        assertEquals(expected, preview.memories.map { it.id })
        assertEquals(listOf("Character", "Chat", "Group"), preview.memories.map { it.scope })
        val revisions = expected.flatMap { dao.revisions(it) }
        assertEquals(4, revisions.size)
        assertTrue(revisions.all { dao.sources(it.id).isNotEmpty() })
        assertTrue(personas.delete(preview))
        assertFalse(personas.delete(preview))
        assertEquals(otherId, personas.active().id)
        assertTrue(expected.all { dao.get(it) == null && dao.revisions(it).isEmpty() })
        assertTrue(revisions.all { dao.sources(it.id).isEmpty() })
        assertEquals(2, dao.revisions(shared.ref.id).size)
        assertEquals(otherId, dao.get(other.ref.id)?.fields?.personaId)
    }

    /** 打开确认框后新增、修改或等量替换记忆均须重新确认，活动运行也应阻止提交。 */
    @Test
    fun stalePersonaDeletionCannotDetachChatsOrEraseMemories() = runBlocking {
        val personas = UserPersonaRepository(mDatabase, FileRepository(mContext, mDatabase))
        val id = personas.active().id
        val target = MemoryTarget.Chat(mSession)
        val draft = MemoryDraft("Original", personaId = id)
        suspend fun preview() = requireNotNull(personas.previewDeletion(id))
        // 空快照不得授权后续写入，数量相同也要逐个核对主键及修订号。
        val empty = preview()
        val original = mMemory.save(target, draft)
        assertFalse(personas.delete(empty))
        val beforeEdit = preview()
        mMemory.save(
            target = target,
            draft = draft.copy(body = "Edited"),
            ref = original.ref,
            expectedRevision = 1
        )
        assertFalse(personas.delete(beforeEdit))
        mMemory.delete(target = target, ref = original.ref, expectedRevision = 2)
        val replacement = mMemory.save(target, draft)
        assertFalse(personas.delete(beforeEdit))

        // 预览后默认指针变化或新任务占用时，不能提交任何解绑或删除。
        val latest = preview()
        personas.create("Other")
        assertFalse(personas.delete(latest))
        personas.select(id)
        val ready = preview()
        val conversation = ConversationRef.Single(mSession)
        val runs = AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
        runs.setEnabled(conversation = conversation, enabled = true)
        runs.start(conversation = conversation, characterId = mCharA, personaId = id)
        assertFalse(personas.delete(ready))
        assertEquals(id, personas.active().id)
        assertEquals(id, mChat.getSessionById(mSession)?.userPersonaId)
        assertEquals(id, mGroupChat.getSessionById(mGroup)?.userPersonaId)
        assertNotNull(mDatabase.getMemoryDao().get(replacement.ref.id))
    }

    /** 删除最后一个人设时生成全新默认人设，不继承旧人设记忆，同时保留通用记忆。 */
    @Test
    fun deletingLastPersonaCreatesFreshDefaultWithoutInheritingMemories() = runBlocking {
        val personas = UserPersonaRepository(mDatabase, FileRepository(mContext, mDatabase))
        val dao = mDatabase.getMemoryDao()
        val id = personas.active().id
        val characterTarget = MemoryTarget.Character(mCharA)
        val chatTarget = MemoryTarget.Chat(mSession)
        // 写入两条绑定当前人设的记忆与一条通用记忆，核对最后一个人设的预览结果。
        val boundCharacter =
            mMemory.save(characterTarget, MemoryDraft("Secret bond", personaId = id))
        val boundChat = mMemory.save(chatTarget, MemoryDraft("Private promise", personaId = id))
        val shared = mMemory.save(characterTarget, MemoryDraft("Shared lore", personaId = null))
        val preview = requireNotNull(personas.previewDeletion(id))
        assertTrue(preview.wasDefault)
        assertNull(preview.replacementId)
        assertEquals(
            listOf(boundCharacter.ref.id, boundChat.ref.id),
            preview.memories.map { it.id })

        // 删除唯一人设后必须新建默认人设，级联清理绑定记忆并保证新人设不会召回旧记忆。
        val revisions = preview.memories.flatMap { dao.revisions(it.id) }
        assertTrue(personas.delete(preview))
        val fresh = personas.active()
        assertNotEquals(id, fresh.id)
        assertNull(dao.get(boundCharacter.ref.id))
        assertNull(dao.get(boundChat.ref.id))
        assertTrue(revisions.all { dao.sources(it.id).isEmpty() })
        assertNotNull(dao.get(shared.ref.id))
        assertTrue(dao.personaMemoryVersions(fresh.id).isEmpty())
    }

    /** 同名角色、不同会话范围、人设和局部覆盖均按真实身份隔离。 */
    @Test
    fun ownerPersonaAndLocalOverrideIsolation() = runBlocking {
        // 三种范围在 memories 表中分配不同主键，跨范围删除即使指定真实主键也必须失败。
        val common = mMemory.save(MemoryTarget.Character(mCharA), MemoryDraft("tea", pinned = true))
        val local = mMemory.save(MemoryTarget.Chat(mSession), MemoryDraft("local"))
        val private = mMemory.save(
            MemoryTarget.Group(mGroup),
            MemoryDraft("private", privateCharacterId = mCharB),
        )
        assertNotEquals(common.ref.id, local.ref.id)
        assertNotEquals(common.ref.id, private.ref.id)
        assertTrue(
            runCatching { mMemory.delete(MemoryTarget.Chat(mSession), common.ref, 1) }.isFailure,
        )
        // 验证不同人设、不同角色与错误受众的读取和写入隔离。
        val secondPersona = mDatabase.getUserPersonaDao().insert(UserPersona(name = "Other"))
        mMemory.save(
            MemoryTarget.Character(mCharA),
            MemoryDraft("other identity", personaId = secondPersona),
        )
        mMemory.save(MemoryTarget.Character(mCharB), MemoryDraft("other character"))
        assertEquals(
            listOf("tea"),
            mMemory.inherited(MemoryTarget.Chat(mSession), mCharA, 1)
                .map { it.fields.content.body },
        )
        assertTrue(mMemory.inherited(MemoryTarget.Chat(mSession), mCharB, 1).isEmpty())
        assertTrue(
            runCatching {
                mMemory.save(
                    MemoryTarget.Chat(mSession),
                    MemoryDraft("wrong persona", personaId = secondPersona),
                )
            }.isFailure,
        )
        assertTrue(
            runCatching {
                mMemory.save(
                    MemoryTarget.Chat(mSession),
                    MemoryDraft("wrong reader", privateCharacterId = mCharB),
                )
            }.isFailure,
        )
        // 验证群聊局部覆盖仅屏蔽当前群的对应角色继承，不影响单聊和角色目录计数。
        mMemory.save(
            MemoryTarget.Group(mGroup),
            MemoryDraft(
                body = "local tea",
                privateCharacterId = mCharA,
                overrideCharacterMemoryId = common.ref.id,
            ),
        )
        assertTrue(mMemory.inherited(MemoryTarget.Group(mGroup), mCharA, 1).isEmpty())
        assertEquals(
            listOf("tea"),
            mMemory.inherited(MemoryTarget.Chat(mSession), mCharA, 1)
                .map { it.fields.content.body },
        )
        // 关闭自动召回时自动预注入应为空，但工具主动读取仍可见；关闭继承且开启自动召回时仅返回本地事实。
        val chat = MemoryTarget.Chat(mSession)
        val group = MemoryTarget.Group(mGroup)
        mMemory.updateSettings(chat, inherit = true, recall = false)
        assertTrue(mMemory.recallCandidates(chat, mCharA, 1, requireAutoRecall = true).isEmpty())
        assertTrue(
            mMemory.recallCandidates(chat, mCharA, 1, requireAutoRecall = false).isNotEmpty()
        )
        mMemory.updateSettings(chat, inherit = false, recall = true)
        assertEquals(
            listOf(local.ref),
            mMemory.recallCandidates(chat, mCharA, 1, requireAutoRecall = true).map { it.ref })
        mMemory.updateSettings(group, inherit = true, recall = true)
        assertEquals(
            listOf("local tea"),
            mMemory.recallCandidates(group, mCharA, 1, requireAutoRecall = true)
                .map { it.fields.content.body })
        assertEquals(
            listOf(1, 2),
            mMemory.observeCharacters().first().map { it.memoryCount }.sorted(),
        )
    }

    /** 同一条消息多次提取保留最长摘录；恢复时改写了原文，只撤回受影响来源。 */
    @Test
    fun multipleExcerptsMergeAndEditedBackupDisputesOnlyDependentMemory() = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val messageId = message("near the old bridge")
        val source = MemorySourceFields(
            revisionId = 0, sourceKind = "ChatMessage", confidence = "Observed",
            sourceKey = "single/$mSession/$messageId", chatMessageId = messageId,
            fingerprint = MemoryRestoreValidator.fingerprint("near the old bridge"),
            quote = "bridge", rangeStart = 13, rangeEnd = 19, createdAt = 1,
        )
        // 更新同一条事实时再次引用同一消息，新修订按来源合并摘录。
        val fact = MemoryDraft("at the bridge")
        val entry = mMemory.saveAgent(target, fact, null, 0, listOf(source))
        val longer = source.copy(quote = "old bridge", rangeStart = 9)
        mMemory.saveAgent(target, fact, entry.ref, 1, listOf(longer))
        val independent = mMemory.save(target, MemoryDraft("safe"))
        assertEquals(
            "old bridge",
            mMemory.history(target, entry.ref).first().sources.single().quote
        )
        // 模拟 v3 归档手工修改正文，手动记忆和消息本身仍可使用。
        val db = mDatabase.openHelper.writableDatabase
        db.execSQL("UPDATE chat_messages SET content = 'at home' WHERE id = ?", arrayOf(messageId))
        var changed = 0
        MemoryRestoreValidator.validate(db) { changed = it }
        assertEquals(2, changed)
        val revisions = mMemory.history(target, entry.ref)
        assertTrue(revisions.all { !it.sources.single().valid })
        assertEquals("Disputed", revisions.first().fields.content.status)
        assertEquals(
            "Active",
            mMemory.history(target, independent.ref).single().fields.content.status
        )
    }

    /** 人工编辑保留冲突异常，工具提交则以空值处理已失效的来源。 */
    @Test
    fun promotionConflictsRespectTheCallerTransaction() = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val entry = mMemory.save(target, MemoryDraft("original"))
        suspend fun assertConflict(revision: Long) {
            assertNull(mMemory.tryPromote(target, entry.ref, revision, mCharA))
            val failure = runCatching { mMemory.promote(target, entry.ref, revision, mCharA) }
            assertTrue(failure.exceptionOrNull() is MemoryConflictException)
        }

        // 依次覆盖过期版本、重复提升和已被删除的原条目。
        assertConflict(2)
        mMemory.promote(target, entry.ref, 1, mCharA)
        assertConflict(1)
        mMemory.delete(target, entry.ref, 1)
        assertConflict(1)
    }

    /** 并发版本及证据插入失败都不能推进主表或留下半个修订。 */
    @Test
    fun compareAndSetAndEvidenceFailureAreAtomic() = runBlocking {
        // 先验证过期版本号触发冲突异常。
        val target = MemoryTarget.Character(mCharA)
        val first = mMemory.save(target, MemoryDraft("original"))
        val saved = mMemory.save(target, MemoryDraft("updated"), first.ref, 1)
        assertTrue(
            runCatching {
                mMemory.save(target, MemoryDraft("stale"), first.ref, 1)
            }.exceptionOrNull() is MemoryConflictException,
        )
        // 注入证据表写入失败触发器，确认主表快照与修订表整体回滚。
        mDatabase.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_memory_evidence BEFORE INSERT ON memory_sources BEGIN SELECT RAISE(ABORT, 'fixture'); END",
        )
        assertTrue(
            runCatching {
                mMemory.save(target, MemoryDraft("must rollback"), saved.ref, 2)
            }.isFailure,
        )
        assertEquals(
            "updated",
            mDatabase.getMemoryDao().get(first.ref.id)?.fields?.content?.body,
        )
        assertEquals(listOf(2L, 1L), mMemory.history(target, first.ref).map { it.fields.revision })
    }

    /** 删除中间楼层只清除失据正文，保留同一受众的独立历史及覆盖关系。 */
    @Test
    fun deletingMiddleMessageRetainsInactiveManualHistory() = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val base = mMemory.save(MemoryTarget.Character(mCharA), MemoryDraft("General"))
        val boundary = message("before")
        val original = mMemory.save(
            target, MemoryDraft(
                "Manual", kind = MemoryKind.clue, importance = 71, pinned = true,
                personaId = 1, overrideCharacterMemoryId = base.ref.id
            )
        )
        val floor = message("changed")
        val evidence = listOf(chatEvidence(floor, "changed"))
        mMemory.saveAgent(
            target, MemoryDraft("Derived", personaId = 1, overrideCharacterMemoryId = base.ref.id),
            original.ref, 1, evidence, floor
        )
        val only = mMemory.saveAgent(target, MemoryDraft("Only"), null, 0, evidence, floor)
        message("later")

        // 同楼仅有消息依据的事实删除，有独立来源的旧版保留且不参与召回。
        mChat.deleteMessage(floor)
        assertNull(mDatabase.getMemoryDao().get(only.ref.id))
        val history = mMemory.history(target, original.ref)
        assertEquals(listOf(3L, 1L), history.map { it.fields.revision })
        val head = history.first()
        assertEquals(
            original.fields.content.copy(status = MemoryStatus.Invalidated.name),
            head.fields.content
        )
        assertEquals(boundary, head.effectiveAfterMessageId)
        assertEquals(base.fields.uuid, head.fields.overrideCharacterMemoryUuid)
        assertEquals("UserEdit", head.fields.origin)
        assertTrue(head.sources.single().valid)
        assertTrue(mMemory.recallCandidates(target, mCharA, 1).none { it.ref == original.ref })
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
        assertFalse(mMemory.exportPackage(target).contains("Derived"))
    }

    /** 切换人设或私有读者后，删除当前唯一证据不能把旧读者正文发布到新范围。 */
    @Test
    fun deletingMiddleMessageNeverRestoresAcrossAudiences() = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val floor = message("changed")
        for (privateId in listOf(null, mCharA)) {
            val original =
                mMemory.save(target, MemoryDraft("Private history", privateCharacterId = privateId))
            mMemory.saveAgent(
                target, MemoryDraft("Derived", privateCharacterId = privateId),
                original.ref, 1, listOf(chatEvidence(floor, "changed")), floor
            )
            // 分别仅改变人设或仅改变私有受众，使旧版只有一个字段不匹配。
            mMemory.changeScope(
                target,
                original.ref,
                2,
                personaId = if (privateId == null) 1L else null,
                privateId = null
            )
        }
        message("later")
        mChat.deleteMessage(floor)
        assertTrue(mMemory.observeEntries(target).first().isEmpty())
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 删除末楼仍执行原有楼层回滚，独立旧版可恢复为生效状态。 */
    @Test
    fun deletingLastMessageStillRollsBackToActiveHistory() = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val original = mMemory.save(target, MemoryDraft("Original"))
        val floor = message("changed")
        mMemory.saveAgent(
            target, MemoryDraft("Derived"), original.ref, 1,
            listOf(chatEvidence(floor, "changed")), floor
        )
        mChat.deleteMessage(floor)
        assertEquals(
            original.fields.content,
            mMemory.history(target, original.ref).first().fields.content
        )
        assertEquals(original.ref, mMemory.recallCandidates(target, mCharA, 1).single().ref)
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 元数据不会生成独立确认；真正确认后的跨会话事实在删除来源时仍可保留。 */
    @Test
    fun hardDeleteScrubsDerivedHistoryButPreservesUserConfirmedBody() = runBlocking {
        // 仅修改置顶不生成用户确认证据，显式 confirm 后追加独立证据。
        val messageId = message("tea evidence")
        val derived = derived(messageId, "tea evidence")
        val pinned = mMemory.save(
            derived.target,
            MemoryDraft("tea evidence", pinned = true),
            derived.ref,
            1,
        )
        assertEquals(
            listOf("ChatMessage"),
            mMemory.history(pinned.target, pinned.ref).first().sources.map { it.sourceKind },
        )
        val confirmed = derived(messageId, "confirmed evidence")
        mMemory.confirm(confirmed.target, confirmed.ref, 1)
        // 硬删除原消息后，无独立确认的条目被物理清理，已确认条目仅保留用户确认修订。
        mChat.deleteMessage(messageId)
        assertNull(mDatabase.getMemoryDao().get(derived.ref.id))
        assertNotNull(mDatabase.getMemoryDao().get(confirmed.ref.id))
        val history = mMemory.history(confirmed.target, confirmed.ref)
        assertEquals(1, history.size)
        assertEquals(listOf("UserEdit"), history.single().sources.map { it.sourceKind })
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 编辑撤回唯一来源会失效当前事实，重生成也必须排除目标作为唯一证据。 */
    @Test
    fun sourceEditsInvalidateAndRegenerationExcludesUniqueEvidence() = runBlocking {
        // 重生成排除目标消息作为唯一来源时不可召回，编辑消息后条目变为失效并清空摘录。
        val messageId = message("old source")
        val derived = derived(messageId, "old fact")
        assertTrue(mMemory.inherited(MemoryTarget.Chat(mSession), mCharA, 1, messageId).isEmpty())
        mChat.updateMessageContent(messageId, "new source")
        assertEquals(
            "Invalidated",
            mDatabase.getMemoryDao().get(derived.ref.id)?.fields?.content?.status,
        )
        assertTrue(mMemory.inherited(MemoryTarget.Chat(mSession), mCharA, 1).isEmpty())
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
        // 后续硬删除被编辑过的消息时，保留的外键关系仍可触发物理清理。
        val source = mMemory.history(derived.target, derived.ref).first().sources.single()
        assertFalse(source.valid)
        assertEquals("", source.quote)
        mChat.deleteMessage(messageId)
        assertNull(mDatabase.getMemoryDao().get(derived.ref.id))
    }

    /** 连续修订的记忆在先后编辑两版来源后，回滚应失效旧版并保持记忆包可导出。 */
    @Test
    fun rollbackFloorInvalidatesRestoredRevisionWhenEarlierEvidenceWasRevoked() = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val firstMessageId = message("first fact evidence")
        val secondMessageId = message("second fact evidence")
        val firstSource = MemorySourceFields(
            revisionId = 0,
            sourceKind = "ChatMessage",
            confidence = "Observed",
            sourceKey = "single/$mSession/$firstMessageId",
            chatMessageId = firstMessageId,
            fingerprint = MemoryRestoreValidator.fingerprint("first fact evidence"),
            quote = "first fact evidence",
            createdAt = 1,
        )
        val secondSource = MemorySourceFields(
            revisionId = 0,
            sourceKind = "ChatMessage",
            confidence = "Observed",
            sourceKey = "single/$mSession/$secondMessageId",
            chatMessageId = secondMessageId,
            fingerprint = MemoryRestoreValidator.fingerprint("second fact evidence"),
            quote = "second fact evidence",
            createdAt = 2,
        )
        // 连续两次通过 Agent 在对应楼层写入并修订同一记忆。
        val created = mMemory.saveAgent(
            target = target,
            draft = MemoryDraft("fact v1"),
            ref = null,
            expectedRevision = 0,
            evidence = listOf(firstSource),
            floorMessageId = firstMessageId,
        )
        mMemory.saveAgent(
            target = target,
            draft = MemoryDraft("fact v2"),
            ref = created.ref,
            expectedRevision = 1,
            evidence = listOf(secondSource),
            floorMessageId = secondMessageId,
        )
        assertTrue(mMemory.exportPackage(target).isNotBlank())

        suspend fun isFactRecalled() = mMemory.recallCandidates(
            target = target,
            speakerId = mCharA,
            personaId = 1,
            requireAutoRecall = true,
        ).any { it.ref == created.ref }

        // 较早的来源被编辑后，当前版本仍有独立证据，应继续参与召回。
        mChat.updateMessageContent(firstMessageId, "edited first message")
        assertTrue(isFactRecalled())
        assertTrue(mMemory.exportPackage(target).isNotBlank())

        // 编辑尾楼触发回滚，恢复的版本已无有效证据，应退出召回且不影响导出。
        mChat.updateMessageContent(secondMessageId, "edited second message")
        assertEquals(
            "Invalidated",
            mDatabase.getMemoryDao().get(created.ref.id)?.fields?.content?.status,
        )
        assertTrue(mMemory.exportPackage(target).isNotBlank())
        assertFalse(isFactRecalled())
    }

    /** 角色范围不混入会话备份，移出成员只级联当前群的私有记录。 */
    @Test
    fun memberRemovalPreservesSharedAndOtherScopes() = runBlocking {
        // 创建群共享、群私有和角色通用三条记录，更新静音与排序不得触发级联删除。
        val shared = mMemory.save(MemoryTarget.Group(mGroup), MemoryDraft("shared"))
        val private = mMemory.save(
            MemoryTarget.Group(mGroup),
            MemoryDraft("private", privateCharacterId = mCharA),
        )
        val other = mMemory.save(MemoryTarget.Character(mCharA), MemoryDraft("common"))
        mDatabase.getGroupChatMemberDao().updateMuted(mGroup, mCharA, true)
        mDatabase.getGroupChatMemberDao().updateSortOrder(mGroup, mCharA, 9)
        assertNotNull(mDatabase.getMemoryDao().get(private.ref.id))
        // 移除成员只级联当前群该成员私有记录，保留群共享和角色通用记忆。
        mDatabase.getGroupChatMemberDao().deleteMember(mGroup, mCharA)
        assertNull(mDatabase.getMemoryDao().get(private.ref.id))
        assertNotNull(mDatabase.getMemoryDao().get(shared.ref.id))
        assertNotNull(mDatabase.getMemoryDao().get(other.ref.id))
        mDatabase.getGroupChatMemberDao().insertOrIgnore(GroupChatMember(mGroup, mCharA, 0))
        assertEquals(1, mDatabase.getMemoryDao().list(MemoryTarget.Group(mGroup).ownerKey).size)
    }

    /** 已提升的消息与摘要证据离群后成为快照，全部历史及便携包仍通过恢复校验。 */
    @Test
    fun promotedGroupEvidenceSurvivesMemberRemovalAndRestoreValidation() = runBlocking {
        allowGroupMemberRemoval()
        // 使用真实消息、摘要证据提升，避免用户独立确认掩盖失去成员资格的问题。
        val messageId = groupMessage("message evidence")
        val summaryId = mDatabase.getGroupChatSummaryDao().insertOrReplace(
            GroupChatSummary(
                sessionId = mGroup,
                createTime = 1,
                content = "summary evidence",
                coveredMessageId = messageId
            ),
        )
        val messageMemory = groupDerived("GroupMessage", messageId)
        val summaryMemory = groupDerived("GroupSummary", summaryId, privateId = mCharA)
        val promotedMessage = mMemory.promote(messageMemory.target, messageMemory.ref, 1, mCharA)
        val promotedSummary = mMemory.promote(summaryMemory.target, summaryMemory.ref, 1, mCharA)
        mMemory.save(
            promotedMessage.target,
            MemoryDraft(promotedMessage.fields.content.body, pinned = true),
            promotedMessage.ref,
            1
        )
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)

        // 走真实移除入口后群消息仍在，角色记忆的当前和历史来源都应独立于成员表。
        mGroupChat.removeMember(mGroup, mCharA, expectedMemoryCount = 1)
        assertNull(mDatabase.getMemoryDao().get(summaryMemory.ref.id))
        assertNotNull(mDatabase.getGroupChatMessageDao().getMessageById(messageId))
        assertNotNull(mDatabase.getGroupChatSummaryDao().getById(summaryId))
        assertEquals(2, mMemory.history(promotedMessage.target, promotedMessage.ref).size)
        listOf(
            promotedMessage to "message evidence",
            promotedSummary to "summary evidence"
        ).forEach { (entry, quote) ->
            mMemory.history(entry.target, entry.ref).forEach { revision ->
                val source = revision.sources.single()
                assertEquals("PromotedSnapshot", source.sourceKind)
                assertNull(source.groupMessageId)
                assertNull(source.groupSummaryId)
                assertEquals(quote, source.quote)
                assertEquals(MemoryRestoreValidator.fingerprint(quote), source.fingerprint)
                assertTrue(source.originRef.startsWith("Group/$mGroup/"))
            }
        }
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)

        // 便携导出与重新导入保留快照来源类型，不把旧消息 ID 绑定到本机新证据。
        val exported = MemoryPackageCodec.decode(mMemory.exportPackage(promotedMessage.target))
        mMemory.delete(promotedMessage.target, promotedMessage.ref, 2)
        mMemory.delete(promotedSummary.target, promotedSummary.ref, 1)
        assertEquals(
            2,
            mMemory.importPackage(MemoryTarget.Character(mCharB), exported, emptyMap(), emptyMap())
        )
        mDatabase.getMemoryDao().list(MemoryTarget.Character(mCharB).ownerKey).forEach { entry ->
            val history = mMemory.history(
                MemoryTarget.Character(mCharB),
                MemoryRef(MemoryTable.Character, entry.id)
            )
            assertTrue(history.flatMap { it.sources }.all { it.sourceKind == "PromotedSnapshot" })
        }
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 重生成时仅截断本群的证据，其他群后来提升给同一角色的事实仍可召回。 */
    @Test
    fun regenerationOnlyExcludesEvidenceFromTheCurrentGroup() = runBlocking {
        val target = MemoryTarget.Group(mGroup)
        mMemory.updateSettings(target, inherit = true, recall = true)
        val floor = groupMessage("current")
        val local = groupDerived("GroupMessage", floor)

        // 另一群的消息主键更大，但不在当前会话的截断范围内。
        val otherGroup = mDatabase.getGroupChatSessionDao().insertOrReplace(
            GroupChatSession(title = "Other", createTime = 1, latestTime = 1, userPersonaId = 1),
        )
        mDatabase.getGroupChatMemberDao().insertOrReplaceAll(
            listOf(GroupChatMember(otherGroup, mCharA, 0), GroupChatMember(otherGroup, mCharB, 1)),
        )
        val source = groupDerived("GroupMessage", groupMessage("other", otherGroup))
        val promoted = mMemory.promote(source.target, source.ref, 1, mCharA)
        // 同时验证本群证据仍会排除，防止放宽过滤时泄漏重生成前的内容。
        val before = mMemory.recallCandidates(target, mCharA, 1, requireAutoRecall = true)
        assertTrue(before.any { it.ref == local.ref })
        val regenerated = mMemory.recallCandidates(
            target = target, speakerId = mCharA, personaId = 1,
            excludedMessageId = floor, requireAutoRecall = true,
        )
        assertEquals(listOf(promoted.ref), regenerated.map { it.ref })
    }

    /** 移出成员只冻结该角色引用本群的证据，其他角色和其他群的实时来源保持有效。 */
    @Test
    fun memberRemovalSnapshotsOnlyDepartingCharactersGroupEvidence() = runBlocking {
        allowGroupMemberRemoval()
        val messageId = groupMessage("current group")
        val source = groupDerived("GroupMessage", messageId)
        val departing = mMemory.promote(source.target, source.ref, 1, mCharA)
        val remaining = mMemory.promote(source.target, source.ref, 1, mCharB)
        // 同一角色在另一个群的证据仍须保留实时消息关联。
        val otherGroup = mDatabase.getGroupChatSessionDao().insertOrReplace(
            GroupChatSession(title = "Other", createTime = 1, latestTime = 1, userPersonaId = 1),
        )
        mDatabase.getGroupChatMemberDao().insertOrReplaceAll(
            listOf(GroupChatMember(otherGroup, mCharA, 0), GroupChatMember(otherGroup, mCharB, 1)),
        )
        val otherMessageId = groupMessage("other group", otherGroup)
        val otherSource = groupDerived("GroupMessage", otherMessageId)
        val other = mMemory.promote(otherSource.target, otherSource.ref, 1, mCharA)
        mGroupChat.removeMember(mGroup, mCharA)
        assertEquals(
            "PromotedSnapshot",
            mMemory.history(departing.target, departing.ref).single().sources.single().sourceKind
        )
        assertEquals(
            messageId,
            mMemory.history(remaining.target, remaining.ref)
                .single().sources.single().groupMessageId
        )
        assertEquals(
            otherMessageId,
            mMemory.history(other.target, other.ref).single().sources.single().groupMessageId
        )
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 成员删除失败时证据快照也必须回滚，不能留下半次离群操作。 */
    @Test
    fun memberRemovalRollsBackEvidenceSnapshotsOnFailure() = runBlocking {
        allowGroupMemberRemoval()
        val source = groupDerived("GroupMessage", groupMessage("evidence"))
        val promoted = mMemory.promote(source.target, source.ref, 1, mCharA)
        val before = mMemory.history(promoted.target, promoted.ref).single().sources
        // 在证据冻结后的成员删除阶段注入失败，验证整个外层事务的回滚边界。
        mDatabase.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_member_removal BEFORE DELETE ON group_chat_members WHEN OLD.sessionId = $mGroup AND OLD.characterId = $mCharA BEGIN SELECT RAISE(ABORT, 'fixture'); END",
        )
        assertTrue(runCatching { mGroupChat.removeMember(mGroup, mCharA) }.isFailure)
        assertTrue(
            mDatabase.getGroupChatMemberDao().getMembers(mGroup).any { it.characterId == mCharA })
        assertEquals(before, mMemory.history(promoted.target, promoted.ref).single().sources)
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 较早分支按真实消息前缀选择旧正文和旧可见范围，不能复制未来修订。 */
    @Test
    fun branchesUseRevisionAtCopiedBoundaryAndPreserveScopeSnapshot() = runBlocking {
        // 在较早消息后追加未来消息与范围变更，再从第一条消息创建会话分支。
        val firstMessage = message("first")
        val target = MemoryTarget.Chat(mSession)
        val original = mMemory.save(target, MemoryDraft("early fact"))
        message("future")
        val changed = mMemory.save(target, MemoryDraft("future fact"), original.ref, 1)
        mMemory.changeScope(target, changed.ref, 2, 1, mCharA)
        mMemory.save(target, MemoryDraft("future only"))
        val branch = mChat.createBranchSession(mSession, firstMessage, "Earlier")
        // 验证新分支仅保留分支点时的旧正文与原始不限人设/共享范围。
        val copied = mDatabase.getMemoryDao().list(MemoryTarget.Chat(branch).ownerKey)
        assertEquals(listOf("early fact"), copied.map { it.fields.content.body })
        assertNull(copied.single().fields.personaId)
        assertNull(copied.single().privateCharacterId)
        assertEquals(1L, copied.single().fields.currentRevision)
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    @Test
    fun lateSummaryIdRemapsEvidenceWithoutExpandingBranchBoundary(): Unit = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val conversation = ConversationRef.Single(mSession)
        val runs = AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
        val scenes = SceneStateRepository(mDatabase, runs)
        val first = message("first scene")
        val future = message("future scene")
        mChat.saveSummary(mSession, "early summary", first)
        val summary = requireNotNull(mChat.getLatestSummary(mSession))
        assertTrue(summary.id > future)
        // 摘要晚于未来楼层创建，但可作为分支点前已生效事实的独立来源。
        val initial = mMemory.saveAgent(
            target, MemoryDraft("early fact"), null, 0,
            listOf(chatEvidence(summary.id, summary.content, "ChatSummary")), floorMessageId = first
        )
        mMemory.saveAgent(
            target,
            MemoryDraft("future fact"),
            initial.ref,
            1,
            listOf(chatEvidence(future, "future scene"))
        )
        mDatabase.withTransaction {
            runs.ensureConversationState(conversation)
            scenes.applyAgentProposal(
                conversation,
                0,
                listOf(SceneStateChange(listOf("location"), JsonPrimitive("early"))),
                first
            )
            scenes.applyAgentProposal(
                conversation,
                1,
                listOf(SceneStateChange(listOf("location"), JsonPrimitive("future"))),
                future
            )
        }
        val branch = mChat.createBranchSession(mSession, first, "Early branch")
        val branchTarget = MemoryTarget.Chat(branch)
        val copied = mMemory.observeEntries(branchTarget).first().single()
        assertEquals("early fact", copied.fields.content.body)
        assertEquals(
            mChat.getLatestSummary(branch)?.id,
            mMemory.history(branchTarget, copied.ref).single().sources.single().chatMessageId
        )
        assertEquals(
            """{"location":"early"}""",
            scenes.get(ConversationRef.Single(branch)).stateJson
        )
    }

    @Test
    fun rollingBackAnotherEarlierFloorStillRemovesRestoredAgentRevision(): Unit = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val initial = mMemory.save(target, MemoryDraft("confirmed"))
        val first = message("first")
        mMemory.saveAgent(
            target,
            MemoryDraft("first fact"),
            initial.ref,
            1,
            listOf(chatEvidence(first, "first"))
        )
        val second = message("second")
        mMemory.saveAgent(
            target,
            MemoryDraft("second fact"),
            initial.ref,
            2,
            listOf(chatEvidence(second, "second"))
        )
        // 第二次截断要能够删除第一次回滚所恢复的 Agent 修订，同时保留玩家确认的旧版。
        mDatabase.withTransaction { mMemory.rollbackFloor(target, second) }
        assertEquals("first fact", mMemory.history(target, initial.ref).first().fields.content.body)
        mDatabase.withTransaction { mMemory.rollbackFloor(target, first, truncate = true) }
        val history = mMemory.history(target, initial.ref)
        assertEquals("confirmed", history.first().fields.content.body)
        assertTrue(history.all { it.fields.origin == "UserEdit" })
    }

    private fun chatEvidence(id: Long, body: String, kind: String = "ChatMessage") =
        MemorySourceFields(
            revisionId = 0,
            sourceKind = kind,
            confidence = "Observed",
            sourceKey = "single/$mSession/$id",
            chatMessageId = id,
            fingerprint = MemoryRestoreValidator.fingerprint(body),
            quote = body,
            createdAt = 1,
        )

    /** 导出仅附带当前条目及历史修订引用的人设，避免泄露其他角色的身份。 */
    @Test
    fun exportPackageIncludesOnlyCurrentAndHistoricalPersonas() = runBlocking {
        // 其他角色持有私密人设时，不限人设的记忆包仍应省略全部人设名称与 ID。
        val unrelatedPersona = mDatabase.getUserPersonaDao().insert(UserPersona(name = "Unrelated"))
        mMemory.save(
            MemoryTarget.Character(mCharB),
            MemoryDraft("private fact", personaId = unrelatedPersona),
        )
        val target = MemoryTarget.Character(mCharA)
        mMemory.save(target, MemoryDraft("shared fact"))
        assertTrue(MemoryPackageCodec.decode(mMemory.exportPackage(target)).personas.isEmpty())

        // 更换人设后保留历史人设的名称，既支持显式导入映射，也排除未引用身份。
        val historicalPersona =
            mDatabase.getUserPersonaDao().insert(UserPersona(name = "Historical"))
        val currentPersona = mDatabase.getUserPersonaDao().insert(UserPersona(name = "Current"))
        val scoped =
            mMemory.save(target, MemoryDraft("personal fact", personaId = historicalPersona))
        mMemory.changeScope(target, scoped.ref, 1, currentPersona, null)
        val exported = MemoryPackageCodec.decode(mMemory.exportPackage(target))
        assertEquals(
            mapOf(historicalPersona to "Historical", currentPersona to "Current"),
            exported.personas,
        )
    }

    /** 外部 Agent 修订在本机从导入楼层生效，但不属于该楼层的生成结果。 */
    @Test
    fun editingImportBoundaryPreservesImportedAgentMemory(): Unit = runBlocking {
        val target = MemoryTarget.Chat(mSession)
        val source = message("old message")
        val entry = mMemory.saveAgent(
            target,
            MemoryDraft("imported fact"),
            null,
            0,
            listOf(chatEvidence(source, "old message")),
        )
        val exported = MemoryPackageCodec.decode(mMemory.exportPackage(target))
        mMemory.delete(target, entry.ref, 1)

        // 模拟在另一条无关消息后导入，再编辑这条本机消息。
        val boundary = message("unrelated")
        mMemory.importPackage(target, exported, emptyMap(), emptyMap())
        mChat.updateMessageContent(boundary, "unrelated edit")
        val restored = mDatabase.getMemoryDao().list(target.ownerKey).single()
        assertEquals("imported fact", restored.fields.content.body)
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 单聊中途导入的全部修订只从导入边界生效，较早分支不能看到它们。 */
    @Test
    fun importedChatHistoryStartsAtImportBoundary() = runBlocking {
        // 便携包包含多版历史，原始消息边界不能决定本机会话中的生效时间。
        val target = MemoryTarget.Chat(mSession)
        val entry = mMemory.save(target, MemoryDraft("old imported fact"))
        mMemory.save(target, MemoryDraft("current imported fact"), entry.ref, 1)
        val exported = MemoryPackageCodec.decode(mMemory.exportPackage(target))
        mMemory.delete(target, entry.ref, 2)
        val firstMessage = message("early")
        val importBoundary = message("current")
        assertEquals(1, mMemory.importPackage(target, exported, emptyMap(), emptyMap()))
        val imported = mDatabase.getMemoryDao().list(MemoryTarget.Chat(mSession).ownerKey).single()
        assertEquals(
            listOf(importBoundary, importBoundary),
            mMemory.history(target, MemoryRef(MemoryTable.Chat, imported.id))
                .map { it.effectiveAfterMessageId },
        )

        // 从导入前的消息分支时不带入记忆，从导入边界分支时保留最新正文。
        val earlyBranch = mChat.createBranchSession(mSession, firstMessage, "Earlier")
        assertTrue(mDatabase.getMemoryDao().list(MemoryTarget.Chat(earlyBranch).ownerKey).isEmpty())
        val currentBranch = mChat.createBranchSession(mSession, importBoundary, "Current")
        assertEquals(
            listOf("current imported fact"),
            mDatabase.getMemoryDao().list(MemoryTarget.Chat(currentBranch).ownerKey)
                .map { it.fields.content.body },
        )
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 群聊导入同样使用本机消息边界，不能把外部历史复制到更早的群聊分支。 */
    @Test
    fun importedGroupHistoryStartsAtImportBoundary() = runBlocking {
        // 群聊便携包保留完整历史，但所有版本都应从本次导入时才开始生效。
        val target = MemoryTarget.Group(mGroup)
        val entry = mMemory.save(target, MemoryDraft("old imported fact"))
        mMemory.save(target, MemoryDraft("current imported fact"), entry.ref, 1)
        val exported = MemoryPackageCodec.decode(mMemory.exportPackage(target))
        mMemory.delete(target, entry.ref, 2)
        val firstMessage = groupMessage("early")
        val importBoundary = groupMessage("current")
        assertEquals(1, mMemory.importPackage(target, exported, emptyMap(), emptyMap()))
        val imported = mDatabase.getMemoryDao().list(MemoryTarget.Group(mGroup).ownerKey).single()
        assertEquals(
            listOf(importBoundary, importBoundary),
            mMemory.history(target, MemoryRef(MemoryTable.Group, imported.id))
                .map { it.effectiveAfterMessageId },
        )

        // 同时验证导入前后的分支，防止修复时错误丢失本应保留的导入记忆。
        val earlyBranch = mGroupChat.createBranchSession(mGroup, firstMessage, "Earlier")
        assertTrue(
            mDatabase.getMemoryDao().list(MemoryTarget.Group(earlyBranch).ownerKey).isEmpty()
        )
        val currentBranch = mGroupChat.createBranchSession(mGroup, importBoundary, "Current")
        assertEquals(
            listOf("current imported fact"),
            mDatabase.getMemoryDao().list(MemoryTarget.Group(currentBranch).ownerKey)
                .map { it.fields.content.body },
        )
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 独立包按显式目标及人设映射，重复导入幂等，损坏快照整包回滚。 */
    @Test
    fun portablePackageMapsIdentitiesAndRejectsConflictingUuid() = runBlocking {
        // 导出后导入新角色、验证同目标幂等以及跨目标同 UUID 冲突拦截。
        val entry = mMemory.save(
            MemoryTarget.Character(mCharA),
            MemoryDraft("portable", personaId = 1),
        )
        val exported = MemoryPackageCodec.decode(mMemory.exportPackage(entry.target))
        mMemory.delete(entry.target, entry.ref, 1)
        assertEquals(
            1,
            mMemory.importPackage(
                MemoryTarget.Character(mCharB),
                exported,
                mapOf(1L to 1L),
                emptyMap(),
            ),
        )
        assertEquals(
            0,
            mMemory.importPackage(
                MemoryTarget.Character(mCharB),
                exported,
                mapOf(1L to 1L),
                emptyMap(),
            ),
        )
        assertTrue(
            runCatching {
                mMemory.importPackage(
                    MemoryTarget.Character(mCharA),
                    exported,
                    mapOf(1L to 1L),
                    emptyMap(),
                )
            }.exceptionOrNull() is MemoryConflictException,
        )
        // 篡改主表与修订不一致的快照时整包回滚且不留半成品。
        val invalid = exported.copy(
            entries = exported.entries.map {
                it.copy(
                    fields = it.fields.copy(
                        content = it.fields.content.copy(body = "mismatch"),
                    ),
                )
            },
        )
        assertTrue(
            runCatching {
                mMemory.importPackage(
                    MemoryTarget.Character(mCharA),
                    invalid,
                    mapOf(1L to 1L),
                    emptyMap(),
                )
            }.isFailure,
        )
        assertTrue(mDatabase.getMemoryDao().list(MemoryTarget.Character(mCharA).ownerKey).isEmpty())
        MemoryRestoreValidator.validate(mDatabase.openHelper.writableDatabase)
    }

    /** 会话旧草稿不能覆盖新开关，恢复校验必须拒绝没有匹配修订的主表。 */
    @Test
    fun settingsArePartialAndRestoreRejectsTamperedSnapshot() = runBlocking {
        // 先单独更新会话记忆开关，再保存旧会话草稿确认不会回写开关字段。
        val draft = requireNotNull(mDatabase.getChatSessionDao().getSessionById(mSession))
        mMemory.updateSettings(MemoryTarget.Chat(mSession), inherit = false, recall = false)
        mChat.updateSession(draft.copy(title = "Renamed"))
        val saved = requireNotNull(mDatabase.getChatSessionDao().getSessionById(mSession))
        assertFalse(saved.inheritCharacterMemory)
        assertFalse(saved.autoRecallMemory)
        // 暂存库也必须拒绝不符合宿主规则的槽位，不依赖普通消息触发器。
        val entry = mMemory.save(MemoryTarget.Character(mCharA), MemoryDraft("safe"))
        val sql = mDatabase.openHelper.writableDatabase
        sql.execSQL("UPDATE memories SET slotKey = 'wrong' WHERE id = ?", arrayOf(entry.ref.id))
        assertTrue(runCatching { MemoryRestoreValidator.validate(sql) }.isFailure)
        sql.execSQL("UPDATE memories SET slotKey = '0/0' WHERE id = ?", arrayOf(entry.ref.id))
        sql.execSQL(
            "UPDATE memories SET body = 'tampered' WHERE id = ?",
            arrayOf(entry.ref.id),
        )
        assertTrue(runCatching { MemoryRestoreValidator.validate(sql) }.isFailure)
    }

    private fun character(name: String) = Character(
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

    private suspend fun message(body: String) = mDatabase.getChatMessageDao().insertOrReplace(
        ChatMessage(
            sessionId = mSession,
            createTime = System.currentTimeMillis(),
            source = ChatMessage.Source.User,
            content = body,
        ),
    )

    private suspend fun groupMessage(body: String, sessionId: Long = mGroup) =
        mDatabase.getGroupChatMessageDao().insertOrReplace(
            GroupChatMessage(
                sessionId = sessionId,
                createTime = System.currentTimeMillis(),
                source = GroupChatMessage.Source.User,
                content = body,
                speakerNameSnapshot = "User",
            ),
        )

    /** 补足移除入口要求的三名成员，不改变其他测试的两成员基线。 */
    private suspend fun allowGroupMemberRemoval() {
        val third = mDatabase.getCharacterDao().insertOrReplace(character("Third"))
        mGroupChat.addMembers(mGroup, listOf(third))
    }

    /** 用真实群消息或摘要替换用户证据，模拟提取后再提升范围的来源链。 */
    private suspend fun groupDerived(
        sourceKind: String,
        sourceId: Long,
        privateId: Long? = null
    ): MemoryEntry {
        val (sessionId, body) = when (sourceKind) {
            "GroupMessage" -> requireNotNull(
                mDatabase.getGroupChatMessageDao().getMessageById(sourceId)
            ).let { it.sessionId to it.content }

            "GroupSummary" -> requireNotNull(
                mDatabase.getGroupChatSummaryDao().getById(sourceId)
            ).let { it.sessionId to it.content }

            else -> error("Unsupported group evidence fixture")
        }
        // 建立标准主表及修订，再移除用户独立确认，保证证据完全来自群内历史。
        val entry = mMemory.save(
            MemoryTarget.Group(sessionId),
            MemoryDraft("$sourceKind fact", privateCharacterId = privateId)
        )
        val revision = mDatabase.getMemoryDao().revisions(entry.ref.id).single()
        mDatabase.openHelper.writableDatabase.execSQL(
            "DELETE FROM memory_sources WHERE revisionId = ?",
            arrayOf(revision.id)
        )
        // 消息与摘要保留不同外键，恢复校验需分别验证各自的会话归属及指纹。
        mDatabase.getMemoryDao().insertSources(
            listOf(
                MemorySourceEntity(
                    fields = MemorySourceFields(
                        revisionId = revision.id,
                        sourceKind = sourceKind,
                        confidence = "Observed",
                        sourceKey = "$sourceKind/$sourceId",
                        groupMessageId = sourceId.takeIf { sourceKind == "GroupMessage" },
                        groupSummaryId = sourceId.takeIf { sourceKind == "GroupSummary" },
                        fingerprint = MemoryRestoreValidator.fingerprint(body),
                        quote = body,
                        createdAt = 1,
                    ),
                )
            )
        )
        return entry
    }

    /** 构造未来提取入口也会产生的消息来源，测试不依赖尚未接入的 Agent。 */
    private suspend fun derived(messageId: Long, body: String): MemoryEntry {
        // 先通过仓库创建标准条目，再将首版用户来源替换为指向目标消息的派生来源。
        val entry = mMemory.save(MemoryTarget.Character(mCharA), MemoryDraft(body))
        val revision = mDatabase.getMemoryDao().revisions(entry.ref.id).single()
        mDatabase.openHelper.writableDatabase.execSQL(
            "DELETE FROM memory_sources WHERE revisionId = ?",
            arrayOf(revision.id),
        )
        // 读取消息正文并计算指纹后写入观测来源记录。
        val message = requireNotNull(mDatabase.getChatMessageDao().getMessageById(messageId))
        mDatabase.getMemoryDao().insertSources(
            listOf(
                MemorySourceEntity(
                    fields = MemorySourceFields(
                        revisionId = revision.id,
                        sourceKind = "ChatMessage",
                        confidence = "Observed",
                        sourceKey = "chat/$messageId",
                        chatMessageId = messageId,
                        fingerprint = MemoryRestoreValidator.fingerprint(message.content),
                        quote = message.content,
                        createdAt = 1,
                    ),
                ),
            ),
        )
        return entry
    }
}
