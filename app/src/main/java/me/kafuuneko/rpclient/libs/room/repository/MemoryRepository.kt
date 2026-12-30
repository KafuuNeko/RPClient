package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.withTransaction
import java.util.TreeMap
import java.util.UUID
import kotlinx.coroutines.flow.map
import me.kafuuneko.rpclient.libs.memory.MemoryConflictException
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryPackage
import me.kafuuneko.rpclient.libs.memory.MemoryPackageCodec
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRollbackSource
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.memory.MemoryTargetMissingException
import me.kafuuneko.rpclient.libs.memory.MemoryWriteValidator
import me.kafuuneko.rpclient.libs.memory.PortableMemory
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.MemoryContent
import me.kafuuneko.rpclient.libs.room.entity.MemoryEntity
import me.kafuuneko.rpclient.libs.room.entity.MemoryFields
import me.kafuuneko.rpclient.libs.room.entity.MemoryRevisionEntity
import me.kafuuneko.rpclient.libs.room.entity.MemoryRevisionFields
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceEntity
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceFields

/** 目标标题、合法私有读者和实际人设，供编辑器及授权共同使用。 */
data class MemoryTargetInfo(
    val title: String,
    val characters: List<MemoryOwner>,
    val personaId: Long?,
    val inherit: Boolean = true,
    val recall: Boolean = false,
)

/** 角色身份与展示快照，名称不参与授权。 */
data class MemoryOwner(val id: Long, val name: String)

/** 编辑器可查看的不可变修订及其完整证据。 */
data class MemoryRevisionDetail(
    val fields: MemoryRevisionFields,
    val effectiveAfterMessageId: Long,
    val sources: List<MemorySourceFields>,
)

/**
 * 独立记忆仓库，不依赖 Agent、页面或模型网络请求。
 * - 统一 DAO 按宿主键隔离目标校验、版本比较、来源及修订事务。
 * - 管理者读取与模型可见性分别处理，私有范围始终按实际发言者过滤。
 * - 条目主表不使用 REPLACE，跨会话并发修改由 expectedRevision 仲裁。
 */
class MemoryRepository(private val mDatabase: AppDatabase) {
    private val mDao = mDatabase.getMemoryDao()

    /**
     * 订阅记忆管理页可选择的单聊和群聊概览，包含记忆计数、归属与记忆开关状态。
     *
     * @return 按会话范围聚合的实时概览流
     */
    fun observeConversations() = mDao.observeConversations()

    /**
     * 返回含零条角色的目录，包含角色通用记忆与关联单聊聚合统计，改名或保存后自动刷新。
     *
     * @return 全部角色及其记忆聚合统计的实时流
     */
    fun observeCharacters() = mDao.observeCharacters()

    /**
     * 管理页读取当前目标；会话编辑器只展示当前实际人设可用条目。
     *
     * @param target 观察的记忆范围目标（角色、单聊或群聊）
     * @return 按置顶、重要度和主键降序排列的实时条目流
     */
    fun observeEntries(target: MemoryTarget) = mDatabase.invalidationTracker.createFlow(
        "memories",
        "memory_sources",
        "character",
        "chat_sessions",
        "group_chat_sessions",
        "group_chat_members",
        "user_personas",
        "user_persona_settings",
    ).map {
        // 每次关联表失效后在事务内复核目标人设并重新排序输出条目列表。
        mDatabase.withTransaction {
            val info = targetInfo(target)
            mDao.list(target.ownerKey).map { it.entry() }
                .filter { entry ->
                    target is MemoryTarget.Character ||
                        entry.fields.personaId == null ||
                        entry.fields.personaId == info.personaId
                }
                .sortedWith(
                    compareByDescending<MemoryEntry> { it.fields.content.pinned }
                        .thenByDescending { it.fields.content.importance }
                        .thenByDescending { it.ref.id },
                )
        }
    }

    /**
     * 返回已持久化的人设选项，禁止把跟随默认占位值写入记忆。
     *
     * @return 已持久化的用户人设选项列表
     */
    suspend fun personas() = mDatabase.getUserPersonaDao().list()

    /**
     * 判断跨会话记忆的目标角色是否需要在名称后附加编号。
     *
     * @param name 目标角色的完整名称。
     * @return 全库存在同名角色卡时返回真。
     */
    suspend fun hasDuplicateCharacterName(name: String): Boolean =
        mDatabase.getCharacterDao().countCharactersByName(name) > 1

    /**
     * 读取并复核目标，已删除的页面不能继续保存到其他范围。
     *
     * @param target 类别及真实正 ID
     * @return 当前标题、读者与人设
     */
    suspend fun targetInfo(target: MemoryTarget): MemoryTargetInfo = mDatabase.withTransaction {
        require(target.id > 0) { "Invalid memory target" }
        // 每次进入和写入都查询实际所有者，不信任页面持有的旧标题或成员。
        when (target) {
            is MemoryTarget.Character -> {
                // 校验角色仍存在并返回单角色拥有者信息。
                val character = mDatabase.getCharacterDao().getCharacterById(target.id)
                    ?: throw MemoryTargetMissingException()
                MemoryTargetInfo(
                    title = character.name,
                    characters = listOf(MemoryOwner(id = character.id, name = character.name)),
                    personaId = null,
                )
            }

            is MemoryTarget.Chat -> {
                // 校验单聊会话与绑定角色均存在，并解析会话实际人设与记忆开关。
                val session = mDatabase.getChatSessionDao().getSessionById(target.id)
                    ?: throw MemoryTargetMissingException()
                val character = mDatabase.getCharacterDao().getCharacterById(session.characterId)
                    ?: throw MemoryTargetMissingException()
                MemoryTargetInfo(
                    title = session.title,
                    characters = listOf(MemoryOwner(id = character.id, name = character.name)),
                    personaId = persona(session.userPersonaId),
                    inherit = session.inheritCharacterMemory,
                    recall = session.autoRecallMemory,
                )
            }

            is MemoryTarget.Group -> {
                // 校验群聊会话及全部在群成员仍存在，并解析群聊实际人设与记忆开关。
                val session = mDatabase.getGroupChatSessionDao().getSessionById(target.id)
                    ?: throw MemoryTargetMissingException()
                val characters = mDatabase.getGroupChatMemberDao().getMembers(target.id)
                    .map { member ->
                        val character =
                            mDatabase.getCharacterDao().getCharacterById(member.characterId)
                                ?: throw MemoryTargetMissingException()
                        MemoryOwner(id = character.id, name = character.name)
                    }
                MemoryTargetInfo(
                    title = session.title,
                    characters = characters,
                    personaId = persona(session.userPersonaId),
                    inherit = session.inheritCharacterMemory,
                    recall = session.autoRecallMemory,
                )
            }
        }
    }

