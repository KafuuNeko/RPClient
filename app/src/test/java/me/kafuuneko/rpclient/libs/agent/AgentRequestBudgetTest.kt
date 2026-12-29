package me.kafuuneko.rpclient.libs.agent

import me.kafuuneko.rpclient.libs.agent.model.AgentBatchUsage
import me.kafuuneko.rpclient.libs.agent.model.AgentCostLimitException
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRequestBudget
import me.kafuuneko.rpclient.libs.agent.runtime.AgentTurnInput
import me.kafuuneko.rpclient.libs.agent.runtime.AgentTurnPlan
import me.kafuuneko.rpclient.libs.llm.model.LLMGenerationRequest
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.prompt.model.AgentRequestDecision
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.prompt.request.PromptBudgetExceededException
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.AgentRun
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证工具收尾原因与正文硬配额的独立性。 */
class AgentRequestBudgetTest {
    private val mPolicy = AgentPolicy(maxActiveMillis = 1000, maxGroupActiveMillis = 2000)
    private val mRun = AgentRun(
        id = "run", conversationKey = "group/1", activeConversationKey = "group/1",
        characterId = 1, personaId = 1, historyFingerprint = "", executionEpoch = 1,
        createdAt = 0, updatedAt = 0, activeMillis = 1000,
    )
    private val mBatch = AgentBatchUsage(requests = 1, tokens = 150, activeMillis = 1500)

    /** 检索后仍须能执行工具和生成正文，群聊剩余请求同样限制发现。 */
    @Test
    fun discoveryRequiresTwoToolOpportunitiesAndAReply() {
        val run = mRun.copy(activeMillis = 0, modelRequests = mPolicy.maxModelRequests - 3)
        assertTrue(AgentRequestBudget(mPolicy, run, null).canDiscover)
        assertFalse(
            AgentRequestBudget(
                mPolicy,
                run.copy(modelRequests = run.modelRequests + 1),
                null
            ).canDiscover
        )
        assertFalse(
            AgentRequestBudget(
                mPolicy,
                run.copy(toolRounds = mPolicy.maxToolRounds - 1),
                null
            ).canDiscover
        )
        assertFalse(
            AgentRequestBudget(
                mPolicy,
                run.copy(toolCalls = mPolicy.maxToolCalls - 1),
                null
            ).canDiscover
        )
        val batch = mBatch.copy(requests = mPolicy.maxGroupModelRequests - 2)
        assertFalse(AgentRequestBudget(mPolicy, run, batch).canDiscover)
        assertTrue(AgentRequestBudget.allowsDiscovery(mPolicy))
        assertFalse(AgentRequestBudget.allowsDiscovery(mPolicy.copy(maxToolRounds = 1)))
        assertFalse(AgentRequestBudget.allowsDiscovery(mPolicy.copy(maxToolCalls = 1)))
        assertFalse(AgentRequestBudget.allowsDiscovery(mPolicy.copy(maxModelRequests = 2)))
    }

    /** 同时耗尽多个限额时，只报告真正先关闭工具的原因。 */
    @Test
    fun requestAndToolQuotasTakePriorityOverElapsedTime() {
        val lastRequest = mRun.copy(modelRequests = mPolicy.maxModelRequests - 1)
        val lastGroupRequest = mBatch.copy(requests = mPolicy.maxGroupModelRequests - 1)
        val rounds = mRun.copy(toolRounds = mPolicy.maxToolRounds)
        val calls = mRun.copy(toolCalls = mPolicy.maxToolCalls)

        // 群聊请求和群聊时间共用检查器枚举，只有时间触发时才显示任务卡说明。
        fun budget(run: AgentRun, batch: AgentBatchUsage) =
            AgentRequestBudget(mPolicy, run, batch, previousActiveMillis = 500)

        val cases = listOf(
            budget(lastRequest, lastGroupRequest) to AgentRequestDecision.RunLimit,
            budget(rounds, lastGroupRequest) to AgentRequestDecision.GroupLimit,
            budget(rounds, mBatch) to AgentRequestDecision.ToolLimit,
            budget(calls, mBatch) to AgentRequestDecision.ToolLimit,
        )
        for ((actual, expected) in cases) {
            assertTrue(actual.activeTimeExhausted)
            assertEquals(expected, actual.stopReason)
            assertFalse(actual.stoppedByActiveTime)
        }
    }

