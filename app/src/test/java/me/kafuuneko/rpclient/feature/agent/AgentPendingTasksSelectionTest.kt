package me.kafuuneko.rpclient.feature.agent

import me.kafuuneko.rpclient.feature.agent.model.AgentStepStatus
import me.kafuuneko.rpclient.feature.agent.model.AgentTaskItem
import me.kafuuneko.rpclient.feature.agent.model.AgentToolCallStatus
import me.kafuuneko.rpclient.feature.agent.model.AgentUiState
import me.kafuuneko.rpclient.feature.agent.model.selectPendingAgentTasks
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 验证输入栏上方待处理任务卡筛选逻辑，防止历史失败任务堆叠或在成功后重现。 */
class AgentPendingTasksSelectionTest {
    /** 同一气泡上的失败和重试按运行顺序展示，切换快照后不复用旧绑定。 */
    @Test
    fun messageTasksFollowTheCurrentSnapshotAndKeepRunOrder() {
        val retry = task(id = "retry", messageId = 10L, runState = AgentRunState.Completed)
        val partial = task(id = "partial", messageId = 10L, runState = AgentRunState.Failed)
        val other = task(id = "other", messageId = 20L, runState = AgentRunState.Completed)
        val state = AgentUiState(tasks = listOf(retry, other, partial))
        assertEquals(listOf(retry, partial), state.tasksByMessage[10L])
        assertEquals(listOf(other), state.tasksByMessage[20L])

        val updated = state.copy(tasks = listOf(other))
        assertTrue(updated.tasksByMessage[10L].isNullOrEmpty())
    }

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

    @Test
    fun hidesZeroToolCancelledRunWithoutSurfacingOlderFailures() {
        val cancelledNoTools = task(
            id = "run-cancel-empty",
            messageId = null,
            runState = AgentRunState.Cancelled,
            toolCalls = 0,
        )
        val oldFail = task(
            id = "run-fail-old",
            messageId = null,
            runState = AgentRunState.Failed,
            toolCalls = 1,
        )

        val visible = selectPendingAgentTasks(
            AgentUiState(tasks = listOf(cancelledNoTools, oldFail)),
        )
        assertTrue(visible.isEmpty())
    }

    @Test
    fun keepsToolBearingCancelledRunVisible() {
        val cancelledWithTools = task(
            id = "run-cancel-tools",
            messageId = null,
            runState = AgentRunState.Cancelled,
            toolCalls = 2,
        )

        val visible = selectPendingAgentTasks(
            AgentUiState(tasks = listOf(cancelledWithTools)),
        )
        assertEquals(listOf("run-cancel-tools"), visible.map { it.id })
    }

    @Test
    fun suppressFailedCardOnlyHidesFailedAndKeepsWaitingOrInterrupted() {
        val failed = task(id = "run-fail", messageId = null, runState = AgentRunState.Failed)
        assertTrue(
            selectPendingAgentTasks(
                state = AgentUiState(tasks = listOf(failed)),
                suppressFailedCard = true,
            ).isEmpty(),
        )
        assertEquals(
            listOf("run-fail"),
            selectPendingAgentTasks(
                state = AgentUiState(tasks = listOf(failed)),
                suppressFailedCard = false,
            ).map { it.id },
        )

        val interrupted =
            task(id = "run-interrupted", messageId = null, runState = AgentRunState.Interrupted)
        assertEquals(
            listOf("run-interrupted"),
            selectPendingAgentTasks(
                state = AgentUiState(tasks = listOf(interrupted)),
                suppressFailedCard = true,
            ).map { it.id },
        )

        val waiting = task(
            id = "run-wait",
            messageId = null,
            runState = AgentRunState.WaitingForUser,
            active = true,
            waiting = true,
        )
        assertEquals(
            listOf("run-wait"),
            selectPendingAgentTasks(
                state = AgentUiState(tasks = listOf(waiting)),
                suppressFailedCard = true,
            ).map { it.id },
        )
    }

    @Test
    fun terminalRunsNeverResolveUnfinishedStepsOrToolsAsActive() {
        assertEquals(
            AgentStepStatus.Running,
            resolveAgentStepStatus(completedAt = null, runState = AgentRunState.RequestingModel),
        )
        assertEquals(
            AgentStepStatus.Completed,
            resolveAgentStepStatus(completedAt = 123L, runState = AgentRunState.Cancelled),
        )
        assertEquals(
            AgentStepStatus.Cancelled,
            resolveAgentStepStatus(completedAt = null, runState = AgentRunState.Cancelled),
        )
        assertEquals(
            AgentStepStatus.Failed,
            resolveAgentStepStatus(completedAt = null, runState = AgentRunState.Failed),
        )
        assertEquals(
            AgentStepStatus.Interrupted,
            resolveAgentStepStatus(completedAt = null, runState = AgentRunState.Interrupted),
        )
        assertEquals(
            AgentStepStatus.Interrupted,
            resolveAgentStepStatus(completedAt = null, runState = AgentRunState.Expired),
        )

        val terminalStates = listOf(
            AgentRunState.Completed,
            AgentRunState.Failed,
            AgentRunState.Cancelled,
            AgentRunState.Interrupted,
            AgentRunState.Expired,
        )
        terminalStates.forEach { state ->
            assertNotEquals(
                AgentStepStatus.Running,
                resolveAgentStepStatus(completedAt = null, runState = state),
            )
            assertNotEquals(
                AgentToolCallStatus.Running,
                resolveAgentToolCallStatus(ToolInvocationState.Prepared, state),
            )
            assertNotEquals(
                AgentToolCallStatus.Running,
                resolveAgentToolCallStatus(ToolInvocationState.Dispatching, state),
            )
            assertNotEquals(
                AgentToolCallStatus.WaitingForUser,
                resolveAgentToolCallStatus(ToolInvocationState.AwaitingUser, state),
            )
        }
        assertEquals(
            AgentToolCallStatus.Failed,
            resolveAgentToolCallStatus(ToolInvocationState.Prepared, AgentRunState.Failed),
        )
        assertEquals(
            AgentToolCallStatus.Cancelled,
            resolveAgentToolCallStatus(ToolInvocationState.Prepared, AgentRunState.Cancelled),
        )
        assertEquals(
            AgentToolCallStatus.Unknown,
            resolveAgentToolCallStatus(ToolInvocationState.Dispatching, AgentRunState.Cancelled),
        )
        assertEquals(
            AgentToolCallStatus.Expired,
            resolveAgentToolCallStatus(ToolInvocationState.AwaitingUser, AgentRunState.Expired),
        )
        assertEquals(
            AgentToolCallStatus.Cancelled,
            resolveAgentToolCallStatus(ToolInvocationState.AwaitingUser, AgentRunState.Cancelled),
        )
    }

    private fun task(
        id: String,
        messageId: Long?,
        runState: AgentRunState,
        active: Boolean = false,
        waiting: Boolean = false,
        toolCalls: Int = 1,
    ): AgentTaskItem = AgentTaskItem(
        id = id,
        messageId = messageId,
        statusRes = 0,
        active = active,
        waiting = waiting,
        modelRequests = 1,
        toolCalls = toolCalls,
        tokens = 100L,
        steps = emptyList(),
        runState = runState,
    )
}