    /**
     * 手动保存条目，正文变更或明确恢复生效会追加独立用户证据。
     *
     * @param target 编辑器目标
     * @param draft 当前正文和元数据
     * @param ref 修改时的完整跨表引用，新建时为空
     * @param expectedRevision 修改所依据的版本，新建时为零
     * @return 提交后的完整条目
     */
    suspend fun save(
        target: MemoryTarget,
        draft: MemoryDraft,
        ref: MemoryRef? = null,
        expectedRevision: Long = 0,
    ): MemoryEntry = saveInternal(target, draft, ref, expectedRevision)

    /** 由工具层提供已经核验的消息证据，避免把模型写入冒充用户手动确认。 */
    internal suspend fun saveAgent(
        target: MemoryTarget, draft: MemoryDraft, ref: MemoryRef?, expectedRevision: Long,
        evidence: List<MemorySourceFields>,
        floorMessageId: Long? = null,
    ): MemoryEntry {
        require(evidence.isNotEmpty()) { "Agent memory requires evidence" }
        evidence.forEach(MemoryWriteValidator::validateSource)
        return saveInternal(target, draft, ref, expectedRevision, evidence, floorMessageId)
    }

    /**
     * 在同一事务内校验记忆身份，保存内容、修订和证据。
     * - 既有记录通过条件更新防止过期编辑覆盖新版本。
     * - 区分用户编辑与工具写入，保留后续楼层撤回所需的来源。
     * @param target 记忆所属范围。
     * @param draft 待保存的内容与受众。
     * @param ref 既有记忆引用，新建时为空。
     * @param expectedRevision 编辑开始时的修订号。
     * @param agentEvidence 工具写入提供的证据。
     * @param floorMessageId 工具写入对应的消息楼层。
     * @return 持久化后的记忆条目。
     */
    private suspend fun saveInternal(
        target: MemoryTarget, draft: MemoryDraft, ref: MemoryRef?, expectedRevision: Long,
        agentEvidence: List<MemorySourceFields>? = null,
        floorMessageId: Long? = null,
    ): MemoryEntry = mDatabase.withTransaction {
        // 前置校验目标、受众、版本号及身份不可在普通编辑中隐式更改。
        require(ref != null || expectedRevision == 0L) { "New memory cannot have a revision" }
        val info = targetInfo(target)
        validateAudience(target, info, draft)

        val old = ref?.let { owned(target, it) }
        if (old != null && old.fields.currentRevision != expectedRevision) {
            throw MemoryConflictException()
        }
        require(
            old == null || (
                old.fields.personaId == draft.personaId &&
                    old.privateCharacterId == draft.privateCharacterId &&
                    old.overrideCharacterMemoryId == draft.overrideCharacterMemoryId
                ),
        ) { "Memory identity requires explicit scope change" }
        // 组装新旧快照字段并执行共享正文及槽位键校验。
        val now = System.currentTimeMillis()
        val overrideEntry =
            draft.overrideCharacterMemoryId?.let { characterEntry(it) }
        val content = MemoryContent(
            body = draft.body,
            kind = draft.kind.name,
            status = draft.status.name,
            importance = draft.importance,
            pinned = draft.pinned,
        )
        // 身份固定后以条件 UPDATE 推进版本，修订与证据失败时整个事务回滚。
        val fields = old?.fields?.copy(
            content = content,
            currentRevision = expectedRevision + 1,
            updatedAt = now,
        ) ?: MemoryFields(
            uuid = UUID.randomUUID().toString(),
            personaId = draft.personaId,
            subjectKey = overrideEntry?.fields?.subjectKey ?: "self",
            factKey = overrideEntry?.fields?.factKey ?: UUID.randomUUID().toString(),
            slotKey = MemoryWriteValidator.slotKey(draft.personaId, draft.privateCharacterId),
            content = content,
            createdAt = now,
            updatedAt = now,
        )
        MemoryWriteValidator.validate(fields, draft.privateCharacterId)
        val id = if (old == null) {
            insertEntry(
                target = target,
                privateId = draft.privateCharacterId,
                overrideId = draft.overrideCharacterMemoryId,
                fields = fields,
            )
        } else {
            if (updateContent(old.ref.id, expectedRevision, content, now) != 1) {
                throw MemoryConflictException()
            }
            old.ref.id
        }
        // 新建、正文修改或从非生效恢复为生效时追加独立用户证据，仅改元数据沿用旧证据。
        val evidence = writeEvidence(draft, old, now, agentEvidence)
        appendRevision(
            id = id,
            fields = fields,
            boundary = floorMessageId ?: boundary(target),
            sources = evidence,
            origin = if (agentEvidence == null) "UserEdit" else "AgentTool",
            overrideUuid = overrideEntry?.fields?.uuid,
        )
        requireNotNull(mDao.get(id)).entry()
    }

    /** 保留仍有效的独立证据，同一来源使用最长摘录。 */
    private suspend fun writeEvidence(
        draft: MemoryDraft, old: MemoryEntry?, now: Long, agentEvidence: List<MemorySourceFields>?,
    ): List<MemorySourceFields> {
        val existingSources = old?.let { currentSources(it) }.orEmpty()
        val confirmsBody = old == null ||
            old.fields.content.body != draft.body ||
            (old.fields.content.status != MemoryStatus.Active.name && draft.status == MemoryStatus.Active)
        // 同一事实的工具 upsert 合并独立证据；正文修正仍使用本次新依据。
        return if (agentEvidence != null) {
            val retained = existingSources.filter { it.valid }
                .takeIf { old?.fields?.content?.body == draft.body && draft.status == MemoryStatus.Active }
                .orEmpty()
            (retained + agentEvidence).groupBy { it.sourceKind to it.sourceKey }
                .values.map { excerpts -> excerpts.maxBy { it.quote.length } }
        } else if (confirmsBody) listOf(userEvidence(now)) else existingSources
    }

    /**
     * 在一个事务中捕获当前目标的完整条目、修订及来源。
     *
     * @param target 待导出的记忆范围目标
     * @return 通过格式自检的记忆便携包 JSON 字符串
     */
    suspend fun exportPackage(target: MemoryTarget): String = mDatabase.withTransaction {
        // 读取当前目标的合法拥有者及按会话人设过滤后的记忆列表。
        val info = targetInfo(target)
        val entries = mDao.list(target.ownerKey).map { it.entry() }.filter { entry ->
            target is MemoryTarget.Character ||
                entry.fields.personaId == null ||
                entry.fields.personaId == info.personaId
        }
        // 附带局部覆盖目标 UUID 及完整修订历史，封装为便携条目。
        val data = entries.map { entry ->
            val overrideUuid = entry.overrideCharacterMemoryId?.let {
                characterEntry(it)?.fields?.uuid
            }
            PortableMemory(
                fields = entry.fields,
                privateId = entry.privateCharacterId,
                overrideUuid = overrideUuid,
                history = history(target, entry.ref),
            )
        }
        // 人设名称仅供导入映射使用，不附带本次条目及历史未引用的设备身份。
        val referencedPersonaIds = data.flatMap { entry ->
            listOfNotNull(entry.fields.personaId) +
                entry.history.mapNotNull { revision -> revision.fields.snapshotPersonaId }
        }.toSet()
        // 编码并自检整个便携包后返回 JSON 快照。
        MemoryPackageCodec.encode(
            MemoryPackage(
                table = target.table,
                ownerId = target.id,
                owners = info.characters.associate { it.id to it.name },
                personas = personas().filter { it.id in referencedPersonaIds }
                    .associate { it.id to it.name },
                entries = data,
            ),
        )
    }

