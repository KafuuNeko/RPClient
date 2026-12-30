package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import me.kafuuneko.rpclient.libs.room.entity.MemoryEntity
import me.kafuuneko.rpclient.libs.room.entity.MemoryRevisionEntity
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceEntity
import me.kafuuneko.rpclient.libs.room.model.MemoryCharacterOverview
import me.kafuuneko.rpclient.libs.room.model.MemoryConversationOverview
import me.kafuuneko.rpclient.libs.room.model.PersonaMemoryVersion

/**
 * 角色及会话记忆的静态 SQL 访问入口，业务事务统一由 MemoryRepository 编排。
 * - 不继承 MutableDao，父表禁止 REPLACE 及无版本号覆盖，避免级联删除修订与证据。
 */
@Dao
interface MemoryDao {
    /**
     * 检查当前数据库是否已有记忆条目。
     *
     * @return 是否至少存在一条记忆。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM memories)")
    suspend fun hasMemories(): Boolean

    /**
     * 读取重生成开始前的修订边界。修订主键自增，不受系统时钟回拨或同毫秒保存影响。
     * @return 当前最大修订主键，没有修订时为零。
     */
    @Query("SELECT COALESCE(MAX(id), 0) FROM memory_revisions")
    suspend fun latestRevisionId(): Long

    /**
     * 按人设外键的级联范围读取版本，包含失效条目和群内私有条目。
     *
     * @param personaId 待删除的人设主键。
     * @return 按主键排序的当前绑定版本，不读取正文或历史证据。
     */
    @Query("SELECT id, scope, currentRevision FROM memories WHERE personaId = :personaId ORDER BY id")
    suspend fun personaMemoryVersions(personaId: Long): List<PersonaMemoryVersion>

    /**
     * 统计被移除成员在此群的私有条目，复合索引覆盖此查询。
     *
     * @param sessionId 当前会话的主键。
     * @param characterId 当前角色的主键。
     * @return 该成员在当前群聊中的私有记忆条数。
     */
    @Query("SELECT COUNT(*) FROM memories WHERE groupSessionId = :sessionId AND privateCharacterId = :characterId")
    suspend fun privateCount(sessionId: Long, characterId: Long): Int

    /**
     * 读取目标宿主的全部记忆条目，后续由仓库按实际读者及人设过滤。
     *
     * @param ownerKey 带作用域的宿主键
     * @return 按主键升序排列的记忆列表
     */
    @Query("SELECT * FROM memories WHERE ownerKey = :ownerKey ORDER BY id")
    suspend fun list(ownerKey: String): List<MemoryEntity>

    /**
     * 按本表主键读取单条记忆，不与其他表的相同 ID 混用。
     *
     * @param id 记忆主键 ID
     * @return 对应记录，不存在时返回 null
     */
    @Query("SELECT * FROM memories WHERE id = :id")
    suspend fun get(id: Long): MemoryEntity?

    /**
     * 便携包只按稳定 UUID 查找，名称及外部主键不参与合并。
     *
     * @param uuid 条目全局唯一标识
     * @return 匹配记录，不存在时返回 null
     */
    @Query("SELECT * FROM memories WHERE uuid = :uuid")
    suspend fun byUuid(uuid: String): MemoryEntity?

    /**
     * 范围变更保持条目身份，更新冲突必须由调用方回滚。
     *
     * @param id 记忆主键 ID
     * @param revision 期望的当前修订号
     * @param personaId 新的适用人设 ID，null 表示不限人设
     * @param privateId 新的私有读者角色 ID，null 表示群内共享
     * @param slotKey 新的规范槽位键
     * @param now 更新时间戳
     * @return 受影响行数，0 表示发生并发版本冲突
     */
    @Query("UPDATE memories SET personaId = :personaId, privateCharacterId = :privateId, slotKey = :slotKey, currentRevision = currentRevision + 1, updatedAt = :now WHERE id = :id AND currentRevision = :revision")
    suspend fun changeScope(
        id: Long,
        revision: Long,
        personaId: Long?,
        privateId: Long?,
        slotKey: String,
        now: Long,
    ): Int

