package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository

/** 群聊成员的 Agent 执行入口，普通和恢复后的成员队列均由群聊调度器推进。 */
class GroupChatAgentRuntime(
    private val mManager: AgentRunManager,
    private val mRuns: AgentRunRepository,
) {
    /** 外层队列已选定的当前成员，不在工具循环里重选发言者。 */
    suspend fun run(input: AgentTurnInput) {
        require(input.conversation is ConversationRef.Group) { "Expected group conversation" }
        mManager.run(input)
    }

    /** 恢复等待成员并返回已完成的批次快照，供调度器继续处理剩余队列。 */
    suspend fun resume(
        groupId: Long,
        answer: String,
        confirmed: Boolean,
        publishToGroup: Boolean = false
    ): AgentTurnInput =
        mManager.resume(ConversationRef.Group(groupId), answer, confirmed, publishToGroup).input

    /** 统计同一批次各成员实际主动耗时，跨等待和页面重建保留原配额。 */
    suspend fun batchActiveMillis(groupId: Long, batchId: String): Long =
        mRuns.groupBatchActiveMillis(ConversationRef.Group(groupId), batchId)
}