    /**
     * 显式映射目标、人设与成员后原子导入；同 UUID 重导入不增加条目。
     * - 外部消息 ID 保留在来源标识中，绝不直接绑定本机同号消息。
     * - 已有 UUID 的不同正文或范围视作冲突，不静默覆盖本地修改。
     * - 会话修订统一以本机导入时的最新消息为生效边界。
     *
     * @param target 本机导入目标范围
     * @param data 已解析并通过格式校验的便携包
     * @param personaMap 外部人设 ID 到本机人设 ID 的显式映射表
     * @param memberMap 外部角色成员 ID 到本机成员 ID 的显式映射表
     * @return 本次实际新写入的条目数量
     */
    suspend fun importPackage(
        target: MemoryTarget,
        data: MemoryPackage,
        personaMap: Map<Long, Long>,
        memberMap: Map<Long, Long>,
    ): Int {
        // 校验传入对象后才占用数据库写锁。
        MemoryPackageCodec.validate(data)
        return mDatabase.withTransaction {
            require(data.table == target.table) { "Memory package target type mismatch" }
            val info = targetInfo(target)
            val importBoundary = boundary(target)

            var count = 0
            // 逐条解析映射关系并原子写入主表、历史修订与降级后的外部证据。
            data.entries.forEach { portable ->
                if (importSingleEntry(
                        target = target,
                        info = info,
                        data = data,
                        portable = portable,
                        personaMap = personaMap,
                        memberMap = memberMap,
                        importBoundary = importBoundary,
                    )
                ) {
                    count++
                }
            }
            count
        }
    }

    /** 导入单条便携记忆及其修订历史；若同 UUID 已存在且完全一致则跳过并返回 false。 */
    private suspend fun importSingleEntry(
        target: MemoryTarget,
        info: MemoryTargetInfo,
        data: MemoryPackage,
        portable: PortableMemory,
        personaMap: Map<Long, Long>,
        memberMap: Map<Long, Long>,
        importBoundary: Long,
    ): Boolean {
        // 将外部人设、私有成员及覆盖目标 UUID 全部解析为本机真实主键并校验归属。
        val personaId = portable.fields.personaId?.let {
            requireNotNull(personaMap[it]) { "Missing persona mapping" }
        }
        val privateId = portable.privateId?.let {
            requireNotNull(memberMap[it]) { "Missing member mapping" }
        }
        val override = portable.overrideUuid?.let {
            requireNotNull(mDao.byUuid(it)?.takeIf { row -> row.characterId != null }?.entry()) {
                "Missing override target"
            }
        }
        validateAudience(
            target = target,
            info = info,
            draft = MemoryDraft(
                body = portable.fields.content.body,
                personaId = personaId,
                privateCharacterId = privateId,
                overrideCharacterMemoryId = override?.ref?.id,
            ),
        )
        val fields = portable.fields.copy(
            personaId = personaId,
            slotKey = MemoryWriteValidator.slotKey(personaId, privateId),
        )
        MemoryWriteValidator.validate(fields, privateId)
        if (override != null) {
            require(
                fields.subjectKey == override.fields.subjectKey &&
                    fields.factKey == override.fields.factKey,
            ) { "Override fact mismatch" }
        }
        // 同 UUID 只能在同一显式目标中复用，绝不能按名称或不同设备 ID 合并。
        val existing = mDao.byUuid(fields.uuid)?.entry()
        if (existing != null) {
            val isSameRecord = existing.target == target &&
                existing.privateCharacterId == privateId &&
                existing.fields == fields &&
                existing.overrideCharacterMemoryId == override?.ref?.id
            if (!isSameRecord) throw MemoryConflictException()
            return false
        }
        // 写入主表记录，并将外部消息来源降级为 External 保留原始引用轨迹。
        val id = insertEntry(target, privateId, override?.ref?.id, fields)
        importPortableHistory(
            entryId = id,
            data = data,
            portable = portable,
            personaMap = personaMap,
            memberMap = memberMap,
            importBoundary = importBoundary,
        )
        return true
    }

    /** 按修订顺序写入全部修订和脱敏外部证据，并统一从本次导入边界生效。 */
    private suspend fun importPortableHistory(
        entryId: Long,
        data: MemoryPackage,
        portable: PortableMemory,
        personaMap: Map<Long, Long>,
        memberMap: Map<Long, Long>,
        importBoundary: Long,
    ) {
        portable.history.sortedBy { it.fields.revision }.forEach { revision ->
            // 跨设备消息主键不可直接绑定本机消息，统一降级为 External 并保留原引用路径。
            val evidence = revision.sources.map { source ->
                if (source.sourceKind in setOf("UserEdit", "External", "PromotedSnapshot")) {
                    source
                } else {
                    val externalId =
                        source.chatMessageId ?: source.groupMessageId ?: source.groupSummaryId
                    source.copy(
                        sourceKind = "External",
                        chatMessageId = null,
                        groupMessageId = null,
                        groupSummaryId = null,
                        originRef = "${data.table}/${data.ownerId}/${source.sourceKind}/$externalId/${source.originRef}",
                    )
                }
            }
            // 按显式映射表回填历史快照人设与私有成员，并写入修订与证据表。
            val historicalPersona = revision.fields.snapshotPersonaId?.let {
                requireNotNull(personaMap[it]) { "Missing historical persona mapping" }
            }
            val historicalPrivate = revision.fields.snapshotPrivateCharacterId?.let {
                requireNotNull(memberMap[it]) { "Missing historical member mapping" }
            }
            val revisionId = mDao.insertRevision(
                MemoryRevisionEntity(
                    fields = revision.fields.copy(
                        entryId = entryId,
                        // 本机导入边界只限定分支可见性，编辑该楼层不应撤销外部 Agent 的修订。
                        origin = if (revision.fields.origin == "AgentTool") "Import" else revision.fields.origin,
                        snapshotPersonaId = historicalPersona,
                        snapshotPrivateCharacterId = historicalPrivate,
                    ),
                    effectiveAfterMessageId = importBoundary,
                )
            )
            mDao.insertSources(evidence.map { MemorySourceEntity(fields = it.copy(revisionId = revisionId)) })
        }
    }