    /**
     * 通用记忆缩小人设范围时解除不再兼容的会话覆盖，保留局部条目。
     *
     * @param id 被修改范围的角色通用记忆 ID
     * @param personaId 通用记忆收窄后的目标人设 ID
     */
    @Query("UPDATE memories SET overrideCharacterMemoryId = NULL WHERE overrideCharacterMemoryId = :id AND (personaId IS NULL OR personaId != :personaId)")
    suspend fun detachIncompatibleOverrides(id: Long, personaId: Long)

    /**
     * 首次写入使用 ABORT，避免覆盖已有身份及子表。
     *
     * @param entry 待插入的记忆实体
     * @return 新插入记录的主键 ID
     */
    @Insert
    suspend fun insert(entry: MemoryEntity): Long

    /**
     * 比较已读取版本后更新快照，返回零代表并发冲突。
     *
     * @param id 记忆主键 ID
     * @param expectedRevision 期望的当前修订号
     * @param body 新记忆正文
     * @param kind 记忆类别名称
     * @param status 记忆状态名称
     * @param importance 重要度分值
     * @param pinned 是否置顶
     * @param now 更新时间戳
     * @return 受影响行数，0 表示发生并发版本冲突
     */
    @Query("UPDATE memories SET body = :body, kind = :kind, status = :status, importance = :importance, pinned = :pinned, currentRevision = currentRevision + 1, updatedAt = :now WHERE id = :id AND currentRevision = :expectedRevision")
    suspend fun update(
        id: Long,
        expectedRevision: Long,
        body: String,
        kind: String,
        status: String,
        importance: Int,
        pinned: Boolean,
        now: Long,
    ): Int

    /**
     * 删除前同样比较版本，不能删除另一编辑器刚保存的记录。
     *
     * @param id 记忆主键 ID
     * @param expectedRevision 期望的当前修订号
     * @return 受影响行数，0 表示发生并发版本冲突
     */
    @Query("DELETE FROM memories WHERE id = :id AND currentRevision = :expectedRevision")
    suspend fun delete(id: Long, expectedRevision: Long): Int

    /**
     * 按版本倒序读取修订，为证据展示和分支快照提供依据。
     *
     * @param id 记忆主键 ID
     * @return 按修订号降序排列的修订列表
     */
    @Query("SELECT * FROM memory_revisions WHERE entryId = :id ORDER BY revision DESC")
    suspend fun revisions(id: Long): List<MemoryRevisionEntity>

    /**
     * 追加不可变修订，重复版本直接失败。
     *
     * @param revision 待追加的修订记录
     * @return 新修订主键 ID
     */
    @Insert
    suspend fun insertRevision(revision: MemoryRevisionEntity): Long

    /**
     * 读取指定修订的全部证据。
     *
     * @param revisionId 修订记录主键 ID
     * @return 按主键升序排列的来源证据列表
     */
    @Query("SELECT * FROM memory_sources WHERE revisionId = :revisionId ORDER BY id")
    suspend fun sources(revisionId: Long): List<MemorySourceEntity>

    /**
     * 与主表快照、修订共享事务追加证据。
     *
     * @param sources 待批量写入的来源证据列表
     */
    @Insert
    suspend fun insertSources(sources: List<MemorySourceEntity>)

    /**
     * 离群前将该角色引用本群消息或摘要的证据冻结为独立快照，保留全部历史修订。
     *
     * @param sessionId 即将退出的群聊会话 ID
     * @param characterId 即将移出的角色 ID
     */
    @Query(
        """
        UPDATE memory_sources
        SET originRef = 'Group/' || :sessionId || '/' || sourceKind || '/' ||
                COALESCE(groupMessageId, groupSummaryId) || '/' || originRef,
            sourceKind = 'PromotedSnapshot', groupMessageId = NULL, groupSummaryId = NULL
        WHERE revisionId IN (
            SELECT r.id FROM memory_revisions r
            JOIN memories m ON m.id = r.entryId
            WHERE m.characterId = :characterId
        ) AND (
            (sourceKind = 'GroupMessage' AND groupMessageId IN (
                SELECT id FROM group_chat_messages WHERE sessionId = :sessionId
            )) OR (sourceKind = 'GroupSummary' AND groupSummaryId IN (
                SELECT id FROM group_chat_summaries WHERE sessionId = :sessionId
            ))
        )
        """,
    )
    suspend fun snapshotGroupSources(sessionId: Long, characterId: Long)

