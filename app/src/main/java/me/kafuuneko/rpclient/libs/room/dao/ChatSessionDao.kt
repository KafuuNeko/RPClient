package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.MutableDao
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.model.ChatSessionOverview
import me.kafuuneko.rpclient.libs.room.model.MessageType

/** 单聊会话元数据访问接口；消息写入和世界书运行时状态不得在此处单独编排。 */
@Dao
interface ChatSessionDao : MutableDao<ChatSession> {
    /**
     * 原子更新 Agent 开关和设置版本，使旧运行持有的版本失效。
     *
     * @param id 单聊会话 ID。
     * @param enabled 是否启用 Agent。
     */
    @Query("UPDATE chat_sessions SET agentEnabled = :enabled WHERE id = :id")
    suspend fun updateAgentSettings(id: Long, enabled: Boolean)

    /**
     * 仅更新记忆开关，避免会话草稿覆盖其他字段。
     *
     * @param id 需要更新记忆设置的会话主键。
     * @param inherit 是否继承角色范围的记忆。
     * @param recall 是否启用普通回复的记忆召回。
     */
    @Query("UPDATE chat_sessions SET inheritCharacterMemory = :inherit, recallMemoryInNormalChat = :recall WHERE id = :id")
    suspend fun updateMemorySettings(id: Long, inherit: Boolean, recall: Boolean)

    /**
     * 获取所有会话。
     *
     * @return 按最近活跃时间倒序排列的会话列表。
     */
    @Query("SELECT * FROM chat_sessions ORDER BY latestTime DESC, id DESC")
    suspend fun getAllSessions(): List<ChatSession>

    /**
     * 一次读取首页所需的会话、最后一条普通消息和消息数。
     *
     * 只投影最后一条消息正文，避免首页按会话重复访问数据库。
     * 图片存在性独立返回，由展示层决定本地化预览。
     *
     * @param messageType 使用稳定编码绑定的消息类型，须与当前会话表对应。
     * @return 包含最新消息正文、图片存在性和消息数的会话概览。
     */
    @Query(
        """
        SELECT sessions.id,
               sessions.characterId,
               sessions.title,
               sessions.latestTime,
               (
                   SELECT messages.content
                   FROM chat_messages AS messages
                   WHERE messages.sessionId = sessions.id
                     AND messages.source != 'Summary'
                   ORDER BY messages.createTime DESC, messages.id DESC
                   LIMIT 1
               ) AS latestMessageContent,
               EXISTS (
                   SELECT 1 FROM message_images AS images
                   WHERE images.messageType = :messageType
                     AND images.messageId = (
                       SELECT messages.id FROM chat_messages AS messages
                       WHERE messages.sessionId = sessions.id
                         AND messages.source != 'Summary'
                       ORDER BY messages.createTime DESC, messages.id DESC
                       LIMIT 1
                     )
               ) AS latestMessageHasImages,
               (
                   SELECT COUNT(*)
                   FROM chat_messages AS messages
                   WHERE messages.sessionId = sessions.id
                     AND messages.source != 'Summary'
               ) AS messageCount
        FROM chat_sessions AS sessions
        ORDER BY sessions.latestTime DESC, sessions.id DESC
        """
    )
    suspend fun getSessionOverviews(messageType: MessageType): List<ChatSessionOverview>

    /**
     * 根据角色 id 获取该角色下的所有会话。
     *
     * @param characterId 角色 id。
     * @return 按最近活跃时间倒序排列的会话列表。
     */
    @Query("SELECT * FROM chat_sessions WHERE characterId = :characterId ORDER BY latestTime DESC, id DESC")
    suspend fun getSessionsByCharacterId(characterId: Long): List<ChatSession>

    /**
     * 根据会话 id 查询会话。
     *
     * @param id 会话 id。
     * @return 匹配的会话；如果不存在则返回 null。
     */
    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    suspend fun getSessionById(id: Long): ChatSession?