    /**
     * 显式扩大到角色通用范围，用户确认目标、人设和跨会话影响后调用。
     *
     * @param target 原会话范围（单聊或群聊）
     * @param ref 原会话记忆条目引用
     * @param expectedRevision 期望的当前修订号
     * @param characterId 提升后的目标角色主键 ID
     * @return 新创建的角色通用记忆条目
     * @throws MemoryConflictException 源已变化或目标已存在同一事实。
     */
    suspend fun promote(
        target: MemoryTarget,
        ref: MemoryRef,
        expectedRevision: Long,
        characterId: Long,
    ): MemoryEntry = tryPromote(target, ref, expectedRevision, characterId)
        ?: throw MemoryConflictException()

    /**
     * 在回复事务内尝试提升，预期冲突以空值返回，避免嵌套事务标记整轮回滚。
     * @param target 原会话范围。
     * @param ref 已确认的源条目。
     * @param expectedRevision 用户看到的源版本。
     * @param characterId 目标角色。
     * @return 新的角色记忆，源已变化或同一事实已存在时为空。
     */
    internal suspend fun tryPromote(
        target: MemoryTarget,
        ref: MemoryRef,
        expectedRevision: Long,
        characterId: Long,
    ): MemoryEntry? = mDatabase.withTransaction {
        // 删除、归属变化和版本失配都只使当前提案失效。
        val source = mDao.get(ref.id)?.entry() ?: return@withTransaction null
        if (source.target != target || source.ref != ref) return@withTransaction null
        if (source.fields.currentRevision != expectedRevision) return@withTransaction null

        // 受众越权仍属于非法操作，不能按普通版本冲突放行。
        val info = targetInfo(target)
        require(source.fields.personaId == null || source.fields.personaId == info.personaId) {
            "Memory persona does not match conversation"
        }
        require(target !is MemoryTarget.Character && info.characters.any { it.id == characterId }) {
            "Invalid promotion target"
        }
        require(source.privateCharacterId == null || source.privateCharacterId == characterId) {
            "Promotion cannot expose another member's memory"
        }
        // 生成拥有独立 UUID 的角色通用快照并写入主表。
        val destination = MemoryTarget.Character(characterId)
        val now = System.currentTimeMillis()
        val fields = source.fields.copy(
            uuid = UUID.randomUUID().toString(),
            slotKey = MemoryWriteValidator.slotKey(source.fields.personaId, null),
            currentRevision = 1,
            createdAt = now,
            updatedAt = now,
        )
        MemoryWriteValidator.validate(fields, null)

        if (mDao.hasFact(
                destination.ownerKey,
                fields.slotKey,
                fields.subjectKey,
                fields.factKey
            )
        ) return@withTransaction null
        val id = insertEntry(destination, null, null, fields)
        // 提升确认仅扩大范围，仍复制实际正文证据，不能替代正文的独立确认。
        val evidence = currentSources(source).map {
            it.copy(originRef = "${source.ref.table}/${source.fields.uuid}/${source.fields.currentRevision}")
        }
        appendRevision(id, fields, 0, evidence, "Promotion")
        requireNotNull(mDao.get(id)).entry()
    }

    /**
     * 显式范围变更使用条件更新，保留条目 UUID 与已保存历史。
     *
     * @param target 条目所属记忆范围
     * @param ref 条目跨表引用
     * @param expectedRevision 期望的当前修订号
     * @param personaId 新适用人设 ID，null 表示不限人设
     * @param privateId 新私有读者角色 ID，null 表示共享或通用
     * @return 范围更新后的完整记忆条目
     */
    suspend fun changeScope(
        target: MemoryTarget,
        ref: MemoryRef,
        expectedRevision: Long,
        personaId: Long?,
        privateId: Long?,
    ): MemoryEntry = mDatabase.withTransaction {
        // 复核原条目归属、版本号及目标新受众的合法性。
        val old = owned(target, ref)
        if (old.fields.currentRevision != expectedRevision) throw MemoryConflictException()
        val draft = MemoryDraft(
            body = old.fields.content.body,
            personaId = personaId,
            privateCharacterId = privateId,
            overrideCharacterMemoryId = old.overrideCharacterMemoryId,
        )
        validateAudience(target, targetInfo(target), draft)
        // 生成新槽位键并以乐观锁条件更新主表记录。
        val now = System.currentTimeMillis()
        val fields = old.fields.copy(
            personaId = personaId,
            slotKey = MemoryWriteValidator.slotKey(personaId, privateId),
            currentRevision = expectedRevision + 1,
            updatedAt = now,
        )
        MemoryWriteValidator.validate(fields, privateId)

        val updatedRows = mDao.changeScope(
            id = ref.id,
            revision = expectedRevision,
            personaId = personaId,
            privateId = privateId,
            slotKey = fields.slotKey,
            now = now,
        )
        if (updatedRows != 1) throw MemoryConflictException()
        val overrideUuid = old.overrideCharacterMemoryId?.let {
            characterEntry(it)?.fields?.uuid
        }
        // 通用记录改为特定人设后，旧局部覆盖仍是独立事实，但不再屏蔽其他身份。
        if (target is MemoryTarget.Character && personaId != null && personaId != old.fields.personaId) {
            mDao.detachIncompatibleOverrides(ref.id, personaId)
        }
        // 追加范围变更修订并延续原条目当前有效证据。
        appendRevision(
            id = ref.id,
            fields = fields,
            boundary = boundary(target),
            sources = currentSources(old),
            origin = "ScopeChange",
            overrideUuid = overrideUuid,
        )
        requireNotNull(mDao.get(ref.id)).entry()
    }

    /**
     * 用户明确确认当前正文，追加独立证据；与置顶、排序等元数据编辑不同。
     *
     * @param target 条目所属记忆范围
     * @param ref 条目跨表引用
     * @param expectedRevision 期望的当前修订号
     */
    suspend fun confirm(target: MemoryTarget, ref: MemoryRef, expectedRevision: Long) =
        mDatabase.withTransaction {
            // 校验目标、条目所有权与并发修订号。
            targetInfo(target)
            val entry = owned(target, ref)
            if (entry.fields.currentRevision != expectedRevision) throw MemoryConflictException()

            val now = System.currentTimeMillis()
            // 将条目状态置为 Active 并推进修订号。
            val fields = entry.fields.copy(
                content = entry.fields.content.copy(status = MemoryStatus.Active.name),
                currentRevision = expectedRevision + 1,
                updatedAt = now,
            )
            if (updateContent(ref.id, expectedRevision, fields.content, now) != 1) {
                throw MemoryConflictException()
            }
            // 保留现有有效证据并追加独立用户确认证据。
            val evidence = currentSources(entry).filter { it.valid } + userEvidence(now)
            val overrideUuid = entry.overrideCharacterMemoryId?.let {
                characterEntry(it)?.fields?.uuid
            }
            appendRevision(
                id = ref.id,
                fields = fields,
                boundary = boundary(target),
                sources = evidence,
                origin = "UserConfirmation",
                overrideUuid = overrideUuid,
            )
        }

    /**
     * 成员移除确认展示所有人设、全部状态下将被级联删除的私有条数。
     *
     * @param sessionId 群聊会话主键 ID
     * @param characterId 待移除的角色主键 ID
     * @return 该角色在当前群聊中的全部私有记忆条数
     */
    suspend fun privateMemoryCount(sessionId: Long, characterId: Long): Int =
        mDao.privateCount(sessionId, characterId)

