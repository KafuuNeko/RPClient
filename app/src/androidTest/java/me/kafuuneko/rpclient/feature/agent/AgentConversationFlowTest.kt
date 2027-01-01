package me.kafuuneko.rpclient.feature.agent

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agent.model.AgentQuestionKind
import me.kafuuneko.rpclient.feature.agent.model.AgentUiAction
import me.kafuuneko.rpclient.feature.chat.ChatViewModel
import me.kafuuneko.rpclient.feature.chat.model.ChatGenerationState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatDialogState
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiIntent
import me.kafuuneko.rpclient.feature.chat.presentation.ChatPage
import me.kafuuneko.rpclient.feature.chat.presentation.ChatUiState
import me.kafuuneko.rpclient.feature.groupchat.GroupChatViewModel
import me.kafuuneko.rpclient.feature.groupchat.model.GroupChatGenerationState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatDialogState
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatPage
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiIntent
import me.kafuuneko.rpclient.feature.groupchat.presentation.GroupChatUiState
import me.kafuuneko.rpclient.feature.summarysettings.SummarySettingsActivity
import me.kafuuneko.rpclient.feature.toolsettings.ToolSettingsViewModel
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.llm.model.ToolCallingSetting
import me.kafuuneko.rpclient.libs.agent.AgentHttpServer
import me.kafuuneko.rpclient.libs.agent.ToolFixtureServer
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.onlyTestTools
import me.kafuuneko.rpclient.libs.agent.runtime.AgentDataLifecycle
import me.kafuuneko.rpclient.libs.agent.runtime.AgentProgressStore
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRunManager
import me.kafuuneko.rpclient.libs.agent.toolModelReply
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.prompt.model.PromptSourceKind
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.preset.PromptType
import me.kafuuneko.rpclient.libs.regex.RegexDestination
import me.kafuuneko.rpclient.libs.regex.RegexOwnerType
import me.kafuuneko.rpclient.libs.regex.RegexPlacement
import me.kafuuneko.rpclient.libs.regex.RegexScript
import me.kafuuneko.rpclient.libs.regex.RegexScriptRepository
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.koin.core.context.GlobalContext

/** 真实 Intent、Room 和 HTTP 验证两个页面入口，覆盖离页重进及等待后的任务卡关联。 */
class AgentConversationFlowTest {
    private val mKoin = GlobalContext.get()
    private val mChats = mKoin.get<ChatRepository>()
    private val mGroups = mKoin.get<GroupChatRepository>()
    private val mRuns = mKoin.get<AgentRunRepository>()
    private val mPresets = mKoin.get<PromptPresetRepository>()
    private var mCharacter = 0L
    private var mOtherCharacter = 0L
    private var mGroup = 0L
    private var mProvider = 0L
    private var mOldProvider = 0L
    private var mPreset = 0L
    private var mOldPreset = PromptTemplateSnapshot.BUILTIN_ID
    private var mOldStreaming = false
    private var mOldHistory = 0
    private var mOldPolicy = 0L
    private var mPolicy = 0L
    private var mOldSummary = false
    private var mOldSummaryThreshold = 0
    private var mOldSummaryProvider = 0L
    private var mOldSummaryMode = 0
    private var mOldSummaryByContext = false
    private var mOldSummaryContextPercent = 0
    private var mOldSummaryResponseTokens = 0

    /** 仅创建本测试持有的角色，关闭自动摘要以便精确核对请求与用户消息次数。 */
    @Before
    fun setup(): Unit = runBlocking {
        // 隔离模型和提示词偏好，避免请求与同一进程内的其他测试相互影响。
        mOldProvider = AppModel.currentLLMProvider
        mOldPreset = mPresets.getActiveSnapshot().presetId
        mOldStreaming = AppModel.streamEnabled
        mOldHistory = AppModel.maxPromptHistoryMessages
        mOldPolicy = AppModel.activeAgentPolicyId
        mOldSummary = AppModel.autoSummaryEnabled
        mOldSummaryThreshold = AppModel.summaryTriggerMessageCount
        mOldSummaryProvider = AppModel.summaryLLMProvider
        mOldSummaryMode = AppModel.summaryMode
        mOldSummaryByContext = AppModel.summaryByContextEnabled
        mOldSummaryContextPercent = AppModel.summaryTriggerContextPercent
        mOldSummaryResponseTokens = AppModel.summaryResponseTokens
        // 摘要用例依赖早期发言可见，单条历史窗口只由验证该限制的用例显式开启。
        AppModel.maxPromptHistoryMessages = AppModel.DEFAULT_MAX_PROMPT_HISTORY_MESSAGES
        AppModel.summaryByContextEnabled = false
        AppModel.streamEnabled = false
        AppModel.autoSummaryEnabled = false
        mCharacter = mKoin.get<AppDatabase>().getCharacterDao().insertOrReplace(
            Character(
                name = "Agent fixture",
                avatar = "",
                characterTags = "[]",
                description = "",
                personality = "",
                scenario = "",
                firstMessages = "[]",
                examplesOfDialogue = "",
                postHistoryInstructions = ""
            )
        )
    }

    /** 删除测试创建的实体并恢复模型、提示词预设与生成偏好。 */
    @After
    fun close(): Unit = runBlocking {
        // 先移除测试会话，释放其关联的成员和摘要。
        if (mGroup > 0) mGroups.deleteSession(mGroup)
        if (mOtherCharacter > 0) mKoin.get<AgentDataLifecycle>()
            .deleteCharacters(listOf(mOtherCharacter), chatsConfirmed = true)
        mKoin.get<AgentDataLifecycle>().deleteCharacters(listOf(mCharacter), chatsConfirmed = true)
        AppModel.currentLLMProvider = mOldProvider
        AppModel.streamEnabled = mOldStreaming
        AppModel.maxPromptHistoryMessages = mOldHistory
        AppModel.activeAgentPolicyId = mOldPolicy
        if (mPolicy > 0) mRuns.deletePolicy(mPolicy)
        AppModel.autoSummaryEnabled = mOldSummary
        AppModel.summaryTriggerMessageCount = mOldSummaryThreshold
        AppModel.summaryLLMProvider = mOldSummaryProvider
        AppModel.summaryMode = mOldSummaryMode
        AppModel.summaryByContextEnabled = mOldSummaryByContext
        AppModel.summaryTriggerContextPercent = mOldSummaryContextPercent
        AppModel.summaryResponseTokens = mOldSummaryResponseTokens
        if (mProvider > 0) mKoin.get<LLMRepository>().deleteProvider(mProvider)
        if (mPreset > 0) {
            mPresets.activate(mOldPreset)
            mPresets.delete(mPreset)
        }
    }

    /** 测试弹窗打开后连接被其他页面修改，不得按旧的读操作确认执行新写入。 */
    @Test
    fun changedConnectionRequiresNewTestConfirmation(): Unit = runBlocking {
        val configs = mKoin.get<ToolConfigRepository>()
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        ToolFixtureServer {
            received.countDown()
            release.await(20, TimeUnit.SECONDS)
            ToolFixtureServer.Reply("{}")
        }.use { server ->
            val endpoint = HttpToolConnection(url = server.url.replace("tool.fixture", "127.0.0.1"))
            val connection = ToolConnection(
                id = UUID.randomUUID().toString(), name = "Reader",
                configJson = HttpToolConfigCodec.encode(endpoint),
            )
            val tool = configs.template(readUrl = false).copy(
                connectionId = connection.id, name = "read_fixture", mappingJson = "{}",
            )
            configs.save(connection)
            try {
                // 经过实际的页面意图加载并保留已展示的只读测试。
                configs.save(tool)
                withModel(::ToolSettingsViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ToolSettingsUiState.Normal>()
                    vm.emit(ToolSettingsUiIntent.Init())
                    withTimeout(15_000) { states.first { !it.busy && it.content.tools.any { item -> item.id == tool.id } } }
                    suspend fun openTest(): ToolSettingsDialogState.Test {
                        vm.emit(ToolSettingsUiIntent.OpenTestDialog(tool.id))
                        return withTimeout(15_000) {
                            states.first { !it.busy && it.dialog is ToolSettingsDialogState.Test }
                        }.dialog as ToolSettingsDialogState.Test
                    }

                    suspend fun runTest() {
                        vm.emit(ToolSettingsUiIntent.ChangeTestArguments("""{"query":"sample"}"""))
                        vm.emit(ToolSettingsUiIntent.RunTest)
                    }

                    suspend fun result() = withTimeout(15_000) {
                        states.first { (it.dialog as? ToolSettingsDialogState.Test)?.passed != null }
                    }.dialog as ToolSettingsDialogState.Test

                    // 更新连接后，旧确认必须失效，不能把新写入当成读取。
                    val displayed = openTest()
                    assertTrue(displayed.destination.startsWith("GET "))
                    assertFalse(displayed.isWrite)
                    val config = HttpToolConfigCodec.encode(endpoint.copy(method = "POST"))
                    configs.save(connection.copy(configJson = config))
                    runTest()
                    assertEquals(R.string.tool_settings_test_changed, result().statusRes)
                    assertTrue(server.requests.isEmpty())

                    // 重新确认后才允许发出 POST，服务端收到后取消仍需核对写入结果。
                    vm.emit(ToolSettingsUiIntent.DismissDialog)
                    withTimeout(15_000) { states.first { it.dialog == ToolSettingsDialogState.None } }
                    val refreshed = openTest()
                    assertTrue(refreshed.destination.startsWith("POST "))
                    assertTrue(refreshed.isWrite)
                    runTest()
                    assertTrue(withContext(Dispatchers.IO) { received.await(10, TimeUnit.SECONDS) })
                    vm.emit(ToolSettingsUiIntent.CancelTest)
                    assertEquals(R.string.tool_settings_test_write_unknown, result().statusRes)
                    assertEquals(listOf("POST / HTTP/1.1"), server.requests.map { it.target })
                }
            } finally {
                release.countDown()
                configs.deleteTool(tool.id)
                configs.deleteConnection(connection.id)
            }
        }
    }