    /** 前序自动批次只影响群聊时间，成员与群聊同时到期时优先标记群聊。 */
    @Test
    fun previousBatchesReduceOnlySharedTime() {
        // 先验证不足一秒的余额，再验证恰好用尽的边界。
        val run = mRun.copy(activeMillis = 100)
        val available = AgentRequestBudget(mPolicy, run, mBatch, previousActiveMillis = 499)
        assertEquals(1L, available.activeTimeRemaining)
        assertNull(available.stopReason)
        assertFalse(available.stoppedByActiveTime)
        for (member in listOf(run, mRun)) {
            val shared = AgentRequestBudget(mPolicy, member, mBatch, previousActiveMillis = 500)
            assertEquals(AgentRequestDecision.GroupLimit, shared.stopReason)
            assertTrue(shared.stoppedByActiveTime)
        }
        val own = AgentRequestBudget(mPolicy, mRun, mBatch)
        assertEquals(AgentRequestDecision.TimeLimit, own.stopReason)
        assertTrue(own.stoppedByActiveTime)
        assertEquals(
            900L,
            AgentRequestBudget(mPolicy, run, null, previousActiveMillis = 3000).activeTimeRemaining
        )
    }

    /** 正文可在到期后用完最后一次请求和最后一个 Token，但不可突破任一账本或窗口。 */
    @Test
    fun expiredTimeStillAllowsOnlyAnAffordableFinalReply() {
        val plan = replyPlan()
        val run = mRun.copy(
            modelRequests = mPolicy.maxModelRequests - 1,
            totalTokens = mPolicy.maxTotalTokens - 150
        )
        val batch = mBatch.copy(
            requests = mPolicy.maxGroupModelRequests - 1,
            tokens = mPolicy.maxGroupTotalTokens - 150
        )

        fun budget(member: AgentRun, group: AgentBatchUsage) =
            AgentRequestBudget(mPolicy, member, group, previousActiveMillis = 500)

        // 输入和预留输出恰好填满两份账本。
        budget(run, batch).requireReply(plan, input = 50)
        assertThrows(PromptBudgetExceededException::class.java) {
            budget(run, batch).requireReply(plan, input = 901)
        }
        // 分别耗尽成员与共享请求数，再单独验证两份 Token 账本。
        val cases = listOf(
            budget(
                run.copy(modelRequests = mPolicy.maxModelRequests),
                batch
            ) to "run_budget_exceeded",
            budget(
                run,
                batch.copy(requests = mPolicy.maxGroupModelRequests)
            ) to "group_budget_exceeded",
            budget(run.copy(totalTokens = run.totalTokens + 1), batch) to "run_budget_exceeded",
            budget(run, batch.copy(tokens = batch.tokens + 1)) to "group_budget_exceeded",
        )
        for ((limited, code) in cases) {
            val error = assertThrows(AgentCostLimitException::class.java) {
                limited.requireReply(
                    plan,
                    input = 50
                )
            }
            assertEquals(code, error.code)
        }
    }

    private fun replyPlan() = AgentTurnPlan(
        input = AgentTurnInput(
            conversation = ConversationRef.Group(1), characterId = 1, personaId = 1,
            provider = LLMProvider(
                name = "fixture", providerType = LLMProviderType.Custom,
                protocol = LLMProviderProtocol.OpenAICompatible, baseUrl = "", model = "fixture",
                maxTokens = 100, contextTokens = 1000,
            ),
            request = LLMGenerationRequest(messages = emptyList()),
            drafts = emptyList(), templates = PromptTemplateSnapshot.defaults(),
            scripts = emptyList(), macros = emptyMap(), worldInfoStateJson = "{}",
        ),
        toolDigests = emptyMap(),
        finalizeInstruction = "",
        errorInstruction = "",
        compactionInstruction = "",
    )
}