    /**
     * 删除时复核所属目标和版本，防止相同主键误删另一张表或覆盖并发编辑。
     *
     * @param target 条目所属记忆范围
     * @param ref 条目跨表引用
     * @param expectedRevision 期望的当前修订号
     */
    suspend fun delete(target: MemoryTarget, ref: MemoryRef, expectedRevision: Long) =
        mDatabase.withTransaction {
            targetInfo(target)
            owned(target, ref)
            if (mDao.delete(ref.id, expectedRevision) != 1) throw MemoryConflictException()
        }

    /**
     * 读取完整历史，证据只进入显式打开的详情，不进入普通 Prompt。
     *
     * @param target 条目所属记忆范围
     * @param ref 条目跨表引用
     * @return 按修订号降序排列的修订及证据详情列表
     */
    suspend fun history(target: MemoryTarget, ref: MemoryRef): List<MemoryRevisionDetail> =
        mDatabase.withTransaction {
            // 复核目标及条目归属，会话范围仅展示当前会话人设可见的历史修订。
            val info = targetInfo(target)
            owned(target, ref)

            // 组装各修订记录及其关联的全部证据来源。
            mDao.revisions(ref.id).filter { revision ->
                target is MemoryTarget.Character ||
                    revision.fields.snapshotPersonaId == null ||
                    revision.fields.snapshotPersonaId == info.personaId
            }.map { revision ->
                MemoryRevisionDetail(
                    fields = revision.fields,
                    effectiveAfterMessageId = revision.effectiveAfterMessageId,
                    sources = mDao.sources(revision.id).map { it.fields },
                )
            }
        }

    /**
     * 单独更新记忆开关，保存会话的旧表单不得覆盖这些字段。
     *
     * @param target 单聊或群聊会话目标
     * @param inherit 是否继承角色通用记忆
     * @param recall 是否在普通回复中启用剩余预算召回
     */
    suspend fun updateSettings(target: MemoryTarget, inherit: Boolean, recall: Boolean) =
        mDatabase.withTransaction {
            targetInfo(target)
            when (target) {
                is MemoryTarget.Chat -> mDatabase.getChatSessionDao()
                    .updateMemorySettings(target.id, inherit, recall)

                is MemoryTarget.Group -> mDatabase.getGroupChatSessionDao()
                    .updateMemorySettings(target.id, inherit, recall)

                is MemoryTarget.Character -> error("Character memory has no conversation switches")
            }
        }

    /**
     * 为实际发言者提供可继承的有效通用记忆，局部覆盖会屏蔽旧通用事实。
     *
     * @param target 当前会话，不能传角色目录目标
     * @param speakerId 实际发言角色
     * @param personaId 本轮已经解析的真实人设
     * @param excludedMessageId 重生成排除的本会话消息
     * @return 权限与证据均通过的通用候选，不含其他会话条目
     */
    suspend fun inherited(
        target: MemoryTarget,
        speakerId: Long,
        personaId: Long,
        excludedMessageId: Long = 0,
    ): List<MemoryEntry> = recallCandidates(target, speakerId, personaId, excludedMessageId)
        .filter { it.ref.table == MemoryTable.Character }

    /**
     * 在同一读事务中合并可见的本地记忆和未被覆盖的通用事实。
     *
     * @param requireAutoRecall 自动召回注入（普通回复与 Agent 初始构建）需复核会话的自动召回开关；工具主动读取传 false。
     * @param target 本次记忆操作的目标范围。
     * @param speakerId 本次召回的发言角色主键。
     * @param personaId 实际使用的用户人设主键。
     * @param excludedMessageId 重生成时要排除的消息主键。
     * @return 通过人设、发言者及当前修订证据校验的条目。
     */
    suspend fun recallCandidates(
        target: MemoryTarget,
        speakerId: Long,
        personaId: Long,
        excludedMessageId: Long = 0,
        requireAutoRecall: Boolean = false,
    ): List<MemoryEntry> = mDatabase.withTransaction {
        require(target !is MemoryTarget.Character && personaId > 0) { "Invalid conversation reader" }
        val info = targetInfo(target)
        if (requireAutoRecall && !info.recall || info.personaId != personaId || info.characters.none { it.id == speakerId }) {
            return@withTransaction emptyList()
        }
        // 当前发言者与人设的有效本地事实独立于继承开关。
        suspend fun eligible(owner: MemoryTarget) = mDao.eligible(
            ownerKey = owner.ownerKey,
            personaId = personaId,
            speakerId = speakerId,
            excludedChatId = if (target is MemoryTarget.Chat) excludedMessageId else 0,
            excludedGroupId = if (target is MemoryTarget.Group) excludedMessageId else 0,
            groupSessionId = if (target is MemoryTarget.Group) target.id else 0,
        ).map { it.entry() }

        val local = if (excludedMessageId > 0) {
            val affected =
                mDao.atFloor(target.ownerKey, excludedMessageId, target is MemoryTarget.Group)
            val replaced = affected.mapTo(mutableSetOf()) { it.id }
            val projected = affected.mapNotNull { row ->
                val entry = row.entry()
                if (entry.fields.personaId?.let { it != personaId } == true ||
                    entry.privateCharacterId?.let { it != speakerId } == true) return@mapNotNull null
                val previous =
                    mDao.beforeRollback(row.id, excludedMessageId, target is MemoryTarget.Group)
                        ?: return@mapNotNull null
                if (previous.fields.content.status != MemoryStatus.Active.name || mDao.sources(
                        previous.id
                    ).none {
                        it.fields.valid && if (target is MemoryTarget.Chat) it.fields.chatMessageId != excludedMessageId
                        else (it.fields.groupMessageId ?: 0) < excludedMessageId
                    }
                ) return@mapNotNull null
                val version =
                    if (previous.fields.revision == entry.fields.currentRevision) previous.fields.revision else entry.fields.currentRevision + 1
                // 与预览正文在同一事务读取，避免用户编辑后再查到另一个版本作为提案依据。
                entry.copy(
                    fields = entry.fields.copy(
                        content = previous.fields.content,
                        currentRevision = version
                    ),
                    rollbackSource = MemoryRollbackSource(
                        headRevision = entry.fields.currentRevision,
                        retainedRevisionId = previous.id,
                    ),
                )
            }
            eligible(target).filterNot { it.ref.id in replaced } + projected
        } else eligible(target)
        if (!info.inherit) return@withTransaction local
        // 提升或覆盖可能使同一事实同时出现在两个范围，保留本地版本。
        val overridden =
            mDao.overridden(
                target.ownerKey,
                personaId,
                speakerId,
                excludedMessageId,
                truncate = target is MemoryTarget.Group
            ).toSet()
        val facts = local.map { it.fields.subjectKey to it.fields.factKey }.toSet()
        local + eligible(MemoryTarget.Character(speakerId)).filterNot {
            it.ref.id in overridden || (it.fields.subjectKey to it.fields.factKey) in facts
        }
    }