    /** 同一单聊由另一个页面停止后，发起页面也应结束等待。 */
    @Test
    fun anotherPageStoppingAgentReleasesOriginalPage(): Unit = runBlocking {
        AgentHttpServer { _, _ -> AgentHttpServer.Reply("", hold = true) }.use { server ->
            configure(server)
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Two pages",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            try {
                // 等本地服务确实收到请求，再让另一个页面接管停止动作。
                mRuns.setEnabled(conversation, true)
                withModel(::ChatViewModel) { first ->
                    val states = first.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    first.emit(ChatUiIntent.Init(id.toString()))
                    withTimeout(15_000) { states.first { it.agentState.enabled } }
                    first.emit(ChatUiIntent.ChangeInputDraft("Hello"))
                    first.emit(ChatUiIntent.SendMessage)
                    withTimeout(20_000) {
                        server.requested.receive()
                        states.first { it.conversationState.generationState == ChatGenerationState.Requesting }
                    }
                    withModel(::ChatViewModel) { second ->
                        val other = second.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                        second.emit(ChatUiIntent.Init(id.toString()))
                        withTimeout(15_000) { other.first { it.agentState.running } }
                        second.emit(ChatUiIntent.StopGeneration)
                        withTimeout(15_000) {
                            server.disconnected.await()
                            other.first { !it.agentState.running }
                            states.first { !it.agentState.running }
                        }
                        // 不在发起端补发停止，让两个页面各自收尾。
                        assertEquals(null, mRuns.active(conversation))
                        withTimeout(10_000) {
                            states.first { it.conversationState.generationState == ChatGenerationState.Idle }
                            other.first { it.conversationState.generationState == ChatGenerationState.Idle }
                        }
                    }
                }
            } finally {
                mKoin.get<AgentRunManager>().stop(conversation)
                mChats.deleteSession(id)
            }
        }
    }

    /** 其他入口停止群聊批次后，页面退出生成状态，剩余角色不能继续请求。 */
    @Test
    fun externalStopReleasesGroupBatchWait(): Unit = runBlocking {
        AgentHttpServer { _, _ -> AgentHttpServer.Reply("", hold = true) }.use { server ->
            configure(server)
            createReplyGroup()
            val conversation = ConversationRef.Group(mGroup)
            withModel(::GroupChatViewModel) { vm ->
                // 首位角色的网络请求挂起，页面和应用作用域分别持有等待与批次。
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first { it.agentState.enabled } }
                vm.emit(GroupChatUiIntent.ChangeInputDraft("Hello"))
                vm.emit(GroupChatUiIntent.SendMessage)
                withTimeout(20_000) {
                    server.requested.receive()
                    states.first { it.conversationState.generationState is GroupChatGenerationState.Generating }
                }
                // 直接停止共享任务，不向发起页面发送停止意图。
                mKoin.get<AgentRunManager>().stop(conversation)
                withTimeout(15_000) {
                    server.disconnected.await()
                    states.first {
                        !it.agentState.running &&
                            it.conversationState.generationState == GroupChatGenerationState.Idle &&
                            it.dialogState == GroupChatDialogState.None
                    }
                }
                assertEquals(null, mRuns.active(conversation))
                assertEquals(1, server.requests.size)
            }
        }
    }

    /** 运行完成与整页重载顺序不固定，正式回复出现后不能再追加同一任务的预览。 */
    @Test
    fun agentReplyDoesNotKeepLiveBubbleAfterCommit(): Unit = runBlocking {
        val release = CountDownLatch(1)
        val reply = "Committed reply."
        AgentHttpServer { _, _ ->
            check(release.await(20, TimeUnit.SECONDS)) { "Reply was not released" }
            AgentHttpServer.Reply(groupReply(reply))
        }.use { server ->
            configure(server, systemPrompt = "We will say yes.")
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Live preview",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            try {
                mRuns.setEnabled(ConversationRef.Single(id), true)
                withModel(::ChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    withTimeout(15_000) { states.first { it.agentState.enabled } }

                    // 等任务进入预览后再放行响应，防止直接禁用预览也能通过测试。
                    vm.emit(ChatUiIntent.ChangeInputDraft("yes"))
                    vm.emit(ChatUiIntent.SendMessage)
                    val preview = withTimeout(30_000) {
                        states.first { it.agentState.liveTask != null }
                    }
                    val runId = requireNotNull(preview.agentState.liveTask).id
                    release.countDown()

                    // 检查整个交接过程，直到正文、任务绑定和发送按钮都已就绪。
                    withTimeout(20_000) {
                        states.first { state ->
                            val message = state.conversationState.messages.lastOrNull()
                            if (message?.content != reply) return@first false
                            assertEquals(null, state.agentState.liveTask?.id)
                            state.conversationState.generationState == ChatGenerationState.Idle &&
                                !state.agentState.running && state.agentState.tasks.any {
                                it.id == runId && it.messageId?.toString() == message.id &&
                                    it.runState == AgentRunState.Completed
                            }
                        }
                    }
                }
                val saved = mKoin.get<AppDatabase>().getChatMessageDao().getMessagesBySessionId(id)
                assertEquals(1, saved.count { it.source == ChatMessage.Source.Char })
                assertEquals(1, server.requests.size)
                // 用户短句同时出现在系统指令中，不能把该指令归为聊天历史。
                val inspection = requireNotNull(
                    mKoin.get<AgentRunManager>().inspection(ConversationRef.Single(id))
                )
                val header = inspection.items.first { it.content.startsWith("We will say yes.") }
                assertTrue(header.sources.any { it.kind == PromptSourceKind.ModelSystemPrompt })
                assertFalse(header.sources.any { it.kind == PromptSourceKind.ChatHistory })
            } finally {
                release.countDown()
                mChats.deleteSession(id)
            }
        }
    }

    /** 单聊使用活动预设，离页后从挂起的请求快照恢复。 */
    @Test
    fun singleChatReentryResumesQuestionWithoutResendingTheUserMessage() = checkReentry(false)

    /** 旧请求不可在新预设下继续生成，原用户消息不应重发。 */
    @Test
    fun singleChatReentryRejectsChangedPreset() = checkReentry(true)

    private fun checkReentry(changePreset: Boolean): Unit = runBlocking {
        server().use { server ->
            configure(server)
            enableAutoSummary()
            val instruction = "Single Agent instruction from the active preset."
            activatePreset(type = PromptType.AgentInstruction, instruction = instruction)
            val persona = mKoin.get<UserPersonaRepository>().active().id
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Agent flow",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = persona
            )
            val conversation = ConversationRef.Single(id)
            mRuns.setEnabled(conversation = conversation, enabled = true)
            withModel(::ChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                vm.emit(ChatUiIntent.Init(id.toString()))
                withTimeout(15_000) { states.first() }
                vm.emit(ChatUiIntent.ChangeInputDraft("Continue the story."))
                vm.emit(ChatUiIntent.SendMessage)
                withTimeout(15_000) { states.first { it.agentState.question != null && it.conversationState.generationState == ChatGenerationState.Idle } }
            }
            assertWaitingHistory(conversation)
            assertEquals(null, mChats.getLatestSummary(id))
            // 切换预设会改变检查点指纹，提交回答时必须重新核验。
            if (changePreset) mPresets.activate(PromptTemplateSnapshot.BUILTIN_ID)
            withModel(::ChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                vm.emit(ChatUiIntent.Init(id.toString()))
                withTimeout(15_000) { states.first { it.agentState.question != null && it.conversationState.generationState == ChatGenerationState.Idle } }
                val pending =
                    withTimeout(15_000) { states.first { it.agentState.question != null && !it.agentState.running } }.agentState.question!!
                vm.emit(ChatUiIntent.AgentAction(AgentUiAction.ToggleTask(pending.runId)))
                vm.emit(ChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("North")))
                vm.emit(
                    ChatUiIntent.AgentAction(
                        AgentUiAction.SubmitAnswer(
                            pending.invocationId,
                            confirmed = false
                        )
                    )
                )
                if (changePreset) {
                    withTimeout(15_000) {
                        mRuns.observe(conversation)
                            .first { rows -> rows.any { it.id == pending.runId && it.state == AgentRunState.Failed } }
                    }
                    return@withModel
                }
                // 任务完成的 Room 通知先于自动摘要，不要在摘要写入前销毁宿主。
                val completed = withTimeout(15_000) {
                    states.first { state ->
                        state.conversationState.generationState == ChatGenerationState.Idle &&
                            state.agentState.answerDraft.isBlank() &&
                            state.agentState.tasks.any { it.messageId != null && !it.active } &&
                            mChats.getLatestSummary(id)?.content == "Summary fixture 3."
                    }
                }
                assertTrue(pending.runId in completed.agentState.expandedRunIds)
            }
            val messages = mKoin.get<AppDatabase>().getChatMessageDao().getMessagesBySessionId(id)
            assertEquals(1, messages.count { it.source == ChatMessage.Source.User })
            if (changePreset) {
                assertEquals(1, server.requests.size)
                assertEquals(null, mRuns.active(conversation))
                return@runBlocking
            }
            assertEquals(
                "The party heads north.",
                messages.last { it.source == ChatMessage.Source.Char }.content
            )
            val summary = requireNotNull(mChats.getLatestSummary(id))
            assertEquals("Summary fixture 3.", summary.content)
            assertTrue(server.requests.take(2).all { request -> instruction in request.toString() })
            assertTrue(server.requests[1].toString().contains("North"))

            // 下一次正常回复必须读到已落库摘要，并在完成后推进覆盖边界。
            withModel(::ChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                vm.emit(ChatUiIntent.Init(id.toString()))
                withTimeout(15_000) { states.first() }
                vm.emit(ChatUiIntent.ChangeInputDraft("Beyond the gate."))
                vm.emit(ChatUiIntent.SendMessage)
                withTimeout(20_000) {
                    states.first {
                        server.requests.size >= 5 && it.conversationState.generationState == ChatGenerationState.Idle && mChats.getLatestSummary(
                            id
                        )?.content == "Summary fixture 5."
                    }
                }
            }
            assertTrue(server.requests[3].toString().contains(summary.content))
        }
    }

    /** 退出首个宿主时首位仍在生成，重开后可看到两位依次完成并进入消息历史。 */
    @Test
    fun groupBatchContinuesAcrossPageExitAndNewPageObservesBothReplies(): Unit = runBlocking {
        val release = CountDownLatch(1)
        AgentHttpServer { index, _ ->
            if (index == 1) check(
                release.await(
                    20,
                    TimeUnit.SECONDS
                )
            ) { "Fixture was not released" }
            AgentHttpServer.Reply(groupReply("Background member $index."))
        }.use { server ->
            configure(server)
            val characters = mKoin.get<AppDatabase>().getCharacterDao()
            val first = requireNotNull(characters.getCharacterById(mCharacter))
            mOtherCharacter =
                characters.insertOrReplace(first.copy(id = 0, name = "Other background member"))
            mGroup = mGroups.createSession(
                title = "Background group",
                characterIds = listOf(mCharacter, mOtherCharacter),
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Group(mGroup)
            mRuns.setEnabled(conversation, true)
            try {
                // 使用真实返回 Intent 销毁页面，应用任务继续拥有该会话。
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(15_000) { states.first() }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Keep going."))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    withTimeout(15_000) { states.first { it.conversationState.generationState is GroupChatGenerationState.Generating } }
                    vm.emit(GroupChatUiIntent.Back)
                    withTimeout(15_000) { vm.uiStateFlow.first { it is GroupChatUiState.Finished } }
                }
                withTimeout(15_000) { server.requested.receive() }
                assertEquals(AgentRunState.RequestingModel, mRuns.active(conversation)?.state)
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(15_000) { states.first { it.agentState.running } }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Next question"))
                    withTimeout(10_000) { states.first { it.conversationState.inputDraft == "Next question" } }
                    release.countDown()
                    val completed = withTimeout(15_000) {
                        states.first { state ->
                            !state.agentState.running &&
                                state.agentState.tasks.count { it.messageId != null } == 2 &&
                                state.conversationState.messages.any { it.content == "Background member 2." }
                        }
                    }
                    assertEquals("Next question", completed.conversationState.inputDraft)
                }
                assertEquals(2, server.requests.size)
                assertTrue(server.requests[1].toString().contains("Background member 1."))
            } finally {
                release.countDown()
                mKoin.get<AgentRunManager>().stop(conversation)
            }
        }
    }

    /** 新消息在能力校验被拒绝后，原问题、恢复凭据和输入草稿必须全部保留。 */
    @Test
    fun unsupportedSendKeepsWaitingAgentAndDraft(): Unit = runBlocking {
        server().use { server ->
            configure(server)
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Pending question",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            val models = mKoin.get<LLMRepository>()
            val original = requireNotNull(models.getProviderById(mProvider))
            try {
                // 先产生一个可恢复的提问，再模拟用户关闭当前模型的工具能力。
                mRuns.setEnabled(conversation, true)
                withModel(::ChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    withTimeout(15_000) { states.first() }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Ask a question."))
                    vm.emit(ChatUiIntent.SendMessage)
                    val waiting = withTimeout(15_000) {
                        states.first {
                            it.agentState.question != null && !it.agentState.running &&
                                it.conversationState.generationState == ChatGenerationState.Idle
                        }
                    }
                    models.saveProvider(original.copy(toolCallingSetting = ToolCallingSetting.Disabled))
                    vm.emit(ChatUiIntent.ChangeInputDraft("New message"))
                    // 发送与接话必须先完成预检，失败时原等待卡和草稿都保留。
                    for (action in listOf(ChatUiIntent.SendMessage, ChatUiIntent.ContinueLast)) {
                        withTimeout(15_000) {
                            val failure = async(start = CoroutineStart.UNDISPATCHED) {
                                vm.viewEventFlow.first { wrapper ->
                                    var rejected = false
                                    wrapper.consumeIfNotHandled {
                                        rejected =
                                            it is AppViewEvent.PopupToastMessage || it is AppViewEvent.PopupToastMessageByResId
                                    }
                                    rejected
                                }
                            }
                            vm.emit(action)
                            failure.await()
                        }
                        assertEquals(
                            waiting.agentState.question?.runId,
                            mRuns.active(conversation)?.id
                        )
                    }
                    assertEquals("New message", states.first().conversationState.inputDraft)
                    assertEquals(waiting.agentState.question?.runId, mRuns.active(conversation)?.id)
                    models.saveProvider(original)
                    assertWaitingHistory(conversation)
                    assertEquals(1, server.requests.size)
                }
            } finally {
                mKoin.get<AgentRunManager>().stop(conversation)
                mChats.deleteSession(id)
            }
        }
    }

    /** 单聊发图后改用纯文本模型，接话预检失败不得撤销原问题或另发请求。 */
    @Test
    fun singleContinuationKeepsWaitingImageQuestion(): Unit = runBlocking {
        server().use { server ->
            configure(server)
            val id = mChats.createSession(
                characterId = mCharacter, title = "Pending image", userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            val previousCaption = AppModel.imageCaptionEnabled
            try {
                // 让真实的原图触发待答任务，避免历史窗口或图片描述掩盖预检失败。
                AppModel.imageCaptionEnabled = false
                mRuns.setEnabled(conversation, true)
                withModel(::ChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    withTimeout(15_000) { states.first { it.agentState.enabled } }
                    withPickedImage { picked ->
                        vm.emit(ChatUiIntent.ImageAction(MessageImageAction.Choose()))
                        vm.emit(ChatUiIntent.ImageAction(picked))
                        withTimeout(15_000) {
                            states.first { it.imageState.draft.size == 1 && !it.imageState.loadState.isBusy }
                        }
                    }
                    vm.emit(ChatUiIntent.SendMessage)
                    val waiting = withTimeout(15_000) {
                        states.first {
                            it.agentState.question != null && !it.agentState.running &&
                                it.conversationState.generationState == ChatGenerationState.Idle
                        }
                    }
                    assertTrue(server.requests.single().toString().contains("data:image/"))

                    // 仅撤销原图能力，工具能力仍可用。
                    val models = mKoin.get<LLMRepository>()
                    val provider = requireNotNull(models.getProviderById(mProvider))
                    models.saveProvider(provider.copy(imageInputSetting = ImageInputSetting.Unsupported))
                    vm.emit(ChatUiIntent.ContinueLast)
                    val failed = withTimeout(15_000) {
                        states.first { it.conversationState.generationState is ChatGenerationState.Failed }
                    }
                    val failure =
                        failed.conversationState.generationState as ChatGenerationState.Failed
                    val context = InstrumentationRegistry.getInstrumentation().targetContext
                    assertEquals(
                        context.getString(R.string.image_error_unsupported),
                        failure.message
                    )
                    assertEquals(
                        requireNotNull(waiting.agentState.question).runId,
                        mRuns.active(conversation)?.id
                    )
                    assertEquals(1, server.requests.size)
                }
            } finally {
                AppModel.imageCaptionEnabled = previousCaption
                mKoin.get<AgentRunManager>().stop(conversation)
                mChats.deleteSession(id)
            }
        }
    }

    /** 空发送和显式续写都保留续写指令，关闭 Agent 后仍能继续追加角色正文。 */
    @Test
    fun singleContinuationUsesToolsOnlyWhenEnabled(): Unit = runBlocking {
        val instruction = "Resume the unfinished sentence."
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(groupReply("Fragment $index"))
        }.use { fixture ->
            configure(fixture)
            activatePreset(PromptType.ContinueNudge, instruction)
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Continuation",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            mChats.createMessage(id, ChatMessage.Source.Char, "Opening")
            mRuns.setEnabled(conversation, true)
            withModel(::ChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                vm.emit(ChatUiIntent.Init(id.toString()))
                withTimeout(15_000) { states.first() }
                // 连续使用两种入口，同时核对每轮的续写起点。
                for (index in 1..3) {
                    if (index == 3) mRuns.setEnabled(conversation, false)
                    vm.emit(if (index == 1) ChatUiIntent.SendMessage else ChatUiIntent.ContinueLast)
                    withTimeout(15_000) {
                        states.first {
                            it.conversationState.generationState == ChatGenerationState.Idle &&
                                it.conversationState.messages.any { msg -> msg.content == "Fragment $index" }
                        }
                    }
                    val request = fixture.requests[index - 1]
                    val previous = if (index == 1) "Opening" else "Fragment ${index - 1}"
                    assertEquals(index != 3, request.has("tools"))
                    assertTrue(previous in request["messages"].toString())
                    assertTrue(instruction in request["messages"].toString())
                }
            }
            // 不插入虚构用户输入，也不覆盖上一条正文。
            val history = mChats.getMessagesBySessionId(id)
            assertTrue(history.all { it.source == ChatMessage.Source.Char })
            assertEquals(
                listOf("Opening", "Fragment 1", "Fragment 2", "Fragment 3"),
                history.map { it.content })
            assertEquals(3, fixture.requests.size)
        }
    }

    /** 群聊续写跨过工具提问和断流重试后，仍只追加原作者的正文，不触发自动接话或消息数摘要。 */
    @Test
    fun groupContinuationKeepsSpeakerAndBoundariesAcrossRetry(): Unit = runBlocking {
        val instruction = "Finish the interrupted speech."
        AppModel.streamEnabled = true
        mPolicy = mRuns.savePolicy(AgentPolicy(name = "Continuation", maxModelRequests = 2))
        mRuns.activatePolicy(mPolicy)
        interruptedReplyServer(ReplyInterruption.Partial).use { fixture ->
            configure(fixture)
            activatePreset(PromptType.ContinueNudge, instruction)
            enableAutoSummary()
            createReplyGroup()
            // 自动模式和消息数摘要都已满足触发条件，续写仍应在原发言者完成时停止。
            val session = requireNotNull(mGroups.getSessionById(mGroup))
            mGroups.updateSession(session.copy(autoModeEnabled = true))
            val original = mGroups.createMessage(
                sessionId = mGroup,
                source = GroupChatMessage.Source.Character,
                content = "Our route",
                speakerCharacterId = mOtherCharacter,
                speakerNameSnapshot = "Second guide",
            )
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first() }
                vm.emit(GroupChatUiIntent.ContinueLast)
                val waiting = withTimeout(15_000) {
                    states.first {
                        it.agentState.question != null && !it.agentState.running &&
                            it.conversationState.generationState == GroupChatGenerationState.Idle
                    }
                }
                val question = requireNotNull(waiting.agentState.question)
                vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("North")))
                vm.emit(
                    GroupChatUiIntent.AgentAction(
                        AgentUiAction.SubmitAnswer(question.invocationId, confirmed = false)
                    )
                )
                // 最终正文断流后只补全同一气泡，不重新提问或重新选择发言人。
                withTimeout(15_000) {
                    states.first { it.conversationState.generationState is GroupChatGenerationState.Failed }
                }
                val partial = requireNotNull(mGroups.getLatestMessage(mGroup))
                assertEquals("Partial path", partial.content)
                vm.emit(GroupChatUiIntent.RetryGeneration)
                withTimeout(15_000) {
                    states.first {
                        it.conversationState.generationState == GroupChatGenerationState.Idle &&
                            it.conversationState.messages.any { msg -> msg.content == "Finished 3" }
                    }
                }
                val result = requireNotNull(mGroups.getMessageById(partial.id))
                assertEquals(mOtherCharacter, result.speakerCharacterId)
                assertEquals("Finished 3", result.content)
            }
            assertEquals("Our route", mGroups.getMessageById(original)?.content)
            assertEquals(2, mGroups.getMessageCount(mGroup))
            assertEquals(3, fixture.requests.size)
            assertTrue(fixture.requests.first().has("tools"))
            assertTrue(fixture.requests.all { instruction in it["messages"].toString() })
            assertTrue("North" in fixture.requests.last()["messages"].toString())
            assertEquals(null, mKoin.get<AppDatabase>().getGroupChatSummaryDao().getLatest(mGroup))
        }
    }

    /** 设置页续写在返回正文前就应退出设置，不能继续改动已使用的正则授权。 */
    @Test
    fun continuingFromSettingsLeavesSettingsBeforeTheReplyArrives(): Unit = runBlocking {
        val release = CountDownLatch(1)
        AgentHttpServer { _, _ ->
            check(release.await(20, TimeUnit.SECONDS))
            AgentHttpServer.Reply(groupReply("continued"))
        }.use { fixture ->
            configure(fixture)
            val session = mChats.createSession(
                characterId = mCharacter,
                title = "Settings",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            try {
                mChats.createMessage(session, ChatMessage.Source.Char, "Previous")
                withModel(::ChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    vm.emit(ChatUiIntent.Init(session.toString()))
                    withTimeout(15_000) { states.first() }
                    vm.emit(ChatUiIntent.OpenChatSettings)
                    withTimeout(15_000) { states.first { it.page == ChatPage.Settings } }
                    // 阻塞服务端响应，避免请求已结束后才观察到会话页。
                    vm.emit(ChatUiIntent.ContinueLast)
                    val active = withTimeout(15_000) {
                        states.first { it.conversationState.generationState == ChatGenerationState.Requesting }
                    }
                    assertEquals(ChatPage.Conversation, active.page)
                    release.countDown()
                    withTimeout(15_000) { states.first { it.conversationState.generationState == ChatGenerationState.Idle } }
                    assertEquals(1, fixture.requests.size)
                }
            } finally {
                release.countDown()
                mChats.deleteSession(session)
            }
        }
    }

    /** 指定成员发言被拒绝时，保留原提问，不能先撤销任务再检查工具能力。 */
    @Test
    fun rejectedGroupSpeakerLeavesOriginalQuestionActive(): Unit = runBlocking {
        server().use { fixture ->
            configure(fixture)
            createReplyGroup()
            val conversation = ConversationRef.Group(mGroup)
            val models = mKoin.get<LLMRepository>()
            val original = requireNotNull(models.getProviderById(mProvider))
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first() }
                vm.emit(GroupChatUiIntent.ChangeInputDraft("Ask me."))
                vm.emit(GroupChatUiIntent.SendMessage)
                val waiting = withTimeout(15_000) {
                    states.first {
                        it.agentState.question != null && !it.agentState.running &&
                            it.conversationState.generationState == GroupChatGenerationState.Idle
                    }
                }
                // 等待实际的准入失败事件，防止误读意图尚未执行时的旧任务。
                models.saveProvider(original.copy(toolCallingSetting = ToolCallingSetting.Disabled))
                withTimeout(15_000) {
                    val failure = async(start = CoroutineStart.UNDISPATCHED) {
                        vm.viewEventFlow.first { wrapper ->
                            var rejected = false
                            wrapper.consumeIfNotHandled {
                                rejected = it is AppViewEvent.PopupToastMessage ||
                                    it is AppViewEvent.PopupToastMessageByResId
                            }
                            rejected
                        }
                    }
                    vm.emit(GroupChatUiIntent.SelectSpeaker(mOtherCharacter))
                    failure.await()
                }
                assertEquals(
                    requireNotNull(waiting.agentState.question).runId,
                    mRuns.active(conversation)?.id
                )
                assertEquals(1, fixture.requests.size)
                models.saveProvider(original)
                mKoin.get<AgentRunManager>().stop(conversation)
            }
        }
    }

    /** 续写由上次发言的纯文本成员接手，图片能力不足时不得撤销其他成员的提问。 */
    @Test
    fun rejectedContinuationKeepsWaitingImageQuestion() = withWaitingImageQuestion { vm, fixture ->
        val conversation = ConversationRef.Group(mGroup)
        val runId = requireNotNull(mRuns.active(conversation)).id
        vm.emit(GroupChatUiIntent.ContinueLast)
        val failed = withTimeout(15_000) {
            vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>().first {
                it.conversationState.generationState is GroupChatGenerationState.Failed
            }
        }
        val failure = failed.conversationState.generationState as GroupChatGenerationState.Failed
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals(context.getString(R.string.image_error_unsupported), failure.message)
        assertEquals(runId, mRuns.active(conversation)?.id)
        assertEquals(1, fixture.requests.size)
    }

    /** 空框接话没有整批受保护的触发图片，历史窗口只保留上一位成员的文字时允许纯文本成员接话。 */
    @Test
    fun emptySendChecksImageOnlyForFirstSpeaker() = withWaitingImageQuestion { vm, fixture ->
        vm.emit(GroupChatUiIntent.SendMessage)
        withTimeout(15_000) {
            vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>().first {
                it.conversationState.generationState == GroupChatGenerationState.Idle &&
                    it.agentState.tasks.count { task -> task.messageId != null && !task.active } == 2
            }
        }
        assertEquals(3, fixture.requests.size)
        assertTrue(fixture.requests[1].toString().contains("data:image/"))
        assertFalse(fixture.requests[2].toString().contains("data:image/"))
        assertEquals(mOtherCharacter, mGroups.getLatestCharacterMessage(mGroup)?.speakerCharacterId)
    }

    /**
     * 让首位成员就图片提问，再恢复上一位纯文本发言者，供续写和空框接话共用相同历史。
     *
     * @param verify 在提问仍有效且两名成员均可发言时校验页面操作与实际请求。
     */
    private fun withWaitingImageQuestion(
        verify: suspend (GroupChatViewModel, AgentHttpServer) -> Unit,
    ): Unit = runBlocking {
        server().use { fixture ->
            configure(fixture)
            createReplyGroup()
            val models = mKoin.get<LLMRepository>()
            val original = requireNotNull(models.getProviderById(mProvider))
            val textProvider = models.saveProvider(
                original.copy(
                    id = 0,
                    name = "Text only",
                    model = "fixture-text",
                    imageInputSetting = ImageInputSetting.Unsupported,
                )
            )
            val previousCaption = AppModel.imageCaptionEnabled
            try {
                // 新图发送时只选中首位成员，避免纯文本成员在初次发送时就拦截整批。
                AppModel.imageCaptionEnabled = false
                AppModel.maxPromptHistoryMessages = 1
                val characters = mKoin.get<CharacterRepository>()
                val other = requireNotNull(characters.getCharacterById(mOtherCharacter))
                characters.saveCharacterWithLLMProvider(other, textProvider)
                mGroups.createMessage(
                    sessionId = mGroup,
                    source = GroupChatMessage.Source.Character,
                    content = "Show me the lantern.",
                    speakerCharacterId = other.id,
                    speakerNameSnapshot = other.name,
                )
                mGroups.updateMemberMuted(mGroup, other.id, muted = true)
                withModel(::GroupChatViewModel) { vm ->
                    prepareWaitingImageQuestion(vm)
                    assertTrue(fixture.requests.single().toString().contains("data:image/"))
                    verify(vm, fixture)
                }
            } finally {
                AppModel.imageCaptionEnabled = previousCaption
                mKoin.get<AgentRunManager>().stop(ConversationRef.Group(mGroup))
                models.deleteProvider(textProvider)
            }
        }
    }

    /**
     * 从群聊页面发图，等提问挂起后解除纯文本成员的禁言。
     *
     * @param vm 尚未初始化的群聊页面。
     */
    private suspend fun prepareWaitingImageQuestion(vm: GroupChatViewModel) {
        val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
        vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
        withTimeout(15_000) { states.first() }
        attachGroupImage(vm)
        vm.emit(GroupChatUiIntent.SendMessage)
        val waiting = withTimeout(15_000) {
            states.first {
                it.agentState.question != null && !it.agentState.running &&
                    it.conversationState.generationState == GroupChatGenerationState.Idle
            }
        }
        // 确认解除禁言后原提问仍有效，后续操作才能验证同一条等待记录。
        vm.emit(GroupChatUiIntent.ToggleMemberMuted(mOtherCharacter))
        withTimeout(15_000) { states.first { state -> state.members.none { it.muted } } }
        assertEquals(
            requireNotNull(waiting.agentState.question).runId,
            mRuns.active(ConversationRef.Group(mGroup))?.id,
        )
    }

    /** 关闭 Agent 的预算提示后，同类后台失败保持静默，切回普通聊天仍可再次提示。 */
    @Test
    fun agentReplyPreservesSummaryBudgetNoticeUntilDismissed(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(groupReply("Budget reply $index."))
        }.use { server ->
            configure(server)
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Summary warning",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            try {
                // 只让摘要输出额度占满上下文，原始回复仍有足够预算。
                enableContextSummary()
                AppModel.summaryResponseTokens = 16_000
                mRuns.setEnabled(conversation, true)
                mChats.createMessage(id, ChatMessage.Source.User, "Earlier context. ".repeat(100))
                withModel(::ChatViewModel) { vm ->
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    awaitSingleBudgetState(vm) { true }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Keep latest."))
                    vm.emit(ChatUiIntent.SendMessage)
                    awaitSingleBudgetState(vm) {
                        it.conversationState.summaryBudgetNoticeResId == R.string.summary_output_budget_too_high_title &&
                            mChats.getLatestMessageBySessionId(id)?.content == "Budget reply 1."
                    }
                    vm.emit(ChatUiIntent.DismissSummaryBudgetNotice)
                    awaitSingleBudgetState(vm) { it.conversationState.summaryBudgetNoticeResId == null }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Continue the scene."))
                    vm.emit(ChatUiIntent.SendMessage)
                    val repeated = awaitSingleBudgetState(vm) {
                        mChats.getLatestMessageBySessionId(id)?.content == "Budget reply 2."
                    }
                    assertEquals(null, repeated.conversationState.summaryBudgetNoticeResId)
                }
                assertEquals(listOf(true, true), server.requests.map { it.has("tools") })
                // 同一会话切回普通回复时，先确认旧横幅没有恢复，再触发下一次失败。
                mRuns.setEnabled(conversation, false)
                withModel(::ChatViewModel) { vm ->
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    awaitSingleBudgetState(vm) { it.conversationState.summaryBudgetNoticeResId == null }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Continue without tools."))
                    vm.emit(ChatUiIntent.SendMessage)
                    awaitSingleBudgetState(vm) {
                        it.conversationState.summaryBudgetNoticeResId == R.string.summary_output_budget_too_high_title &&
                            mChats.getLatestMessageBySessionId(id)?.content == "Budget reply 3."
                    }
                }
                assertEquals(3, server.requests.size)
                assertFalse(server.requests.last().has("tools"))
                assertEquals(null, mChats.getLatestSummary(id))
            } finally {
                mKoin.get<AgentRunManager>().stop(conversation)
                mChats.deleteSession(id)
            }
        }
    }

    /** 单聊在两种生成模式下都先摘要旧历史，并使用同一个覆盖边界保留最新消息。 */
    @Test
    fun contextSummaryPrecedesBothOrdinaryAndAgentSingleReplies(): Unit = runBlocking {
        for (agentEnabled in listOf(false, true)) {
            AgentHttpServer { index, _ ->
                val content = if (index == 1) "Compressed single history." else "Single reply."
                AgentHttpServer.Reply(groupReply(content))
            }.use { server ->
                configure(server)
                enableContextSummary()
                // 只允许摘要既有原文，随后从真实发送入口添加需要保留的新消息。
                val id = mChats.createSession(
                    characterId = mCharacter,
                    title = "Single context summary",
                    userNote = "",
                    lorebookEntryIds = emptyList(),
                    userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
                )
                val olderId = mChats.createMessage(
                    sessionId = id,
                    source = ChatMessage.Source.User,
                    content = "Earlier context for the single story. ".repeat(60),
                )
                try {
                    mRuns.setEnabled(ConversationRef.Single(id), agentEnabled)
                    withModel(::ChatViewModel) { vm ->
                        val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                        vm.emit(ChatUiIntent.Init(id.toString()))
                        withTimeout(15_000) { states.first() }
                        vm.emit(ChatUiIntent.ChangeInputDraft("Keep the latest single input."))
                        vm.emit(ChatUiIntent.SendMessage)
                        withTimeout(20_000) {
                            states.first { state ->
                                state.conversationState.generationState == ChatGenerationState.Idle &&
                                    mChats.getLatestMessageBySessionId(id)?.content == "Single reply."
                            }
                        }
                    }
                    val summary = requireNotNull(mChats.getLatestSummary(id))
                    assertEquals(olderId, summary.coveredMessageId)
                    assertEquals("Compressed single history.", summary.content)
                    assertEquals(2, server.requests.size)
                    assertFalse(
                        server.requests[0].toString().contains("Keep the latest single input.")
                    )
                    assertTrue(server.requests[1].toString().contains(summary.content))
                    assertTrue(
                        server.requests[1].toString().contains("Keep the latest single input.")
                    )
                    assertEquals(agentEnabled, server.requests[1].has("tools"))
                } finally {
                    mKoin.get<AgentRunManager>().stop(ConversationRef.Single(id))
                    mChats.deleteSession(id)
                    mKoin.get<LLMRepository>().deleteProvider(mProvider)
                    mProvider = 0
                }
            }
        }
    }

    /** 群聊 Agent 首位发言可试用候选摘要，最后一位验证输入后才提交。 */
    @Test
    fun agentGroupCommitsContextSummaryAfterCheckingTheLastSpeaker(): Unit = runBlocking {
        val release = CountDownLatch(1)
        AgentHttpServer { index, _ ->
            if (index == 2) check(
                release.await(
                    15,
                    TimeUnit.SECONDS
                )
            ) { "First reply was not released" }
            AgentHttpServer.Reply(
                groupReply(if (index == 1) "Compressed group history." else "Group reply $index.")
            )
        }.use { server ->
            configure(server)
            enableContextSummary()
            val db = mKoin.get<AppDatabase>()
            val dao = db.getCharacterDao()
            mOtherCharacter = dao.insertOrReplace(
                requireNotNull(dao.getCharacterById(mCharacter)).copy(id = 0, name = "Second guide")
            )
            mGroup = mGroups.createSession(
                title = "Group context summary",
                characterIds = listOf(mCharacter, mOtherCharacter),
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Group(mGroup)
            val olderId = mGroups.createMessage(
                sessionId = mGroup,
                source = GroupChatMessage.Source.User,
                content = "Earlier context for the group story. ".repeat(60),
                speakerCharacterId = null,
                speakerNameSnapshot = "Player",
            )
            val summaries = db.getGroupChatSummaryDao()
            try {
                mRuns.setEnabled(conversation, true)
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(15_000) { states.first() }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Keep the latest group input."))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    // 首位发言仍在网络请求中，不能提前改变持久化历史。
                    withTimeout(15_000) { repeat(2) { server.requested.receive() } }
                    assertEquals(null, summaries.getLatest(mGroup))
                    release.countDown()
                    withTimeout(20_000) {
                        states.first { state ->
                            state.conversationState.generationState == GroupChatGenerationState.Idle &&
                                state.conversationState.messages.any { it.content == "Group reply 3." }
                        }
                    }
                }
                val summary = requireNotNull(summaries.getLatest(mGroup))
                assertEquals(olderId, summary.coveredMessageId)
                assertEquals("Compressed group history.", summary.content)
                assertEquals(3, server.requests.size)
                assertTrue(server.requests.drop(1).all { request ->
                    request.toString().contains(summary.content) &&
                        request.toString().contains("Keep the latest group input.")
                })
                assertTrue(server.requests.last().toString().contains("Group reply 2."))
            } finally {
                release.countDown()
                mKoin.get<AgentRunManager>().stop(conversation)
            }
        }
    }

    /** 单聊 Agent 在预算过高时继续回复，重进页面可从横幅打开摘要设置。 */
    @Test
    fun singleAgentBudgetNoticeReopensSettingsAndMergesRepeatedFailures(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            AgentHttpServer.Reply(groupReply("Single budget reply $index."))
        }.use { server ->
            configure(server)
            enableContextSummary()
            AppModel.summaryResponseTokens = 16_000
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Single summary budget",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            try {
                // 摘要输出预算耗尽上下文，原会话模型仍有足够的回复额度。
                mChats.createMessage(
                    id,
                    ChatMessage.Source.User,
                    "Earlier story context. ".repeat(60)
                )
                mRuns.setEnabled(conversation, true)
                withModel(::ChatViewModel) { vm ->
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    awaitSingleBudgetState(vm) { true }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Continue the scene."))
                    vm.emit(ChatUiIntent.SendMessage)
                    awaitSingleBudgetState(vm) { state ->
                        state.conversationState.summaryBudgetNoticeResId == R.string.summary_output_budget_too_high_title &&
                            mChats.getLatestMessageBySessionId(id)?.content == "Single budget reply 1."
                    }
                }
                // 横幅随会话保留，点击沿用摘要设置路由并隐藏同类后续提示。
                withModel(::ChatViewModel) { vm ->
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    awaitSingleBudgetState(vm) {
                        it.conversationState.summaryBudgetNoticeResId == R.string.summary_output_budget_too_high_title
                    }
                    val settings = async(start = CoroutineStart.UNDISPATCHED) {
                        val event = withTimeout(15_000) { vm.viewEventFlow.first() }
                        event.consumeIfNotHandled {
                            val activity = it as AppViewEvent.StartActivity
                            assertEquals(SummarySettingsActivity::class.java, activity.activity)
                            assertEquals(null, activity.extras)
                        }
                    }
                    vm.emit(ChatUiIntent.OpenSummarySettings)
                    assertTrue(settings.await())
                    awaitSingleBudgetState(vm) { it.conversationState.summaryBudgetNoticeResId == null }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Continue from this point. ".repeat(60)))
                    vm.emit(ChatUiIntent.SendMessage)
                    val replied = awaitSingleBudgetState(vm) {
                        mChats.getLatestMessageBySessionId(id)?.content == "Single budget reply 2."
                    }
                    assertEquals(null, replied.conversationState.summaryBudgetNoticeResId)
                }
                assertEquals(null, mChats.getLatestSummary(id))
                assertEquals(2, server.requests.size)
                assertTrue(server.requests.all { request -> request.has("tools") })
            } finally {
                mKoin.get<AgentRunManager>().stop(conversation)
                mChats.deleteSession(id)
            }
        }
    }

    /** 群聊 Agent 摘要截断时仍完成批次，下一次成功落库清除原提示。 */
    @Test
    fun groupAgentShowsTruncatedSummaryNoticeUntilSummaryCommits(): Unit = runBlocking {
        AgentHttpServer { index, request ->
            val response = when {
                index == 1 -> groupReply("Incomplete history.", finishReason = "length")
                request.has("tools") -> groupReply("Group budget reply $index.")
                else -> groupReply("Complete group history.")
            }
            AgentHttpServer.Reply(response)
        }.use { server ->
            configure(server)
            enableContextSummary()
            AppModel.summaryResponseTokens = 256
            val db = mKoin.get<AppDatabase>()
            val characters = db.getCharacterDao()
            mOtherCharacter = characters.insertOrReplace(
                requireNotNull(characters.getCharacterById(mCharacter)).copy(
                    id = 0,
                    name = "Second guide"
                )
            )
            mGroup = mGroups.createSession(
                title = "Group summary budget",
                characterIds = listOf(mCharacter, mOtherCharacter),
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Group(mGroup)
            val summaries = db.getGroupChatSummaryDao()
            mGroups.createMessage(
                sessionId = mGroup,
                source = GroupChatMessage.Source.User,
                content = "Earlier group story context. ".repeat(60),
                speakerCharacterId = null,
                speakerNameSnapshot = "Player",
            )
            try {
                mRuns.setEnabled(conversation, true)
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(15_000) { states.first() }
                    // 截断的候选不能写库，两个成员继续使用原历史。
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Continue the group scene."))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    withTimeout(20_000) {
                        states.first { state ->
                            state.conversationState.generationState == GroupChatGenerationState.Idle &&
                                state.conversationState.summaryBudgetNoticeResId == R.string.summary_token_limit_title &&
                                state.conversationState.messages.any { it.content == "Group budget reply 3." }
                        }
                    }
                    assertEquals(null, summaries.getLatest(mGroup))

                    // 下一批次完成摘要后，即使用户没有关闭横幅，提示也应消失。
                    vm.emit(
                        GroupChatUiIntent.ChangeInputDraft(
                            "Continue the group story. ".repeat(
                                60
                            )
                        )
                    )
                    vm.emit(GroupChatUiIntent.SendMessage)
                    withTimeout(20_000) {
                        states.first { state ->
                            state.conversationState.generationState == GroupChatGenerationState.Idle &&
                                state.conversationState.summaryBudgetNoticeResId == null &&
                                state.conversationState.messages.any { it.content == "Group budget reply 6." }
                        }
                    }
                }
                assertEquals("Complete group history.", summaries.getLatest(mGroup)?.content)
                assertEquals(6, server.requests.size)
                assertEquals(
                    listOf(false, true, true, false, true, true),
                    server.requests.map { it.has("tools") })
            } finally {
                mKoin.get<AgentRunManager>().stop(conversation)
            }
        }
    }

    /** 等到单聊回复与所需提示状态均可检查。 */
    private suspend fun awaitSingleBudgetState(
        vm: ChatViewModel,
        predicate: suspend (ChatUiState.Normal) -> Boolean,
    ): ChatUiState.Normal = withTimeout(20_000) {
        vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>().first { state ->
            state.conversationState.generationState == ChatGenerationState.Idle && predicate(state)
        }
    }

    /** 使用普通 Raw 摘要触发已选输入预算阈值，保留发送本轮的新消息。 */
    private fun enableContextSummary() {
        enableAutoSummary()
        AppModel.summaryMode = SummaryMode.Raw.persistedValue
        AppModel.summaryByContextEnabled = true
        AppModel.summaryTriggerContextPercent = 1
    }

    /** 请求态刚出现时退出，已写入的玩家消息仍由应用任务接续。 */
    @Test
    fun singleAgentReplySurvivesBackDuringPromptPreparation(): Unit = runBlocking {
        val release = CountDownLatch(1)
        AgentHttpServer { _, _ ->
            check(release.await(15, TimeUnit.SECONDS)) { "Fixture was not released" }
            AgentHttpServer.Reply(groupReply("Background answer."))
        }.use { server ->
            configure(server)
            val id = mChats.createSession(
                characterId = mCharacter,
                title = "Early exit",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            val conversation = ConversationRef.Single(id)
            mRuns.setEnabled(conversation, true)
            try {
                // 只等页面确认发送即可返回，此时模型连接可能尚未建立。
                withModel(::ChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    vm.emit(ChatUiIntent.Init(id.toString()))
                    withTimeout(15_000) { states.first() }
                    vm.emit(ChatUiIntent.ChangeInputDraft("Keep going."))
                    vm.emit(ChatUiIntent.SendMessage)
                    withTimeout(15_000) {
                        states.first { it.conversationState.generationState == ChatGenerationState.Requesting }
                    }
                    vm.emit(ChatUiIntent.Back)
                    withTimeout(15_000) { vm.uiStateFlow.first { it is ChatUiState.Finished } }
                }
                withTimeout(5_000) { server.requested.receive() }
                release.countDown()
                withTimeout(10_000) {
                    mRuns.observe(conversation)
                        .first { runs -> runs.any { it.state == AgentRunState.Completed } }
                }
                assertEquals("Background answer.", mChats.getLatestMessageBySessionId(id)?.content)
            } finally {
                release.countDown()
                mKoin.get<AgentRunManager>().stop(conversation)
            }
        }
    }

    /** 气泡重生成只在完整回复提交时截断，模型和工具均不可读取后续消息。 */
    @Test
    fun failedHistoricalRegenerationKeepsTimelineUntilCommit(): Unit = runBlocking {
        AgentHttpServer { index, _ ->
            if (index == 1) AgentHttpServer.Reply(body = "busy", status = 503)
            else AgentHttpServer.Reply(groupReply("Replacement"))
        }.use { server ->
            configure(server)
            val characters = mKoin.get<AppDatabase>().getCharacterDao()
            mOtherCharacter = characters.insertOrReplace(
                requireNotNull(characters.getCharacterById(mCharacter)).copy(
                    id = 0,
                    name = "Other guide"
                )
            )
            mGroup = mGroups.createSession(
                title = "Regenerate",
                characterIds = listOf(mCharacter, mOtherCharacter),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
            )
            mRuns.setEnabled(ConversationRef.Group(mGroup), true)
            mGroups.createMessage(
                sessionId = mGroup,
                source = GroupChatMessage.Source.User,
                content = "Earlier input",
                speakerCharacterId = null,
                speakerNameSnapshot = "User",
            )
            val original = mGroups.createMessage(
                sessionId = mGroup,
                source = GroupChatMessage.Source.Character,
                content = "Old response",
                speakerCharacterId = mCharacter,
                speakerNameSnapshot = "Guide",
            )
            val later = mGroups.createMessage(
                sessionId = mGroup,
                source = GroupChatMessage.Source.User,
                content = "Future input",
                speakerCharacterId = null,
                speakerNameSnapshot = "User",
            )
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first { it.agentState.enabled } }
                // 能力校验失败时历史不动，且服务器没有收到请求。
                val models = mKoin.get<LLMRepository>()
                val provider = requireNotNull(models.getProviderById(mProvider))
                models.saveProvider(provider.copy(toolCallingSetting = ToolCallingSetting.Disabled))
                val notice =
                    async(start = CoroutineStart.UNDISPATCHED) { withTimeout(10_000) { vm.viewEventFlow.first() } }
                vm.emit(GroupChatUiIntent.RegenerateMessage(original))
                notice.await()
                assertEquals(3, mGroups.getMessageCount(mGroup))
                assertTrue(server.requests.isEmpty())
                // 服务暂时失败也不能提前删除原回复或之后的提问。
                models.saveProvider(provider)
                vm.emit(GroupChatUiIntent.RegenerateMessage(original))
                withTimeout(15_000) { states.first { it.conversationState.generationState is GroupChatGenerationState.Failed } }
                assertEquals("Old response", mGroups.getMessageById(original)?.content)
                assertEquals("Future input", mGroups.getMessageById(later)?.content)
                vm.emit(GroupChatUiIntent.RetryGeneration)
                withTimeout(15_000) { states.first { it.conversationState.messages.any { msg -> msg.content == "Replacement" } } }
                assertEquals(2, mGroups.getMessageCount(mGroup))
                assertEquals(2, server.requests.size)
                server.requests.forEach { request ->
                    val messages = request["messages"].toString()
                    assertTrue("Earlier input" in messages)
                    assertFalse("Old response" in messages || "Future input" in messages)
                }
            }
        }
    }

    /** 重进群聊回答问题后断流，重试在原位置补全当前角色，再推进冻结队列。 */
    @Test
    fun restoredGroupPartialRetriesItsSpeakerAndRemainingQueue() =
        verifyResumedGroup(ReplyInterruption.Partial)

    /** 首片前遇到服务错误也应能补全当前发言，已回答的问题无需再次派发。 */
    @Test
    fun answeredGroupRetriesServerFailureWithoutRepeatingQuestion() =
        verifyResumedGroup(ReplyInterruption.BeforeText)

    /** 覆盖首位成员的中断片段后，公开回答仍可跨越单条历史窗口。 */
    @Test
    fun publicAnswerSurvivesPartialReplyRetry() =
        verifyResumedGroup(ReplyInterruption.Partial, publish = true)

    /** 后续成员自己请求失败时，重试也要保留前一位成员发布的回答。 */
    @Test
    fun publicAnswerSurvivesNextSpeakerRetry() =
        verifyResumedGroup(ReplyInterruption.NextSpeaker, publish = true)

    /**
     * 单聊通过实际意图发起提问并提交私密回答。
     * @param vm 本次测试持有的聊天页面。
     * @return 发出回答的会话主键。
     */
    private suspend fun submitSingleAnswer(vm: ChatViewModel): Long {
        val id = mChats.createSession(
            characterId = mCharacter,
            title = "Retry",
            userNote = "",
            lorebookEntryIds = emptyList(),
            userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
        )
        val conversation = ConversationRef.Single(id)
        mRuns.setEnabled(conversation, true)
        // 等待首次生成完全结束，避免提交时仍被发送任务占用。
        val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
        vm.emit(ChatUiIntent.Init(id.toString()))
        withTimeout(15_000) { states.first() }
        vm.emit(ChatUiIntent.ChangeInputDraft("Find the path."))
        vm.emit(ChatUiIntent.SendMessage)
        val pending = withTimeout(15_000) {
            states.first {
                it.agentState.question != null && !it.agentState.running &&
                    it.conversationState.generationState == ChatGenerationState.Idle
            }.agentState.question!!
        }
        vm.emit(ChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("North")))
        vm.emit(
            ChatUiIntent.AgentAction(
                AgentUiAction.SubmitAnswer(
                    pending.invocationId,
                    confirmed = false
                )
            )
        )
        return id
    }

    /** 非流式模型同样能从失败弹窗恢复回答，关闭工具后只补全本轮正文。 */
    @Test
    fun singlePlainAnswerRetriesWithoutTools(): Unit = runBlocking {
        val busy = AgentHttpServer.Reply("""{"error":{"message":"busy"}}""", status = 503)
        server(secondReply = busy).use { server ->
            configure(server)
            withModel(::ChatViewModel) { vm ->
                val id = submitSingleAnswer(vm)
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                withTimeout(15_000) {
                    states.first { (it.dialogState as? ChatDialogState.GenerationFailure)?.canRetry == true }
                }
                // 非流式服务根据请求是否携带工具返回不同正文。
                vm.emit(ChatUiIntent.RetryGeneration)
                withTimeout(15_000) {
                    states.first {
                        it.conversationState.generationState == ChatGenerationState.Idle &&
                            it.conversationState.messages.any { msg -> msg.content == "Summary fixture 3." }
                    }
                }
                assertEquals(3, server.requests.size)
                assertFalse(server.requests.last().has("tools"))
                assertTrue("North" in server.requests.last()["messages"].toString())
                assertEquals(2, mChats.getMessagesBySessionId(id).size)
            }
        }
    }

    /** 用户主动停止后应恢复输入，不能重新展示已回答的问题或失败弹窗。 */
    @Test
    fun singleStopWhileAnsweringReturnsToIdle(): Unit = runBlocking {
        server(secondReply = AgentHttpServer.Reply("", hold = true)).use { server ->
            configure(server)
            withModel(::ChatViewModel) { vm ->
                val id = submitSingleAnswer(vm)
                // 等到模型确实收到回答再停止，覆盖页面仍在等待后台任务的路径。
                withTimeout(15_000) { repeat(2) { server.requested.receive() } }
                vm.emit(ChatUiIntent.StopGeneration)
                withTimeout(15_000) {
                    server.disconnected.await()
                    vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>().first {
                        it.conversationState.generationState == ChatGenerationState.Idle &&
                            !it.agentState.running && it.agentState.question == null &&
                            it.dialogState == ChatDialogState.None
                    }
                }
                assertEquals(null, mRuns.active(ConversationRef.Single(id)))
                assertEquals(1, mChats.getMessagesBySessionId(id).size)
            }
        }
    }

    /** 群聊主动停止后也要恢复空闲，后续成员不得继续发言。 */
    @Test
    fun groupStopWhileAnsweringReturnsToIdle(): Unit = runBlocking {
        server(secondReply = AgentHttpServer.Reply("", hold = true)).use { server ->
            configure(server)
            createReplyGroup()
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first() }
                vm.emit(GroupChatUiIntent.ChangeInputDraft("Find the path."))
                vm.emit(GroupChatUiIntent.SendMessage)
                val question = withTimeout(15_000) {
                    states.first {
                        it.agentState.question != null && !it.agentState.running &&
                            it.conversationState.generationState == GroupChatGenerationState.Idle
                    }.agentState.question!!
                }
                vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("North")))
                vm.emit(
                    GroupChatUiIntent.AgentAction(
                        AgentUiAction.SubmitAnswer(
                            question.invocationId,
                            confirmed = false
                        )
                    )
                )
                // 请求到达后保持连接，直到用户点击停止。
                withTimeout(15_000) { repeat(2) { server.requested.receive() } }
                vm.emit(GroupChatUiIntent.StopGeneration)
                withTimeout(15_000) {
                    server.disconnected.await()
                    states.first {
                        it.conversationState.generationState == GroupChatGenerationState.Idle &&
                            !it.agentState.running && it.agentState.question == null &&
                            it.dialogState == GroupChatDialogState.None
                    }
                }
                assertEquals(null, mRuns.active(ConversationRef.Group(mGroup)))
                assertEquals(2, server.requests.size)
            }
        }
    }

    /** 连续两次服务繁忙都应保留回答，每次只能由用户选择重试。 */
    @Test
    fun singleAnswerSurvivesRepeatedServerErrors() =
        verifyResumedSingle(ReplyInterruption.BeforeText, failFirstRetry = true)

    /** 断流后重试必须覆盖原来的残缺气泡。 */
    @Test
    fun singleAnswerReplacesPartialReply() = verifyResumedSingle(ReplyInterruption.Partial)

    /** 首次失败后会话发生变化时，不能将旧回答带入新历史。 */
    @Test
    fun singleAnswerRetryRejectsChangedHistory() =
        verifyResumedSingle(ReplyInterruption.BeforeText, changeHistory = true)

    /**
     * 通过真实提问和作答入口验证单聊失败弹窗及后续模型请求。
     * @param interruption 首次失败方式。
     * @param failFirstRetry 是否让第一次重试也失败。
     * @param changeHistory 是否在点击重试前插入新的用户消息。
     */
    private fun verifyResumedSingle(
        interruption: ReplyInterruption,
        failFirstRetry: Boolean = false,
        changeHistory: Boolean = false,
    ): Unit = runBlocking {
        AppModel.streamEnabled = true
        if (interruption == ReplyInterruption.Partial) {
            // 只有最终正文阶段可以落库残片，第二次请求需要耗尽工具轮次。
            mPolicy = mRuns.savePolicy(AgentPolicy(name = "Two requests", maxModelRequests = 2))
            mRuns.activatePolicy(mPolicy)
        }
        interruptedReplyServer(interruption, failFirstRetry).use { server ->
            configure(server)
            withModel(::ChatViewModel) { vm ->
                val id = submitSingleAnswer(vm)
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                // 限定请求次数，防止第二次失败的断言误命中上一次弹窗。
                val failures = if (failFirstRetry) 2 else 1
                var partialId: Long? = null
                repeat(failures) { attempt ->
                    val failed = withTimeout(15_000) {
                        states.first {
                            server.requests.size == attempt + 2 &&
                                it.conversationState.generationState is ChatGenerationState.Failed
                        }
                    }
                    assertTrue((failed.dialogState as ChatDialogState.GenerationFailure).canRetry)
                    assertTrue((failed.conversationState.generationState as ChatGenerationState.Failed).canRetryReply)
                    assertEquals(null, failed.agentState.question)
                    if (interruption == ReplyInterruption.Partial) {
                        val partial = requireNotNull(mChats.getLatestMessageBySessionId(id))
                        assertEquals("Partial path", partial.content)
                        partialId = partial.id
                    }
                    if (changeHistory) mChats.createMessage(id, ChatMessage.Source.User, "Changed")
                    vm.emit(ChatUiIntent.RetryGeneration)
                }
                // 历史校验在发出模型请求之前完成，旧快照不可再次使用。
                if (changeHistory) {
                    withTimeout(15_000) {
                        states.first { (it.conversationState.generationState as? ChatGenerationState.Failed)?.canRetryReply == false }
                    }
                    assertEquals(2, server.requests.size)
                    assertEquals(null, mRuns.active(ConversationRef.Single(id)))
                    return@withModel
                }
                val expected = "Finished ${failures + 2}"
                withTimeout(15_000) {
                    states.first {
                        it.conversationState.generationState == ChatGenerationState.Idle &&
                            it.conversationState.messages.any { msg -> msg.content == expected }
                    }
                }
                assertEquals(failures + 2, server.requests.size)
                server.requests.drop(2).forEach { request ->
                    assertFalse(request.has("tools"))
                    assertTrue("North" in request["messages"].toString())
                }
                val messages = mChats.getMessagesBySessionId(id)
                assertEquals(listOf("Find the path.", expected), messages.map { it.content })
                partialId?.let { assertEquals(it, messages.last().id) }
            }
        }
    }

    private enum class ReplyInterruption { BeforeText, Partial, NextSpeaker }

    /**
     * 让角色先提问，使用请求序号区分重试和后续发言。
     * @param interruption 首次失败发生的阶段。
     * @param failFirstRetry 首次重试是否仍返回服务忙。
     * @return 按顺序提供流式响应的测试服务。
     */
    private fun interruptedReplyServer(
        interruption: ReplyInterruption,
        failFirstRetry: Boolean = false
    ) =
        AgentHttpServer { index, _ ->
            // 无正文的服务错误分别落在提问者和下一位成员的请求上。
            val busy = (index == 2 && interruption == ReplyInterruption.BeforeText) ||
                (index == 3 && (failFirstRetry || interruption == ReplyInterruption.NextSpeaker))
            if (busy) {
                return@AgentHttpServer AgentHttpServer.Reply(
                    body = """{"error":{"message":"busy"}}""",
                    status = 503
                )
            }
            // 仅断流场景省略结束标志，让真实协议层保留最后收到的正文。
            val question = jsonObject(
                "id" to "question", "type" to "function",
                "function" to jsonObject(
                    "name" to "ask_user",
                    "arguments" to """{"question":"Where?"}"""
                ),
            )
            val partial = index == 2 && interruption == ReplyInterruption.Partial
            val delta = if (index == 1) jsonObject("tool_calls" to jsonArray(listOf(question)))
            else jsonObject("content" to if (partial) "Partial path" else "Finished $index")
            val choice = jsonObject("delta" to delta)
            if (!partial) choice.addProperty(
                "finish_reason",
                if (index == 1) "tool_calls" else "stop"
            )
            val frame = jsonObject("choices" to jsonArray(listOf(choice)))
            AgentHttpServer.Reply("data: $frame\n\n", stream = true)
        }

    /** 建立按成员列表发言的双人群，确保提问者和后续成员均参与本批。 */
    private suspend fun createReplyGroup() {
        // 使用不同的角色主键，才能验证后续请求不会继承提问者的私密回答。
        val dao = mKoin.get<AppDatabase>().getCharacterDao()
        mOtherCharacter = dao.insertOrReplace(
            requireNotNull(dao.getCharacterById(mCharacter)).copy(
                id = 0,
                name = "Second guide"
            )
        )
        mGroup = mGroups.createSession(
            title = "Group interruption",
            characterIds = listOf(mCharacter, mOtherCharacter),
            activationStrategy = GroupChatSession.ActivationStrategy.List,
            allowSelfResponses = false,
            userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
        )
        mRuns.setEnabled(ConversationRef.Group(mGroup), true)
    }

    /**
     * 核对重进后的批次身份、原位覆盖和不同成员看到的回答。
     * @param interruption 测试服务的中断时机。
     * @param publish 是否把回答发布为群聊用户消息。
     */
    private fun verifyResumedGroup(
        interruption: ReplyInterruption,
        publish: Boolean = false,
    ): Unit = runBlocking {
        // 仅保留最近一条历史，后续成员必须通过批次中记录的消息 ID 读取公开回答。
        AppModel.maxPromptHistoryMessages = 1
        AppModel.streamEnabled = true
        mPolicy = mRuns.savePolicy(AgentPolicy(name = "Two requests", maxModelRequests = 2))
        mRuns.activatePolicy(mPolicy)
        interruptedReplyServer(interruption).use { server ->
            configure(server)
            createReplyGroup()
            // 首次入页发送唯一一条用户消息，等待卡只能靠数据库检查点交给新的页面。
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(10_000) { states.first() }
                vm.emit(GroupChatUiIntent.ChangeInputDraft("Find the path."))
                vm.emit(GroupChatUiIntent.SendMessage)
                withTimeout(15_000) { states.first { it.agentState.question != null && !it.agentState.running } }
            }
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                val pending =
                    withTimeout(15_000) { states.first { it.agentState.question != null } }.agentState.question!!
                vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("North")))
                vm.emit(
                    GroupChatUiIntent.AgentAction(
                        AgentUiAction.SubmitAnswer(
                            pending.invocationId,
                            confirmed = false,
                            publishToGroup = publish,
                        )
                    )
                )
                val failed =
                    withTimeout(15_000) { states.first { it.conversationState.generationState is GroupChatGenerationState.Failed } }
                assertTrue((failed.conversationState.generationState as GroupChatGenerationState.Failed).canRetryReply)
                val last = requireNotNull(mGroups.getLatestMessage(mGroup))
                when (interruption) {
                    ReplyInterruption.Partial -> assertEquals("Partial path", last.content)
                    ReplyInterruption.BeforeText -> assertEquals(
                        GroupChatMessage.Source.User,
                        last.source
                    )

                    ReplyInterruption.NextSpeaker -> assertEquals("Finished 2", last.content)
                }
                // 提问者沿用已回答的工具交换，后续成员仅可见公开回答。
                vm.emit(GroupChatUiIntent.RetryGeneration)
                withTimeout(15_000) { states.first { it.conversationState.messages.any { msg -> msg.content == "Finished 4" } } }
                if (interruption == ReplyInterruption.Partial) {
                    assertEquals("Finished 3", mGroups.getMessageById(last.id)?.content)
                }
                assertEquals(4, server.requests.size)
                assertTrue("North" in server.requests[2]["messages"].toString())
                if (interruption != ReplyInterruption.NextSpeaker) assertFalse(
                    server.requests[2].has(
                        "tools"
                    )
                )
                assertEquals(publish, "North" in server.requests[3]["messages"].toString())
                assertEquals(if (publish) 4 else 3, mGroups.getMessageCount(mGroup))
                val runs = mRuns.observe(ConversationRef.Group(mGroup)).first()
                assertEquals(1, runs.map { it.batchId }.distinct().size)
            }
        }
    }

    /** 公开回答沿用群聊用户输入宏，替换后为空或超长都应保留原问题，允许修改后提交。 */
    @Test
    fun publicAnswerUsesGroupMacrosAndAllowsCorrectionAfterRegex(): Unit = runBlocking {
        server().use { fixture ->
            configure(fixture)
            createReplyGroup()
            // 把三种用户输入转换限制在测试群聊，覆盖删除、扩写与角色宏。
            val scripts = mKoin.get<RegexScriptRepository>()
            val base = RegexScript(
                id = "drop",
                scriptName = "Drop input",
                findRegex = "/^drop$/g",
                replaceString = "",
                placement = listOf(RegexPlacement.UserInput.value),
            )
            val rules = listOf(
                base,
                base.copy(
                    id = "expand",
                    scriptName = "Expand",
                    findRegex = "/x/g",
                    replaceString = "x".repeat(2001)
                ),
                base.copy(
                    id = "macro",
                    scriptName = "Macro",
                    findRegex = "/yes/g",
                    replaceString = "{{char}} says yes"
                ),
            )
            val id = scripts.create("Answer fixture", rules)
            try {
                val settings = scripts.settings(RegexDestination(RegexOwnerType.Group, mGroup))
                scripts.save(original = settings, ids = listOf(id), enabled = true)
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(10_000) { states.first() }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("yes"))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    val waiting = withTimeout(15_000) {
                        states.first {
                            it.agentState.question != null && !it.agentState.running &&
                                it.conversationState.generationState == GroupChatGenerationState.Idle
                        }
                    }
                    val question = requireNotNull(waiting.agentState.question)
                    val submit = AgentUiAction.SubmitAnswer(
                        invocationId = question.invocationId,
                        confirmed = false,
                        publishToGroup = true,
                    )
                    // 两次校验失败都不能消费工具调用或写入用户消息。
                    vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangePublish(true)))
                    verifyRejectedAnswer(vm, submit, draft = "drop")
                    verifyRejectedAnswer(vm, submit, draft = "xx")
                    assertEquals(1, fixture.requests.size)
                    assertEquals(1, mGroups.getMessageCount(mGroup))
                    assertEquals(question.runId, mRuns.active(ConversationRef.Group(mGroup))?.id)

                    // 对同一输入，普通发送和公开回答都没有指定角色。
                    vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("yes")))
                    vm.emit(GroupChatUiIntent.AgentAction(submit))
                    withTimeout(15_000) {
                        states.first { state -> state.agentState.tasks.count { it.messageId != null && !it.active } == 2 }
                    }
                    val messages =
                        mKoin.get<AppDatabase>().getGroupChatMessageDao().getMessages(mGroup)
                    val user = messages.filter { it.source == GroupChatMessage.Source.User }
                    assertEquals(
                        listOf("{{char}} says yes", "{{char}} says yes"),
                        user.map { it.content })
                }
            } finally {
                scripts.delete(scripts.catalog().first { it.id == id })
            }
        }
    }

    /**
     * 先订阅提示再提交，以实际校验结束事件为界检查等待卡。
     * @param vm 已收到提问的群聊页面。
     * @param submit 针对原始工具调用的提交动作。
     * @param draft 正则处理后不符合发送条件的草稿。
     */
    private suspend fun verifyRejectedAnswer(
        vm: GroupChatViewModel,
        submit: AgentUiAction.SubmitAnswer,
        draft: String,
    ) {
        vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer(draft)))
        // 校验异步运行，不能把提交前的等待状态当作恢复成功。
        withTimeout(15_000) {
            val notice = async(start = CoroutineStart.UNDISPATCHED) {
                vm.viewEventFlow.first { wrapper ->
                    var rejected = false
                    wrapper.consumeIfNotHandled {
                        rejected = it is AppViewEvent.PopupToastMessageByResId &&
                            it.message == R.string.agent_public_answer_invalid
                    }
                    rejected
                }
            }
            vm.emit(GroupChatUiIntent.AgentAction(submit))
            notice.await()
        }
        // 原调用和公开选项需要同时保留，避免用户修改时误发或丢失草稿。
        val state = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>().first()
        assertEquals(submit.invocationId, state.agentState.question?.invocationId)
        assertEquals(draft, state.agentState.answerDraft)
        assertTrue(state.agentState.publishAnswer)
        val active = mRuns.active(ConversationRef.Group(mGroup))
        assertEquals(AgentRunState.WaitingForUser, active?.state)
    }

    private fun groupReply(content: String, finishReason: String = "stop"): String = jsonObject(
        "choices" to jsonArray(
            listOf(
                jsonObject(
                    "finish_reason" to finishReason,
                    "message" to jsonObject("role" to "assistant", "content" to content),
                )
            )
        )
    ).toString()

    @Test
    fun groupWithoutSpeakerKeepsDraftAndRemovingMemberCancelsWaitingTask(): Unit = runBlocking {
        server().use { fixture ->
            configure(fixture)
            val characters = mKoin.get<AppDatabase>().getCharacterDao()
            val template = requireNotNull(characters.getCharacterById(mCharacter))
            mOtherCharacter =
                characters.insertOrReplace(template.copy(id = 0, name = "Second character"))
            val third = characters.insertOrReplace(template.copy(id = 0, name = "Third character"))
            try {
                mGroup = mGroups.createSession(
                    title = "Manual group",
                    characterIds = listOf(mCharacter, mOtherCharacter, third),
                    activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                    allowSelfResponses = false,
                    userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
                )
                val conversation = ConversationRef.Group(mGroup)
                mRuns.setEnabled(conversation, true)
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(15_000) { states.first() }
                    // 未指定发言人的发送不能写库；下一次选人后同一草稿只发一次。
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Pick a direction."))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    vm.emit(GroupChatUiIntent.SelectSpeaker(third))
                    withTimeout(15_000) { states.first { it.conversationState.selectedSpeakerId == third } }
                    assertTrue(fixture.requests.isEmpty())
                    assertEquals(0, mGroups.getMessageCount(mGroup))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    val waiting = withTimeout(15_000) {
                        states.first { it.agentState.question != null && it.conversationState.generationState == GroupChatGenerationState.Idle }
                    }
                    // 没有成员专属记忆时直接移除，挂起工具同时取消。
                    val runId = requireNotNull(waiting.agentState.question).runId
                    vm.emit(GroupChatUiIntent.RemoveMember(third))
                    val updated =
                        withTimeout(15_000) { states.first { it.members.none { member -> member.id == third } } }
                    assertEquals(GroupChatDialogState.None, updated.dialogState)
                    assertEquals(AgentRunState.Cancelled, mRuns.get(runId)?.state)
                    vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.DismissTask(runId)))
                    withTimeout(15_000) { states.first { runId in it.agentState.dismissedRunIds } }
                    assertEquals(1, fixture.requests.size)
                }
            } finally {
                mKoin.get<AgentDataLifecycle>()
                    .deleteCharacters(listOf(third), chatsConfirmed = true)
            }
        }
    }

    /** 群聊使用全局活动预设的群聊 Agent 指令，并通过共用面板恢复。 */
    @Test
    fun groupChatRoutesQuestionAndAnswerThroughTheSharedPanel() = groupAnswerFlow(publish = false)

    @Test
    fun publishedGroupAnswerSurvivesTheHistoryWindowAndPreservesTriggerImage() =
        groupAnswerFlow(publish = true)

    @Test
    fun regeneratedGroupReplyKeepsItsQuestionPrivateAfterReentry(): Unit = runBlocking {
        server().use { server ->
            configure(server)
            val characters = mKoin.get<AppDatabase>().getCharacterDao()
            mOtherCharacter = characters.insertOrReplace(
                requireNotNull(characters.getCharacterById(mCharacter)).copy(
                    id = 0,
                    name = "Other guide"
                )
            )
            mGroup = mGroups.createSession(
                title = "Group",
                characterIds = listOf(mCharacter, mOtherCharacter),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id
            )
            val conversation = ConversationRef.Group(mGroup)
            mRuns.setEnabled(conversation, true)
            mGroups.createMessage(mGroup, GroupChatMessage.Source.User, "Which way?", null, "User")
            val original = mGroups.createMessage(
                mGroup,
                GroupChatMessage.Source.Character,
                "East.",
                mCharacter,
                "Guide"
            )
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first() }
                vm.emit(GroupChatUiIntent.OpenSettings)
                withTimeout(15_000) { states.first { it.page == GroupChatPage.Settings } }
                vm.emit(GroupChatUiIntent.RegenerateLast)
                val waiting =
                    withTimeout(30_000) { states.first { it.agentState.question != null } }
                assertFalse(waiting.agentState.question!!.allowPublishToGroup)
            }

            // 清空流式预览并重建页面，等待问题仅靠本机检查点恢复权限。
            mKoin.get<AgentProgressStore>().clear()
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                val waiting =
                    withTimeout(15_000) { states.first { it.agentState.question != null } }
                assertFalse(waiting.agentState.question!!.allowPublishToGroup)
                vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("Private road")))
                vm.emit(
                    GroupChatUiIntent.AgentAction(
                        AgentUiAction.SubmitAnswer(
                            invocationId = waiting.agentState.question!!.invocationId,
                            confirmed = false,
                            publishToGroup = true
                        )
                    )
                )
                withTimeout(30_000) { states.first { state -> state.agentState.tasks.any { it.messageId == original && !it.active } } }
            }
            val messages = mKoin.get<AppDatabase>().getGroupChatMessageDao().getMessages(mGroup)
            assertEquals(
                listOf("Which way?", "The party heads north."),
                messages.map { it.content })
            assertEquals(original, messages.last().id)
            val tool = server.requests.last().getAsJsonArray("messages")
                .single { it.asJsonObject["role"].asString == "tool" }
            val result = tool.asJsonObject["content"].asString
            assertTrue(result.contains("Private road"))
            assertFalse(result.contains("published"))
        }
    }

    /**
     * 通过群聊图片选择流程准备真实附件，等草稿导入结束后再释放临时文件。
     *
     * @param vm 已完成会话初始化的群聊页面。
     */
    private suspend fun attachGroupImage(vm: GroupChatViewModel) {
        withPickedImage { picked ->
            vm.emit(GroupChatUiIntent.ImageAction(MessageImageAction.Choose()))
            vm.emit(GroupChatUiIntent.ImageAction(picked))
            withTimeout(15_000) {
                vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>().first {
                    it.imageState.draft.size == 1 && !it.imageState.loadState.isBusy
                }
            }
        }
    }

    /** 临时图片保留至单聊或群聊的异步导入完成。 */
    private suspend fun withPickedImage(importImage: suspend (MessageImageAction.Picked) -> Unit) {
        val directory = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val image = File.createTempFile("agent-lantern", ".png", directory)
        try {
            val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
            image.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            importImage(MessageImageAction.Picked(listOf(Uri.fromFile(image))))
        } finally {
            image.delete()
        }
    }

    private fun groupAnswerFlow(publish: Boolean): Unit = runBlocking {
        server().use { server ->
            configure(server)
            if (!publish) enableAutoSummary()
            val instruction = "Group Agent instruction from the active preset."
            activatePreset(type = PromptType.AgentGroupInstruction, instruction = instruction)
            val characters = mKoin.get<AppDatabase>().getCharacterDao()
            mOtherCharacter = characters.insertOrReplace(
                requireNotNull(characters.getCharacterById(mCharacter)).copy(
                    id = 0,
                    name = "Other Agent fixture"
                )
            )
            mGroup = mGroups.createSession(
                title = "Agent group flow",
                characterIds = listOf(mCharacter, mOtherCharacter),
                activationStrategy = GroupChatSession.ActivationStrategy.List,
                allowSelfResponses = false,
                userPersonaId = mKoin.get<UserPersonaRepository>().active().id
            )
            AppModel.maxPromptHistoryMessages = 1
            mPolicy = mRuns.savePolicy(AgentPolicy(name = "Two batches", maxAutoBatches = 2))
            mRuns.activatePolicy(mPolicy)
            mGroups.updateSession(
                requireNotNull(mGroups.getSessionById(mGroup)).copy(
                    autoModeEnabled = true
                )
            )
            val conversation = ConversationRef.Group(mGroup)
            mRuns.setEnabled(conversation = conversation, enabled = true)
            // 从真实群聊入口选择发言者，让实际模型请求携带活动预设中的群聊指令。
            withModel(::GroupChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                withTimeout(15_000) { states.first() }
                // 在只有一条历史的窗口里，恢复后的第二位成员仍应收到触发消息的原图。
                attachGroupImage(vm)
                vm.emit(GroupChatUiIntent.ChangeInputDraft("Bring the blue lantern."))
                vm.emit(GroupChatUiIntent.SendMessage)
                val waiting =
                    withTimeout(15_000) { states.first { it.agentState.question != null && it.conversationState.generationState == GroupChatGenerationState.Idle } }
                assertWaitingHistory(conversation)
                assertEquals(
                    null,
                    mKoin.get<AppDatabase>().getGroupChatSummaryDao().getLatest(mGroup)
                )
                assertTrue(waiting.agentState.question!!.allowPublishToGroup)
                assertEquals(AgentQuestionKind.Input, waiting.agentState.question!!.kind)
                vm.emit(GroupChatUiIntent.AgentAction(AgentUiAction.ChangeAnswer("PRIVATE_WAYPOINT")))
                vm.emit(
                    GroupChatUiIntent.AgentAction(
                        AgentUiAction.SubmitAnswer(
                            invocationId = waiting.agentState.question!!.invocationId,
                            confirmed = false,
                            publishToGroup = publish
                        )
                    )
                )
                withTimeout(30_000) {
                    states.first { state ->
                        state.agentState.answerDraft.isBlank() && state.conversationState.generationState == GroupChatGenerationState.Idle &&
                            state.agentState.tasks.count { it.messageId != null && !it.active } == 4
                    }
                }
            }
            assertEquals(
                "The party heads north.",
                mKoin.get<AppDatabase>().getGroupChatMessageDao().getMessages(mGroup).last().content
            )
            assertEquals(if (publish) 5 else 6, server.requests.size)
            val nextSpeaker = server.requests[2].toString()
            assertTrue(nextSpeaker.contains("Bring the blue lantern."))
            assertTrue(nextSpeaker.contains("data:image/"))
            assertTrue(nextSpeaker.contains("The party heads north."))
            assertEquals(publish, nextSpeaker.contains("PRIVATE_WAYPOINT"))
            val messages = mKoin.get<AppDatabase>().getGroupChatMessageDao().getMessages(mGroup)
            assertEquals(if (publish) 1 else 0, messages.count { it.content == "PRIVATE_WAYPOINT" })
            val runs = mRuns.observe(conversation).first()
            assertEquals(listOf(2, 2), runs.groupBy { it.batchId }.values.map { it.size })
            assertTrue(server.requests.take(5).all { request -> instruction in request.toString() })
            if (!publish) verifyNextGroupReplyUsesSummary(server)
            mKoin.get<AgentRunManager>().stop(conversation)
        }
    }

    /** 消息数在等待时已达到阈值，只有正文提交后才允许持久化摘要。 */
    private fun enableAutoSummary() {
        AppModel.summaryLLMProvider = mProvider
        AppModel.summaryTriggerMessageCount = 1
        AppModel.autoSummaryEnabled = true
    }

    /** 挂起令牌的历史时钟必须与数据库吻合。 */
    private suspend fun assertWaitingHistory(conversation: ConversationRef) {
        val run = requireNotNull(mRuns.active(conversation))
        assertEquals(run.historyFingerprint, mRuns.resumeToken(conversation).historyFingerprint)
    }

    /** 用新一轮普通群聊验证恢复批次写入的摘要进入请求，并由新回复推进摘要。 */
    private suspend fun verifyNextGroupReplyUsesSummary(server: AgentHttpServer) {
        val summaries = mKoin.get<AppDatabase>().getGroupChatSummaryDao()
        val summary = requireNotNull(summaries.getLatest(mGroup))
        assertEquals("Summary fixture 6.", summary.content)
        mGroups.updateSession(requireNotNull(mGroups.getSessionById(mGroup)).copy(autoModeEnabled = false))
        // 重进页面后读取持久化历史，排除沿用上次运行内存前缀的可能。
        withModel(::GroupChatViewModel) { vm ->
            val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
            vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
            withTimeout(15_000) { states.first() }
            vm.emit(GroupChatUiIntent.ChangeInputDraft("Beyond the gate."))
            vm.emit(GroupChatUiIntent.SendMessage)
            withTimeout(30_000) {
                states.first {
                    it.conversationState.generationState == GroupChatGenerationState.Idle &&
                        (summaries.getLatest(mGroup)?.coveredMessageId
                            ?: 0) > summary.coveredMessageId
                }
            }
        }
        assertTrue(server.requests[6].toString().contains(summary.content))
    }

    /** 创建并启用当前用例的预设覆盖，供真实生成入口读取。 */
    private suspend fun activatePreset(type: PromptType, instruction: String) {
        mPreset = mPresets.create(name = "Agent flow fixture", description = "")
        val detail = mPresets.getDetail(mPreset)
        mPresets.savePrompt(
            id = mPreset,
            revision = detail.preset.revision,
            type = type,
            content = instruction,
        )
        mPresets.activate(mPreset)
    }

    private suspend fun configure(server: AgentHttpServer, systemPrompt: String = "") {
        mProvider = mKoin.get<LLMRepository>().saveProvider(
            LLMProvider(
                name = "Agent fixture",
                systemPrompt = systemPrompt,
                providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible,
                baseUrl = server.baseUrl,
                model = "fixture",
                maxTokens = 256,
                contextTokens = 16000
            )
        )
        AppModel.currentLLMProvider = mProvider
    }

    private fun server(secondReply: AgentHttpServer.Reply? = null) =
        AgentHttpServer { index, request ->
            if (index == 2 && secondReply != null) return@AgentHttpServer secondReply
            // 摘要请求沿用普通协议，使用独立标记才能验证下一轮实际读到落库内容。
            val message = if (index == 1) jsonObject(
                "role" to "assistant",
                "tool_calls" to jsonArray(
                    listOf(
                        jsonObject(
                            "id" to "question",
                            "type" to "function",
                            "function" to jsonObject(
                                "name" to "ask_user",
                                "arguments" to "{\"question\":\"Which road?\"}"
                            )
                        )
                    )
                )
            ) else jsonObject(
                "role" to "assistant",
                "content" to if (request.has("tools")) "The party heads north." else "Summary fixture $index."
            )
            AgentHttpServer.Reply(
                jsonObject(
                    "choices" to jsonArray(
                        listOf(
                            jsonObject(
                                "finish_reason" to if (index == 1) "tool_calls" else "stop",
                                "message" to message
                            )
                        )
                    )
                ).toString()
            )
        }

    private suspend fun <T : ViewModel> withModel(create: () -> T, execute: suspend (T) -> Unit) {
        val store = ViewModelStore()
        val model =
            withContext(Dispatchers.Main) { create().also { store.put("agent-fixture", it) } }
        try {
            execute(model)
        } finally {
            withContext(Dispatchers.Main) { store.clear() }
        }
    }

    /** 单聊写入成功后遇到服务忙，手动重试应复用结果。 */
    @Test
    fun retryAfterExternalWriteOnlyCompletesReply() = verifyWriteRetry(group = false)

    /** 群聊重试保留当前成员的工具结果，下一位仍须发言。 */
    @Test
    fun groupRetryAfterExternalWriteContinuesQueue() = verifyWriteRetry(group = true)

    /** 模型只返回角色署名时，群聊清洗后的空正文也必须沿用已成功的写入。 */
    @Test
    fun groupRetryAfterSpeakerOnlyReplyKeepsExternalWrite() = verifyWriteRetry(
        group = true,
        failedReply = AgentHttpServer.Reply(groupReply("Agent fixture:")),
    )

    /** 参数校验拒绝的写入没有派发，重试时仍允许模型补齐参数。 */
    @Test
    fun retryAfterRejectedWriteAllowsCorrectedCall() =
        verifyWriteRetry(group = false, rejectFirstCall = true)

    /**
     * 验证正文请求失败后，单聊和群聊对已成功与未派发的写入采用不同重试方式。
     * @param group 是否通过双人群聊驱动重试。
     * @param rejectFirstCall 是否让首次调用缺少必填参数，在派发前被拒绝。
     * @param failedReply 工具调用后首个正文请求收到的失败响应。
     */
    private fun verifyWriteRetry(
        group: Boolean,
        rejectFirstCall: Boolean = false,
        failedReply: AgentHttpServer.Reply = AgentHttpServer.Reply(body = "busy", status = 503),
    ): Unit =
        runBlocking {
            withWriteTool { writer, toolName ->
                writeRetryServer(
                    name = toolName,
                    rejectFirstCall = rejectFirstCall,
                    failedReply = failedReply,
                ).use { server ->
                    configure(server)
                    if (group) {
                        retryGroupWrite(writer)
                    } else {
                        retrySingleWrite(writer, expectedWrites = if (rejectFirstCall) 0 else 1)
                    }

                    // 成功的工具交换须保留在正文请求中，未派发时允许重新请求工具。
                    assertEquals(1, writer.requests.size)
                    val retry = server.requests[2]
                    assertEquals(rejectFirstCall, retry.has("tools"))
                    val hasResult = retry.getAsJsonArray("messages").any { message ->
                        message.asJsonObject["role"].asString == "tool"
                    }
                    assertEquals(!rejectFirstCall, hasResult)
                }
            }
        }

    /** GET 排在首项，显式选中的 POST 已成功时只能补正文。 */
    @Test
    fun postSearchAfterGetOnlyRetriesReply() = verifyMixedSearchRetry("POST")

    /** POST 排在首项不能阻止实际选择 GET 的会话重新使用工具。 */
    @Test
    fun getSearchAfterPostAllowsToolRetry() = verifyMixedSearchRetry("GET")

    /** 注册两种方法的搜索来源，始终选择按名称排序的第二项。 */
    private fun verifyMixedSearchRetry(method: String): Unit = runBlocking {
        val configs = mKoin.get<ToolConfigRepository>()
        val response =
            """{"results":[{"title":"Search result","url":"https://example.org/result"}]}"""
        ToolFixtureServer { ToolFixtureServer.Reply(response) }.use { search ->
            // 用请求行断言真实派发方式，防止把默认来源的读写性质套给其他来源。
            val first = if (method == "POST") "GET" else "POST"
            val connections = listOf(first, method).map { verb ->
                val endpoint = HttpToolConnection(
                    url = search.url.replace("tool.fixture", "127.0.0.1"),
                    method = verb,
                )
                ToolConnection(
                    UUID.randomUUID().toString(),
                    verb,
                    HttpToolConfigCodec.encode(endpoint)
                )
            }
            val tools = connections.mapIndexed { index, connection ->
                configs.template(false).copy(name = "source_$index", connectionId = connection.id)
            }
            try {
                connections.forEach { configs.save(it) }
                tools.forEach { configs.save(it) }
                mPolicy = mRuns.savePolicy(
                    AgentPolicy(
                        name = "Mixed search",
                        skipExternalConfirmation = true,
                        toolOverridesJson = mRuns.onlyTestTools(
                            "http.${tools[0].id}",
                            "http.${tools[1].id}"
                        ),
                    )
                )
                mRuns.activatePolicy(mPolicy)
                // 正文失败后核对重试请求能否再次选择工具，以及是否保留已完成的交换。
                val body = toolModelReply(
                    LLMProviderProtocol.OpenAICompatible, "web_search",
                    jsonObject("query" to "result", "source" to tools.last().name),
                )
                AgentHttpServer { index, _ ->
                    when (index) {
                        1 -> AgentHttpServer.Reply(body)
                        2 -> AgentHttpServer.Reply("busy", status = 503)
                        else -> AgentHttpServer.Reply(groupReply("Done."))
                    }
                }.use { server ->
                    configure(server)
                    retrySingleWrite(search, expectedWrites = 1)
                    assertEquals(method, search.requests.single().target.substringBefore(' '))
                    val retry = server.requests[2]
                    assertEquals(method == "GET", retry.has("tools"))
                    assertEquals(method == "POST", retry.getAsJsonArray("messages").any {
                        it.asJsonObject["role"].asString == "tool"
                    })
                }
            } finally {
                tools.forEach { configs.deleteTool(it.id) }
                connections.forEach { configs.deleteConnection(it.id) }
            }
        }
    }

    /** 免确认写入缺少可靠回执时，单聊和群聊都不能从头派发。 */
    @Test
    fun unknownWriteDisablesTurnRetry(): Unit = runBlocking {
        val receipt = ToolFixtureServer.Reply(body = "accepted", type = "text/plain")
        withWriteTool(receipt) { writer, name ->
            AgentHttpServer { _, _ ->
                AgentHttpServer.Reply(
                    toolModelReply(
                        LLMProviderProtocol.OpenAICompatible,
                        name,
                        jsonObject("query" to "write")
                    )
                )
            }.use { server ->
                configure(server)
                val context = InstrumentationRegistry.getInstrumentation().targetContext
                val expected = context.getString(R.string.agent_external_write_check_result)
                // 单聊必须清除原来的重试目标。
                withSingleWrite { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    val state =
                        withTimeout(15_000) { states.first { it.dialogState is ChatDialogState.GenerationFailure } }
                    val dialog = state.dialogState as ChatDialogState.GenerationFailure
                    assertFalse(dialog.canRetry)
                    assertEquals(expected, dialog.message)
                }
                assertEquals(1, writer.requests.size)
                // 群聊虽然还有排队成员，也不能重做当前成员的写入。
                createReplyGroup()
                withModel(::GroupChatViewModel) { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
                    vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
                    withTimeout(15_000) { states.first { it.agentState.enabled } }
                    vm.emit(GroupChatUiIntent.ChangeInputDraft("Save item once"))
                    vm.emit(GroupChatUiIntent.SendMessage)
                    val state =
                        withTimeout(15_000) { states.first { it.conversationState.generationState is GroupChatGenerationState.Failed } }
                    assertFalse((state.conversationState.generationState as GroupChatGenerationState.Failed).canRetryReply)
                }
                assertEquals(2, writer.requests.size)
                assertEquals(2, server.requests.size)
            }
        }
    }

    /** 用户只取消追问时，之前已生效的外部写入仍能在本轮任务中核对。 */
    @Test
    fun cancellingQuestionKeepsCompletedExternalWrite(): Unit = runBlocking {
        withWriteTool { writer, name ->
            AgentHttpServer { index, _ ->
                val question = index > 1
                val body = toolModelReply(
                    protocol = LLMProviderProtocol.OpenAICompatible,
                    name = if (question) "ask_user" else name,
                    arguments = if (question) jsonObject("question" to "Where?") else jsonObject("query" to "write"),
                )
                AgentHttpServer.Reply(body)
            }.use { server ->
                configure(server)
                // 真实取消入口会清理没有副作用的等待任务。
                withSingleWrite { vm ->
                    val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                    val waiting =
                        withTimeout(15_000) { states.first { it.agentState.question != null } }
                    val id = requireNotNull(waiting.agentState.question).runId
                    vm.emit(ChatUiIntent.AgentAction(AgentUiAction.Cancel))
                    withTimeout(15_000) {
                        states.first { state -> state.agentState.tasks.any { it.id == id && it.runState == AgentRunState.Cancelled } }
                    }
                    assertEquals(2, mRuns.invocations(id).size)
                    assertEquals(1, writer.requests.size)
                }
            }
        }
    }

    /** 使用真实的本地工具连接和免确认策略，结束时清理注册信息。 */
    private suspend fun withWriteTool(
        response: ToolFixtureServer.Reply = ToolFixtureServer.Reply("{}"),
        block: suspend (ToolFixtureServer, String) -> Unit,
    ) {
        val configs = mKoin.get<ToolConfigRepository>()
        ToolFixtureServer { response }.use { writer ->
            // 应用使用真实网络客户端，写入仅发往本地测试服务。
            val endpoint = HttpToolConnection(
                url = writer.url.replace("tool.fixture", "127.0.0.1"),
                method = "POST",
            )
            val connection = ToolConnection(
                id = UUID.randomUUID().toString(),
                name = "Writer",
                configJson = HttpToolConfigCodec.encode(endpoint),
            )
            val tool = configs.template(readUrl = false).copy(
                name = "http_write_" + connection.id.take(8),
                connectionId = connection.id,
                mappingJson = """{"bindings":[{"argument":"/query","target":"body","path":"/payload/text"}]}""",
            )
            configs.save(connection)
            try {
                // 仅启用免确认写入，确保测试经过首次运行的失败处理路径。
                configs.save(tool)
                mPolicy = mRuns.savePolicy(
                    AgentPolicy(
                        name = "Write retry",
                        skipExternalConfirmation = true,
                        toolOverridesJson = mRuns.onlyTestTools("http.${tool.id}", "ask_user"),
                    )
                )
                mRuns.activatePolicy(mPolicy)
                block(writer, tool.name)
            } finally {
                configs.deleteTool(tool.id)
                configs.deleteConnection(connection.id)
            }
        }
    }

    /**
     * 在工具返回后模拟正文失败，缺失工具结果时模拟模型再次请求写入。
     * @param name 客户端注册的写入工具名称。
     * @param rejectFirstCall 首次调用是否省略必填参数。
     * @param failedReply 首次生成正文时返回的响应。
     * @return 由调用方关闭的本地模型服务。
     */
    private fun writeRetryServer(
        name: String,
        rejectFirstCall: Boolean,
        failedReply: AgentHttpServer.Reply,
    ) =
        AgentHttpServer { index, request ->
            // 只模拟当前发言者的重试，下一位群成员独立生成正文。
            val retryWithTools = index == 3 && request.has("tools")
            when {
                index == 2 -> failedReply
                index == 1 || retryWithTools -> {
                    // 仅第一次参数校验失败，重试时提供完整参数。
                    val arguments = if (index == 1 && rejectFirstCall) jsonObject()
                    else jsonObject("query" to "write")
                    val body = toolModelReply(
                        protocol = LLMProviderProtocol.OpenAICompatible,
                        name = name,
                        arguments = arguments,
                    )
                    AgentHttpServer.Reply(body)
                }

                else -> AgentHttpServer.Reply(groupReply("Done."))
            }
        }

    /**
     * 在单聊失败弹窗出现时核对派发次数，再触发重试。
     * @param writer 记录实际写请求的本地服务。
     * @param expectedWrites 重试前已成功派发的请求数。
     */
    private suspend fun retrySingleWrite(writer: ToolFixtureServer, expectedWrites: Int) {
        withSingleWrite { vm ->
            val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
            withTimeout(15_000) { states.first { (it.dialogState as? ChatDialogState.GenerationFailure)?.canRetry == true } }
            assertEquals(expectedWrites, writer.requests.size)
            vm.emit(ChatUiIntent.RetryGeneration)
            withTimeout(15_000) { states.first { it.conversationState.messages.lastOrNull()?.content == "Done." } }
        }
    }

    /** 创建单聊并发送写入请求，供不同的失败与取消场景核对页面结果。 */
    private suspend fun withSingleWrite(block: suspend (ChatViewModel) -> Unit) {
        val id = mChats.createSession(
            characterId = mCharacter,
            title = "Retry",
            userNote = "",
            lorebookEntryIds = emptyList(),
            userPersonaId = mKoin.get<UserPersonaRepository>().active().id,
        )
        try {
            // 从页面正常发送，避免跳过单聊失败分类和重试目标选择。
            mRuns.setEnabled(conversation = ConversationRef.Single(id), enabled = true)
            withModel(::ChatViewModel) { vm ->
                val states = vm.uiStateFlow.filterIsInstance<ChatUiState.Normal>()
                vm.emit(ChatUiIntent.Init(id.toString()))
                withTimeout(15_000) { states.first { it.agentState.enabled } }
                vm.emit(ChatUiIntent.ChangeInputDraft("Save item once"))
                vm.emit(ChatUiIntent.SendMessage)
                block(vm)
            }
        } finally {
            mChats.deleteSession(id)
        }
    }

    /**
     * 通过群聊页面重试，等待两名成员都提交正文。
     * @param writer 记录实际写请求的本地服务。
     */
    private suspend fun retryGroupWrite(writer: ToolFixtureServer) {
        createReplyGroup()
        withModel(::GroupChatViewModel) { vm ->
            val states = vm.uiStateFlow.filterIsInstance<GroupChatUiState.Normal>()
            vm.emit(GroupChatUiIntent.Init(mGroup.toString()))
            withTimeout(15_000) { states.first { it.agentState.enabled } }
            vm.emit(GroupChatUiIntent.ChangeInputDraft("Save item once"))
            vm.emit(GroupChatUiIntent.SendMessage)
            withTimeout(15_000) { states.first { it.conversationState.generationState is GroupChatGenerationState.Failed } }
            assertEquals(1, writer.requests.size)
            // 队列应从失败的成员继续，保留后续发言者。
            vm.emit(GroupChatUiIntent.RetryGeneration)
            withTimeout(15_000) {
                states.first { state ->
                    state.conversationState.messages.count { item -> item.content == "Done." } == 2
                }
            }
        }
    }
}
