package me.kafuuneko.rpclient.libs.room.repository

import me.kafuuneko.rpclient.libs.regex.ScopedRegexScript
import me.kafuuneko.rpclient.libs.regex.hasRegexAccess
import androidx.room.withTransaction
import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.groupchat.GroupChatOpeningMessage
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMember
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSummary
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.model.GroupChatSessionOverview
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
import java.util.UUID

/** 群成员关系及其对应角色卡的聚合数据。 */
data class GroupChatMemberData(
    /** 当前角色、成员或世界书条目的关联数据。 */
    val relation: GroupChatMember,
    /** 当前状态或操作关联的角色数据。 */
    val character: Character
)

/** 群聊页面和生成流程所需的会话聚合数据。 */
data class GroupChatData(
    /** 当前页面展示或编辑的会话数据。 */
    val session: GroupChatSession,
    /** 当前群聊包含的成员列表。 */
    val members: List<GroupChatMemberData>,
    /** 当前状态或请求包含的消息列表。 */
    val messages: List<GroupChatMessage>,
    /** 当前会话或故事使用的摘要内容。 */
    val summary: GroupChatSummary?,
    val persona: UserPersona,
)

/**
 * 群聊生成请求使用的聚合数据与完整消息计数。
 *
 * @property data 会话、成员、最近历史窗口和摘要组成的生成快照。
 * @property totalMessageCount 当前群聊的完整消息总数。
 * @property messageImages 与历史正文、摘要在同一事务读取的有序附件快照。
 */
data class GroupChatPromptData(
    val data: GroupChatData,
    val totalMessageCount: Int,
    val messageImages: List<MessageWithImages>
)

/**
 * 群聊摘要构建使用的有限候选窗口。
 *
 * @property data 会话、成员、作为输入的旧摘要和候选消息窗口。
 * @property hasMoreCandidateMessages 当前窗口之后是否还有可继续扩展的候选消息。
 * @property summaryToUpdate 重做时用于限制覆盖范围的当前快照，手动草稿不直接写回。
 * @property draftBase 本次生成继承的内存记忆与依赖，自动摘要不使用。
 * @property protectedMessageId 回复前摘要不可覆盖的当前批次触发消息。
 */
data class GroupChatSummaryGenerationData(
    val data: GroupChatData,
    val hasMoreCandidateMessages: Boolean,
    val summaryToUpdate: GroupChatSummary?,
    val draftBase: SummaryDraftVersion? = null,
    val protectedMessageId: Long? = null,
)

/**
 * 群聊发言者选择所需的最小历史投影。
 *
 * @property session 当前群聊会话。
 * @property members 当前群聊成员及角色卡。
 * @property latestNonSystemContent 最近一条非系统消息正文。
 * @property spokenCharacterIdsSinceLastUserMessage 上一条用户消息之后发言过的角色 ID。
 * @property lastCharacterSpeakerId 最近一条角色消息的发言者 ID。
 */
data class GroupChatSpeakerSelectionData(
    val session: GroupChatSession,
    val members: List<GroupChatMemberData>,
    val latestNonSystemContent: String,
    val spokenCharacterIdsSinceLastUserMessage: Set<Long>,
    val lastCharacterSpeakerId: Long?
)

/**
 * 群聊页面使用的最近消息窗口及其聚合元数据。
 *
 * @property data 会话、成员、当前消息窗口和摘要组成的聚合数据。
 * @property canLoadOlderMessages 当前窗口之前是否仍有更早消息。
 * @property hasCharacterMessage 完整群聊历史中是否存在角色消息。
 * @property canResummarize 当前摘要已经覆盖最新消息，允许重新摘要。
 */
data class GroupChatPageData(
    val data: GroupChatData,
    val canLoadOlderMessages: Boolean,
    val hasCharacterMessage: Boolean,
    val latestReplySpeakerId: Long?,
    val canResummarize: Boolean,
    val latestMessageId: Long = 0L,
    val messageImages: List<MessageWithImages> = emptyList(),
    val canLoadNewerMessages: Boolean = false,
    val newerMessageCount: Int = 0
)

/**
 * 群聊页面向前加载的一页历史消息。
 *
 * @property messages 当前页按创建时间正序排列的消息。
 * @property canLoadOlderMessages 当前页之前是否仍有更早消息。
 */
data class GroupChatMessagePage(
    val messages: List<GroupChatMessage>,
    val canLoadOlderMessages: Boolean,
    /** 与本页正文在同一事务读取的有序附件。 */
    val messageImages: List<MessageWithImages> = emptyList(),
    /** 搜索窗口后方仍有较新消息。 */
    val canLoadNewerMessages: Boolean = false,
    val newerMessageCount: Int = 0
)

/**
 * 群聊会话聚合仓库。
 *
 * 负责跨会话、成员、角色、消息和摘要表的事务操作，并保证成员排序、会话活跃时间
 * 及摘要覆盖边界保持一致。
 */
