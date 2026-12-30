package me.kafuuneko.rpclient.libs.agent.runtime

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCodec
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposalEvidenceRef
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposedWrite
import me.kafuuneko.rpclient.libs.groupchat.GroupChatMacros
import me.kafuuneko.rpclient.libs.groupchat.cardMembers
import me.kafuuneko.rpclient.libs.groupchat.renderGroupMacros
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryRestoreValidator
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.prompt.CaptionSlot
import me.kafuuneko.rpclient.libs.regex.RegexScriptRuntime
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.LorebookEntry
import me.kafuuneko.rpclient.libs.room.model.MessageType
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.ContentSearchRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.libs.search.SearchCursor
import me.kafuuneko.rpclient.libs.search.SearchEngineKind
import me.kafuuneko.rpclient.libs.search.SearchKind
import me.kafuuneko.rpclient.libs.search.SearchRequest
import me.kafuuneko.rpclient.libs.search.SearchScope
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 内置工具的数据边界，只暴露当前运行获准的会话、角色和实际人设。
 * - 读取与分页复用领域仓库；消息归属和证据在写入事务中再次校验。
 * - 待生成剧情的写入仅存提案，最终正文接受后才绑定真实消息来源。
 */
class AgentLocalDataRepository(
    private val mDatabase: AppDatabase,
    private val mChats: ChatRepository,
    private val mGroups: GroupChatRepository,
    private val mLorebooks: LorebookRepository,
    private val mMemories: MemoryRepository,
    private val mSearch: ContentSearchRepository,
    private val mRuns: AgentRunRepository,
) {
    /**
     * 读取当前会话准许的世界书条目，执行时重新核对启用状态。
     *
     * @param context 本次调用的授权上下文。
     * @return 当前身份可读取的世界书条目。
     */
    suspend fun lore(context: ToolExecutionContext): List<LorebookEntry> {
        val conversation = context.token.conversation
        val ids = when (conversation) {
            is ConversationRef.Single -> mChats.getSessionLorebookEntryIds(
                requireNotNull(
                    mChats.getSessionById(
                        conversation.id
                    )
                )
            )

            is ConversationRef.Group -> mGroups.getSessionLorebookEntryIds(
                requireNotNull(
                    mDatabase.getGroupChatSessionDao().getSessionById(conversation.id)
                )
            )
        }.toSet()
        val characterBooks = when (conversation) {
            // 单聊创建时已将角色书条目加入会话，重新合并整本书会恢复用户取消的条目。
            is ConversationRef.Single -> emptySet<Long>()

            is ConversationRef.Group -> {
                val session = requireNotNull(mGroups.getSessionById(conversation.id))
                val members = mDatabase.getGroupChatMemberDao().getMembers(conversation.id)
                    .mapNotNull { member ->
                        mDatabase.getCharacterDao().getCharacterById(member.characterId)
                            ?.let { GroupChatMemberData(member, it) }
                    }
                val speaker = requireNotNull(
                    mDatabase.getCharacterDao().getCharacterById(context.characterId)
                )
                session.cardMembers(members, speaker).map { it.character.characterLorebookId }
                    .toSet()
            }
        }
        // 只加载已授权的条目和角色书，避免每次工具读取遍历整个世界书仓库。
        val entries = mLorebooks.getVisibleEntries(ids, characterBooks)
        // 单聊仅替换一条回复，群聊还要排除重生成目标之后的发言。
        val boundary = context.token.replacingMessageId
        val count = when (conversation) {
            is ConversationRef.Single -> {
                val total = mDatabase.getChatMessageDao()
                    .getMessageCountAfterId(sessionId = conversation.id, coveredMessageId = 0)
                if (boundary == null) total else total - 1
            }

            is ConversationRef.Group -> {
                val dao = mDatabase.getGroupChatMessageDao()
                if (boundary == null) dao.getMessageCount(conversation.id)
                else dao.countBefore(sessionId = conversation.id, boundary = boundary)
            }
        }
        val macros = macros(context)
        fun expand(text: String): String = renderGroupMacros(text, macros)
        return entries
            .filter {
                !it.disabled && (it.constant || it.probability > 0) && (it.delay ?: 0) <= count
            }
            .map { it.copy(name = expand(it.name), content = expand(it.content)) }
    }

    /**
     * 按重生成边界过滤摘要，两个会话域的主键独立。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param before 向前读取的排他消息边界，空值表示从最新记录开始。
     * @return 当前可见摘要的标识及正文。
     */
    suspend fun summary(conversation: ConversationRef, before: Long?): Pair<Long, String> =
        when (conversation) {
            is ConversationRef.Single -> mDatabase.getChatMessageDao()
                .agentSummary(conversation.id, before)?.let { it.id to it.content }

            is ConversationRef.Group -> mDatabase.getGroupChatSummaryDao()
                .agentSummary(conversation.id, before)?.let { it.id to it.content }
        } ?: (0L to "")

    /**
     * 使用运行的人设、会话覆盖和人物卡构造可见姓名与世界书宏。
     *
     * @param context 本次调用的授权上下文。
     * @return 固定当前角色和人设后的宏变量映射。
     */
    suspend fun macros(context: ToolExecutionContext): Map<String, String> {
        // 宏使用本轮固定的角色与人设，避免等待期间切换身份污染结果。
        val character =
            requireNotNull(mDatabase.getCharacterDao().getCharacterById(context.characterId))
        val persona = mDatabase.getUserPersonaDao().get(context.personaId)
        return when (val ref = context.token.conversation) {
            is ConversationRef.Single -> {
                val chat = requireNotNull(mChats.getSessionById(ref.id))
                val user = persona.withOverrides(chat.userName, chat.userDescription)
                RegexScriptRuntime.macros(
                    user.name,
                    character.name,
                    user.description,
                    character.scenario
                )
            }

            is ConversationRef.Group -> {
                val group = requireNotNull(mGroups.getSessionById(ref.id))
                GroupChatMacros(
                    group,
                    mGroups.getMembers(ref.id),
                    persona.withOverrides(group.userName, group.userDescription),
                    character
                ).forCharacter()
            }
        }
    }

    /**
     * 仅返回附件数量供模型识别纯图消息，图片内容仍由多模态输入处理。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param ids 需要统计附件的消息主键集合。
     * @return 按消息主键索引的附件数量。
     */
    suspend fun imageCounts(conversation: ConversationRef, ids: List<Long>): Map<Long, Int> {
        val type =
            if (conversation is ConversationRef.Single) MessageType.Single else MessageType.Group
        return mDatabase.getMessageImageDao().getByMessages(type, ids).groupingBy { it.messageId }
            .eachCount()
    }

    /**
     * 按附件顺序读取本地描述。哈希仅用于匹配正文引用，工具不得返回文件标识。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param ids 需要查询附件的消息主键集合。
     * @return 按消息主键索引的附件描述，未识别的图片保留空描述。
     */
    suspend fun imageSlots(
        conversation: ConversationRef,
        ids: List<Long>,
    ): Map<Long, List<CaptionSlot>> {
        if (ids.isEmpty()) return emptyMap()
        val type =
            if (conversation is ConversationRef.Single) MessageType.Single else MessageType.Group
        val attachments = ids.distinct().chunked(250).flatMap { batch ->
            mDatabase.getMessageImageDao().getByMessages(type, batch)
        }
        if (attachments.isEmpty()) return emptyMap()
        // 分批读取文件索引以规避 SQLite 绑定参数数量上限，保持按 position 排序。
        val uuids = attachments.map { it.imageUuid }.distinct()
        val filesByUuid = uuids.chunked(250)
            .flatMap { batch -> mDatabase.getFileDao().getByUuids(batch) }
            .associateBy { it.uuid }
        return attachments
            .groupBy { it.messageId }
            .mapValues { (_, items) ->
                items.map { item ->
                    CaptionSlot(hash = filesByUuid[item.imageUuid]?.hash, caption = item.caption)
                }
            }
    }

    /**
     * 搜索范围固定在当前会话，游标含索引版本，不接受模型指定其他会话。
     *
     * @param context 本次调用的授权上下文。
     * @param query 检索聊天记录的关键词。
     * @param cursor 上一页返回的续读位置。
     * @return 已限制返回规模的聊天记录搜索页。
     */
    suspend fun searchChat(
        context: ToolExecutionContext,
        query: String,
        cursor: JsonObject?
    ): ToolResult.Success {
        val conversation = context.token.conversation
        // 仅在当前会话正文中执行分页检索，透传带索引版本的游标。
        val page = mSearch.search(
            SearchRequest(
                query,
                if (conversation is ConversationRef.Single) SearchKind.Chat else SearchKind.Group,
                SearchScope.Body,
                conversation.id
            ), cursor?.let {
                SearchCursor(
                    it["revision"].asLong,
                    it["phase"].asInt,
                    it["time"].asLong,
                    it["kind"].asInt,
                    it["id"].asLong,
                    it["sourceId"].asLong,
                    SearchEngineKind.valueOf(it["engine"].asString),
                    it["session"].asString
                )
            })
        // 仅编码下一页游标与截断后的摘要片段，避免暴露整条原始消息。
        val next = page.next?.let {
            jsonObject(
                "revision" to it.revision,
                "phase" to it.phase,
                "time" to it.time,
                "kind" to it.kind,
                "id" to it.id,
                "sourceId" to it.sourceId,
                "engine" to it.engine.name,
                "session" to it.session
            )
        }?.toString()
        return ToolResult.Success(
            jsonObject(
                "items" to jsonArray(
                    page.hits.filterNot {
                        conversation.excludes(
                            it.sourceId,
                            context.token.replacingMessageId
                        )
                    }.take(20)
                        .map {
                            jsonObject(
                                "messageId" to it.sourceId,
                                "excerpt" to it.snippet.take(250)
                            )
                        }), "complete" to page.complete
            ), truncated = next != null, nextCursor = next
        )
    }

    /**
     * 读取当前会话的一条已提交消息，摘要和空占位不作为证据。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param id 当前会话内的消息主键。
     * @return 通过会话归属检查的消息。
     */
    suspend fun message(conversation: ConversationRef, id: Long): AgentMessage =
        when (conversation) {
            is ConversationRef.Single -> mDatabase.getChatMessageDao().getMessageById(id)
                ?.takeIf { it.sessionId == conversation.id && it.source.name != "Summary" }
                ?.let { AgentMessage(it.id, it.source.name == "User", it.content) }

            is ConversationRef.Group -> mDatabase.getGroupChatMessageDao().getMessageById(id)
                ?.takeIf { it.sessionId == conversation.id }
                ?.toAgentMessage()
        }?.takeIf { it.content.isNotBlank() || id in imageCounts(conversation, listOf(id)) }
            ?: throw ToolPreparationException(ToolErrorCode.MESSAGE_NOT_VISIBLE)

    /**
     * 以锚点时间读取有限上下文，禁止把整段历史载入内存。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param id 当前会话内的消息主键。
     * @param context 本次调用的授权上下文。
     * @param excludedMessageId 重生成时要排除的消息主键。
     * @return 围绕锚点、按时间排序的消息。
     */
    suspend fun messageWindow(
        conversation: ConversationRef,
        id: Long,
        context: Int,
        excludedMessageId: Long? = null,
    ): List<AgentMessage> {
        require(context in 0..5) { "Invalid message context" }
        // 先验证锚点消息归属当前会话，再按窗口范围拉取邻近消息主键。
        if (conversation.excludes(id, excludedMessageId)) throw ToolPreparationException(
            ToolErrorCode.MESSAGE_NOT_VISIBLE
        )
        val anchor = message(conversation, id)
        if (context == 0) return listOf(anchor)
        val ids = when (conversation) {
            is ConversationRef.Single -> mDatabase.getChatMessageDao()
                .agentWindow(conversation.id, id, context)

            is ConversationRef.Group -> mDatabase.getGroupChatMessageDao()
                .agentWindow(conversation.id, id, context)
        }
        return ids.filterNot { conversation.excludes(it, excludedMessageId) }
            .mapNotNull { messageId ->
                runCatching {
                    message(
                        conversation,
                        messageId
                    )
                }.getOrNull()
            }
    }

    /**
     * 读取最近窗口，指定向前翻页的锚点必须属于当前会话。
     *
     * @param context 本次调用的授权上下文。
     * @param before 向前读取的排他消息边界，空值表示从最新记录开始。
     * @param limit 允许返回的最大条数。
     * @return 按查询边界筛选的最近消息。
     */
    suspend fun recentMessages(
        context: ToolExecutionContext,
        before: Long?,
        limit: Int
    ): List<AgentMessage> {
        val conversation = context.token.conversation
        val excluded = context.token.replacingMessageId ?: 0L
        // 先核实翻页锚点归属，避免其他会话或被替换消息影响当前窗口。
        if (before != null) {
            if (conversation.excludes(
                    before,
                    context.token.replacingMessageId
                )
            ) throw ToolPreparationException(ToolErrorCode.MESSAGE_NOT_VISIBLE)
            message(conversation, before)
        }
        return when (conversation) {
            is ConversationRef.Single -> mDatabase.getChatMessageDao()
                .agentRecent(conversation.id, before, excluded, limit)
                .map { AgentMessage(it.id, it.source.name == "User", it.content) }

            is ConversationRef.Group -> mDatabase.getGroupChatMessageDao()
                .agentRecent(conversation.id, before, excluded, limit)
                .map { it.toAgentMessage() }
        }.asReversed()
    }

    /** 在重生成首次召回前记录修订边界，后续只对回滚范围内的候选检查此边界。 */
    internal suspend fun latestMemoryRevisionId(): Long =
        mDatabase.getMemoryDao().latestRevisionId()

    /**
     * SQL 先过滤会话、人设和当前角色，不能通过物理主键读取其他成员私有记忆。
     *
     * @param context 本次调用的授权上下文。
     * @param requireAutoRecall 是否要求会话开启自动召回开关；初始预注入传 true，工具主动检索传 false。
     * @return 当前身份与发言角色可见的记忆候选。
     */
    suspend fun memories(
        context: ToolExecutionContext,
        requireAutoRecall: Boolean = false,
    ): List<MemoryEntry> =
        mMemories.recallCandidates(
            target = target(context),
            speakerId = context.characterId,
            personaId = context.personaId,
            excludedMessageId = context.token.replacingMessageId ?: 0,
            requireAutoRecall = requireAutoRecall,
        )

    /**
     * 查询已完成调用里的未提交强类型提案，检查点缺失必须停止，不能重算副作用。
     *
     * @param runId 所属运行的唯一标识。
     * @return 当前运行尚待处理的变更提案。
     */
    suspend fun proposals(runId: String): List<LocalProposal> =
        proposedWrites(runId).map { it.proposal }

    /** 读取待提交提案和当时调用的工具身份，供最终写入按当前策略落库。 */
    internal suspend fun proposedWrites(runId: String): List<ProposedWrite> {
        // 在正文提交事务外核验本机载荷并解码为强类型提案，缺失时不能重新执行写入。
        return mDatabase.getAgentRunDao().invocations(runId)
            .filter { it.writeDisposition == ToolWriteDisposition.Proposed.name }
            .map { invocation ->
                val payload = mRuns.readCheckpoint(runId, invocation.id)
                    ?: error("Proposal checkpoint missing")
                val rawProposal = payload.getAsJsonObject("proposal")
                val proposal = LocalProposalCodec.decode(rawProposal)
                ProposedWrite(
                    runId = runId,
                    invocationIds = listOf(invocation.id),
                    toolId = invocation.toolId,
                    writesMemory = payload["writesMemory"].asBoolean,
                    confirmationGranted = invocation.confirmationGranted,
                    proposal = proposal,
                )
            }.groupBy { write ->
                write.proposal.proposalId.ifBlank {
                    AgentJson.canonical(LocalProposalCodec.encode(write.proposal))
                }
            }
            .values.map { copies ->
                copies.first().copy(invocationIds = copies.flatMap { it.invocationIds })
            }
    }

    /**
     * 指定历史来源时冻结其指纹，省略来源时由最终回复提供楼层。
     *
     * @param context 本次调用的授权上下文。
     * @param sourceMessageId 历史消息主键；为 0 表示绑定到最终提交的角色回复。
     * @return 冻结指纹后的历史消息引用，绑定到最终回复时返回空。
     */
    suspend fun bindEvidence(
        context: ToolExecutionContext,
        sourceMessageId: Long,
    ): ProposalEvidenceRef? {
        if (sourceMessageId == 0L) return null
        if (context.token.replacingMessageId?.let { sourceMessageId >= it } == true) {
            throw ToolPreparationException(ToolErrorCode.MESSAGE_NOT_VISIBLE)
        }
        val source = message(context.token.conversation, sourceMessageId)
        return ProposalEvidenceRef(
            sourceMessageId = sourceMessageId,
            sourceFingerprint = MemoryRestoreValidator.fingerprint(source.content),
        )
    }

    /**
     * 重新核实当前会话、来源楼层与指纹；暂存后的编辑或删除会使该条依据失效。
     *
     * @param context 本次调用的授权上下文。
     * @param evidence 提案冻结的历史消息依据，为空时核验最终提交的角色回复。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 仍符合证据指纹的消息，已失效时为空。
     */
    suspend fun proposalSource(
        context: ToolExecutionContext,
        evidence: ProposalEvidenceRef?,
        finalMessageId: Long,
    ): AgentMessage? {
        // 历史依据必须早于本轮最终回复，且仍能通过原始内容指纹校验。
        val historicalId = evidence?.sourceMessageId?.takeIf { it > 0L }
        if (historicalId != null && historicalId >= finalMessageId) return null
        val source = try {
            message(context.token.conversation, historicalId ?: finalMessageId)
        } catch (_: ToolPreparationException) {
            return null
        }
        return source.takeIf {
            historicalId == null ||
                evidence.sourceFingerprint == MemoryRestoreValidator.fingerprint(it.content)
        }
    }

    /**
     * 将客户端授权身份转换为记忆范围，不接受模型覆盖。
     *
     * @param context 本次调用的授权上下文。
     * @return 由运行令牌确定的记忆访问范围。
     */
    fun target(context: ToolExecutionContext): MemoryTarget =
        when (val conversation = context.token.conversation) {
            is ConversationRef.Single -> MemoryTarget.Chat(conversation.id)
            is ConversationRef.Group -> MemoryTarget.Group(conversation.id)
        }

    companion object {
        private val SURROUNDING_QUOTE_PAIRS = listOf(
            '"' to '"',
            '\'' to '\'',
            '“' to '”',
            '‘' to '’',
            '「' to '」',
            '『' to '』',
        )

        /**
         * 核验证据摘录是否为目标原文的逐字子串，仅容忍首尾空白或单层包裹引号，绝不接受改写。
         *
         * @param content 已提交消息或已接受回复的原文
         * @param quote 模型提供的证据摘录
         * @return 命中的逐字原文子串；未命中时返回 null
         */
        internal fun matchEvidenceQuote(content: String, quote: String): String? {
            if (content.isBlank() || quote.isBlank()) return null
            return evidenceQuoteCandidates(quote).firstOrNull { candidate ->
                content.contains(candidate)
            }
        }

        private fun evidenceQuoteCandidates(quote: String): List<String> {
            val candidates = linkedSetOf<String>()

            // 优先保持原串匹配，再尝试规范换行、去首尾空白及剥离单层外引号。
            fun addIfValid(value: String) {
                if (value.isNotBlank()) candidates.add(value)
            }
            addIfValid(quote)
            val normalizedNewlines = quote.replace("\r\n", "\n")
            addIfValid(normalizedNewlines)
            val trimmed = normalizedNewlines.trim()
            addIfValid(trimmed)
            for ((open, close) in SURROUNDING_QUOTE_PAIRS) {
                if (trimmed.length >= 2 && trimmed.first() == open && trimmed.last() == close) {
                    addIfValid(trimmed.substring(1, trimmed.length - 1).trim())
                }
            }
            return candidates.toList()
        }
    }
}

/** 证据校验使用原文，不将处理后的展示正则文本当作已提交事实。 */
data class AgentMessage(
    val id: Long,
    val user: Boolean,
    val content: String,
    val speaker: String? = null,
    val speakerCharacterId: Long? = null,
)

private fun ConversationRef.excludes(id: Long, boundary: Long?): Boolean =
    boundary != null && (id == boundary || this is ConversationRef.Group && id > boundary)

private fun GroupChatMessage.toAgentMessage(): AgentMessage {
    val user = source == GroupChatMessage.Source.User
    return AgentMessage(
        id,
        user,
        content,
        speakerNameSnapshot.takeIf { it.isNotBlank() },
        speakerCharacterId
    )
}