    /**
     * 随消息事务撤回本楼层或截断区间内的暂存成果。恢复旧正文时版本号仍递增。
     *
     * - 只撤回本地工具生成的修订，若还有独立编辑则恢复到最近的保留版本。
     * - 恢复旧版前复核其来源有效性，若原为生效态且已无有效证据则改为失效态，避免记忆包导出失败。
     *
     * @param target 本次记忆操作的目标范围。
     * @param floor 本次操作所依据的消息楼层。
     * @param truncate 是否同时撤回指定楼层之后的修订。
     */
    internal suspend fun rollbackFloor(
        target: MemoryTarget,
        floor: Long,
        truncate: Boolean = false
    ) {
        // 只撤回本地生成的修订，若还有独立编辑则恢复到最近的保留版本。
        require(target !is MemoryTarget.Character && floor > 0)
        for (row in mDao.atFloor(target.ownerKey, floor, truncate)) {
            val retained = mDao.beforeRollback(row.id, floor, truncate)
            mDao.deleteAtFloor(row.id, floor, truncate)
            val current = row.fields.currentRevision
            if (retained == null) {
                check(mDao.delete(row.id, current) == 1)
            } else if (retained.fields.revision != current) {
                val now = System.currentTimeMillis()
                // 复核保留版本的来源有效性，防止被早期编辑撤回证据的生效记忆恢复后失去有效依据。
                val sources = mDao.sources(retained.id).map { it.fields }
                val previous = retained.fields.content
                val content = if (
                    previous.status == MemoryStatus.Active.name &&
                    sources.none { it.valid }
                ) {
                    previous.copy(status = MemoryStatus.Invalidated.name)
                } else {
                    previous
                }
                // 推进主表版本并追加恢复修订，确保主表和历史快照的状态保持一致。
                check(updateContent(row.id, current, content, now) == 1)
                val restored = row.fields.copy(
                    currentRevision = current + 1,
                    content = content,
                    updatedAt = now
                )
                appendRevision(
                    row.id,
                    restored,
                    retained.effectiveAfterMessageId,
                    sources,
                    retained.fields.origin,
                    retained.fields.overrideCharacterMemoryUuid
                )
            }
        }
    }

    /**
     * 在消息编辑或硬删除的原事务内撤销来源并复核独立证据。
     *
     * @param chatIds 被替换或删除的单聊消息及摘要
     * @param groupIds 被替换或删除的群聊消息
     * @param summaryIds 被删除或替换的群聊摘要
     * @param hardDelete 是否要求物理清理无支持的派生正文
     */
    suspend fun invalidateSources(
        chatIds: List<Long> = emptyList(),
        groupIds: List<Long> = emptyList(),
        summaryIds: List<Long> = emptyList(),
        hardDelete: Boolean = true,
    ) = mDatabase.withTransaction {
        if (chatIds.isEmpty() && groupIds.isEmpty() && summaryIds.isEmpty()) return@withTransaction
        if (!mDao.hasMemories()) return@withTransaction
        // 分批避免长会话超过 SQLite 的参数上限，全部撤回后再复核每个条目。
        val chatBatches = chatIds.chunked(250)
        val groupBatches = groupIds.chunked(250)
        val summaryBatches = summaryIds.chunked(250)
        val affected = linkedMapOf<MemoryRef, MemoryEntry>()
        repeat(maxOf(chatBatches.size, groupBatches.size, summaryBatches.size)) { index ->
            val chat = chatBatches.getOrNull(index).orEmpty()
            val group = groupBatches.getOrNull(index).orEmpty()
            val summary = summaryBatches.getOrNull(index).orEmpty()
            val batch = mDao.affected(chat, group, summary)
            if (batch.isEmpty()) return@repeat
            batch.map { it.entry() }.forEach { affected[it.ref] = it }
            if (hardDelete) {
                mDao.clearSources(chat, group, summary)
            } else {
                mDao.invalidateSources(chat, group, summary)
            }
        }
        affected.values.forEach { entry ->
            // 硬删除时先清除所有失据快照，包括已失效的当前版本。
            if (hardDelete) mDao.pruneUnsupportedRevisions(entry.ref.id)
            val remaining = currentSources(entry)
            if (remaining.any { it.valid }) return@forEach
            if (!hardDelete) {
                // 编辑仍保留来源外键，以便后续删除原消息时定位派生正文。
                if (entry.fields.content.status != MemoryStatus.Invalidated.name) {
                    invalidateUnsupported(entry, remaining)
                }
                return@forEach
            }
            // 只允许同一人设、同一私有读者的独立历史成为新头，不能透过范围变更泄露正文。
            val kept = mDao.revisions(entry.ref.id).firstOrNull {
                it.fields.snapshotPersonaId == entry.fields.personaId &&
                    it.fields.snapshotPrivateCharacterId == entry.privateCharacterId
            }
            if (kept == null) {
                mDao.delete(entry.ref.id, entry.fields.currentRevision)
            } else {
                restoreAsInactiveHead(entry, kept)
            }
        }
    }

    /**
     * 以仍有独立证据的旧版建立失效头，保留历史但不自动召回旧事实。
     * @param entry 当前正文已失去来源的条目。
     * @param kept 通过受众校验的最近保留修订。
     */
    private suspend fun restoreAsInactiveHead(entry: MemoryEntry, kept: MemoryRevisionEntity) {
        // 正文和元数据取自同一快照，版本仍沿主行递增。
        val content = kept.fields.content.copy(status = MemoryStatus.Invalidated.name)
        val sources = mDao.sources(kept.id).map { it.fields }.filter { it.valid }
        val now = System.currentTimeMillis()
        val current = entry.fields.currentRevision
        check(updateContent(entry.ref.id, current, content, now) == 1)
        // 沿用旧版生效边界、来源及覆盖身份，保持分支和记忆包中可见的历史一致。
        appendRevision(
            id = entry.ref.id,
            fields = entry.fields.copy(
                content = content,
                currentRevision = current + 1,
                updatedAt = now
            ),
            boundary = kept.effectiveAfterMessageId,
            sources = sources,
            origin = kept.fields.origin,
            overrideUuid = kept.fields.overrideCharacterMemoryUuid,
        )
    }

    /**
     * 在单聊原事务内处理消息证据及即将被删除的摘要证据。
     *
     * @param id 发生编辑或删除的单聊消息 ID
     * @param hardDelete 是否为硬删除操作
     */
    suspend fun chatMessageChanged(id: Long, hardDelete: Boolean = false) =
        mDatabase.withTransaction {
            if (!mDao.hasMemories()) return@withTransaction
            val message = mDatabase.getChatMessageDao().getMessageById(id) ?: return@withTransaction
            invalidateSources(chatIds = listOf(id), hardDelete = hardDelete)
            val summaries = mDatabase.getChatMessageDao().memorySummaryIds(message.sessionId, id)
            invalidateSources(chatIds = summaries, hardDelete = true)
        }

