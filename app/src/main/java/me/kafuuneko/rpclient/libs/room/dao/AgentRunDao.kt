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
    /**
     * 读取自定义策略。
     *
     * @param id 策略的稳定标识。
     * @return 指定策略，不存在时为空。
     */
    @Query("SELECT * FROM agent_policy WHERE id = :id")
    suspend fun policy(id: Long): AgentPolicy?

    /**
     * 按创建顺序列出自定义策略。
     *
     * @return 按创建顺序排列的自定义策略。
     */
    @Query("SELECT * FROM agent_policy ORDER BY id")
    suspend fun policies(): List<AgentPolicy>

    /**
     * 创建新策略并分配 ID。
     *
     * @param value 需要保存的策略配置。
     * @return 新建策略的主键。
     */
    @Insert
    suspend fun insertPolicy(value: AgentPolicy): Long

    /**
     * 只更新已存在的策略。
     *
     * @param value 需要保存的策略配置。
     * @return 实际更新的策略记录数。
     */
    @Update
    suspend fun updatePolicy(value: AgentPolicy): Int

    /**
     * 删除指定的自定义策略。
     *
     * @param id 策略的稳定标识。
     */
    @Query("DELETE FROM agent_policy WHERE id = :id")
    suspend fun deletePolicy(id: Long)

    /**
     * 读取指定会话的提交时钟。
     *
     * @param key 区分单聊和群聊的会话键。
     * @return 会话提交时钟，尚未初始化时为空。
     */
    @Query("SELECT * FROM conversation_agent_states WHERE conversationKey = :key")
    suspend fun conversationState(key: String): ConversationAgentState?

    /**
     * 创建会话状态，冲突不得 REPLACE 以免级联删除运行记录。
     *
     * @param value 需要持久化的会话提交时钟。
     */
    @Insert
    suspend fun insertConversationState(value: ConversationAgentState)

    /**
     * 更新会话的提交时钟。
     *
     * @param value 需要持久化的会话提交时钟。
     */
    @Update
    suspend fun updateConversationState(value: ConversationAgentState)

    /**
     * 读取单个运行。
     *
     * @param id 运行标识。
     * @return 指定运行的元数据，不存在时为空。
     */
    @Query("SELECT * FROM agent_runs WHERE id = :id")
    suspend fun run(id: String): AgentRun?

    /**
     * 读取会话当前占有者，包括等待用户的运行。
     *
     * @param key 区分单聊和群聊的会话键。
     * @return 仍占用该会话的运行，无占用时为空。
     */
    @Query("SELECT * FROM agent_runs WHERE activeConversationKey = :key")
    suspend fun activeRun(key: String): AgentRun?

    /**
     * 观察低频运行摘要，原始协议载荷不经过此流。
     *
     * @param key 区分单聊和群聊的会话键。
     * @return 按会话执行代次倒序排列的近期运行摘要流，避免时钟回拨影响最新任务选择。
     */
    @Query("SELECT * FROM agent_runs WHERE conversationKey = :key ORDER BY executionEpoch DESC, id DESC LIMIT 100")
    fun observeRuns(key: String): Flow<List<AgentRun>>

    /**
     * 在启动时探测是否有需要恢复的运行，使用活跃会话的唯一索引。
     *
     * @return 是否存在需要恢复或收尾的运行。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM agent_runs WHERE activeConversationKey IS NOT NULL)")
    suspend fun hasActiveRuns(): Boolean

    /**
     * 查询待恢复或待收尾的运行。
     *
     * @return 仍持有会话执行权的运行列表。
     */
    @Query("SELECT * FROM agent_runs WHERE activeConversationKey IS NOT NULL")
    suspend fun activeRuns(): List<AgentRun>

    /**
     * 在授权与调用状态更新的同一事务里替换暂存载荷。
     *
     * @param value 已加密的运行检查点。
     */
    @Upsert
    suspend fun saveCheckpoint(value: AgentRunCheckpoint)

    /**
     * 单个冻结请求可能大于 Android CursorWindow，按字节读取同一事务快照。
     *
     * @param runId 所属运行的唯一标识。
     * @param slot 运行内的检查点槽位。
     * @param start 从一开始计算的分块起点。
     * @param size 本次最多读取的字节数。
     * @return 指定范围的密文字节，记录缺失时为空。
     */
    @Query("SELECT substr(payload, :start, :size) FROM agent_run_checkpoints WHERE runId = :runId AND slot = :slot")
    suspend fun checkpointChunk(runId: String, slot: String, start: Int, size: Int): ByteArray?

    /**
     * 回复被改写后解除原运行与正文的关联，本地账本仍保留当时的调用。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param messageId 对应的消息主键。
     */
    @Query("UPDATE agent_runs SET messageId = NULL WHERE conversationKey = :key AND messageId = :messageId")
    suspend fun detachReply(key: String, messageId: Long)

    /**
     * 删除消息时走复合索引清理绑定的运行及子记录。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param first 待清理区间的起始消息主键。
     * @param last 待清理区间的结束消息主键。
     */
    @Query("DELETE FROM agent_runs WHERE conversationKey = :key AND messageId BETWEEN :first AND :last")
    suspend fun removeMessageRuns(key: String, first: Long, last: Long)

    /**
     * 所有终态立即清理工具结果、协议签名和暂存提案。
     *
     * @param runId 所属运行的唯一标识。
     */
    @Query("DELETE FROM agent_run_checkpoints WHERE runId = :runId")
    suspend fun clearCheckpoints(runId: String)

    /**
     * 清理当前会话未绑定正文的失败、中断、过期或取消运行，避免关闭任务卡后重进页面再次出现。
     *
     * @param key 区分单聊和群聊的会话键。
     */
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

    /**
     * 读取同批次累计成本，不把后继群成员当作全新根限额。
     *
     * @param batchId 关联同一批群聊发言的标识。
     * @param key 区分单聊和群聊的会话键。
     * @return 同一会话中属于该批次的运行。
     */
    @Query("SELECT * FROM agent_runs WHERE batchId = :batchId AND conversationKey = :key")
    suspend fun batchRuns(batchId: String, key: String): List<AgentRun>

    /**
     * 插入独占运行，数据库唯一索引阻止同会话并发准入。
     *
     * @param value 本次持久化的运行快照。
     */
    @Insert
    suspend fun insertRun(value: AgentRun)

    /**
     * 更新事务内已复核资格的运行摘要。
     *
     * @param value 本次持久化的运行快照。
     */
    @Update
    suspend fun updateRun(value: AgentRun)

    /**
     * 读取步骤并核对调用归属。
     *
     * @param id 步骤主键。
     * @return 匹配的步骤记录，不存在时为空。
     */
    @Query("SELECT * FROM agent_steps WHERE id = :id")
    suspend fun step(id: Long): AgentStep?

    /**
     * 读取同一运行的步骤摘要。
     *
     * @param runId 所属运行的唯一标识。
     * @return 当前运行的有序步骤记录。
     */
    @Query("SELECT * FROM agent_steps WHERE runId = :runId ORDER BY ordinal")
    suspend fun steps(runId: String): List<AgentStep>

    /**
     * 批量读取运行明细，保留运行内的展示顺序。
     *
     * @param runIds 需要批量读取的运行标识集合。
     * @return 所选运行的步骤明细。
     */
    @Query("SELECT * FROM agent_steps WHERE runId IN (:runIds) ORDER BY runId, ordinal")
    suspend fun stepsForRuns(runIds: List<String>): List<AgentStep>

    /**
     * 分配运行内单调步骤序号。
     *
     * @param runId 所属运行的唯一标识。
     * @return 本次运行的下一个步骤序号。
     */
    @Query("SELECT COALESCE(MAX(ordinal), -1) + 1 FROM agent_steps WHERE runId = :runId")
    suspend fun nextStepOrdinal(runId: String): Int

    /**
     * 插入步骤，序号与 requestId 冲突时拒绝重复记账。
     *
     * @param value 本次持久化的步骤记录。
     * @return 新步骤的主键。
     */
    @Insert
    suspend fun insertStep(value: AgentStep): Long

    /**
     * 完成步骤账本，运行仓库按 requestId 只核销一次。
     *
     * @param value 本次持久化的步骤记录。
     */
    @Update
    suspend fun updateStep(value: AgentStep)

    /**
     * 读取运行的全部有序调用，用于恢复和提案投影。
     *
     * @param runId 所属运行的唯一标识。
     * @return 当前运行的工具调用明细。
     */
    @Query("SELECT * FROM tool_invocations WHERE runId = :runId ORDER BY stepId, ordinal")
    suspend fun invocations(runId: String): List<ToolInvocation>

    /**
     * 批量读取运行明细，保留运行内的展示顺序。
     *
     * @param runIds 需要批量读取的运行标识集合。
     * @return 所选运行的工具调用记录。
     */
    @Query("SELECT * FROM tool_invocations WHERE runId IN (:runIds) ORDER BY runId, stepId, ordinal")
    suspend fun invocationsForRuns(runIds: List<String>): List<ToolInvocation>

    /**
     * 读取当前角色与人设可见的已提交调用，同一条回复只使用最近完成的生成。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param messageIds 对应回复的消息主键集合。
     * @param characterId 当前角色的主键。
     * @param personaId 实际使用的用户人设主键。
     * @param toolIds 参与筛选的工具标识集合。
     * @return 匹配所选回复和工具范围的近期调用记录。
     */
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

    /**
     * 读取幂等调用元数据。
     *
     * @param id 工具调用标识。
     * @return 对应调用的持久化状态，不存在时为空。
     */
    @Query("SELECT * FROM tool_invocations WHERE id = :id")
    suspend fun invocation(id: String): ToolInvocation?

    /**
     * 查询运行内尚未定案的调用。
     *
     * @param runId 所属运行的唯一标识。
     * @return 已开始派发但尚未确认结果的调用。
     */
    @Query("SELECT * FROM tool_invocations WHERE runId = :runId AND state = 'Dispatching'")
    suspend fun dispatchingInvocations(runId: String): List<ToolInvocation>

    /**
     * 插入派发标记，必须在产生随机结果或副作用前提交。
     *
     * @param value 本次持久化的工具调用记录。
     */
    @Insert
    suspend fun insertInvocation(value: ToolInvocation)

    /**
     * 在最终正文事务中记录同一提案的所有调用结果，包含幂等复用的调用。
     *
     * @param runId 所属运行的唯一标识。
     * @param ids 本次处理的工具调用标识集合。
     * @param outcome 本次操作的最终处理结果。
     */
    @Query("UPDATE tool_invocations SET proposalOutcome = :outcome WHERE runId = :runId AND id IN (:ids)")
    suspend fun resolveProposals(runId: String, ids: List<String>, outcome: String)

    /**
     * 更新调用结果引用，不保存参数与结果正文。
     *
     * @param value 本次持久化的工具调用记录。
     */
    @Update
    suspend fun updateInvocation(value: ToolInvocation)
}
