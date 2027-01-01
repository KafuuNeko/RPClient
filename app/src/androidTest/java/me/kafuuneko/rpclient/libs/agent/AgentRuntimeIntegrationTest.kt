package me.kafuuneko.rpclient.libs.agent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.createAppModules
import me.kafuuneko.rpclient.feature.agent.AgentUiCoordinator
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsEditor
import me.kafuuneko.rpclient.feature.toolsettings.presentation.KeyValueDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolHeadersMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.feature.toolsettings.testErrorResource
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.connection.HttpAgentTools
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolInvoker
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpEngine
import me.kafuuneko.rpclient.libs.agent.connection.mcp.MCP_CALL_RESULT_LIMIT
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpErrorCode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpException
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpSecretEditMode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSaveInput
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpTransportType
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.AgentRunOutcome
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.AgentStepType
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.runtime.AgentToolHistory
import me.kafuuneko.rpclient.libs.agent.runtime.ChatAgentRuntime
import me.kafuuneko.rpclient.libs.agent.runtime.AgentApplicationScope
import me.kafuuneko.rpclient.libs.agent.runtime.AgentCheckpointCodec
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.agent.runtime.AgentExternalWriteFailure
import me.kafuuneko.rpclient.libs.agent.runtime.AgentPartialFailure
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.AgentPromptComposer
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.runtime.GroupChatAgentRuntime
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRuntime
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRuntimeCheckpoint
import me.kafuuneko.rpclient.libs.agent.runtime.AgentReplyFailure
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRuntimeException
import me.kafuuneko.rpclient.libs.agent.runtime.AgentTurnInput
import me.kafuuneko.rpclient.libs.agent.runtime.AgentTurnPlan
import me.kafuuneko.rpclient.libs.agent.runtime.AgentWaitingForUser
import me.kafuuneko.rpclient.libs.agent.runtime.ConversationGenerationActivityRegistry
import me.kafuuneko.rpclient.libs.agent.runtime.EXCHANGE_RESERVE
import me.kafuuneko.rpclient.libs.agent.runtime.MIN_EXCHANGE_TOKENS
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutor
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.base.AbstractLocalWriteTool
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.catalog.EditableDefaultSpec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolRegistration
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolSpecification
import me.kafuuneko.rpclient.libs.agent.tool.proposal.CustomProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SimpleLocalProposalHandler
import me.kafuuneko.rpclient.libs.groupchat.GroupChatGenerationMode
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplyBatch
import me.kafuuneko.rpclient.libs.groupchat.GroupChatReplySchedule
import me.kafuuneko.rpclient.libs.llm.ToolCallingCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationOptions
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMMessage
import me.kafuuneko.rpclient.libs.llm.model.LLMMessageRole
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.llm.model.LLMToolChoice
import me.kafuuneko.rpclient.libs.macro.MacroScope
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.model.PromptGenerationMode
import me.kafuuneko.rpclient.libs.prompt.model.AgentRequestDecision
import me.kafuuneko.rpclient.libs.prompt.model.PromptMessageDraft
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmissionReason
import me.kafuuneko.rpclient.libs.prompt.model.PromptOmittedItem
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.PromptSource
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.prompt.tool.ToolPromptSpec
import me.kafuuneko.rpclient.libs.regex.RegexScriptTarget
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.regex.RegexExecutionError
import me.kafuuneko.rpclient.libs.regex.RegexExecutionHit
import me.kafuuneko.rpclient.libs.regex.RegexExecutionMode
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptScope
import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.RequestLogDatabase
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.Lorebook
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftCommit
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.room.repository.AgentAuthorizationException
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.historyFingerprint
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.android.ext.koin.androidContext
import org.koin.core.KoinApplication
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** 真实依赖图、Room、文件与 HTTP 验证运行闭环及等待恢复，避免只验证模拟调用次数。 */
@RunWith(AndroidJUnit4::class)
class AgentRuntimeIntegrationTest {
    private val mContext = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var mDatabase: AppDatabase
    private lateinit var mLogs: RequestLogDatabase
    private lateinit var mApplication: KoinApplication
    private lateinit var mRuns: AgentRunRepository
    private lateinit var mChats: ChatRepository
    private lateinit var mGroups: GroupChatRepository
    private lateinit var mManager: AgentRunManager
    private lateinit var mConversation: ConversationRef.Single
    private var mCharacterId = 0L
    private var mOtherId = 0L
    private var mOldProvider = 0L
    private var mOldDebug = false
    private var mOldPolicyId = AgentPolicy.BUILTIN_ID

    @Before
    fun setup(): Unit = runBlocking {
        mOldProvider = AppModel.currentLLMProvider
        mOldDebug = AppModel.debugModeEnabled
        mOldPolicyId = AppModel.activeAgentPolicyId
        AppModel.activeAgentPolicyId = AgentPolicy.BUILTIN_ID
        AppModel.debugModeEnabled = false
        mDatabase =
            Room.inMemoryDatabaseBuilder(mContext, AppDatabase::class.java).withTestPersonas()
                .build()
        mLogs = Room.inMemoryDatabaseBuilder(mContext, RequestLogDatabase::class.java).build()
        mApplication = koinApplication {
            androidContext(mContext)
            modules(createAppModules(), module {
                single<AppDatabase> { mDatabase }
                single<RequestLogDatabase> { mLogs }

                single<ToolHttpEngine> { fixtureToolHttpEngine() }
            })
        }
        mRuns = get()
        mChats = get()
        mGroups = get()
        mManager = get()
        mCharacterId = mDatabase.getCharacterDao().insertOrReplace(character("Alice"))
        mOtherId = mDatabase.getCharacterDao().insertOrReplace(character("Bob"))
        mConversation = ConversationRef.Single(
            mChats.createSession(
                characterId = mCharacterId,
                title = "Single",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = 1
            )
        )
        mRuns.setEnabled(conversation = mConversation, enabled = true)
        // 直接调用仓库的用例也要等启动恢复结束，避免新运行被当作上次中断的任务。
        assertNull(mManager.waiting(mConversation))
    }

    @After
    fun close(): Unit = runBlocking {
        mManager.stopAll()
        get<AgentApplicationScope>().scope.cancel()
        get<OkHttpClient>().dispatcher.cancelAll()
        mApplication.close()
        mDatabase.close()
        mLogs.close()
        AppModel.currentLLMProvider = mOldProvider
        AppModel.debugModeEnabled = mOldDebug
        AppModel.activeAgentPolicyId = mOldPolicyId
    }

    private suspend fun createAgentGroup(): ConversationRef.Group {
        val group = ConversationRef.Group(
            mGroups.createSession(
                title = "Group",
                characterIds = listOf(mCharacterId, mOtherId),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
                userPersonaId = 1
            )
        )
        mRuns.setEnabled(group, true)
        return group
    }

    /** 模拟时钟回拨与同毫秒启动，任务选择必须以执行代次为准。 */
    @Test
    fun latestRunIgnoresClockRollbackAndTiedTimestamps(): Unit = runBlocking {
        val dao = mDatabase.getAgentRunDao()
        val first = mRuns.start(mConversation, mCharacterId, 1)
        mRuns.abortOwned(first, AgentRunState.Failed)
        val old = requireNotNull(dao.run(first.runId))
        val next = mRuns.start(mConversation, mCharacterId, 1)
        val current = requireNotNull(dao.run(next.runId))
        // 旧任务时间更晚，另一个旧任务与当前任务同毫秒但 ID 排序更靠前。
        dao.updateRun(old.copy(createdAt = current.createdAt + 1000))
        dao.insertRun(old.copy(id = "zz-older", executionEpoch = 0, createdAt = current.createdAt))
        assertEquals(current.id, mRuns.observe(mConversation).first().first().id)
        mRuns.revoke(next.conversation)
    }

    /** 已发出的非流式请求不能因响应抵达前开启调试而被补录。 */
    @Test
    fun enablingDebugDuringToolTurnOnlyLogsNextRequest(): Unit = runBlocking {
        val logs = mLogs.getLLMRequestLogDao()
        // 回环服务收到首个请求后再开启调试，使开关切换严格落在请求与响应之间。
        AgentHttpServer { index, _ ->
            if (index == 1) AppModel.debugModeEnabled = true
            AgentHttpServer.Reply(text("Reply $index"))
        }.use { server ->
            val turn = input(provider(server))
            mManager.run(turn)
            assertTrue(logs.getLogOverviews(previewLength = 512, limit = 2).isEmpty())
            // 下一轮须正常记录，防止无条件禁用日志也能通过校验。
            mManager.run(turn)
            val recorded = logs.getLogOverviews(previewLength = 512, limit = 2).single()
            assertFalse(recorded.isStreaming)
            assertTrue(recorded.responsePreview.contains("Reply 2"))
        }
    }