    /** 修改当前会话绑定的人设。 */
    @Query("UPDATE chat_sessions SET userPersonaId = :personaId WHERE id = :id")
    suspend fun selectPersona(id: Long, personaId: Long)

    /**
     * 修改会话标题。
     *
     * @param id 会话 id。
     * @param title 新标题。
     */
    @Query("UPDATE chat_sessions SET title = :title WHERE id = :id")
    suspend fun updateSessionTitle(id: Long, title: String)

    /**
     * 修改会话最近活跃时间。
     *
     * @param id 会话 id。
     * @param latestTime 最近活跃时间。
     */
    @Query("UPDATE chat_sessions SET latestTime = :latestTime WHERE id = :id")
    suspend fun updateSessionLatestTime(id: Long, latestTime: Long)

    /**
     * 修改当前会话启用的世界书条目集。
     *
     * @param id 会话 id。
     * @param lorebookEntrySet 世界书条目 id 集合字符串。
     */
    @Query("UPDATE chat_sessions SET lorebookEntrySet = :lorebookEntrySet WHERE id = :id")
    suspend fun updateSessionLorebookEntrySet(id: Long, lorebookEntrySet: String)

    /**
     * 修改用户笔记。
     *
     * @param id 会话 id。
     * @param userNote 新的用户笔记。
     */
    @Query("UPDATE chat_sessions SET userNote = :userNote WHERE id = :id")
    suspend fun updateSessionUserNote(id: Long, userNote: String)

    /**
     * 修改当前会话使用的用户名称。
     *
     * @param id 会话 id。
     * @param userName 新的用户名称。
     */
    @Query("UPDATE chat_sessions SET userName = :userName WHERE id = :id")
    suspend fun updateSessionUserName(id: Long, userName: String?)

    /**
     * 修改当前会话使用的用户描述。
     *
     * @param id 会话 id。
     * @param userDescription 新的用户描述。
     */
    @Query("UPDATE chat_sessions SET userDescription = :userDescription WHERE id = :id")
    suspend fun updateSessionUserDescription(id: Long, userDescription: String?)

    /**
     * 修改角色笔记。
     *
     * @param id 会话 id。
     * @param creatorNotes 新的角色笔记。
     */
    @Query("UPDATE chat_sessions SET creatorNotes = :creatorNotes WHERE id = :id")
    suspend fun updateSessionCreatorNotes(id: Long, creatorNotes: String?)

    /**
     * 更新世界书运行时状态。
     *
     * 该字段由 prompt 构建过程写入，用于下一轮请求判断 sticky/cooldown 是否仍然有效。
     */
    @Query("UPDATE chat_sessions SET worldInfoStateJson = :worldInfoStateJson WHERE id = :id")
    suspend fun updateSessionWorldInfoState(id: Long, worldInfoStateJson: String)

    /** 原子生成提交使用的会话元数据更新。 */
    @Query(
        """
        UPDATE chat_sessions
        SET latestTime = :latestTime, worldInfoStateJson = :worldInfoStateJson
        WHERE id = :id
        """
    )
    suspend fun updateGenerationMetadata(
        id: Long,
        latestTime: Long,
        worldInfoStateJson: String,
    )

    /** 仅暂停或恢复指定会话的自动总结。 */
    @Query("UPDATE chat_sessions SET autoSummaryPaused = :paused WHERE id = :id")
    suspend fun updateAutoSummaryPaused(id: Long, paused: Boolean)

    /**
     * 修改当前会话的角色卡示例对话注入开关。
     *
     * @param id 会话 ID。
     * @param enabled 是否允许注入角色卡示例对话。
     */
    @Query("UPDATE chat_sessions SET includeCharacterExamples = :enabled WHERE id = :id")
    suspend fun updateIncludeCharacterExamples(id: Long, enabled: Boolean)

    /**
     * 根据会话 id 删除会话。
     *
     * @param id 会话 id。
     */
    @Query("DELETE FROM chat_sessions WHERE id = :id")
    suspend fun deleteSessionById(id: Long)
}