    /**
     * 群聊消息与摘要有不同表身份，不能将相同主键混作同一来源。
     *
     * @param id 发生编辑或删除的群聊消息 ID
     * @param hardDelete 是否为硬删除操作
     */
    suspend fun groupMessageChanged(id: Long, hardDelete: Boolean = false) =
        mDatabase.withTransaction {
            if (!mDao.hasMemories()) return@withTransaction
            val message =
                mDatabase.getGroupChatMessageDao().getMessageById(id) ?: return@withTransaction
            invalidateSources(groupIds = listOf(id), hardDelete = hardDelete)
            invalidateSources(
                summaryIds = mDatabase.getGroupChatSummaryDao()
                    .memorySummaryIds(message.sessionId, id),
            )
        }

    /**
     * 移出群成员前冻结已提升的本群证据，角色通用记忆不再依赖当前群成员资格。
     *
     * @param sessionId 即将退出的群聊会话 ID
     * @param characterId 即将移出的角色 ID
     */
    suspend fun groupMemberRemoved(sessionId: Long, characterId: Long) = mDatabase.withTransaction {
        mDao.snapshotGroupSources(sessionId, characterId)
    }

    /**
     * 删除会话之前清理仍被其他范围引用的来源，随后所有者外键负责本会话级联。
     *
     * @param target 即将被删除的单聊或群聊会话目标
     */
    suspend fun conversationDeleted(target: MemoryTarget) = mDatabase.withTransaction {
        if (!mDao.hasMemories()) return@withTransaction
        when (target) {
            is MemoryTarget.Chat -> invalidateSources(
                chatIds = mDatabase.getChatMessageDao().memoryAllIds(target.id),
            )

            is MemoryTarget.Group -> invalidateSources(
                groupIds = mDatabase.getGroupChatMessageDao().getMessageIdsBySessionId(target.id),
                summaryIds = mDatabase.getGroupChatSummaryDao().memorySummaryIds(target.id, 0),
            )

            is MemoryTarget.Character -> error("Expected conversation memory target")
        }
    }

    /**
     * 在原分支事务内复制分支点有效修订与可重映射证据。
     *
     * @param source 原会话范围
     * @param target 已创建的新会话范围
     * @param messages 已复制的消息 ID 映射，包含单聊摘要映射
     * @param summaries 已复制的群聊摘要从原 ID 到新 ID 的映射，与消息 ID 分开重映射证据
     */
    suspend fun copyBranch(
        source: MemoryTarget,
        target: MemoryTarget,
        messages: Map<Long, Long>,
        summaries: Map<Long, Long> = emptyMap(),
    ) = mDatabase.withTransaction {
        // 校验源与目标属于同一类会话且为不同实例。
        require(source !is MemoryTarget.Character && source.table == target.table && source != target) {
            "Invalid memory branch"
        }
        val sourceEntries = mDao.list(source.ownerKey)
        if (sourceEntries.isEmpty()) return@withTransaction
        val floors = TreeMap(messages)
        val lastFloor = floors.keys.lastOrNull() ?: 0L
        val targetCharacters = targetInfo(target).characters.map { it.id }.toSet()

        // 生效边界必须位于实际复制的历史前缀，未来修订不因时间戳接近而进入分支。
        sourceEntries.map { it.entry() }.forEach { entry ->
            val selected = mDao.revisions(entry.ref.id)
                .firstOrNull { it.effectiveAfterMessageId <= lastFloor }
                ?: return@forEach
            // 历史修订的读者或人设可能已被删除，不能扩大可见范围或让分支事务失败。
            val privateId = selected.fields.snapshotPrivateCharacterId
            val personaId = selected.fields.snapshotPersonaId
            if (privateId != null && privateId !in targetCharacters) return@forEach
            if (personaId != null && mDatabase.getUserPersonaDao().find(personaId) == null) {
                return@forEach
            }
            val evidence = mDao.sources(selected.id).map { it.fields }
                .filter { it.valid }
                .mapNotNull { remapSource(it, source, messages, summaries) }
            if (evidence.isEmpty()) return@forEach
            // 按历史修订快照还原当时正文、人设和私有读者，并分配新 UUID。
            val now = System.currentTimeMillis()
            val fields = entry.fields.copy(
                uuid = UUID.randomUUID().toString(),
                content = selected.fields.content,
                personaId = personaId,
                slotKey = MemoryWriteValidator.slotKey(personaId, privateId),
                currentRevision = 1,
                createdAt = now,
                updatedAt = now,
            )
            val override = selected.fields.overrideCharacterMemoryUuid
                ?.let { mDao.byUuid(it)?.takeIf { row -> row.characterId != null }?.entry() }
                ?.takeIf { it.fields.personaId == null || it.fields.personaId == fields.personaId }
            MemoryWriteValidator.validate(fields, privateId)
            val id = insertEntry(target, privateId, override?.ref?.id, fields)
            appendRevision(
                id = id,
                fields = fields,
                boundary = floors.floorEntry(selected.effectiveAfterMessageId)?.value ?: 0,
                sources = evidence,
                origin = "Branch",
                overrideUuid = override?.fields?.uuid,
            )
        }
    }

    /** 仅复制新分支仍持有的证据，不能保留指向源会话未来消息的外键。 */
    private fun remapSource(
        source: MemorySourceFields,
        target: MemoryTarget,
        messages: Map<Long, Long>,
        summaries: Map<Long, Long>,
    ): MemorySourceFields? {
        // 单聊消息与单聊摘要来源仅在单聊分支中重映射至新消息 ID。
        if (source.chatMessageId != null) {
            if (target !is MemoryTarget.Chat) return null
            val id =
                messages[source.chatMessageId] ?: summaries[source.chatMessageId] ?: return null
            return source.copy(chatMessageId = id)
        }
        // 群聊消息来源仅在群聊分支中重映射至新消息 ID。
        if (source.groupMessageId != null) {
            if (target !is MemoryTarget.Group) return null
            return source.copy(groupMessageId = messages[source.groupMessageId] ?: return null)
        }
        // 群聊摘要来源重映射至新分支摘要 ID，未落入分支边界的丢弃。
        if (source.groupSummaryId != null) {
            return source.copy(groupSummaryId = summaries[source.groupSummaryId] ?: return null)
        }
        return source
    }

    /** 明确的用户证据无消息外键，删除原会话不会撤销独立手动确认。 */
    private fun userEvidence(now: Long) = MemorySourceFields(
        revisionId = 0,
        sourceKind = "UserEdit",
        confidence = "UserConfirmed",
        sourceKey = UUID.randomUUID().toString(),
        createdAt = now,
    )

    private suspend fun currentSources(entry: MemoryEntry): List<MemorySourceFields> {

        val revision = mDao.revisions(entry.ref.id)
            .firstOrNull { it.fields.revision == entry.fields.currentRevision }
            ?: return emptyList()
        return mDao.sources(revision.id).map { it.fields }
    }