    /**
     * 预聚合角色通用记忆、关联单聊及会话记忆条数，避免多表左连接产生笛卡尔积膨胀。
     * - 保留零条记忆的角色，且不查询正文、修订或证据内容。
     * - 优先展示存在记忆的角色，其次按最近会话活跃时间与主键倒序排列。
     *
     * @return 包含全部角色及其记忆聚合统计的实时流
     */
    @Query(
        """
        SELECT c.id AS id,
               c.name AS name,
               c.avatar AS avatar,
               COALESCE(cm.cnt, 0) AS memoryCount,
               COALESCE(cs.sessionCount, 0) AS sessionCount,
               COALESCE(sm.cnt, 0) AS sessionMemoryCount,
               COALESCE(cs.latestActivity, 0) AS latestActivity
        FROM character c
        LEFT JOIN (
            SELECT characterId, COUNT(*) AS cnt
            FROM memories
            WHERE characterId IS NOT NULL
            GROUP BY characterId
        ) cm ON cm.characterId = c.id
        LEFT JOIN (
            SELECT characterId, COUNT(*) AS sessionCount, MAX(latestTime) AS latestActivity
            FROM chat_sessions
            GROUP BY characterId
        ) cs ON cs.characterId = c.id
        LEFT JOIN (
            SELECT s.characterId, COUNT(m.id) AS cnt
            FROM chat_sessions s
            INNER JOIN memories m ON m.chatSessionId = s.id
            GROUP BY s.characterId
        ) sm ON sm.characterId = c.id
        ORDER BY CASE WHEN COALESCE(cm.cnt, 0) > 0 OR COALESCE(sm.cnt, 0) > 0 THEN 1 ELSE 0 END DESC,
                 COALESCE(cm.cnt, 0) DESC,
                 COALESCE(sm.cnt, 0) DESC,
                 COALESCE(cs.latestActivity, 0) DESC,
                 c.id DESC
        """,
    )
    fun observeCharacters(): Flow<List<MemoryCharacterOverview>>

    /**
     * 订阅记忆管理页可选择的单聊和群聊概览，附带记忆数量、角色归属及记忆开关状态。
     *
     * @return 按会话范围聚合的记忆概览流
     */
    @Query(
        """
        SELECT s.id AS id,
               s.title AS title,
               0 AS isGroup,
               s.latestTime AS latest,
               s.characterId AS characterId,
               COALESCE(c.name, '') AS subtitle,
               COALESCE(mc.cnt, 0) AS memoryCount,
               s.inheritCharacterMemory AS inheritMemory,
               s.autoRecallMemory AS recallMemory
        FROM chat_sessions s
        LEFT JOIN character c ON c.id = s.characterId
        LEFT JOIN (
            SELECT chatSessionId, COUNT(*) AS cnt
            FROM memories
            WHERE chatSessionId IS NOT NULL
            GROUP BY chatSessionId
        ) mc ON mc.chatSessionId = s.id
        UNION ALL
        SELECT g.id AS id,
               g.title AS title,
               1 AS isGroup,
               g.latestTime AS latest,
               0 AS characterId,
               COALESCE(
                   (
                       SELECT GROUP_CONCAT(orderedMembers.name, ', ')
                       FROM (
                           SELECT characters.name AS name
                           FROM group_chat_members AS members
                           INNER JOIN character AS characters
                               ON characters.id = members.characterId
                           WHERE members.sessionId = g.id
                           ORDER BY members.sortOrder ASC, members.characterId ASC
                       ) AS orderedMembers
                   ),
                   ''
               ) AS subtitle,
               COALESCE(mg.cnt, 0) AS memoryCount,
               g.inheritCharacterMemory AS inheritMemory,
               g.autoRecallMemory AS recallMemory
        FROM group_chat_sessions g
        LEFT JOIN (
            SELECT groupSessionId, COUNT(*) AS cnt
            FROM memories
            WHERE groupSessionId IS NOT NULL
            GROUP BY groupSessionId
        ) mg ON mg.groupSessionId = g.id
        ORDER BY latest DESC, isGroup ASC, id DESC
        """,
    )
    fun observeConversations(): Flow<List<MemoryConversationOverview>>

