package me.kafuuneko.rpclient.libs.agent

import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolRegistrations

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.backup.BackupDatabaseValidator
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneHistoryAction
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.ToolCallRequest
import me.kafuuneko.rpclient.libs.agent.tool.ToolEffect
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.tool.ToolExecutor
import me.kafuuneko.rpclient.libs.agent.tool.ToolInvocationCheckpointCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.proposal.SceneUpdateProposal
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.repository.AgentAuthorizationException
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.FileRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.room.repository.MessageImageRepository
import me.kafuuneko.rpclient.libs.room.repository.SceneStateRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository
import me.kafuuneko.rpclient.libs.room.withTestPersonas
import me.kafuuneko.rpclient.utils.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 真实 Room 与检查点文件验证授权、并发撤权、幂等和消息生命周期。 */
@RunWith(AndroidJUnit4::class)
class AgentFoundationTest {
    private val mContext = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var mDatabase: AppDatabase
    private lateinit var mRuns: AgentRunRepository
    private lateinit var mScenes: SceneStateRepository
    private lateinit var mChats: ChatRepository
    private lateinit var mGroups: GroupChatRepository
    private lateinit var mSingle: ConversationRef.Single
    private lateinit var mGroup: ConversationRef.Group
    private var mCharacterId = 0L
    private var mOldPolicyId = AgentPolicy.BUILTIN_ID