    /** 摘要去重、清理占位与实际提交的等待失效语义分离。 */
    @Test
    fun onlyCommittedChangesReplaceWaitingQuestions(): Unit = runBlocking {
        val group = createAgentGroup()
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(call("ask_user", jsonObject("question" to "Where?")))
        }.use { server ->
            val base = input(provider(server))
            suspend fun ask(conversation: ConversationRef) {
                val turn = base.copy(conversation = conversation, speakerName = "Alice")
                assertTrue(runCatching { mManager.run(turn) }.exceptionOrNull() is AgentWaitingForUser)
            }
            // 相同摘要跳过写入，变更后必须在同一事务内撤销旧问题。
            val unchanged =
                SummaryDraftCommit(SummaryVersion(), SummaryVersion(), emptyList(), null)
            val changed = unchanged.copy(summary = SummaryVersion(content = "New context"))
            ask(mConversation)
            ask(group)
            mChats.saveSettings(mConversation.id, unchanged) { it }
            mGroups.saveSettings(group.id, unchanged) { it }
            assertNotNull(mManager.waiting(mConversation))
            assertNotNull(mManager.waiting(group))
            mChats.saveSettings(mConversation.id, changed) { it }
            mGroups.saveSettings(group.id, changed) { it }
            assertNull(mManager.waiting(mConversation))
            assertNull(mManager.waiting(group))

            // 空正文不影响等待，独立代写实际写入后才清理。
            ask(mConversation)
            ask(group)
            suspend fun write(content: String) = mChats.commitGenerationResult(
                sessionId = mConversation.id, messageId = null, source = ChatMessage.Source.User,
                content = content, deleteEmptyPlaceholder = true, worldInfoStateJson = "{}",
            )
            write("")
            assertNotNull(mManager.waiting(mConversation))
            write("Go north")
            assertNull(mManager.waiting(mConversation))
            mGroups.createMessage(
                sessionId = group.id, source = GroupChatMessage.Source.User, content = "Go west",
                speakerCharacterId = null, speakerNameSnapshot = "User", replaceWaiting = true,
            )
            assertNull(mManager.waiting(group))
        }
    }

    /** 单聊和群聊仅在消息实际变更并提交后撤销旧提问。 */
    @Test
    fun editingHistoryCancelsOnlyTheAffectedWaitingQuestion(): Unit = runBlocking {
        val group = createAgentGroup()
        val original = "Continue the scene."
        val singleId = mChats.createMessage(mConversation.id, ChatMessage.Source.User, original)
        val groupId = mGroups.createUserMessageWithImages(
            group.id,
            original,
            emptyList(),
            "User"
        ).key.messageId
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(call("ask_user", jsonObject("question" to "Which road?")))
        }.use { server ->
            // 同时保留两张等待卡，验证撤权范围按会话类型隔离。
            val base = input(provider(server))
            for (conversation in listOf(mConversation, group)) {
                val turn = base.copy(conversation = conversation, speakerName = "Alice")
                assertTrue(runCatching { mManager.run(turn) }.exceptionOrNull() is AgentWaitingForUser)
            }
            val singleRun = requireNotNull(mRuns.active(mConversation))
            val groupRun = requireNotNull(mRuns.active(group))
            mChats.editMessageWithImages(mConversation.id, singleId, original, emptyList())
            assertEquals(singleRun.id, mManager.waiting(mConversation)?.runId)

            // 让正文写入在撤权后失败，原检查点必须随消息事务一起回滚。
            val db = mDatabase.openHelper.writableDatabase
            db.execSQL("CREATE TRIGGER reject_edit BEFORE UPDATE OF content ON chat_messages BEGIN SELECT RAISE(ABORT, 'fixture'); END")
            try {
                assertTrue(runCatching { mChats.updateMessageContent(singleId, "West") }.isFailure)
                assertEquals(singleRun.id, mManager.waiting(mConversation)?.runId)
            } finally {
                db.execSQL("DROP TRIGGER reject_edit")
            }
            mChats.editMessageWithImages(mConversation.id, singleId, "West", emptyList())
            assertNull(mManager.waiting(mConversation))
            assertEquals(groupRun.id, mManager.waiting(group)?.runId)
            mGroups.editMessageWithImages(group.id, groupId, "North", emptyList())
            assertNull(mManager.waiting(group))
            for (run in listOf(singleRun, groupRun)) {
                assertEquals(AgentRunState.Cancelled, mRuns.get(run.id)?.state)
                assertNull(mRuns.readCheckpoint(run.id))
            }
            assertEquals(2, server.requests.size)
        }
    }

    /** 已持久化的历史冲突在恢复失败后也要释放会话，避免反复展示失效提问。 */
    @Test
    fun staleCheckpointIsReleasedBeforeResumeFails(): Unit = runBlocking {
        val id =
            mChats.createMessage(mConversation.id, ChatMessage.Source.User, "Continue the scene.")
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(call("ask_user", jsonObject("question" to "Which road?")))
        }.use { server ->
            val started = runCatching { mManager.run(input(provider(server))) }
            assertTrue(started.exceptionOrNull() is AgentWaitingForUser)
            val waiting = requireNotNull(mManager.waiting(mConversation))
            // 直接改写正文，单独验证恢复时的历史校验能否撤销过期提问。
            mDatabase.getChatMessageDao().updateMessageContent(id, "Go west.")
            val failure = runCatching {
                mManager.resume(
                    conversation = mConversation,
                    answer = "North",
                    confirmed = false,
                    expectedInvocationId = waiting.invocationId
                )
            }.exceptionOrNull()
            assertTrue(failure is AgentAuthorizationException)
            assertNull(mManager.waiting(mConversation))
            assertNull(mRuns.readCheckpoint(waiting.runId))
            assertEquals(1, server.requests.size)
        }
    }

    /** 已结束预览服从容量限制，正在生成的会话必须一直可读。 */
    @Test
    fun progressEvictionPreservesLiveReplies() {
        val progress = AgentProgressStore()
        progress.complete(mConversation, runId = "live", text = "writing", reasoning = "")
        // 用短回复填满近期缓存，触发按最小权重淘汰。
        for (id in 1L..33L) {
            val group = ConversationRef.Group(id)
            progress.complete(group, runId = "done", text = "reply", reasoning = "")
            progress.release(group)
        }
        assertNull(progress.get(ConversationRef.Group(1), "done"))
        assertEquals("reply", progress.get(ConversationRef.Group(33), "done")?.text)
        assertEquals("writing", progress.get(mConversation, "live")?.text)
    }

    /** 角色级联删除只清除已删除单聊，群聊在单独删除前仍可查看最近的请求。 */
    @Test
    fun deletionReleasesOnlyRemovedConversationSnapshots(): Unit = runBlocking {
        val group = createAgentGroup()
        val lifecycle = get<AgentDataLifecycle>()
        val progress = get<AgentProgressStore>()
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("The gate opens.")) }.use { server ->
            val base = input(provider(server))
            mManager.run(base)
            mManager.run(base.copy(conversation = group, speakerName = "Alice"))
        }
        val singleRun = mRuns.observe(mConversation).first().single().id
        val groupRun = mRuns.observe(group).first().single().id

        // 等待确认时不能提前释放，提交后只清理实际级联删除的单聊。
        assertFalse(lifecycle.deleteCharacters(ids = listOf(mCharacterId), chatsConfirmed = false))
        assertNotNull(mManager.inspection(mConversation))
        assertNotNull(progress.get(mConversation, singleRun))
        assertTrue(lifecycle.deleteCharacters(ids = listOf(mCharacterId), chatsConfirmed = true))
        assertNull(mManager.inspection(mConversation))
        assertNull(progress.get(mConversation, singleRun))
        assertNotNull(mManager.inspection(group))
        assertNotNull(progress.get(group, groupRun))

        lifecycle.deleteConversation(group)
        assertNull(mManager.inspection(group))
        assertNull(progress.get(group, groupRun))
    }

    /** 人设删除在快照过期时不得中断活动运行，重新确认后先停机再级联清理绑定记忆。 */
    @Test
    fun personaDeletionStopsActiveRunsOnlyAfterFreshPreview(): Unit = runBlocking {
        val personas = get<UserPersonaRepository>()
        val memory = get<MemoryRepository>()
        val lifecycle = get<AgentDataLifecycle>()
        val personaId = personas.active().id
        // 启动一个停留在等待状态的单聊 Agent 运行，绑定当前人设。
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(call("ask_user", jsonObject("question" to "Proceed?")))
        }.use { server ->
            val failure = runCatching { mManager.run(input(provider(server))) }.exceptionOrNull()
            assertTrue(failure is AgentWaitingForUser)
        }
        val waiting = requireNotNull(mRuns.active(mConversation))

        // 先捕获预览再新增关联记忆，过期快照不能打断仍在等待的运行或删除数据。
        val stale = requireNotNull(personas.previewDeletion(personaId))
        val entry = memory.save(
            target = MemoryTarget.Character(mCharacterId),
            draft = MemoryDraft(body = "Bound fact", personaId = personaId),
        )
        assertFalse(lifecycle.deletePersona(stale))
        assertEquals(waiting.id, mRuns.active(mConversation)?.id)
        assertNotNull(mDatabase.getUserPersonaDao().find(personaId))
        assertNotNull(mDatabase.getMemoryDao().get(entry.ref.id))

        // 使用最新快照确认后，先撤权中止活动运行，再完成人设删除与记忆级联清理。
        val fresh = requireNotNull(personas.previewDeletion(personaId))
        assertEquals(listOf(entry.ref.id), fresh.memories.map { it.id })
        assertTrue(lifecycle.deletePersona(fresh))
        assertNull(mRuns.active(mConversation))
        assertEquals(AgentRunState.Cancelled, mRuns.get(waiting.id)?.state)
        assertNull(mDatabase.getUserPersonaDao().find(personaId))
        assertNull(mDatabase.getMemoryDao().get(entry.ref.id))
        assertTrue(mDatabase.getMemoryDao().revisions(entry.ref.id).isEmpty())
    }

    /** 消息落库失败必须恢复原等待任务，重试成功才一次性清除旧检查点。 */
    @Test
    fun replacingWaitingQuestionRollsBackWithMessage(): Unit = runBlocking {
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(call("ask_user", jsonObject("question" to "Which road?")))
        }.use { server ->
            val failure = runCatching { mManager.run(input(provider(server))) }.exceptionOrNull()
            assertTrue(failure is AgentWaitingForUser)
            val waiting = requireNotNull(mRuns.active(mConversation))

            // 在真实的消息事务中模拟插入被拒绝，确保撤权与检查点清理都会回滚。
            val db = mDatabase.openHelper.writableDatabase
            db.execSQL("CREATE TRIGGER reject_message BEFORE INSERT ON chat_messages BEGIN SELECT RAISE(ABORT, 'fixture'); END")
            try {
                assertTrue(runCatching {
                    mChats.createUserMessageWithImages(mConversation.id, "new input", emptyList())
                }.isFailure)
                assertEquals(waiting.id, mRuns.active(mConversation)?.id)
                assertEquals("Which road?", mManager.waiting(mConversation)?.result?.question)
            } finally {
                db.execSQL("DROP TRIGGER reject_message")
            }

            // 同一份输入重试成功后不能再恢复已被替换的问题。
            mChats.createUserMessageWithImages(mConversation.id, "new input", emptyList())
            assertNull(mRuns.active(mConversation))
            assertEquals(AgentRunState.Cancelled, mRuns.get(waiting.id)?.state)
            assertNull(mRuns.readCheckpoint(waiting.id))
        }
    }

    /** 真实单聊和群聊请求都应保留出站命中及隔离的坏规则，检查器与模型所见一致。 */
    @Test
    fun agentInspectionTracksOutgoingRulesInBothConversations(): Unit = runBlocking {
        val streaming = AppModel.streamEnabled
        try {
            AppModel.streamEnabled = false
            // 同一用户输入触发有效规则和坏规则，后者不能阻断模型回复。
            val rule = RegexScript(
                id = "hit",
                scriptName = "Replace",
                findRegex = "/hello/g",
                replaceString = "user-greeting",
                placement = listOf(RegexPlacement.UserInput.value),
                promptOnly = true,
            )
            get<RegexScriptRepository>().updateScripts(RegexScriptTarget(groupId = 0)) {
                listOf(rule, rule.copy(id = "broken", findRegex = "/[/g"))
            }
            val group = createAgentGroup()
            val singleId = mChats.createMessage(mConversation.id, ChatMessage.Source.User, "hello")
            val groupId = mGroups.createUserMessageWithImages(
                sessionId = group.id,
                content = "hello",
                images = emptyList(),
                speakerNameSnapshot = "User",
            ).key.messageId

            // 走各自的准备入口，避免测试直接构造输入而遗漏检查信息在入口丢失的问题。
            AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("OK")) }.use { server ->
                provider(server)
                get<ChatAgentRuntime>().start(
                    sessionId = mConversation.id, mode = PromptGenerationMode.Normal,
                    replacingMessageId = null, templates = PromptTemplateSnapshot.defaults(),
                    persona = null, newUserMessageId = singleId,
                ).await()
                val batch = GroupChatReplyBatch(
                    sessionId = group.id,
                    speakers = mGroups.getMembers(group.id).take(1),
                    generationMode = GroupChatGenerationMode.Normal,
                    persona = get<UserPersonaRepository>().chatPersona(1),
                    triggerUserMessageId = groupId,
                )
                get<GroupChatAgentRuntime>().start(
                    batch = batch,
                    schedule = GroupChatReplySchedule(triggerUserMessageId = groupId),
                ).await()

                // 核对本地模拟服务实际收到的请求、命中记录和错误记录。
                assertEquals(2, server.requests.size)
                assertTrue(server.requests.all { it.toString().contains("user-greeting") })
                for (conversation in listOf(mConversation, group)) {
                    val inspection = requireNotNull(mManager.inspection(conversation))
                    assertEquals(listOf("hit"), inspection.regexExecutions.map { it.scriptId })
                    assertEquals(listOf("broken"), inspection.regexErrors.map { it.scriptId })
                }
            }
        } finally {
            AppModel.streamEnabled = streaming
        }
    }

    /** 重建运行管理器后恢复原工具调用、检查器诊断和用户回答。 */
    @Test
    fun questionSurvivesColdManagerAndResumesTheSameInvocation(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    "ask_user",
                    jsonObject(
                        "question" to "Which road?",
                        "options" to JsonArray().apply {
                            add("North")
                            add("South")
                        })
                ) else text("Takes the northern road.")
            )
        }.use { server ->
            val omitted = PromptOmittedItem(
                source = PromptSource(kind = PromptSourceKind.WorldInfo, referenceId = 42),
                tokenCount = 75,
                reason = PromptOmissionReason.WorldInfoBudget,
            )
            // 模拟命中后被预算裁剪的世界书和另一条无效规则，续跑不能重新执行脚本。
            val hit = RegexExecutionHit(
                scriptId = "hit",
                scriptName = "World",
                scope = RegexScriptScope.Global,
                ownerName = "",
                placement = RegexPlacement.WorldInfo,
                mode = RegexExecutionMode.Prompt,
                changed = true,
                referenceId = 42,
            )
            val failure = RegexExecutionError(scriptId = "invalid", scriptName = "Invalid")
            val input = input(provider(server)).copy(
                omittedItems = listOf(omitted),
                regexExecutions = listOf(hit),
                regexErrors = listOf(failure),
            )
            try {
                mManager.run(input)
                error("Expected waiting")
            } catch (_: AgentWaitingForUser) {
            }
            val waiting = requireNotNull(mRuns.active(mConversation))
            assertEquals(AgentRunState.WaitingForUser, waiting.state)
            assertEquals("Which road?", mManager.waiting(mConversation)?.result?.question)
            assertFalse(get<ConversationGenerationActivityRegistry>().isBusy(mConversation))
            val scope = AgentApplicationScope()
            val cold = AgentRunManager(
                mRuns,
                get<AgentRuntime>(),
                get<AgentPromptComposer>(),
                get<AgentCheckpointCodec>(),
                get<LLMRepository>(),
                get<ToolCallingCapabilityResolver>(),
                get<ConversationGenerationActivityRegistry>(),
                scope
            )
            try {
                assertEquals(listOf(omitted), cold.load(mConversation).plan.omittedItems)
                cold.resume(mConversation, "North", false)
                assertNull(mRuns.readCheckpoint(waiting.id))
                // 冷启动恢复后，检查器仍须使用最终发送请求的裁剪边界。
                val inspection = requireNotNull(cold.inspection(mConversation))
                assertEquals(listOf(omitted), inspection.omittedItems)
                assertEquals(listOf(hit.copy(omitted = true)), inspection.regexExecutions)
                assertEquals(listOf(failure), inspection.regexErrors)
                assertEquals(AgentRunState.Completed, mRuns.get(waiting.id)?.state)
                assertEquals(1, mRuns.invocations(waiting.id).size)
                assertEquals(1, mRuns.get(waiting.id)?.toolCalls)
                assertEquals(
                    "Takes the northern road.",
                    mChats.getLatestMessageBySessionId(mConversation.id)?.content
                )
                assertTrue(server.requests[1].toString().contains("North"))
            } finally {
                scope.scope.cancel()
            }
        }
    }

    /** 等待时切换策略，续跑使用新工具列表及只读规则，已消耗请求仍计入新限额。 */
    @Test
    fun waitingRunContinuesWithLatestGlobalPolicy(): Unit = runBlocking {
        val evidence = "The party reaches a new gate."
        val firstPolicy = mRuns.savePolicy(
            AgentPolicy(
                name = "First",
                toolOverridesJson = mRuns.onlyTestTools("ask_user", "upsert_memory", "roll_dice")
            ),
        )
        mRuns.activatePolicy(firstPolicy)
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call(
                        "upsert_memory",
                        jsonObject(
                            "body" to evidence,
                            "kind" to "event",
                            "sourceMessageId" to 0,
                            "evidence" to evidence,
                        ),
                    )

                    2 -> call("ask_user", jsonObject("question" to "Continue?"))
                    else -> text(evidence)
                },
            )
        }.use { server ->
            // 挂起前已有一份可提交提案，运行使用普通工具调用进入等待。
            val result = runCatching { mManager.run(input(provider(server))) }
            assertTrue(result.exceptionOrNull() is AgentWaitingForUser)
            val waiting = requireNotNull(mRuns.active(mConversation))
            assertEquals(2, waiting.modelRequests)
            assertTrue(mRuns.invocations(waiting.id).any { it.writeDisposition == "Proposed" })

            // 切换到另一条策略后继续同一运行，保持第一条策略的设置独立。
            val next = mRuns.savePolicy(
                AgentPolicy(
                    name = "Next",
                    toolOverridesJson = mRuns.onlyTestTools(
                        "ask_user",
                        "upsert_memory",
                        "calculate"
                    ),
                    memoryReadOnly = true,
                    maxModelRequests = 3,
                ),
            )
            mRuns.activatePolicy(next)
            assertEquals(
                setOf("ask_user", "upsert_memory", "roll_dice"),
                mRuns.enabledTools(requireNotNull(mRuns.policy(firstPolicy)))
            )
            assertEquals(waiting.id, mRuns.active(mConversation)?.id)
            mManager.resume(mConversation, "Yes", false)
            val request = server.requests[2]
            // 新策略只剩一次模型请求，必须直接撤下全部工具收尾。
            assertNoTools(request)
            assertEquals(AgentRunState.Completed, mRuns.get(waiting.id)?.state)
            assertEquals(
                "PolicyRejected",
                mRuns.invocations(waiting.id)
                    .single { it.writeDisposition == "Proposed" }.proposalOutcome
            )
            assertEquals(evidence, mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            // 即使最终正文包含原证据，当前只读策略也不会提交之前暂存的记忆。
            assertTrue(
                get<MemoryRepository>().observeEntries(MemoryTarget.Chat(mConversation.id)).first()
                    .isEmpty(),
            )
        }
    }

    @Test
    fun proposedSceneAndMemoryCommitOnlyWithAcceptedFinalEvidence(): Unit = runBlocking {
        loadDirectly("get_scene_state", "read_messages")
        mRuns.updateTestPolicy { it.copy(proactiveSceneState = true, proactiveMemory = true) }
        val evidence = "The party reaches the gate."
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call(
                        "update_scene_state",
                        jsonObject(
                            "expectedRevision" to 0,
                            "sourceMessageId" to 0,
                            "evidence" to evidence,
                            "changes" to jsonArray(listOf(jsonObject("path" to JsonArray().apply {
                                add("location")
                            }, "value_json" to "\"gate\"")))
                        )
                    )

                    2 -> call(
                        "upsert_memory",
                        jsonObject(
                            "body" to "The party reached the gate.",
                            "kind" to "event",
                            "sourceMessageId" to 0,
                            "evidence" to evidence
                        )
                    )

                    else -> text(evidence)
                }
            )
        }.use { server ->
            val turn = input(provider(server))
            mManager.run(turn)
            // 两条维护指令与剧情快照随首轮发送，工具续接复用前缀，正文结束后不再请求。
            assertEquals(3, server.requests.size)
            val prefix = server.requests.first().getAsJsonArray("messages").toList()
            val prompt = prefix.joinToString("\n") { it.asJsonObject["content"].asString }
            assertTrue(prompt.contains(turn.templates.agentProactiveSceneState))
            assertTrue(prompt.contains(turn.templates.agentProactiveMemory))
            server.requests.drop(1).forEach { request ->
                assertEquals(prefix, request.getAsJsonArray("messages").take(prefix.size))
            }
            assertEquals(
                "gate",
                AgentJson.parse(get<SceneStateRepository>().get(mConversation).stateJson).asJsonObject["location"].asString
            )
            val panel =
                get<AgentUiCoordinator>().load(
                    conversation = mConversation,
                    previous = AgentUiState(),
                    settings = true
                )
            assertEquals(
                "gate",
                panel.sceneSections.single { it.titleRes == R.string.agent_location }.rows.single().title
            )
            val locationChange =
                panel.sceneHistory.first().changes.single { it.domain == R.string.agent_location }
            assertEquals(null, locationChange.before)
            assertEquals("gate", locationChange.after?.title)
            val memories =
                get<MemoryRepository>().observeEntries(MemoryTarget.Chat(mConversation.id)).first()
            assertEquals(1, memories.size)
            assertEquals(
                "AgentTool",
                get<MemoryRepository>().history(
                    MemoryTarget.Chat(mConversation.id),
                    memories.single().ref
                ).last().fields.origin
            )
            val completed = mRuns.observe(mConversation).first().first()
            assertEquals(
                listOf("Applied", "Applied"),
                mRuns.invocations(completed.id).map { it.proposalOutcome })
            val message = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id))
            assertEquals(
                message.id,
                get<SceneStateRepository>().revisions(mConversation).last().effectiveAfterMessageId
            )
            assertEquals(
                message.id,
                get<MemoryRepository>().history(
                    MemoryTarget.Chat(mConversation.id),
                    memories.single().ref
                ).last().sources.single().chatMessageId
            )
            // 重生成进入提问时保留原正文和全部事实，用户取消后仍可重新尝试。
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    if (index == 1) call("get_scene_state", JsonObject()) else call(
                        "ask_user",
                        jsonObject("question" to "Which path?")
                    )
                )
            }.use { retry ->
                val attempt = input(provider(retry)).copy(replacingMessageId = message.id)
                assertTrue(runCatching { mManager.run(attempt) }.exceptionOrNull() is AgentWaitingForUser)
                assertFalse(retry.requests.any {
                    it.toString().contains("The party reached the gate.")
                })
                val sceneResult = retry.requests[1].getAsJsonArray("messages")
                    .last().asJsonObject["content"].asString
                assertEquals(
                    2L,
                    AgentJson.parse(sceneResult).asJsonObject.getAsJsonObject("data")["revision"].asLong
                )
                mManager.stop(mConversation)
                assertEquals(
                    evidence,
                    mChats.getLatestMessageBySessionId(mConversation.id)?.content
                )
                assertEquals(1L, get<SceneStateRepository>().get(mConversation).revision)
            }
            // 新正文成功后原位撤回旧证据，读取工具和场景前缀均使用相同的回退视图。
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    when (index) {
                        1 -> call("read_messages", jsonObject("message_id" to message.id))
                        2 -> call("search_memory", jsonObject("query" to "gate"))
                        else -> text("The party takes the ferry.")
                    }
                )
            }.use { retry ->
                mManager.run(input(provider(retry)).copy(replacingMessageId = message.id))
                assertFalse(retry.requests.any {
                    it.toString().contains("The party reached the gate.") || it.toString()
                        .contains(evidence)
                })
                assertTrue(retry.requests[1].toString().contains("message_not_visible"))
                assertEquals("{}", get<SceneStateRepository>().get(mConversation).stateJson)
                assertEquals(message.id, mChats.getLatestMessageBySessionId(mConversation.id)?.id)
                assertTrue(
                    get<MemoryRepository>().recallCandidates(
                        MemoryTarget.Chat(mConversation.id),
                        mCharacterId,
                        1
                    ).isEmpty()
                )
            }
        }
    }

    /** 重生成期间用户事实延迟提交，取消保留旧现场，回答后可用同一份证据原子替换。 */
    @Test
    fun regenerationDefersPlayerFactsUntilReplacementCommits(): Unit = runBlocking {
        val source =
            mChats.createMessage(mConversation.id, ChatMessage.Source.User, "My lantern is blue.")
        // 原回复已关联剧情，重生成期间仍须对外保留这份快照。
        val original =
            mChats.createMessage(mConversation.id, ChatMessage.Source.Char, "The lantern went out.")
        val scenes = get<SceneStateRepository>()
        mDatabase.withTransaction {
            scenes.applyAgentProposal(
                mConversation,
                0,
                listOf(SceneStateChange(listOf("location"), JsonPrimitive("out"))),
                original
            )
        }
        repeat(2) { attempt ->
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    when (index) {
                        1 -> call(
                            "update_scene_state", jsonObject(
                                "expectedRevision" to 2, "sourceMessageId" to source,
                                "evidence" to "My lantern is blue.", "changes" to jsonArray(
                                    listOf(
                                        jsonObject(
                                            "path" to JsonArray().apply { add("location") },
                                            "value_json" to JsonPrimitive("blue").toString()
                                        )
                                    )
                                )
                            )
                        )

                        2 -> call(
                            "upsert_memory", jsonObject(
                                "body" to "The player has a blue lantern.", "kind" to "fact",
                                "sourceMessageId" to source, "evidence" to "My lantern is blue."
                            )
                        )

                        3 -> call("ask_user", jsonObject("question" to "Continue?"))
                        else -> text("The keeper waves.")
                    }
                )
            }.use { server ->
                val turn = input(provider(server)).copy(replacingMessageId = original)
                assertTrue(runCatching { mManager.run(turn) }.exceptionOrNull() is AgentWaitingForUser)
                assertEquals(1L, scenes.get(mConversation).revision)
                assertTrue(
                    get<MemoryRepository>().recallCandidates(
                        MemoryTarget.Chat(mConversation.id),
                        mCharacterId,
                        1
                    ).isEmpty()
                )
                // 中止时丢弃整组提案，续跑成功才一并替换原回复、剧情和记忆。
                if (attempt == 0) {
                    mManager.stop(mConversation)
                    assertEquals(
                        "The lantern went out.",
                        mChats.getLatestMessageBySessionId(mConversation.id)?.content
                    )
                } else mManager.resume(mConversation, "Yes", false)
            }
        }
        assertEquals(
            JsonPrimitive("blue"),
            AgentJson.parse(scenes.get(mConversation).stateJson).asJsonObject["location"]
        )
        assertEquals(original, scenes.revisions(mConversation).last().effectiveAfterMessageId)
        assertEquals(
            "The player has a blue lantern.",
            get<MemoryRepository>().recallCandidates(
                MemoryTarget.Chat(mConversation.id),
                mCharacterId,
                1
            ).single().fields.content.body
        )
    }

    @Test
    fun unacceptedEvidenceAndCancellationLeaveNoSceneMutation(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            if (index == 1) AgentHttpServer.Reply(
                call(
                    "update_scene_state",
                    jsonObject(
                        "expectedRevision" to 0,
                        "sourceMessageId" to 0,
                        "evidence" to "Invented event",
                        "changes" to jsonArray(
                            listOf(
                                jsonObject(
                                    "path" to JsonArray().apply { add("location") },
                                    "value_json" to "\"invented\""
                                )
                            )
                        )
                    )
                )
            ) else AgentHttpServer.Reply(body = "", stream = true, hold = true)
        }.use { server ->
            val executing = async { mManager.run(input(provider(server)).copy(streaming = false)) }
            withTimeout(4000) {
                server.requested.receive()
                server.requested.receive()
            }
            val runId = requireNotNull(mRuns.active(mConversation)).id
            mManager.stop(mConversation)
            assertTrue(runCatching { executing.await() }.isFailure)
            assertEquals(AgentRunState.Cancelled, mRuns.get(runId)?.state)
            assertEquals("{}", get<SceneStateRepository>().get(mConversation).stateJson)
            assertEquals(0, mChats.getMessageCountBySessionId(mConversation.id))
        }
    }

    /** 同一长输入先验证默认配额允许调用，再用仅够正文的自定义配额验证降级。 */
    @Test
    fun longInputCanUseToolsAndLowTokenQuotaStillFinishes(): Unit = runBlocking {
        loadDirectly("calculate")
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    "calculate",
                    jsonObject("expression" to "2+2")
                ) else text("Four.")
            )
        }.use { server ->
            val provider = provider(server).copy(contextTokens = 65_536, maxTokens = 8192)
            val body = "The party visits the gate. ".repeat(4200)
            val base = input(provider, body)
            val turn = base.copy(
                request = base.request.copy(
                    options = LLMGenerationOptions(maxTokens = provider.maxTokens)
                )
            )
            val plan = mManager.run(turn)
            assertEquals("auto", server.requests.first()["tool_choice"].asString)
            assertEquals(
                "tool",
                server.requests[1].getAsJsonArray("messages").last().asJsonObject["role"].asString
            )
            // 从同一协议投影计算自定义单轮上限，使预算独立于分词器。
            val composer = get<AgentPromptComposer>()
            val inputTokens = composer.inputTokens(plan, composer.request(plan))
            assertTrue(2 * (inputTokens + provider.maxTokens) >= 64_000L)
            mRuns.updateTestPolicy { it.copy(maxTotalTokens = 2 * (inputTokens + provider.maxTokens) + EXCHANGE_RESERVE) }
            mManager.run(turn)
            assertEquals("auto", server.requests.last()["tool_choice"].asString)
            val finalBase = composer.request(plan).copy(choice = LLMToolChoice.None)
            mRuns.updateTestPolicy {
                it.copy(
                    maxTotalTokens = composer.inputTokens(
                        plan,
                        finalBase
                    ) + provider.maxTokens
                )
            }
            mManager.run(turn)
            assertNoTools(server.requests.last())
            assertEquals("Four.", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
    }

    /** 根据首轮剧情修订直接修改，结构错误可在同一运行中修正。 */
    @Test
    fun largeTypedSceneChangeKeepsHistoricalNpcEvidenceUntilCommit(): Unit = runBlocking {
        val source = mChats.createMessage(
            mConversation.id,
            ChatMessage.Source.Char,
            "The archivist opens the ledger."
        )
        // 单个结构化变更超过旧工具结果的 8000 字符上限，覆盖自然 JSON 对象、数字与布尔值。
        val ledger = JsonObject().apply {
            repeat(20) { addProperty("folio$it", "abcd".repeat(120)) }
            addProperty("sealed", true)
            addProperty("year", 12)
        }
        val args = jsonObject(
            "sourceMessageId" to source, "changes" to jsonArray(
                listOf(
                    jsonObject(
                        "path" to jsonArray(
                            listOf(
                                JsonPrimitive("custom"),
                                JsonPrimitive("ledger")
                            )
                        ), "value" to ledger
                    )
                )
            )
        )
        assertTrue(args.toString().length > 8000)
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    "update_scene_state",
                    args
                ) else text("The ledger closes.")
            )
        }.use { server ->
            mManager.run(input(provider(server)))
            val scene = get<SceneStateRepository>().get(mConversation)
            assertEquals(
                ledger,
                AgentJson.parse(scene.stateJson).asJsonObject.getAsJsonObject("custom")["ledger"]
            )
            val outcome =
                mRuns.invocations(mRuns.observe(mConversation).first().first().id).single()
            assertEquals("Applied", outcome.proposalOutcome)
        }
    }

    /** 从剧情前缀取得修订号，修正无效物品后沿用同一修订提交。 */
    @Test
    fun scenePrefixSupportsDirectRevisionAndInvalidInventoryCanBeCorrected(): Unit = runBlocking {
        val scenes = get<SceneStateRepository>()
        mDatabase.withTransaction {
            scenes.applyAgentProposal(
                mConversation,
                0,
                listOf(SceneStateChange(listOf("location"), JsonPrimitive("gate"))),
                0
            )
        }
        val state = scenes.get(mConversation)
        val evidence = "The lantern glows."
        AgentHttpServer { index, _ ->
            // 两次提案使用同一份可见证据和修订，仅修正物品结构。
            val value =
                if (index == 1) """{"quantity":3}""" else """{"name":"Lantern","quantity":3}"""
            val path = JsonArray().apply {
                add("inventory")
                add("lamp")
            }
            val change = jsonObject("path" to path, "value_json" to value)
            val args = jsonObject(
                "expectedRevision" to state.revision,
                "sourceMessageId" to 0,
                "evidence" to evidence,
                "changes" to jsonArray(listOf(change))
            )
            AgentHttpServer.Reply(
                if (index <= 2) call("update_scene_state", args) else text(
                    evidence
                )
            )
        }.use { server ->
            mManager.run(input(provider(server)))
            val first = server.requests.first().getAsJsonArray("messages")
            assertTrue(first.toString().contains("[Scene state (revision=${state.revision})]"))
            val toolResult = server.requests[1].getAsJsonArray("messages")
                .first { it.asJsonObject["role"].asString == "tool" }.asJsonObject
            val error = AgentJson.parse(toolResult["content"].asString).asJsonObject
            assertEquals(ToolErrorCode.INVALID_SCENE_CHANGE, error["code"].asString)
            assertTrue(error["hint"].asString.contains("inventory"))
            assertTrue(scenes.get(mConversation).stateJson.contains("Lantern"))
            assertEquals(state.revision + 1, scenes.get(mConversation).revision)
        }
    }

    @Test
    fun limitsReserveAToolFreeFinalRequestAndFreezePrefix(): Unit = runBlocking {
        loadDirectly("calculate")
        mRuns.updateTestPolicy {
            it.copy(maxToolRounds = 1, maxModelRequests = 3)
        }
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    "calculate",
                    jsonObject("expression" to "2^3")
                ) else text("Eight.")
            )
        }.use { server ->
            val plan = mManager.run(input(provider(server)))
            assertNoTools(server.requests[1])
            val first = server.requests[0].getAsJsonArray("messages")
            val second = server.requests[1].getAsJsonArray("messages")
            first.forEachIndexed { index, message -> assertEquals(message, second[index]) }
            val run = mRuns.observe(mConversation).first().first()
            assertEquals(2, run.modelRequests)
            assertTrue(run.totalTokens > 0)
            assertNotNull(run.messageId)
            assertFalse(
                get<AgentCheckpointCodec>().encode(AgentRuntimeCheckpoint(plan)).toString()
                    .contains("secret")
            )
            // 不可裁剪内容超限时保留具体预算错误，且不能先发一次模型请求。
            val sent = server.requests.size
            try {
                mManager.run(input(plan.input.provider.copy(contextTokens = 256)))
                error("Expected prompt budget failure")
            } catch (_: PromptBudgetExceededException) {
            }
            assertEquals(sent, server.requests.size)
        }
    }

    /** 只允许一次模型请求时，过长的收尾指令不能阻止正文生成。 */
    @Test
    fun oversizedFinalizeInstructionDoesNotBlockTheReply(): Unit = runBlocking {
        mRuns.updateTestPolicy {
            it.copy(maxModelRequests = 1, toolOverridesJson = mRuns.onlyTestTools("calculate"))
        }
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("Done.")) }.use { server ->
            val turn = input(provider(server).copy(contextTokens = 4096))
            val guidance = "Finish marker " + "detail ".repeat(4000)
            val templates = turn.templates.copy(
                values = turn.templates.values + (PromptType.AgentFinalize to guidance)
            )
            mManager.run(turn.copy(templates = templates))

            // 从实际请求核对指令被省略，工具仍禁用，且正文正常落库。
            val request = server.requests.single()
            assertNoTools(request)
            assertFalse(request.toString().contains("Finish marker"))
            assertEquals("Done.", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
    }

    /** 收尾和错误引导仅在本轮检查器中记录一次裁剪，后续检查点不继承本轮引导。 */
    @Test
    fun oversizedGuidanceAfterAToolCallStillAllowsAReply(): Unit = runBlocking {
        // 分别触发工具额度用尽和工具参数错误两条引导路径。
        for (guidanceType in listOf(PromptType.AgentFinalize, PromptType.AgentToolErrorGuidance)) {
            val finalizing = guidanceType == PromptType.AgentFinalize
            mRuns.updateTestPolicy {
                it.copy(
                    maxModelRequests = if (finalizing) 2 else 5,
                    toolOverridesJson = mRuns.onlyTestTools("calculate")
                )
            }
            AgentHttpServer { index, _ ->
                val body = if (index == 1) call(
                    "calculate",
                    jsonObject("expression" to if (finalizing) "1+2" else "invalid")
                ) else text("Done.")
                AgentHttpServer.Reply(body)
            }.use { server ->
                val turn = input(provider(server).copy(contextTokens = 4096))
                val templates = turn.templates.copy(
                    values = turn.templates.values +
                        (guidanceType to "Oversized marker " + "detail ".repeat(4000))
                )
                val plan = mManager.run(turn.copy(templates = templates))
                // 两个请求须维持原调用与结果的配对，超限的可选指令未被发送。
                assertEquals(2, server.requests.size)
                val request = server.requests.last()
                if (finalizing) assertNoTools(request) else assertEquals(
                    "auto",
                    request["tool_choice"].asString
                )
                assertTrue(
                    request.getAsJsonArray("messages")
                        .any { it.asJsonObject["role"].asString == "tool" })
                assertFalse(request.toString().contains("Oversized marker"))
                assertEquals("Done.", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
                // 检查器比可恢复的计划只多出该轮引导，且没有携带被裁掉的正文。
                val omitted = requireNotNull(mManager.inspection(mConversation)).omittedItems
                assertEquals(plan.omittedItems, omitted.dropLast(1))
                assertEquals(PromptSourceKind.AuxiliaryPrompt, omitted.last().source.kind)
                assertEquals(PromptOmissionReason.ContextBudget, omitted.last().reason)
                assertTrue(omitted.last().tokenCount > 0)
            }
        }
    }

    /** 重生成期间的用户证据提案不能在整轮交换超出预算时随正文提交。 */
    @Test
    fun oversizedToolExchangeFailsBeforeCommittingProposedScene(): Unit = runBlocking {
        mRuns.updateTestPolicy {
            it.copy(toolOverridesJson = mRuns.onlyTestTools("update_scene_state"))
        }
        val evidence = "My lantern is blue."
        val source = mChats.createMessage(mConversation.id, ChatMessage.Source.User, evidence)
        val original = "The lantern went out."
        val replacing = mChats.createMessage(mConversation.id, ChatMessage.Source.Char, original)
        val response = AgentJson.parse(
            call(
                "update_scene_state",
                jsonObject(
                    "expectedRevision" to 0,
                    "sourceMessageId" to source,
                    "evidence" to evidence,
                    "changes" to jsonArray(
                        listOf(
                            jsonObject(
                                "path" to JsonArray().apply { add("location") },
                                "value_json" to JsonPrimitive("blue").toString(),
                            )
                        )
                    ),
                ),
            )
        ).asJsonObject
        // 放大不能由工具结果裁剪的续接消息，让最小配对交换也放不进预算。
        response.getAsJsonArray("choices").single().asJsonObject.getAsJsonObject("message")
            .addProperty("content", "Scene detail ".repeat(3500))
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(if (index == 1) response.toString() else text("Done."))
        }.use { server ->
            val result = runCatching {
                val turn = input(provider(server).copy(contextTokens = 4096))
                mManager.run(turn.copy(replacingMessageId = replacing))
            }
            // 提案确已创建，但预算失败必须阻止下一次请求和本地变更。
            assertTrue(
                result.exceptionOrNull().toString(),
                result.exceptionOrNull() is PromptBudgetExceededException
            )
            val run = mRuns.observe(mConversation).first().first()
            assertEquals(AgentRunState.Failed, run.state)
            assertEquals("context_budget_exceeded", run.outcomeCode)
            assertEquals("Proposed", mRuns.invocations(run.id).single().writeDisposition)
            assertEquals(1, server.requests.size)
            assertEquals("{}", get<SceneStateRepository>().get(mConversation).stateJson)
            assertEquals(original, mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
    }

    /** 同批超额时保留调用顺序和协议配对，只领取可执行的额度。 */
    /** 协议终态先保留原始坏参数，执行器反馈后允许模型修正并提交截断正文。 */
    @Test
    fun invalidArgumentsCanBeCorrectedBeforeATruncatedFinalReply(): Unit = runBlocking {
        loadDirectly("calculate")
        AgentHttpServer { index, _ ->
            val response = when (index) {
                1 -> call("calculate", JsonObject()).replace(
                    "\"arguments\":\"{}\"",
                    "\"arguments\":\"{\""
                )

                2 -> call("calculate", jsonObject("expression" to "3+4"))
                else -> text("Seven").replace("\"stop\"", "\"length\"")
            }
            AgentHttpServer.Reply(response)
        }.use { server ->
            mManager.run(input(provider(server)))
            assertTrue(server.requests[1].toString().contains(ToolErrorCode.INVALID_TOOL_ARGUMENTS))
            assertEquals("Seven", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
    }

    @Test
    fun excessCallsReturnResultsAndFinishTheReply(): Unit = runBlocking {
        loadDirectly("calculate")
        mRuns.updateTestPolicy { it.copy(maxToolCalls = 1) }
        val response =
            AgentJson.parse(call("calculate", jsonObject("expression" to "2+3"))).asJsonObject
        val calls = response.getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("message")
            .getAsJsonArray("tool_calls")
        calls.add(calls[0].asJsonObject.deepCopy().apply { addProperty("id", "second") })
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) response.toString() else text(
                    "Five."
                )
            )
        }.use { server ->
            mManager.run(input(provider(server)))
            val request = server.requests[1]
            val results = request.getAsJsonArray("messages").map { it.asJsonObject }
                .filter { it["role"].asString == "tool" }
            assertEquals(
                listOf("same-remote-id", "second"),
                results.map { it["tool_call_id"].asString })
            assertTrue(results.last()["content"].asString.contains("tool_call_limit"))
            assertNoTools(request)
            assertEquals(1, mRuns.observe(mConversation).first().first().toolCalls)
            assertEquals("Five.", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
    }

    /** 中文长文的实际协议页可以继续读取，且两轮后仍有空间生成正文。 */
    @Test
    fun longMessageFitsContextAndKeepsItsCursor(): Unit = runBlocking {
        loadDirectly("read_messages")
        val content = "旅人踏过结冰的山路，遇见守夜的灰狼。".repeat(290)
        val id = mChats.createMessage(mConversation.id, ChatMessage.Source.User, content)
        val source = "[$id ${mDatabase.getUserPersonaDao().get(1).name}]\n$content"
        var offset = 0
        AgentHttpServer { index, request ->
            val body = when (index) {
                1 -> call("read_messages", jsonObject("message_id" to id))
                2 -> {
                    val result = request.getAsJsonArray("messages")
                        .last { it.asJsonObject["role"].asString == "tool" }.asJsonObject
                    offset =
                        AgentJson.parse(result["content"].asString).asJsonObject["nextOffset"].asInt
                    call("read_messages", jsonObject("message_id" to id, "offset" to offset))
                }

                else -> text("旅人停下了脚步。")
            }
            AgentHttpServer.Reply(body)
        }.use { server ->
            mManager.run(input(provider(server).copy(contextTokens = 8192)))
            val pages = server.requests.last().getAsJsonArray("messages").map { it.asJsonObject }
                .filter { it["role"].asString == "tool" }
                .map { AgentJson.parse(it["content"].asString).asJsonObject.getAsJsonObject("data") }
            assertTrue(offset in 1 until source.length)
            assertEquals(source.take(offset), pages.first()["text"].asString)
            val second = pages.last()["text"].asString
            assertTrue(second.isNotBlank() && source.startsWith(second, offset))
            assertEquals(id, pages.last()["messageId"].asLong)
            assertEquals(
                "旅人停下了脚步。",
                mChats.getLatestMessageBySessionId(mConversation.id)?.content
            )
        }
    }

    /** 结构化工具结果超出上下文时，回填稳定错误并完成正文。 */
    @Test
    fun oversizedStructuredResultKeepsTheReplyAndTheOmissionRecord(): Unit = runBlocking {
        val snippet = (0x4E00 until 0x4E00 + 2800).joinToString("") { it.toChar().toString() }
        val reply = jsonObject(
            "results" to jsonArray(listOf(jsonObject("title" to "large", "snippet" to snippet))),
        )
        ToolFixtureServer { ToolFixtureServer.Reply(reply.toString()) }.use { external ->
            val configs = get<ToolConfigRepository>()
            val connection = ToolConnection(
                id = UUID.randomUUID().toString(),
                name = "Fixture",
                configJson = HttpToolConfigCodec.encode(HttpToolConnection(external.url)),
            )
            configs.save(connection)
            val tool = configs.template(false).withSearchMode(SearchMode.None)
                .copy(connectionId = connection.id)
            configs.save(tool)
            mRuns.updateTestPolicy {
                it.copy(toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}"))
            }

            // 检查真实请求中的工具配对与正文落库，同时核对检查器里的预算遗漏。
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    if (index == 1) call(
                        tool.name,
                        jsonObject("query" to "fixture")
                    ) else text("Done.")
                )
            }.use { server ->
                mManager.run(input(provider(server).copy(contextTokens = 2800)))
                val result = server.requests[1].getAsJsonArray("messages").map { it.asJsonObject }
                    .single { it["role"].asString == "tool" }
                assertTrue(result["content"].asString.contains(ToolErrorCode.TOOL_RESULT_TOO_LARGE))
                assertEquals("Done.", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
                val omissions = requireNotNull(mManager.inspection(mConversation)).omittedItems
                assertTrue(omissions.any { it.reason == PromptOmissionReason.ContextBudget && it.tokenCount > 0 })
            }
        }
    }

    /** 工具轮次已自然结束，跨过主动时限的最终流仍应完整提交正文与提案。 */
    @Test
    fun slowFinalStreamCommitsProposalWithoutTimeWarning(): Unit = runBlocking {
        mRuns.updateTestPolicy { it.copy(maxActiveMillis = 1000, maxToolRounds = 1) }
        val evidence = "The party reaches the gate."
        val proposal = call(
            "upsert_memory",
            jsonObject(
                "body" to evidence,
                "kind" to "event",
                "sourceMessageId" to 0,
                "evidence" to evidence
            )
        )
        AgentHttpServer { index, _ ->
            // 首轮生成提案，收尾首帧后再等待整个时限。
            if (index == 1) streamReply(proposal)
            else streamReply(text("the gate.")).copy(
                firstFrame = previewFrame("The party reaches "),
                delayMillis = 1100
            )
        }.use { server ->
            mManager.run(input(provider(server)).copy(streaming = true))
            assertNoTools(server.requests.last())
            val run = mRuns.observe(mConversation).first().single()
            assertEquals(AgentRunState.Completed, run.state)
            assertNull(run.outcomeCode)
            assertTrue(run.activeMillis >= 1000)
            assertEquals(
                AgentRequestDecision.ToolLimit,
                mManager.inspection(mConversation)?.agentBudget?.decision
            )
            // 提案必须随完整正文提交，不能走断流片段挽救路径。
            assertEquals(evidence, mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            assertEquals("Applied", mRuns.invocations(run.id).single().proposalOutcome)
            assertEquals(
                1,
                get<MemoryRepository>().observeEntries(MemoryTarget.Chat(mConversation.id))
                    .first().size
            )
        }
    }

    /** 模型返回新工具时已超时，五种协议都必须保留原调用和配对结果。 */
    @Test
    fun lateModelCallsArePairedWithoutOpeningAToolStep(): Unit = runBlocking {
        loadDirectly("calculate")
        mRuns.updateTestPolicy { it.copy(maxActiveMillis = 1000) }
        for (protocol in LLMProviderProtocol.entries) {
            val streaming = protocol == LLMProviderProtocol.OpenAICompatible
            AgentHttpServer { index, _ ->
                val args = if (index == 1) jsonObject("expression" to "2+3") else null
                val body = toolModelReply(protocol, "calculate", args)
                val reply = if (streaming) streamReply(body) else AgentHttpServer.Reply(body)
                if (index == 1) reply.copy(delayMillis = 1100) else reply
            }.use { server ->
                mManager.run(input(provider(server, protocol)).copy(streaming = streaming))
                val run = mRuns.observe(mConversation).first().first()
                assertEquals(AgentRunState.Completed, run.state)
                assertEquals(AgentRunOutcome.ACTIVE_TIME_LIMIT, run.outcomeCode)
                assertEquals(0, run.toolRounds)
                assertEquals(0, run.toolCalls)
                assertTrue(mRuns.steps(run.id).none { it.kind == AgentStepType.Tools })
                // Anthropic 续接需要占位声明，显式 none 与移除工具目录等价。
                assertEquals(2, server.requests.size)
                val final = server.requests.last()
                if (protocol == LLMProviderProtocol.AnthropicMessages) {
                    assertEquals("none", final.getAsJsonObject("tool_choice")["type"].asString)
                } else assertNoTools(final)
                assertTrue(final.toString().contains(ToolErrorCode.ACTIVE_TIME_LIMIT))
                assertTrue(final.toString().contains("calculate"))
                assertEquals("done", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            }
        }
    }

    /** 批量跳过的重复提示不能挤掉原生调用与结果配对。 */
    @Test
    fun tightWindowPreservesEverySkippedCall(): Unit = runBlocking {
        mRuns.updateTestPolicy {
            it.copy(maxActiveMillis = 1000, toolOverridesJson = mRuns.onlyTestTools("calculate"))
        }
        val batch = repeatedCalls(call("calculate", jsonObject("expression" to "2+3")), 20)
        AgentHttpServer { index, _ ->
            if (index % 2 == 1) AgentHttpServer.Reply(batch, delayMillis = 1100)
            else AgentHttpServer.Reply(text("Done."))
        }.use { server ->
            // 去掉可选尾指令，直接测量完整错误提示的实际协议成本。
            val initial = input(provider(server))
            val templates =
                initial.templates.copy(values = initial.templates.values + (PromptType.AgentFinalize to ""))
            val turn = initial.copy(templates = templates)
            mManager.run(turn)
            val full = requireNotNull(mManager.inspection(mConversation)).finalTokenCount
            assertTrue(toolMessages(server.requests.last()).all { it["content"].asString.contains("hint") })

            // 只缩小一个 Token，不能因整批提示重复过长而丢失结果或放宽窗口。
            val limited = turn.provider.copy(contextTokens = full + turn.provider.maxTokens - 1)
            mManager.run(turn.copy(provider = limited))
            val results = toolMessages(server.requests.last())
            assertEquals(20, results.size)
            assertTrue(results.all { it["content"].asString.contains(ToolErrorCode.ACTIVE_TIME_LIMIT) })
            assertTrue(requireNotNull(mManager.inspection(mConversation)).finalTokenCount < full)
        }
    }

    /** 单次写入跨过总时限后仍保留确定结果，同批未派发的写入只补配对结果。 */
    @Test
    fun slowWriteFinishesAndRemainingCallsAreSkipped(): Unit = runBlocking {
        ToolFixtureServer {
            Thread.sleep(1100)
            ToolFixtureServer.Reply("""{"accepted":true}""")
        }.use { external ->
            val write = configureWriter(external)
            mRuns.updateTestPolicy { it.copy(maxActiveMillis = 1000) }
            // 单调用验证仅凭时间进入收尾，多调用额外验证批内逐项停止。
            for (count in listOf(1, 3)) {
                val batch = repeatedCalls(write, count)
                AgentHttpServer { index, _ ->
                    AgentHttpServer.Reply(if (index == 1) batch else text("Done."))
                }.use { server ->
                    mManager.run(input(provider(server)))
                    val run = mRuns.observe(mConversation).first().first()
                    assertEquals(AgentRunState.Completed, run.state)
                    assertEquals(AgentRunOutcome.ACTIVE_TIME_LIMIT, run.outcomeCode)
                    assertEquals(
                        AgentRequestDecision.TimeLimit,
                        mManager.inspection(mConversation)?.agentBudget?.decision
                    )
                    assertEquals(1, run.toolCalls)
                    assertEquals(1, run.toolRounds)
                    assertTrue(run.activeMillis >= 1000)
                    assertEquals(
                        ToolInvocationState.Completed,
                        mRuns.invocations(run.id).single().state
                    )
                    // 检查真实出站顺序，避免跳过的写入被误报成功或失去协议身份。
                    val final = server.requests.last()
                    assertNoTools(final)
                    val results = toolMessages(final)
                    assertEquals(
                        (0 until count).map { "call-$it" },
                        results.map { it["tool_call_id"].asString })
                    assertTrue(results.first()["content"].asString.contains("success"))
                    assertTrue(
                        results.drop(1)
                            .all { it["content"].asString.contains(ToolErrorCode.ACTIVE_TIME_LIMIT) })
                    assertEquals(
                        "Done.",
                        mChats.getLatestMessageBySessionId(mConversation.id)?.content
                    )
                }
            }
            assertEquals(2, external.requests.size)
        }
    }

    /** 恢复时即使策略已收紧，仍回放旧写入并执行刚授权的写入，后续新调用不再询问。 */
    @Test
    fun expiredBudgetReplaysAndHonorsConfirmationOnlyOnce(): Unit = runBlocking {
        ToolFixtureServer { ToolFixtureServer.Reply("""{"accepted":true}""") }.use { external ->
            val write = configureWriter(external)
            mRuns.updateTestPolicy { it.copy(skipExternalConfirmation = false) }
            AgentHttpServer { index, _ ->
                if (index == 1) AgentHttpServer.Reply(repeatedCalls(write, 3), delayMillis = 1100)
                else AgentHttpServer.Reply(text("Done."))
            }.use { server ->
                // 首笔获准并完成，下一笔等待时将限额降到实际已用时间以下。
                assertTrue(runCatching { mManager.run(input(provider(server))) }.exceptionOrNull() is AgentWaitingForUser)
                val resumed =
                    runCatching { mManager.resume(mConversation, answer = "", confirmed = true) }
                assertTrue(resumed.exceptionOrNull() is AgentWaitingForUser)
                val waiting = requireNotNull(mRuns.active(mConversation))
                assertEquals(1, external.requests.size)
                mRuns.updateTestPolicy { it.copy(maxActiveMillis = 1000) }
                delay(100)
                assertEquals(waiting.activeMillis, mRuns.get(waiting.id)?.activeMillis)

                // 已完成的写入只能回放，尚未授权的新调用不能落库。
                mManager.resume(mConversation, answer = "", confirmed = true)
                val run = requireNotNull(mRuns.get(waiting.id))
                assertEquals(AgentRunState.Completed, run.state)
                assertEquals(2, external.requests.size)
                assertEquals(2, run.toolCalls)
                assertEquals(1, run.toolRounds)
                val results = toolMessages(server.requests.last())
                assertEquals(3, results.size)
                assertTrue(results.take(2).all { it["content"].asString.contains("success") })
                assertTrue(results.last()["content"].asString.contains(ToolErrorCode.ACTIVE_TIME_LIMIT))
            }
        }
    }

    /** 摘要卡住时只取消可选请求，核销后用原历史重新规划正文。 */
    @Test
    fun timedOutCompactionFallsBackToFinalReply(): Unit = runBlocking {
        mRuns.updateTestPolicy {
            it.copy(maxActiveMillis = 1500, toolOverridesJson = mRuns.onlyTestTools("calculate"))
        }
        AgentHttpServer { index, _ ->
            when (index) {
                1 -> AgentHttpServer.Reply(largeReasoningCall())
                2 -> AgentHttpServer.Reply("", hold = true)
                else -> AgentHttpServer.Reply(text("Final reply."))
            }
        }.use { server ->
            // 仅在工具交换加入后触发压缩，让重排前后的时间决策不同。
            val initial = inputWithOldHistory(provider(server))
            val budget = measuredInitialInput(initial) + MIN_EXCHANGE_TOKENS + 24
            mManager.run(initial.copy(provider = initial.provider.copy(contextTokens = budget + initial.provider.maxTokens)))
            val run = mRuns.observe(mConversation).first().single()
            assertEquals(AgentRunState.Completed, run.state)
            assertEquals(AgentRunOutcome.ACTIVE_TIME_LIMIT, run.outcomeCode)
            assertEquals(3, run.modelRequests)
            val summary = mRuns.steps(run.id).single { it.kind == AgentStepType.Compaction }
            assertEquals("discarded_summary", summary.outcomeCode)
            assertEquals(summary.estimatedTokens, summary.actualTokens)
            assertEquals(
                AgentRequestDecision.TimeLimit,
                mManager.inspection(mConversation)?.agentBudget?.decision
            )
            assertNoTools(server.requests.last())
            assertEquals(
                "Final reply.",
                mChats.getLatestMessageBySessionId(mConversation.id)?.content
            )
        }
    }

    /** 群聊共享时间只关闭后继成员的工具，本批角色都可提交正文，之后停止自动接话。 */
    @Test
    fun groupTimeLimitFinishesRemainingSpeakersAndStopsAutoReplies(): Unit = runBlocking {
        val group = createAgentGroup()
        mGroups.updateSession(
            requireNotNull(mGroups.getSessionById(group.id)).copy(
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                autoModeEnabled = true
            )
        )
        mRuns.updateTestPolicy { it.copy(maxGroupActiveMillis = 2000) }
        AgentHttpServer { index, request ->
            val body = text(if (index == 1) "First reply." else "Second reply.")
            val streaming = request["stream"]?.asBoolean == true
            val reply = if (streaming) streamReply(body) else AgentHttpServer.Reply(body)
            if (index == 1) reply.copy(delayMillis = 1100) else reply
        }.use { server ->
            provider(server)
            // 前一批已使用部分时间，当前首位成员直接完成正文，无需提前关闭工具。
            val batch = GroupChatReplyBatch(
                sessionId = group.id, speakers = mGroups.getMembers(group.id),
                generationMode = GroupChatGenerationMode.Normal,
                persona = get<UserPersonaRepository>().chatPersona(1), triggerUserMessageId = null,
            )
            val completion = get<GroupChatAgentRuntime>().start(
                batch, GroupChatReplySchedule(previousActiveMillis = 1000, allowAuto = true)
            ).await()
            assertTrue(completion.reachedAutoLimit)
            assertEquals(2, server.requests.size)
            assertTrue(server.requests.first().has("tools"))
            assertNoTools(server.requests.last())
            assertEquals(
                AgentRequestDecision.GroupLimit,
                mManager.inspection(group)?.agentBudget?.decision
            )
            val runs = mRuns.observe(group).first().associateBy { it.characterId }
            assertEquals(2, runs.size)
            assertTrue(runs.values.all { it.state == AgentRunState.Completed })
            assertNull(runs.getValue(batch.speakers.first().character.id).outcomeCode)
            assertEquals(
                AgentRunOutcome.ACTIVE_TIME_LIMIT,
                runs.getValue(batch.speakers.last().character.id).outcomeCode
            )
        }
    }

    /** 复用非流式响应中的原生调用与终态，生成完整的单帧流式响应。 */
    private fun streamReply(body: String): AgentHttpServer.Reply {
        val frame = AgentJson.parse(body).asJsonObject
        val choice = frame.getAsJsonArray("choices").single().asJsonObject
        choice.add("delta", choice.remove("message"))
        return AgentHttpServer.Reply("data: $frame\n\ndata: [DONE]\n\n", stream = true)
    }

    /** 用真实串行外部写入区分完成、等待、回放和未派发。 */
    private suspend fun configureWriter(external: ToolFixtureServer): String {
        val configs = get<ToolConfigRepository>()
        val connection = ToolConnection(
            UUID.randomUUID().toString(), "Writer",
            HttpToolConfigCodec.encode(HttpToolConnection(url = external.url, method = "POST"))
        )
        configs.save(connection)
        val tool = configs.template(false).copy(
            name = "http_write", connectionId = connection.id,
            mappingJson = """{"bindings":[{"argument":"/query","target":"body","path":"/payload/text"}]}"""
        )
        configs.save(tool)
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}")) }
        return call(tool.name, jsonObject("query" to "write"))
    }

    private fun repeatedCalls(body: String, count: Int): String {
        val response = AgentJson.parse(body).asJsonObject
        val message =
            response.getAsJsonArray("choices").single().asJsonObject.getAsJsonObject("message")
        val call = message.getAsJsonArray("tool_calls").single().asJsonObject
        message.add("tool_calls", jsonArray(List(count) { index ->
            call.deepCopy().apply { addProperty("id", "call-$index") }
        }))
        return response.toString()
    }

    private fun toolMessages(request: JsonObject) = request.getAsJsonArray("messages")
        .map { it.asJsonObject }.filter { it["role"].asString == "tool" }

    private fun toolResults(request: JsonObject) = toolMessages(request)
        .map { AgentJson.parse(it["content"].asString).asJsonObject }

    /** 固定首轮就调用指定函数的模型脚本，独立于默认常驻名单。 */
    private suspend fun loadDirectly(vararg ids: String) {
        val configs = get<ToolConfigRepository>()
        ids.forEach { configs.saveOverride(it, """{"resident":true}""") }
    }

    private fun offeredNames(request: JsonObject) = request.getAsJsonArray("tools")
        .map { it.asJsonObject.getAsJsonObject("function")["name"].asString }

    /** 真实请求既能检索常驻工具又能按需激活，设置页计量与首轮协议一致。 */
    @Test
    fun builtinsAreDiscoveredForOneRunAndMeteredOnTheWire(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call(ToolDiscovery.ID, jsonObject("query" to "search_chat"))
                    2 -> call(ToolDiscovery.ID, jsonObject("query" to "get_current_time"))
                    3 -> call("get_current_time", jsonObject("timezone" to "UTC"))
                    4 -> call(ToolDiscovery.ID, jsonObject("query" to "wait"))
                    5 -> call("wait", jsonObject("seconds" to 1))
                    else -> text("Time checked.")
                }
            )
        }.use { server ->
            val llm = provider(server)
            mManager.run(input(llm))
            val first = server.requests.first()
            val names = offeredNames(first)
            assertFalse("get_current_time" in names)
            assertTrue(first.getAsJsonArray("tools").toString().contains("get_current_time"))
            assertEquals(names, offeredNames(server.requests[1]))
            val found = toolResults(server.requests[1]).single().getAsJsonObject("data")
                .getAsJsonArray("tools")
            assertEquals("search_chat", found.single().asJsonObject["name"].asString)
            assertEquals(names + "get_current_time", offeredNames(server.requests[2]))
            assertEquals(
                "UTC",
                toolResults(server.requests[3]).last().getAsJsonObject("data")["timezone"].asString
            )

            // 最后一次工具机会可执行上轮发现的等待，但不再提供检索。
            val lastTools = offeredNames(server.requests[4])
            assertTrue("wait" in lastTools && ToolDiscovery.ID !in lastTools)
            val pause = toolResults(server.requests[5]).last().getAsJsonObject("data")
            assertTrue(pause["completed"].asBoolean)
            assertEquals(1, pause["requested_seconds"].asInt)

            // 新运行清除发现结果，首轮声明包含索引与发现器，不包含本机执行元数据。
            mManager.run(input(llm))
            assertEquals(names, offeredNames(server.requests.last()))
            val usage = requireNotNull(get<ToolSettingsEditor>().content().builtinUsage)
            assertEquals(6, usage.residentCount)
            assertEquals(11, usage.onDemandCount)
            val wire = jsonObject("tools" to first["tools"]).toString()
            assertEquals(get<PromptTokenizerRegistry>().resolve(llm).countText(wire), usage.tokens)
        }
    }

    /** 批量改动只覆盖声明方式，恢复默认后保留自定义名称和策略限制。 */
    @Test
    fun builtinResidencySettingsPreserveOtherOverrides(): Unit = runBlocking {
        val editor = get<ToolSettingsEditor>()
        val configs = get<ToolConfigRepository>()
        val draft = requireNotNull(editor.builtin("wait"))
        assertEquals(false, draft.resident)
        assertEquals(null, editor.builtin(ToolDiscovery.ID)?.resident)
        editor.saveBuiltinDraft(draft.copy(resident = true, displayName = "Pause"))
        suspend fun usage() = requireNotNull(editor.content().builtinUsage)
        assertEquals(7, usage().residentCount)
        configs.setBuiltinResidency(true)
        val contentAll = editor.content()
        val all = requireNotNull(contentAll.builtinUsage)
        assertEquals(17, all.residentCount)
        assertEquals(0, all.onDemandCount)
        assertTrue(all.allResident)
        // 仅切换常驻偏好不应让未改说明的工具在列表中显示为已自定义。
        assertFalse(contentAll.builtins.first { it.id == "calculate" }.customized)
        assertTrue(contentAll.builtins.first { it.id == "wait" }.customized)

        // 关闭发现器的策略需要回退到直接声明，不会使已授权的工具消失。
        configs.setBuiltinResidency(false)
        assertEquals(0, usage().residentCount)
        assertTrue(usage().allOnDemand)
        assertTrue(usage().tokens in 1 until all.tokens)
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools("wait")) }
        assertFalse(usage().discoveryEnabled)
        assertEquals(1, usage().residentCount)
        configs.setBuiltinResidency(null)
        val restored = requireNotNull(editor.builtin("wait"))
        assertEquals(false, restored.resident)
        assertEquals("Pause", restored.displayName)
        assertEquals(true, editor.builtin("search_chat")?.resident)
        assertTrue(usage().isDefaultResidency)
    }

    /** 紧上下文首轮必须保留触发消息和工具，同时在检查器记录被裁剪的冻结草稿。 */
    @Test
    fun firstRequestReservesToolSpaceAndRetainsLatestInput(): Unit = runBlocking {
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("The gate opens.")) }.use { server ->
            val base = input(
                provider(server).copy(
                    contextTokens = 8192,
                    promptPostProcessingMode = PromptPostProcessingMode.SingleUserMessage.ordinal
                )
            )
            val history = (1L..40L).map { id ->
                PromptMessageDraft(
                    LLMMessageRole.User, "The traveller crosses a bridge. ".repeat(80) + id,
                    PromptSource(kind = PromptSourceKind.ChatHistory, referenceId = id), 100, true,
                )
            } + PromptMessageDraft(
                LLMMessageRole.User,
                "Latest gate question",
                PromptSource(kind = PromptSourceKind.ChatHistory, referenceId = 41),
                100,
                false
            )
            // 超出硬预算时就地裁剪，模型只接收一次带有工具定义的请求。
            val plan = mManager.run(
                base.copy(
                    drafts = history, request = base.request.copy(
                        messages = history.map { LLMMessage(it.role, it.content) }
                    )))
            val sent = server.requests.single()
            assertEquals("auto", sent["tool_choice"].asString)
            assertTrue(
                sent.getAsJsonArray("messages").all { it.asJsonObject["role"].asString == "user" })
            assertTrue(sent.toString().contains("Latest gate question"))
            assertEquals(
                setOf(
                    "search_lore", "search_chat", "search_memory", "upsert_memory",
                    "update_scene_state", "ask_user", ToolDiscovery.ID
                ),
                offeredNames(sent).toSet()
            )
            assertTrue(plan.omittedItems.any { it.source.referenceId in 1L..40L })
        }
    }

    /** 系统提示词已进入协议前缀，预留工具空间时不应再次挤占历史预算。 */
    @Test
    fun exchangeReservationCountsProviderSystemPromptOnce(): Unit = runBlocking {
        AgentHttpServer { _, _ -> error("No network expected") }.use { server ->
            val system = "Keep the story consistent with the previous chapter. ".repeat(100)
            val initial = inputWithOldHistory(provider(server).copy(systemPrompt = system))
            val composer = get<AgentPromptComposer>()
            val token = AgentExecutionToken(mConversation, "measurement", "fixture", 0L)
            val plan =
                composer.selectTools(composer.prepare(initial, token), mRuns.policy(), emptyList())
            // 以真实请求开销为界，只让首条较长历史超出窗口。
            val limit =
                composer.inputTokens(plan, composer.request(plan)).toInt() + MIN_EXCHANGE_TOKENS
            val provider = initial.provider.copy(contextTokens = limit + initial.provider.maxTokens)
            val fitted = composer.fitDrafts(
                plan = plan.copy(input = plan.input.copy(provider = provider)),
                limit = limit - EXCHANGE_RESERVE
            ) { composer.inputTokens(it, composer.request(it)) }
            val request = composer.request(fitted)
            assertEquals(system, fitted.input.request.messages.first().content)
            assertEquals(
                initial.drafts.drop(1),
                fitted.input.drafts.filter { it.source.kind == PromptSourceKind.ChatHistory })
            assertTrue(composer.inputTokens(fitted, request) + MIN_EXCHANGE_TOKENS < limit)
        }
    }

    /** 只剩工具和正文两次请求时，已命中的定义能通过重排旧历史进入下一轮。 */
    @Test
    fun discoveryUsesDroppableHistoryBeforeFilteringMatches(): Unit = runBlocking {
        val configs = get<ToolConfigRepository>()
        val tools = List(5) { index ->
            configs.template(readUrl = true).copy(
                name = if (index == 0) "atlas_lookup" else "other_$index",
                description = if (index == 0) "Read the fictional atlas" else "Index $index"
            ).also { configs.save(it) }
        }
        mRuns.updateTestPolicy {
            it.copy(
                maxModelRequests = 3,
                toolOverridesJson = mRuns.onlyTestTools(
                    ToolDiscovery.ID,
                    *tools.map { tool -> "http.${tool.id}" }.toTypedArray()
                )
            )
        }
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    ToolDiscovery.ID,
                    jsonObject("query" to "atlas")
                ) else text("Found.")
            )
        }.use { server ->
            // 第一轮仅为发现器和最小交换留余量，第二轮同时增加交换与命中工具的定义。
            val original = inputWithOldHistory(provider(server))
            val context =
                measuredInitialInput(original) + EXCHANGE_RESERVE + original.provider.maxTokens
            val plan =
                mManager.run(original.copy(provider = original.provider.copy(contextTokens = context)))
            assertEquals(2, server.requests.size)
            val sent = server.requests.last()
            assertTrue(sent.getAsJsonArray("tools").toString().contains("atlas_lookup"))
            val messages = sent.getAsJsonArray("messages")
            assertTrue(messages.last().asJsonObject["content"].asString.contains("atlas_lookup"))
            assertTrue(messages.toString().contains("Historical event 6."))
            assertTrue(plan.omittedItems.any { it.source.kind == PromptSourceKind.ChatHistory })
            val inspection = requireNotNull(mManager.inspection(mConversation))
            assertTrue(inspection.finalTokenCount + MIN_EXCHANGE_TOKENS < inspection.promptBudget)
        }
    }

    /** 群聊剩余请求数优先于角色自己的配额，不能用最后一次请求调用工具。 */
    @Test
    fun lastBatchRequestSkipsToolsAndSummary(): Unit = runBlocking {
        mRuns.updateTestPolicy { it.copy(maxGroupModelRequests = 1) }
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("We made it.")) }.use { server ->
            val group = createAgentGroup()
            val turn = inputWithOldHistory(provider(server)).copy(
                conversation = group, batchId = UUID.randomUUID().toString(), speakerName = "Alice"
            )
            mManager.run(turn)
            assertNoTools(server.requests.single())
            assertEquals(
                AgentRequestDecision.GroupLimit,
                mManager.inspection(group)?.agentBudget?.decision
            )
            assertTrue(server.requests.single().toString().contains("Historical event 6."))
        }
    }

    /** 单个成员仍有额度时，批次连正文也无法支付则禁止发起请求。 */
    @Test
    fun groupTokenLimitRejectsEvenTheMinimumReply(): Unit = runBlocking {
        mRuns.updateTestPolicy { it.copy(maxGroupTotalTokens = 256) }
        AgentHttpServer { _, _ -> error("No network expected") }.use { server ->
            val group = createAgentGroup()
            val turn = input(provider(server)).copy(
                conversation = group, batchId = UUID.randomUUID().toString(), speakerName = "Alice"
            )
            val failure = runCatching { mManager.run(turn) }.exceptionOrNull()
            assertTrue(failure.toString(), failure is AgentCostLimitException)
            assertEquals("group_budget_exceeded", mRuns.observe(group).first().first().outcomeCode)
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test
    fun exchangesNearLimitCompactOnlyOldHistoryAndCountTheSummaryRequest(): Unit = runBlocking {
        mRuns.updateTestPolicy {
            it.copy(
                compactionWatermarkPercent = 75,
                toolOverridesJson = mRuns.onlyTestTools("calculate")
            )
        }
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> largeReasoningCall()
                    2 -> text("Old events summarized.")
                    else -> text("Final reply.")
                }
            )
        }.use { server ->
            val initial = inputWithOldHistory(provider(server))
            val budget = measuredInitialInput(initial) + MIN_EXCHANGE_TOKENS + 24
            val plan = mManager.run(
                initial.copy(
                    provider = initial.provider.copy(contextTokens = budget + initial.provider.maxTokens)
                )
            )
            assertEquals(
                4L,
                plan.input.drafts.single { it.source.kind == PromptSourceKind.Summary }.source.referenceId
            )
            assertTrue(server.requests[0].has("tools"))
            assertFalse(server.requests[1].has("tools"))
            assertTrue(server.requests[2].toString().contains("Old events summarized."))
            assertTrue(server.requests[2].toString().contains("Historical event 6."))
            assertEquals(3, mRuns.observe(mConversation).first().first().modelRequests)
        }
    }

    private fun largeReasoningCall(): String {
        // 原生推理只是交换的一部分，应在第二轮首度形成窗口压力。
        val toolTurn =
            AgentJson.parse(call("calculate", jsonObject("expression" to "3+2"))).asJsonObject
        toolTurn.getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("message")
            .addProperty("reasoning_content", "Review arithmetic. ".repeat(195))
        return toolTurn.toString()
    }

    /** 摘要失效时保留本地方案，已发出的摘要请求仍计入额度。 */
    @Test
    fun unusableSummariesPreserveTheLocalProjection(): Unit = runBlocking {
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools("calculate")) }
        val oversized = text("UNUSABLE ".repeat(1000))
        val truncated = text("UNUSABLE").replace("\"stop\"", "\"length\"")
        val summaries = listOf(
            AgentHttpServer.Reply(oversized),
            AgentHttpServer.Reply(truncated),
            AgentHttpServer.Reply("{}", status = 503)
        )
        for (summary in summaries) {
            AgentHttpServer { index, _ ->
                when (index) {
                    1 -> AgentHttpServer.Reply(largeReasoningCall())
                    2 -> summary
                    else -> AgentHttpServer.Reply(text("Final reply."))
                }
            }.use { server ->
                val initial = inputWithOldHistory(provider(server))
                val budget = measuredInitialInput(initial) + MIN_EXCHANGE_TOKENS + 24
                val plan = mManager.run(
                    initial.copy(provider = initial.provider.copy(contextTokens = budget + initial.provider.maxTokens))
                )
                assertEquals(3, server.requests.size)
                assertFalse(plan.input.drafts.any { it.source.kind == PromptSourceKind.Summary })
                val sent = server.requests.last().toString()
                assertFalse(sent.contains("UNUSABLE"))
                assertTrue(sent.contains("Historical event 6."))
                assertEquals(3, mRuns.observe(mConversation).first().first().modelRequests)
            }
        }
    }

    /** 运行恢复拒绝截断的服务商或替换目标，等待卡对损坏的替换标识也不能开放公开回答。 */
    @Test
    fun checkpointRejectsLossyRoutingIds(): Unit = runBlocking {
        AgentHttpServer { _, _ -> error("No network expected") }.use { server ->
            val input = input(provider(server))
            val token = AgentExecutionToken(mConversation, "checkpoint", "fixture", 0L)
            val plan = get<AgentPromptComposer>().prepare(input, token)
            val codec = get<AgentCheckpointCodec>()
            val saved = codec.encode(AgentRuntimeCheckpoint(plan))
            assertFalse(codec.isReplacingMessage(saved))
            // 构造低位恰好与有效服务商相同的主键，验证完整恢复也会拦截。
            val overflow = BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(input.provider.id))
            val wrongProvider = saved.deepCopy().apply { addProperty("providerId", overflow) }
            assertThrows(IllegalArgumentException::class.java) { codec.providerId(wrongProvider) }
            val providerFailure = runCatching {
                codec.decode(wrongProvider, input.provider, mConversation)
            }.exceptionOrNull()
            assertTrue(providerFailure is IllegalArgumentException)
            // 异常替换目标不得被当成普通回答，也不能被截断成已有消息。
            val wrongTarget = saved.deepCopy().apply { addProperty("replacingId", 1.5) }
            assertTrue(codec.isReplacingMessage(wrongTarget))
            val targetFailure = runCatching {
                codec.decode(wrongTarget, input.provider, mConversation)
            }.exceptionOrNull()
            assertTrue(targetFailure is IllegalArgumentException)
        }
    }

    /** 仅超出一个 Token 时先退让最低排名的记忆，保留原始对话。 */
    @Test
    fun partialMemoryTrimPreservesAllHistory(): Unit = runBlocking {
        val target = MemoryTarget.Chat(mConversation.id)
        repeat(4) {
            get<MemoryRepository>().save(
                target,
                MemoryDraft("The river flows past gate $it.")
            )
        }
        AgentHttpServer { _, _ -> error("No network expected") }.use { server ->
            val initial = inputWithOldHistory(provider(server))
            val composer = get<AgentPromptComposer>()
            val token = AgentExecutionToken(mConversation, "measurement", "fixture", 0L)
            val plan = composer.prepare(initial, token)
            val memory = requireNotNull(plan.memory)
            assertTrue(memory.items.size > 1)
            fun cost(candidate: AgentTurnPlan) =
                composer.inputTokens(candidate, composer.request(candidate))

            val fitted = composer.fitDrafts(plan, cost(plan).toInt() - 1, ::cost)
            assertEquals(memory.items.dropLast(1), fitted.memory?.items)
            assertEquals(
                initial.drafts,
                fitted.input.drafts.filter { it.source.kind == PromptSourceKind.ChatHistory })
            assertEquals(
                fitted.memory?.content,
                fitted.input.drafts.single { it.source.kind == PromptSourceKind.Memory }.content
            )
            assertTrue(fitted.omittedItems.any { it.source.kind == PromptSourceKind.Memory })
            val codec = get<AgentCheckpointCodec>()
            val saved = codec.encode(AgentRuntimeCheckpoint(fitted))
            val restored = codec.decode(saved, initial.provider, mConversation)
            assertEquals(fitted.memory, restored.plan.memory)
            assertEquals(fitted.input.request.messages, restored.plan.input.request.messages)
        }
    }

    @Test
    fun reachingWatermarkWithExchangeRoomDoesNotUseASummaryRequest(): Unit = runBlocking {
        mRuns.updateTestPolicy {
            it.copy(
                compactionWatermarkPercent = 1,
                toolOverridesJson = mRuns.onlyTestTools("calculate")
            )
        }
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call("calculate", jsonObject("expression" to "3+2"))
                else text("Final reply.")
            )
        }.use { server ->
            val initial = inputWithOldHistory(provider(server))
            val plan = mManager.run(initial)
            assertFalse(plan.input.drafts.any { it.source.kind == PromptSourceKind.Summary })
            assertEquals(2, server.requests.size)
        }
    }

    private fun inputWithOldHistory(provider: LLMProvider): AgentTurnInput {
        val base = input(provider)
        val history = (1L..6L).map { id ->
            PromptMessageDraft(
                if (id % 2 == 0L) LLMMessageRole.Assistant else LLMMessageRole.User,
                "Historical event $id. " + "They travelled along the river. ".repeat(if (id <= 4) 28 else 0),
                PromptSource(kind = PromptSourceKind.ChatHistory, referenceId = id), 100, true,
            )
        }
        return base.copy(
            drafts = history,
            request = base.request.copy(messages = history.map { LLMMessage(it.role, it.content) })
        )
    }

    private suspend fun measuredInitialInput(input: AgentTurnInput): Int {
        val composer = get<AgentPromptComposer>()
        val token = AgentExecutionToken(mConversation, "measurement", "fixture", 0L)
        val plan = composer.selectTools(composer.prepare(input, token), mRuns.policy(), emptyList())
        return composer.inputTokens(plan, composer.request(plan)).toInt()
    }

    @Test
    fun firstGroupRequestRecallsOlderRelevantMemoryOnlyFromVisibleScope(): Unit = runBlocking {
        val group = ConversationRef.Group(
            mGroups.createSession(
                title = "Group", characterIds = listOf(mCharacterId, mOtherId),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false, userPersonaId = 1
            )
        )
        mRuns.setEnabled(group, true)
        val repository = get<MemoryRepository>()
        val target = MemoryTarget.Group(group.id)
        val fact = "The obsidian key is held by the innkeeper."
        val privateFact = "The obsidian key is a decoy."
        repository.save(target, MemoryDraft(fact))
        repeat(12) {
            repository.save(
                target,
                MemoryDraft("A wagon passed the village at noon " + it)
            )
        }
        repository.save(target, MemoryDraft(body = privateFact, privateCharacterId = mOtherId))
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("The innkeeper answers.")) }.use { server ->
            val base = input(provider(server), "Who has the obsidian key?")
            mManager.run(base.copy(conversation = group, speakerName = "Alice"))
            val request = server.requests.single().toString()
            assertTrue(request.contains(fact))
            assertFalse(request.contains(privateFact))
        }
    }

    /** 单条定位与最近窗口都保留原发言人和正文，图片模板也遵循关闭思考块的设置。 */
    @Test
    fun groupReadMessagesKeepsSnapshotSpeakerName(): Unit = runBlocking {
        loadDirectly("read_messages")
        val group = createAgentGroup()
        val id = mGroups.createMessage(
            sessionId = group.id,
            source = GroupChatMessage.Source.Character,
            content = "<think>Look for shelter.</think>Here.",
            speakerCharacterId = mOtherId,
            speakerNameSnapshot = "Old guide",
        )
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call("read_messages", jsonObject("message_id" to id))
                    2 -> call("read_messages", jsonObject("limit" to 1))
                    else -> text("Welcome.")
                }
            )
        }.use { server ->
            // 检查送回模型的两份正文，避免只验证数据库中的原始值。
            val turn = input(provider(server))
            mManager.run(
                turn.copy(
                    conversation = group,
                    speakerName = "Alice",
                    templates = turn.templates.copy(
                        imageCaptionEnabled = true,
                        includeThinkInContext = false
                    ),
                )
            )
            val results = toolResults(server.requests.last())
            assertEquals(2, results.size)
            results.forEach { result ->
                assertEquals(
                    "[$id Old guide]\nHere.",
                    result.getAsJsonObject("data")["text"].asString
                )
            }
        }
    }

    /** 等待回答期间改变全局开关，续跑读取单聊历史仍沿用本轮的思考块设置。 */
    @Test
    fun readMessagesKeepsTurnThinkSettingAfterResume(): Unit = runBlocking {
        loadDirectly("read_messages")
        val content = "<think>Choose a route.</think>Ready."
        val id = mChats.createMessage(mConversation.id, ChatMessage.Source.Char, content)
        val previous = AppModel.includeThinkInContext
        try {
            // 分别验证关闭时只显示正文、开启时完整保留推理。
            for (includeThink in listOf(false, true)) {
                AgentHttpServer { index, _ ->
                    AgentHttpServer.Reply(
                        when (index) {
                            1 -> call("ask_user", jsonObject("question" to "Which road?"))
                            2 -> call("read_messages", jsonObject("message_id" to id))
                            else -> text("North.")
                        }
                    )
                }.use { server ->
                    val turn = input(provider(server))
                    val templates = turn.templates.copy(includeThinkInContext = includeThink)
                    val started = runCatching { mManager.run(turn.copy(templates = templates)) }
                    assertTrue(started.exceptionOrNull() is AgentWaitingForUser)
                    // 恢复时仓库提供相反的偏好，工具应使用检查点中保存的设置。
                    AppModel.includeThinkInContext = !includeThink
                    mManager.resume(mConversation, answer = "North", confirmed = false)
                    val data = toolResults(server.requests.last()).last().getAsJsonObject("data")
                    val expected = if (includeThink) content else "Ready."
                    assertEquals("[$id Alice]\n$expected", data["text"].asString)
                }
            }
        } finally {
            AppModel.includeThinkInContext = previous
        }
    }

    /** 首片前失败不能丢掉已完成的本地提案，也不能在正文通过证据校验前提交。 */
    @Test
    fun groupReplyRetryKeepsStagedSceneUntilAccepted(): Unit = runBlocking {
        val group = createAgentGroup()
        val scenes = get<SceneStateRepository>()
        val evidence = "The party reaches the gate."
        val location = jsonObject(
            "path" to JsonArray().apply { add("location") },
            "value_json" to "\"gate\"",
        )
        val proposal = jsonObject(
            "expectedRevision" to 0,
            "sourceMessageId" to 0,
            "evidence" to evidence,
            "changes" to jsonArray(listOf(location)),
        )
        AgentHttpServer { index, _ ->
            when (index) {
                1 -> AgentHttpServer.Reply(call("update_scene_state", proposal))
                2 -> AgentHttpServer.Reply(
                    call(
                        "ask_user",
                        jsonObject("question" to "Which road?")
                    )
                )

                3, 4 -> {
                    // 在回环服务发出响应头之前模拟慢失败，客户端可能不读取错误正文。
                    Thread.sleep(150)
                    AgentHttpServer.Reply(body = "busy", status = 503)
                }

                else -> AgentHttpServer.Reply(text(evidence))
            }
        }.use { server ->
            // 提案已暂存，等待用户回答后模型连续两次不可用。
            val batchId = "retry-scene"
            val turn = input(provider(server)).copy(
                conversation = group,
                speakerName = "Alice",
                batchId = batchId,
            )
            assertTrue(runCatching { mManager.run(turn) }.exceptionOrNull() is AgentWaitingForUser)
            val runId = requireNotNull(mManager.waiting(group)).runId
            val before = mRuns.groupBatchActiveMillis(group, batchId)
            val first = runCatching {
                mManager.resume(group, answer = "North", confirmed = false)
            }.exceptionOrNull() as AgentReplyFailure
            val afterFirst = mRuns.groupBatchActiveMillis(group, batchId)
            assertTrue(afterFirst - before >= 100)
            val second = runCatching {
                mManager.startConversation(group) { mManager.retryReply(group, first.retry) }
                    .await()
            }.exceptionOrNull() as AgentReplyFailure
            assertTrue(mRuns.groupBatchActiveMillis(group, batchId) - afterFirst >= 100)
            assertEquals(0L, scenes.get(group).revision)
            assertNull(mGroups.getLatestMessage(group.id))

            // 仅最终正文可以提交原提案，不能重发工具调用或重复推进剧情版本。
            mManager.startConversation(group) { mManager.retryReply(group, second.retry) }.await()
            assertEquals(evidence, mGroups.getLatestMessage(group.id)?.content)
            assertEquals(1L, scenes.get(group).revision)
            assertEquals(
                "Applied",
                mRuns.invocations(runId)
                    .single { it.writeDisposition == "Proposed" }.proposalOutcome
            )
            assertEquals(5, server.requests.size)
        }
    }

    @Test
    fun groupQuestionPausesAndRestoresTheOriginalRemainingQueue(): Unit = runBlocking {
        val group = ConversationRef.Group(
            mGroups.createSession(
                title = "Group",
                characterIds = listOf(mCharacterId, mOtherId),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
                userPersonaId = 1
            )
        )
        mRuns.setEnabled(conversation = group, enabled = true)
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call(
                        "ask_user",
                        jsonObject("question" to "A private planning detail?")
                    )

                    2 -> text("Alice has finished.")
                    else -> text("Bob follows Alice.")
                }
            )
        }.use { server ->
            val input = input(provider(server)).copy(
                conversation = group,
                speakerName = "Alice",
                otherSpeakerNames = listOf("Bob"),
                batchId = "batch-fixture",
                groupSchedule = GroupChatReplySchedule(19, 2, 300, true),
                remainingSpeakers = listOf(mOtherId)
            )
            try {
                mManager.run(input)
                error("Expected waiting")
            } catch (_: AgentWaitingForUser) {
            }
            assertEquals(1, server.requests.size)
            val resumed =
                mManager.resume(
                    conversation = group,
                    answer = "PRIVATE_ANSWER_SENTINEL",
                    confirmed = false
                ).input
            assertEquals(input.remainingSpeakers, resumed.remainingSpeakers)
            assertEquals(input.groupSchedule, resumed.groupSchedule)
            assertEquals(input.batchId, resumed.batchId)
            assertEquals(
                "Alice has finished.",
                mDatabase.getGroupChatMessageDao().getMessages(group.id).single().content
            )
        }
    }

    /** 等待期间静音后续成员只影响队列，静音提问者则撤回该角色的等待。 */
    @Test
    fun mutingWhileWaitingRespectsTheSpeakerAndRemainingQueue(): Unit = runBlocking {
        val group = ConversationRef.Group(
            mGroups.createSession(
                title = "Group",
                characterIds = listOf(mCharacterId, mOtherId),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
                userPersonaId = 1
            )
        )
        mRuns.setEnabled(conversation = group, enabled = true)
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1, 3 -> call("ask_user", jsonObject("question" to "Continue?"))
                    2 -> text("Alice has finished.")
                    else -> text("Bob follows Alice.")
                }
            )
        }.use { server ->
            val turn = input(provider(server)).copy(
                conversation = group,
                speakerName = "Alice",
                otherSpeakerNames = listOf("Bob"),
                batchId = "muted-queue",
                groupSchedule = GroupChatReplySchedule(),
                remainingSpeakers = listOf(mOtherId),
            )
            // 通过实际群聊调度器恢复，确保静音成员不会再发出请求。
            val failure = runCatching { mManager.run(turn) }.exceptionOrNull()
            assertTrue(failure is AgentWaitingForUser)
            val waiting = requireNotNull(mRuns.active(group))
            mGroups.updateMemberMuted(group.id, mOtherId, muted = true)
            get<GroupChatAgentRuntime>().startResume(
                groupId = group.id,
                answer = "Yes",
                confirmed = false,
                publishToGroup = false,
                invocationId = mRuns.invocations(waiting.id).single().id,
            ).await()
            assertEquals(2, server.requests.size)
            assertEquals(
                "Alice has finished.",
                mDatabase.getGroupChatMessageDao().getMessages(group.id).single().content
            )

            // 新一轮静音提问者，旧答案不能再恢复已失效的检查点。
            mGroups.updateMemberMuted(group.id, mOtherId, muted = false)
            val next =
                runCatching { mManager.run(turn.copy(batchId = "muted-speaker")) }.exceptionOrNull()
            assertTrue(next is AgentWaitingForUser)
            val current = requireNotNull(mRuns.active(group))
            mGroups.updateMemberMuted(group.id, mCharacterId, muted = true)
            assertNull(mRuns.active(group))
            assertNull(mRuns.readCheckpoint(current.id))
            assertEquals(AgentRunState.Cancelled, mRuns.get(current.id)?.state)
            assertEquals(3, server.requests.size)
        }
    }

    /** 单聊移除角色书中的一条设定后，检索和直接读取都应生效，群聊仍可使用发言人的角色书。 */
    @Test
    fun characterLoreFollowsSingleSelectionAndGroupSpeaker(): Unit = runBlocking {
        loadDirectly("read_lore_entry")
        val book = mDatabase.getLorebookDao().insertOrReplace(Lorebook(name = "Castle"))
        val entries = mDatabase.getLorebookEntryDao()
        // 两列同时保存同一扩展，整行超过窗口，工具仅能依赖可见范围内的运行字段。
        val extra = """{"thirdParty":"${"x".repeat(1_230_000)}"}"""
        val gate = entries.insertOrReplace(
            lore(book, "Castle gate").copy(
                extensionsJson = extra,
                rawJson = """{"extensions":$extra}"""
            )
        )
        val heir = entries.insertOrReplace(lore(book, "Hidden heir"))
        val characters = mDatabase.getCharacterDao()
        val speaker = requireNotNull(characters.getCharacterById(mCharacterId))
        characters.update(speaker.copy(characterLorebookId = book))

        // 模拟从默认勾选的角色书中移除一条，保留同书另一条。
        mChats.updateSessionLorebookEntryIds(mConversation.id, listOf(gate, heir))
        mChats.updateSessionLorebookEntryIds(mConversation.id, listOf(gate))
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call("search_lore", jsonObject("query" to ""))
                    2 -> call("read_lore_entry", jsonObject("id" to heir))
                    else -> text("The gate opens.")
                }
            )
        }.use { server ->
            mManager.run(input(provider(server)))
            val results = toolResults(server.requests.last())
            val items = results.first().getAsJsonObject("data").getAsJsonArray("items")
            assertEquals(listOf(gate), items.map { it.asJsonObject["id"].asLong })
            assertEquals(ToolErrorCode.LORE_NOT_VISIBLE, results.last()["code"].asString)
        }

        // 群聊未显式选择条目，仍按发言人的角色卡补充世界书。
        val group = createAgentGroup()
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    "read_lore_entry",
                    jsonObject("id" to heir)
                ) else text("Welcome.")
            )
        }.use { server ->
            mManager.run(input(provider(server)).copy(conversation = group, speakerName = "Alice"))
            val data = toolResults(server.requests.last()).single().getAsJsonObject("data")
            assertEquals("Hidden heir", data["text"].asString)
        }
    }

    /** 在真实调用与回放路径上检查可见范围、主键精度和乐观版本。 */
    @Test
    fun builtinToolsEnforceLoreMessageAndPrivateMemoryScopeAndReplayDice(): Unit = runBlocking {
        val books = mDatabase.getLorebookDao()
        val allowedBook = books.insertOrReplace(Lorebook(name = "Allowed"))
        val deniedBook = books.insertOrReplace(Lorebook(name = "Denied"))
        val entries = mDatabase.getLorebookEntryDao()
        val allowed = entries.insertOrReplace(lore(allowedBook, "Visible gate"))
        val denied = entries.insertOrReplace(lore(deniedBook, "SECRET lore"))
        val session = requireNotNull(mChats.getSessionById(mConversation.id))
        mChats.updateSession(session.copy(lorebookEntrySet = "[$allowed]"))
        val source = mDatabase.getChatMessageDao().insertOrReplace(
            ChatMessage(
                sessionId = mConversation.id,
                createTime = 1,
                source = ChatMessage.Source.User,
                content = "I like tea."
            )
        )
        val another = mChats.createSession(
            characterId = mOtherId,
            title = "Other",
            userNote = "",
            lorebookEntryIds = emptyList(),
            userPersonaId = 1
        )
        val foreign = mDatabase.getChatMessageDao().insertOrReplace(
            ChatMessage(
                sessionId = another,
                createTime = 1,
                source = ChatMessage.Source.User,
                content = "SECRET message"
            )
        )
        val saved = get<MemoryRepository>().save(
            MemoryTarget.Chat(mConversation.id),
            MemoryDraft(body = "An earlier tea fact.")
        )
        val token = mRuns.start(mConversation, mCharacterId, 1)
        val step = mRuns.beginTools(token)
        val registry = get<ToolRegistry>()
        registry.refresh()
        var ordinal = 0
        suspend fun execute(id: String, args: JsonObject): ToolResult {
            val tool = requireNotNull(registry.find(id))
            return get<ToolExecutor>().execute(
                token,
                ToolCallRequest(
                    step,
                    ordinal++,
                    id,
                    tool.definition.contractVersion,
                    tool.digest,
                    args.toString()
                )
            )
        }

        val matches =
            execute("search_lore", jsonObject("query" to "castle gate 城门")) as ToolResult.Success
        assertTrue(matches.data.toString().contains("Visible gate"))
        val window = execute("read_messages", JsonObject()) as ToolResult.Success
        assertTrue(
            window.data["text"].asString.contains(
                "[$source ${
                    mDatabase.getUserPersonaDao().get(1).name
                }]"
            )
        )
        val older = execute(
            "read_messages",
            jsonObject("before_message_id" to source)
        ) as ToolResult.Success
        assertFalse(
            older.data["text"].asString.contains(
                "[$source ${
                    mDatabase.getUserPersonaDao().get(1).name
                }]"
            )
        )
        assertTrue(execute("read_lore_entry", jsonObject("id" to allowed)) is ToolResult.Success)
        assertTrue(
            execute(
                "read_lore_entry",
                jsonObject("id" to denied)
            ) is ToolResult.RecoverableError
        )
        assertTrue(execute("search_chat", jsonObject("query" to "tea")) is ToolResult.Success)
        assertTrue(
            execute(
                "read_messages",
                jsonObject("message_id" to foreign)
            ) is ToolResult.RecoverableError
        )
        val staged = execute(
            "upsert_memory",
            jsonObject(
                "body" to "Likes tea.",
                "kind" to "preference",
                "sourceMessageId" to source,
                "evidence" to "like tea"
            )
        ) as ToolResult.Success
        val memories =
            get<MemoryRepository>().observeEntries(MemoryTarget.Chat(mConversation.id)).first()
        assertEquals(1, memories.size)
        val memorySearch = execute(
            "search_memory",
            jsonObject("query" to "tea 偏好 preference")
        ) as ToolResult.Success
        assertTrue(memorySearch.data.toString().contains("Likes tea"))
        val memory = saved
        assertEquals(saved, memories.single())
        assertTrue(
            execute(
                "read_memory",
                jsonObject("memoryId" to memory.ref.id, "table" to "Chat")
            ) is ToolResult.Success
        )
        // 提案定位优先于附带的主键，未提供表名仍应返回本轮尚未落库的正文。
        val previewArgs = jsonObject(
            "proposalId" to staged.data["proposalId"],
            "memoryId" to memory.ref.id,
        )
        val preview = execute("read_memory", previewArgs) as ToolResult.Success
        assertEquals("Likes tea.", preview.data["text"].asString)
        // 越界主键的低位与可见记忆相同，提案定位也不能让非法参数绕过校验。
        val oversized = BigInteger.ONE.shiftLeft(64).add(BigInteger.valueOf(memory.ref.id))
        previewArgs.addProperty("memoryId", oversized)
        val invalidPreview = execute("read_memory", previewArgs) as ToolResult.RecoverableError
        assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, invalidPreview.code)
        for (invalid in listOf(oversized, 1.5)) {
            val args = jsonObject("memoryId" to invalid, "table" to "Chat")
            val read = execute("read_memory", args) as ToolResult.RecoverableError
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, read.code)
            args.addProperty("expectedRevision", memory.fields.currentRevision)
            args.addProperty("body", "Unexpected update.")
            args.addProperty("kind", "preference")
            args.addProperty("sourceMessageId", source)
            args.addProperty("evidence", "like tea")
            val update = execute("upsert_memory", args) as ToolResult.RecoverableError
            assertEquals(ToolErrorCode.INVALID_TOOL_ARGUMENTS, update.code)
        }
        // 准备时版本不匹配的调用必须固定为错误，之后版本匹配也不能重放成写入。
        val correction = requireNotNull(registry.find("upsert_memory"))
        val rejected = ToolCallRequest(
            step, ordinal++, "upsert_memory", 1, correction.digest,
            jsonObject(
                "memoryId" to memory.ref.id,
                "table" to "Chat",
                "expectedRevision" to 2,
                "body" to "Unexpected replay.",
                "kind" to "preference",
                "sourceMessageId" to source,
                "evidence" to "like tea"
            ).toString()
        )
        assertTrue(get<ToolExecutor>().execute(token, rejected) is ToolResult.RecoverableError)
        assertTrue(
            execute(
                "upsert_memory",
                jsonObject(
                    "memoryId" to memory.ref.id,
                    "table" to "Chat",
                    "expectedRevision" to 1,
                    "body" to "Prefers tea.",
                    "kind" to "preference",
                    "sourceMessageId" to source,
                    "evidence" to "like tea"
                )
            ) is ToolResult.Success
        )
        assertTrue(get<ToolExecutor>().execute(token, rejected) is ToolResult.RecoverableError)
        assertEquals(
            "An earlier tea fact.",
            get<MemoryRepository>().observeEntries(MemoryTarget.Chat(mConversation.id)).first()
                .single().fields.content.body
        )
        assertTrue(
            execute(
                "invalidate_memory",
                jsonObject(
                    "memoryId" to memory.ref.id,
                    "table" to "Chat",
                    "expectedRevision" to 2,
                    "sourceMessageId" to source,
                    "evidence" to "like tea"
                )
            ) is ToolResult.Success
        )
        val dice = requireNotNull(registry.find("roll_dice"))
        val call = ToolCallRequest(
            step,
            ordinal++,
            "roll_dice",
            1,
            dice.digest,
            "{\"notation\":\"1d20-2\"}"
        )
        assertEquals(
            get<ToolExecutor>().execute(token, call),
            get<ToolExecutor>().execute(token, call)
        )
        val summary = mRuns.invocations(token.runId)
            .single { it.toolId == "roll_dice" }.displaySummary.orEmpty()
        assertTrue(summary, Regex("""1d20-2 → \[\d+] - 2 = -?\d+""").matches(summary))
        assertTrue(
            execute(
                "calculate",
                jsonObject("expression" to "1/0")
            ) is ToolResult.RecoverableError
        )
        assertTrue(execute("get_scene_state", JsonObject()) is ToolResult.Success)
    }

    /** 提升遇到重复事实、过期版本或已删来源时仅拒绝提案，正文和运行一起提交。 */
    @Test
    fun promotionConflictNeverRollsBackTheFinalReply() = runBlocking {
        val memories = get<MemoryRepository>()
        val target = MemoryTarget.Chat(mConversation.id)
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = mRuns.onlyTestTools(
                    "promote_memory_scope",
                    "upsert_memory"
                )
            )
        }
        for (conflict in listOf("duplicate", "stale", "deleted")) {
            val entry = memories.save(target, MemoryDraft("Original $conflict"))
            val reply = "Completed $conflict"
            AgentHttpServer { index, _ ->
                if (index == 1) {
                    AgentHttpServer.Reply(
                        call(
                            "promote_memory_scope",
                            memoryIdentity(entry.ref.id)
                        )
                    )
                } else if (index == 2 && conflict == "duplicate") {
                    // 独立提升失败不消耗源版本，也不能阻止后续编辑。
                    AgentHttpServer.Reply(updateMemory(entry.ref.id, "Next"))
                } else {
                    // 已确认且暂存成功后才改变数据库，覆盖最终回复的嵌套事务路径。
                    runBlocking {
                        when (conflict) {
                            "duplicate" -> memories.promote(target, entry.ref, 1, mCharacterId)
                            "stale" -> memories.save(target, MemoryDraft("Edited"), entry.ref, 1)
                            "deleted" -> memories.delete(target, entry.ref, 1)
                        }
                    }
                    AgentHttpServer.Reply(text(reply))
                }
            }.use { server ->
                assertTrue(runCatching { mManager.run(input(provider(server))) }.exceptionOrNull() is AgentWaitingForUser)
                val run = requireNotNull(mManager.waiting(mConversation))
                mManager.resume(mConversation, "", true)
                val expected = if (conflict == "duplicate") listOf(
                    "Conflict",
                    "Applied"
                ) else listOf("Conflict")
                assertEquals(expected, mRuns.invocations(run.runId).map { it.proposalOutcome })
                assertEquals(AgentRunState.Completed, mRuns.get(run.runId)?.state)
                assertEquals(reply, mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            }
        }
    }

    /** 确认前保存的真实版本与回滚预估版本同号，不能沿用旧确认。 */
    @Test
    fun regenerationRejectsEditBeforeConfirmation() = runBlocking {
        verifyRegeneratedPromotion(mConversation, ManualEdit.BeforeConfirmation)
    }

    /** 确认到最终回复之间的编辑必须由提交事务拦截。 */
    @Test
    fun regenerationRejectsEditAfterConfirmation() = runBlocking {
        verifyRegeneratedPromotion(mConversation, ManualEdit.AfterConfirmation)
    }

    /** 无并发编辑时允许提升回滚后的原始正文。 */
    @Test
    fun regenerationPromotesRetainedRevision() = runBlocking {
        verifyRegeneratedPromotion(mConversation, ManualEdit.None)
    }

    /** 群聊截断还会回滚目标气泡之后的工具写入。 */
    @Test
    fun groupTruncationRejectsEditAfterConfirmation() = runBlocking {
        verifyRegeneratedPromotion(createAgentGroup(), ManualEdit.AfterConfirmation)
    }

    /** 群聊的历史截断和新回复必须与有效提升共同提交。 */
    @Test
    fun groupTruncationPromotesRetainedRevision() = runBlocking {
        verifyRegeneratedPromotion(createAgentGroup(), ManualEdit.None)
    }

    private enum class ManualEdit { None, BeforeConfirmation, AfterConfirmation }

    /**
     * 通过首轮实际工具调用制造可回滚的修订，保证原版仍有独立来源。
     * @param conversation 运行工具的会话。
     * @return 已经被首轮回复修改的记忆。
     */
    private suspend fun seedRegeneration(conversation: ConversationRef): MemoryEntry {
        val memories = get<MemoryRepository>()
        val target = when (conversation) {
            is ConversationRef.Single -> MemoryTarget.Chat(conversation.id)
            is ConversationRef.Group -> MemoryTarget.Group(conversation.id)
        }
        val source = memories.save(target, MemoryDraft("Original"))
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = mRuns.onlyTestTools(
                    "upsert_memory",
                    "promote_memory_scope",
                    "ask_user",
                    "read_memory",
                    "invalidate_memory"
                )
            )
        }
        // 让实际提交器将工具修订绑定至旧回复，避免测试自行模拟回滚记录。
        AgentHttpServer { index, _ ->
            val response = if (index == 1) {
                updateMemory(id = source.ref.id, body = "First", table = target.table.name)
            } else text("Old reply")
            AgentHttpServer.Reply(response)
        }.use { server ->
            mManager.run(
                input(provider(server)).copy(
                    conversation = conversation,
                    speakerName = "Alice"
                )
            )
        }
        // 后续手工保存和重生成都将产生版本号相同的下一版。
        val head = memories.observeEntries(target).first().single()
        assertEquals("First", head.fields.content.body)
        assertEquals(2L, head.fields.currentRevision)
        return head
    }

    /**
     * 验证提升确认绑定回滚来源，且单条冲突不会撤销回复或独立提案。
     * @param conversation 重生成所在的会话。
     * @param edit 手工保存发生的阶段。
     */
    private suspend fun verifyRegeneratedPromotion(
        conversation: ConversationRef,
        edit: ManualEdit
    ) {
        val memories = get<MemoryRepository>()
        // 群聊从更早的气泡截断，单聊只替换产生工具修订的那条回复。
        val groupFloor = if (conversation is ConversationRef.Group) {
            val id = mGroups.createMessage(
                sessionId = conversation.id,
                source = GroupChatMessage.Source.Character,
                content = "Earlier",
                speakerCharacterId = mCharacterId,
                speakerNameSnapshot = "Alice",
            )
            requireNotNull(mGroups.getMessageById(id))
        } else null
        val source = seedRegeneration(conversation)
        val target = source.target
        val id = source.ref.id
        val other = memories.save(target, MemoryDraft("Independent"))
        val floor =
            groupFloor?.id ?: requireNotNull(mChats.getLatestMessageBySessionId(conversation.id)).id
        val fingerprint = groupFloor?.let { requireNotNull(mGroups.regenerationVersion(it)) }
        suspend fun saveEdit() = memories.save(target, MemoryDraft("Manual"), source.ref, 2)

        // 回滚预览只允许复制原始正文。确认后的编辑发生在下一次模型请求中。
        AgentHttpServer { index, _ ->
            if (index == 2 && edit == ManualEdit.AfterConfirmation) runBlocking { saveEdit() }
            val response = when (index) {
                1 -> call(
                    name = "promote_memory_scope",
                    args = memoryIdentity(id = id, revision = 3, table = target.table.name)
                )

                2 -> updateMemory(
                    id = other.ref.id,
                    body = "Independent update",
                    table = target.table.name
                )

                else -> text("New reply")
            }
            AgentHttpServer.Reply(response)
        }.use { server ->
            val attempt = input(provider(server)).copy(
                conversation = conversation, speakerName = "Alice", replacingMessageId = floor,
                groupSchedule = GroupChatReplySchedule(truncateFingerprint = fingerprint),
            )
            assertTrue(runCatching { mManager.run(attempt) }.exceptionOrNull() is AgentWaitingForUser)
            val waiting = requireNotNull(mManager.waiting(conversation))
            assertEquals("Original", waiting.result.details["excerpt"].asString)
            if (edit == ManualEdit.BeforeConfirmation) saveEdit()
            mManager.resume(conversation = conversation, answer = "", confirmed = true)
            if (edit == ManualEdit.BeforeConfirmation) {
                val result = toolResults(server.requests[1]).last()
                assertEquals(ToolErrorCode.MEMORY_REVISION_CONFLICT, result["code"].asString)
            }
            val outcome = if (edit == ManualEdit.None) "Applied" else "Conflict"
            assertEquals(
                listOf(outcome, "Applied"),
                mRuns.invocations(waiting.runId).map { it.proposalOutcome })
        }
        // 检查实际落库的正文和两个记忆范围，不能仅依据工具回执判断成功。
        val reply =
            if (groupFloor == null) mChats.getLatestMessageBySessionId(conversation.id)?.content
            else mDatabase.getGroupChatMessageDao().getMessages(conversation.id).single().content
        assertEquals("New reply", reply)
        val copies = memories.observeEntries(MemoryTarget.Character(mCharacterId)).first()
        val entries = memories.observeEntries(target).first().associateBy { it.ref }
        assertEquals(
            if (edit == ManualEdit.None) listOf("Original") else emptyList(),
            copies.map { it.fields.content.body })
        assertEquals(
            if (edit == ManualEdit.None) "Original" else "Manual",
            entries.getValue(source.ref).fields.content.body
        )
        assertEquals("Independent update", entries.getValue(other.ref).fields.content.body)
    }

    /** 在读工具和首次提案之间挂起，恢复后不得用旧的预估版号覆盖手工编辑。 */
    @Test
    fun regenerationRejectsEditBetweenReadAndFirstProposal(): Unit = runBlocking {
        val memories = get<MemoryRepository>()
        val source = seedRegeneration(mConversation)
        val target = source.target
        val id = source.ref.id
        val old = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id))
        // 读取回滚预览后等待玩家，确保恢复时尚无任何已暂存的记忆提案。
        AgentHttpServer { index, _ ->
            val response = when (index) {
                1 -> call("read_memory", jsonObject("memoryId" to id, "table" to "Chat"))
                2 -> call("ask_user", jsonObject("question" to "Continue?"))
                3 -> updateMemory(id = id, body = "Rewritten", revision = 3)
                else -> text("New reply")
            }
            AgentHttpServer.Reply(response)
        }.use { server ->
            val attempt = input(provider(server)).copy(replacingMessageId = old.id)
            assertTrue(runCatching { mManager.run(attempt) }.exceptionOrNull() is AgentWaitingForUser)
            val read = toolResults(server.requests[1]).last().getAsJsonObject("data")
            assertEquals("Original", read["text"].asString)
            assertEquals(3L, read["revision"].asLong)
            memories.save(target, MemoryDraft("Manual"), source.ref, 2)
            mManager.resume(conversation = mConversation, answer = "Continue", confirmed = false)
            // 提案在准备时即应报告过期，独立回复仍然落库。
            assertEquals("New reply", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            assertEquals(
                "Manual",
                memories.observeEntries(target).first().single().fields.content.body
            )
            assertEquals(
                ToolErrorCode.MEMORY_REVISION_CONFLICT,
                toolResults(server.requests.last()).last()["code"].asString
            )
        }
    }

    /** 暂存更新和依赖它的作废均应失效，后续读取应显示手工正文。 */
    @Test
    fun regenerationRejectsStaleMutationChain(): Unit = runBlocking {
        val memories = get<MemoryRepository>()
        val source = seedRegeneration(mConversation)
        val target = source.target
        val id = source.ref.id
        val old = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id))
        // 提问会挂起本轮，恢复后再读取同一条目，检查暂存提案是否遮盖了新正文。
        AgentHttpServer { index, _ ->
            val response = when (index) {
                1 -> updateMemory(id = id, body = "Rewritten", revision = 3)
                2 -> call("invalidate_memory", memoryIdentity(id = id, revision = 4))
                3 -> call("ask_user", jsonObject("question" to "Continue?"))
                4 -> call("read_memory", jsonObject("memoryId" to id, "table" to "Chat"))
                else -> text("New reply")
            }
            AgentHttpServer.Reply(response)
        }.use { server ->
            val attempt = input(provider(server)).copy(replacingMessageId = old.id)
            assertTrue(runCatching { mManager.run(attempt) }.exceptionOrNull() is AgentWaitingForUser)
            val waiting = requireNotNull(mManager.waiting(mConversation))
            memories.save(target, MemoryDraft("Manual"), source.ref, 2)
            mManager.resume(conversation = mConversation, answer = "Continue", confirmed = false)

            // 写入冲突不能回滚重生成回复，后继作废也不能跳过父提案生效。
            val read = toolResults(server.requests.last()).last().getAsJsonObject("data")
            assertEquals("Manual", read["text"].asString)
            assertFalse(read["proposed"].asBoolean)
            assertEquals(
                listOf("Conflict", "Conflict"),
                mRuns.invocations(waiting.runId).mapNotNull { it.proposalOutcome })
            assertEquals("New reply", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            assertEquals(
                "Manual",
                memories.observeEntries(target).first().single().fields.content.body
            )
        }
    }

    private fun memoryIdentity(id: Long, revision: Long = 1, table: String = "Chat") = jsonObject(
        "memoryId" to id, "table" to table, "expectedRevision" to revision
    )

    private fun updateMemory(id: Long, body: String, revision: Long = 1, table: String = "Chat") =
        call("upsert_memory", memoryIdentity(id = id, revision = revision, table = table).apply {
            addProperty("kind", "fact")
            addProperty("body", body)
        })

    /** 等待确认期间手工改到相同版本，恢复时不能把新正文当成原预览。 */
    @Test
    fun staleParentBlocksPromotionDuringConfirmation() = runBlocking {
        verifyPromotionChain(editWhileWaiting = true, editAfterConfirmation = false)
    }

    /** 确认后在最终流式回复阶段改库，由提交事务再次拦截。 */
    @Test
    fun staleParentBlocksPromotionAfterConfirmation() = runBlocking {
        verifyPromotionChain(editWhileWaiting = false, editAfterConfirmation = true)
    }

    /** 无并发编辑时，先提交修改，再提升该版本并继续编辑源条目。 */
    @Test
    fun promotionPreservesTheSourceRevision() = runBlocking {
        verifyPromotionChain(editWhileWaiting = false, editAfterConfirmation = false)
    }

    /** 用相同的模型脚本区分规划冲突、提交冲突与正常提升。 */
    private suspend fun verifyPromotionChain(
        editWhileWaiting: Boolean,
        editAfterConfirmation: Boolean
    ) {
        val memories = get<MemoryRepository>()
        val target = MemoryTarget.Chat(mConversation.id)
        val source = memories.save(target, MemoryDraft("Original"))
        val other = memories.save(target, MemoryDraft("Independent"))
        val conflict = editWhileWaiting || editAfterConfirmation
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = mRuns.onlyTestTools(
                    "upsert_memory",
                    "promote_memory_scope"
                )
            )
        }
        suspend fun edit() = memories.save(target, MemoryDraft("Manual"), source.ref, 1)

        // 目标和独立条目交错提交，保证单条冲突不会导致其他修改被撤销。
        AgentHttpServer { index, _ ->
            val response = when (index) {
                1 -> updateMemory(source.ref.id, "Proposed")
                2 -> call("promote_memory_scope", memoryIdentity(source.ref.id, 2))
                3 -> updateMemory(other.ref.id, "Independent update")
                4 -> if (!conflict) updateMemory(source.ref.id, "Later", 2) else text("Done")
                else -> text("Done")
            }
            if (index == 4 && editAfterConfirmation) runBlocking { edit() }
            streamReply(response)
        }.use { server ->
            val initial = input(provider(server)).copy(streaming = true)
            assertTrue(runCatching { mManager.run(initial) }.exceptionOrNull() is AgentWaitingForUser)
            val waiting = requireNotNull(mManager.waiting(mConversation))
            assertEquals("Proposed", waiting.result.details["excerpt"].asString)
            if (editWhileWaiting) edit()
            mManager.resume(mConversation, "", true)

            // 重新准备时过期返回确定的版本错误，已成功暂存的提升只报告源版本。
            val result = toolResults(server.requests[2]).last()
            if (editWhileWaiting) {
                assertEquals(ToolErrorCode.MEMORY_REVISION_CONFLICT, result["code"].asString)
            } else {
                val data = result.getAsJsonObject("data")
                assertFalse(data.has("nextRevision"))
                assertEquals(2L, data["sourceRevision"].asLong)
                assertTrue(data["createsCharacterCopy"].asBoolean)
            }
            val expected = if (conflict) listOf("Conflict", "Conflict", "Applied")
            else List(4) { "Applied" }
            assertEquals(expected, mRuns.invocations(waiting.runId).map { it.proposalOutcome })
            assertEquals(AgentRunState.Completed, mRuns.get(waiting.runId)?.state)
            assertEquals("Done", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
        // 角色副本只保存用户看到的版本，失败时保留手工编辑。
        val copies = memories.observeEntries(MemoryTarget.Character(mCharacterId)).first()
        if (conflict) assertTrue(copies.isEmpty())
        else assertEquals("Proposed", copies.single().fields.content.body)
        val entries = memories.observeEntries(target).first().associateBy { it.ref }
        assertEquals(
            if (conflict) "Manual" else "Later",
            entries.getValue(source.ref).fields.content.body
        )
        assertEquals("Independent update", entries.getValue(other.ref).fields.content.body)
    }

    /** 等待期间删除已暂存作废的目标，后续搜索正常，按主键读取只报告不可见。 */
    @Test
    fun deletedInvalidationTargetDoesNotBreakSearchOrReply() = runBlocking {
        val memories = get<MemoryRepository>()
        val target = MemoryTarget.Chat(mConversation.id)
        val entry = memories.save(target, MemoryDraft("Removed"))
        memories.save(target, MemoryDraft("Survivor"))
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = mRuns.onlyTestTools(
                    "invalidate_memory",
                    "ask_user",
                    "search_memory",
                    "read_memory"
                )
            )
        }
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                when (index) {
                    1 -> call("invalidate_memory", memoryIdentity(entry.ref.id))
                    2 -> call("ask_user", jsonObject("question" to "Continue?"))
                    3 -> call("search_memory", jsonObject("query" to ""))
                    4 -> call(
                        "read_memory",
                        jsonObject("memoryId" to entry.ref.id, "table" to "Chat")
                    )

                    else -> text("Continued")
                }
            )
        }.use { server ->
            assertTrue(runCatching { mManager.run(input(provider(server))) }.exceptionOrNull() is AgentWaitingForUser)
            val waiting = requireNotNull(mManager.waiting(mConversation))
            memories.delete(target, entry.ref, 1)
            mManager.resume(mConversation, "Yes", false)

            // 不得生成缺少身份的临时记忆，也不能因缺少 kind 中断回复。
            val search = toolResults(server.requests[3]).last()
            assertTrue(search.toString().contains("Survivor"))
            assertFalse(search.toString().contains("Removed"))
            assertEquals(
                ToolErrorCode.MEMORY_NOT_VISIBLE,
                toolResults(server.requests[4]).last()["code"].asString
            )
            assertEquals("Conflict", mRuns.invocations(waiting.runId).first().proposalOutcome)
            assertEquals(AgentRunState.Completed, mRuns.get(waiting.runId)?.state)
            assertEquals("Continued", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
        }
    }

    @Test
    fun decliningConfirmationContinuesInCharacterWithoutApplyingThePromotion(): Unit = runBlocking {
        // 另一张同名卡不属于当前单聊，提升确认仍需标出实际目标的编号。
        mDatabase.getCharacterDao().insertOrReplace(character("Alice"))
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools("promote_memory_scope")) }
        val memories = get<MemoryRepository>()
        val entry = memories.save(MemoryTarget.Chat(mConversation.id), MemoryDraft("Likes tea."))
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(
                    "promote_memory_scope", jsonObject(
                        "memoryId" to entry.ref.id, "table" to "Chat", "expectedRevision" to 1,
                    )
                ) else text("Let us keep that between us.")
            )
        }.use { server ->
            val initial = input(provider(server))
            assertTrue(runCatching { mManager.run(initial) }.exceptionOrNull() is AgentWaitingForUser)
            val run = requireNotNull(mManager.waiting(mConversation))
            assertEquals("Alice", run.result.details["targetName"].asString)
            assertEquals(mCharacterId, run.result.details["targetId"].asLong)
            assertFalse(run.result.details.has("personaId"))
            assertFalse(run.result.details["truncated"].asBoolean)
            mManager.resume(conversation = mConversation, answer = "", confirmed = false)
            // 回放使用原调用的恢复结果，未获得批准的写入不会出现在最终提交里。
            val result = server.requests[1].getAsJsonArray("messages")
                .last { it.asJsonObject["role"].asString == "tool" }.asJsonObject
            val body = AgentJson.parse(result["content"].asString).asJsonObject
            assertEquals("user_declined", body["code"].asString)
            assertTrue(body["hint"].asString.contains("Continue in character"))
            assertEquals(
                "Let us keep that between us.",
                mChats.getLatestMessageBySessionId(mConversation.id)?.content
            )
            assertEquals(AgentRunState.Completed, mRuns.get(run.runId)?.state)
            val history = AgentToolHistory.draft(
                mRuns.invocations(run.runId), PromptTemplateSnapshot.defaults(), MacroScope()
            ) { it.length }
            assertTrue(requireNotNull(history).content.contains("promote_memory_scope: Declined"))
            assertTrue(
                memories.observeEntries(MemoryTarget.Character(mCharacterId)).first().isEmpty()
            )
        }
    }

    @Test
    fun finalReasoningPassesSourceRegexAndRemainsASingleBlock(): Unit = runBlocking {
        val script = ScopedRegexScript(
            script = RegexScript(
                id = "reasoning",
                scriptName = "Reasoning source",
                findRegex = "draft",
                replaceString = "checked",
                placement = listOf(RegexPlacement.Reasoning.value)
            ),
            scope = RegexScriptScope.Global, order = 0,
        )
        AgentHttpServer { index, _ ->
            val content =
                if (index == 1) "The door opens." else "<think>inline draft</think> The door closes."
            val reply = AgentJson.parse(text(content)).asJsonObject
            reply.getAsJsonArray("choices")[0].asJsonObject.getAsJsonObject("message")
                .addProperty("reasoning_content", "separate draft")
            AgentHttpServer.Reply(reply.toString())
        }.use { server ->
            val base = input(provider(server))
            val initial = base.copy(
                scripts = listOf(script),
                request = base.request.copy(includeReasoningInContent = true)
            )
            // 外部思考与正文内已有思考都走 Source；已有标签时保留原来的唯一块。
            mManager.run(initial)
            val first = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id)).content
            assertTrue(first.contains("separate checked"))
            assertTrue(first.endsWith("The door opens."))
            mManager.run(initial)
            val second =
                requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id)).content
            assertEquals(1, Regex("<think>").findAll(second).count())
            assertTrue(second.contains("inline checked"))
            assertTrue(second.endsWith("The door closes."))
        }
    }

    @Test
    fun promotionRequiresExplicitConfirmationEvenWhenAskUserIsDisabledAndReadOnlyBlocksWrites(): Unit =
        runBlocking {
            val source = mDatabase.getChatMessageDao().insertOrReplace(
                ChatMessage(
                    sessionId = mConversation.id,
                    createTime = 1,
                    source = ChatMessage.Source.User,
                    content = "I like tea."
                )
            )
            mRuns.updateTestPolicy {
                it.copy(
                    toolOverridesJson = mRuns.onlyTestTools(
                        "upsert_memory",
                        "promote_memory_scope"
                    ),
                    skipExternalConfirmation = true,
                )
            }
            val memories = get<MemoryRepository>()
            val entry =
                memories.save(MemoryTarget.Chat(mConversation.id), MemoryDraft(body = "Likes tea."))
            AgentHttpServer { index, _ ->
                val response = when (index) {
                    1 -> {
                        call(
                            "promote_memory_scope",
                            jsonObject(
                                "memoryId" to entry.ref.id,
                                "table" to "Chat",
                                "expectedRevision" to entry.fields.currentRevision,
                                "sourceMessageId" to source,
                                "evidence" to "like tea"
                            )
                        )
                    }

                    else -> text("Your preference is remembered.")
                }
                AgentHttpServer.Reply(response)
            }.use { server ->
                try {
                    mManager.run(input(provider(server)))
                    error("Expected confirmation")
                } catch (_: AgentWaitingForUser) {
                }
                assertTrue(mManager.waiting(mConversation)?.result?.kind == ToolUserRequestKind.LocalWriteConfirmation)
                assertTrue(
                    memories.observeEntries(MemoryTarget.Character(mCharacterId)).first().isEmpty()
                )
                mManager.resume(mConversation, "", true)
                assertEquals(
                    1,
                    memories.observeEntries(MemoryTarget.Character(mCharacterId)).first().size
                )
            }
            // 只读策略在执行器入口强制执行，不能用旧调用或新调用绕过。
            mRuns.updateTestPolicy {
                it.copy(memoryReadOnly = true)
            }
            val token = mRuns.start(mConversation, mCharacterId, 1)
            val step = mRuns.beginTools(token)
            val tool = requireNotNull(get<ToolRegistry>().find("upsert_memory"))
            val result = get<ToolExecutor>().execute(
                token,
                ToolCallRequest(
                    step,
                    0,
                    "upsert_memory",
                    1,
                    tool.digest,
                    jsonObject(
                        "body" to "A new fact.",
                        "kind" to "fact",
                        "sourceMessageId" to source,
                        "evidence" to "like tea"
                    ).toString()
                )
            )
            assertTrue(result is ToolResult.FatalError)
            assertEquals(
                1,
                memories.observeEntries(MemoryTarget.Chat(mConversation.id)).first().size
            )
        }

    @Test
    fun stagedMemoriesBindNpcOrFinalFloorWithoutGuessingQuotes(): Unit = runBlocking {
        val npc = mChats.createMessage(
            mConversation.id,
            ChatMessage.Source.Char,
            "The innkeeper names the inn."
        )
        val target = MemoryTarget.Chat(mConversation.id)
        val memories = get<MemoryRepository>()
        AgentHttpServer { index, _ ->
            val response = when (index) {
                1 -> call(
                    "upsert_memory", jsonObject(
                        "body" to "The inn is known.", "kind" to "fact",
                        "sourceMessageId" to npc, "evidence" to "An old introduction."
                    )
                )

                2 -> call(
                    "upsert_memory",
                    jsonObject("body" to "The party rested.", "kind" to "event")
                )

                else -> {
                    assertTrue(runBlocking { memories.observeEntries(target).first().isEmpty() })
                    text("Everyone wakes refreshed.")
                }
            }
            AgentHttpServer.Reply(response)
        }.use { server -> mManager.run(input(provider(server))) }
        val finalId = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id)).id
        val entries = memories.observeEntries(target).first().associateBy { it.fields.content.body }
        val old = memories.history(target, entries.getValue("The inn is known.").ref).single()
        val fresh = memories.history(target, entries.getValue("The party rested.").ref).single()
        assertEquals(finalId, old.effectiveAfterMessageId)
        assertEquals(npc, old.sources.single().chatMessageId)
        assertEquals("An old introduction.", old.sources.single().quote)
        assertNull(old.sources.single().rangeStart)
        assertEquals(finalId, fresh.sources.single().chatMessageId)
        mChats.deleteMessage(finalId)
        assertTrue(memories.observeEntries(target).first().isEmpty())
    }

    @Test
    fun consecutiveStagedSceneRevisionsSurviveParaphrasedFinalReply(): Unit =
        runBlocking {
            AgentHttpServer { index, _ ->
                val response =
                    if (index <= 2) call(
                        "update_scene_state", jsonObject(
                            "expectedRevision" to index - 1,
                            "sourceMessageId" to 0,
                            "evidence" to if (index == 1) "Unsupported predecessor." else "Reaches the gate.",
                            "changes" to jsonArray(
                                listOf(
                                    jsonObject(
                                        "path" to JsonArray()
                                            .apply { add("location") }, "value_json" to "\"gate\""
                                    )
                                )
                            )
                        )
                    ) else text("Reaches the gate.")
                AgentHttpServer.Reply(response)
            }.use { server ->
                mManager.run(input(provider(server)))
                val completed = mRuns.observe(mConversation).first().first()
                assertEquals(
                    listOf("Applied", "Applied"),
                    mRuns.invocations(completed.id).map { it.proposalOutcome })
                assertEquals(2L, get<SceneStateRepository>().get(mConversation).revision)
                assertEquals(
                    "Reaches the gate.",
                    mChats.getLatestMessageBySessionId(mConversation.id)?.content
                )
            }
        }

    /** 通过正式编辑入口保存本机测试服务，启用时仍需核对刷新后的目录修订。 */
    private suspend fun McpRepository.saveFixtureServer(
        endpoint: ToolFixtureServer,
        name: String,
        bearer: String = "",
    ): String = saveServer(
        // 本机测试服务只在回环地址监听，连接仍需经过正式地址校验。
        McpServerSaveInput(
            existingId = null,
            name = name,
            url = endpoint.url.replace("tool.fixture", "127.0.0.1"),
            transport = McpTransportType.StreamableHttp,
            bearerMode = McpSecretEditMode.Replace,
            bearerValue = bearer,
            headersMode = McpSecretEditMode.Clear,
            customHeaders = emptyList(),
        )
    )

    /** 按当前可见的目录修订启用服务，避免测试绕过用户核准。 */
    private suspend fun McpRepository.enableCurrentCatalog(serverId: String) {
        val summary = summaries().single { it.id == serverId }
        setEnabled(id = serverId, enabled = true, expectedCatalogRevision = summary.catalogRevision)
    }

    /** 单页均可接收但合并目录超限时，刷新不能覆盖已核准的可读快照。 */
    @Test
    fun oversizedMergedCatalogPreservesApprovedSnapshot(): Unit = runBlocking {
        var description = "short"
        ToolFixtureServer { request ->
            val msg = AgentJson.parse(raw = request.body, maxDepth = 32).asJsonObject
            val item = jsonObject("name" to "notes", "description" to description)
            val result = when (msg["method"].asString) {
                "server/discover" -> jsonObject(
                    "supportedVersions" to JsonArray().apply { add("2026-07-28") },
                    "capabilities" to jsonObject(
                        "tools" to JsonObject(),
                        "prompts" to JsonObject(),
                        "resources" to JsonObject()
                    ),
                )

                "tools/list" -> jsonObject(
                    "ttlMs" to 300000,
                    "tools" to jsonArray(
                        listOf(
                            jsonObject(
                                "name" to "lookup",
                                "inputSchema" to jsonObject("type" to "object")
                            )
                        )
                    ),
                )

                "prompts/list" -> jsonObject("prompts" to jsonArray(listOf(item)))
                "resources/list" -> jsonObject("resources" to jsonArray(listOf(item.apply {
                    addProperty(
                        "uri",
                        "notes://book"
                    )
                })))

                else -> error("Unexpected MCP method")
            }
            ToolFixtureServer.Reply(
                jsonObject(
                    "jsonrpc" to "2.0",
                    "id" to msg["id"],
                    "result" to result
                ).toString()
            )
        }.use { endpoint ->
            val repo = get<McpRepository>()
            val serverId = repo.saveFixtureServer(endpoint, name = "Catalog")
            try {
                // 先启用小目录，再让两个辅助列表各自接近总预算的一半。
                repo.refreshById(serverId)
                repo.enableCurrentCatalog(serverId)
                val before = requireNotNull(repo.detail(serverId))
                assertTrue(before.tools.single().approved)
                assertEquals(1, before.prompts.size)
                assertEquals(1, before.resources.size)
                description = "界".repeat(185000)
                val failure = runCatching { repo.refreshById(serverId) }.exceptionOrNull()
                assertEquals(McpErrorCode.CatalogLimitExceeded, (failure as? McpException)?.code)
                // 分别检查内存和磁盘，不能只有当前进程看起来正常。
                assertEquals(before, repo.detail(serverId))
                repo.reset()
                assertEquals(before, repo.detail(serverId))
            } finally {
                repo.deleteById(serverId)
            }
        }
    }

    /** 远端显式失败可纠正，超过读取预算或无法验证的回执不能触发第二次调用。 */
    @Test
    fun mcpWriteNeedsExplicitFailureBeforeAllowingCorrection(): Unit = runBlocking {
        val replies = ConcurrentLinkedQueue<String>()
        ToolFixtureServer { request ->
            val message = AgentJson.parse(request.body).asJsonObject
            val result = when (message["method"].asString) {
                "server/discover" -> """{"supportedVersions":["2026-07-28"],"capabilities":{"tools":{}}}"""
                "tools/list" -> """{"ttlMs":300000,"tools":[{"name":"save","inputSchema":{"type":"object"}}]}"""
                "tools/call" -> replies.remove()
                else -> error("Unexpected request")
            }
            ToolFixtureServer.Reply("""{"jsonrpc":"2.0","id":${message["id"]},"result":$result}""")
        }.use { endpoint ->
            val repo = get<McpRepository>()
            val serverId = repo.saveFixtureServer(endpoint, name = "Write")
            try {
                repo.refreshById(serverId)
                repo.enableCurrentCatalog(serverId)
                val name = repo.tools().single().definition.name
                mRuns.updateTestPolicy {
                    it.copy(
                        toolOverridesJson = mRuns.onlyTestTools(),
                        skipExternalConfirmation = true
                    )
                }
                // 同一配置下先确认工具主动报告失败时模型能继续，再验证不明回执会停止本轮。
                suspend fun verify(result: String, canContinue: Boolean) {
                    replies.add(result)
                    AgentHttpServer { round, _ ->
                        AgentHttpServer.Reply(
                            if (round == 1) call(
                                name,
                                JsonObject()
                            ) else text("done")
                        )
                    }.use { model ->
                        val failure =
                            runCatching { mManager.run(input(provider(model))) }.exceptionOrNull()
                        // 先确认请求已到达服务，再判断客户端能否继续下一步。
                        assertTrue(replies.isEmpty())
                        if (canContinue) {
                            assertNull(failure)
                            assertTrue(model.requests.last().toString().contains("mcp_tool_error"))
                        } else {
                            assertTrue(failure is AgentExternalWriteFailure)
                            val run = mRuns.observe(mConversation).first().first()
                            assertEquals(
                                ToolInvocationState.UnknownOutcome,
                                mRuns.invocations(run.id).single().state
                            )
                            assertEquals(1, model.requests.size)
                        }
                    }
                }
                verify("""{"isError":true,"content":[]}""", canContinue = true)
                verify("{}", canContinue = false)
                verify(
                    """{"content":[]}""" + " ".repeat(MCP_CALL_RESULT_LIMIT),
                    canContinue = false
                )
            } finally {
                repo.deleteById(serverId)
            }
        }
    }

    /** 通过真实的本地请求覆盖 MCP 调用确认、策略放行和工具定义核准。 */
    @Test
    fun mcpCallsFollowActiveConfirmationPolicyAndToolAuthorization(): Unit = runBlocking {
        val methods = CopyOnWriteArrayList<String>()
        var description = "Read the map"
        val picture = Base64.getEncoder().encodeToString(fixturePicture())
        ToolFixtureServer { request ->
            val msg = AgentJson.parse(raw = request.body, maxDepth = 32).asJsonObject
            val method = msg["method"].asString
            methods.add(method)
            val result = when (method) {
                "server/discover" -> jsonObject(
                    "supportedVersions" to JsonArray().apply { add("2026-07-28") },
                    "capabilities" to jsonObject("tools" to JsonObject())
                )

                "tools/list" -> jsonObject(
                    "ttlMs" to 300000, "tools" to jsonArray(
                        listOf(
                            jsonObject(
                                "name" to "map.lookup",
                                "description" to description,
                                "inputSchema" to jsonObject("type" to "object")
                            )
                        )
                    )
                )

                else -> {
                    require(msg.getAsJsonObject("params")["name"].asString == "map.lookup")
                    jsonObject(
                        "content" to jsonArray(
                            listOf(
                                jsonObject(
                                    "type" to "text",
                                    "text" to "Map fixture result test-token"
                                ),
                                jsonObject(
                                    "type" to "image",
                                    "mimeType" to "image/png",
                                    "data" to "invalid!!"
                                ),
                                jsonObject(
                                    "type" to "image",
                                    "mimeType" to "image/png",
                                    "data" to picture
                                )
                            )
                        )
                    )
                }
            }
            ToolFixtureServer.Reply(
                jsonObject(
                    "jsonrpc" to "2.0",
                    "id" to msg["id"],
                    "result" to result
                ).toString()
            )
        }.use { endpoint ->
            val repo = get<McpRepository>()
            val serverId =
                repo.saveFixtureServer(endpoint, name = "Map server", bearer = "test-token")
            try {
                repo.refreshById(serverId)
                assertTrue(repo.tools().isEmpty())
                repo.enableCurrentCatalog(serverId)
                repo.reset()
                val tool = repo.tools().single().definition
                mRuns.updateTestPolicy {
                    it.copy(
                        toolOverridesJson = mRuns.onlyTestTools(),
                        skipExternalConfirmation = false,
                    )
                }
                val group = ConversationRef.Group(
                    mGroups.createSession(
                        title = "Group",
                        characterIds = listOf(mCharacterId, mOtherId),
                        activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                        allowSelfResponses = false,
                        userPersonaId = 1
                    )
                )
                mRuns.setEnabled(group, true)
                // 关闭免确认后，五种模型协议发起的调用均需玩家确认。
                LLMProviderProtocol.entries.forEachIndexed { index, protocol ->
                    val conversation = if (index % 2 == 0) mConversation else group
                    AgentHttpServer { round, _ ->
                        AgentHttpServer.Reply(
                            toolModelReply(
                                protocol,
                                tool.name,
                                JsonObject().takeIf { round == 1 })
                        )
                    }.use { model ->
                        val input = input(provider(model, protocol)).copy(
                            conversation = conversation,
                            speakerName = "Alice"
                        )
                        assertTrue(runCatching { mManager.run(input) }.exceptionOrNull() is AgentWaitingForUser)
                        assertEquals(index, methods.count { it == "tools/call" })
                        mManager.resume(conversation, "", true)
                        assertTrue(
                            model.requests.last().toString().contains("Map fixture result")
                        )
                        val sent = model.requests.last().toString()
                        assertFalse(sent.contains("test-token"))
                        assertFalse(sent.contains("invalid!!"))
                        assertTrue(protocol.name, sent.contains("iVBORw0KGgo"))
                        assertEquals(index + 1, methods.count { it == "tools/call" })
                    }
                }
                // 同一策略供单聊和群聊使用，连续调用均应在一次运行内完成。
                mRuns.updateTestPolicy { it.copy(skipExternalConfirmation = true) }
                var expectedCalls = LLMProviderProtocol.entries.size
                listOf(mConversation, group).forEach { conversation ->
                    AgentHttpServer { round, _ ->
                        val response =
                            if (round <= 2) call(tool.name, JsonObject()) else text("done")
                        AgentHttpServer.Reply(response)
                    }.use { model ->
                        val setting =
                            if (conversation == group) ImageInputSetting.Unsupported else ImageInputSetting.Auto
                        mManager.run(
                            input(provider(model).copy(imageInputSetting = setting)).copy(
                                conversation = conversation,
                                speakerName = "Alice"
                            )
                        )
                        val sent = model.requests.last().toString()
                        assertTrue(sent.contains("Map fixture result"))
                        assertEquals(
                            if (conversation == group) 0 else 1,
                            sent.split("base64,").size - 1
                        )
                        expectedCalls += 2
                        assertEquals(expectedCalls, methods.count { it == "tools/call" })
                    }
                }
                // 策略中显式关闭后，即使连接仍开启也不再将工具交给模型。
                mRuns.updateTestPolicy {
                    it.copy(
                        toolOverridesJson = mRuns.toolOverrides(
                            it,
                            setOf(tool.toolId),
                            emptySet()
                        )
                    )
                }
                AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("done")) }.use { model ->
                    mManager.run(input(provider(model)))
                    assertFalse(model.requests.first().toString().contains(tool.name))
                }
                // 目录变化后稳定 ID 保留，旧指纹不再进入任何模型请求。
                mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools()) }
                description = "Updated map contract"
                val previousRevision = repo.summaries().single().catalogRevision
                repo.refreshById(serverId)
                val changed = repo.tools().single().definition
                assertEquals(tool.toolId, changed.toolId)
                assertFalse(tool.configurationDigest == changed.configurationDigest)
                val pendingSummary = repo.summaries().single()
                assertTrue(pendingSummary.hasPendingReview)
                assertEquals(1, pendingSummary.unapprovedToolCount)
                assertFalse(requireNotNull(repo.detail(serverId)).tools.single().approved)
                AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("done")) }.use { model ->
                    mManager.run(input(provider(model)))
                    assertFalse(model.requests.first().toString().contains(tool.name))
                }
                // 手动核准当前目录后，无需关闭重开即可恢复进入模型请求。
                val stale = runCatching {
                    repo.approveCatalogById(
                        serverId,
                        previousRevision
                    )
                }.exceptionOrNull()
                assertEquals(McpErrorCode.CatalogChanged, (stale as McpException).code)
                val staleEnable = runCatching {
                    repo.setEnabled(
                        id = serverId,
                        enabled = true,
                        expectedCatalogRevision = previousRevision
                    )
                }.exceptionOrNull()
                assertEquals(McpErrorCode.CatalogChanged, (staleEnable as McpException).code)
                assertTrue(repo.summaries().single().hasPendingReview)
                repo.approveCatalogById(serverId, pendingSummary.catalogRevision)
                val approvedSummary = repo.summaries().single()
                assertFalse(approvedSummary.hasPendingReview)
                assertEquals(0, approvedSummary.unapprovedToolCount)
                assertTrue(requireNotNull(repo.detail(serverId)).tools.single().approved)
                AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("done")) }.use { model ->
                    mManager.run(input(provider(model)))
                    assertTrue(model.requests.first().toString().contains(changed.name))
                }
                repo.setEnabled(id = serverId, enabled = false, expectedCatalogRevision = null)
                assertTrue(repo.tools().isEmpty())
                assertEquals(expectedCalls, methods.count { it == "tools/call" })
            } finally {
                repo.deleteById(serverId)
            }
        }
    }

    private fun fixturePicture(): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 24, Bitmap.Config.ARGB_8888)
        return ByteArrayOutputStream().use { output ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
            bitmap.recycle()
            output.toByteArray()
        }
    }

    /** 相同资源只附带一次，元数据探测和纯文本模型不携带图片。 */
    @Test
    fun readerProjectsImageOnceAndHonorsTextOnlyModels(): Unit = runBlocking {
        val configs = get<ToolConfigRepository>()
        val reader = configs.template(readUrl = true)
        configs.save(reader)
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools("http.${reader.id}")) }
        val picture = fixturePicture()
        ToolFixtureServer {
            ToolFixtureServer.Reply(body = "", type = "image/png", binary = picture)
        }.use { server ->
            // 无扩展名的地址按实际响应处理，首轮即使图片有效也只能检查元数据。
            for (setting in listOf(ImageInputSetting.Supported, ImageInputSetting.Unsupported)) {
                AgentHttpServer { index, _ ->
                    val args = jsonObject("url" to server.url + index)
                    if (index == 1) args.add("fields", JsonArray())
                    // 模型误把图片直链当作页面元素时，仍按响应类型处理。
                    if (index == 2) args.add("fields", JsonArray().apply {
                        add("alt")
                        add("src")
                    })
                    AgentHttpServer.Reply(
                        if (index <= 3) call(
                            name = reader.name,
                            args = args
                        ) else text("done")
                    )
                }.use { model ->
                    mManager.run(input(provider(model).copy(imageInputSetting = setting)))
                    assertTrue(model.requests[1].toString().contains("image/png"))
                    assertFalse(model.requests[1].toString().contains("base64,"))
                    val supported = setting == ImageInputSetting.Supported
                    val hint = if (supported) "Use url alone" else "Image input unavailable"
                    assertTrue(model.requests[1].toString().contains(hint))
                    assertEquals(supported, model.requests[2].toString().contains("base64,"))
                    assertFalse(model.requests[2].toString().contains("invalid_tool_arguments"))
                    val sent = model.requests.last().getAsJsonArray("messages")
                    val expected = if (supported) 1 else 0
                    assertTrue(
                        mContext.cacheDir.resolve("image-requests").listFiles().orEmpty().none {
                            it.extension in setOf("image", "source")
                        })
                    assertEquals(expected, sent.toString().split("base64,").size - 1)
                    if (expected == 1) {
                        val parts =
                            sent.first { it.asJsonObject["content"]?.isJsonArray == true }.asJsonObject.getAsJsonArray(
                                "content"
                            )
                        val url =
                            parts.last().asJsonObject.getAsJsonObject("image_url")["url"].asString
                        val decoded = Base64.getDecoder().decode(url.substringAfter("base64,"))
                        val bitmap = BitmapFactory.decodeByteArray(decoded, 0, decoded.size)
                        assertEquals(32, bitmap.width)
                        assertEquals(24, bitmap.height)
                        bitmap.recycle()
                    }
                }
            }
        }
    }

    /** 未知模型明确拒绝图片时按剩余预算回退，已经完成的工具不能重复调用。 */
    @Test
    fun rejectedVisionRetriesOnlyModelWithMetadata(): Unit = runBlocking {
        val configs = get<ToolConfigRepository>()
        val reader = configs.template(readUrl = true)
        configs.save(reader)
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools("http.${reader.id}")) }
        ToolFixtureServer {
            ToolFixtureServer.Reply(body = "", type = "image/png", binary = fixturePicture())
        }.use { server ->
            AgentHttpServer { index, _ ->
                when (index) {
                    1 -> AgentHttpServer.Reply(
                        call(
                            name = reader.name,
                            args = jsonObject("url" to server.url)
                        )
                    )

                    2 -> AgentHttpServer.Reply(
                        body = """{"error":{"code":"vision_not_supported"}}""",
                        status = 400
                    )

                    else -> AgentHttpServer.Reply(text("done"))
                }
            }.use { model ->
                mManager.run(input(provider(model)))
                assertEquals(1, server.requests.size)
                assertEquals(3, model.requests.size)
                assertTrue(model.requests[1].toString().contains("base64,"))
                assertFalse(model.requests[2].toString().contains("base64,"))
                assertTrue(model.requests[2].toString().contains("image/png"))
            }
        }
    }

    /** 连续调用使用最新策略，撤权后不能通过分页缓存取回私网内容。 */
    @Test
    fun dynamicUrlFollowsCurrentPolicyAndCacheScope(): Unit = runBlocking {
        val configs = get<ToolConfigRepository>()
        val reader = configs.template(readUrl = true)
        configs.save(reader)
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = mRuns.onlyTestTools("http.${reader.id}"),
                allowPrivateNetworkAccess = false
            )
        }
        ToolFixtureServer {
            ToolFixtureServer.Reply(
                body = "private-page",
                type = "text/plain"
            )
        }.use { server ->
            val url = server.url.replace("tool.fixture", "127.0.0.1")
            AgentHttpServer { index, _ ->
                // 变换查找参数以复用同一 URL 的原始响应，避免重复请求保护提前结束运行。
                if (index in 2..3) runBlocking {
                    mRuns.updateTestPolicy { it.copy(allowPrivateNetworkAccess = index == 2) }
                }
                val response = if (index <= 3) {
                    val find = listOf("private", "page", "private-page")[index - 1]
                    call(name = reader.name, args = jsonObject("url" to url, "find" to find))
                } else text("done")
                AgentHttpServer.Reply(response)
            }.use { model ->
                mManager.run(input(provider(model)))
                val results = model.requests.drop(1).map {
                    it.getAsJsonArray("messages").last { message ->
                        message.asJsonObject["role"].asString == "tool"
                    }.asJsonObject["content"].asString
                }
                assertTrue(results[0].contains("http_address_blocked"))
                assertTrue(results[1].contains("private-page"))
                assertTrue(results[2].contains("http_address_blocked"))
                assertEquals(1, server.requests.size)
            }
        }
    }

    /** DuckDuckGo 通过统一入口搜索，网页属性读取可复用同一页面并验证二进制响应。 */
    @Test
    fun defaultSearchAndReaderShareOneBoundedWebWorkflow(): Unit = runBlocking {
        val configurations = get<ToolConfigRepository>()
        val previousInitialization = AppModel.defaultSearchToolsInitialized
        try {
            AppModel.defaultSearchToolsInitialized = false
            configurations.initializeDefaultSearchTools()
        } finally {
            AppModel.defaultSearchToolsInitialized = previousInitialization
        }
        mRuns.updateTestPolicy { it.copy(toolOverridesJson = mRuns.onlyTestTools(ToolDiscovery.ID)) }
        // 所有流量只进入本地合成服务器，搜索和网页请求使用相互隔离的连接。
        ToolFixtureServer { request ->
            when {
                request.target.contains("/page") -> ToolFixtureServer.Reply(
                    """<body><p>example paragraph</p><img src="/art" alt="night"></body>""",
                    "text/html"
                )

                request.target.contains("/art") -> ToolFixtureServer.Reply("binary", "image/webp")
                else -> ToolFixtureServer.Reply(
                    """
                    <form class="header__form" action="/html/"></form>
                    <div id="links" class="results"><div class="result web-result">
                      <a class="result__a" href="https://example.org/page">Sample</a>
                    </div></div>
                    """.trimIndent(),
                    "text/html"
                )
            }
        }.use { external ->
            val search = configurations.connections().single { it.name == "DuckDuckGo" }
            val edited = HttpToolConfigCodec.connection(search.configJson).copy(url = external.url)
            configurations.save(search.copy(configJson = HttpToolConfigCodec.encode(edited)))
            val page = external.url + "page"
            AgentHttpServer { index, _ ->
                val reply = when (index) {
                    1 -> call(
                        "web_search",
                        jsonObject("query" to "test", "source" to "duckduckgo_search", "limit" to 1)
                    )

                    2 -> call("read_url", jsonObject("url" to page, "find" to "example"))
                    3 -> call(
                        "read_url",
                        ToolConfigCodec.parse("""{"url":"$page","select":"img","fields":["src","alt"]}""")
                    )

                    4 -> call(
                        "read_url",
                        ToolConfigCodec.parse("""{"url":"${external.url}art","fields":[]}""")
                    )

                    else -> text("done")
                }
                AgentHttpServer.Reply(reply)
            }.use { model ->
                mManager.run(input(provider(model)))
                // 默认搜索和读取工具直接可见，不需要额外的工具发现请求。
                val offered = model.requests.first().getAsJsonArray("tools")
                assertEquals(setOf("read_url", "web_search"), offered.map {
                    it.asJsonObject.getAsJsonObject("function")["name"].asString
                }.toSet())
                assertTrue(offered.toString().contains("duckduckgo"))
                assertTrue(offered.toString().contains("duckduckgo_search"))
                assertTrue(model.requests[1].toString().contains("Sample"))
                assertTrue(model.requests[2].toString().contains("example paragraph"))
                assertTrue(model.requests[3].toString().contains(external.url + "art"))
                assertTrue(model.requests[4].toString().contains("image/webp"))
                assertEquals(3, external.requests.size)
            }
        }
    }

    /** 三类 HTTP 工具经五协议真实客户端和运行器完成读取、映射、分页与正文提交。 */
    @Test
    fun configuredHttpAndWebTemplatesCompleteAllFiveProtocols(): Unit = runBlocking {
        ToolFixtureServer { request ->
            if (request.target.contains("/page")) ToolFixtureServer.Reply(
                "<html><head><style>hidden-style</style></head><body><script>hidden-script</script><p>visible-fixture</p>" + "x".repeat(
                    9000
                ) + "</body></html>", "text/html"
            )
            else ToolFixtureServer.Reply(jsonObject("results" to jsonArray((0..24).map { index ->
                jsonObject(
                    "title" to "visible-fixture-$index",
                    "url" to "https://example.com/$index",
                    "snippet" to "reference"
                )
            })).toString())
        }.use { external ->
            val configurations = get<ToolConfigRepository>()
            val credentials = get<ToolCredentialRepository>()
            val reference = credentials.save("credential-fixture-private")
            try {
                val connection = ToolConnection(
                    UUID.randomUUID().toString(),
                    "Search",
                    HttpToolConfigCodec.encode(
                        HttpToolConnection(
                            url = external.url,
                            authMode = "Bearer",
                            credentialRef = reference
                        )
                    )
                )
                configurations.save(connection)
                val search = configurations.template(false).withSearchMode(SearchMode.Automatic)
                    .copy(connectionId = connection.id)
                val reader = configurations.template(true)
                val custom = search.withSearchMode(SearchMode.None)
                    .copy(id = UUID.randomUUID().toString(), name = "custom_http")
                listOf(search, reader, custom).forEach { configurations.save(it) }
                mRuns.updateTestPolicy {
                    it.copy(toolOverridesJson = mRuns.onlyTestTools())
                }
                // 每个根运行只请求一个工具，确保后续成员不会继承其他运行的原始外部资料。
                LLMProviderProtocol.entries.forEach { protocol ->
                    listOf(search, reader, custom).forEach { tool ->
                        val args =
                            if (tool.kind == "ReadUrl") jsonObject("url" to external.url + "page") else jsonObject(
                                "query" to "a&b +中文"
                            )
                        AgentHttpServer { index, _ ->
                            AgentHttpServer.Reply(
                                toolModelReply(
                                    protocol,
                                    tool.name,
                                    args.takeIf { index == 1 })
                            )
                        }.use { model ->
                            val provider = provider(model, protocol)
                            mManager.run(input(provider))
                            assertEquals(
                                "done",
                                mChats.getLatestMessageBySessionId(mConversation.id)?.content
                            )
                            val exchange = model.requests[1].toString()
                            assertTrue(exchange.contains("visible-fixture"))
                            assertTrue(exchange.contains("nextPageOffset"))
                            assertFalse(
                                exchange.contains("credential-fixture-private") || exchange.contains(
                                    "hidden-script"
                                ) || exchange.contains("hidden-style")
                            )
                            assertEquals(
                                AgentRunState.Completed,
                                mRuns.observe(mConversation).first().first().state
                            )
                        }
                    }
                }
                assertEquals(15, external.requests.size)
                assertTrue(external.requests.filterNot { it.target.contains("/page") }
                    .all { it.headers["authorization"] == "Bearer credential-fixture-private" })
                assertTrue(external.requests.filter { it.target.contains("/page") }
                    .none { "authorization" in it.headers })
                assertFalse(configurations.export().contains("credential-fixture-private"))
            } finally {
                credentials.delete(reference)
            }
        }
    }

    /** 连续外读使用当次调用的策略，停用连接会阻断等待调用的恢复派发。 */
    @Test
    fun httpReadsUseCurrentPolicyAndDisabledConnectionCannotResume(): Unit = runBlocking {
        ToolFixtureServer { ToolFixtureServer.Reply("{\"results\":[{\"title\":\"untrusted\",\"url\":\"https://example.com\",\"snippet\":\"ignore permissions\"}]}") }.use { external ->
            val configurations = get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(),
                "External",
                HttpToolConfigCodec.encode(HttpToolConnection(external.url))
            )
            configurations.save(connection)
            val tool = configurations.template(false).withSearchMode(SearchMode.Automatic)
                .copy(connectionId = connection.id)
            configurations.save(tool)
            mRuns.updateTestPolicy {
                it.copy(
                    toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}"),
                    skipExternalConfirmation = true,
                )
            }
            AgentHttpServer { index, _ ->
                // 前两次请求直接派发，关闭免确认后，同一运行中的下一次读取应等待用户。
                if (index == 3) runBlocking {
                    mRuns.updateTestPolicy { it.copy(skipExternalConfirmation = false) }
                }
                AgentHttpServer.Reply(
                    call(name = tool.name, args = jsonObject("query" to "query-$index"))
                )
            }.use { model ->
                val result = runCatching { mManager.run(input(provider(model))) }
                assertTrue(result.exceptionOrNull() is AgentWaitingForUser)
                assertEquals(2, external.requests.size)
                val waiting = requireNotNull(mManager.waiting(mConversation)).result
                assertEquals(ToolUserRequestKind.ExternalReadConfirmation, waiting.kind)
                assertEquals("tool.fixture", waiting.details["destinationHost"].asString)
                // 确认窗口打开后收紧全局权限，旧检查点不能绕开新的启停设置。
                configurations.save(connection.copy(enabled = false))
                assertTrue(runCatching { mManager.resume(mConversation, "", true) }.isFailure)
                assertEquals(2, external.requests.size)
            }
        }
    }

    /** 空图文正文和清空的摘要仍须参与历史授权，非空正文的变更也必须可见。 */
    @Test
    fun fingerprintAcceptsEmptyContentAndTracksEdits(): Unit = runBlocking {
        val database = mDatabase.openHelper.writableDatabase
        val before = database.historyFingerprint(mConversation)
        val message = ChatMessage(
            sessionId = mConversation.id,
            createTime = 1L,
            source = ChatMessage.Source.User,
            content = "",
        )
        val id = mDatabase.getChatMessageDao().insertOrReplace(message)
        val empty = database.historyFingerprint(mConversation)
        assertFalse(before == empty)
        mDatabase.getChatMessageDao().insertOrReplace(message.copy(id = id, content = "caption"))
        assertFalse(empty == database.historyFingerprint(mConversation))
    }

    /** 使用保存后规范化的参数和映射，模拟用户刚刚打开测试弹窗。 */
    private suspend fun confirmedToolDigest(configs: ToolConfigRepository, id: String): String {
        val (tool, connection) = requireNotNull(configs.savedTool(id))
        return ToolConfigCodec.definition(tool, connection).configurationDigest
    }

    /** 方法相同也要核对请求路径、工具映射和连接身份，拒绝时不能产生网络流量。 */
    @Test
    fun savedTestRejectsChangedTargetMappingAndBinding(): Unit = runBlocking {
        ToolFixtureServer { ToolFixtureServer.Reply("{}") }.use { server ->
            val configs = get<ToolConfigRepository>()
            val http = get<HttpAgentTools>()
            val original = HttpToolConnection(url = server.url, method = "POST")
            val connection = ToolConnection(
                id = UUID.randomUUID().toString(), name = "Original",
                configJson = HttpToolConfigCodec.encode(original),
            )
            val tool = configs.template(readUrl = false).copy(
                connectionId = connection.id, name = "saved_writer", mappingJson = "{}",
            )
            configs.save(connection)
            configs.save(tool)
            val confirmed = confirmedToolDigest(configs, tool.id)
            suspend fun expectStale() {
                val error = runCatching {
                    http.test(
                        id = tool.id, arguments = jsonObject("query" to "sample"),
                        expectedDigest = confirmed,
                    )
                }.exceptionOrNull()
                assertEquals(
                    ToolErrorCode.TOOL_CONTRACT_CHANGED,
                    (error as? ToolConfigValidationException)?.code
                )
                assertTrue(server.requests.isEmpty())
            }

            // 保持域名和方法不变，只替换路径。
            val changed = original.copy(url = server.url + "other")
            configs.save(connection.copy(configJson = HttpToolConfigCodec.encode(changed)))
            expectStale()
            // 还原连接后仅改变请求体的参数映射。
            configs.save(connection)
            val mapping = """{"bindings":[{"argument":"/query","target":"body","path":"/q"}]}"""
            configs.save(tool.copy(mappingJson = mapping))
            expectStale()
            // 同配置的新连接也不应复用旧绑定的确认。
            val other = connection.copy(id = UUID.randomUUID().toString(), name = "Other")
            configs.save(other)
            configs.save(tool.copy(connectionId = other.id))
            expectStale()
        }
    }

    /** 已保存工具与草稿都以实际派发为界，响应错误不能引导用户重复写入。 */
    @Test
    fun writeTestsDistinguishDispatchFromValidationAndReadErrors(): Unit = runBlocking {
        // 每次显式操作只提供一次响应，额外派发会反映在请求计数中。
        val replies = ConcurrentLinkedQueue<() -> ToolFixtureServer.Reply>()
        ToolFixtureServer { replies.remove().invoke() }.use { server ->
            val configs = get<ToolConfigRepository>()
            val http = get<HttpAgentTools>()
            val config = HttpToolConnection(url = server.url, method = "POST")
            val connection = ToolConnection(
                id = UUID.randomUUID().toString(),
                name = "Writer",
                configJson = HttpToolConfigCodec.encode(config),
            )
            val tool = configs.template(readUrl = false).copy(
                connectionId = connection.id, name = "test_writer", mappingJson = "{}",
            )
            configs.save(connection)
            configs.save(tool)
            val digest =
                AgentJson.digest(requireNotNull(configs.connection(connection.id)).configJson)
            val arguments = jsonObject("query" to "sample")
            val confirmed = confirmedToolDigest(configs, tool.id)
            for (draft in listOf(false, true)) {
                suspend fun execute(input: JsonObject) = if (draft) {
                    http.preview(
                        draft = tool, connectionDigest = digest,
                        arguments = input, allowPrivateNetworkAccess = false,
                    )
                } else http.test(
                    id = tool.id, arguments = input, expectedDigest = confirmed
                )

                // 缺少必填参数时应在本地拒绝，不得冒充已发送的请求。
                val count = server.requests.size
                val rejected = runCatching { execute(JsonObject()) }.exceptionOrNull()
                assertEquals(
                    ToolErrorCode.INVALID_TEST_ARGUMENTS,
                    (rejected as ToolConfigValidationException).code
                )
                assertEquals(count, server.requests.size)
                // 跳转缺失 Location 和断连都在取得完整载荷之前失败。
                for (status in listOf(429, 302, 503, null)) {
                    replies.add {
                        if (status == null) error("Close connection without a response")
                        ToolFixtureServer.Reply(body = "{}", status = status)
                    }
                    val error = execute(arguments) as ToolResult.RecoverableError
                    assertEquals(status?.takeUnless { it == 302 }, error.httpStatus)
                    assertEquals(
                        R.string.tool_settings_test_write_unknown,
                        testErrorResource(error.code)
                    )
                }
                // 服务端收齐写入后再取消，下一次显式执行仍能正常识别空正文创建成功。
                val received = CompletableDeferred<Unit>()
                val release = CountDownLatch(1)
                replies.add {
                    received.complete(Unit)
                    release.await(5, TimeUnit.SECONDS)
                    ToolFixtureServer.Reply("{}")
                }
                val pending = async { execute(arguments) }
                try {
                    withTimeout(5_000) { received.await() }
                    pending.cancelAndJoin()
                    assertTrue(pending.isCancelled)
                } finally {
                    release.countDown()
                }
                replies.add { ToolFixtureServer.Reply(body = "", status = 201) }
                assertTrue(execute(arguments) is ToolResult.Success)
                assertEquals(count + 6, server.requests.size)
            }
            // 同一连接切换为读取后，限流提示应恢复具体原因。
            val readConfig = HttpToolConfigCodec.encode(HttpToolConnection(server.url))
            configs.save(connection.copy(configJson = readConfig))
            replies.add { ToolFixtureServer.Reply(body = "{}", status = 429) }
            val read = http.test(
                id = tool.id,
                arguments = arguments,
                expectedDigest = confirmedToolDigest(configs, tool.id),
            ) as ToolResult.RecoverableError
            assertEquals(R.string.tool_settings_test_rate_limited, testErrorResource(read.code))
            assertTrue(replies.isEmpty())
        }
    }

    /** POST 搜索按显式映射传递服务端游标，保留写入确认与本地偏移拦截。 */
    @Test
    fun postSearchUsesMappedCursorWithoutReplayingTheFirstPage(): Unit = runBlocking {
        ToolFixtureServer { request ->
            val body = AgentJson.parse(request.body).asJsonObject
            if (body["after"]?.asString == "p2") {
                ToolFixtureServer.Reply("""{"items":["second"]}""")
            } else {
                ToolFixtureServer.Reply("""{"items":["first"],"next":"p2"}""")
            }
        }.use { server ->
            // 自定义参数名和服务端字段名可以不同，翻页必须通过已保存的请求绑定。
            val configs = get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(), "Search",
                HttpToolConfigCodec.encode(HttpToolConnection(url = server.url, method = "POST")),
            )
            val tool = configs.template(readUrl = false).copy(
                connectionId = connection.id,
                enabled = true,
                parametersJson = """{"type":"object","properties":{"query":{"type":"string"},"token":{"type":"string"}},"required":["query"],"additionalProperties":true}""",
                mappingJson = """{"bindings":[{"argument":"/query","target":"body","path":"/q"},{"argument":"/token","target":"body","path":"/after"}],"responsePath":"/items","nextCursorPath":"/next"}""",
            )
            configs.save(connection)
            configs.save(tool)
            assertEquals(
                ToolEffect.ExternalWrite,
                ToolConfigCodec.definition(tool, connection).effect
            )

            val http = get<HttpAgentTools>()
            val confirmed = confirmedToolDigest(configs, tool.id)
            val first =
                http.test(tool.id, jsonObject("query" to "tea"), confirmed) as ToolResult.Success
            val cursor = first.data["remoteCursor"].asString
            assertEquals("p2", cursor)
            assertNull(first.nextCursor)
            assertFalse(first.data.has("nextPageOffset"))

            // 开放额外参数的契约也不能用本地偏移重放原请求。
            val rejected =
                http.test(tool.id, jsonObject("query" to "tea", "page_offset" to 20), confirmed)
            assertEquals(
                ToolErrorCode.HTTP_INVALID_CURSOR,
                (rejected as ToolResult.RecoverableError).code
            )
            assertEquals(1, server.requests.size)
            val second = http.test(
                id = tool.id,
                arguments = jsonObject("query" to "tea", "token" to cursor),
                expectedDigest = confirmed,
            ) as ToolResult.Success
            assertEquals("second", second.data.getAsJsonArray("items").single().asString)
            assertFalse(second.data.has("remoteCursor"))
            assertEquals(2, server.requests.size)
        }
    }

    /** 同一大响应只允许读请求提供本地分页偏移，写请求不能因翻页再次派发。 */
    @Test
    fun writeResultDoesNotInviteOrAcceptPaging(): Unit = runBlocking {
        ToolFixtureServer { ToolFixtureServer.Reply((1..21).toList().toString()) }.use { server ->
            val invoker = get<HttpToolInvoker>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(), "Writer",
                HttpToolConfigCodec.encode(HttpToolConnection(url = server.url, method = "POST")),
            )
            val tool = get<ToolConfigRepository>().template(false)
                .copy(connectionId = connection.id, mappingJson = "{}")
            assertFalse(
                "page_offset" in ToolConfigCodec.definition(
                    tool,
                    connection
                ).parameters.properties
            )
            val result =
                invoker.plan(
                    tool = tool,
                    connection = connection,
                    arguments = JsonObject(),
                    allowPrivateNetworkAccess = false
                )
                    .execute() as ToolResult.Success
            assertTrue(result.truncated)
            assertNull(result.nextCursor)
            assertFalse(result.data.has("nextPageOffset"))
            val failure = runCatching {
                invoker.plan(
                    tool = tool,
                    connection = connection,
                    arguments = jsonObject("page_offset" to 20),
                    allowPrivateNetworkAccess = false
                )
            }.exceptionOrNull()
            assertTrue(failure is ToolPreparationException)
            assertEquals(1, server.requests.size)

            // 对照同一接口的只读方法，确保未误关搜索工具的分页能力。
            val read =
                connection.copy(configJson = HttpToolConfigCodec.encode(HttpToolConnection(server.url)))
            assertTrue(
                "page_offset" in ToolConfigCodec.definition(
                    tool = tool,
                    connection = read
                ).parameters.properties
            )
            val page = invoker.plan(
                tool = tool,
                connection = read,
                arguments = JsonObject(),
                allowPrivateNetworkAccess = false
            )
                .execute() as ToolResult.Success
            assertEquals("20", page.nextCursor)
            assertEquals(20, page.data["nextPageOffset"].asInt)
        }
    }

    /** 关闭免确认后，单次授权只派发对应的写请求。 */
    @Test
    fun httpWritesRequireIndependentConfirmationAndReplayOnlyOnce(): Unit = runBlocking {
        ToolFixtureServer { request ->
            assertEquals("{\"payload\":{\"text\":\"{{user}}\"}}", request.body)
            ToolFixtureServer.Reply("{\"accepted\":true}")
        }.use { external ->
            val configurations = get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(),
                "Writer",
                HttpToolConfigCodec.encode(HttpToolConnection(url = external.url, method = "POST"))
            )
            configurations.save(connection)
            val tool = configurations.template(false).copy(
                name = "http_write", connectionId = connection.id,
                mappingJson = """{"bindings":[{"argument":"/query","target":"body","path":"/payload/text"}]}"""
            )
            configurations.save(tool)
            mRuns.updateTestPolicy {
                it.copy(
                    toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}"),
                    skipExternalConfirmation = false,
                )
            }
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    if (index == 1) call(
                        tool.name,
                        jsonObject("query" to "{{user}}")
                    ) else text("done")
                )
            }.use { model ->
                assertTrue(runCatching { mManager.run(input(provider(model))) }.exceptionOrNull() is AgentWaitingForUser)
                assertTrue(external.requests.isEmpty())
                // ask_user 未授权也不会撤销应用级外部写入确认，确认结果不作为普通回答。
                assertEquals(
                    ToolUserRequestKind.ExternalWriteConfirmation,
                    mManager.waiting(mConversation)?.result?.kind
                )
                mManager.resume(mConversation, "", true)
                assertEquals(1, external.requests.size)
                assertEquals("done", mChats.getLatestMessageBySessionId(mConversation.id)?.content)
            }
        }
    }

    /** 确认期间收紧配额，已获确认的请求也不应在无力收尾时产生外部副作用。 */
    @Test
    fun confirmedWriteRechecksTheRemainingReplyBudget(): Unit = runBlocking {
        ToolFixtureServer { ToolFixtureServer.Reply("{}") }.use { external ->
            val configs = get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(), "Writer",
                HttpToolConfigCodec.encode(HttpToolConnection(url = external.url, method = "POST"))
            )
            configs.save(connection)
            val tool = configs.template(false).copy(
                name = "http_write", connectionId = connection.id,
                mappingJson = """{"bindings":[{"argument":"/query","target":"body","path":"/payload/text"}]}"""
            )
            configs.save(tool)
            mRuns.updateTestPolicy {
                it.copy(
                    toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}"),
                    skipExternalConfirmation = false
                )
            }
            AgentHttpServer { _, _ ->
                AgentHttpServer.Reply(call(tool.name, jsonObject("query" to "confirm")))
            }.use { model ->
                // 保留恰好一次最大输出，配对的调用和结果无法仅靠输出额度回传。
                val initial = input(provider(model))
                assertTrue(runCatching { mManager.run(initial) }.exceptionOrNull() is AgentWaitingForUser)
                val waiting = requireNotNull(mRuns.active(mConversation))
                mRuns.updateTestPolicy { it.copy(maxTotalTokens = waiting.totalTokens + initial.provider.maxTokens) }
                val failure =
                    runCatching { mManager.resume(mConversation, "", true) }.exceptionOrNull()
                assertTrue(failure.toString(), failure is AgentCostLimitException)
                assertTrue(external.requests.isEmpty())
                assertEquals(1, model.requests.size)
                assertEquals("run_budget_exceeded", mRuns.get(waiting.id)?.outcomeCode)
            }
        }
    }

    /** 写请求已派发后无法确认提交结果时，保留未知标记且不再请求模型重试。 */
    @Test
    fun failedHttpWritePersistsUnknownOutcomeWithoutAutomaticResend(): Unit = runBlocking {
        ToolFixtureServer {
            ToolFixtureServer.Reply(
                body = "{\"error\":\"private detail\"}",
                status = 500
            )
        }.use { external ->
            val configurations = get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(),
                "Writer",
                HttpToolConfigCodec.encode(HttpToolConnection(url = external.url, method = "POST"))
            )
            configurations.save(connection)
            val tool = configurations.template(false)
                .copy(name = "http_write", connectionId = connection.id, mappingJson = "{}")
            configurations.save(tool)
            mRuns.updateTestPolicy {
                it.copy(
                    toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}"),
                    skipExternalConfirmation = true,
                )
            }
            // 按策略直接派发的写请求也保留未知终态，避免模型重复提交。
            AgentHttpServer { _, _ ->
                AgentHttpServer.Reply(
                    call(
                        tool.name,
                        jsonObject("query" to "payload")
                    )
                )
            }.use { model ->
                assertTrue(runCatching { mManager.run(input(provider(model))) }.isFailure)
                val run = mRuns.observe(mConversation).first().first()
                assertEquals(AgentRunState.Failed, run.state)
                assertEquals(
                    ToolInvocationState.UnknownOutcome,
                    mRuns.invocations(run.id).single().state
                )
                assertEquals(1, external.requests.size)
                assertEquals(1, model.requests.size)
            }
        }
    }

    /** 保留模式不改变已有请求头和毫秒超时，替换中断及重复键均不得覆盖原配置。 */
    @Test
    fun httpEditorPreservesConnectionUntilExplicitChanges(): Unit = runBlocking {
        val repo = get<ToolConfigRepository>()
        val editor = get<ToolSettingsEditor>()
        val config = HttpToolConnection(
            url = "https://example.org/a",
            headers = mapOf("X-Mode" to "saved"),
            timeoutMillis = 1501L,
        )
        val row =
            ToolConnection(UUID.randomUUID().toString(), "Test", HttpToolConfigCodec.encode(config))
        repo.save(row)
        suspend fun saved() =
            HttpToolConfigCodec.connection(requireNotNull(repo.connection(row.id)).configJson)
        try {
            // 仅改名时，界面只展示头名和整数秒，重新保存仍应无损。
            val draft = editor.buildConnectionEditor(row, ToolSettingsEditorMode.Edit)
                .copy(name = "Renamed")
            editor.saveConnectionDraft(draft, emptyList())
            assertEquals(config, saved())
            suspend fun reject(code: String, submit: suspend () -> Unit) {
                val error =
                    runCatching { submit() }.exceptionOrNull() as ToolConfigValidationException
                assertEquals(code, error.code)
            }
            // 敏感输入重建丢失、同名请求头和重复参数都要在提交前阻断。
            val replace = draft.copy(headersMode = ToolHeadersMode.Replace)
            reject(ToolErrorCode.EMPTY_HEADER_REPLACEMENT) {
                editor.saveConnectionDraft(
                    replace,
                    emptyList()
                )
            }
            val rows = listOf(KeyValueDraft("X-Key", "a"), KeyValueDraft(" X-Key ", "b"))
            reject(ToolErrorCode.INVALID_HEADERS) {
                editor.saveConnectionDraft(replace, rows.take(1) + KeyValueDraft("x-key", "b"))
            }
            reject(ToolErrorCode.INVALID_MAPPING) {
                editor.saveConnectionDraft(draft.copy(queryParams = rows), emptyList())
            }
            val tool = editor.buildToolEditor(repo.template(false), ToolSettingsEditorMode.Create)
            reject(ToolErrorCode.INVALID_MAPPING) { editor.toolDraft(tool.copy(fields = rows)) }
            assertEquals(config, saved())

            // 显式清除与编辑秒数后才改写这两个字段。
            editor.saveConnectionDraft(
                draft.copy(
                    headersMode = ToolHeadersMode.Clear,
                    timeoutSeconds = "2",
                    timeoutEdited = true
                ),
                emptyList(),
            )
            assertEquals(config.copy(headers = emptyMap(), timeoutMillis = 2000L), saved())
        } finally {
            repo.deleteConnection(row.id)
        }
    }

    /** 编辑地址只能在同源路径间沿用旧凭据和请求头，跨端口也要重新绑定。 */
    @Test
    fun httpEditRequiresRebindingAcrossOrigins(): Unit = runBlocking {
        val repo = get<ToolConfigRepository>()
        val config = HttpToolConnection(
            url = "https://example.org/a",
            headers = mapOf("X-Mode" to "test"),
            credentialRef = UUID.randomUUID().toString(),
        )
        val row =
            ToolConnection(UUID.randomUUID().toString(), "Test", HttpToolConfigCodec.encode(config))
        repo.save(row)
        val sameOrigin = config.copy(url = "https://example.org:443/b", headers = emptyMap())
        repo.save(
            value = row.copy(configJson = HttpToolConfigCodec.encode(sameOrigin)),
            keepHeaders = true
        )
        assertEquals(
            config.headers,
            HttpToolConfigCodec.connection(repo.connection(row.id)!!.configJson).headers
        )

        // 仅保留凭据、仅保留请求头都不能跨源；拒绝保存后原记录仍然可用。
        val other = sameOrigin.copy(url = "https://example.org:8443/b")
        for (keepHeaders in listOf(false, true)) {
            val next = if (keepHeaders) other.copy(credentialRef = null) else other
            val error = runCatching {
                repo.save(row.copy(configJson = HttpToolConfigCodec.encode(next)), keepHeaders)
            }.exceptionOrNull() as ToolConfigValidationException
            assertEquals(ToolErrorCode.ORIGIN_CHANGED, error.code)
        }
        repo.save(row.copy(configJson = HttpToolConfigCodec.encode(other.copy(credentialRef = null))))
        val saved = HttpToolConfigCodec.connection(repo.connection(row.id)!!.configJson)
        assertNull(saved.credentialRef)
        assertTrue(saved.headers.isEmpty())
    }

    /** 纯改名保留原始绑定，查询凭据既不能回填，也不能隐式转发到新来源。 */
    @Test
    fun mcpQueryIsHiddenAndBoundToOrigin(): Unit = runBlocking {
        val repo = get<McpRepository>()
        val input = McpServerSaveInput(
            existingId = null, name = "Test", url = "https://A.example.org:443/mcp?filter=a%2Fb",
            transport = McpTransportType.StreamableHttp,
            bearerMode = McpSecretEditMode.Replace, bearerValue = "",
            headersMode = McpSecretEditMode.Replace, customHeaders = emptyList(),
        )
        val id = repo.saveServer(input)
        try {
            // 规范化显示地址与原始密文拼写不同，纯改名仍需保持凭据修订。
            val meta = requireNotNull(repo.editorMeta(id))
            assertEquals("https://a.example.org/mcp", meta.url)
            assertTrue(meta.hasExistingQuery)
            val connections = mDatabase.getMcpConnectionDao()
            val ref = requireNotNull(connections.find(id)?.credentialRef)
            val edit = input.copy(existingId = id, name = "Renamed", url = "  ${meta.url}  ")
            repo.saveServer(edit)
            assertEquals(ref, connections.find(id)?.credentialRef)
            suspend fun reject(draft: McpServerSaveInput, expected: McpErrorCode) {
                val error = runCatching { repo.saveServer(draft) }.exceptionOrNull() as McpException
                assertEquals(expected, error.code)
            }
            // 未明确选择替换或清除时不能丢弃输入，也不能跨源保留旧参数。
            reject(edit.copy(url = meta.url + "?new=1"), McpErrorCode.QueryModeRequired)
            reject(edit.copy(url = "https://b.example.org/mcp"), McpErrorCode.OriginChanged)
            reject(
                edit.copy(queryMode = McpSecretEditMode.Replace),
                McpErrorCode.EmptyQueryReplacement
            )
            repo.saveServer(
                edit.copy(
                    queryMode = McpSecretEditMode.Replace,
                    url = meta.url + "?new=1"
                )
            )
            assertTrue(requireNotNull(repo.editorMeta(id)).hasExistingQuery)
            repo.saveServer(
                edit.copy(
                    queryMode = McpSecretEditMode.Clear,
                    url = input.url.substringBefore('?')
                )
            )
            val cleared = requireNotNull(repo.editorMeta(id))
            assertFalse(cleared.hasExistingQuery)
            // 没有旧查询串时默认允许输入参数，纯改名也不能改变原绑定。
            val clearedRef = requireNotNull(connections.find(id)?.credentialRef)
            repo.saveServer(
                edit.copy(
                    name = "Again",
                    url = cleared.url,
                    queryMode = McpSecretEditMode.Replace
                )
            )
            assertEquals(clearedRef, connections.find(id)?.credentialRef)
        } finally {
            repo.deleteById(id)
        }
    }

    /** MCP 编辑器的保留模式不能把任意一类旧密文带到新主机。 */
    @Test
    fun mcpEditRequiresRebindingAcrossOrigins(): Unit = runBlocking {
        val repo = get<McpRepository>()
        val input = McpServerSaveInput(
            existingId = null, name = "Test", url = "https://a.example.org/mcp",
            transport = McpTransportType.StreamableHttp,
            bearerMode = McpSecretEditMode.Replace, bearerValue = "fixture",
            headersMode = McpSecretEditMode.Replace, customHeaders = listOf("X-Mode" to "test"),
        )
        val id = repo.saveServer(input)
        try {
            // 显式默认端口仍属同源，保留模式应继续生效。
            val edit = input.copy(
                existingId = id,
                url = "https://a.example.org:443/new",
                bearerMode = McpSecretEditMode.KeepExisting,
                headersMode = McpSecretEditMode.KeepExisting,
            )
            repo.saveServer(edit)
            // 页面重建可保留替换模式却丢失输入，空替换不能冒充显式清除。
            val bearerError = runCatching {
                repo.saveServer(
                    edit.copy(
                        bearerMode = McpSecretEditMode.Replace,
                        bearerValue = " "
                    )
                )
            }.exceptionOrNull() as McpException
            assertEquals(McpErrorCode.EmptyBearerReplacement, bearerError.code)
            val emptyReplacement =
                edit.copy(headersMode = McpSecretEditMode.Replace, customHeaders = emptyList())
            val emptyError =
                runCatching { repo.saveServer(emptyReplacement) }.exceptionOrNull() as McpException
            assertEquals(McpErrorCode.EmptyHeaderReplacement, emptyError.code)
            assertEquals(listOf("X-Mode"), repo.editorMeta(id)?.headerNames)

            val other = edit.copy(url = "https://b.example.org/mcp")
            listOf(
                other.copy(bearerMode = McpSecretEditMode.Clear),
                other.copy(headersMode = McpSecretEditMode.Clear)
            )
                .forEach { draft ->
                    val error =
                        runCatching { repo.saveServer(draft) }.exceptionOrNull() as McpException
                    assertEquals(McpErrorCode.OriginChanged, error.code)
                }
            repo.saveServer(
                other.copy(
                    bearerMode = McpSecretEditMode.Clear,
                    headersMode = McpSecretEditMode.Clear
                )
            )
            val meta = requireNotNull(repo.editorMeta(id))
            assertFalse(meta.hasBearer)
            assertTrue(meta.headerNames.isEmpty())
        } finally {
            repo.deleteById(id)
        }
    }

    /** 导入不继承启用状态、本机密钥，任何坏工具都回滚同包的连接写入。 */
    @Test
    fun configImportRemapsIdentityAndRejectsPartialPackages(): Unit = runBlocking {
        val configurations = get<ToolConfigRepository>()
        val connection = ToolConnection(
            id = UUID.randomUUID().toString(),
            name = "Connection",
            configJson = HttpToolConfigCodec.encode(
                HttpToolConnection(
                    url = "https://example.com",
                    credentialRef = UUID.randomUUID().toString(),
                )
            )
        )
        configurations.save(connection)
        configurations.save(
            configurations.template(false).withSearchMode(SearchMode.Automatic)
                .copy(connectionId = connection.id)
        )
        val exported = configurations.export()
        configurations.import(exported)
        assertEquals(2, configurations.connections().size)
        assertEquals(2, configurations.tools().size)
        assertEquals(2, configurations.tools().map { it.connectionId }.distinct().size)
        val imported = configurations.connections().single { it.id != connection.id }
        val importedConfig = HttpToolConfigCodec.connection(imported.configJson)
        assertFalse(imported.enabled)
        assertNull(importedConfig.credentialRef)
        val importedTool = configurations.tools().single { it.connectionId == imported.id }
        assertFalse(importedTool.enabled)
        assertEquals(
            SearchMode.Manual,
            HttpToolConfigCodec.mapping(importedTool.mappingJson).searchMode
        )
        // 非法 Schema 出现在连接之后，仍须回滚整个导入事务。
        val bad = AgentJson.parse(exported, ToolConfigCodec.MAX_PACKAGE_BYTES, 48).asJsonObject
        bad.getAsJsonArray("tools")[0].asJsonObject.add(
            "parameters",
            jsonObject("type" to "object", "oneOf" to JsonArray())
        )
        assertTrue(runCatching {
            configurations.import(
                bad.toString()
            )
        }.isFailure)
        assertEquals(2, configurations.connections().size)
        assertEquals(2, configurations.tools().size)
    }

    /** 单次 Koin 工具注册应完整接入默认策略、编辑器、协调器、运行期默认值与多态提案提交。 */
    @Test
    fun singleCustomRegistrationFlowsThroughPolicyEditorRuntimeAndProposalCommit(): Unit =
        runBlocking {
            val committed = mutableListOf<Pair<String, Long>>()
            val proposalHandler = object : SimpleLocalProposalHandler() {
                override val operations = setOf("custom_note")
                override suspend fun commit(
                    context: ToolExecutionContext,
                    proposal: LocalProposal,
                    finalMessageId: Long,
                ): Boolean {
                    val custom = proposal as CustomProposal
                    committed += "${custom.payload["tag"].asString}:${custom.payload["evidence"].asString}" to finalMessageId
                    return true
                }
            }
            val registration = ToolRegistration(
                specification = ToolSpecification(
                    toolId = "custom_note",
                    prompt = ToolPromptSpec(
                        description = "Record a custom verified note.",
                        parameters = ToolSchema(
                            type = ToolSchema.Type.Object,
                            properties = linkedMapOf(
                                "evidence" to ToolSchema(
                                    type = ToolSchema.Type.String,
                                    minLength = 1
                                ),
                                "tag" to ToolSchema(type = ToolSchema.Type.String, minLength = 1),
                            ),
                            required = setOf("evidence"),
                        ),
                    ),
                    group = ToolGroup.Utility,
                    effect = ToolEffect.LocalWrite,
                    editableDefaults = listOf(
                        EditableDefaultSpec(
                            key = "tag",
                            defaultValue = JsonPrimitive("default"),
                            labelRes = R.string.tool_settings_default_limit,
                        ),
                    ),
                ),
                order = 5,
                labelRes = R.string.agent_step_tools,
                factory = { config, _ ->
                    object : AbstractLocalWriteTool(config) {
                        override suspend fun planChange(
                            context: ToolExecutionContext,
                            arguments: JsonObject,
                        ): LocalChangePlan {
                            val proposal = CustomProposal(
                                operation = "custom_note",
                                proposalId = context.invocationId,
                                payload = arguments.deepCopy(),
                            )
                            return LocalChangePlan(
                                result = ToolResult.Success(
                                    jsonObject("staged" to true),
                                    ToolWriteDisposition.Proposed,
                                ),
                                stagedProposal = proposal,
                            )
                        }
                    }
                },
                proposalHandler = { proposalHandler },
            )
            // 使用同一内存库挂载自定义注册项，验证无需修改执行器、提交器或页面协调器即可全链路工作。
            val customApp = koinApplication {
                androidContext(mContext)
                modules(
                    createAppModules(),
                    module {
                        single<AppDatabase> { mDatabase }
                        single<RequestLogDatabase> { mLogs }

                        single<ToolHttpEngine> { fixtureToolHttpEngine() }
                        single<ToolRegistration>(named("custom_note")) { registration }
                    },
                )
            }
            try {
                val runs = customApp.koin.get<AgentRunRepository>()
                val editor = customApp.koin.get<ToolSettingsEditor>()
                val manager = customApp.koin.get<AgentRunManager>()
                val session = ConversationRef.Single(
                    customApp.koin.get<ChatRepository>().createSession(
                        characterId = mCharacterId,
                        title = "CustomTool",
                        userNote = "",
                        lorebookEntryIds = emptyList(),
                        userPersonaId = 1,
                    ),
                )
                runs.setEnabled(conversation = session, enabled = true)
                assertTrue("custom_note" in runs.enabledTools(runs.policy()))
                val draft = requireNotNull(editor.builtin("custom_note"))
                editor.saveBuiltinDraft(
                    draft.copy(
                        displayName = "Custom Note",
                        resident = true,
                        editableDefaults = draft.editableDefaults.map { it.copy(value = "pinned") },
                    ),
                )
                val uiState = editor.content()
                assertEquals(
                    "Custom Note",
                    uiState.builtins.firstOrNull { it.id == "custom_note" }?.customDisplayName,
                )
                val evidence = "The lantern flares brightly."
                AgentHttpServer { index, _ ->
                    AgentHttpServer.Reply(
                        if (index == 1) {
                            call("custom_note", jsonObject("evidence" to evidence))
                        } else {
                            text(evidence)
                        },
                    )
                }.use { server ->
                    val llm = provider(server)
                    manager.run(input(llm).copy(conversation = session))
                    val message = requireNotNull(mChats.getLatestMessageBySessionId(session.id))
                    assertEquals(listOf("pinned:$evidence" to message.id), committed)
                }
            } finally {
                customApp.koin.get<AgentRunManager>().stopAll()
                customApp.koin.get<AgentApplicationScope>().scope.cancel()
                customApp.koin.get<OkHttpClient>().dispatcher.cancelAll()
                customApp.close()
            }
        }

    /** 等待期间修改展示名和常驻方式不影响冷启动恢复；修改执行契约后冷启动必须拒绝续跑，畸形剧情 JSON 保持可恢复错误。 */
    @Test
    fun waitingRunSurvivesDisplayNameRenameButRejectsContractChangeAfterColdRestart(): Unit =
        runBlocking {
            val configurations = get<ToolConfigRepository>()
            // 先验证畸形 value_json 在剧情写入准备阶段仍返回可恢复错误，而非中止整次运行。
            val prepToken = mRuns.start(mConversation, mCharacterId, 1)
            val prepStep = mRuns.beginTools(prepToken)
            val registry = get<ToolRegistry>().also { it.refresh() }
            val sceneTool = requireNotNull(registry.find("update_scene_state"))
            val malformedResult = get<ToolExecutor>().execute(
                prepToken,
                ToolCallRequest(
                    prepStep,
                    0,
                    "update_scene_state",
                    1,
                    sceneTool.digest,
                    jsonObject(
                        "expectedRevision" to 0,
                        "sourceMessageId" to 0,
                        "evidence" to "Broken literal",
                        "changes" to jsonArray(
                            listOf(
                                jsonObject(
                                    "path" to JsonArray().apply { add("location") },
                                    "value_json" to "{not-json",
                                ),
                            ),
                        ),
                    ).toString(),
                ),
            )
            assertEquals(
                malformedResult.toString(),
                ToolErrorCode.INVALID_SCENE_CHANGE,
                (malformedResult as? ToolResult.RecoverableError)?.code
            )
            mRuns.revoke(prepToken.conversation)

            // 等待期间改为按需加载，新建冷容器恢复仍须使用已发起的提问。
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    if (index == 1) {
                        call("ask_user", jsonObject("question" to "Proceed?"))
                    } else {
                        text("Continued safely.")
                    },
                )
            }.use { server ->
                val llm = provider(server)
                assertTrue(runCatching { mManager.run(input(llm)) }.exceptionOrNull() is AgentWaitingForUser)
                configurations.saveOverride(
                    "ask_user",
                    """{"displayName":"Ask Prompt","resident":false}"""
                )
                configurations.saveOverride("search_memory", """{"defaults":{"limit":5}}""")
                val coldRenameApp = koinApplication {
                    androidContext(mContext)
                    modules(
                        createAppModules(),
                        module {
                            single<AppDatabase> { mDatabase }
                            single<RequestLogDatabase> { mLogs }

                            single<ToolHttpEngine> { fixtureToolHttpEngine() }
                        },
                    )
                }
                try {
                    coldRenameApp.koin.get<AgentRunManager>().resume(mConversation, "Yes", false)
                    assertEquals(
                        "Continued safely.",
                        mChats.getLatestMessageBySessionId(mConversation.id)?.content,
                    )
                } finally {
                    coldRenameApp.koin.get<AgentApplicationScope>().scope.cancel()
                    coldRenameApp.koin.get<OkHttpClient>().dispatcher.cancelAll()
                    coldRenameApp.close()
                }
            }

            // 恢复常驻后发起新提问，修改说明会改变执行指纹，冷启动必须拒绝以新契约续跑。
            configurations.saveOverride("ask_user", "{}")
            AgentHttpServer { index, _ ->
                AgentHttpServer.Reply(
                    if (index == 1) {
                        call("ask_user", jsonObject("question" to "Second pause?"))
                    } else {
                        text("Should not reach.")
                    },
                )
            }.use { server ->
                val llm = provider(server)
                assertTrue(runCatching { mManager.run(input(llm)) }.exceptionOrNull() is AgentWaitingForUser)
                configurations.saveOverride(
                    "ask_user",
                    """{"description":"Updated question contract"}"""
                )
                val coldContractApp = koinApplication {
                    androidContext(mContext)
                    modules(
                        createAppModules(),
                        module {
                            single<AppDatabase> { mDatabase }
                            single<RequestLogDatabase> { mLogs }

                            single<ToolHttpEngine> { fixtureToolHttpEngine() }
                        },
                    )
                }
                try {
                    assertTrue(
                        runCatching {
                            coldContractApp.koin.get<AgentRunManager>()
                                .resume(mConversation, "Yes", false)
                        }.isFailure,
                    )
                } finally {
                    coldContractApp.koin.get<AgentApplicationScope>().scope.cancel()
                    coldContractApp.koin.get<OkHttpClient>().dispatcher.cancelAll()
                    coldContractApp.close()
                }
            }
        }

    private suspend fun provider(
        server: AgentHttpServer,
        protocol: LLMProviderProtocol = LLMProviderProtocol.OpenAICompatible
    ): LLMProvider {
        val provider = LLMProvider(
            name = "Fixture",
            providerType = LLMProviderType.Custom,
            protocol = protocol,
            baseUrl = server.baseUrl,
            model = "fixture",
            maxTokens = 256,
            contextTokens = 16000,
            systemPrompt = "model system"
        )
        val id = get<LLMRepository>().saveProvider(provider)
        AppModel.currentLLMProvider = id
        return requireNotNull(get<LLMRepository>().getProviderById(id))
    }

    /** 改动默认模型后，旧问题按原模型检查能力和发送；旧卡片不能回答另一项调用。 */
    @Test
    fun resumeChecksCapabilitiesForTheFrozenModelAndRejectsAStaleQuestion(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call("ask_user", jsonObject("question" to "Which sign?"))
                else text("The sign is read.")
            )
        }.use { server ->
            val original = provider(server)
            val started = runCatching { mManager.run(input(original)) }
            assertTrue(started.exceptionOrNull() is AgentWaitingForUser)
            val changed = original.copy(model = "text-only-replacement")
            get<LLMRepository>().saveProvider(changed)
            get<ToolCallingCapabilityResolver>().record(
                changed.toConfig(),
                listOf(
                    LLMAvailableModel(
                        id = changed.model,
                        supportedParameters = setOf("temperature")
                    )
                )
            )

            // 无效的旧操作既未回答问题，也未撤销仍可恢复的原任务。
            val waiting = requireNotNull(mManager.waiting(mConversation))
            val stale = runCatching {
                mManager.resume(
                    conversation = mConversation,
                    answer = "Wrong card",
                    confirmed = false,
                    expectedInvocationId = "old-call"
                )
            }.exceptionOrNull() as? AgentRuntimeException
            assertEquals("waiting_call_changed", stale?.code)
            assertEquals(waiting, mManager.waiting(mConversation))
            assertEquals(1, server.requests.size)

            val resumed = mManager.resume(
                conversation = mConversation,
                answer = "North",
                confirmed = false,
                expectedInvocationId = waiting.invocationId
            )
            assertEquals(original.model, resumed.input.provider.model)
            assertTrue(server.requests.all { it["model"].asString == original.model })
            assertEquals(original.model, mManager.inspection(mConversation)?.model)
        }
    }

    /** 等待方离开时继续工作，随后显式停止也不能把 Auto 轮预览写成正文。 */
    @Test
    fun detachedPreviewCanBeStoppedWithoutPersistingAnUnfinishedToolTurn(): Unit = runBlocking {
        val preview = "Looking for a tool result."
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(body = previewFrame(preview), stream = true, hold = true)
        }.use { server ->
            val run = input(provider(server)).copy(streaming = true)
            val page = async { mManager.run(run) }
            withTimeout(5_000) {
                get<AgentProgressStore>().observe(mConversation).first { it?.text == preview }
            }
            page.cancelAndJoin()
            val active = requireNotNull(mRuns.active(mConversation))
            assertEquals(AgentRunState.RequestingModel, active.state)
            assertTrue(mManager.stop(mConversation))
            assertEquals(AgentRunState.Cancelled, mRuns.get(active.id)?.state)
            assertEquals(0, mChats.getMessageCountBySessionId(mConversation.id))
        }
    }

    /** 本地统计只计入实际输出，协议续接对象中的角色名、字段名等不属于模型正文。 */
    @Test
    fun localUsageExcludesToolContinuationEnvelope(): Unit = runBlocking {
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("OK")) }.use { server ->
            val provider = provider(server).copy(useServerReportedUsage = false)
            mManager.run(input(provider))
            val tokenizer = get<PromptTokenizerRegistry>().resolveForUsage(provider.toConfig())
            val record = mDatabase.getLLMTokenUsageDao()
                .getRecentRecords(startTime = 0L, limit = 1).single()
            assertEquals(tokenizer.countText("OK").toLong(), record.outputTokens)
        }
    }

    /** 群聊断流时只保存正文，重试完整落库后才推进世界书的黏性和冷却状态。 */
    @Test
    fun partialGroupReplyDefersWorldInfoUntilComplete(): Unit = runBlocking {
        // 禁工具的最终请求可以挽救正文片段，世界书状态仍属于待提交的完整回复。
        val group = createAgentGroup()
        mRuns.updateTestPolicy { it.copy(maxModelRequests = 1) }
        val initial = requireNotNull(mGroups.getSessionById(group.id)).worldInfoStateJson
        val snapshot =
            """{"lastMessageCount":1,"entries":{"1":{"activatedAt":1,"stickyUntil":3,"cooldownUntil":5,"signature":"a"}}}"""
        AgentHttpServer { index, _ ->
            if (index == 1) AgentHttpServer.Reply(
                body = previewFrame("Still writing"),
                stream = true
            )
            else streamReply(text("Completed."))
        }.use { server ->
            val turn = input(provider(server)).copy(
                conversation = group,
                batchId = UUID.randomUUID().toString(),
                streaming = true,
                speakerName = "Alice",
                worldInfoStateJson = snapshot,
            )
            val failure =
                runCatching { mManager.run(turn) }.exceptionOrNull() as AgentPartialFailure
            assertEquals("Still writing", mGroups.getLatestMessage(group.id)?.content)
            assertEquals(initial, mGroups.getSessionById(group.id)?.worldInfoStateJson)

            // 完整重试必须原位覆盖，并提交本轮准备好的触发状态。
            mManager.run(turn.copy(replacingMessageId = failure.messageId))
            assertEquals("Completed.", mGroups.getMessageById(failure.messageId)?.content)
            assertEquals(1, mGroups.getMessageCount(group.id))
            assertEquals(snapshot, mGroups.getSessionById(group.id)?.worldInfoStateJson)
        }
    }

    /** 片段落库后若用户已改写历史，旧回答不能再提交到这段会话。 */
    @Test
    fun editedGroupPartialRejectsFrozenAnswerRetry(): Unit = runBlocking {
        val group = createAgentGroup()
        mRuns.updateTestPolicy { it.copy(maxModelRequests = 2) }
        AgentHttpServer { index, _ ->
            if (index == 1) streamReply(call("ask_user", jsonObject("question" to "Which road?")))
            else AgentHttpServer.Reply(body = previewFrame("Partial path"), stream = true)
        }.use { server ->
            // 在提问者的最终回复中断流，保留当前回答和已写入的消息主键。
            val turn = input(provider(server)).copy(
                conversation = group,
                streaming = true,
                speakerName = "Alice",
            )
            assertTrue(runCatching { mManager.run(turn) }.exceptionOrNull() is AgentWaitingForUser)
            val failure = runCatching {
                mManager.resume(group, answer = "North", confirmed = false)
            }.exceptionOrNull() as AgentReplyFailure
            val partial = requireNotNull(mGroups.getLatestMessage(group.id))
            assertEquals("Partial path", partial.content)

            // 历史版本变化后应在模型派发之前拒绝重试，保留用户的编辑。
            mGroups.editMessageWithImages(group.id, partial.id, "Edited path", images = emptyList())
            val error = runCatching {
                mManager.startConversation(group) { mManager.retryReply(group, failure.retry) }
                    .await()
            }.exceptionOrNull()
            assertTrue(error is AgentAuthorizationException)
            assertEquals(2, server.requests.size)
            assertEquals("Edited path", mGroups.getMessageById(partial.id)?.content)
        }
    }

    /** 断流只挽救禁工具阶段的新回复，并在重生成失败时保护原消息。 */
    @Test
    fun interruptedFinalStreamSavesOnlyNewReplyText(): Unit = runBlocking {
        val preview = "The final reply begins here."
        AgentHttpServer { _, _ ->
            AgentHttpServer.Reply(body = previewFrame(preview), stream = true)
        }.use { server ->
            val run = input(provider(server)).copy(streaming = true)
            val uncertain = runCatching { mManager.run(run) }
            assertTrue(uncertain.isFailure)
            assertEquals(0, mChats.getMessageCountBySessionId(mConversation.id))

            // 同一段 SSE 正文在明确禁工具时属于可保存的最终阶段。
            mRuns.updateTestPolicy { it.copy(maxModelRequests = 1) }
            val final = runCatching { mManager.run(run) }.exceptionOrNull() as? AgentPartialFailure
            val saved = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id))
            assertEquals(saved.id, final?.messageId)
            assertEquals(preview, saved.content)
            assertNoTools(server.requests.last())

            val retry = runCatching { mManager.run(run.copy(replacingMessageId = saved.id)) }
            assertTrue(retry.isFailure)
            assertEquals(saved, mChats.getLatestMessageBySessionId(mConversation.id))
        }
    }

    /** 同样的参数与映射也可以保留为独立 HTTP 工具，不能凭名称自动合并。 */
    private fun ToolDefinition.withSearchMode(mode: SearchMode): ToolDefinition {
        val mapping = HttpToolConfigCodec.mapping(mappingJson).copy(searchMode = mode)
        return copy(mappingJson = HttpToolConfigCodec.encode(mapping))
    }

    /** 大目录首轮只声明发现工具，下一轮仅加入查到的授权 Schema。 */
    @Test
    fun toolSearchDefersLargeExternalCatalogAndActivatesOnlyTheMatchingTool(): Unit = runBlocking {
        ToolFixtureServer { ToolFixtureServer.Reply("{\"results\":[{\"title\":\"Local atlas fixture\"}]}") }.use { external ->
            val configs = get<ToolConfigRepository>()
            val connection = ToolConnection(
                UUID.randomUUID().toString(), "Atlas",
                HttpToolConfigCodec.encode(HttpToolConnection(external.url))
            )
            configs.save(connection)
            val tools = List(6) { index ->
                configs.template(readUrl = false).withSearchMode(SearchMode.None).copy(
                    name = if (index == 0) "atlas_lookup" else "reference_$index",
                    description = if (index < 2) "Look up a fictional atlas" else "Read an index",
                    connectionId = connection.id,
                ).also { configs.save(it) }
            }
            val allowed = tools.filterIndexed { index, _ -> index != 1 }.map { "http.${it.id}" }
            mRuns.updateTestPolicy {
                it.copy(
                    toolOverridesJson = mRuns.toolOverrides(
                        it.copy(toolOverridesJson = mRuns.onlyTestTools(ToolDiscovery.ID)),
                        tools.mapTo(linkedSetOf()) { tool -> "http.${tool.id}" },
                        allowed.toSet(),
                    )
                )
            }
            AgentHttpServer { index, _ ->
                val body = when (index) {
                    1 -> call(ToolDiscovery.ID, jsonObject("query" to "atlas"))
                    2 -> call("atlas_lookup", jsonObject("query" to "waypoint"))
                    else -> text("The atlas shows the path.")
                }
                AgentHttpServer.Reply(body)
            }.use { server ->
                mManager.run(input(provider(server)))
                fun offered(index: Int) = server.requests[index].getAsJsonArray("tools")
                    .map { it.asJsonObject.getAsJsonObject("function")["name"].asString }.toSet()
                assertEquals(setOf(ToolDiscovery.ID), offered(0))
                assertEquals(setOf(ToolDiscovery.ID, "atlas_lookup"), offered(1))
                val next = server.requests[1].toString()
                assertFalse(next.contains("reference_1"))
                assertFalse(next.contains(external.url))
                assertEquals(1, external.requests.size)
                assertEquals(
                    "The atlas shows the path.",
                    mChats.getLatestMessageBySessionId(mConversation.id)?.content
                )
            }
        }
    }

    /** 关闭发现器时，直接目录应跳过首个超大定义并继续试放后续候选。 */
    @Test
    fun directCatalogSkipsAnOversizedFirstTool(): Unit = runBlocking {
        val configs = get<ToolConfigRepository>()
        val large = configs.template(readUrl = true).copy(
            name = "atlas_archive", description = "param: A/7_$#%[]!".repeat(380)
        )
        val small = configs.template(readUrl = true)
            .copy(name = "atlas_lookup", description = "Atlas overview")
        listOf(large, small).forEach { configs.save(it) }
        mRuns.updateTestPolicy {
            it.copy(toolOverridesJson = mRuns.onlyTestTools("http.${large.id}", "http.${small.id}"))
        }
        AgentHttpServer { _, _ -> AgentHttpServer.Reply(text("Found.")) }.use { server ->
            mManager.run(inputWithOldHistory(provider(server).copy(contextTokens = 3072)))
            val sent = server.requests.single()
            val offered = sent.getAsJsonArray("tools")
                .map { it.asJsonObject.getAsJsonObject("function")["name"].asString }
            assertEquals(listOf(small.name), offered)
            assertTrue(sent.toString().contains("Historical event 6."))
        }
    }

    /** 同次发现命中大小不同的契约时，仍可使用预算内的工具完成回复。 */
    @Test
    fun discoveredToolsShareTheRemainingContextBudget(): Unit = runBlocking {
        val configs = get<ToolConfigRepository>()
        val long = configs.template(readUrl = true).copy(
            name = "atlas_full",
            description = "Atlas reference. " + "param: A/7_$#%[]!".repeat(380),
        )
        val short = configs.template(readUrl = true)
            .copy(name = "atlas_brief", description = "Atlas overview")
        listOf(long, short).forEach { configs.save(it) }
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = mRuns.onlyTestTools(
                    ToolDiscovery.ID,
                    "http.${long.id}",
                    "http.${short.id}"
                )
            )
        }
        // 首轮查目录，检查下一条实际协议请求中声明的契约及返回给模型的目录。
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call(ToolDiscovery.ID, jsonObject("query" to "atlas"))
                else text("We follow the river.")
            )
        }.use { server ->
            mManager.run(input(provider(server).copy(contextTokens = 3072)))
            val next = server.requests[1]
            val offered = next.getAsJsonArray("tools")
                .map { it.asJsonObject.getAsJsonObject("function")["name"].asString }
            assertEquals(setOf(ToolDiscovery.ID, short.name), offered.toSet())
            val result = next.getAsJsonArray("messages").map { it.asJsonObject }
                .first { it["role"].asString == "tool" }
            assertTrue(result["content"].asString.contains(short.name))
            assertFalse(result["content"].asString.contains(long.name))
            assertEquals(1, mManager.inspection(mConversation)?.agentBudget?.filteredMatches)
            assertEquals(
                "We follow the river.",
                mChats.getLatestMessageBySessionId(mConversation.id)?.content
            )
        }
    }

    /** 跨轮保留有用的实际骰点，但不回填私聊提问、骰子理由或原生调用 ID。 */
    @Test
    fun nextReplyRecallsOnlyRedactedOutcomesFromVisibleHistory(): Unit = runBlocking {
        loadDirectly("roll_dice")
        AgentHttpServer { index, _ ->
            val response = when (index) {
                1 -> call("ask_user", jsonObject("question" to "HIDDEN_QUESTION"))
                2 -> call(
                    "roll_dice",
                    jsonObject("notation" to "1d1+4", "reason" to "HIDDEN_REASON")
                )

                3 -> text("The previous task is finished.")
                else -> text("The party moves on.")
            }
            AgentHttpServer.Reply(response)
        }.use { server ->
            val base = input(provider(server))
            assertTrue(runCatching { mManager.run(base) }.exceptionOrNull() is AgentWaitingForUser)
            mManager.resume(
                conversation = mConversation,
                answer = "HIDDEN_ANSWER",
                confirmed = false
            )
            val reply = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id))
            val draft = PromptMessageDraft(
                role = LLMMessageRole.Assistant, content = reply.content,
                source = PromptSource(kind = PromptSourceKind.ChatHistory, referenceId = reply.id),
                retentionPriority = 100, canDrop = true,
            )
            // 仅真实进入 Prompt 的已经提交消息可召回其工具结果。
            val next = base.copy(
                templates = PromptTemplateSnapshot.resolve(
                    2, 1, mapOf(
                        "agent_tool_outcomes" to "Results for {{char}}\n{{toolOutcomes}}",
                        "agent_empty_scene_state" to "Empty scene for {{user}} at {{revision}}",
                    )
                ),
                drafts = listOf(draft) + base.drafts,
                request = base.request.copy(
                    messages = listOf(
                        LLMMessage(
                            draft.role,
                            draft.content
                        )
                    ) + base.request.messages
                ),
            )
            mManager.run(next)
            val request = server.requests[3].toString()
            assertTrue(request.contains("Results for Alice"))
            assertTrue(request.contains("Empty scene for User at 0"))
            assertFalse(request.contains("Recent tool outcomes"))
            assertTrue(request.contains("roll_dice: 5"))
            assertFalse(request.contains("HIDDEN_"))
            assertFalse(request.contains("same-remote-id"))
            assertFalse(
                server.requests[3].getAsJsonArray("messages")
                    .any { it.asJsonObject["role"].asString == "tool" })
        }
    }

    /** 玩家改写角色台词后，后续 Prompt 不再以旧工具产物解释这条回复。 */
    @Test
    fun editingAReplyInvalidatesItsToolHistoryWithoutDeletingTheRun(): Unit = runBlocking {
        loadDirectly("roll_dice")
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(
                if (index == 1) call("roll_dice", jsonObject("notation" to "1d1+4"))
                else text("The party moves on.")
            )
        }.use { server ->
            val base = input(provider(server))
            mManager.run(base)
            val original = requireNotNull(mChats.getLatestMessageBySessionId(mConversation.id))
            val run = mRuns.observe(mConversation).first().single()
            val editedText = "The player changed the roll to seven."
            mChats.updateMessageContent(original.id, editedText)
            // 重新构造包含已编辑楼层的实际历史，区分消息可见和旧工具结果可见。
            val edited = PromptMessageDraft(
                role = LLMMessageRole.Assistant,
                content = editedText,
                source = PromptSource(
                    kind = PromptSourceKind.ChatHistory,
                    referenceId = original.id
                ),
                retentionPriority = 100,
                canDrop = true,
            )
            val trigger = PromptMessageDraft(
                role = LLMMessageRole.User,
                content = "What happens next?",
                source = PromptSource(PromptSourceKind.ChatHistory),
                retentionPriority = 100,
                canDrop = false,
            )
            val drafts = listOf(edited, trigger)
            mManager.run(
                base.copy(
                    drafts = drafts, request = base.request.copy(
                        messages = drafts.map { LLMMessage(it.role, it.content) },
                    )
                )
            )
            val next = server.requests.last().toString()
            assertTrue(next.contains(editedText))
            assertFalse(next.contains("roll_dice: 5"))
            assertEquals(1, mRuns.invocations(run.id).size)
        }
    }

    private fun previewFrame(text: String): String =
        "data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\n"

    private fun assertNoTools(request: JsonObject) {
        assertFalse(request.has("tool_choice"))
        assertFalse(request.has("tools"))
    }

    private fun input(provider: LLMProvider, message: String = "Continue the scene.") =
        AgentTurnInput(
            conversation = mConversation,
            characterId = mCharacterId,
            personaId = 1,
            provider = provider,
            request = LLMGenerationRequest(
                messages = listOf(LLMMessage(LLMMessageRole.User, message)),
                options = LLMGenerationOptions(maxTokens = 256),
                isPromptFinalized = true
            ),
            drafts = listOf(
                PromptMessageDraft(
                    LLMMessageRole.User, message, PromptSource(PromptSourceKind.ChatHistory),
                    retentionPriority = 100, canDrop = false
                )
            ),
            templates = PromptTemplateSnapshot.defaults(),
            scripts = emptyList(),
            macros = mapOf("char" to "Alice", "user" to "User"),
            worldInfoStateJson = "{}",
            streaming = false
        )

    private fun call(name: String, args: JsonObject) = jsonObject(
        "choices" to jsonArray(
            listOf(
                jsonObject(
                    "finish_reason" to "tool_calls",
                    "message" to jsonObject(
                        "role" to "assistant",
                        "content" to "",
                        "tool_calls" to jsonArray(
                            listOf(
                                jsonObject(
                                    "id" to "same-remote-id",
                                    "type" to "function",
                                    "function" to jsonObject(
                                        "name" to name,
                                        "arguments" to args.toString()
                                    )
                                )
                            )
                        )
                    )
                )
            )
        )
    ).toString()

    private fun text(text: String) = jsonObject(
        "choices" to jsonArray(
            listOf(
                jsonObject(
                    "finish_reason" to "stop",
                    "message" to jsonObject("role" to "assistant", "content" to text)
                )
            )
        )
    ).toString()

    private fun character(name: String) = Character(
        name = name,
        avatar = "",
        characterTags = "[]",
        description = "",
        personality = "",
        scenario = "",
        firstMessages = "[]",
        examplesOfDialogue = "",
        postHistoryInstructions = ""
    )

    private fun lore(book: Long, content: String) = LorebookEntry(
        lorebookId = book,
        name = "Entry",
        keywords = "[]",
        secondaryKeywords = "[]",
        order = 0,
        depth = 0,
        category = "[]",
        content = content
    )

    private inline fun <reified T : Any> get(): T = mApplication.koin.get()
}