    /**
     * 在来源变更前收集跨范围受影响条目。
     *
     * @param chatIds 变更的单聊消息或单聊摘要 ID 集合
     * @param groupIds 变更的群聊消息 ID 集合
     * @param summaryIds 变更的群聊摘要 ID 集合
     * @return 引用了上述任意来源的去重记忆条目列表
     */
    @Query("SELECT DISTINCT m.* FROM memories m JOIN memory_revisions r ON r.entryId = m.id JOIN memory_sources s ON s.revisionId = r.id WHERE s.chatMessageId IN (:chatIds) OR s.groupMessageId IN (:groupIds) OR s.groupSummaryId IN (:summaryIds)")
    suspend fun affected(
        chatIds: List<Long>,
        groupIds: List<Long>,
        summaryIds: List<Long>,
    ): List<MemoryEntity>

    /**
     * 消息编辑先清空摘录，保留外键以便之后硬删除清理派生正文。
     *
     * @param chatIds 变更的单聊消息或单聊摘要 ID 集合
     * @param groupIds 变更的群聊消息 ID 集合
     * @param summaryIds 变更的群聊摘要 ID 集合
     */
    @Query(
        """
        UPDATE memory_sources
        SET valid = 0, quote = '', fingerprint = '', rangeStart = NULL, rangeEnd = NULL
        WHERE chatMessageId IN (:chatIds) OR groupMessageId IN (:groupIds) OR groupSummaryId IN (:summaryIds)
    """,
    )
    suspend fun invalidateSources(
        chatIds: List<Long>,
        groupIds: List<Long>,
        summaryIds: List<Long>,
    )

    /**
     * 硬删除时直接移除来源关系及其快照。
     *
     * @param chatIds 删除的单聊消息或单聊摘要 ID 集合
     * @param groupIds 删除的群聊消息 ID 集合
     * @param summaryIds 删除的群聊摘要 ID 集合
     */
    @Query("DELETE FROM memory_sources WHERE chatMessageId IN (:chatIds) OR groupMessageId IN (:groupIds) OR groupSummaryId IN (:summaryIds)")
    suspend fun clearSources(
        chatIds: List<Long>,
        groupIds: List<Long>,
        summaryIds: List<Long>,
    )

    /**
     * 隐私清理优先于历史保留，移除已无任何支持的旧修订正文。
     *
     * @param id 记忆主键 ID
     */
    @Query("DELETE FROM memory_revisions WHERE entryId = :id AND NOT EXISTS(SELECT 1 FROM memory_sources s WHERE s.revisionId = memory_revisions.id AND s.valid = 1)")
    suspend fun pruneUnsupportedRevisions(id: Long)

    /**
     * 已作废的局部覆盖仍屏蔽通用记忆，重生成时排除只在该楼创建的覆盖。
     *
     * @param owner 限定角色、单聊或群聊范围的归属键。
     * @param persona 当前有效的用户人设主键。
     * @param speaker 当前发言角色的主键。
     * @param excludedFloor 重生成时排除的楼层，零表示不排除。
     * @param truncate 群聊回退还要排除边界后的覆盖。
     * @return 已被本地记忆覆盖的角色记忆主键。
     */
    @Query(
        """SELECT m.overrideCharacterMemoryId FROM memories m
        WHERE m.ownerKey = :owner AND m.overrideCharacterMemoryId IS NOT NULL
        AND (m.personaId IS NULL OR m.personaId = :persona)
        AND (m.privateCharacterId IS NULL OR m.privateCharacterId = :speaker)
        AND (:excludedFloor = 0 OR EXISTS(SELECT 1 FROM memory_revisions r WHERE r.entryId = m.id
            AND (r.origin != 'AgentTool' OR r.effectiveAfterMessageId < :excludedFloor OR (:truncate = 0 AND r.effectiveAfterMessageId != :excludedFloor))))"""
    )
    suspend fun overridden(
        owner: String,
        persona: Long,
        speaker: Long,
        excludedFloor: Long,
        truncate: Boolean = false,
    ): List<Long>