    /** 创建隔离数据库、真实角色及两种会话，不依赖模型服务。 */
    @Before
    fun setup(): Unit = runBlocking {
        mOldPolicyId = AppModel.activeAgentPolicyId
        AppModel.activeAgentPolicyId = AgentPolicy.BUILTIN_ID
        mDatabase = Room.inMemoryDatabaseBuilder(mContext, AppDatabase::class.java)
            .withTestPersonas().build()
        mRuns = AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds)
        mScenes = SceneStateRepository(mDatabase, mRuns)
        val files = FileRepository(mContext, mDatabase)
        val images = MessageImageRepository(mDatabase, files)
        val personas = UserPersonaRepository(mDatabase, files)
        val memory = MemoryRepository(mDatabase)
        mChats = ChatRepository(mDatabase, Gson(), images, personas, memory, mScenes)
        mGroups = GroupChatRepository(mDatabase, Gson(), images, personas, memory, mScenes)
        // 相同发言角色同时参与单聊和群聊，数字 ID 冲突也不能共享配置。
        mCharacterId = mDatabase.getCharacterDao().insertOrReplace(character("Alice"))
        val other = mDatabase.getCharacterDao().insertOrReplace(character("Bob"))
        mSingle = ConversationRef.Single(
            mChats.createSession(
                characterId = mCharacterId,
                title = "Single",
                userNote = "",
                lorebookEntryIds = emptyList(),
                userPersonaId = 1
            )
        )
        mGroup = ConversationRef.Group(
            mGroups.createSession(
                title = "Group",
                characterIds = listOf(mCharacterId, other),
                activationStrategy = GroupChatSession.ActivationStrategy.Manual,
                allowSelfResponses = false,
                userPersonaId = 1
            )
        )
    }

    /** 只清理本测试创建的数据库和文件。 */
    @After
    fun close() {
        AppModel.activeAgentPolicyId = mOldPolicyId
        mDatabase.close()
    }

    /** 内置策略无需落库，保存草稿按身份更新，删除正在使用的策略时回到默认。 */
    @Test
    fun activePolicyUsesCurrentSelectionAndFallsBackAfterDeletion(): Unit = runBlocking {
        val builtin = mRuns.policy()
        assertEquals(AgentPolicy.BUILTIN_ID, builtin.id)
        assertTrue(mDatabase.getAgentRunDao().policies().isEmpty())
        val first = mRuns.savePolicy(AgentPolicy(name = "First", memoryReadOnly = true))
        val second = mRuns.savePolicy(AgentPolicy(name = "Second", autoPromoteMemory = true))
        mRuns.activatePolicy(second)

        // 编辑其他策略不会覆盖正在使用的选择或它的字段。
        mRuns.savePolicy(requireNotNull(mRuns.policy(first)).copy(name = "Renamed"))
        assertEquals("Renamed", mRuns.policy(first)?.name)
        assertEquals(second, mRuns.policy().id)
        assertTrue(mRuns.policy().autoPromoteMemory)
        mRuns.deletePolicy(second)
        assertEquals(AgentPolicy.BUILTIN_ID, AppModel.activeAgentPolicyId)
        assertEquals(builtin, mRuns.policy())
        assertEquals(listOf(AgentPolicy.BUILTIN_ID, first), mRuns.policies().map { it.id })
    }

    /** 批量查询跨越绑定参数分块后，仍按运行和运行内序号稳定展示。 */
    @Test
    fun taskDetailsKeepOrderAcrossRunBatches(): Unit = runBlocking {
        assertTrue(mRuns.stepsForRuns(emptyList()).isEmpty())
        assertTrue(mRuns.invocationsForRuns(emptyList()).isEmpty())
        val registry =
            ToolRegistry(listOf(tool(ToolEffect.ReadOnly) { ToolAction.Read { success() } }))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        // 每轮经过模型预算预留和工具派发，保留实际的步骤排序。
        val ids = List(2) {
            val token = mRuns.start(mSingle, mCharacterId, 1)
            mRuns.reserveRequest(token, requestId = token.runId, estimate = 1, compaction = false)
            val step = mRuns.beginTools(token)
            for (ordinal in listOf(1, 0)) executor.execute(token, call(registry, step, ordinal))
            mRuns.completeReply(token) {
                mChats.createMessage(mSingle.id, ChatMessage.Source.Char, "Completed reply")
            }
            token.runId
        }.sorted()
        // 让重复的真实运行分布在不同输入位置，并混入不存在的身份。
        val requested = listOf(ids.last()) + (1..505).map { "absent-$it" } + ids
        assertEquals(ids.flatMap { mRuns.steps(it) }, mRuns.stepsForRuns(requested))
        assertEquals(ids.flatMap { mRuns.invocations(it) }, mRuns.invocationsForRuns(requested))
    }

    /** 旧设置草稿不能覆盖 Agent 开关，单聊开关与群聊独立。 */
    @Test
    fun settingsAreIndependentAndStaleFormsCannotOverwriteAgentFields(): Unit = runBlocking {
        // 持有旧页面草稿时并发开启 Agent，再保存普通字段。
        val draft = requireNotNull(mChats.getSessionById(mSingle.id))
        mRuns.setEnabled(conversation = mSingle, enabled = true)
        mChats.updateSession(draft.copy(title = "Edited"))
        val latest = requireNotNull(mChats.getSessionById(mSingle.id))
        assertEquals("Edited", latest.title)
        assertTrue(latest.agentEnabled)
        assertFalse(requireNotNull(mGroups.getSessionById(mGroup.id)).agentEnabled)
    }

    /** 普通历史写入立即失效旧令牌，另一个身份域的运行不受影响。 */
    @Test
    fun historyAndExecutionEpochRejectLateCommits(): Unit = runBlocking {
        // 单聊历史变化只撤销该身份域的提交资格。
        enable(mSingle)
        enable(mGroup)
        val old = mRuns.start(mSingle, mCharacterId, 1)
        val group = mRuns.start(mGroup, mCharacterId, 1)
        mDatabase.getChatMessageDao().insertOrReplace(
            ChatMessage(
                sessionId = mSingle.id,
                createTime = 1,
                source = ChatMessage.Source.User,
                content = "new history"
            )
        )
        assertThrows(AgentAuthorizationException::class.java) {
            runBlocking {
                mRuns.completeReply(old) { error("Must not commit") }
            }
        }
        mRuns.completeReply(group) { groupReply() }
        mRuns.revoke(mSingle)
        val fresh = mRuns.start(mSingle, mCharacterId, 1)
        assertTrue(fresh.executionEpoch > old.executionEpoch)
        assertThrows(AgentAuthorizationException::class.java) {
            runBlocking {
                mRuns.completeReply(old) { error("Must not commit") }
            }
        }
    }

    /** 正文事务中途失败必须回滚，提交后冷启动无需再完成第二次状态写入。 */
    @Test
    fun replyCommitAndTerminalStateShareTheRoomTransaction(): Unit = runBlocking {
        enable(mSingle)
        val token = mRuns.start(mSingle, mCharacterId, 1)
        mRuns.transition(token, AgentRunState.Committing)
        mRuns.checkpoint(token, jsonObject("fixture" to true))

        val failure = runCatching {
            mRuns.completeReply(token) {
                mChats.createMessage(mSingle.id, ChatMessage.Source.Char, "Rolled back.")
                error("Cannot finish verification")
            }
        }
        assertTrue(failure.isFailure)
        assertEquals(0, mChats.getMessageCountBySessionId(mSingle.id))
        assertEquals(AgentRunState.Committing, mRuns.active(mSingle)?.state)
        assertTrue(mRuns.readCheckpoint(token.runId) != null)

        mRuns.completeReply(token) {
            mChats.createMessage(mSingle.id, ChatMessage.Source.Char, "Committed.")
        }
        mRuns.recoverInterrupted()
        val finished = requireNotNull(mRuns.get(token.runId))
        assertEquals(AgentRunState.Completed, finished.state)
        assertEquals(mChats.getLatestMessageBySessionId(mSingle.id)?.id, finished.messageId)
        assertNull(mRuns.active(mSingle))
        assertNull(mRuns.readCheckpoint(token.runId))
    }

    /** 工具重放复用原提案，独立调用即使复用远端标识也必须分别暂存。 */
    @Test
    fun localProposalsReplayByInvocationAndStayPendingUntilReply(): Unit = runBlocking {
        // 同一客户端调用重试必须回放，远程关联 ID 重复不能合并新调用。
        var preparations = 0
        val tool = tool(ToolEffect.LocalWrite) { context ->
            preparations++
            sceneAction(context)
        }
        val registry = ToolRegistry(listOf(tool))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val step = mRuns.beginTools(token)
        val call = call(registry, step, 0)
        val first = executor.execute(token, call)
        assertEquals(first, executor.execute(token, call))
        assertEquals(1, preparations)
        assertTrue(executor.execute(token, call.copy(ordinal = 1)) is ToolResult.Success)
        assertEquals(2, preparations)

        // 两次调用的检查点各自绑定提案，正式提交前不能改变会话剧情。
        val invocations = mRuns.invocations(token.runId)
        assertEquals(2, invocations.size)
        for (invocation in invocations) {
            val payload = requireNotNull(mRuns.readCheckpoint(token.runId, invocation.id))
            val proposal = ToolInvocationCheckpointCodec.decodeProposal(payload)
            assertEquals(invocation.id, proposal.proposalId)
        }
        assertEquals(0L, mScenes.get(mSingle).revision)
    }

    /** prepare 不持有数据库锁，关闭设置可即时撤权并阻断迟到本地变更。 */
    @Test
    fun revocationDuringPreparationPreventsLocalWrite(): Unit = runBlocking {
        // 准备阶段故意挂起，验证关闭设置无需等待工具完成。
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val tool = tool(ToolEffect.LocalWrite) { context ->
            entered.complete(Unit)
            release.await()
            sceneAction(context)
        }
        val registry = ToolRegistry(listOf(tool))
        enable(mSingle, "test")
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val call = call(registry, mRuns.beginTools(token), 0)
        val job = async { ToolExecutor(registry, mRuns).execute(token, call) }
        entered.await()
        mRuns.setEnabled(conversation = mSingle, enabled = false)
        release.complete(Unit)
        assertEquals(ToolResult.FatalError("tool_authorization_revoked"), job.await())
        assertTrue(mRuns.invocations(token.runId).none { it.writeDisposition != null })
    }

    /** 随机读取被取消后只留下结果未知，重试不能再次产生随机结果。 */
    @Test
    fun cancellationNeverRerunsNonDeterministicRead(): Unit = runBlocking {
        // 在产生随机结果后取消，后续重试不得再执行一次。
        var executions = 0
        val entered = CompletableDeferred<Unit>()
        val block = CompletableDeferred<Unit>()
        val tool = tool(ToolEffect.NonDeterministicRead) {
            ToolAction.Read {
                executions++
                entered.complete(Unit)
                block.await()
                success()
            }
        }
        val registry = ToolRegistry(listOf(tool))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val call = call(registry, mRuns.beginTools(token), 0)
        val job = async { executor.execute(token, call) }
        entered.await()
        job.cancelAndJoin()
        assertEquals(ToolResult.FatalError("tool_outcome_unknown"), executor.execute(token, call))
        assertEquals(1, executions)
        val id = AgentJson.digest("${token.runId}/${call.stepId}/0")
        assertEquals(
            ToolInvocationState.UnknownOutcome,
            mDatabase.getAgentRunDao().invocation(id)?.state
        )
    }

    /** 外部写入必须先持久化等待态；确认只绑定当前调用，不重复发送。 */
    @Test
    fun externalWriteWaitsForDurableUserConfirmation(): Unit = runBlocking {
        // 等待态先写 Room 与检查点，确认之前不产生外部副作用。
        var sends = 0
        val tool = tool(ToolEffect.ExternalWrite) {
            ToolAction.ExternalWrite(
                "example.invalid",
                JsonObject()
            ) { sends++; success() }
        }
        val registry = ToolRegistry(listOf(tool))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        mRuns.updateTestPolicy { it.copy(skipExternalConfirmation = false) }
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val call = call(registry, mRuns.beginTools(token), 0)
        val waiting = executor.execute(token, call) as ToolResult.AwaitingUser
        assertEquals(ToolUserRequestKind.ExternalWriteConfirmation, waiting.kind)
        assertEquals(0, sends)
        assertEquals(
            AgentRunState.WaitingForUser,
            mDatabase.getAgentRunDao().run(token.runId)?.state
        )
        mRuns.confirmInvocation(token, AgentJson.digest("${token.runId}/${call.stepId}/0"))
        assertTrue(executor.execute(token, call) is ToolResult.Success)
        assertTrue(executor.execute(token, call) is ToolResult.Success)
        assertEquals(1, sends)
    }

    /** 外部结果后的再次读取使用独立确认类型，恢复后只派发一次并可回放。 */
    @Test
    fun externalReadConfirmationResumesAndReplays(): Unit = runBlocking {
        var sends = 0
        val tool = object : AgentTool {
            override val definition = definition(ToolEffect.ReadOnly).copy(external = true)
            override suspend fun prepare(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolAction =
                ToolAction.ExternalRead("example.invalid", JsonObject()) { sends++; success() }
        }
        val registry = ToolRegistry(listOf(tool))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        mRuns.updateTestPolicy { it.copy(skipExternalConfirmation = false) }
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val step = mRuns.beginTools(token)
        // 首次外发结果建立不可信输入边界，随后读取必须先持久化等待态。
        assertTrue(executor.execute(token, call(registry, step, 0)) is ToolResult.Success)
        val next = call(registry, step, 1)
        val waiting = executor.execute(token, next) as ToolResult.AwaitingUser
        assertEquals(ToolUserRequestKind.ExternalReadConfirmation, waiting.kind)
        assertEquals(1, sends)
        // 确认与调用身份绑定；重放已完成调用不能再发送网络请求。
        mRuns.confirmInvocation(token, AgentJson.digest("${token.runId}/$step/1"))
        assertTrue(executor.execute(token, next) is ToolResult.Success)
        assertTrue(executor.execute(token, next) is ToolResult.Success)
        assertEquals(2, sends)
    }

    /** 记忆只读策略和未知参数应在处理器准备阶段之前拒绝。 */
    @Test
    fun memoryReadOnlyAndSchemaRejectExecution(): Unit = runBlocking {
        // 权限和结构错误均不得进入本地写入处理器。
        var preparations = 0
        val tool = object : AgentTool {
            override val definition = definition(ToolEffect.LocalWrite).copy(writesMemory = true)
            override suspend fun prepare(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolAction {
                preparations++
                error("Unauthorized preparation")
            }
        }
        val registry = ToolRegistry(listOf(tool))
        mRuns.setEnabled(mSingle, enabled = true)
        mRuns.updateTestPolicy {
            it.copy(
                toolOverridesJson = """{"test":true}""",
                memoryReadOnly = true
            )
        }
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val call = call(registry, mRuns.beginTools(token), 0)
        val executor = ToolExecutor(registry, mRuns)
        assertEquals(
            ToolResult.FatalError("tool_authorization_revoked"),
            executor.execute(token, call)
        )
        assertEquals(
            ToolResult.RecoverableError("invalid_tool_arguments", "$:additional_property"),
            executor.execute(token, call.copy(argumentsJson = "{\"extra\":1}"))
        )
        assertEquals(0, preparations)
    }

    /** 分支与截断必须使用生效边界的快照，不能继承源会话未来剧情。 */
    @Test
    fun groupBranchesAndTruncationPreserveSceneBoundaries(): Unit = runBlocking {
        // 两版剧情分别绑定已提交消息，分支不能读到第二版。
        enable(mGroup, "test")
        val first = groupMessage(1)
        val second = groupReply()
        seedGroupLocations(first, second)
        val branch = ConversationRef.Group(mGroups.createBranchSession(mGroup.id, first, "Branch"))
        assertTrue(requireNotNull(mGroups.getSessionById(branch.id)).agentEnabled)
        assertEquals("tower", sceneLocation(branch))
        // 走正式重生成事务，只有被替换回复及之后的剧情需要回滚。
        val reply = requireNotNull(mGroups.getMessageById(second))
        val version = requireNotNull(mGroups.regenerationVersion(reply))
        mGroups.commitRegeneration(reply, version) { truncate -> truncate() }
        assertEquals("tower", sceneLocation(mGroup))
        assertTrue(mScenes.revisions(mGroup).none { it.effectiveAfterMessageId == second })
    }

    /** 连续撤销到起点后，重建仓库也能逐步重做，两个方向均可反复切换。 */
    @Test
    fun undoWalksBackThroughDistinctScenes(): Unit = runBlocking {
        enable(mGroup, "test")
        val first = groupMessage(1)
        val second = groupMessage(2)
        seedGroupLocations(first, second)
        assertTrue(mScenes.changeHistory(mGroup, 2, SceneHistoryAction.Undo))
        assertEquals("tower", sceneLocation(mGroup))
        assertTrue(mScenes.changeHistory(mGroup, 3, SceneHistoryAction.Undo))
        assertEquals("{}", mScenes.get(mGroup).stateJson)
        assertFalse(mScenes.changeHistory(mGroup, 4, SceneHistoryAction.Undo))

        // 重做沿撤销前的版本继续前进，不重复使用旧修订号。
        val restarted = SceneStateRepository(mDatabase, mRuns)
        assertTrue(restarted.changeHistory(mGroup, 4, SceneHistoryAction.Redo))
        assertEquals("tower", sceneLocation(mGroup))
        assertTrue(restarted.changeHistory(mGroup, 5, SceneHistoryAction.Redo))
        assertEquals("harbor", sceneLocation(mGroup))
        assertFalse(restarted.changeHistory(mGroup, 6, SceneHistoryAction.Redo))
        assertTrue(restarted.changeHistory(mGroup, 6, SceneHistoryAction.Undo))
        assertEquals("tower", sceneLocation(mGroup))
        assertTrue(restarted.changeHistory(mGroup, 7, SceneHistoryAction.Redo))
        assertEquals("harbor", sceneLocation(mGroup))
        assertEquals(8L, restarted.get(mGroup).revision)
    }

    /** 指定恢复只复制内容，不能倒退消息边界或让重做跨过新写入。 */
    @Test
    fun restoredRevisionIsANewUndoableEditAtTheLatestBoundary(): Unit = runBlocking {
        enable(mGroup)
        val first = groupMessage(1)
        val second = groupMessage(2)
        seedGroupLocations(first, second)
        val third = groupMessage(3)
        mDatabase.withTransaction {
            mScenes.applyAgentProposal(
                mGroup,
                2,
                location("forest"),
                third
            )
        }
        assertTrue(mScenes.changeHistory(mGroup, 3, SceneHistoryAction.Undo))
        // 恢复到首个快照后，旧重做目标失效，撤销恢复应回到港口。
        assertTrue(mScenes.changeHistory(mGroup, 4, SceneHistoryAction.Restore(1)))
        assertEquals("tower", sceneLocation(mGroup))
        assertEquals(third, mScenes.revisions(mGroup).last().effectiveAfterMessageId)
        assertFalse(mScenes.changeHistory(mGroup, 5, SceneHistoryAction.Redo))
        assertTrue(mScenes.changeHistory(mGroup, 5, SceneHistoryAction.Undo))
        assertEquals("harbor", sceneLocation(mGroup))
        assertTrue(mScenes.changeHistory(mGroup, 6, SceneHistoryAction.Redo))
        assertEquals("tower", sceneLocation(mGroup))

        // 分支只继承生效快照。新提案与截断都不能带回被丢弃的未来版本。
        assertTrue(mScenes.changeHistory(mGroup, 7, SceneHistoryAction.Undo))
        val branch = ConversationRef.Group(mGroups.createBranchSession(mGroup.id, third, "Branch"))
        assertFalse(mScenes.changeHistory(branch, 1, SceneHistoryAction.Redo))
        mDatabase.withTransaction { mScenes.applyAgentProposal(mGroup, 8, location("camp"), third) }
        assertFalse(mScenes.changeHistory(mGroup, 9, SceneHistoryAction.Redo))
        assertTrue(mScenes.changeHistory(mGroup, 9, SceneHistoryAction.Undo))
        mScenes.rollbackFrom(mGroup, third)
        assertFalse(mScenes.changeHistory(mGroup, 11, SceneHistoryAction.Redo))
        assertFalse(mScenes.changeHistory(mGroup, 11, SceneHistoryAction.Restore(9)))
        assertEquals("harbor", sceneLocation(mGroup))
    }

    /** 保留窗口外的修订不可恢复，失效目标不能被当作会话起点。 */
    @Test
    fun prunedRevisionsCannotBeRestoredAsEmptyScenes(): Unit = runBlocking {
        enable(mSingle)
        mDatabase.withTransaction {
            repeat(201) { index ->
                mScenes.applyAgentProposal(mSingle, index.toLong(), location("place $index"), 0)
            }
        }
        assertEquals(200, mScenes.revisions(mSingle).size)
        assertFalse(mScenes.changeHistory(mSingle, 201, SceneHistoryAction.Restore(1)))
        assertTrue(mScenes.changeHistory(mSingle, 201, SceneHistoryAction.Restore(2)))
        assertEquals("place 1", sceneLocation(mSingle))
        assertTrue(mScenes.changeHistory(mSingle, 202, SceneHistoryAction.Undo))
        assertEquals("place 200", sceneLocation(mSingle))
    }

    /** 过期确认和未授权操作均不能取消等待，确认成功后剧情与任务在同一事务生效。 */
    @Test
    fun staleSceneConfirmationDoesNotCancelWaitingAgent(): Unit = runBlocking {
        enable(mSingle, "test")
        mDatabase.withTransaction { mScenes.applyAgentProposal(mSingle, 0, location("tower"), 0) }
        val registry = ToolRegistry(listOf(tool(ToolEffect.ReadOnly) {
            ToolAction.AwaitingUser(ToolResult.AwaitingUser("Which road?", listOf("north")))
        }))
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val request = call(registry, mRuns.beginTools(token), 0)
        ToolExecutor(registry, mRuns).execute(token, request)

        val invocationId = mRuns.invocations(token.runId).single().id
        // 冲突、缺少确认、确认了其他任务或目标不存在都应完整保留问题。
        val undo = SceneHistoryAction.Undo
        assertFalse(mScenes.changeHistory(mSingle, 0, undo, invocationId))
        assertFalse(mScenes.changeHistory(mSingle, 1, undo))
        assertFalse(mScenes.changeHistory(mSingle, 1, undo, "stale"))
        assertFalse(mScenes.changeHistory(mSingle, 1, SceneHistoryAction.Redo, invocationId))
        assertEquals(AgentRunState.WaitingForUser, mRuns.active(mSingle)?.state)
        assertEquals("tower", sceneLocation(mSingle))
        assertTrue(mScenes.changeHistory(mSingle, 1, undo, invocationId))
        assertNull(mRuns.active(mSingle))
        assertEquals("{}", mScenes.get(mSingle).stateJson)
    }

    /** 编辑历史消息后，群聊分支与当前状态只保留编辑边界前的事实。 */
    @Test
    fun editingMessageRewindsDependentSceneRevisions(): Unit = runBlocking {
        enable(mGroup, "test")
        val first = groupMessage(1)
        val second = groupMessage(2)
        seedGroupLocations(first, second)
        mGroups.editMessageWithImages(
            mGroup.id,
            second,
            "Return to the tower.",
            images = emptyList()
        )
        assertEquals("tower", sceneLocation(mGroup))
        assertTrue(mScenes.revisions(mGroup).none { it.effectiveAfterMessageId == second })
    }

    /** 更早的楼层被编辑或删除时，最近楼层的剧情仍可继续。 */
    @Test
    fun middleMessageChangesPreserveLaterSceneSnapshots(): Unit = runBlocking {
        enable(mGroup, "test")
        val first = groupMessage(1)
        val later = groupMessage(2)
        seedGroupLocations(first, later)
        val revisions = mScenes.revisions(mGroup)
        // 删除中间楼层只重定位该层剧情，后续快照仍受原消息边界约束。
        mGroups.editMessageWithImages(mGroup.id, first, "Edited beginning.", images = emptyList())
        mGroups.deleteMessage(first)
        assertEquals(revisions.map {
            if (it.effectiveAfterMessageId == first) it.copy(
                effectiveAfterMessageId = 0
            ) else it
        }, mScenes.revisions(mGroup))
        BackupDatabaseValidator.finishAgentRestore(mDatabase.openHelper.writableDatabase)
        assertEquals("harbor", sceneLocation(mGroup))
    }

    /** 整库恢复保留配置和剧情，但不能续接没有导出的检查点。 */
    @Test
    fun restoreRevokesRuntimeReferencesAndValidatesOwners(): Unit = runBlocking {
        // 恢复只保留权威配置和剧情，不保留旧执行资格。
        enable(mSingle, "test")
        mDatabase.withTransaction {
            mScenes.applyAgentProposal(mSingle, 0, location("tower"), 0)
        }
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val db = mDatabase.openHelper.writableDatabase
        enable(mGroup, "test")
        val damaged = mRuns.start(mGroup, mCharacterId, 1)
        db.execSQL(
            "UPDATE agent_runs SET messageId = 987654321 WHERE id = ?",
            arrayOf(damaged.runId)
        )
        BackupDatabaseValidator.finishAgentRestore(db)
        assertNull(requireNotNull(mRuns.get(damaged.runId)).messageId)
        assertEquals(AgentRunState.Interrupted, mDatabase.getAgentRunDao().run(token.runId)?.state)
        assertNull(mDatabase.getAgentRunDao().activeRun(mSingle.key))
        assertEquals("tower", sceneLocation(mSingle))
        assertEquals(setOf("test"), mRuns.enabledTools(mRuns.policy()))

    }

    @Test
    fun restoreKeepsLocalSummariesAndPrunesExternalOrOversizedOnes(): Unit = runBlocking {
        val registry = ToolRegistry(listOf(tool(ToolEffect.ReadOnly) {
            ToolAction.Read {
                success().copy(displaySummary = "Short local summary")
            }
        }))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        suspend fun completedRun(): String {
            val token = mRuns.start(mSingle, mCharacterId, 1)
            val request = call(registry, mRuns.beginTools(token), 0)
            assertTrue(executor.execute(token, request) is ToolResult.Success)
            mRuns.completeReply(token) {
                mChats.createMessage(mSingle.id, ChatMessage.Source.Char, "Completed reply")
            }
            return token.runId
        }

        val db = mDatabase.openHelper.writableDatabase
        val valid = completedRun()
        BackupDatabaseValidator.finishAgentRestore(db)
        assertEquals("Short local summary", mRuns.invocations(valid).single().displaySummary)

        // 模拟归档中混入外部响应或超过长度上限的本地摘要，其他运行仍然可读。
        for ((id, summary) in listOf("http.fixture" to "external", "test" to "x".repeat(241))) {
            val damaged = completedRun()
            db.execSQL(
                "UPDATE tool_invocations SET toolId = ?, displaySummary = ? WHERE runId = ?",
                arrayOf(id, summary, damaged)
            )
            BackupDatabaseValidator.finishAgentRestore(db)
            assertNull(mRuns.invocations(damaged).single().displaySummary)
            assertEquals("Short local summary", mRuns.invocations(valid).single().displaySummary)
        }
    }

    /** 普通提问可回放，但不能借“确认”入口授权外部写入，过期后必须释放归属。 */
    @Test
    fun inputWaitingReplaysWithoutBecomingWriteAuthorization(): Unit = runBlocking {
        var preparations = 0
        val tool = tool(ToolEffect.ReadOnly) {
            preparations++
            ToolAction.AwaitingUser(
                ToolResult.AwaitingUser(
                    "Choose a route",
                    listOf("north", "south")
                )
            )
        }
        val registry = ToolRegistry(listOf(tool))
        enable(mSingle, "test")
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val call = call(registry, mRuns.beginTools(token), 0)
        val first = ToolExecutor(registry, mRuns).execute(token, call)
        // 重建仓库与文件存储后只回放等待问题，不重新执行处理器。
        val restarted = ToolExecutor(
            registry,
            AgentRunRepository(mDatabase, BuiltinToolRegistrations.catalog.defaultToolIds),
        )
        assertEquals(first, restarted.execute(token, call))
        assertEquals(1, preparations)
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                mRuns.confirmInvocation(token, AgentJson.digest("${token.runId}/${call.stepId}/0"))
            }
        }
        mRuns.recoverInterrupted(System.currentTimeMillis() + 86_400_001)
        assertEquals(AgentRunState.Expired, mDatabase.getAgentRunDao().run(token.runId)?.state)
        assertNull(mDatabase.getAgentRunDao().activeRun(mSingle.key))
    }

    /** 调用结算失败必须回滚提案检查点，未决调用不能重放为成功。 */
    @Test
    fun failedInvocationRollsBackProposalCheckpoint(): Unit = runBlocking {
        // 先准备真实的待提交提案，保留派发次数用于核对重试语义。
        var attempts = 0
        val tool = tool(ToolEffect.LocalWrite) { context ->
            attempts++
            sceneAction(context)
        }
        val registry = ToolRegistry(listOf(tool))
        val executor = ToolExecutor(registry, mRuns)
        enable(mSingle, "test")
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val call = call(registry, mRuns.beginTools(token), 0)
        // 在检查点写入后拒绝完成标记，验证两个数据库写入原子回滚。
        val db = mDatabase.openHelper.writableDatabase
        db.execSQL(
            "CREATE TRIGGER reject_completion BEFORE UPDATE ON tool_invocations " +
                "WHEN NEW.state = 'Completed' BEGIN SELECT RAISE(ABORT, 'reject'); END"
        )
        try {
            assertEquals(
                ToolResult.FatalError("tool_execution_failed"),
                executor.execute(token, call)
            )
        } finally {
            db.execSQL("DROP TRIGGER reject_completion")
        }
        val invocation = mRuns.invocations(token.runId).single()
        assertNull(mRuns.readCheckpoint(token.runId, invocation.id))
        assertEquals(ToolResult.FatalError("tool_outcome_unknown"), executor.execute(token, call))
        assertEquals(1, attempts)
    }

    /** 同轮只允许最多两个显式独立的确定性读取并发，结果保持原序。 */
    @Test
    fun independentReadsUseBoundedConcurrency(): Unit = runBlocking {
        var active = 0
        var peak = 0
        var started = 0
        val ready = CompletableDeferred<Unit>()
        val tool = object : AgentTool {
            override val definition = definition(ToolEffect.ReadOnly).copy(parallelSafe = true)
            override suspend fun prepare(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolAction = ToolAction.Read {
                active++
                peak = maxOf(peak, active)
                started++
                if (started == 2) ready.complete(Unit)
                if (started <= 2) ready.await()
                delay(10)
                active--
                success()
            }
        }
        val registry = ToolRegistry(listOf(tool))
        enable(mSingle, "test")
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val step = mRuns.beginTools(token)
        // 两个读取之间的数据库准入不能跨读取过程持锁。
        val calls = (0..2).map { call(registry, step, it).copy(independent = true) }
        assertTrue(
            ToolExecutor(registry, mRuns).executeBatch(token, calls)
                .all { it is ToolResult.Success })
        assertEquals(2, peak)
        assertEquals(3, mDatabase.getAgentRunDao().run(token.runId)?.toolCalls)
    }

    @Test
    fun checkpointReadsAcrossCursorWindowsAndDetectsSwappedCiphertext(): Unit = runBlocking {
        enable(mSingle)
        val token = mRuns.start(mSingle, mCharacterId, 1)
        val payload = JsonObject().apply { addProperty("text", "灯塔".repeat(360_000)) }
        mRuns.checkpoint(token, payload)
        assertEquals(
            payload,
            AgentRunRepository(
                mDatabase,
                BuiltinToolRegistrations.catalog.defaultToolIds
            ).readCheckpoint(token.runId)
        )
        val db = mDatabase.openHelper.writableDatabase
        db.execSQL(
            "UPDATE agent_run_checkpoints SET slot = 'other' WHERE runId = ?",
            arrayOf(token.runId)
        )
        assertNull(mRuns.readCheckpoint(token.runId, "other"))
        mRuns.revoke(mSingle)
        db.query("SELECT COUNT(*) FROM agent_run_checkpoints").use { rows ->
            assertTrue(rows.moveToFirst())
            assertEquals(0, rows.getInt(0))
        }
    }

    private suspend fun enable(conversation: ConversationRef, toolId: String? = null) {
        mRuns.setEnabled(conversation, enabled = true)
        mRuns.updateTestPolicy {
            val ids = listOfNotNull(toolId).toTypedArray()
            it.copy(toolOverridesJson = mRuns.onlyTestTools(*ids))
        }
    }

    private fun definition(effect: ToolEffect) =
        AgentToolDefinition("test", "test", 1, "Test", ToolSchema(ToolSchema.Type.Object), effect)

    private fun sceneAction(context: ToolExecutionContext) = ToolAction.LocalWrite(
        result = success(ToolWriteDisposition.Proposed),
        stagedProposal = SceneUpdateProposal(context.invocationId, 0, location("tower")),
    )

    private fun tool(
        effect: ToolEffect,
        prepare: suspend (ToolExecutionContext) -> ToolAction
    ): AgentTool =
        object : AgentTool {
            override val definition = definition(effect)
            override suspend fun prepare(
                context: ToolExecutionContext,
                arguments: JsonObject
            ): ToolAction = prepare(context)
        }

    private fun success(disposition: ToolWriteDisposition? = null) =
        ToolResult.Success(JsonObject().apply { addProperty("ok", true) }, disposition)

    private fun call(registry: ToolRegistry, step: Long, ordinal: Int) = ToolCallRequest(
        step,
        ordinal,
        "test",
        1,
        requireNotNull(registry.find("test")).digest,
        "{}",
        "same-remote-id"
    )

    /** 在同一事务内建立两条消息对应的剧情修订，供历史编辑和回退用例核对边界。 */
    private suspend fun seedGroupLocations(first: Long, second: Long) {
        mDatabase.withTransaction {
            mScenes.applyAgentProposal(mGroup, 0, location("tower"), first)
            mScenes.applyAgentProposal(mGroup, 1, location("harbor"), second)
        }
    }

    private fun location(value: String) =
        listOf(SceneStateChange(listOf("location"), JsonPrimitive(value)))

    private suspend fun sceneLocation(conversation: ConversationRef) =
        AgentJson.parse(mScenes.get(conversation).stateJson).asJsonObject["location"].asString

    private suspend fun groupReply() = mGroups.createMessage(
        sessionId = mGroup.id,
        source = GroupChatMessage.Source.Character,
        content = "Reply",
        speakerCharacterId = mCharacterId,
        speakerNameSnapshot = "Character",
    )

    private suspend fun groupMessage(time: Long) = mDatabase.getGroupChatMessageDao()
        .insertOrReplace(
            GroupChatMessage(
                sessionId = mGroup.id,
                createTime = time,
                source = GroupChatMessage.Source.User,
                content = "event $time",
                speakerNameSnapshot = "User"
            )
        )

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
}
