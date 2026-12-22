package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage

/** 群聊消息的顺序查询、更新和截断删除接口。 */
@Dao
interface GroupChatMessageDao : MutableDao<GroupChatMessage> {
    /**
     * 删除中间消息时用于重锚定，起始楼层为零。
     *
     * @param sessionId 当前会话的主键。
     * @param floor 本次操作所依据的消息楼层。
     * @return 前一条普通消息的主键，无历史时为零。
     */
    @Query("SELECT COALESCE(MAX(id), 0) FROM group_chat_messages WHERE sessionId = :sessionId AND id < :floor")
    suspend fun previousFloor(sessionId: Long, floor: Long): Long

    /**
     * 工具有限邻域读取：同会话锚点前后各取至多五条消息。
     *
     * @param sessionId 当前会话的主键。
     * @param anchor 邻域窗口的中心消息主键。
     * @param radius 锚点前后各自最多读取的消息数。
     * @return 锚点邻域内按时间排列的消息主键。
     */
    @Query(
        """SELECT id FROM group_chat_messages WHERE sessionId = :sessionId AND id IN (
        SELECT id FROM (SELECT id FROM group_chat_messages WHERE sessionId = :sessionId AND id <= :anchor ORDER BY id DESC LIMIT :radius + 1)
        UNION SELECT id FROM (SELECT id FROM group_chat_messages WHERE sessionId = :sessionId AND id > :anchor ORDER BY id LIMIT :radius)
    ) ORDER BY createTime, id"""
    )
    suspend fun agentWindow(sessionId: Long, anchor: Long, radius: Int): List<Long>

    /**
     * 先限制会话与重生成边界，再按消息主键向前分页。
     *
     * @param sessionId 当前会话的主键。
     * @param before 向前读取的排他消息边界，空值表示从最新记录开始。
     * @param excluded 本次重生成排除的消息主键。
     * @param limit 允许返回的最大条数。
     * @return 边界之前按时间倒序排列的消息。
     */
    @Query("SELECT * FROM group_chat_messages WHERE sessionId = :sessionId AND (:before IS NULL OR (createTime, id) < (SELECT createTime, id FROM group_chat_messages WHERE sessionId = :sessionId AND id = :before)) AND (:excluded = 0 OR id < :excluded) AND (trim(content) != '' OR EXISTS(SELECT 1 FROM message_images i WHERE i.messageId = group_chat_messages.id AND i.messageType = 'group')) ORDER BY createTime DESC, id DESC LIMIT :limit")
    suspend fun agentRecent(
        sessionId: Long,
        before: Long?,
        excluded: Long,
        limit: Int
    ): List<GroupChatMessage>


    /** 统计定位窗口之后的消息数，保持 Display Regex 的全历史深度语义。 */
    @Query(
        """SELECT COUNT(*) FROM group_chat_messages WHERE sessionId = :sessionId
        AND (createTime > :time OR (createTime = :time AND id > :id))"""
    )
    suspend fun countAfter(sessionId: Long, time: Long, id: Long): Int

    /**
     * 按与历史截断一致的主键边界读取原回复之前的窗口。
     * @param sessionId 群聊主键。
     * @param boundary 待替换消息的主键，不包含该条。
     * @param limit 最多保留的历史条数。
     * @return 按时间倒序排列的可见发言。
     */
    @Query("SELECT * FROM group_chat_messages WHERE sessionId = :sessionId AND id < :boundary ORDER BY createTime DESC, id DESC LIMIT :limit")
    suspend fun historyBefore(sessionId: Long, boundary: Long, limit: Int): List<GroupChatMessage>

    /**
     * 统计世界书延迟触发和工具读取共用的有效楼层数。
     * @param sessionId 群聊主键。
     * @param boundary 待替换消息的主键，不包含该条。
     * @return 截断前的完整发言数，不受历史窗口限制。
     */
    @Query("SELECT COUNT(*) FROM group_chat_messages WHERE sessionId = :sessionId AND id < :boundary")
    suspend fun countBefore(sessionId: Long, boundary: Long): Int

    /** 清理附件时只读取父消息 ID，避免将整个会话正文加载到内存。 */
    @Query("SELECT id FROM group_chat_messages WHERE sessionId = :sessionId AND id >= :fromId")
    suspend fun getMessageIdsBySessionId(sessionId: Long, fromId: Long = 0): List<Long>

