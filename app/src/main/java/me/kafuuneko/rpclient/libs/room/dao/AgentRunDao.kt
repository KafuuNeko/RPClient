package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import me.kafuuneko.rpclient.libs.room.entity.AgentRunCheckpoint
import androidx.room.Query
import androidx.room.Upsert
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.AgentRun
import me.kafuuneko.rpclient.libs.room.entity.AgentStep
import me.kafuuneko.rpclient.libs.room.entity.ConversationAgentState
import me.kafuuneko.rpclient.libs.room.entity.ToolInvocation

/** Agent 元数据访问；授权、时钟推进及跨表事务由 Repository 统一处理。 */
@Dao
interface AgentRunDao {
    /** 读取自定义策略。 */
    @Query("SELECT * FROM agent_policy WHERE id = :id")
    suspend fun policy(id: Long): AgentPolicy?

    /** 按创建顺序列出自定义策略。 */
    @Query("SELECT * FROM agent_policy ORDER BY id")
    suspend fun policies(): List<AgentPolicy>

    /** 创建新策略并分配 ID。 */
    @Insert
    suspend fun insertPolicy(value: AgentPolicy): Long

    /** 只更新已存在的策略。 */
    @Update
    suspend fun updatePolicy(value: AgentPolicy): Int

    /** 删除指定的自定义策略。 */
    @Query("DELETE FROM agent_policy WHERE id = :id")
    suspend fun deletePolicy(id: Long)

    /** 读取指定会话的提交时钟。 */
    @Query("SELECT * FROM conversation_agent_states WHERE conversationKey = :key")
    suspend fun conversationState(key: String): ConversationAgentState?

    /** 创建会话状态，冲突不得 REPLACE 以免级联删除运行记录。 */
    @Insert
    suspend fun insertConversationState(value: ConversationAgentState)

    /** 更新会话的提交时钟。 */
    @Update
    suspend fun updateConversationState(value: ConversationAgentState)

    /** 读取单个运行。 */
    @Query("SELECT * FROM agent_runs WHERE id = :id")
    suspend fun run(id: String): AgentRun?

    /** 读取会话当前占有者，包括等待用户的运行。 */
    @Query("SELECT * FROM agent_runs WHERE activeConversationKey = :key")
    suspend fun activeRun(key: String): AgentRun?

    /** 观察低频运行摘要，原始协议载荷不经过此流。 */
    @Query("SELECT * FROM agent_runs WHERE conversationKey = :key ORDER BY createdAt DESC, id DESC LIMIT 100")
    fun observeRuns(key: String): Flow<List<AgentRun>>

    /** 在启动时探测是否有需要恢复的运行，使用活跃会话的唯一索引。 */
    @Query("SELECT EXISTS(SELECT 1 FROM agent_runs WHERE activeConversationKey IS NOT NULL)")
    suspend fun hasActiveRuns(): Boolean

    /** 查询待恢复或待收尾的运行。 */
    @Query("SELECT * FROM agent_runs WHERE activeConversationKey IS NOT NULL")
    suspend fun activeRuns(): List<AgentRun>

    /** 在授权与调用状态更新的同一事务里替换暂存载荷。 */
    @Upsert
    suspend fun saveCheckpoint(value: AgentRunCheckpoint)

    /** 单个冻结请求可能大于 Android CursorWindow，按字节读取同一事务快照。 */
    @Query("SELECT substr(payload, :start, :size) FROM agent_run_checkpoints WHERE runId = :runId AND slot = :slot")
    suspend fun checkpointChunk(runId: String, slot: String, start: Int, size: Int): ByteArray?

    /** 回复被改写后解除原运行与正文的关联，本地账本仍保留当时的调用。 */
    @Query("UPDATE agent_runs SET messageId = NULL WHERE conversationKey = :key AND messageId = :messageId")
    suspend fun detachReply(key: String, messageId: Long)

    /** 删除消息时走复合索引清理绑定的运行及子记录。 */
    @Query("DELETE FROM agent_runs WHERE conversationKey = :key AND messageId BETWEEN :first AND :last")
    suspend fun removeMessageRuns(key: String, first: Long, last: Long)

    /** 所有终态立即清理工具结果、协议签名和暂存提案。 */
    @Query("DELETE FROM agent_run_checkpoints WHERE runId = :runId")
    suspend fun clearCheckpoints(runId: String)

