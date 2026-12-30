package me.kafuuneko.rpclient.libs.room.repository

import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.regex.hasRegexAccess
import androidx.room.withTransaction
import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.model.ChatSessionOverview
import me.kafuuneko.rpclient.libs.room.model.MessageImageInput
import me.kafuuneko.rpclient.libs.room.model.MessageImagePolicy
import me.kafuuneko.rpclient.libs.room.model.MessageKey
import me.kafuuneko.rpclient.libs.room.model.MessageType
import me.kafuuneko.rpclient.libs.room.model.MessageWithImages
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftCommit
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftConflictException
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftContext
import me.kafuuneko.rpclient.libs.room.model.SummaryDraftVersion
import me.kafuuneko.rpclient.libs.room.model.SummaryInputSnapshot
import me.kafuuneko.rpclient.libs.room.model.SummaryVersion
import me.kafuuneko.rpclient.libs.room.model.toSummaryVersion
import me.kafuuneko.rpclient.libs.room.model.withDependency
import me.kafuuneko.rpclient.utils.takeIfNotBlank

/**
 * 构建对话上下文时使用的总结快照及其后的普通消息。
 *
 * @property summary 当前生效的最新总结快照。
 * @property messagesAfterSummary 未被该总结覆盖的普通消息。
 * @property totalMessageCount 会话中的普通消息总数。
 */
data class ChatSummaryContext(
    val summary: ChatMessage?,
    val messagesAfterSummary: List<ChatMessage>,
    val totalMessageCount: Int
)

/**
 * 单次总结请求使用的已有总结、待总结消息和写回目标。
 *
 * @property existingSummary 本次请求继承的上一条总结内容。
 * @property messages 本次实际需要重新总结或增量总结的普通消息。
 * @property summaryToUpdate 重新总结时限制重做覆盖范围的当前快照；手动草稿不直接写回。
 * @property draftBase 本次生成继承的内存记忆与依赖，自动摘要不使用。
 * @property hasMoreCandidateMessages 当前窗口之后是否还有可继续扩展的候选消息。
 */
data class ChatSummaryGenerationContext(
    val existingSummary: String,
    val messages: List<ChatMessage>,
    val summaryToUpdate: ChatMessage?,
    val hasMoreCandidateMessages: Boolean = false,
    val draftBase: SummaryDraftVersion? = null,
)

/**
 * 普通生成请求使用的摘要与最近历史窗口。
 *
 * @property summary 当前请求实际使用的摘要内容。
 * @property messages 按创建时间正序排列、包含正文及有序附件的最近历史消息快照。
 * @property totalMessageCount 排除待替换消息后的完整普通消息总数。
 */
data class ChatPromptHistoryContext(
    val summary: String,
    val messages: List<MessageWithImages>,
    val totalMessageCount: Int
)

/**
 * 单聊页面按时间倒序查询后恢复为展示正序的一页消息。
 *
 * @property messages 当前页按创建时间正序排列的普通消息。
 * @property canLoadOlderMessages 当前页之前是否仍有更早的普通消息。
 * @property totalMessageCount 当前会话普通消息总数。
 */
data class ChatMessagePage(
    val messages: List<ChatMessage>,
    val canLoadOlderMessages: Boolean,
    val totalMessageCount: Int,
    /** 与本页正文在同一事务读取的有序附件。 */
    val messageImages: List<MessageWithImages> = emptyList(),
    /** 搜索窗口后方仍有较新消息。 */
    val canLoadNewerMessages: Boolean = false,
    val newerMessageCount: Int = 0
)

/**
 * 单聊页面使用的最近消息窗口及其会话级能力元数据。
 *
 * @property page 当前展示的最近消息窗口。
 * @property hasCharacterMessage 完整会话历史中是否存在角色消息。
 * @property summary 当前会话摘要正文。
 * @property canResummarize 当前摘要已经覆盖最新普通消息，允许重新摘要。
 */
data class ChatPageData(
    val page: ChatMessagePage,
    val hasCharacterMessage: Boolean,
    val canRegenerateLatestReply: Boolean = hasCharacterMessage,
    val summary: String,
    val canResummarize: Boolean,
    val summaryVersion: SummaryVersion,
    val latestMessageId: Long,
)

/**
 * 单聊会话、消息和摘要的事务仓库。
 *
 * 编辑或删除普通消息时会同步清理覆盖该消息的摘要；创建消息和分支时负责维护
 * 会话活跃时间、摘要边界与世界书运行时状态的一致性。
 */