    /** 批量读取指定消息，调用方按批次控制参数数量并恢复所需顺序。 */
    @Query("SELECT * FROM group_chat_messages WHERE id IN (:ids)")
    suspend fun getByIds(ids: List<Long>): List<GroupChatMessage>

    /** 按创建时间和 ID 稳定读取完整群聊历史。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId
        ORDER BY createTime ASC, id ASC
        """
    )
    suspend fun getMessages(sessionId: Long): List<GroupChatMessage>

    /**
     * 只读取分支点及其之前的消息，沿用群聊的时间和 ID 排序。
     * @param sessionId 群聊会话 ID。
     * @param throughCreateTime 分支点消息的创建时间。
     * @param throughMessageId 同时间戳下包含的最后一条消息 ID。
     * @return 按会话显示顺序排列的消息前缀。
     */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId
          AND (
              createTime < :throughCreateTime
              OR (createTime = :throughCreateTime AND id <= :throughMessageId)
          )
        ORDER BY createTime ASC, id ASC
        """
    )
    suspend fun getPrefix(
        sessionId: Long,
        throughCreateTime: Long,
        throughMessageId: Long,
    ): List<GroupChatMessage>

    /** 从会话末尾开始读取一页群聊消息，Repository 会把结果恢复为展示正序。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId
        ORDER BY createTime DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getLatestMessagePage(
        sessionId: Long,
        limit: Int,
    ): List<GroupChatMessage>

    /**
     * 读取本轮受保护消息之前的近期窗口，按摘要使用的 ID 边界限定覆盖范围。
     * @param sessionId 群聊会话 ID。
     * @param protectedMessageId 本轮需要保留原文的消息 ID。
     * @param limit 最多读取的条数，负数表示不限。
     * @return 按时间及 ID 倒序排列的历史。
     */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId AND id < :protectedMessageId
        ORDER BY createTime DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getLatestMessagePageBeforeId(
        sessionId: Long,
        protectedMessageId: Long,
        limit: Int,
    ): List<GroupChatMessage>

    /** 使用创建时间和消息 ID 组成的稳定游标向前读取一页群聊消息。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId
          AND (
              createTime < :beforeCreateTime
              OR (createTime = :beforeCreateTime AND id < :beforeMessageId)
          )
        ORDER BY createTime DESC, id DESC
        LIMIT :limit
        """
    )
    suspend fun getMessagePageBefore(
        sessionId: Long,
        beforeCreateTime: Long,
        beforeMessageId: Long,
        limit: Int,
    ): List<GroupChatMessage>

    /** 搜索定位后按稳定时间和 ID 向较新消息分页。 */
    @Query(
        """SELECT * FROM group_chat_messages WHERE sessionId = :sessionId
        AND (createTime > :time OR (createTime = :time AND id > :id))
        ORDER BY createTime, id LIMIT :limit"""
    )
    suspend fun getMessagePageAfter(
        sessionId: Long,
        time: Long,
        id: Long,
        limit: Int,
    ): List<GroupChatMessage>

    /** 读取指定消息边界之后的内容，供增量摘要使用。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId AND id > :messageId
        ORDER BY createTime ASC, id ASC
        """
    )
    suspend fun getMessagesAfterId(
        sessionId: Long,
        messageId: Long,
    ): List<GroupChatMessage>

    /** 统计摘要边界之后尚未覆盖的群聊消息数量。 */
    @Query(
        """
        SELECT COUNT(*) FROM group_chat_messages
        WHERE sessionId = :sessionId AND id > :messageId
        """
    )
    suspend fun getMessageCountAfterId(sessionId: Long, messageId: Long): Int

    /** 读取摘要边界之后按稳定顺序排列的最后一条群聊消息。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId AND id > :messageId
        ORDER BY createTime DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestMessageAfterId(
        sessionId: Long,
        messageId: Long,
    ): GroupChatMessage?

    /**
     * 读取摘要范围中最早的群聊消息，供 Raw 按预算选择连续前缀。
     *
     * @param sessionId 群聊会话 ID。
     * @param afterMessageId 旧摘要的覆盖边界，该消息本身不包含在结果中。
     * @param throughMessageId 本次可用范围的上界，包含该消息。
     * @param excludedMessageId 自动摘要保留的末条原文 ID；手动摘要传 null。
     * @param limit 查询条数上限，负数表示不限条数。
     * @return 按创建时间和 ID 正序排列的候选消息。
     */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId
          AND id > :afterMessageId
          AND id <= :throughMessageId
          AND (:excludedMessageId IS NULL OR id != :excludedMessageId)
        ORDER BY createTime ASC, id ASC
        LIMIT :limit
        """
    )
    suspend fun getSummaryMessageCandidates(
        sessionId: Long,
        afterMessageId: Long,
        throughMessageId: Long,
        excludedMessageId: Long?,
        limit: Int,
    ): List<GroupChatMessage>

    /** 根据主键读取单条群聊消息。 */
    @Query("SELECT * FROM group_chat_messages WHERE id = :id")
    suspend fun getMessageById(id: Long): GroupChatMessage?

    /** 读取会话最后一条消息。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId
        ORDER BY createTime DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestMessage(sessionId: Long): GroupChatMessage?

    /** 搜索窗口不含末尾消息时，只读取角色 ID 以判断能否重新生成。 */
    @Query("SELECT CASE WHEN source = 'Character' THEN speakerCharacterId END FROM group_chat_messages WHERE sessionId = :sessionId ORDER BY createTime DESC, id DESC LIMIT 1")
    suspend fun getLatestReplySpeakerId(sessionId: Long): Long?

    /** 读取会话最后一条用户消息，作为发言池的轮次边界。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId AND source = 'User'
        ORDER BY createTime DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestUserMessage(sessionId: Long): GroupChatMessage?

    /** 读取会话最后一条角色消息，供连续发言限制使用。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId AND source = 'Character'
        ORDER BY createTime DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestCharacterMessage(sessionId: Long): GroupChatMessage?

    /**
     * 判断指定群聊的完整历史中是否存在角色消息。
     *
     * @param sessionId 群聊会话 ID。
     * @return 存在至少一条角色消息时返回 true。
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM group_chat_messages
            WHERE sessionId = :sessionId AND source = 'Character'
        )
        """
    )
    suspend fun hasCharacterMessage(sessionId: Long): Boolean

    /** 读取会话最后一条非系统消息，供空输入触发生成时使用。 */
    @Query(
        """
        SELECT * FROM group_chat_messages
        WHERE sessionId = :sessionId AND source != 'System'
        ORDER BY createTime DESC, id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestNonSystemMessage(sessionId: Long): GroupChatMessage?

    /** 读取整个会话出现过的非空发言者 ID 集合。 */
    @Query(
        """
        SELECT DISTINCT speakerCharacterId FROM group_chat_messages
        WHERE sessionId = :sessionId
          AND speakerCharacterId IS NOT NULL
        """
    )
    suspend fun getSpeakerIds(sessionId: Long): List<Long>

    /** 读取稳定消息边界之后出现过的非空发言者 ID 集合。 */
    @Query(
        """
        SELECT DISTINCT speakerCharacterId FROM group_chat_messages
        WHERE sessionId = :sessionId
          AND speakerCharacterId IS NOT NULL
          AND (
              createTime > :afterCreateTime
              OR (createTime = :afterCreateTime AND id > :afterMessageId)
          )
        """
    )
    suspend fun getSpeakerIdsAfter(
        sessionId: Long,
        afterCreateTime: Long,
        afterMessageId: Long,
    ): List<Long>

    /** 统计会话消息数量。 */
    @Query("SELECT COUNT(*) FROM group_chat_messages WHERE sessionId = :sessionId")
    suspend fun getMessageCount(sessionId: Long): Int

    /** 原位更新消息正文。 */
    @Query("UPDATE group_chat_messages SET content = :content WHERE id = :id")
    suspend fun updateContent(id: Long, content: String)

    /** 删除单条消息。 */
    @Query("DELETE FROM group_chat_messages WHERE id = :id")
    suspend fun deleteById(id: Long)

    /** 从指定消息起截断会话历史，用于重新生成。 */
    @Query("DELETE FROM group_chat_messages WHERE sessionId = :sessionId AND id >= :messageId")
    suspend fun deleteFrom(sessionId: Long, messageId: Long)
}
