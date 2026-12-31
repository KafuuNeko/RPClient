package me.kafuuneko.rpclient.libs.room.repository

import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations

import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.model.toSummaryVersion
import me.kafuuneko.rpclient.libs.room.model.withDependency
import me.kafuuneko.rpclient.model.SummaryEditorState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroupChatRepositorySummaryTest {
    private lateinit var mDatabase: AppDatabase
    private lateinit var mRepository: GroupChatRepository
    private var mSessionId: Long = 0L

    /** 为群聊摘要、消息和剧情状态创建独立会话。 */
    @Before
    fun setUp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        mDatabase =
            Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).withTestPersonas()
                .allowMainThreadQueries()
                .build()
        mRepository = GroupChatRepository(
            mAppDatabase = mDatabase,
            mMemory = MemoryRepository(mDatabase),
            mPersonas = UserPersonaRepository(mDatabase, FileRepository(context, mDatabase)),
            mGson = Gson(),
            mImages = MessageImageRepository(
                mDatabase = mDatabase,
                mFiles = FileRepository(
                    mContext = context,
                    mAppDatabase = mDatabase,
                ),
            ),
            mScenes = SceneStateRepository(
                mDatabase,
                AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
            ),
        )
        // 先落库取得真实会话主键，让摘要覆盖边界与消息归属指向同一会话。
        mSessionId = runBlocking {
            mDatabase.getGroupChatSessionDao().insertOrReplace(
                data = GroupChatSession(
                    title = "Test group",
                    createTime = 1L,
                    latestTime = 1L,
                    userName = "Alice",
                    userDescription = "",
                ),
            )
        }
    }

    /** 关闭当前用例的群聊内存库。 */
    @After
    fun tearDown() {
        mDatabase.close()
    }

    /** 本批次后续发言仍需读取触发消息，摘要窗口须在它之前结束。 */
    @Test
    fun contextSummaryKeepsTheTriggerForLaterSpeakersInTheBatch() = runBlocking {
        val earlier = (1L..3L).map { time ->
            mRepository.createMessage(
                sessionId = mSessionId,
                source = GroupChatMessage.Source.User,
                content = "history-$time",
                speakerCharacterId = null,
                speakerNameSnapshot = "User",
                createTime = time,
            )
        }
        val trigger = mRepository.createMessage(
            sessionId = mSessionId,
            source = GroupChatMessage.Source.User,
            content = "Current question",
            speakerCharacterId = null,
            speakerNameSnapshot = "User",
            createTime = 5L,
        )
        // 较晚插入的消息即使时间戳更早，也不能推进覆盖边界越过本批次触发消息。
        val firstReply = mRepository.createMessage(
            sessionId = mSessionId,
            source = GroupChatMessage.Source.Character,
            content = "First reply",
            speakerCharacterId = 1L,
            speakerNameSnapshot = "First",
            createTime = 4L,
        )
        assertTrue(
            mRepository.hasPreReplySummaryCandidates(
                mSessionId,
                protectedMessageId = trigger
            )
        )
        for (mode in SummaryMode.entries) {
            val request = requireNotNull(
                mRepository.getGroupChatSummaryData(
                    sessionId = mSessionId,
                    mode = mode,
                    protectedMessageId = trigger,
                )
            )
            assertEquals(earlier, request.data.messages.map { it.id })
            val limited = requireNotNull(
                mRepository.getGroupChatSummaryData(
                    sessionId = mSessionId,
                    mode = mode,
                    maxCandidateMessages = 2,
                    protectedMessageId = trigger,
                )
            )
            val expected = if (mode == SummaryMode.Raw) earlier.take(2) else earlier.takeLast(2)
            assertEquals(expected, limited.data.messages.map { it.id })
            assertEquals(mode == SummaryMode.Raw, limited.hasMoreCandidateMessages)
        }

        // 即时应用记忆后，重新构建后续发言的上下文仍能取到触发原文。
        mRepository.saveSummary(mSessionId, "Earlier discussion", earlier.last())
        assertFalse(
            mRepository.hasPreReplySummaryCandidates(
                mSessionId,
                protectedMessageId = trigger
            )
        )
        val next = requireNotNull(
            mRepository.getGroupChatPromptData(
                sessionId = mSessionId,
                maxHistoryMessages = 2,
                protectedUserMessageId = trigger,
            )
        )
        assertEquals(earlier.last(), next.data.summary?.coveredMessageId)
        assertEquals(listOf(firstReply, trigger), next.data.messages.map { it.id })
    }

    /** 群聊使用相同草稿栈，增量与重做不入库，恢复和清空在设置事务内提交正确边界。 */
    @Test
    fun draftHistoryAndRestoreOnlyPersistTheSelectedMemoryOnSave() = runBlocking {
        val ids = (1..6).map { index ->
            mRepository.createMessage(
                mSessionId,
                GroupChatMessage.Source.User,
                "message-$index",
                null,
                "User",
                createTime = index.toLong()
            )
        }
        mRepository.saveSummary(mSessionId, "A", ids[1])
        val baseline = mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion()
        var editor = SummaryEditorState(saved = baseline, latestMessageId = ids.last())
        // 当前表单的配置与草稿摘要共同参与请求，不提前改变数据库。
        val first = requireNotNull(
            mRepository.getGroupChatSummaryData(
                mSessionId,
                maxCandidateMessages = 2,
                manual = true,
                draft = editor.toGenerationContext(),
                editSession = { it.copy(userName = "Draft user", scenario = "Draft scene") },
            )
        )
        assertEquals("Draft user", first.data.persona.name)
        assertEquals("Draft scene", first.data.session.scenario)
        assertEquals("A", first.data.summary?.content)
        assertEquals(ids.subList(2, 4), first.data.messages.map { it.id })
        val firstInput =
            mRepository.getSummaryInputSnapshot(mSessionId, first.data.messages.map { it.id })
        editor = editor.generated("B", ids[3], firstInput, first.draftBase?.sources.orEmpty())
        val second = requireNotNull(
            mRepository.getGroupChatSummaryData(
                mSessionId,
                manual = true,
                draft = editor.toGenerationContext()
            )
        )
        assertEquals("B", second.data.summary?.content)
        assertEquals(ids.takeLast(2), second.data.messages.map { it.id })
        val secondInput =
            mRepository.getSummaryInputSnapshot(mSessionId, second.data.messages.map { it.id })
                .withDependency(second.draftBase?.inputSnapshot)
        editor = editor.generated("C", ids.last(), secondInput, second.draftBase?.sources.orEmpty())
        for (mode in SummaryMode.entries) {
            val rerun = requireNotNull(
                mRepository.getGroupChatSummaryData(
                    mSessionId,
                    manual = true,
                    mode = mode,
                    draft = editor.toGenerationContext()
                )
            )
            assertEquals("B", rerun.data.summary?.content)
            assertEquals(ids.last(), rerun.summaryToUpdate?.coveredMessageId)
            assertEquals(ids.last(), rerun.data.messages.last().id)
        }
        assertEquals(baseline, mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion())
        assertEquals("Alice", mRepository.getSessionById(mSessionId)?.userName)
        editor = requireNotNull(editor.copy(text = "D").restoreLocal())
        mRepository.saveSettings(mSessionId, editor.toCommit()) { it.copy(title = "Saved group") }
        val saved = mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion()
        assertEquals("C", saved.content)
        assertEquals(ids.last(), saved.coveredMessageId)
        val savedMiddle =
            requireNotNull(mRepository.getPreviousSummary(mSessionId, requireNotNull(saved.id)))
        assertEquals("B", savedMiddle.content)
        assertEquals(ids[3], savedMiddle.coveredMessageId)
        assertEquals(
            baseline,
            mRepository.getPreviousSummary(mSessionId, requireNotNull(savedMiddle.id))
        )
        val replay = requireNotNull(
            mRepository.getGroupChatSummaryData(
                sessionId = mSessionId,
                maxCandidateMessages = 2,
                manual = true,
                draft = SummaryEditorState(
                    saved = saved,
                    latestMessageId = ids.last()
                ).toGenerationContext(),
            )
        )
        assertEquals("B", replay.data.summary?.content)
        assertEquals(ids.takeLast(2), replay.data.messages.map { it.id })
        assertEquals(false, replay.hasMoreCandidateMessages)
        // 恢复先只读；提交后旧稿仍保留，清空后全部消息重新进入上下文。
        val restored = SummaryEditorState(saved = saved).restorePersisted(baseline)
        assertEquals(saved, mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion())
        mRepository.saveSettings(mSessionId, restored.toCommit()) { it }
        val restoredSaved = mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion()
        assertEquals(ids[1], restoredSaved.coveredMessageId)
        assertEquals(
            "C",
            mRepository.getPreviousSummary(mSessionId, requireNotNull(restoredSaved.id))?.content
        )
        mRepository.saveSettings(
            mSessionId,
            SummaryEditorState(saved = restoredSaved).copy(text = "").toCommit()
        ) { it }
        assertEquals(ids, mRepository.getMessagesAfterLatestSummary(mSessionId).map { it.id })
    }

    /** 群聊后续草稿仍依赖前轮消息，外部修改使保存失败并回滚所有设置。 */
    @Test
    fun settingsSaveRejectsChangedEarlierInputAndExternalSummary() = runBlocking {
        val ids = (1..4).map { index ->
            mRepository.createMessage(
                mSessionId,
                GroupChatMessage.Source.User,
                "message-$index",
                null,
                "User",
                createTime = index.toLong()
            )
        }
        mRepository.saveSummary(mSessionId, "A", ids.first())
        val saved = mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion()
        val firstInput = mRepository.getSummaryInputSnapshot(mSessionId, listOf(ids[1]))
        val secondInput = mRepository.getSummaryInputSnapshot(mSessionId, listOf(ids[2]))
        val editor =
            SummaryEditorState(saved = saved)
                .generated("B", ids[1], firstInput, listOf(saved))
                .generated("C", ids[2], secondInput, listOf(saved))
        // 修改未被已保存摘要覆盖的原文，保留同一摘要基线以验证跨轮依赖校验。
        mRepository.editMessageWithImages(
            mSessionId,
            ids[1],
            "edited earlier input",
            images = emptyList()
        )
        val result = runCatching {
            mRepository.saveSettings(
                mSessionId,
                editor.toCommit()
            ) { it.copy(title = "Must roll back") }
        }
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertEquals("Test group", mRepository.getSessionById(mSessionId)?.title)
        assertEquals(saved, mRepository.getGroupChatData(mSessionId)?.summary.toSummaryVersion())
        mRepository.saveSummary(mSessionId, "External", ids.last())
        val stale = SummaryEditorState(saved = saved).copy(text = "Stale edit")
        assertTrue(runCatching {
            mRepository.getGroupChatSummaryData(
                mSessionId,
                manual = true,
                draft = stale.toGenerationContext()
            )
        }.isFailure)
        assertTrue(runCatching {
            mRepository.saveSettings(
                mSessionId,
                stale.toCommit()
            ) { it }
        }.isFailure)
        assertEquals("External", mRepository.getGroupChatData(mSessionId)?.summary?.content)
    }

    /** 历史重生成不能覆盖等待期间的追加发言，写入失败时摘要也应一起回滚。 */
    @Test
    fun historicalRegenerationRejectsStaleTailAndRollsBackFailedWrites(): Unit = runBlocking {
        val id = mRepository.createMessage(
            sessionId = mSessionId,
            source = GroupChatMessage.Source.Character,
            content = "original",
            speakerCharacterId = 1L,
            speakerNameSnapshot = "Alice",
        )
        val original = requireNotNull(mRepository.getMessageById(id))
        val version = requireNotNull(mRepository.regenerationVersion(original))
        // 即使目标气泡没有变化，也必须识别请求开始后新增的消息。
        val later = mRepository.createMessage(
            sessionId = mSessionId,
            source = GroupChatMessage.Source.User,
            content = "new",
            speakerCharacterId = null,
            speakerNameSnapshot = "User",
        )
        val stale = runCatching {
            mRepository.commitRegeneration(original, version) { truncate -> truncate() }
        }
        assertTrue(stale.exceptionOrNull() is IllegalStateException)
        assertEquals("new", mRepository.getMessageById(later)?.content)

        // 模拟已执行截断、新回复尚未写入时失败，验证事务回滚整段历史和覆盖它的摘要。
        mRepository.saveSummary(mSessionId, "saved", later)
        val current = requireNotNull(mRepository.regenerationVersion(original))
        val failed = runCatching {
            mRepository.commitRegeneration(original, current) { truncate ->
                truncate()
                error("Aborted write")
            }
        }
        assertEquals("Aborted write", failed.exceptionOrNull()?.message)
        assertEquals(original, mRepository.getMessageById(id))
        assertEquals("new", mRepository.getMessageById(later)?.content)
        assertEquals("saved", mRepository.getGroupChatData(mSessionId)?.summary?.content)
    }

    /** 世界书快照写入失败时，普通回复与末条重生成均不能留下半次提交。 */
    @Test
    fun worldInfoFailureRollsBackBothGroupReplyPaths() = runBlocking {
        val id = mRepository.createMessage(
            sessionId = mSessionId,
            source = GroupChatMessage.Source.Character,
            content = "",
            speakerCharacterId = 1L,
            speakerNameSnapshot = "Alice",
        )
        val before = requireNotNull(mRepository.getSessionById(mSessionId)).worldInfoStateJson
        val accepted = """{"step":1}"""
        val rejected = """{"step":2}"""
        // 只在本用例的内存库中拒绝指定快照，确保异常发生在正文写入之后。
        mDatabase.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER reject_snapshot BEFORE UPDATE OF worldInfoStateJson ON group_chat_sessions
            WHEN NEW.worldInfoStateJson = '$rejected'
            BEGIN SELECT RAISE(ABORT, 'Rejected test snapshot'); END
            """.trimIndent()
        )
        val failedWrite = runCatching {
            mRepository.finishPlaceholder(
                id = id, content = "First", scripts = emptyList(), worldInfoStateJson = rejected,
            )
        }
        assertTrue(failedWrite.exceptionOrNull() is SQLiteException)
        assertEquals("", mRepository.getMessageById(id)?.content)
        assertEquals(before, mRepository.getSessionById(mSessionId)?.worldInfoStateJson)

        // 成功写入后再次制造冲突，旧正文、旧摘要和旧快照应一起保留。
        val original = requireNotNull(
            mRepository.finishPlaceholder(
                id = id, content = "First", scripts = emptyList(), worldInfoStateJson = accepted,
            )
        )
        mRepository.saveSummary(mSessionId, "First summary", id)
        val failedReplacement = runCatching {
            mRepository.replaceLatestReply(
                original = original,
                content = "Second",
                worldInfoStateJson = rejected
            )
        }
        assertTrue(failedReplacement.exceptionOrNull() is SQLiteException)
        assertEquals(original, mRepository.getMessageById(id))
        assertEquals(accepted, mRepository.getSessionById(mSessionId)?.worldInfoStateJson)
        assertEquals("First summary", mRepository.getGroupChatData(mSessionId)?.summary?.content)
    }

    /** 重生成使用替换前的历史，失败或旧请求迟到时不能覆盖用户已编辑的回复。 */
    @Test
    fun regenerateLatestKeepsOriginalUntilCommitAndRejectsStaleResults() = runBlocking {
        val user = mRepository.createMessage(
            mSessionId,
            GroupChatMessage.Source.User,
            "question",
            null,
            "User"
        )
        val reply = mRepository.createMessage(
            mSessionId,
            GroupChatMessage.Source.Character,
            "original",
            1L,
            "Alice"
        )
        val original = requireNotNull(mRepository.getMessageById(reply))
        mRepository.saveSummary(mSessionId, "summary of original reply", reply)

        // 准备模型请求时排除原回复及其摘要，原正文依然可读。
        val prompt = requireNotNull(
            mRepository.getGroupChatPromptData(
                sessionId = mSessionId, maxHistoryMessages = 1, replacingReply = original,
            )
        )
        assertEquals(listOf(user), prompt.data.messages.map { it.id })
        assertEquals(1, prompt.totalMessageCount)
        assertEquals(null, prompt.data.summary)
        // 清空过的摘要应继续保持空白，不能因旧快照覆盖了更多消息而重新生效。
        mRepository.saveSummary(mSessionId, "old memory", user)
        mRepository.updateCurrentSummary(mSessionId, "")
        val cleared = requireNotNull(
            mRepository.getGroupChatPromptData(
                sessionId = mSessionId, maxHistoryMessages = 1, replacingReply = original,
            )
        )
        assertEquals("", cleared.data.summary?.content)
        assertFalse(mRepository.replaceLatestReply(original, ""))
        assertEquals("original", mRepository.getMessageById(reply)?.content)

        // 只允许完整结果写回到同一条消息，迟到的旧结果不能覆盖新正文或后续消息。
        assertTrue(mRepository.replaceLatestReply(original, "new reply"))
        assertFalse(mRepository.replaceLatestReply(original, "late result"))
        val updated = requireNotNull(mRepository.getMessageById(reply))
        mRepository.createMessage(
            mSessionId,
            GroupChatMessage.Source.User,
            "next question",
            null,
            "User"
        )
        assertFalse(mRepository.replaceLatestReply(updated, "another late result"))
        assertEquals("new reply", mRepository.getMessageById(reply)?.content)
        assertEquals("", mRepository.getGroupChatData(mSessionId)?.summary?.content)
    }

    /** 核对不同摘要模式的消息窗口与已保存摘要的回退边界。 */
    @Test
    fun rawAndClassicKeepIndependentWindowRulesAndSummaryRollback() = runBlocking {
        val ids = (1..6).map { index ->
            mRepository.createMessage(
                sessionId = mSessionId, source = GroupChatMessage.Source.User,
                content = "message-$index", speakerCharacterId = null,
                speakerNameSnapshot = "Alice", createTime = index.toLong(),
            )
        }
        mRepository.saveSummary(mSessionId, "existing memory", ids[1])
        // 模式只影响读取的窗口，尚未生成正文时原有覆盖位置必须保持不变。
        val raw = mRepository.getGroupChatSummaryData(
            sessionId = mSessionId, maxCandidateMessages = 2, mode = SummaryMode.Raw,
        )!!.data
        val classic = mRepository.getGroupChatSummaryData(
            sessionId = mSessionId, maxCandidateMessages = 2, mode = SummaryMode.Classic,
        )!!.data
        assertEquals(ids.subList(2, 4), raw.messages.map { it.id })
        assertEquals(ids.takeLast(3), classic.messages.map { it.id })
        assertEquals(ids[1], mRepository.getGroupChatData(mSessionId)?.summary?.coveredMessageId)
        val snapshot =
            mRepository.getSummaryInputSnapshot(mSessionId, classic.messages.map { it.id })
        // Classic 成功后推进近期边界，同时保留旧摘要快照用于回滚。
        mRepository.saveSummary(
            sessionId = mSessionId, content = "recent context memory",
            coveredMessageId = classic.messages.dropLast(1).last().id,
            expectedSnapshot = snapshot,
        )
        assertEquals(ids[4], mRepository.getGroupChatData(mSessionId)?.summary?.coveredMessageId)
        assertEquals(1, mRepository.getUnsummarizedMessageCount(mSessionId))
        assertTrue(mRepository.restorePreviousSummary(mSessionId))
        assertEquals(ids[1], mRepository.getGroupChatData(mSessionId)?.summary?.coveredMessageId)
    }

    /** 清空摘要后所有消息重新进入待摘要历史。 */
    @Test
    fun clearingSummaryRestoresAllMessagesToUnsummarizedHistory() = runBlocking {
        val messageIds = (1..3).map { index ->
            mRepository.createMessage(
                sessionId = mSessionId,
                source = if (index % 2 == 0) {
                    GroupChatMessage.Source.Character
                } else {
                    GroupChatMessage.Source.User
                },
                content = "message-$index",
                speakerCharacterId = null,
                speakerNameSnapshot = if (index % 2 == 0) "Character" else "Alice",
                createTime = index.toLong(),
            )
        }
        mRepository.saveSummary(
            sessionId = mSessionId,
            content = "summary-through-3",
            coveredMessageId = messageIds.last(),
        )
        assertTrue(mRepository.getMessagesAfterLatestSummary(mSessionId).isEmpty())

        // 清空内容也应重置覆盖边界，否则后续自动摘要会漏掉此前的消息。
        mRepository.updateCurrentSummary(sessionId = mSessionId, content = "", createTime = 100L)

        val dataAfterClear = mRepository.getGroupChatData(mSessionId)
            ?: error("Group chat should exist")
        assertEquals("", dataAfterClear.summary?.content)
        assertEquals(0L, dataAfterClear.summary?.coveredMessageId)
        assertEquals(
            listOf("message-1", "message-2", "message-3"),
            mRepository.getMessagesAfterLatestSummary(mSessionId)
                .map { message -> message.content },
        )

        mRepository.updateCurrentSummary(
            sessionId = mSessionId,
            content = "manual-summary",
            createTime = 101L
        )

        val dataAfterManualSummary = mRepository.getGroupChatData(mSessionId)
            ?: error("Group chat should exist")
        assertEquals("manual-summary", dataAfterManualSummary.summary?.content)
        assertEquals(messageIds.last(), dataAfterManualSummary.summary?.coveredMessageId)
        assertTrue(mRepository.getMessagesAfterLatestSummary(mSessionId).isEmpty())

        assertTrue(mRepository.restorePreviousSummary(mSessionId))
        val dataAfterRestore = mRepository.getGroupChatData(mSessionId)
            ?: error("Group chat should exist")
        assertEquals("", dataAfterRestore.summary?.content)
        assertEquals(0L, dataAfterRestore.summary?.coveredMessageId)
    }

    /** 群聊提示词截取最近消息时仍保留历史总数。 */
    @Test
    fun promptDataUsesLatestWindowAndKeepsFullMessageCount() = runBlocking {
        val messageIds = (1..5).map { index ->
            mRepository.createMessage(
                sessionId = mSessionId,
                source = GroupChatMessage.Source.User,
                content = "message-$index",
                speakerCharacterId = null,
                speakerNameSnapshot = "Alice",
                createTime = index.toLong(),
            )
        }

        val limited = mRepository.getGroupChatPromptData(
            sessionId = mSessionId,
            maxHistoryMessages = 2,
        ) ?: error("Group chat should exist")
        assertEquals(
            listOf("message-4", "message-5"),
            limited.data.messages.map { message -> message.content },
        )
        assertEquals(5, limited.totalMessageCount)

        val unlimited = mRepository.getGroupChatPromptData(
            sessionId = mSessionId,
            maxHistoryMessages = 0,
        ) ?: error("Group chat should exist")
        assertEquals(5, unlimited.data.messages.size)
        assertEquals(5, unlimited.totalMessageCount)

        // 续写需要末条原文，即使该消息已经被摘要覆盖。
        mRepository.saveSummary(mSessionId, "memory through 5", messageIds.last())
        val continuation = requireNotNull(
            mRepository.getGroupChatPromptData(
                sessionId = mSessionId, maxHistoryMessages = 2, keepLatestMessage = true,
            )
        )
        assertEquals("memory through 5", continuation.data.summary?.content)
        assertEquals(listOf(messageIds.last()), continuation.data.messages.map { it.id })
    }

    /** 根据最近用户发言之后的角色消息确定已发言成员与末位角色。 */
    @Test
    fun speakerSelectionDataMatchesFullHistorySemantics() = runBlocking {
        val session = mRepository.getSessionById(mSessionId)
            ?: error("Group chat should exist")
        mRepository.updateSession(
            session = session.copy(activationStrategy = GroupChatSession.ActivationStrategy.Pooled),
        )
        val messages = listOf(
            Triple(first = GroupChatMessage.Source.Character, second = 1L, third = "Character 1"),
            Triple(first = GroupChatMessage.Source.User, second = null, third = "Alice"),
            Triple(first = GroupChatMessage.Source.Character, second = 2L, third = "Character 2"),
            Triple(first = GroupChatMessage.Source.System, second = null, third = "System"),
            Triple(first = GroupChatMessage.Source.Character, second = 1L, third = "Character 1"),
        )
        messages.forEachIndexed { index, (source, speakerId, speakerName) ->
            val messageNumber = index + 1
            mRepository.createMessage(
                sessionId = mSessionId,
                source = source,
                content = "message-$messageNumber",
                speakerCharacterId = speakerId,
                speakerNameSnapshot = speakerName,
                createTime = (index + 1).toLong(),
            )
        }

        // 系统消息不参与角色轮次，也不能取代最近的有效发言。
        val selectionData = mRepository.getSpeakerSelectionData(mSessionId)
            ?: error("Group chat should exist")

        assertEquals(setOf(1L, 2L), selectionData.spokenCharacterIdsSinceLastUserMessage)
        assertEquals(1L, selectionData.lastCharacterSpeakerId)
        assertEquals("message-5", selectionData.latestNonSystemContent)
    }

    /** 原始模式自动摘要从最早的可用群聊消息开始并保留末条消息。 */
    @Test
    fun rawAutomaticSummaryKeepsOnlyTheOldestEligibleGroupMessages() = runBlocking {
        val ids = (1..5).map { index ->
            mRepository.createMessage(
                sessionId = mSessionId,
                source = GroupChatMessage.Source.User,
                content = "message-$index",
                speakerCharacterId = null,
                speakerNameSnapshot = "Alice",
                createTime = index.toLong(),
            )
        }

        val limited = mRepository.getGroupChatSummaryData(
            sessionId = mSessionId,
            maxCandidateMessages = 2,
        ) ?: error("Group chat should exist")
        assertEquals(
            listOf("message-1", "message-2"),
            limited.data.messages.map { message -> message.content },
        )
        assertTrue(limited.hasMoreCandidateMessages)
        assertEquals(5, mRepository.getUnsummarizedMessageCount(mSessionId))

        val expanded = mRepository.getGroupChatSummaryData(
            sessionId = mSessionId,
            maxCandidateMessages = 10,
        ) ?: error("Group chat should exist")
        assertEquals(
            listOf("message-1", "message-2", "message-3", "message-4"),
            expanded.data.messages.map { message -> message.content },
        )
        assertFalse(expanded.hasMoreCandidateMessages)

        // 只剩末条时手动摘要仍有素材，自动摘要无需启动。
        mRepository.saveSummary(mSessionId, "memory through 4", ids[3])
        val automatic = requireNotNull(mRepository.getGroupChatSummaryData(mSessionId))
        assertTrue(automatic.data.messages.isEmpty())
        val manual = requireNotNull(mRepository.getGroupChatSummaryData(mSessionId, manual = true))
        assertEquals(listOf(ids.last()), manual.data.messages.map { it.id })
        assertEquals(null, manual.summaryToUpdate)
    }

    /** 群聊重做复用原素材，保存未修改摘要的设置表单时保留生成结果。 */
    @Test
    fun resummarizingReusesPreviousMemoryAndPreservesTheNewSnapshot() = runBlocking {
        val ids = (1..20).map { index ->
            mRepository.createMessage(
                sessionId = mSessionId,
                source = GroupChatMessage.Source.User,
                content = "message-$index",
                speakerCharacterId = null,
                speakerNameSnapshot = "Alice",
                createTime = index.toLong(),
            )
        }
        val firstId = mRepository.saveSummary(mSessionId, "memory through 10", ids[9])
        for (mode in SummaryMode.entries) {
            // 读取推进到末尾前后的按钮状态，历史分页不能改变动作。
            assertFalse(
                requireNotNull(
                    mRepository.getGroupChatPageData(
                        mSessionId,
                        pageSize = 2
                    )
                ).canResummarize
            )
            val initial = requireNotNull(
                mRepository.getGroupChatSummaryData(
                    sessionId = mSessionId, maxCandidateMessages = 10, mode = mode, manual = true,
                )
            )
            assertEquals(firstId, initial.data.summary?.id)
            assertEquals(ids.last(), initial.data.messages.last().id)
            val currentId = mRepository.saveSummary(mSessionId, "memory through 20", ids.last())
            assertTrue(
                requireNotNull(
                    mRepository.getGroupChatPageData(
                        sessionId = mSessionId, pageSize = 2, anchorMessageId = ids.first(),
                    )
                ).canResummarize
            )

            // 重新摘要原地替换当前快照，其他设置的保存不应补写一条旧草稿。
            val rerun = requireNotNull(
                mRepository.getGroupChatSummaryData(
                    sessionId = mSessionId, maxCandidateMessages = 10, mode = mode, manual = true,
                )
            )
            assertEquals(initial.data, rerun.data)
            assertEquals(currentId, rerun.summaryToUpdate?.id)
            val snapshot =
                mRepository.getSummaryInputSnapshot(mSessionId, rerun.data.messages.map { it.id })
            val updatedId = mRepository.saveSummary(
                sessionId = mSessionId,
                content = "new memory through 20",
                coveredMessageId = ids.last(),
                summaryIdToUpdate = rerun.summaryToUpdate?.id,
                expectedSnapshot = snapshot,
            )
            assertEquals(currentId, updatedId)
            mRepository.saveSettings(sessionId = mSessionId, summary = null) { session ->
                session.copy(title = "Renamed group")
            }
            assertEquals(
                "new memory through 20",
                mRepository.getGroupChatData(mSessionId)?.summary?.content
            )
            assertTrue(mRepository.restorePreviousSummary(mSessionId))
            assertEquals(firstId, mRepository.getGroupChatData(mSessionId)?.summary?.id)
        }
    }

    /** 传入候选摘要覆盖时按候选覆盖边界过滤群聊历史，且不提前修改数据库中的已保存摘要。 */
    @Test
    fun groupPromptDataUsesSummaryOverrideWithoutPersisting() = runBlocking {
        val ids = (1..4).map { index ->
            mRepository.createMessage(
                sessionId = mSessionId,
                source = GroupChatMessage.Source.User,
                content = "group-message-$index",
                speakerCharacterId = null,
                speakerNameSnapshot = "User",
                createTime = index.toLong(),
            )
        }
        mRepository.saveSummary(mSessionId, "Persisted group summary", ids[0])

        // 候选摘要只改变本次提示词的可见历史，持久化覆盖位置应保持原样。
        val overridden = requireNotNull(
            mRepository.getGroupChatPromptData(
                sessionId = mSessionId,
                maxHistoryMessages = 10,
                protectedUserMessageId = ids[3],
                summaryOverride = SummaryVersion(
                    content = "Candidate group summary",
                    coveredMessageId = ids[2],
                ),
            ),
        )

        assertEquals("Candidate group summary", overridden.data.summary?.content)
        assertEquals(ids[2], overridden.data.summary?.coveredMessageId)
        assertEquals(listOf(ids[3]), overridden.data.messages.map { it.id })
        assertEquals(4, overridden.totalMessageCount)
        assertEquals(
            "Persisted group summary",
            mRepository.getGroupChatData(mSessionId)?.summary?.content,
        )
        assertEquals(ids[0], mRepository.getGroupChatData(mSessionId)?.summary?.coveredMessageId)
    }
}