class ChatRepository(
    private val mAppDatabase: AppDatabase,
    private val mGson: Gson,
    private val mImages: MessageImageRepository,
    private val mPersonas: UserPersonaRepository,
    private val mMemory: MemoryRepository,
    private val mScenes: SceneStateRepository,
) {
    private val mChatSessionDao = mAppDatabase.getChatSessionDao()
    private val mChatMessageDao = mAppDatabase.getChatMessageDao()
    private val mCharacterDao = mAppDatabase.getCharacterDao()

    /**
     * 修改会话人设，保留独立覆盖。
     * @param id 目标单聊 ID。
     * @param personaId 目标人设或跟随默认的绑定值。
     */
    suspend fun selectPersona(id: Long, personaId: Long) = mAppDatabase.withTransaction {
        mPersonas.chatPersona(personaId)
        mChatSessionDao.selectPersona(id, personaId)
    }

    /**
     * 在同一事务内替换旧提问并保存用户消息，图片处理须在事务前完成。
     * @param sessionId 接收消息的会话主键。
     * @param content 经用户输入正则处理的正文。
     * @param images 已完成处理并按展示顺序排列的附件。
     * @return 已提交的消息及其有序附件。
     */
    suspend fun createUserMessageWithImages(
        sessionId: Long,
        content: String,
        images: List<MessageImageInput.Prepared>,
    ): MessageWithImages {
        require(images.size <= MessageImagePolicy.MAX_IMAGES_PER_MESSAGE) { "A message can contain at most four images" }
        require(content.isNotBlank() || images.isNotEmpty()) { "A message cannot have empty content and no images" }
        return mImages.mutate(images.map { it.value }) {
            // 只有正文、图片和消息关系全部成功提交后，旧任务才会丧失恢复资格。
            mAppDatabase.getAgentRunDao()
                .replaceWaitingForUserMessage(ConversationRef.Single(sessionId))
            val now = System.currentTimeMillis()
            val id = mChatMessageDao.insertOrReplace(
                data = ChatMessage(
                    sessionId = sessionId,
                    createTime = now,
                    source = ChatMessage.Source.User,
                    content = content,
                ),
            )
            mChatSessionDao.updateSessionLatestTime(sessionId, now)
            val key = MessageKey(MessageType.Single, id)
            mImages.replaceInTransaction(this, key, sessionId, images)
            mImages.getMessages(listOf(key)).single()
        }
    }

    /**
     * 在附件事务内撤销受影响的摘要、记忆和等待任务，并读取剩余摘要。
     *
     * @param id 已修改图片说明的消息 ID。
     * @return 当前会话的新摘要基线及最新普通消息边界。
     */
    internal suspend fun invalidateCaptionEdit(id: Long): CaptionEditSummary {
        val message = requireNotNull(mChatMessageDao.getMessageById(id))
        updateMessageContentInternal(id = id, content = message.content, imagesChanged = true)
        return CaptionEditSummary(
            conversation = ConversationRef.Single(message.sessionId),
            saved = mChatMessageDao.getLatestSummaryBySessionId(message.sessionId)
                .toSummaryVersion(),
            latestMessageId = mChatMessageDao.getLatestMessageBySessionId(message.sessionId)?.id
                ?: 0L,
        )
    }

    /** 原子编辑普通消息的图文；附件移除和顺序变化与正文使用同一摘要失效边界。 */
    suspend fun editMessageWithImages(
        sessionId: Long,
        messageId: Long,
        content: String,
        images: List<MessageImageInput>,
    ): MessageWithImages {
        require(content.isNotBlank() || images.isNotEmpty()) { "A message cannot have empty content and no images" }
        // 附件顺序属于生成输入，变化时沿用正文编辑的失效边界。
        val prepared = images.filterIsInstance<MessageImageInput.Prepared>().map { it.value }
        return mImages.mutate(prepared) {
            val key = MessageKey(MessageType.Single, messageId)
            val imagesChanged = mImages.replaceInTransaction(this, key, sessionId, images)
            updateMessageContentInternal(messageId, content, imagesChanged)
            mImages.getMessages(listOf(key)).single()
        }
    }

    /** 读取调用方选定消息的正文及附件快照，保留传入的分页顺序。 */
    suspend fun getMessagesWithImages(messageIds: List<Long>): List<MessageWithImages> =
        mImages.getMessages(messageIds.map { MessageKey(MessageType.Single, it) })

    /**
     * 获取所有会话。
     *
     * @return 按最近活跃时间倒序排列的会话列表。
     */
    suspend fun getAllSessions(): List<ChatSession> {
        return mChatSessionDao.getAllSessions()
    }

    /** 一次读取首页单聊列表需要的轻量会话概览。 */
    suspend fun getSessionOverviews(): List<ChatSessionOverview> {
        return mChatSessionDao.getSessionOverviews(MessageType.Single)
    }

    /**
     * 根据角色 id 获取该角色下的所有会话。
     *
     * @param characterId 角色 id。
     * @return 按最近活跃时间倒序排列的会话列表。
     */
    suspend fun getSessionsByCharacterId(characterId: Long): List<ChatSession> {
        return mChatSessionDao.getSessionsByCharacterId(characterId)
    }

    /**
     * 根据会话 id 获取会话详情。
     *
     * @param id 会话 id。
     * @return 匹配的会话；如果不存在则返回 null。
     */
    suspend fun getSessionById(id: Long): ChatSession? {
        return mChatSessionDao.getSessionById(id)
    }

    /**
     * 保存会话。
     *
     * 当 id 为 0 时创建新会话；否则更新已有会话。
     *
     * @param session 要保存的会话。
     * @return 保存后的会话 id。
     */
    suspend fun saveSession(session: ChatSession): Long = mAppDatabase.withTransaction {
        // 新会话固定显示身份，已有会话在同一事务内先核对旧绑定。
        val normalized = session.withNormalizedCreatorNotes()
        val persona = mPersonas.chatPersona(session.userPersonaId)
        if (session.id == 0L) {
            mChatSessionDao.insertOrReplace(
                normalized.copy(
                    userName = session.userName?.takeIf(
                        String::isNotEmpty
                    ) ?: persona.name
                )
            )
        } else {
            val current = requireNotNull(mChatSessionDao.getSessionById(session.id))
            mChatSessionDao.update(
                normalized.copy(
                    enabledRegexGroupIds = current.enabledRegexGroupIds,
                    inheritCharacterMemory = current.inheritCharacterMemory,
                    autoRecallMemory = current.autoRecallMemory,
                    agentEnabled = current.agentEnabled,
                )
            )
            session.id
        }
    }

    /**
     * 创建新的聊天会话，同时附带开场白消息。
     *
     * @param includeCharacterExamples 是否允许注入角色卡示例对话，默认开启。
     */
    suspend fun createSessionWithFirstMessage(
        characterId: Long,
        title: String,
        userNote: String,
        userName: String? = null,
        userDescription: String? = null,
        lorebookEntryIds: List<Long>,
        firstMessageContent: String?,
        creatorNotes: String? = null,
        createTime: Long = System.currentTimeMillis(),
        includeCharacterExamples: Boolean = true,
        userPersonaId: Long? = null,
    ): Long {
        // 会话配置与开场白必须原子写入，避免创建失败后留下不完整会话。
        return mAppDatabase.withTransaction {
            val persona = userPersonaId?.let { mPersonas.chatPersona(it) } ?: mPersonas.active()
            val sessionId = mChatSessionDao.insertOrReplace(
                data = ChatSession(
                    characterId = characterId,
                    createTime = createTime,
                    latestTime = createTime,
                    lorebookEntrySet = lorebookEntryIds.toLorebookEntrySetJson(),
                    title = title,
                    userNote = userNote,
                    userName = userName?.takeIf(String::isNotEmpty) ?: persona.name,
                    userDescription = userDescription,
                    userPersonaId = userPersonaId ?: persona.id,
                    creatorNotes = creatorNotes,
                    includeCharacterExamples = includeCharacterExamples,
                    autoRecallMemory = AppModel.defaultAutoRecallMemory,
                    agentEnabled = AppModel.defaultAgentEnabled,
                ),
            )
            // 未选中开场白时只创建会话，不补写空的角色消息。
            firstMessageContent?.takeIf { text -> text.isNotBlank() }?.let { text ->
                mChatMessageDao.insertOrReplace(
                    data = ChatMessage(
                        sessionId = sessionId,
                        createTime = createTime,
                        source = ChatMessage.Source.Char,
                        content = text,
                    ),
                )
            }
            sessionId
        }
    }

    /**
     * 创建新的聊天会话。
     *
     * 世界书条目通过 id 列表传入，由仓库统一序列化为持久化字段。
     *
     * @param includeCharacterExamples 是否允许注入角色卡示例对话，默认开启。
     */
    suspend fun createSession(
        characterId: Long,
        title: String,
        userNote: String,
        userName: String? = null,
        userDescription: String? = null,
        lorebookEntryIds: List<Long>,
        creatorNotes: String? = null,
        createTime: Long = System.currentTimeMillis(),
        includeCharacterExamples: Boolean = true,
        userPersonaId: Long? = null,
    ): Long {
        return createSessionWithFirstMessage(
            characterId = characterId,
            title = title,
            userNote = userNote,
            userName = userName,
            userDescription = userDescription,
            lorebookEntryIds = lorebookEntryIds,
            firstMessageContent = null,
            creatorNotes = creatorNotes.takeIfNotBlank(),
            createTime = createTime,
            includeCharacterExamples = includeCharacterExamples,
            userPersonaId = userPersonaId,
        )
    }

    /**
     * 从已有会话复制一段消息前缀，创建一个新的独立会话作为分支。
     *
     * 处理步骤：
     * - 加载源会话元数据与消息列表；
     * - 截取至指定消息截止的连续前缀；
     * - 提取指定消息位置有效的最新总结快照；
     * - 插入新的分支会话记录（重置时序状态为 `{}`）；
     * - 批量深拷贝历史消息并维护 ID 映射关系；
     * - 若存在有效总结快照，将其覆盖边界 ID 映射至新会话对应消息并插入。
     */
    suspend fun createBranchSession(
        sourceSessionId: Long,
        throughMessageId: Long,
        title: String,
        createTime: Long = System.currentTimeMillis(),
    ): Long {
        return mImages.mutate {
            // 加载源会话与截断消息
            val sourceSession = mChatSessionDao.getSessionById(sourceSessionId) ?: return@mutate 0L
            val sourceMessages = mChatMessageDao.getMessagesBySessionId(sourceSessionId)
            val branchMessages =
                sourceMessages.takeWhileInclusive { message -> message.id != throughMessageId }
            if (branchMessages.none { message -> message.id == throughMessageId }) return@mutate 0L
            val sourceSummary =
                mChatMessageDao.getLatestSummaryAtOrBefore(sourceSessionId, throughMessageId)

            // 插入新的分支会话记录
            val branchSessionId = mChatSessionDao.insertOrReplace(
                data = sourceSession.copy(
                    id = 0L,
                    userName = mPersonas.resolve(sourceSession).name,
                    createTime = createTime,
                    latestTime = createTime,
                    title = title,
                    worldInfoStateJson = "{}",
                ).withNormalizedCreatorNotes(),
            )
            // 末条历史止于分支创建时刻，防止长分支把随后发送的新消息挤出最近窗口。
            val firstTime = createTime - branchMessages.lastIndex
            val copiedMessages = branchMessages.mapIndexed { index, message ->
                message.copy(
                    id = 0L,
                    sessionId = branchSessionId,
                    createTime = firstTime + index,
                    coveredMessageId = null,
                )
            }
            val insertedMessageIds = if (copiedMessages.isNotEmpty()) {
                mChatMessageDao.insertOrReplaceAll(copiedMessages)
            } else {
                emptyList()
            }
            val copiedIdBySourceId = branchMessages.map { it.id }.zip(insertedMessageIds).toMap()
            mImages.copyInTransaction(
                mutation = this,
                type = MessageType.Single,
                idMap = copiedIdBySourceId,
                targetSessionId = branchSessionId,
            )
            // 摘要有独立的创建 ID，不能拿它作为正文分支的楼层上限。
            val copiedSummaryIds = if (sourceSummary != null) {
                val copiedBoundaryId = sourceSummary.coveredMessageId
                    ?.takeIf { id -> id != 0L }
                    ?.let(copiedIdBySourceId::get)
                    ?: 0L
                val copiedSummaryId = mChatMessageDao.insertOrReplace(
                    data = sourceSummary.copy(
                        id = 0L,
                        sessionId = branchSessionId,
                        createTime = createTime,
                        coveredMessageId = copiedBoundaryId,
                    ),
                )
                mapOf(sourceSummary.id to copiedSummaryId)
            } else emptyMap()
            mMemory.copyBranch(
                source = MemoryTarget.Chat(sourceSessionId),
                target = MemoryTarget.Chat(branchSessionId),
                messages = copiedIdBySourceId,
                summaries = copiedSummaryIds,
            )
            mScenes.copyBranch(
                ConversationRef.Single(sourceSessionId),
                ConversationRef.Single(branchSessionId),
                copiedIdBySourceId
            )
            branchSessionId
        }
    }

    /**
     * 更新已有会话。
     *
     * @param session 要更新的会话。
     */
    suspend fun updateSession(session: ChatSession) = mAppDatabase.withTransaction {
        mPersonas.chatPersona(session.userPersonaId)
        val current = requireNotNull(mChatSessionDao.getSessionById(session.id))
        mChatSessionDao.update(
            session.withNormalizedCreatorNotes().copy(
                enabledRegexGroupIds = current.enabledRegexGroupIds,
                inheritCharacterMemory = current.inheritCharacterMemory,
                autoRecallMemory = current.autoRecallMemory,
                agentEnabled = current.agentEnabled,
            )
        )
    }

    /**
     * 在同一事务中提交设置表单与有变化的摘要，保留表单范围外的最新会话字段。
     * @param sessionId 单聊会话 ID。
     * @param summary 当前选中的摘要草稿及并发基线；null 表示保留数据库中的最新摘要。
     * @param edit 将表单字段应用到事务内读取的最新会话。
     */
    suspend fun saveSettings(
        sessionId: Long,
        summary: SummaryDraftCommit?,
        edit: (ChatSession) -> ChatSession,
    ) = mAppDatabase.withTransaction {
        val session =
            checkNotNull(mChatSessionDao.getSessionById(sessionId)) { "Chat does not exist" }
        val edited = edit(session)
        if (edited != session) updateSession(edited)
        if (summary != null) saveSummaryDraft(sessionId, summary)
    }

    /**
     * 只读校验当前草稿及生成依赖，生成完成与显式保存时复用同一规则。
     * @param sessionId 单聊会话 ID。
     * @param draft 当前记忆、已保存基线及生成依赖。
     * @throws SummaryDraftConflictException 已保存摘要或生成输入发生变化。
     */
    suspend fun validateSummaryDraft(sessionId: Long, draft: SummaryDraftCommit) =
        mAppDatabase.withTransaction {
            val latest = mChatMessageDao.getLatestSummaryBySessionId(sessionId).toSummaryVersion()
            if (latest != draft.baseline) throw SummaryDraftConflictException()
            // 来源摘要与原始图文都需仍然有效，增量草稿不能绕过前一轮输入校验。
            val versions = draft.versions
            for (source in versions.flatMap { it.sources }.distinct()) {
                val stored = source.id?.let { mChatMessageDao.getMessageById(it) }
                if (stored?.sessionId != sessionId || stored.source != ChatMessage.Source.Summary ||
                    stored.toSummaryVersion() != source
                ) throw SummaryDraftConflictException()
            }
            val expected = versions.mapNotNull { it.inputSnapshot }
                .reduceOrNull { combined, snapshot -> combined.withDependency(snapshot) }
            expected?.let {
                val current = getSummaryInputSnapshot(
                    sessionId = sessionId,
                    messageIds = expected.messages.map { it.key.messageId },
                )
                if (current != expected) throw SummaryDraftConflictException()
            }
        }

    /** 在设置事务内校验整批历史，按顺序追加，最终选中的记忆最后生效。 */
    private suspend fun saveSummaryDraft(sessionId: Long, draft: SummaryDraftCommit) {
        validateSummaryDraft(sessionId, draft)
        var changed = false
        var latest = mChatMessageDao.getLatestSummaryBySessionId(sessionId).toSummaryVersion()
        // 所有版本共用外层事务，任一覆盖位置失效都会回滚整批及其他设置。
        for (version in draft.versions) {
            val summary = version.summary
            if (latest.hasSameMemory(summary)) continue
            val boundary = summary.normalizedBoundary()
            if (boundary != 0L) {
                val message = mChatMessageDao.getMessageById(boundary)
                require(message?.sessionId == sessionId && message.source != ChatMessage.Source.Summary) {
                    "Summary boundary must reference a regular message in the same session"
                }
            }
            mChatMessageDao.insertOrReplace(
                data = ChatMessage(
                    sessionId = sessionId,
                    createTime = System.currentTimeMillis(),
                    source = ChatMessage.Source.Summary,
                    content = summary.content.trim(),
                    coveredMessageId = boundary,
                )
            )
            latest = summary
            changed = true
        }
        // 全部版本与当前摘要相同时，原提问的上下文仍然有效。
        if (changed) mAppDatabase.getAgentRunDao()
            .invalidateWaitingForHistoryChange(ConversationRef.Single(sessionId))
    }

    /**
     * 只读取上一份已保存摘要，设置页恢复草稿时不改变数据库。
     * @param sessionId 单聊会话 ID。
     * @param beforeSummaryId 当前历史游标，只读取此快照之前的摘要。
     * @return 上一份摘要，不存在时返回 null。
     */
    suspend fun getPreviousSummary(sessionId: Long, beforeSummaryId: Long): SummaryVersion? =
        mChatMessageDao.getPreviousSummaryBeforeId(sessionId, beforeSummaryId)?.toSummaryVersion()

    /**
     * 修改会话标题。
     *
     * @param id 会话 id。
     * @param title 新标题。
     */
    suspend fun updateSessionTitle(id: Long, title: String) {
        mChatSessionDao.updateSessionTitle(id, title)
    }

    /**
     * 修改会话最近活跃时间。
     *
     * @param id 会话 id。
     * @param latestTime 最近活跃时间。
     */
    suspend fun updateSessionLatestTime(id: Long, latestTime: Long = System.currentTimeMillis()) {
        mChatSessionDao.updateSessionLatestTime(id, latestTime)
    }

    /**
     * 修改当前会话启用的世界书条目集。
     *
     * @param id 会话 id。
     * @param lorebookEntrySet 世界书条目 id 集合字符串。
     */
    suspend fun updateSessionLorebookEntrySet(id: Long, lorebookEntrySet: String) {
        mChatSessionDao.updateSessionLorebookEntrySet(id, lorebookEntrySet)
    }

    /**
     * 获取指定会话启用的世界书条目 id 列表。
     */
    suspend fun getSessionLorebookEntryIds(id: Long): List<Long>? {
        val session = mChatSessionDao.getSessionById(id) ?: return null
        return getSessionLorebookEntryIds(session)
    }

    /**
     * 获取指定会话启用的世界书条目 id 列表。
     */
    fun getSessionLorebookEntryIds(session: ChatSession): List<Long> {
        return session.lorebookEntrySet.toLorebookEntryIds()
    }

    /**
     * 设置指定会话启用的世界书条目 id 列表。
     */
    suspend fun updateSessionLorebookEntryIds(id: Long, lorebookEntryIds: List<Long>) {
        mChatSessionDao.updateSessionLorebookEntrySet(id, lorebookEntryIds.toLorebookEntrySetJson())
    }

    /**
     * 修改用户笔记。
     *
     * @param id 会话 id。
     * @param userNote 新的用户笔记。
     */
    suspend fun updateSessionUserNote(id: Long, userNote: String) {
        mChatSessionDao.updateSessionUserNote(id, userNote)
    }

    /**
     * 修改当前会话使用的用户名称。
     *
     * @param id 会话 id。
     * @param userName 新的用户名称。
     */
    suspend fun updateSessionUserName(id: Long, userName: String?) {
        mChatSessionDao.updateSessionUserName(id, userName)
    }

    /**
     * 修改当前会话使用的用户描述。
     *
     * @param id 会话 id。
     * @param userDescription 新的用户描述。
     */
    suspend fun updateSessionUserDescription(id: Long, userDescription: String?) {
        mChatSessionDao.updateSessionUserDescription(id, userDescription)
    }

    /**
     * 获取指定会话实际生效的角色备注。
     *
     * 如果会话没有覆盖值，则回退到关联角色的 creatorNotes。
     */
    suspend fun getSessionCreatorNotes(id: Long): String? {
        val session = mChatSessionDao.getSessionById(id) ?: return null
        return getSessionCreatorNotes(session)
    }

    /**
     * 获取指定会话实际生效的角色备注。
     *
     * 如果会话没有覆盖值，则回退到关联角色的 creatorNotes。
     */
    suspend fun getSessionCreatorNotes(session: ChatSession): String {
        return session.creatorNotes.takeIfNotBlank()
            ?: mCharacterDao.getCharacterById(session.characterId)?.creatorNotes.orEmpty()
    }

    /**
     * 设置当前会话的角色备注覆盖值。
     *
     * 传入 null 或空白字符串会清空覆盖值，后续读取时继承 Character.creatorNotes。
     */
    suspend fun updateSessionCreatorNotes(id: Long, creatorNotes: String?) {
        mChatSessionDao.updateSessionCreatorNotes(id, creatorNotes.takeIfNotBlank())
    }

    /**
     * 保存世界书 sticky/cooldown 等运行时状态。
     *
     * 只由 prompt 构建流程调用，避免 UI 层误把它当作用户设置。
     */
    suspend fun updateSessionWorldInfoState(id: Long, worldInfoStateJson: String) {
        mChatSessionDao.updateSessionWorldInfoState(id, worldInfoStateJson)
    }

    /** 暂停或恢复当前单聊的自动总结。 */
    suspend fun updateAutoSummaryPaused(id: Long, paused: Boolean) {
        mChatSessionDao.updateAutoSummaryPaused(id, paused)
    }

    /**
     * 保存当前会话的角色卡示例对话注入开关。
     *
     * @param id 会话 ID。
     * @param enabled 是否允许注入角色卡示例对话。
     */
    suspend fun updateIncludeCharacterExamples(id: Long, enabled: Boolean) {
        mChatSessionDao.updateIncludeCharacterExamples(id, enabled)
    }

    /**
     * 删除会话。
     *
     * @param id 会话 id。
     */
    suspend fun deleteSession(id: Long) {
        mImages.mutate {
            mImages.deleteInTransaction(
                mutation = this,
                type = MessageType.Single,
                ids = mChatMessageDao.getMessageIdsBySessionId(id),
            )
            mMemory.conversationDeleted(MemoryTarget.Chat(id))
            mChatMessageDao.deleteMessagesBySessionId(id)
            mChatSessionDao.deleteSessionById(id)
        }
    }

    /**
     * 获取指定会话下的全部聊天消息。
     *
     * @param sessionId 会话 id。
     * @return 按创建时间正序排列的消息列表。
     */
    suspend fun getAllChatMessagesBySessionId(sessionId: Long): List<ChatMessage> {
        return mChatMessageDao.getMessagesBySessionId(sessionId)
    }

    /**
     * 获取指定会话下的全部消息。
     *
     * @param sessionId 会话 id。
     * @return 按创建时间正序排列的消息列表。
     */
    suspend fun getMessagesBySessionId(sessionId: Long): List<ChatMessage> {
        return mChatMessageDao.getMessagesBySessionId(sessionId)
    }

    /** 直接读取锚点前后有限窗口，历史定位不遍历最新页到目标之间的消息。 */
    private suspend fun messageWindow(
        sessionId: Long,
        messageId: Long,
        pageSize: Int,
        olderWindowSize: Int?,
    ): ChatMessagePage? {
        val anchor = mChatMessageDao.getMessageById(messageId)
            ?.takeIf { it.sessionId == sessionId && it.source != ChatMessage.Source.Summary }
            ?: return null
        val olderLimit = olderWindowSize?.coerceIn(minimumValue = 0, maximumValue = pageSize)
            ?: (pageSize / 2).coerceAtLeast(minimumValue = 1)
        val newerLimit =
            if (olderWindowSize == null) olderLimit else (pageSize - olderLimit - 1).coerceAtLeast(0)
        // 各多取一条判断两端是否可继续，不牺牲同时间消息的稳定顺序。
        val older = mChatMessageDao.getMessagePageBeforeBySessionId(
            sessionId = sessionId,
            beforeCreateTime = anchor.createTime,
            beforeMessageId = anchor.id,
            limit = olderLimit + 1,
        )
        val newer = mChatMessageDao.getMessagePageBySessionId(
            sessionId,
            anchor.createTime,
            anchor.id,
            newerLimit + 1
        )
        val messages = older.take(olderLimit).asReversed() + anchor + newer.take(newerLimit)
        return ChatMessagePage(
            messages = messages,
            canLoadOlderMessages = older.size > olderLimit,
            totalMessageCount = mChatMessageDao.getMessageCountBySessionId(sessionId),
            messageImages = getMessagesWithImages(messages.map { it.id }),
            canLoadNewerMessages = newer.size > newerLimit,
            newerMessageCount = mChatMessageDao.countAfter(
                sessionId,
                messages.last().createTime,
                messages.last().id
            ),
        )
    }

    /** 从当前窗口尾部向较新消息继续浏览，消息与附件共享读取事务。 */
    suspend fun getMessagePageAfter(
        sessionId: Long,
        afterMessageId: Long,
        pageSize: Int
    ): ChatMessagePage? = mAppDatabase.withTransaction {
        val anchor = mChatMessageDao.getMessageById(afterMessageId)
            ?.takeIf { message -> message.sessionId == sessionId } ?: return@withTransaction null
        val rows = mChatMessageDao.getMessagePageBySessionId(
            sessionId,
            anchor.createTime,
            anchor.id,
            pageSize + 1
        )
        val messages = rows.take(pageSize)
        ChatMessagePage(
            messages = messages,
            canLoadOlderMessages = true,
            totalMessageCount = mChatMessageDao.getMessageCountBySessionId(sessionId),
            messageImages = getMessagesWithImages(messages.map { message -> message.id }),
            canLoadNewerMessages = rows.size > pageSize,
            newerMessageCount = messages.lastOrNull()?.let { message ->
                mChatMessageDao.countAfter(
                    sessionId = sessionId,
                    time = message.createTime,
                    id = message.id,
                )
            } ?: 0,
        )
    }

    /**
     * 获取会话末尾的一页普通消息。
     *
     * 多取一条只用于判断是否存在更早历史，不会暴露给页面。
     *
     * @param sessionId 会话 ID。
     * @param pageSize 页面实际接收的最大消息数量。
     * @return 最近消息窗口及完整会话的角色消息能力。
     */
    suspend fun getChatPageData(
        sessionId: Long,
        pageSize: Int,
        anchorMessageId: Long? = null,
        olderWindowSize: Int? = null,
    ): ChatPageData {
        require(pageSize > 0) { "pageSize must be positive" }
        return mAppDatabase.withTransaction {
            // 消息窗口与会话级能力必须来自同一快照，避免页面出现短暂矛盾状态
            val anchored = anchorMessageId?.let { id ->
                messageWindow(
                    sessionId,
                    id,
                    pageSize,
                    olderWindowSize
                )
            }
            val rows = if (anchored == null) mChatMessageDao.getLatestMessagePageBySessionId(
                sessionId = sessionId,
                limit = pageSize + 1,
            ) else emptyList()
            val summary = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
            // 搜索定位可能只显示历史窗口，摘要与重生成能力仍以会话末尾为准。
            val latestMessage = if (anchored == null) rows.firstOrNull()
            else mChatMessageDao.getLatestMessageBySessionId(sessionId)
            val latestMessageId = latestMessage?.id
            val totalMessageCount =
                anchored?.totalMessageCount ?: mChatMessageDao.getMessageCountBySessionId(sessionId)
            val page = anchored ?: rows.toChatMessagePage(
                pageSize = pageSize,
                totalMessageCount = totalMessageCount,
            )
            ChatPageData(
                page = page,
                hasCharacterMessage = mChatMessageDao.hasCharacterMessageBySessionId(sessionId),
                canRegenerateLatestReply = latestMessage?.source == ChatMessage.Source.Char
                    && totalMessageCount > 1,
                summary = summary?.content.orEmpty(),
                canResummarize = summary.coversLatestMessage(latestMessageId),
                summaryVersion = summary.toSummaryVersion(),
                latestMessageId = latestMessageId ?: 0L,
            )
        }
    }

    /**
     * 获取稳定游标之前的一页普通消息。
     *
     * @param sessionId 会话 ID。
     * @param beforeCreateTime 当前最早已加载消息的创建时间。
     * @param beforeMessageId 当前最早已加载消息的 ID。
     * @param pageSize 页面实际接收的最大消息数量。
     * @return 更早消息页及会话总消息数。
     */
    suspend fun getMessagePageBefore(
        sessionId: Long,
        beforeCreateTime: Long,
        beforeMessageId: Long,
        pageSize: Int,
    ): ChatMessagePage {
        require(pageSize > 0) { "pageSize must be positive" }
        return mAppDatabase.withTransaction {
            val rows = mChatMessageDao.getMessagePageBeforeBySessionId(
                sessionId = sessionId,
                beforeCreateTime = beforeCreateTime,
                beforeMessageId = beforeMessageId,
                limit = pageSize + 1,
            )
            rows.toChatMessagePage(
                pageSize = pageSize,
                totalMessageCount = mChatMessageDao.getMessageCountBySessionId(sessionId),
            )
        }
    }

    /**
     * 获取会话当前生效的最新总结快照。
     *
     * @param sessionId 会话 id。
     * @return 最新总结快照；不存在时返回 null。
     */
    suspend fun getLatestSummary(sessionId: Long): ChatMessage? {
        return mChatMessageDao.getLatestSummaryBySessionId(sessionId)
    }

    /**
     * 获取在指定普通消息位置仍然有效的最新总结快照。
     *
     * @param sessionId 会话 id。
     * @param messageId 分支或回溯位置的普通消息 id。
     * @return 覆盖边界不晚于指定消息的最新总结快照；不存在时返回 null。
     */
    suspend fun getLatestSummaryAtOrBefore(sessionId: Long, messageId: Long): ChatMessage? {
        return mChatMessageDao.getLatestSummaryAtOrBefore(sessionId, messageId)
    }

    /**
     * 获取最新总结之后尚未被覆盖的普通消息。
     *
     * @param sessionId 会话 id。
     * @return 按时间正序排列的普通消息。
     */
    suspend fun getMessagesAfterLatestSummary(sessionId: Long): List<ChatMessage> {
        return getSummaryContext(sessionId).messagesAfterSummary
    }

    /**
     * 统计最新总结之后尚未覆盖的普通消息。
     *
     * @param sessionId 会话 ID。
     * @return 未被最新总结覆盖的普通消息数量。
     */
    suspend fun getUnsummarizedMessageCount(sessionId: Long): Int {
        return mAppDatabase.withTransaction {
            val summary = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
            mChatMessageDao.getMessageCountAfterId(
                sessionId = sessionId,
                coveredMessageId = summary?.coveredMessageId ?: 0L,
            )
        }
    }

    /**
     * 在同一事务中读取最新总结及其后的普通消息，避免两次查询间快照发生变化。
     *
     * @param sessionId 会话 id。
     * @return 当前总结上下文。
     */
    suspend fun getSummaryContext(sessionId: Long): ChatSummaryContext {
        return mAppDatabase.withTransaction {
            val summary = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
            ChatSummaryContext(
                summary = summary,
                messagesAfterSummary = mChatMessageDao.getMessagesAfterId(
                    sessionId = sessionId,
                    coveredMessageId = summary?.coveredMessageId ?: 0L,
                ),
                totalMessageCount = mChatMessageDao.getMessageCountBySessionId(sessionId),
            )
        }
    }

    /**
     * 在同一事务中读取普通生成所需的摘要、最近历史窗口和完整消息总数。
     *
     * [maxHistoryMessages] 为 0 时保持原有无限制行为。重生成排除的消息如果恰好是
     * 最新摘要边界，则回退到上一份摘要，并在回退范围内继续应用相同的历史窗口限制。
     *
     * @param sessionId 会话 ID。
     * @param excludedMessageId 重生成时不应进入 Prompt 的待替换消息 ID。
     * @param maxHistoryMessages 最多读取的最近历史消息数；0 表示不限制。
     * @param keepLatestMessage 续写或回复待回答消息时，保留已被摘要覆盖的末条原文；替换回复时自动保留前一条。
     * @param summaryOverride 回复前校验候选摘要时使用的临时记忆与覆盖边界；为空时读取数据库最新摘要。
     * @return 普通生成使用的历史上下文。
     */
    suspend fun getPromptHistoryContext(
        sessionId: Long,
        excludedMessageId: Long?,
        maxHistoryMessages: Int,
        keepLatestMessage: Boolean = false,
        summaryOverride: SummaryVersion? = null,
    ): ChatPromptHistoryContext {
        require(maxHistoryMessages >= 0) { "maxHistoryMessages must not be negative" }
        return mAppDatabase.withTransaction {
            // 读取当前摘要边界与该边界之后的有限历史窗口；提供候选摘要时按其覆盖边界试算。
            val latestSummary = if (summaryOverride == null) {
                mChatMessageDao.getLatestSummaryBySessionId(sessionId)
            } else null
            val coveredMessageId = summaryOverride?.normalizedBoundary()
                ?: latestSummary?.coveredMessageId
                ?: 0L
            val summaryContent = summaryOverride?.content ?: latestSummary?.content.orEmpty()
            val messagesAfterSummary = loadPromptMessagesAfterId(
                sessionId = sessionId,
                coveredMessageId = coveredMessageId,
                excludedMessageId = excludedMessageId,
                maxHistoryMessages = maxHistoryMessages,
            )
            val totalMessageCount = (
                mChatMessageDao.getMessageCountBySessionId(sessionId) -
                    if (excludedMessageId == null) 0 else 1
                ).coerceAtLeast(0)
            // 待替换消息位于摘要边界时回退摘要，防止继续使用包含旧回复的摘要
            if (
                summaryOverride == null
                && excludedMessageId != null
                && latestSummary?.coveredMessageId == excludedMessageId
                && messagesAfterSummary.isEmpty()
            ) {
                return@withTransaction loadRegenerationPromptHistory(
                    sessionId = sessionId,
                    latestSummary = latestSummary,
                    excludedMessageId = excludedMessageId,
                    maxHistoryMessages = maxHistoryMessages,
                    totalMessageCount = totalMessageCount,
                )
            }
            // 摘要不能替代本轮原始图文输入；重生成和原位重试需保留待替换回复之前的一条。
            val history = if (
                messagesAfterSummary.isEmpty() && (keepLatestMessage || excludedMessageId != null)
            ) {
                loadLatestPromptMessage(
                    sessionId = sessionId,
                    excludedMessageId = excludedMessageId
                )
            } else {
                messagesAfterSummary
            }
            ChatPromptHistoryContext(
                summary = summaryContent,
                messages = getMessagesWithImages(history.map { message -> message.id }),
                totalMessageCount = totalMessageCount,
            )
        }
    }

    /**
     * 获取生成总结所需的消息范围。
     *
     * - 手动摘要可以覆盖最后一条普通消息，自动摘要保留末条原文。
     * - 手动重做时读取更早的草稿或已保存摘要作为输入，覆盖位置保持不变。
     *
     * @param sessionId 会话 ID。
     * @param manual 是否由用户主动触发。
     * @param maxCandidateMessages 本轮最多读取的可摘要消息数；0 表示读取完整范围。
     * @param mode Raw 读取连续增量前缀，Classic 读取近期窗口。
     * @param draft 手动生成使用的当前记忆与先前草稿；为空时使用数据库中的摘要。
     * @return 总结基础内容、候选窗口和可能需要覆盖的总结快照。
     */
    suspend fun getSummaryGenerationContext(
        sessionId: Long,
        manual: Boolean,
        maxCandidateMessages: Int = 0,
        mode: SummaryMode = SummaryMode.Raw,
        draft: SummaryDraftContext? = null,
    ): ChatSummaryGenerationContext {
        require(maxCandidateMessages >= 0) { "maxCandidateMessages must not be negative" }
        return mAppDatabase.withTransaction {
            // 手动重做复用较早快照作为基础，避免模型再次总结当前快照。
            val persistedSummary = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
            if (draft != null && persistedSummary.toSummaryVersion() != draft.baseline) {
                throw SummaryDraftConflictException()
            }
            val latestSummary =
                draft?.current?.summary?.toSummaryMessage(sessionId) ?: persistedSummary
            val summaryToUpdate = if (manual) {
                val latestMessageId = mChatMessageDao.getLatestMessageBySessionId(sessionId)?.id
                latestSummary.takeIf { it.coversLatestMessage(latestMessageId) }
            } else null
            val replayBoundary = summaryToUpdate?.coveredMessageId
            val draftBase = draft?.let { loadSummaryDraftBase(sessionId, it, replayBoundary) }
            val baseSummary = when {
                draftBase != null -> draftBase.summary.toSummaryMessage(sessionId)
                replayBoundary != null -> mChatMessageDao.getPreviousSummaryBeforeBoundary(
                    sessionId = sessionId,
                    coveredMessageId = replayBoundary,
                )

                else -> latestSummary
            }
            val coveredMessageId = baseSummary?.coveredMessageId ?: 0L
            val existingSummary = baseSummary?.content.orEmpty()

            // Classic 复用最近窗口，自动摘要只在倒数第二条能推进覆盖位置时生成。
            if (mode == SummaryMode.Classic) {
                val recent = if (maxCandidateMessages == 0) {
                    mChatMessageDao.getMessagesBySessionId(sessionId)
                } else {
                    mChatMessageDao.getLatestMessagePageBySessionId(
                        sessionId = sessionId,
                        limit = summaryCandidateQueryLimit(maxCandidateMessages),
                    ).asReversed()
                }
                val canAdvance =
                    (recent.getOrNull(recent.lastIndex - 1)?.id ?: 0L) > coveredMessageId
                return@withTransaction ChatSummaryGenerationContext(
                    existingSummary = existingSummary,
                    messages = if (manual || canAdvance) recent else emptyList(),
                    summaryToUpdate = summaryToUpdate,
                    draftBase = draftBase,
                )
            }

            // 在查询时排除自动摘要保留的末条消息，空候选不会触发生成弹窗。
            val excludedMessageId = if (manual) null else {
                mChatMessageDao.getLatestMessageAfterId(sessionId, coveredMessageId)?.id
            }
            val candidates = mChatMessageDao.getSummaryMessageCandidates(
                sessionId = sessionId,
                afterMessageId = coveredMessageId,
                throughMessageId = replayBoundary ?: draft?.throughMessageId ?: Long.MAX_VALUE,
                excludedMessageId = excludedMessageId,
                limit = if (maxCandidateMessages == 0) -1 else summaryCandidateQueryLimit(
                    maxCandidateMessages
                ),
            )
            val hasMore = maxCandidateMessages > 0 && candidates.size > maxCandidateMessages
            ChatSummaryGenerationContext(
                existingSummary = existingSummary,
                messages = if (hasMore) candidates.take(maxCandidateMessages) else candidates,
                summaryToUpdate = summaryToUpdate,
                hasMoreCandidateMessages = hasMore,
                draftBase = draftBase,
            )
        }
    }

    /** 优先使用当前编辑历史中的基础稿，恢复旧稿后只读取其之前的持久化摘要。 */
    private suspend fun loadSummaryDraftBase(
        sessionId: Long,
        draft: SummaryDraftContext,
        replayBoundary: Long?,
    ): SummaryDraftVersion {
        // 当前草稿能直接续写时无需回查；只有重做完整范围时才回退基础记忆。
        if (replayBoundary == null) return draft.current
        val previous =
            draft.previous.lastOrNull { it.summary.normalizedBoundary() < replayBoundary }
        if (previous != null) return previous
        val persisted = mChatMessageDao.getPreviousSummaryBeforeBoundary(
            sessionId = sessionId,
            coveredMessageId = replayBoundary,
            beforeSummaryId = draft.current.historyCursor ?: Long.MAX_VALUE,
        )
        return SummaryDraftVersion(persisted.toSummaryVersion())
    }

    /** 单聊按钮状态与请求选材共享同一末尾判断。 */
    private fun ChatMessage?.coversLatestMessage(latestMessageId: Long?): Boolean =
        latestMessageId != null && this != null && coveredMessageId == latestMessageId && content.isNotBlank()

    /** 将手动摘要的内存版本投影为选材用快照，不写入消息表。 */
    private fun SummaryVersion.toSummaryMessage(sessionId: Long): ChatMessage = ChatMessage(
        id = id ?: 0L,
        sessionId = sessionId,
        createTime = 0L,
        source = ChatMessage.Source.Summary,
        content = content,
        coveredMessageId = normalizedBoundary(),
    )

    /**
     * 根据消息 id 获取消息详情。
     *
     * @param id 消息 id。
     * @return 匹配的消息；如果不存在则返回 null。
     */
    suspend fun getMessageById(id: Long): ChatMessage? {
        return mChatMessageDao.getMessageById(id)
    }

    /**
     * 获取指定会话下的消息数量。
     *
     * @param sessionId 会话 id。
     * @return 消息数量。
     */
    suspend fun getMessageCountBySessionId(sessionId: Long): Int {
        return mChatMessageDao.getMessageCountBySessionId(sessionId)
    }

    /**
     * 获取指定会话下的最后一条消息。
     *
     * @param sessionId 会话 id。
     * @return 最新消息；如果没有消息则返回 null。
     */
    suspend fun getLatestMessageBySessionId(sessionId: Long): ChatMessage? {
        return mChatMessageDao.getLatestMessageBySessionId(sessionId)
    }

    /** 获取指定会话最后一条角色消息。 */
    suspend fun getLatestCharacterMessageBySessionId(sessionId: Long): ChatMessage? {
        return mChatMessageDao.getLatestCharacterMessageBySessionId(sessionId)
    }

    /**
     * 创建新的聊天消息，并同步刷新会话最近活跃时间。
     *
     * @param sessionId 所属会话 id。
     * @param source 消息来源。
     * @param content 消息正文。
     * @param createTime 消息创建时间。
     * @param coveredMessageId Summary 消息的覆盖边界；普通消息应传入 null。
     * @return 新创建的消息 id。
     */
    suspend fun createMessage(
        sessionId: Long,
        source: ChatMessage.Source,
        content: String,
        createTime: Long = System.currentTimeMillis(),
        coveredMessageId: Long? = null,
    ): Long {
        require(source != ChatMessage.Source.User || content.isNotBlank()) {
            "A text-only user message cannot be empty, use the image entry for image-only messages"
        }
        require(source != ChatMessage.Source.Summary || coveredMessageId != null) {
            "Summary messages require a covered message id"
        }
        return mAppDatabase.withTransaction {
            val messageId = mChatMessageDao.insertOrReplace(
                data = ChatMessage(
                    sessionId = sessionId,
                    createTime = createTime,
                    source = source,
                    content = content,
                    coveredMessageId = coveredMessageId,
                ),
            )
            mChatSessionDao.updateSessionLatestTime(sessionId, createTime)
            messageId
        }
    }

    /**
     * 为流式新回复创建空占位消息，但不提前推进会话活跃时间。
     *
     * 只有实际收到并提交非空正文后，[commitGenerationResult] 才更新会话元数据。
     */
    suspend fun createGenerationPlaceholder(
        sessionId: Long,
        source: ChatMessage.Source,
        createTime: Long = System.currentTimeMillis(),
    ): Long {
        require(source != ChatMessage.Source.Summary) { "Generation output cannot be a summary" }
        return mChatMessageDao.insertOrReplace(
            data = ChatMessage(
                sessionId = sessionId,
                createTime = createTime,
                source = source,
                content = "",
            ),
        )
    }

    /**
     * 原子提交一次生成结果的正文、摘要失效、活跃时间与世界书运行时状态。
     *
     * 处理步骤：
     * - 若生成内容为空，根据选项清理未使用的空占位消息并退出；
     * - 若为新消息则插入记录，若为已有消息重新生成则更新正文并清理覆盖该位置的旧总结快照；
     * - 更新会话最近活跃时间戳与世界书运行时状态快照（Sticky/Cooldown 时序）。
     *
     * @return 已提交消息 id；没有接受正文时返回 null。
     */
    suspend fun commitGenerationResult(
        sessionId: Long,
        messageId: Long?,
        source: ChatMessage.Source,
        content: String,
        deleteEmptyPlaceholder: Boolean,
        worldInfoStateJson: String,
        commitTime: Long = System.currentTimeMillis(),
        scripts: List<ScopedRegexScript> = emptyList(),
    ): Long? {
        require(source != ChatMessage.Source.Summary) { "Generation output cannot be a summary" }
        return mAppDatabase.withTransaction {
            // 空正文处理：按需清理占位消息并直接返回
            if (content.isBlank() || !mAppDatabase.hasRegexAccess(scripts)) {
                if (deleteEmptyPlaceholder && messageId != null) {
                    val placeholder = mChatMessageDao.getMessageById(messageId)
                    if (placeholder?.sessionId == sessionId && placeholder.content.isBlank()
                        && mAppDatabase
                            .getMessageImageDao()
                            .getByMessage(MessageType.Single, messageId)
                            .isEmpty()
                    ) {
                        mChatMessageDao.deleteMessageById(messageId)
                    }
                }
                return@withTransaction null
            }

            // 插入新消息或更新已有消息并失效旧总结
            val committedMessageId = if (messageId == null) {
                mChatMessageDao.insertOrReplace(
                    data = ChatMessage(
                        sessionId = sessionId,
                        createTime = commitTime,
                        source = source,
                        content = content,
                    ),
                )
            } else {
                val message = requireNotNull(mChatMessageDao.getMessageById(messageId)) {
                    "Generation target message does not exist"
                }
                require(message.sessionId == sessionId && message.source != ChatMessage.Source.Summary) {
                    "Generation target must be a regular message in the same session"
                }
                mMemory.rollbackFloor(MemoryTarget.Chat(sessionId), messageId)
                mAppDatabase.getAgentRunDao()
                    .detachReply(ConversationRef.Single(sessionId).key, messageId)
                mScenes.rollbackExactFloor(ConversationRef.Single(sessionId), messageId)
                mMemory.chatMessageChanged(messageId)
                mChatMessageDao.updateMessageContent(messageId, content)
                mChatMessageDao.deleteSummariesCoveringMessage(sessionId, messageId)
                messageId
            }
            mAppDatabase.getAgentRunDao()
                .invalidateWaitingForHistoryChange(ConversationRef.Single(sessionId))
            // 提交会话活跃时间与世界书运行时状态
            mChatSessionDao.updateGenerationMetadata(
                id = sessionId,
                latestTime = commitTime,
                worldInfoStateJson = worldInfoStateJson,
            )
            committedMessageId
        }
    }

    /**
     * 保存消息。
     *
     * 当 id 为 0 时创建新消息；否则更新已有消息。
     *
     * @param message 要保存的消息。
     * @return 保存后的消息 id。
     */
    suspend fun saveMessage(message: ChatMessage): Long {
        if (message.id == 0L) {
            return createMessage(
                sessionId = message.sessionId,
                source = message.source,
                content = message.content,
                createTime = message.createTime,
                coveredMessageId = message.coveredMessageId,
            )
        }
        updateMessage(message)
        return message.id
    }

    /**
     * 更新已有消息。
     *
     * @param message 要更新的消息。
     */
    suspend fun updateMessage(message: ChatMessage) {
        mAppDatabase.withTransaction {
            // 检查附件归属后才能替换整条消息，避免附件索引指向别的会话。
            val current = mChatMessageDao.getMessageById(message.id)
            val attachments =
                mAppDatabase.getMessageImageDao().getByMessage(MessageType.Single, message.id)
            require(
                value = attachments.isEmpty() || (current?.sessionId == message.sessionId
                    && message.source == ChatMessage.Source.User),
            ) { "A message with images cannot change its source or session" }
            require(
                value = message.source != ChatMessage.Source.User || message.content.isNotBlank()
                    || attachments.isNotEmpty(),
            ) { "A message cannot have empty content and no images" }
            if (current != null && current.source != ChatMessage.Source.Summary &&
                (current.content != message.content || current.source != message.source || current.sessionId != message.sessionId)
            ) {
                invalidateEditedMessage(current)
            }
            mChatMessageDao.update(message)
        }
    }

    /**
     * 修改消息正文。
     *
     * @param id 消息 id。
     * @param content 新的消息正文。
     */
    suspend fun updateMessageContent(id: Long, content: String) {
        mAppDatabase.withTransaction {
            updateMessageContentInternal(
                id,
                content,
                imagesChanged = false
            )
        }
    }

    /** 复用已经开启的文件或正文事务，使用修改前的消息及修改后的附件。 */
    private suspend fun updateMessageContentInternal(
        id: Long,
        content: String,
        imagesChanged: Boolean
    ) {
        val message = mChatMessageDao.getMessageById(id) ?: return
        if (!imagesChanged && message.content == content) return
        require(
            message.source != ChatMessage.Source.User || content.isNotBlank() ||
                mAppDatabase.getMessageImageDao().getByMessage(MessageType.Single, id).isNotEmpty(),
        ) { "A message cannot have empty content and no images" }
        // 在修改正文或删除摘要前撤销它们对应的记忆证据。
        if (message.source == ChatMessage.Source.Summary) {
            mAppDatabase.getAgentRunDao()
                .invalidateWaitingForHistoryChange(ConversationRef.Single(message.sessionId))
            mMemory.chatMessageChanged(id)
        } else invalidateEditedMessage(message)
        if (message.content != content) mChatMessageDao.updateMessageContent(id, content)
    }

    /** 尾楼编辑可撤回该楼的生成结果，中段编辑只撤销相关来源及覆盖摘要。 */
    private suspend fun invalidateEditedMessage(message: ChatMessage) {
        val (sessionId, id) = message.sessionId to message.id
        // 旧提问依赖完整历史，回复与工具记录的关联只受本条消息影响。
        val conversation = ConversationRef.Single(sessionId)
        val runs = mAppDatabase.getAgentRunDao()
        runs.invalidateWaitingForHistoryChange(conversation)
        runs.detachReply(conversation.key, id)
        mScenes.rewindForEdit(conversation, id)
        if (mChatMessageDao.getMessageCountAfterId(sessionId, id) == 0) {
            mMemory.rollbackFloor(MemoryTarget.Chat(sessionId), id)
        }
        mMemory.chatMessageChanged(id)
        mChatMessageDao.deleteSummariesCoveringMessage(sessionId, id)
    }

    /** 一致读取摘要基线和消息附件，供网络请求完成后进行乐观校验。 */
    suspend fun getSummaryInputSnapshot(
        sessionId: Long,
        messageIds: List<Long>,
    ): SummaryInputSnapshot =
        mAppDatabase.withTransaction {
            SummaryInputSnapshot(
                messages = getMessagesWithImages(messageIds),
                summaryVersion = mGson.toJson(mChatMessageDao.getLatestSummaryBySessionId(sessionId)),
            )
        }

    /**
     * 新增一条总结快照，并记录其覆盖到的最后一条普通消息。
     *
     * @param sessionId 会话 id。
     * @param content 总结正文。
     * @param coveredMessageId 总结覆盖到的最后一条普通消息 id。
     * @param summaryIdToUpdate 需要原地更新的最新总结 id；null 表示插入新快照。
     * @param createTime 总结快照创建时间。
     * @return 新总结快照的消息 id。
     */
    suspend fun saveSummary(
        sessionId: Long,
        content: String,
        coveredMessageId: Long,
        summaryIdToUpdate: Long? = null,
        createTime: Long = System.currentTimeMillis(),
        expectedSnapshot: SummaryInputSnapshot? = null,
    ): Long {
        return mAppDatabase.withTransaction {
            if (expectedSnapshot != null) {
                val current = getSummaryInputSnapshot(
                    sessionId = sessionId,
                    messageIds = expectedSnapshot.messages.map { messageWithImages -> messageWithImages.key.messageId },
                )
                require(current == expectedSnapshot) { "Summary input changed, summarize again" }
            }
            val coveredMessage = mChatMessageDao.getMessageById(coveredMessageId)
            require(
                value = coveredMessage?.sessionId == sessionId
                    && coveredMessage.source != ChatMessage.Source.Summary,
            ) {
                "Summary boundary must reference a regular message in the same session"
            }
            if (summaryIdToUpdate != null) {
                val currentSummary = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
                require(
                    value = currentSummary?.id == summaryIdToUpdate,
                ) {
                    "Summary to update is no longer the latest snapshot"
                }
                mMemory.invalidateSources(chatIds = listOf(summaryIdToUpdate), hardDelete = false)
                mChatMessageDao.updateSummary(summaryIdToUpdate, content, coveredMessageId)
                return@withTransaction summaryIdToUpdate
            }
            mChatMessageDao.insertOrReplace(
                data = ChatMessage(
                    sessionId = sessionId,
                    createTime = createTime,
                    source = ChatMessage.Source.Summary,
                    content = content,
                    coveredMessageId = coveredMessageId,
                ),
            )
        }
    }

    /**
     * 更新用户当前看到的总结。
     *
     * 清空总结时写入边界为 0 的空快照，防止更早的总结重新生效。非空内容仅在当前总结
     * 已覆盖最后一条普通消息时原地更新，否则插入覆盖到最新消息的新总结快照。
     *
     * @param sessionId 会话 id。
     * @param content 新的总结正文。
     * @param createTime 新建快照时使用的创建时间。
     */
    suspend fun updateCurrentSummary(
        sessionId: Long,
        content: String,
        createTime: Long = System.currentTimeMillis(),
    ) {
        mAppDatabase.withTransaction {
            val current = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
            if (content.isBlank()) {
                mChatMessageDao.insertOrReplace(
                    data = ChatMessage(
                        sessionId = sessionId,
                        createTime = createTime,
                        source = ChatMessage.Source.Summary,
                        content = "",
                        coveredMessageId = 0L,
                    ),
                )
            } else {
                val latestMessageId =
                    mChatMessageDao.getLatestMessageBySessionId(sessionId)?.id ?: 0L
                if (current != null && current.coveredMessageId == latestMessageId) {
                    mMemory.invalidateSources(chatIds = listOf(current.id), hardDelete = false)
                    mChatMessageDao.updateMessageContent(current.id, content)
                    return@withTransaction
                }
                mChatMessageDao.insertOrReplace(
                    data = ChatMessage(
                        sessionId = sessionId,
                        createTime = createTime,
                        source = ChatMessage.Source.Summary,
                        content = content,
                        coveredMessageId = latestMessageId,
                    ),
                )
            }
        }
    }

    /**
     * 删除最新总结快照，使上一份快照重新成为当前记忆。
     *
     * @return 存在上一份快照并成功恢复时为 true。
     */
    suspend fun restorePreviousSummary(sessionId: Long): Boolean {
        return mAppDatabase.withTransaction {
            val latest = mChatMessageDao.getLatestSummaryBySessionId(sessionId)
                ?: return@withTransaction false
            val previous = mChatMessageDao.getPreviousSummaryBeforeId(sessionId, latest.id)
                ?: return@withTransaction false
            mMemory.invalidateSources(chatIds = listOf(latest.id))
            mChatMessageDao.delete(latest)
            previous.id > 0L
        }
    }

    /**
     * 删除消息。
     *
     * @param id 消息 id。
     */
    suspend fun deleteMessage(id: Long) {
        mImages.mutate {
            val message = mChatMessageDao.getMessageById(id) ?: return@mutate
            // 删除末条非摘要消息时，先用仍可定位的原消息回滚本楼记忆。
            if (message.source != ChatMessage.Source.Summary && mChatMessageDao.getMessageCountAfterId(
                    message.sessionId,
                    id
                ) == 0
            ) {
                mMemory.rollbackFloor(MemoryTarget.Chat(message.sessionId), id)
            }
            // 删除源消息前，同步失效依赖这段历史的运行、场景、记忆和摘要。
            val conversation = ConversationRef.Single(message.sessionId)
            val runs = mAppDatabase.getAgentRunDao()
            runs.invalidateWaitingForHistoryChange(conversation)
            runs.removeMessageRuns(conversation.key, id, id)
            mScenes.rewindForEdit(conversation, message.id, deleting = true)
            mMemory.chatMessageChanged(id, hardDelete = true)
            if (message.source != ChatMessage.Source.Summary) {
                mChatMessageDao.deleteSummariesCoveringMessage(message.sessionId, message.id)
            }
            mImages.deleteInTransaction(this, MessageType.Single, listOf(id))
            mChatMessageDao.deleteMessageById(id)
        }
    }

    /**
     * 删除指定会话下的全部消息。
     *
     * @param sessionId 会话 id。
     */
    suspend fun deleteMessagesBySessionId(sessionId: Long) {
        mImages.mutate {
            mAppDatabase.getAgentRunDao()
                .invalidateWaitingForHistoryChange(ConversationRef.Single(sessionId))
            mAppDatabase.getAgentRunDao()
                .removeMessageRuns(ConversationRef.Single(sessionId).key, 1, Long.MAX_VALUE)
            mMemory.rollbackFloor(MemoryTarget.Chat(sessionId), 1, truncate = true)
            mScenes.rollbackFrom(ConversationRef.Single(sessionId), 1)
            mImages.deleteInTransaction(
                mutation = this,
                type = MessageType.Single,
                ids = mChatMessageDao.getMessageIdsBySessionId(sessionId),
            )
            mMemory.conversationDeleted(MemoryTarget.Chat(sessionId))
            mChatMessageDao.deleteMessagesBySessionId(sessionId)
        }
    }

    /** 读取摘要边界之后的普通生成历史，并恢复为正序后排除待替换消息。 */
    private suspend fun loadPromptMessagesAfterId(
        sessionId: Long,
        coveredMessageId: Long,
        excludedMessageId: Long?,
        maxHistoryMessages: Int,
    ): List<ChatMessage> {
        val messages = if (maxHistoryMessages == 0) {
            mChatMessageDao.getMessagesAfterId(sessionId, coveredMessageId)
        } else {
            mChatMessageDao.getLatestMessagesAfterId(
                sessionId = sessionId,
                coveredMessageId = coveredMessageId,
                limit = promptHistoryReadLimit(maxHistoryMessages, excludedMessageId),
            ).asReversed()
        }
        return messages.toPromptHistoryWindow(excludedMessageId, maxHistoryMessages)
    }

    /** 回退最新摘要边界，并读取与旧行为一致的重生成历史范围。 */
    private suspend fun loadRegenerationPromptHistory(
        sessionId: Long,
        latestSummary: ChatMessage,
        excludedMessageId: Long,
        maxHistoryMessages: Int,
        totalMessageCount: Int,
    ): ChatPromptHistoryContext {
        // 只有最新摘要完整覆盖最后一条消息时，才允许回退并重新构建该边界
        val latestMessage = mChatMessageDao.getLatestMessageBySessionId(sessionId)
        val refreshableSummary = latestSummary.takeIf { message ->
            message.content.isNotBlank()
                && message.coveredMessageId != 0L
                && message.coveredMessageId == latestMessage?.id
        } ?: return ChatPromptHistoryContext(
            summary = latestSummary.content,
            messages = emptyList(),
            totalMessageCount = totalMessageCount,
        )
        // 使用上一份摘要作为记忆，并在两份摘要边界之间读取最近历史窗口
        val refreshBoundaryId = requireNotNull(refreshableSummary.coveredMessageId)
        val previousSummary = mChatMessageDao.getPreviousSummaryBeforeBoundary(
            sessionId = sessionId,
            coveredMessageId = refreshBoundaryId,
        )
        val messages = loadPromptMessagesInRange(
            sessionId = sessionId,
            afterMessageId = previousSummary?.coveredMessageId ?: 0L,
            throughMessageId = refreshBoundaryId,
            excludedMessageId = excludedMessageId,
            maxHistoryMessages = maxHistoryMessages,
        ).ifEmpty {
            // 前一份摘要也可能已覆盖原提问，此时仍须恢复本轮输入而不是返回空历史。
            loadLatestPromptMessage(sessionId = sessionId, excludedMessageId = excludedMessageId)
        }
        return ChatPromptHistoryContext(
            summary = previousSummary?.content.orEmpty(),
            messages = getMessagesWithImages(messages.map { it.id }),
            totalMessageCount = totalMessageCount,
        )
    }

    /**
     * 摘要覆盖全部输入时，读取末条未被替换的普通消息，后续仍通过同一图文快照恢复附件。
     *
     * @param sessionId 会话 ID。
     * @param excludedMessageId 待替换回复的 ID；为空时读取会话末条普通消息。
     * @return 需要保留的单条原始输入；不存在其他普通消息时返回空列表。
     */
    private suspend fun loadLatestPromptMessage(
        sessionId: Long,
        excludedMessageId: Long?,
    ): List<ChatMessage> {
        return listOfNotNull(
            mChatMessageDao.getLatestMessagePageBySessionId(
                sessionId = sessionId,
                limit = if (excludedMessageId == null) 1 else 2,
            ).firstOrNull { message -> message.id != excludedMessageId },
        )
    }

    /** 读取两个摘要边界之间的普通生成历史窗口。 */
    private suspend fun loadPromptMessagesInRange(
        sessionId: Long,
        afterMessageId: Long,
        throughMessageId: Long,
        excludedMessageId: Long,
        maxHistoryMessages: Int,
    ): List<ChatMessage> {
        val messages = if (maxHistoryMessages == 0) {
            mChatMessageDao.getMessagesInRange(sessionId, afterMessageId, throughMessageId)
        } else {
            mChatMessageDao.getLatestMessagesInRange(
                sessionId = sessionId,
                afterMessageId = afterMessageId,
                throughMessageId = throughMessageId,
                limit = promptHistoryReadLimit(maxHistoryMessages, excludedMessageId),
            ).asReversed()
        }
        return messages.toPromptHistoryWindow(excludedMessageId, maxHistoryMessages)
    }

    /** 为候选窗口额外读取一行，用于判断是否需要继续扩展。 */
    private fun summaryCandidateQueryLimit(maxCandidateMessages: Int): Int {
        return if (maxCandidateMessages == Int.MAX_VALUE) {
            Int.MAX_VALUE
        } else {
            maxCandidateMessages + 1
        }
    }

    /** 为可能需要排除的消息多读取一行，保证最终窗口仍可包含指定数量。 */
    private fun promptHistoryReadLimit(
        maxHistoryMessages: Int,
        excludedMessageId: Long?,
    ): Int {
        if (excludedMessageId == null || maxHistoryMessages == Int.MAX_VALUE) {
            return maxHistoryMessages
        }
        return maxHistoryMessages + 1
    }

    /** 排除待替换消息，并从剩余结果末尾保留配置允许的最近历史。 */
    private fun List<ChatMessage>.toPromptHistoryWindow(
        excludedMessageId: Long?,
        maxHistoryMessages: Int,
    ): List<ChatMessage> {
        val filtered = filterNot { it.id == excludedMessageId }
        return if (maxHistoryMessages == 0) filtered else filtered.takeLast(maxHistoryMessages)
    }

    /** 将数据库倒序结果裁成页面需要的正序消息，并保留是否还有更早记录。 */
    private suspend fun List<ChatMessage>.toChatMessagePage(
        pageSize: Int,
        totalMessageCount: Int,
    ): ChatMessagePage {
        return ChatMessagePage(
            messages = take(pageSize).asReversed(),
            canLoadOlderMessages = size > pageSize,
            totalMessageCount = totalMessageCount,
            messageImages = getMessagesWithImages(take(pageSize).asReversed().map { it.id }),
        )
    }

    private fun String.toLorebookEntryIds(): List<Long> {
        if (isBlank()) return emptyList()
        return runCatching {
            mGson.fromJson(this, Array<Long>::class.java)?.toList().orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun List<Long>.toLorebookEntrySetJson(): String {
        return mGson.toJson(distinct())
    }

    private fun <T> List<T>.takeWhileInclusive(predicate: (T) -> Boolean): List<T> {
        val result = mutableListOf<T>()
        for (item in this) {
            result += item
            if (!predicate(item)) break
        }
        return result
    }

}