    /** 所有者和身份校验在外键之前执行，为编辑器提供可识别的失效目标。 */
    private suspend fun validateAudience(
        target: MemoryTarget,
        info: MemoryTargetInfo,
        draft: MemoryDraft,
    ) {
        // 校验私有受众必须属于会话真实成员且角色通用范围禁止指定私有受众。
        require(
            draft.privateCharacterId == null ||
                (target !is MemoryTarget.Character && info.characters.any { it.id == draft.privateCharacterId }),
        ) { "Invalid memory audience" }
        // 校验适用人设存在，且会话条目不能绑定到非当前会话人设。
        if (draft.personaId != null) {
            requireNotNull(mDatabase.getUserPersonaDao().find(draft.personaId)) {
                "Unknown memory persona"
            }
        }
        if (target !is MemoryTarget.Character) {
            require(draft.personaId == null || draft.personaId == info.personaId) {
                "Memory persona does not match conversation"
            }
        }
        // 存在局部覆盖引用时校验原通用记忆存在、角色归属与人设兼容。
        draft.overrideCharacterMemoryId?.let { id ->
            require(target !is MemoryTarget.Character) { "Character memory cannot override itself" }
            val original =
                characterEntry(id) ?: throw MemoryConflictException()
            require(
                info.characters.any { it.id == original.target.id } &&
                    (draft.privateCharacterId == original.target.id || target is MemoryTarget.Chat) &&
                    (original.fields.personaId == null || original.fields.personaId == draft.personaId),
            ) { "Invalid override audience" }
        }
    }

    private suspend fun owned(target: MemoryTarget, ref: MemoryRef): MemoryEntry {
        require(ref.table == target.table) { "Memory table does not match target" }
        val entry = mDao.get(ref.id)?.entry() ?: throw MemoryConflictException()
        require(entry.target == target) { "Memory owner does not match target" }
        if (target !is MemoryTarget.Character && entry.fields.personaId != null) {
            require(entry.fields.personaId == targetInfo(target).personaId) {
                "Memory persona does not match conversation"
            }
        }
        return entry
    }

    /** 原始消息 ID 作为生效边界，分支不以墙上时钟推断剧情进度。 */
    private suspend fun boundary(target: MemoryTarget): Long = when (target) {
        is MemoryTarget.Character -> 0
        is MemoryTarget.Chat -> mDatabase.getChatMessageDao()
            .getLatestMessageBySessionId(target.id)?.id ?: 0

        is MemoryTarget.Group -> mDatabase.getGroupChatMessageDao().getLatestMessage(target.id)?.id
            ?: 0
    }

    private suspend fun persona(id: Long): Long = if (id > 0) {
        mDatabase.getUserPersonaDao().get(id).id
    } else {
        mDatabase.getUserPersonaDao().active().id
    }

    private fun MemoryEntity.entry(): MemoryEntry {
        val table = MemoryTable.valueOf(scope)
        val target = when (table) {
            MemoryTable.Character -> MemoryTarget.Character(requireNotNull(characterId))
            MemoryTable.Chat -> MemoryTarget.Chat(requireNotNull(chatSessionId))
            MemoryTable.Group -> MemoryTarget.Group(requireNotNull(groupSessionId))
        }
        return MemoryEntry(
            MemoryRef(table, id),
            target,
            privateCharacterId,
            overrideCharacterMemoryId,
            fields
        )
    }

    private suspend fun characterEntry(id: Long) =
        mDao.get(id)?.takeIf { it.characterId != null }?.entry()

    /**
     * 宿主键与所有者外键均从同一类型化目标派生。
     *
     * @param target 本次记忆操作的目标范围。
     * @param privateId 有权读取私有记忆的角色主键。
     * @param overrideId 当前条目覆盖的角色记忆主键。
     * @param fields 已通过校验的记忆字段。
     */
    private suspend fun insertEntry(
        target: MemoryTarget,
        privateId: Long?,
        overrideId: Long?,
        fields: MemoryFields
    ) =
        mDao.insert(
            // 归属与可见范围在首次写入时固定，后续修订沿用同一条目身份。
            MemoryEntity(
                scope = target.table.name,
                ownerKey = target.ownerKey,
                characterId = (target as? MemoryTarget.Character)?.id,
                chatSessionId = (target as? MemoryTarget.Chat)?.id,
                groupSessionId = (target as? MemoryTarget.Group)?.id,
                privateCharacterId = privateId,
                overrideCharacterMemoryId = overrideId,
                fields = fields,
            )
        )

    private suspend fun updateContent(id: Long, revision: Long, content: MemoryContent, now: Long) =
        mDao.update(
            id = id,
            expectedRevision = revision,
            body = content.body,
            kind = content.kind,
            status = content.status,
            importance = content.importance,
            pinned = content.pinned,
            now = now
        )

    /** 每版复制全部仍有效的证据，不只保存本次新增来源。 */
    private suspend fun appendRevision(
        id: Long,
        fields: MemoryFields,
        boundary: Long,
        sources: List<MemorySourceFields>,
        origin: String,
        overrideUuid: String? = null,
    ) {
        // 写入修订前先逐条校验来源外键与区间合法性。
        sources.forEach(MemoryWriteValidator::validateSource)
        // 写入不可变修订快照并回填关联的来源证据列表。
        val revisionId = mDao.insertRevision(
            MemoryRevisionEntity(
                fields = MemoryRevisionFields(
                    entryId = id,
                    revision = fields.currentRevision,
                    content = fields.content,
                    overrideCharacterMemoryUuid = overrideUuid,
                    snapshotPersonaId = fields.personaId,
                    snapshotPrivateCharacterId = fields.slotKey.substringAfter('/').toLong()
                        .takeIf { it > 0 },
                    origin = origin,
                    reason = "",
                    createdAt = fields.updatedAt,
                ),
                effectiveAfterMessageId = boundary,
            )
        )
        mDao.insertSources(sources.map { MemorySourceEntity(fields = it.copy(revisionId = revisionId)) })
    }

    private suspend fun invalidateUnsupported(
        entry: MemoryEntry,
        sources: List<MemorySourceFields>,
    ) {
        // 构造失效态快照并以乐观锁条件推进主表版本。
        val now = System.currentTimeMillis()
        val fields = entry.fields.copy(
            content = entry.fields.content.copy(status = MemoryStatus.Invalidated.name),
            currentRevision = entry.fields.currentRevision + 1,
            updatedAt = now,
        )
        if (updateContent(entry.ref.id, entry.fields.currentRevision, fields.content, now) != 1) {
            throw MemoryConflictException()
        }
        // 追加来源失效修订，保留脱敏后的外键关联以支持后续硬删除清理。
        appendRevision(
            id = entry.ref.id,
            fields = fields,
            boundary = boundary(entry.target),
            sources = sources,
            origin = "SourceInvalidated",
        )
    }
}
