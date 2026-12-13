package me.kafuuneko.rpclient.feature.agent

import me.kafuuneko.rpclient.feature.agent.model.AgentTaskItem
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.agent.ui.selectPendingAgentTasks
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证输入栏上方待处理任务卡筛选逻辑，防止历史失败任务堆叠或在成功后重现。 */
class AgentPendingTasksSelectionTest {
    @Test
    fun hidesOldFailuresOnceNewerRunCompletesOrStarts() {
        val completed = task(id = "run-ok", messageId = 10L, runState = AgentRunState.Completed)
        val oldFail1 = task(id = "run-fail-1", messageId = null, runState = AgentRunState.Failed)
        val oldFail2 = task(id = "run-fail-2", messageId = null, runState = AgentRunState.Failed)

        val afterSuccess = selectPendingAgentTasks(
            AgentUiState(tasks = listOf(completed, oldFail1, oldFail2))
        )
        assertTrue(afterSuccess.isEmpty())

        val running = task(
            id = "run-live",
            messageId = null,
            runState = AgentRunState.ExecutingTools,
            active = true
        )
        val duringLiveRun = selectPendingAgentTasks(
            AgentUiState(tasks = listOf(running, oldFail1, oldFail2))
        )
        assertTrue(duringLiveRun.isEmpty())
    }

    @Test
    fun showsOnlyLatestUnattachedFailureAndNeverSurfacesOlderOnesAfterDismiss() {
        val failNewest =
            task(id = "run-fail-new", messageId = null, runState = AgentRunState.Failed)
        val failOlder = task(id = "run-fail-old", messageId = null, runState = AgentRunState.Failed)

        val visible = selectPendingAgentTasks(
            AgentUiState(tasks = listOf(failNewest, failOlder))
        )
        assertEquals(listOf("run-fail-new"), visible.map { it.id })

        val afterDismiss = selectPendingAgentTasks(
            AgentUiState(
                tasks = listOf(failNewest, failOlder),
                dismissedRunIds = setOf("run-fail-new"),
            )
        )
        assertTrue(afterDismiss.isEmpty())
    }

    @Test
    fun waitingTaskOverridesOlderFailures() {
        val waiting = task(
            id = "run-wait",
            messageId = null,
            runState = AgentRunState.WaitingForUser,
            active = true,
            waiting = true,
        )
        val oldFail = task(id = "run-fail", messageId = null, runState = AgentRunState.Failed)

        val visible = selectPendingAgentTasks(
            AgentUiState(tasks = listOf(waiting, oldFail))
        )
        assertEquals(listOf("run-wait"), visible.map { it.id })
    }

    private fun task(
        id: String,
        messageId: Long?,
        runState: AgentRunState,
        active: Boolean = false,
        waiting: Boolean = false,
    ): AgentTaskItem = AgentTaskItem(
        id = id,
        messageId = messageId,
        statusRes = 0,
        active = active,
        waiting = waiting,
        modelRequests = 1,
        toolCalls = 1,
        tokens = 100L,
        steps = emptyList(),
        runState = runState,
    )
}