    /**
     * 按唯一事实身份检测提升冲突。
     *
     * @param owner 限定角色、单聊或群聊范围的归属键。
     * @param slot 需要查重的记忆槽位键。
     * @param subject 规范化后的事实主体键。
     * @param fact 规范化后的事实键。
     * @return 同一范围内是否已有相同事实。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM memories WHERE ownerKey = :owner AND slotKey = :slot AND subjectKey = :subject AND factKey = :fact)")
    suspend fun hasFact(owner: String, slot: String, subject: String, fact: String): Boolean

    /**
     * 索引定位楼层上产生的 Agent 修订，同时保留手动编辑和其他宿主。
     *
     * @param owner 限定角色、单聊或群聊范围的归属键。
     * @param floor 本次操作所依据的消息楼层。
     * @param truncate 是否同时撤回指定楼层之后的修订。
     * @return 在回滚区间内含有本地 Agent 修订的记忆。
     */
    @Query(
        """SELECT DISTINCT m.* FROM memory_revisions r JOIN memories m ON m.id = r.entryId
        WHERE m.ownerKey = :owner AND r.origin = 'AgentTool' AND r.effectiveAfterMessageId >= :floor
        AND (:truncate OR r.effectiveAfterMessageId = :floor)"""
    )
    suspend fun atFloor(owner: String, floor: Long, truncate: Boolean): List<MemoryEntity>

    /**
     * 查找撤回后最近的一版，包含玩家独立保存的编辑。
     *
     * @param id 待回滚的记忆条目主键。
     * @param floor 本次操作所依据的消息楼层。
     * @param truncate 是否同时撤回指定楼层之后的修订。
     * @return 撤回后仍有效的最新修订，无可保留版本时为空。
     */
    @Query(
        """SELECT * FROM memory_revisions WHERE entryId = :id AND
        (origin != 'AgentTool' OR effectiveAfterMessageId < :floor OR
        (NOT :truncate AND effectiveAfterMessageId != :floor)) ORDER BY revision DESC LIMIT 1"""
    )
    suspend fun beforeRollback(id: Long, floor: Long, truncate: Boolean): MemoryRevisionEntity?

    /**
     * 删除指定楼层的 Agent 修订，来源随修订级联。
     *
     * @param id 待回滚的记忆条目主键。
     * @param floor 本次操作所依据的消息楼层。
     * @param truncate 是否同时撤回指定楼层之后的修订。
     */
    @Query(
        """DELETE FROM memory_revisions WHERE entryId = :id AND origin = 'AgentTool' AND
        effectiveAfterMessageId >= :floor AND (:truncate OR effectiveAfterMessageId = :floor)"""
    )
    suspend fun deleteAtFloor(id: Long, floor: Long, truncate: Boolean)

    /**
     * SQL 先限制角色、人设、生效状态和当前版有效证据，排除重生成的唯一来源。
     *
     * @param ownerKey 带作用域的宿主键
     * @param personaId 当前会话解析后的实际人设 ID
     * @param speakerId 当前发言角色主键 ID
     * @param excludedChatId 重生成时排除的单聊消息 ID
     * @param excludedGroupId 群聊重生成时截断的首条消息 ID
     * @param groupSessionId 截断所属群聊，其他群提升的角色记忆不受影响。
     * @return 具备有效资格的记忆列表
     */
    @Query(
        """
        SELECT m.* FROM memories m
        WHERE m.ownerKey = :ownerKey AND (m.personaId IS NULL OR m.personaId = :personaId)
          AND m.status = 'Active'
          AND (m.privateCharacterId IS NULL OR m.privateCharacterId = :speakerId)
          AND EXISTS (
              SELECT 1 FROM memory_revisions r JOIN memory_sources s ON s.revisionId = r.id
              WHERE r.entryId = m.id AND r.revision = m.currentRevision AND s.valid = 1
                AND (s.chatMessageId IS NULL OR s.chatMessageId != :excludedChatId)
                AND (s.groupMessageId IS NULL OR :excludedGroupId = 0
                     OR s.groupMessageId < :excludedGroupId
                     OR EXISTS (
                         SELECT 1 FROM group_chat_messages gm
                         WHERE gm.id = s.groupMessageId AND gm.sessionId != :groupSessionId
                     ))
          )
        ORDER BY m.pinned DESC, m.importance DESC, m.updatedAt DESC, m.id DESC
        """
    )
    suspend fun eligible(
        ownerKey: String,
        personaId: Long,
        speakerId: Long,
        excludedChatId: Long,
        excludedGroupId: Long,
        groupSessionId: Long,
    ): List<MemoryEntity>
}