class GroupChatRepository(
    private val mAppDatabase: AppDatabase,
    private val mGson: Gson,
    private val mImages: MessageImageRepository,
    private val mPersonas: UserPersonaRepository,
    private val mMemory: MemoryRepository,
    private val mScenes: SceneStateRepository,
) {
    /**
     * 在同一事务内替换旧提问并保存用户消息，图片处理须在事务前完成。
     * @param sessionId 接收消息的会话主键。
     * @param content 经用户输入正则处理的正文。
     * @param images 已完成处理并按展示顺序排列的附件。
     * @param speakerNameSnapshot 发送时固定的用户显示名。
     * @return 已提交的消息及其有序附件。
     */
    suspend fun createUserMessageWithImages(
        sessionId: Long,
        content: String,
        images: List<MessageImageInput.Prepared>,
        speakerNameSnapshot: String,
    ): MessageWithImages {
        require(images.size <= MessageImagePolicy.MAX_IMAGES_PER_MESSAGE) { "A message can contain at most four images" }
        require(content.isNotBlank() || images.isNotEmpty()) { "A message cannot have empty content and no images" }
        return mImages.mutate(images.map { it.value }) {
            // 只有正文、图片和消息关系全部成功提交后，旧任务才会丧失恢复资格。
            mAppDatabase.getAgentRunDao()
                .replaceWaitingForUserMessage(ConversationRef.Group(sessionId))
            val now = System.currentTimeMillis()
            val id = mMessageDao.insertOrReplace(
                data = GroupChatMessage(
                    sessionId = sessionId,
                    createTime = now,
                    source = GroupChatMessage.Source.User,
                    content = content,
                    speakerNameSnapshot = speakerNameSnapshot,
                ),
            )
            mSessionDao.updateLatestTime(sessionId, now)
            val key = MessageKey(MessageType.Group, id)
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
        val message = requireNotNull(mMessageDao.getMessageById(id))
        updateMessageContentInternal(id = id, content = message.content, imagesChanged = true)
        return CaptionEditSummary(
            conversation = ConversationRef.Group(message.sessionId),
            saved = mSummaryDao.getLatest(message.sessionId).toSummaryVersion(),
            latestMessageId = mMessageDao.getLatestMessage(message.sessionId)?.id ?: 0L,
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
            val key = MessageKey(MessageType.Group, messageId)
            val imagesChanged = mImages.replaceInTransaction(this, key, sessionId, images)
            updateMessageContentInternal(messageId, content, imagesChanged)
            mImages.getMessages(listOf(key)).single()
        }
    }

    /** 读取调用方选定消息的正文及附件快照，保留传入的分页顺序。 */
    suspend fun getMessagesWithImages(messageIds: List<Long>): List<MessageWithImages> =
        mImages.getMessages(messageIds.map { MessageKey(MessageType.Group, it) })

    /** 群聊会话基本信息。 */
    private val mSessionDao = mAppDatabase.getGroupChatSessionDao()

    /** 成员关系、静音和顺序。 */
    private val mMemberDao = mAppDatabase.getGroupChatMemberDao()

    /** 群聊历史消息。 */
    private val mMessageDao = mAppDatabase.getGroupChatMessageDao()

    /** 将成员关系补全为角色卡数据。 */
    private val mCharacterDao = mAppDatabase.getCharacterDao()

    /** 群聊摘要及覆盖边界。 */
    private val mSummaryDao = mAppDatabase.getGroupChatSummaryDao()

    /** 按最近活跃时间读取全部群聊会话。 */
    suspend fun getAllSessions(): List<GroupChatSession> {
        return mSessionDao.getAllSessions()
    }

    /** 一次读取首页群聊列表需要的轻量会话概览。 */
    suspend fun getSessionOverviews(): List<GroupChatSessionOverview> {
        return mSessionDao.getSessionOverviews(MessageType.Group)
    }

    /** 根据主键读取群聊会话。 */
    suspend fun getSessionById(id: Long): GroupChatSession? {
        return mSessionDao.getSessionById(id)
    }

    /** 读取并补全当前群聊的有序成员列表。 */
    suspend fun getMembers(sessionId: Long): List<GroupChatMemberData> {
        return getMemberData(sessionId)
    }

    /** 在同一事务中读取会话、成员、消息和最新摘要。 */
    suspend fun getGroupChatData(sessionId: Long): GroupChatData? {
        return mAppDatabase.withTransaction {
            val session = mSessionDao.getSessionById(sessionId) ?: return@withTransaction null
            GroupChatData(
                persona = mPersonas.resolve(session),
                session = session,
                members = getMemberData(sessionId),
                messages = mMessageDao.getMessages(sessionId),
                summary = mSummaryDao.getLatest(sessionId),
            )
        }
    }

    /**
     * 在同一事务中读取群聊摘要所需的会话数据和最早候选窗口。
     *
     * - 手动摘要可以覆盖末条消息，自动摘要保留末条原文。
     * - 手动重做时读取更早的草稿或已保存摘要作为输入，覆盖位置保持不变。
     *
     * @param sessionId 群聊会话 ID。
     * @param manual 是否由用户主动触发。
     * @param maxCandidateMessages 本轮最多读取的可摘要消息数；0 表示读取完整范围。
     * @param mode Raw 读取增量前缀，Classic 读取与旧摘要边界无关的近期窗口。
     * @param draft 手动生成使用的当前记忆与先前草稿。
     * @param protectedMessageId 回复前自动摘要的边界，消息本身及其之后的图文仍供这批成员使用。
     * @param editSession 手动摘要预览的表单配置，不修改数据库。
     * @return 群聊摘要聚合数据；会话不存在时返回 null。
     */
    suspend fun getGroupChatSummaryData(
        sessionId: Long,
        maxCandidateMessages: Int = 0,
        mode: SummaryMode = SummaryMode.Raw,
        manual: Boolean = false,
        draft: SummaryDraftContext? = null,
        protectedMessageId: Long? = null,
        editSession: (GroupChatSession) -> GroupChatSession = { it },
    ): GroupChatSummaryGenerationData? {
        require(maxCandidateMessages >= 0) { "maxCandidateMessages must not be negative" }
        return mAppDatabase.withTransaction {
            // 会话、成员和摘要必须与候选消息共享同一数据库快照。
            val persisted = mSessionDao.getSessionById(sessionId) ?: return@withTransaction null
            if (protectedMessageId != null && mMessageDao.getMessageById(protectedMessageId)?.sessionId != sessionId) {
                return@withTransaction null
            }
            val session = editSession(persisted)
            val persistedSummary = mSummaryDao.getLatest(sessionId)
            if (draft != null && persistedSummary.toSummaryVersion() != draft.baseline) {
                throw SummaryDraftConflictException()
            }
            val latestSummary =
                draft?.current?.summary?.toGroupSummary(sessionId) ?: persistedSummary
            val summaryToUpdate = if (manual) {
                val latestMessageId = mMessageDao.getLatestMessage(sessionId)?.id
                latestSummary.takeIf { it.coversLatestMessage(latestMessageId) }
            } else null
            val replayBoundary = summaryToUpdate?.coveredMessageId
            val draftBase = draft?.let { loadSummaryDraftBase(sessionId, it, replayBoundary) }
            val baseSummary = when {
                draftBase != null -> draftBase.summary.toGroupSummary(sessionId)
                replayBoundary != null -> mSummaryDao.getPrevious(sessionId, replayBoundary)
                else -> latestSummary
            }
            val coveredMessageId = baseSummary?.coveredMessageId ?: 0L
            val queryLimit = if (maxCandidateMessages == 0) -1
            else maxCandidateMessages.coerceAtMost(Int.MAX_VALUE - 1) + 1

            // 本批触发消息必须在摘要之外，避免第二个发言者丢失用户提交的原文或附件。
            val candidates = if (mode == SummaryMode.Classic) {
                val recent = if (protectedMessageId == null) {
                    mMessageDao.getLatestMessagePage(sessionId, queryLimit)
                } else {
                    mMessageDao.getLatestMessagePageBeforeId(
                        sessionId = sessionId,
                        protectedMessageId = protectedMessageId,
                        // 受保护的消息已排除，查询无需为保留原文多读取一条。
                        limit = if (maxCandidateMessages == 0) -1 else maxCandidateMessages,
                    )
                }.asReversed()
                val boundaryIndex =
                    if (protectedMessageId == null) recent.lastIndex - 1 else recent.lastIndex
                val canAdvance = (recent.getOrNull(boundaryIndex)?.id ?: 0L) > coveredMessageId
                if (manual || canAdvance) recent else emptyList()
            } else {
                val excludedMessageId = if (manual || protectedMessageId != null) null else {
                    mMessageDao.getLatestMessageAfterId(sessionId, coveredMessageId)?.id
                }
                mMessageDao.getSummaryMessageCandidates(
                    sessionId = sessionId,
                    afterMessageId = coveredMessageId,
                    throughMessageId = replayBoundary ?: draft?.throughMessageId
                    ?: protectedMessageId?.minus(1) ?: Long.MAX_VALUE,
                    excludedMessageId = excludedMessageId,
                    limit = queryLimit,
                )
            }
            val hasMore = mode == SummaryMode.Raw && maxCandidateMessages > 0 &&
                candidates.size > maxCandidateMessages
            GroupChatSummaryGenerationData(
                data = GroupChatData(
                    persona = mPersonas.resolve(session),
                    session = session,
                    members = getMemberData(sessionId),
                    messages = if (hasMore) candidates.take(maxCandidateMessages) else candidates,
                    summary = baseSummary,
                ),
                hasMoreCandidateMessages = hasMore,
                summaryToUpdate = summaryToUpdate,
                draftBase = draftBase,
                protectedMessageId = protectedMessageId,
            )
        }
    }

    /** 优先使用本轮编辑的基础稿，避免重做时复用相同覆盖范围的机器稿。 */
    private suspend fun loadSummaryDraftBase(
        sessionId: Long,
        draft: SummaryDraftContext,
        replayBoundary: Long?,
    ): SummaryDraftVersion {
        // 同范围机器稿不能互相作为重做基础，优先退回更早覆盖位置的草稿。
        if (replayBoundary == null) return draft.current
        val previous =
            draft.previous.lastOrNull { it.summary.normalizedBoundary() < replayBoundary }
        if (previous != null) return previous
        val persisted = mSummaryDao.getPrevious(
            sessionId = sessionId,
            coveredMessageId = replayBoundary,
            beforeSummaryId = draft.current.historyCursor ?: Long.MAX_VALUE,
        )
        return SummaryDraftVersion(persisted.toSummaryVersion())
    }

    /** 群聊按钮状态与请求选材共享同一末尾判断。 */
    private fun GroupChatSummary?.coversLatestMessage(latestMessageId: Long?): Boolean =
        latestMessageId != null && this != null && coveredMessageId == latestMessageId && content.isNotBlank()

    /** 将内存摘要投影为选材快照，不提前推进群聊的持久化摘要。 */
    private fun SummaryVersion.toGroupSummary(sessionId: Long): GroupChatSummary = GroupChatSummary(
        id = id ?: 0L,
        sessionId = sessionId,
        createTime = 0L,
        content = content,
        coveredMessageId = normalizedBoundary(),
    )

    /**
     * 在同一事务中读取群聊生成所需的最近历史窗口和完整消息总数。
     *
     * @param sessionId 群聊会话 ID。
     * @param maxHistoryMessages 最多读取的最近历史消息数；0 表示不限制。
     * @param protectedUserMessageId 当前批次不可裁剪的触发用户消息 ID。
     * @param batchPersona 当前生成批次固定使用的用户人设；为空时解析会话人设。
     * @param replacingReply 原角色回复，生成时排除它及覆盖它的摘要。
     * @param truncateFingerprint 气泡重生成时的历史指纹，空值仅允许原位替换末条回复。
     * @param keepLatestMessage 续写或无新输入接话时保留已被摘要覆盖的末条原文；替换回复时自动保留前一条。
     * @param summaryOverride 回复前校验候选摘要时使用的临时记忆与覆盖边界；为空时读取数据库最新摘要。
     * @return 群聊生成快照；会话不存在时返回 null。
     */
    suspend fun getGroupChatPromptData(
        sessionId: Long,
        maxHistoryMessages: Int,
        protectedUserMessageId: Long? = null,
        batchPersona: UserPersona? = null,
        replacingReply: GroupChatMessage? = null,
        keepLatestMessage: Boolean = false,
        summaryOverride: SummaryVersion? = null,
        publishedMessageIds: List<Long> = emptyList(),
        truncateFingerprint: String? = null,
    ): GroupChatPromptData? {
        require(maxHistoryMessages >= 0) { "maxHistoryMessages must not be negative" }
        return mAppDatabase.withTransaction {
            // 在事务快照中读取会话及配置允许的最近消息
            val session = mSessionDao.getSessionById(sessionId) ?: return@withTransaction null
            // 重生成只向模型提供原回复之前的历史和摘要，原消息在生成成功前仍保留。
            if (truncateFingerprint != null) {
                if (replacingReply == null || replacingReply.sessionId != sessionId ||
                    mMessageDao.getMessageById(replacingReply.id) != replacingReply ||
                    historyVersion(sessionId) != truncateFingerprint
                ) return@withTransaction null
            } else if (replacingReply != null && mMessageDao.getLatestMessage(sessionId) != replacingReply) {
                return@withTransaction null
            }
            val summary = if (summaryOverride != null) {
                GroupChatSummary(
                    id = summaryOverride.id ?: 0L,
                    sessionId = sessionId,
                    createTime = 0L,
                    content = summaryOverride.content,
                    coveredMessageId = summaryOverride.normalizedBoundary(),
                )
            } else if (replacingReply == null) {
                mSummaryDao.getLatest(sessionId)
            } else {
                mSummaryDao.getPrevious(sessionId, replacingReply.id)
            }
            val messages = if (truncateFingerprint != null && replacingReply != null) {
                mMessageDao.historyBefore(
                    sessionId = sessionId,
                    boundary = replacingReply.id,
                    limit = maxHistoryMessages.takeIf { it > 0 } ?: Int.MAX_VALUE,
                ).asReversed()
            } else if (maxHistoryMessages == 0) {
                mMessageDao.getMessages(sessionId).filterNot { it.id == replacingReply?.id }
            } else if (replacingReply != null) {
                mMessageDao.getMessagePageBefore(
                    sessionId = sessionId,
                    beforeCreateTime = replacingReply.createTime,
                    beforeMessageId = replacingReply.id,
                    limit = maxHistoryMessages,
                ).asReversed()
            } else {
                mMessageDao.getLatestMessagePage(sessionId, maxHistoryMessages).asReversed()
            }
            val retained =
                messages.filter { message -> message.id > (summary?.coveredMessageId ?: 0L) }
                    .toMutableList()
            // 接话、重生成和原位重试都需要本轮原始图文输入，即使摘要已经覆盖它。
            val latestMessage = messages.lastOrNull()
            if (retained.isEmpty() && latestMessage != null &&
                (keepLatestMessage || replacingReply != null || latestMessage.id == protectedUserMessageId)
            ) {
                retained.add(latestMessage)
            }
            protectedUserMessageId?.let { id ->
                val trigger = mMessageDao.getMessageById(id)
                val shouldRetainTriggerMessage =
                    trigger != null && trigger.sessionId == sessionId && trigger.source == GroupChatMessage.Source.User
                        && trigger.id > (summary?.coveredMessageId
                        ?: 0L) && retained.none { message -> message.id == id }
                if (shouldRetainTriggerMessage) retained.add(
                    index = 0,
                    element = trigger,
                )
            }
            if (publishedMessageIds.isNotEmpty()) {
                val missing = publishedMessageIds - retained.map { it.id }.toSet()
                retained += missing.mapNotNull { id ->
                    mMessageDao.getMessageById(id)?.takeIf {
                        it.sessionId == sessionId && it.source == GroupChatMessage.Source.User
                    }
                }
                retained.sortWith(compareBy({ it.createTime }, { it.id }))
            }
            // 完整计数独立保留给世界书时序，不能被 Prompt 消息窗口替代
            GroupChatPromptData(
                data = GroupChatData(
                    persona = batchPersona ?: mPersonas.resolve(session),
                    session = session,
                    members = getMemberData(sessionId),
                    messages = retained,
                    summary = summary,
                ),
                totalMessageCount = if (replacingReply == null) {
                    mMessageDao.getMessageCount(sessionId)
                } else {
                    mMessageDao.countBefore(sessionId = sessionId, boundary = replacingReply.id)
                },
                messageImages = getMessagesWithImages(retained.map { message -> message.id }),
            )
        }
    }

    /**
     * 读取发言者选择需要的最小数据，避免为一次调度反序列化完整群聊历史。
     *
     * Pooled 模式只投影上一条用户消息之后出现过的发言者 ID；其他模式不需要该集合。
     * 最近角色和非系统消息通过末尾索引查询，保持与完整正序列表查找相同的结果。
     *
     * @param sessionId 群聊会话 ID。
     * @param includeSpeakerPool 是否读取 Pooled 模式当前轮次已经发言的角色集合。
     * @return 发言者选择数据；会话不存在时返回 null。
     */
    suspend fun getSpeakerSelectionData(
        sessionId: Long,
        includeSpeakerPool: Boolean = true,
    ): GroupChatSpeakerSelectionData? {
        return mAppDatabase.withTransaction {
            val session = mSessionDao.getSessionById(sessionId) ?: return@withTransaction null
            val members = getMemberData(sessionId)
            // Pooled 模式只读取轮次边界后的去重发言者 ID，不加载消息正文
            val spokenCharacterIds = if (
                includeSpeakerPool
                && session.activationStrategy == GroupChatSession.ActivationStrategy.Pooled
            ) {
                val latestUserMessage = mMessageDao.getLatestUserMessage(sessionId)
                if (latestUserMessage == null) {
                    mMessageDao.getSpeakerIds(sessionId)
                } else {
                    mMessageDao.getSpeakerIdsAfter(
                        sessionId = sessionId,
                        afterCreateTime = latestUserMessage.createTime,
                        afterMessageId = latestUserMessage.id,
                    )
                }
            } else {
                emptyList()
            }
            // 独立读取末尾投影，分别供空输入激活和连续发言限制使用
            GroupChatSpeakerSelectionData(
                session = session,
                members = members,
                latestNonSystemContent = mMessageDao.getLatestNonSystemMessage(sessionId)
                    ?.content
                    .orEmpty(),
                spokenCharacterIdsSinceLastUserMessage = spokenCharacterIds.toSet(),
                lastCharacterSpeakerId = mMessageDao.getLatestCharacterMessage(sessionId)
                    ?.speakerCharacterId,
            )
        }
    }

    /** 直接读取锚点前后有限窗口，历史定位不遍历最新页到目标之间的消息。 */
    private suspend fun messageWindow(
        sessionId: Long,
        messageId: Long,
        pageSize: Int,
        olderWindowSize: Int?,
    ): GroupChatMessagePage? {
        val anchor = mMessageDao.getMessageById(messageId)?.takeIf { it.sessionId == sessionId }
            ?: return null
        val olderLimit = olderWindowSize?.coerceIn(minimumValue = 0, maximumValue = pageSize)
            ?: (pageSize / 2).coerceAtLeast(minimumValue = 1)
        val newerLimit =
            if (olderWindowSize == null) olderLimit else (pageSize - olderLimit - 1).coerceAtLeast(0)
        // 各多取一条判断两端是否可继续，不牺牲同时间消息的稳定顺序。
        val older = mMessageDao.getMessagePageBefore(
            sessionId,
            anchor.createTime,
            anchor.id,
            olderLimit + 1
        )
        val newer =
            mMessageDao.getMessagePageAfter(sessionId, anchor.createTime, anchor.id, newerLimit + 1)
        val messages = older.take(olderLimit).asReversed() + anchor + newer.take(newerLimit)
        return GroupChatMessagePage(
            messages = messages,
            canLoadOlderMessages = older.size > olderLimit,
            messageImages = getMessagesWithImages(messages.map { it.id }),
            canLoadNewerMessages = newer.size > newerLimit,
            newerMessageCount = mMessageDao.countAfter(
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
    ): GroupChatMessagePage? = mAppDatabase.withTransaction {
        val anchor = mMessageDao.getMessageById(afterMessageId)
            ?.takeIf { message -> message.sessionId == sessionId } ?: return@withTransaction null
        val rows =
            mMessageDao.getMessagePageAfter(sessionId, anchor.createTime, anchor.id, pageSize + 1)
        val messages = rows.take(pageSize)
        GroupChatMessagePage(
            messages = messages,
            canLoadOlderMessages = true,
            messageImages = getMessagesWithImages(messages.map { message -> message.id }),
            canLoadNewerMessages = rows.size > pageSize,
            newerMessageCount = messages.lastOrNull()?.let { message ->
                mMessageDao.countAfter(
                    sessionId = sessionId,
                    time = message.createTime,
                    id = message.id,
                )
            } ?: 0,
        )
    }

    /**
     * 在同一事务中读取群聊页面元数据和末尾消息窗口。
     *
     * 摘要与普通生成分别使用独立的有限历史接口，页面窗口不参与 Prompt 构建。
     *
     * @param sessionId 群聊会话 ID。
     * @param pageSize 页面实际接收的最大消息数量。
     * @return 群聊页面数据；会话不存在时返回 null。
     */
    suspend fun getGroupChatPageData(
        sessionId: Long,
        pageSize: Int,
        anchorMessageId: Long? = null,
        olderWindowSize: Int? = null,
    ): GroupChatPageData? {
        require(pageSize > 0) { "pageSize must be positive" }
        return mAppDatabase.withTransaction {
            // 页面聚合必须共享同一快照，避免会话元数据与消息窗口不一致
            val session = mSessionDao.getSessionById(sessionId) ?: return@withTransaction null
            val page = anchorMessageId?.let { id ->
                messageWindow(
                    sessionId,
                    id,
                    pageSize,
                    olderWindowSize
                )
            } ?: mMessageDao.getLatestMessagePage(
                sessionId = sessionId,
                limit = pageSize + 1,
            )
                .toGroupChatMessagePage(pageSize)
            val latestReplySpeakerId = if (page.canLoadNewerMessages) {
                mMessageDao.getLatestReplySpeakerId(sessionId)
            } else {
                page.messages.lastOrNull()
                    ?.takeIf { it.source == GroupChatMessage.Source.Character }?.speakerCharacterId
            }
            val summary = mSummaryDao.getLatest(sessionId)
            // 搜索结果可能不包含会话末尾，按钮状态需要实际的最新消息 ID。
            val latestMessageId = if (page.canLoadNewerMessages) {
                mMessageDao.getLatestMessage(sessionId)?.id
            } else page.messages.lastOrNull()?.id
            GroupChatPageData(
                data = GroupChatData(
                    persona = mPersonas.resolve(session),
                    session = session,
                    members = getMemberData(sessionId),
                    messages = page.messages,
                    summary = summary,
                ),
                canLoadOlderMessages = page.canLoadOlderMessages,
                hasCharacterMessage = mMessageDao.hasCharacterMessage(sessionId),
                latestReplySpeakerId = latestReplySpeakerId,
                canResummarize = summary.coversLatestMessage(latestMessageId),
                latestMessageId = latestMessageId ?: 0L,
                messageImages = page.messageImages,
                canLoadNewerMessages = page.canLoadNewerMessages,
                newerMessageCount = page.newerMessageCount,
            )
        }
    }

    /**
     * 使用稳定游标向前读取一页群聊消息。
     *
     * @param sessionId 群聊会话 ID。
     * @param beforeCreateTime 当前最早已加载消息的创建时间。
     * @param beforeMessageId 当前最早已加载消息的 ID。
     * @param pageSize 页面实际接收的最大消息数量。
     * @return 更早消息页。
     */
    suspend fun getMessagePageBefore(
        sessionId: Long,
        beforeCreateTime: Long,
        beforeMessageId: Long,
        pageSize: Int,
    ): GroupChatMessagePage {
        require(pageSize > 0) { "pageSize must be positive" }
        return mAppDatabase.withTransaction {
            mMessageDao.getMessagePageBefore(
                sessionId = sessionId,
                beforeCreateTime = beforeCreateTime,
                beforeMessageId = beforeMessageId,
                limit = pageSize + 1,
            ).toGroupChatMessagePage(pageSize)
        }
    }

    /**
     * 创建群聊、成员关系、会话世界书选择，并写入已解析的开场消息。
     *
     * 处理步骤：
     * - 校验参演成员数量不少于 2 人；
     * - 插入群聊会话基础记录；
     * - 批量插入有序成员关联记录；
     * - 批量插入已规划且非空的开场白消息；
     * - 更新会话最新活跃时间戳为最后一条开场白时间。
     *
     * @param includeCharacterExamples 是否允许注入本轮成员角色卡的示例对话，默认开启。
     */
    suspend fun createSession(
        title: String,
        userName: String? = null,
        userDescription: String? = null,
        characterIds: List<Long>,
        lorebookEntryIds: List<Long> = emptyList(),
        activationStrategy: GroupChatSession.ActivationStrategy,
        allowSelfResponses: Boolean,
        openingMessages: List<GroupChatOpeningMessage> = emptyList(),
        createTime: Long = System.currentTimeMillis(),
        includeCharacterExamples: Boolean = true,
        userPersonaId: Long? = null,
    ): Long {
        require(characterIds.distinct().size >= 2) {
            "A group chat requires at least two characters"
        }
        return mAppDatabase.withTransaction {
            // 插入群聊会话记录
            val persona = userPersonaId?.let { mPersonas.chatPersona(it) } ?: mPersonas.active()
            val sessionId = mSessionDao.insertOrReplace(
                data = GroupChatSession(
                    title = title,
                    createTime = createTime,
                    latestTime = createTime,
                    userName = userName?.takeIf(String::isNotEmpty) ?: persona.name,
                    userDescription = userDescription,
                    userPersonaId = userPersonaId ?: persona.id,
                    lorebookEntrySet = mGson.toJson(lorebookEntryIds.distinct()),
                    activationStrategy = activationStrategy,
                    allowSelfResponses = allowSelfResponses,
                    includeCharacterExamples = includeCharacterExamples,
                    autoRecallMemory = AppModel.defaultAutoRecallMemory,
                    agentEnabled = AppModel.defaultAgentEnabled,
                ),
            )
            // 插入初始群成员列表
            mMemberDao.insertOrReplaceAll(
                data = characterIds.distinct().mapIndexed { index, characterId ->
                    GroupChatMember(
                        sessionId = sessionId,
                        characterId = characterId,
                        sortOrder = index,
                    )
                },
            )
            // 写入开场白消息
            val selectedCharacterIds = characterIds.distinct().toSet()
            val validOpenings = openingMessages.filter { groupChatOpeningMessage ->
                groupChatOpeningMessage.characterId in selectedCharacterIds && groupChatOpeningMessage.content.isNotBlank()
            }
            validOpenings.forEachIndexed { index, opening ->
                mMessageDao.insertOrReplace(
                    data = GroupChatMessage(
                        sessionId = sessionId,
                        createTime = createTime + index,
                        source = GroupChatMessage.Source.Character,
                        content = opening.content.trim(),
                        speakerCharacterId = opening.characterId,
                        speakerNameSnapshot = opening.characterName,
                    ),
                )
            }
            // 同步会话最新活跃时间戳
            if (validOpenings.isNotEmpty()) {
                mSessionDao.updateLatestTime(
                    id = sessionId,
                    latestTime = createTime + validOpenings.lastIndex,
                )
            }
            sessionId
        }
    }

    /**
     * 从消息前缀创建独立群聊，复制当前成员、设置及分支点有效的摘要。
     *
     * - 会话、消息、成员关系、附件引用和分支点有效的记忆在同一事务中创建。
     * - 世界书运行时重置，批次 ID 与摘要覆盖边界映射到新会话。
     * @param sourceSessionId 源群聊会话 ID。
     * @param throughMessageId 包含在分支中的最后一条消息 ID。
     * @param title 新群聊标题。
     * @param createTime 新群聊创建时间，也是复制消息的末尾时间。
     * @return 新会话 ID；源会话或所选消息不存在时返回 0。
     */
    suspend fun createBranchSession(
        sourceSessionId: Long,
        throughMessageId: Long,
        title: String,
        createTime: Long = System.currentTimeMillis(),
    ): Long = mImages.mutate {
        // 从持久化历史截取完整前缀，分页窗口和其他会话的消息不能作为复制来源。
        val sourceSession = mSessionDao.getSessionById(sourceSessionId) ?: return@mutate 0L
        val anchor = mMessageDao.getMessageById(throughMessageId)
            ?.takeIf { message -> message.sessionId == sourceSessionId }
            ?: return@mutate 0L
        val branchMessages = mMessageDao.getPrefix(
            sessionId = sourceSessionId,
            throughCreateTime = anchor.createTime,
            throughMessageId = anchor.id,
        )
        val sourceMembers = mMemberDao.getMembers(sourceSessionId)
        val sourceSummary = mSummaryDao.getLatestAtOrBefore(sourceSessionId, throughMessageId)
        val branchSessionId = mSessionDao.insertOrReplace(
            data = sourceSession.copy(
                id = 0L,
                title = title,
                userName = mPersonas.resolve(sourceSession).name,
                createTime = createTime,
                latestTime = createTime,
                worldInfoStateJson = "{}",
            ),
        )
        mMemberDao.insertOrReplaceAll(
            data = sourceMembers.map { member -> member.copy(sessionId = branchSessionId) },
        )
        // 新批次保留原分组；末条时间不越过创建时刻，避免新回复插入复制历史中间。
        val batchIdBySourceId = mutableMapOf<String, String>()
        val copiedMessages = branchMessages.mapIndexed { index, message ->
            message.copy(
                id = 0L,
                sessionId = branchSessionId,
                createTime = createTime - branchMessages.lastIndex + index,
                generationBatchId = message.generationBatchId?.let { batchId ->
                    batchIdBySourceId.getOrPut(batchId) { UUID.randomUUID().toString() }
                },
            )
        }
        val copiedIds = mMessageDao.insertOrReplaceAll(copiedMessages)
        val copiedIdBySourceId = branchMessages.map { message -> message.id }.zip(copiedIds).toMap()
        mImages.copyInTransaction(
            mutation = this,
            type = MessageType.Group,
            idMap = copiedIdBySourceId,
            targetSessionId = branchSessionId,
        )
        // 零边界保留主动清空语义，非零边界必须真实映射到复制消息。
        val copiedSummaryIds = if (sourceSummary != null) {
            val copiedBoundaryId = if (sourceSummary.coveredMessageId == 0L) 0L else {
                requireNotNull(copiedIdBySourceId[sourceSummary.coveredMessageId]) {
                    "Summary boundary is outside the copied group chat history"
                }
            }
            val copiedSummaryId = mSummaryDao.insertOrReplace(
                data = sourceSummary.copy(
                    id = 0L,
                    sessionId = branchSessionId,
                    createTime = createTime,
                    coveredMessageId = copiedBoundaryId,
                ),
            )
            mapOf(sourceSummary.id to copiedSummaryId)
        } else {
            emptyMap()
        }
        // 记忆证据只有对应的消息或摘要已复制时才可在分支中继续使用。
        mMemory.copyBranch(
            source = MemoryTarget.Group(sourceSessionId),
            target = MemoryTarget.Group(branchSessionId),
            messages = copiedIdBySourceId,
            summaries = copiedSummaryIds,
        )
        mScenes.copyBranch(
            ConversationRef.Group(sourceSessionId),
            ConversationRef.Group(branchSessionId),
            copiedIdBySourceId
        )
        branchSessionId
    }

    /**
     * 写入群聊消息，同步刷新会话最近活动时间。
     * @param replaceWaiting 仅独立代写替换等待，公开回答仍需在原运行内恢复。
     * @param worldInfoStateJson 生成消息对应的世界书快照，与非空正文同时提交。
     * @return 新消息 ID。
     */
    suspend fun createMessage(
        sessionId: Long,
        source: GroupChatMessage.Source,
        content: String,
        speakerCharacterId: Long?,
        speakerNameSnapshot: String,
        generationBatchId: String? = null,
        createTime: Long = System.currentTimeMillis(),
        worldInfoStateJson: String? = null,
        scripts: List<ScopedRegexScript> = emptyList(),
        replaceWaiting: Boolean = false,
    ): Long {
        require(source != GroupChatMessage.Source.User || content.isNotBlank()) {
            "A text-only user message cannot be empty, use the image entry for image-only messages"
        }
        return mAppDatabase.withTransaction {
            check(mAppDatabase.hasRegexAccess(scripts)) { "Regex authorization changed" }
            val messageId = mMessageDao.insertOrReplace(
                data = GroupChatMessage(
                    sessionId = sessionId,
                    createTime = createTime,
                    source = source,
                    content = content,
                    speakerCharacterId = speakerCharacterId,
                    speakerNameSnapshot = speakerNameSnapshot,
                    generationBatchId = generationBatchId,
                ),
            )
            if (replaceWaiting) mAppDatabase.getAgentRunDao()
                .invalidateWaitingForHistoryChange(ConversationRef.Group(sessionId))
            // 已展示的部分代写正文也代表一个用户轮次，写入失败时应一并回滚快照。
            mSessionDao.updateLatestTime(sessionId, createTime)
            if (worldInfoStateJson != null) mSessionDao.updateWorldInfoState(
                sessionId,
                worldInfoStateJson
            )
            messageId
        }
    }

    /**
     * 仅更新本轮的空占位，完整回复与世界书时序一起提交。
     * @param id 生成前创建的占位主键。
     * @param content 已执行 Source 的正文。
     * @param scripts 需要在事务内再次核验的脚本快照。
     * @param worldInfoStateJson 仅完整生成时提供，中断保留的片段不推进时序。
     * @return 已保存的消息，目标变化或授权撤销时为空。
     */
    suspend fun finishPlaceholder(
        id: Long,
        content: String,
        scripts: List<ScopedRegexScript>,
        worldInfoStateJson: String? = null,
    ): GroupChatMessage? =
        mAppDatabase.withTransaction {
            // 在同一事务内复核占位与脚本授权，避免清理或覆盖已经填入的消息。
            val current = mMessageDao.getMessageById(id) ?: return@withTransaction null
            if (current.content.isNotEmpty()) return@withTransaction null
            if (content.isBlank() || !mAppDatabase.hasRegexAccess(scripts)) {
                mMessageDao.deleteById(id)
                return@withTransaction null
            }
            updateMessageContentInternal(id, content, imagesChanged = false)
            worldInfoStateJson?.let { mSessionDao.updateWorldInfoState(current.sessionId, it) }
            mMessageDao.getMessageById(id)
        }

    /** 更新消息内容，并使覆盖该消息的旧摘要失效。 */
    suspend fun updateMessageContent(id: Long, content: String) {
        mAppDatabase.withTransaction {
            updateMessageContentInternal(
                id,
                content,
                imagesChanged = false
            )
        }
    }

    /** 正文和有序附件共用同一派生数据失效边界。 */
    private suspend fun updateMessageContentInternal(
        id: Long,
        content: String,
        imagesChanged: Boolean
    ) {
        val message = mMessageDao.getMessageById(id) ?: return
        if (!imagesChanged && message.content == content) return
        require(
            message.source != GroupChatMessage.Source.User || content.isNotBlank() ||
                mAppDatabase.getMessageImageDao().getByMessage(MessageType.Group, id).isNotEmpty(),
        ) { "A message cannot have empty content and no images" }
        // 摘要和来源在消息事务内一起更新，避免仅改附件时留下失效数据。
        if (mMessageDao.getMessageCountAfterId(message.sessionId, id) == 0) {
            mMemory.rollbackFloor(MemoryTarget.Group(message.sessionId), id)
        }
        val conversation = ConversationRef.Group(message.sessionId)
        val runs = mAppDatabase.getAgentRunDao()
        runs.invalidateWaitingForHistoryChange(conversation)
        runs.detachReply(conversation.key, id)
        mScenes.rewindForEdit(conversation, id)
        mMemory.groupMessageChanged(id)
        mSummaryDao.deleteCovering(message.sessionId, id)
        if (message.content != content) mMessageDao.updateContent(id, content)
    }

    /** 删除单条消息，并清理覆盖范围已失效的摘要。 */
    suspend fun deleteMessage(id: Long) {
        mImages.mutate {
            val message = mMessageDao.getMessageById(id) ?: return@mutate
            if (mMessageDao.getMessageCountAfterId(message.sessionId, id) == 0) {
                mMemory.rollbackFloor(MemoryTarget.Group(message.sessionId), id)
            }
            val conversation = ConversationRef.Group(message.sessionId)
            val runs = mAppDatabase.getAgentRunDao()
            runs.invalidateWaitingForHistoryChange(conversation)
            runs.removeMessageRuns(conversation.key, id, id)
            mScenes.rewindForEdit(conversation, message.id, deleting = true)
            mMemory.groupMessageChanged(id, hardDelete = true)
            mSummaryDao.deleteCovering(message.sessionId, message.id)
            mImages.deleteInTransaction(this, MessageType.Group, listOf(id))
            mMessageDao.deleteById(id)
        }
    }

    /**
     * 在原回复仍位于末尾且未被编辑时提交重生成结果，同时使覆盖旧正文的摘要失效。
     * @param original 用户发起操作时的原回复。
     * @param content 已完成的替换正文。
     * @param scripts 需要在事务内再次核验的脚本快照。
     * @param worldInfoStateJson 与新正文匹配的世界书时序快照。
     * @return 是否成功替换。
     */
    suspend fun replaceLatestReply(
        original: GroupChatMessage,
        content: String,
        scripts: List<ScopedRegexScript> = emptyList(),
        worldInfoStateJson: String? = null,
    ): Boolean =
        mAppDatabase.withTransaction {
            if (!mAppDatabase.hasRegexAccess(scripts)) return@withTransaction false
            // 原位替换必须与旧楼层派生状态的撤回共同提交。
            if (original.source != GroupChatMessage.Source.Character || content.isBlank()) return@withTransaction false
            if (mMessageDao.getLatestMessage(original.sessionId) != original) return@withTransaction false
            if (content == original.content) {
                mAppDatabase.getAgentRunDao()
                    .detachReply(ConversationRef.Group(original.sessionId).key, original.id)
                mMemory.rollbackFloor(MemoryTarget.Group(original.sessionId), original.id)
                mScenes.rollbackExactFloor(
                    ConversationRef.Group(original.sessionId),
                    original.id
                )
                mMemory.groupMessageChanged(original.id)
                mSummaryDao.deleteCovering(original.sessionId, original.id)
            } else updateMessageContentInternal(original.id, content, imagesChanged = false)
            // 即使两轮文本相同，新的世界书激活结果也可能不同。
            worldInfoStateJson?.let { mSessionDao.updateWorldInfoState(original.sessionId, it) }
            true
        }

    /** 在事务内固定原历史，拒绝等待生成期间发生的编辑和新增。 */
    private fun historyVersion(sessionId: Long) =
        mAppDatabase.openHelper.writableDatabase.historyFingerprint(ConversationRef.Group(sessionId))

    /**
     * 锁定气泡重生成的原始历史。
     * @param original 操作指向的角色回复。
     * @return 当前消息仍存在且未变化时的历史指纹。
     */
    internal suspend fun regenerationVersion(original: GroupChatMessage): String? =
        mAppDatabase.withTransaction {
            if (mMessageDao.getMessageById(original.id) == original) historyVersion(original.sessionId) else null
        }

    /**
     * 完整回复就绪后才截断原历史，并在同一事务写入新回复。
     * - 文件锁先于数据库事务，附件回收只在最终提交后执行。
     * - Agent 在删除前校验授权，写入后仍在本事务内提交提案。
     * @param original 原回复。
     * @param fingerprint 用户发起请求时的历史版本。
     * @param commit 接受截断动作的普通或已授权回复提交器。
     */
    internal suspend fun commitRegeneration(
        original: GroupChatMessage,
        fingerprint: String,
        commit: suspend (truncate: suspend () -> Unit) -> Unit,
    ) {
        mImages.mutate {
            check(
                original.source == GroupChatMessage.Source.Character &&
                    mMessageDao.getMessageById(original.id) == original &&
                    historyVersion(original.sessionId) == fingerprint
            ) { "Group history changed before regeneration" }
            commit { truncateMessages(this, original, revokeActive = false) }
        }
    }

    /**
     * 从指定消息起删除后续历史。
     * @param id 截断起点，含当前消息。
     */
    suspend fun deleteMessagesFrom(id: Long) {
        mImages.mutate {
            val message = mMessageDao.getMessageById(id) ?: return@mutate
            truncateMessages(this, message, revokeActive = true)
        }
    }

    /** 调用方已取得文件锁和数据库事务，所有派生记录使用相同边界。 */
    private suspend fun truncateMessages(
        mutation: FileRepository.Mutation,
        message: GroupChatMessage,
        revokeActive: Boolean,
    ) {
        val id = message.id
        if (revokeActive) mAppDatabase.getAgentRunDao()
            .invalidateWaitingForHistoryChange(ConversationRef.Group(message.sessionId))
        // 使用删除前的附件和来源集合回滚派生状态。
        val ids = mMessageDao.getMessageIdsBySessionId(message.sessionId, id)
        mAppDatabase.getAgentRunDao()
            .removeMessageRuns(ConversationRef.Group(message.sessionId).key, id, Long.MAX_VALUE)
        mMemory.rollbackFloor(
            MemoryTarget.Group(message.sessionId),
            message.id,
            truncate = true
        )
        mScenes.truncateHistory(ConversationRef.Group(message.sessionId), message.id, revokeActive)
        mMemory.invalidateSources(
            groupIds = ids, summaryIds = mSummaryDao.memorySummaryIds(message.sessionId, id)
        )
        mSummaryDao.deleteCovering(message.sessionId, message.id)
        mImages.deleteInTransaction(
            mutation = mutation,
            type = MessageType.Group,
            ids = ids,
        )
        mMessageDao.deleteFrom(message.sessionId, message.id)
    }

    /**
     * 更新成员静音状态，静音当前提问者时同步撤回未完成的提问或授权。
     *
     * @param sessionId 目标群聊。
     * @param characterId 被调整的成员。
     * @param muted 是否禁止该成员继续发言。
     */
    suspend fun updateMemberMuted(sessionId: Long, characterId: Long, muted: Boolean) {
        mAppDatabase.withTransaction {
            mMemberDao.updateMuted(sessionId, characterId, muted)
            // 只取消本人的等待，其他成员的提问仍可回答，后续队列在恢复时重新筛选。
            if (muted) mAppDatabase.getAgentRunDao()
                .cancelWaitingForMutedSpeaker(sessionId, characterId)
        }
    }

    /** 将角色追加到群聊成员列表末尾。 */
    suspend fun addMember(sessionId: Long, characterId: Long) {
        addMembers(sessionId = sessionId, characterIds = listOf(characterId))
    }

    /**
     * 在单次事务中批量添加群聊成员并连续追加排序号，已存在的成员自动跳过。
     *
     * @param sessionId 目标群聊会话 ID
     * @param characterIds 待添加的角色 ID 列表
     */
    suspend fun addMembers(sessionId: Long, characterIds: List<Long>) {
        val distinctIds = characterIds.distinct()
        if (distinctIds.isEmpty()) return
        mAppDatabase.withTransaction {
            val existingMembers = mMemberDao.getMembers(sessionId)
            val existingIds = existingMembers.mapTo(mutableSetOf()) { member -> member.characterId }
            var nextOrder = existingMembers
                .maxOfOrNull { groupChatMember -> groupChatMember.sortOrder }
                ?.plus(1)
                ?: 0
            // 仅插入尚未加入群聊的角色，保证排序号连续且不产生空洞
            distinctIds.forEach { characterId ->
                if (characterId !in existingIds) {
                    mMemberDao.insertOrIgnore(
                        data = GroupChatMember(
                            sessionId = sessionId,
                            characterId = characterId,
                            sortOrder = nextOrder,
                        ),
                    )
                    nextOrder += 1
                }
            }
        }
    }

    /**
     * 查询移除成员将清理的本群私有记忆数量。
     *
     * @param sessionId 当前会话的主键。
     * @param characterId 当前角色的主键。
     * @return 该角色在群内的私有记忆条数。
     */
    suspend fun privateMemoryCount(sessionId: Long, characterId: Long): Int =
        mMemory.privateMemoryCount(sessionId, characterId)

    /**
     * 移除成员并重排顺序，离群前冻结已提升证据，同时保证群聊至少保留两名成员。
     *
     * @param sessionId 群聊会话 ID
     * @param characterId 待移出的角色 ID
     * @param expectedMemoryCount 确认弹窗展示的私有记忆条数，为空时不比较
     */
    suspend fun removeMember(sessionId: Long, characterId: Long, expectedMemoryCount: Int? = null) {
        mAppDatabase.withTransaction {
            val members = mMemberDao.getMembers(sessionId)
            require(members.size > 2) { "A group chat requires at least two characters" }
            require(members.any { it.characterId != characterId && !it.muted }) {
                "A group chat requires at least one active member"
            }
            if (expectedMemoryCount != null) require(
                mMemory.privateMemoryCount(
                    sessionId,
                    characterId
                ) == expectedMemoryCount
            ) { "Private memory count changed, confirm removal again" }
            // 证据快照与成员关系删除同属事务，失败时一并回滚。
            mMemory.groupMemberRemoved(sessionId, characterId)
            mMemberDao.deleteMember(sessionId, characterId)
            mMemberDao.getMembers(sessionId).forEachIndexed { index, member ->
                mMemberDao.updateSortOrder(sessionId, member.characterId, index)
            }
        }
    }

    /** 按相对偏移移动成员，并持久化新的连续排序。 */
    suspend fun moveMember(sessionId: Long, characterId: Long, offset: Int) {
        mAppDatabase.withTransaction {
            val members = mMemberDao.getMembers(sessionId).toMutableList()
            val from =
                members.indexOfFirst { groupChatMember -> groupChatMember.characterId == characterId }
            if (from < 0) return@withTransaction
            val to = (from + offset).coerceIn(minimumValue = 0, maximumValue = members.lastIndex)
            if (from == to) return@withTransaction
            val moved = members.removeAt(from)
            members.add(to, moved)
            members.forEachIndexed { index, member ->
                mMemberDao.updateSortOrder(sessionId, member.characterId, index)
            }
        }
    }

    /**
     * 按给定主键顺序批量重排群聊的全部成员。
     *
     * @param sessionId 群聊会话 ID
     * @param orderedCharacterIds 当前会话全部成员的最终角色主键顺序
     * @return 成员快照有效且顺序成功提交时返回 true
     */
    suspend fun reorderMembers(
        sessionId: Long,
        orderedCharacterIds: List<Long>,
    ): Boolean = mAppDatabase.withTransaction {
        val members = mMemberDao.getMembers(sessionId)
        // 完整校验成员快照，避免拖动期间的增删操作被旧顺序覆盖
        if (orderedCharacterIds.distinct().size != orderedCharacterIds.size) {
            return@withTransaction false
        }
        if (members.map { groupChatMember -> groupChatMember.characterId }
                .toSet() != orderedCharacterIds.toSet()) {
            return@withTransaction false
        }
        // 仅写入实际变化的连续序号
        val memberById = members.associateBy { groupChatMember -> groupChatMember.characterId }
        orderedCharacterIds.forEachIndexed { index, characterId ->
            if (memberById.getValue(characterId).sortOrder != index) {
                mMemberDao.updateSortOrder(sessionId, characterId, index)
            }
        }
        true
    }

    /** 图片摘要失败只暂停自动总结，不覆盖其他会话配置。 */
    suspend fun updateAutoSummaryPaused(sessionId: Long, paused: Boolean) =
        mAppDatabase.withTransaction {
            val session = mSessionDao.getSessionById(sessionId) ?: return@withTransaction
            mSessionDao.update(session.copy(autoSummaryPaused = paused))
        }

    /** 覆盖保存会话级设置。 */
    suspend fun updateSession(session: GroupChatSession) = mAppDatabase.withTransaction {
        mPersonas.chatPersona(session.userPersonaId)
        val current = requireNotNull(mSessionDao.getSessionById(session.id))
        mSessionDao.update(
            session.copy(
                enabledRegexGroupIds = current.enabledRegexGroupIds,
                inheritCharacterMemory = current.inheritCharacterMemory,
                autoRecallMemory = current.autoRecallMemory,
                agentEnabled = current.agentEnabled,
            )
        )
    }

    /**
     * 在同一事务内提交设置表单及有变化的摘要，保留表单范围外的最新会话字段。
     * @param sessionId 群聊 ID。
     * @param summary 当前选中的摘要草稿及并发基线；null 表示表单只保存其他设置。
     * @param edit 将表单字段应用到当前会话。
     */
    suspend fun saveSettings(
        sessionId: Long,
        summary: SummaryDraftCommit?,
        edit: (GroupChatSession) -> GroupChatSession,
    ) = mAppDatabase.withTransaction {
        val session =
            checkNotNull(mSessionDao.getSessionById(sessionId)) { "Group chat does not exist" }
        val edited = edit(session)
        if (edited != session) updateSession(edited)
        if (summary != null) saveSummaryDraft(sessionId, summary)
    }

    /**
     * 只读校验当前草稿及全部生成依赖，生成完成与显式保存时复用同一规则。
     * @param sessionId 群聊会话 ID。
     * @param draft 当前记忆、已保存基线及生成依赖。
     * @throws SummaryDraftConflictException 已保存摘要或生成输入发生变化。
     */
    suspend fun validateSummaryDraft(sessionId: Long, draft: SummaryDraftCommit) =
        mAppDatabase.withTransaction {
            val latest = mSummaryDao.getLatest(sessionId).toSummaryVersion()
            if (latest != draft.baseline) throw SummaryDraftConflictException()
            // 群聊与单聊使用相同的依赖校验，恢复的旧稿也必须仍然存在。
            val versions = draft.versions
            for (source in versions.flatMap { it.sources }.distinct()) {
                val stored = source.id?.let { mSummaryDao.getById(it) }
                if (stored?.sessionId != sessionId || stored.toSummaryVersion() != source) {
                    throw SummaryDraftConflictException()
                }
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

    /** 按顺序追加全部有效草稿，任一版本依赖失效时回滚整份设置。 */
    private suspend fun saveSummaryDraft(sessionId: Long, draft: SummaryDraftCommit) {
        validateSummaryDraft(sessionId, draft)
        var changed = false
        var latest = mSummaryDao.getLatest(sessionId).toSummaryVersion()
        // 最终选中稿最后写入，历史版本可逐份恢复，事务失败不会留下半批记录。
        for (version in draft.versions) {
            val summary = version.summary
            if (latest.hasSameMemory(summary)) continue
            val boundary = summary.normalizedBoundary()
            require(boundary == 0L || mMessageDao.getMessageById(boundary)?.sessionId == sessionId) {
                "Summary boundary must reference a message in the same group chat"
            }
            mSummaryDao.insertOrReplace(
                data = GroupChatSummary(
                    sessionId = sessionId,
                    createTime = System.currentTimeMillis(),
                    content = summary.content.trim(),
                    coveredMessageId = boundary,
                )
            )
            latest = summary
            changed = true
        }
        // 全部版本与当前摘要相同时，原提问的上下文仍然有效。
        if (changed) mAppDatabase.getAgentRunDao()
            .invalidateWaitingForHistoryChange(ConversationRef.Group(sessionId))
    }

    /**
     * 只读取上一份已保存摘要，恢复草稿时不修改数据库。
     * @param sessionId 群聊会话 ID。
     * @param beforeSummaryId 当前历史游标，只读取此快照之前的摘要。
     * @return 上一份摘要，不存在时返回 null。
     */
    suspend fun getPreviousSummary(sessionId: Long, beforeSummaryId: Long): SummaryVersion? =
        mSummaryDao.getPreviousById(sessionId, beforeSummaryId)?.toSummaryVersion()

    /** 解析会话显式启用的世界书条目 ID。 */
    suspend fun getSessionLorebookEntryIds(session: GroupChatSession): List<Long> {
        return runCatching {
            mGson.fromJson(session.lorebookEntrySet, Array<Long>::class.java)
                ?.toList()
                .orEmpty()
        }.getOrDefault(emptyList())
    }

    /** 保存会话显式启用的世界书条目 ID，并去除重复项。 */
    suspend fun updateSessionLorebookEntryIds(sessionId: Long, entryIds: List<Long>) {
        mSessionDao.updateSessionLorebookEntryIds(sessionId, mGson.toJson(entryIds.distinct()))
    }

    /** 获取尚未被最新摘要覆盖的消息。 */
    suspend fun getMessagesAfterLatestSummary(sessionId: Long): List<GroupChatMessage> {
        val summary = mSummaryDao.getLatest(sessionId)
        return mMessageDao.getMessagesAfterId(sessionId, summary?.coveredMessageId ?: 0L)
    }

    /** 统计最新群聊摘要之后尚未覆盖的消息数量。 */
    suspend fun getUnsummarizedMessageCount(sessionId: Long): Int {
        return mAppDatabase.withTransaction {
            val summary = mSummaryDao.getLatest(sessionId)
            mMessageDao.getMessageCountAfterId(
                sessionId = sessionId,
                messageId = summary?.coveredMessageId ?: 0L,
            )
        }
    }

    /**
     * 判断回复前是否有可推进摘要覆盖边界的历史。
     * @param sessionId 群聊会话 ID。
     * @param protectedMessageId 本批触发消息 ID，缺省时保留会话末条原文。
     * @return 受保护范围之前仍有未覆盖消息时为 true。
     */
    suspend fun hasPreReplySummaryCandidates(
        sessionId: Long,
        protectedMessageId: Long?,
    ): Boolean {
        // 无固定边界时至少需要两条未覆盖消息，末条仍留给当前成员回复。
        if (protectedMessageId == null) return getUnsummarizedMessageCount(sessionId) > 1
        return mAppDatabase.withTransaction {
            val summary = mSummaryDao.getLatest(sessionId)
            mMessageDao.getSummaryMessageCandidates(
                sessionId = sessionId,
                afterMessageId = summary?.coveredMessageId ?: 0L,
                throughMessageId = protectedMessageId - 1,
                excludedMessageId = null,
                limit = 1,
            ).isNotEmpty()
        }
    }

    /** 一致读取摘要基线和消息附件，供网络请求完成后进行乐观校验。 */
    suspend fun getSummaryInputSnapshot(
        sessionId: Long,
        messageIds: List<Long>
    ): SummaryInputSnapshot =
        mAppDatabase.withTransaction {
            SummaryInputSnapshot(
                messages = getMessagesWithImages(messageIds),
                summaryVersion = mGson.toJson(mSummaryDao.getLatest(sessionId)),
            )
        }

    /** 新增摘要或更新指定摘要的内容与覆盖边界。 */
    suspend fun saveSummary(
        sessionId: Long,
        content: String,
        coveredMessageId: Long,
        summaryIdToUpdate: Long? = null,
        expectedSnapshot: SummaryInputSnapshot? = null,
    ): Long = mAppDatabase.withTransaction {
        if (expectedSnapshot != null) {
            val current = getSummaryInputSnapshot(
                sessionId = sessionId,
                messageIds = expectedSnapshot.messages.map { messageWithImages -> messageWithImages.key.messageId },
            )
            require(current == expectedSnapshot) { "Summary input changed, summarize again" }
        }
        // 重做只能覆盖同一会话中仍为当前版本的摘要。
        require(mMessageDao.getMessageById(coveredMessageId)?.sessionId == sessionId) {
            "Summary boundary must reference a message in the same group chat"
        }
        val now = System.currentTimeMillis()
        if (summaryIdToUpdate != null) {
            require(mSummaryDao.getLatest(sessionId)?.id == summaryIdToUpdate) {
                "Summary to update is no longer the latest snapshot"
            }
            mMemory.invalidateSources(summaryIds = listOf(summaryIdToUpdate), hardDelete = false)
            mSummaryDao.updateContent(summaryIdToUpdate, content, coveredMessageId, now)
            return@withTransaction summaryIdToUpdate
        }
        mSummaryDao.insertOrReplace(
            data = GroupChatSummary(
                sessionId = sessionId,
                createTime = now,
                content = content,
                coveredMessageId = coveredMessageId,
            ),
        )
    }

    /**
     * 保存用户编辑的当前摘要。
     *
     * 清空摘要时写入边界为 0 的空快照，使全部普通消息重新进入上下文。非空内容仅在
     * 当前快照已覆盖最后一条消息时原地更新，否则插入覆盖到最新消息的新快照。
     */
    suspend fun updateCurrentSummary(
        sessionId: Long,
        content: String,
        createTime: Long = System.currentTimeMillis(),
    ) {
        mAppDatabase.withTransaction {
            val latest = mSummaryDao.getLatest(sessionId)
            if (content.isBlank()) {
                if (latest?.coveredMessageId == 0L) {
                    mMemory.invalidateSources(summaryIds = listOf(latest.id), hardDelete = false)
                    mSummaryDao.updateContent(
                        id = latest.id,
                        content = "",
                        coveredMessageId = 0L,
                        createTime = createTime,
                    )
                    return@withTransaction
                }
                mSummaryDao.insertOrReplace(
                    data = GroupChatSummary(
                        sessionId = sessionId,
                        createTime = createTime,
                        content = "",
                        coveredMessageId = 0L,
                    ),
                )
                return@withTransaction
            }
            val latestMessageId = mMessageDao.getLatestMessage(sessionId)?.id ?: 0L
            if (latest != null && latest.coveredMessageId == latestMessageId) {
                mMemory.invalidateSources(summaryIds = listOf(latest.id), hardDelete = false)
                mSummaryDao.updateContent(
                    id = latest.id,
                    content = content,
                    coveredMessageId = latestMessageId,
                    createTime = createTime,
                )
            } else {
                mSummaryDao.insertOrReplace(
                    data = GroupChatSummary(
                        sessionId = sessionId,
                        createTime = createTime,
                        content = content,
                        coveredMessageId = latestMessageId,
                    ),
                )
            }
        }
    }

    /** 删除最新群聊摘要快照，使上一份摘要重新生效。 */
    suspend fun restorePreviousSummary(sessionId: Long): Boolean {
        return mAppDatabase.withTransaction {
            val latest = mSummaryDao.getLatest(sessionId) ?: return@withTransaction false
            val previous =
                mSummaryDao.getPreviousById(sessionId, latest.id) ?: return@withTransaction false
            mMemory.invalidateSources(summaryIds = listOf(latest.id))
            mSummaryDao.delete(latest)
            previous.id > 0L
        }
    }

    /** 在移除群聊前，按原消息主键清理图片引用和该会话所属的记忆。 */
    suspend fun deleteSession(id: Long) {
        mImages.mutate {
            mImages.deleteInTransaction(
                mutation = this,
                type = MessageType.Group,
                ids = mMessageDao.getMessageIdsBySessionId(id),
            )
            mMemory.conversationDeleted(MemoryTarget.Group(id))
            mSessionDao.deleteById(id)
        }
    }

    /** 获取群聊末条消息，不限定发言角色。 */
    suspend fun getLatestMessage(sessionId: Long): GroupChatMessage? {
        return mMessageDao.getLatestMessage(sessionId)
    }

    /** 读取当前群聊最近一条角色消息。 */
    suspend fun getLatestCharacterMessage(sessionId: Long): GroupChatMessage? {
        return mMessageDao.getLatestCharacterMessage(sessionId)
    }

    /** 根据主键读取一条群聊消息。 */
    suspend fun getMessageById(id: Long): GroupChatMessage? {
        return mMessageDao.getMessageById(id)
    }

    suspend fun getMessageCount(sessionId: Long): Int {
        return mMessageDao.getMessageCount(sessionId)
    }

    /** 补全群聊成员关系对应的角色卡，已被删除的角色不会进入业务聚合。 */
    private suspend fun getMemberData(sessionId: Long): List<GroupChatMemberData> {
        return mMemberDao.getMembers(sessionId).mapNotNull { relation ->
            mCharacterDao.getCharacterById(relation.characterId)?.let { character ->
                GroupChatMemberData(relation, character)
            }
        }
    }

    /** 将数据库倒序结果裁成页面需要的正序消息，并保留是否还有更早记录。 */
    private suspend fun List<GroupChatMessage>.toGroupChatMessagePage(
        pageSize: Int,
    ): GroupChatMessagePage {
        return GroupChatMessagePage(
            messages = take(pageSize).asReversed(),
            canLoadOlderMessages = size > pageSize,
            messageImages = getMessagesWithImages(take(pageSize).asReversed().map { it.id }),
        )
    }

}