    /** 清理当前会话未绑定正文的失败、中断、过期或取消运行，避免关闭任务卡后重进页面再次出现。 */
    @Query(
        """
        DELETE FROM agent_runs
        WHERE conversationKey = :key
            AND messageId IS NULL
            AND activeConversationKey IS NULL
            AND state IN ('Failed', 'Interrupted', 'Expired', 'Cancelled')
        """
    )
    suspend fun deleteDismissibleRuns(key: String)

    /** 读取同批次累计成本，不把后继群成员当作全新根限额。 */
    @Query("SELECT * FROM agent_runs WHERE batchId = :batchId AND conversationKey = :key")
    suspend fun batchRuns(batchId: String, key: String): List<AgentRun>

    /** 插入独占运行，数据库唯一索引阻止同会话并发准入。 */
    @Insert
    suspend fun insertRun(value: AgentRun)

    /** 更新事务内已复核资格的运行摘要。 */
    @Update
    suspend fun updateRun(value: AgentRun)

    /** 读取步骤并核对调用归属。 */
    @Query("SELECT * FROM agent_steps WHERE id = :id")
    suspend fun step(id: Long): AgentStep?

    /** 读取同一运行的步骤摘要。 */
    @Query("SELECT * FROM agent_steps WHERE runId = :runId ORDER BY ordinal")
    suspend fun steps(runId: String): List<AgentStep>

    /** 批量读取运行明细，保留运行内的展示顺序。 */
    @Query("SELECT * FROM agent_steps WHERE runId IN (:runIds) ORDER BY runId, ordinal")
    suspend fun stepsForRuns(runIds: List<String>): List<AgentStep>

    /** 分配运行内单调步骤序号。 */
    @Query("SELECT COALESCE(MAX(ordinal), -1) + 1 FROM agent_steps WHERE runId = :runId")
    suspend fun nextStepOrdinal(runId: String): Int

    /** 插入步骤，序号与 requestId 冲突时拒绝重复记账。 */
    @Insert
    suspend fun insertStep(value: AgentStep): Long

    /** 完成步骤账本，运行仓库按 requestId 只核销一次。 */
    @Update
    suspend fun updateStep(value: AgentStep)

    /** 读取运行的全部有序调用，用于恢复和提案投影。 */
    @Query("SELECT * FROM tool_invocations WHERE runId = :runId ORDER BY stepId, ordinal")
    suspend fun invocations(runId: String): List<ToolInvocation>

    /** 批量读取运行明细，保留运行内的展示顺序。 */
    @Query("SELECT * FROM tool_invocations WHERE runId IN (:runIds) ORDER BY runId, stepId, ordinal")
    suspend fun invocationsForRuns(runIds: List<String>): List<ToolInvocation>

    /** 读取当前角色与人设可见的已提交调用，同一条回复只使用最近完成的生成。 */
    @Query(
        """
        SELECT i.* FROM tool_invocations i JOIN agent_runs r ON r.id = i.runId
        WHERE r.conversationKey = :key AND r.messageId IN (:messageIds)
            AND r.characterId = :characterId AND r.personaId = :personaId AND r.state = 'Completed'
            AND i.toolId IN (:toolIds) AND i.state = 'Completed'
            AND r.rowid = (
                SELECT MAX(newer.rowid) FROM agent_runs newer
                WHERE newer.conversationKey = r.conversationKey AND newer.messageId = r.messageId
                    AND newer.state = 'Completed'
            )
        ORDER BY r.messageId DESC, i.stepId DESC, i.ordinal DESC
        LIMIT 12
        """
    )
    suspend fun recentReplyInvocations(
        key: String,
        messageIds: List<Long>,
        characterId: Long,
        personaId: Long,
        toolIds: List<String>,
    ): List<ToolInvocation>

    /** 读取幂等调用元数据。 */
    @Query("SELECT * FROM tool_invocations WHERE id = :id")
    suspend fun invocation(id: String): ToolInvocation?

    /** 查询运行内尚未定案的调用。 */
    @Query("SELECT * FROM tool_invocations WHERE runId = :runId AND state = 'Dispatching'")
    suspend fun dispatchingInvocations(runId: String): List<ToolInvocation>

    /** 插入派发标记，必须在产生随机结果或副作用前提交。 */
    @Insert
    suspend fun insertInvocation(value: ToolInvocation)

    /** 在最终正文事务中记录同一提案的所有调用结果，包含幂等复用的调用。 */
    @Query("UPDATE tool_invocations SET proposalOutcome = :outcome WHERE runId = :runId AND id IN (:ids)")
    suspend fun resolveProposals(runId: String, ids: List<String>, outcome: String)

    /** 更新调用结果引用，不保存参数与结果正文。 */
    @Update
    suspend fun updateInvocation(value: ToolInvocation)
}
