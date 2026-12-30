package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalHandler
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRestoreValidator
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.memory.MemoryWriteValidator
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceFields
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.utils.jsonObject

/** 记忆操作的持久化身份，类名变化不改变检查点编码。 */
enum class MemoryOperation(val id: String) {
    Upsert("upsert_memory"), Invalidate("invalidate_memory"), Promote("promote_memory_scope")
}

/**
 * 提取已持久化条目的身份，预览与最终提交共用同一判定。
 * @param body 记忆提案或预览条目。
 * @return 表名和正整数主键，新建及不完整身份返回空。
 */
internal fun extractMemoryKey(body: JsonObject): Pair<String, Long>? {
    val id =
        body["memoryId"]?.takeUnless { it.isJsonNull }?.asLong?.takeIf { it > 0 } ?: return null
    val table = body["table"]?.takeUnless { it.isJsonNull }?.asString?.takeIf { it.isNotBlank() }
        ?: return null
    return table to id
}

/**
 * 提取回滚预览的持久化来源，供规划、后续工具读取和最终回滚前复核。
 * @return 按表和主键索引的本地检查点字段，不进入模型可见的记忆视图。
 */
internal fun List<MemoryEntry>.rollbackSources(): Map<Pair<String, Long>, JsonObject> = buildMap {
    for (entry in this@rollbackSources) {
        val source = entry.rollbackSource ?: continue
        val identity = jsonObject(
            "uuid" to entry.fields.uuid,
            "headRevision" to source.headRevision,
            "retainedRevisionId" to source.retainedRevisionId,
        )
        put(entry.ref.table.name to entry.ref.id, identity)
    }
}

/**
 * 记忆写入领域服务，同时承担准备、叠加预览和最终回复提案提交。
 * - 不持有当前调用状态，不自行开启跨网络或检查点 IO 的事务。
 * - 所有变更随最终消息一起提交。
 */
class MemoryWriteService(
    private val mData: AgentLocalDataRepository,
    private val mMemories: MemoryRepository,
    private val mRuns: AgentRunRepository,
) : LocalProposalHandler {
    override val operations = MemoryOperation.entries.mapTo(linkedSetOf()) { it.id }

    /**
     * 在已授权记忆之上叠加当前运行提案，预览修订不会被误报为永久保存。
     *
     * @param context 本次调用的授权上下文。
     * @return 合并当前运行待处理提案后的记忆视图。
     */
    suspend fun memoryView(context: ToolExecutionContext): List<JsonObject> =
        memoryView(mData.memories(context), mData.proposals(context.token.runId))

    /**
     * 在已提交的记忆之上按顺序预演本轮提案，供后续工具读取。
     * @param entries 当前会话允许读取的记忆。
     * @param proposals 尚未提交的本轮操作。
     * @param sources 与预览一起读取的回滚来源。
     * @return 带提案标记和预览版本的临时记忆列表。
     */
    private fun memoryView(
        entries: List<MemoryEntry>,
        proposals: List<JsonObject>,
        sources: Map<Pair<String, Long>, JsonObject> = entries.rollbackSources(),
    ): List<JsonObject> {
        // 先加载数据库内当前会话可见的已提交记忆快照。
        val view = entries.map { entry ->
            jsonObject(
                "memoryId" to entry.ref.id,
                "table" to entry.ref.table.name,
                "revision" to entry.fields.currentRevision,
                "kind" to entry.fields.content.kind,
                "status" to entry.fields.content.status,
                "body" to entry.fields.content.body,
                "proposed" to false
            )
        }.toMutableList()
        // 前序修改过期后，后续提案即使碰巧与手工版本同号也不能继续叠加。
        val stale = mutableSetOf<Pair<String, Long>>()
        proposals.forEach { proposal ->
            val operation = proposal["operation"].asString
            if (operation !in operations || operation == MemoryOperation.Promote.id) return@forEach
            val key = extractMemoryKey(proposal)
            val old = if (key != null) {
                if (key in stale) return@forEach
                val current = view.firstOrNull { extractMemoryKey(it) == key }
                val expected = proposal["expectedRevision"]?.takeUnless { it.isJsonNull }?.asLong
                val sourceChanged = proposal["rollbackSource"] != sources[key]
                if (sourceChanged || current == null || current["revision"].asLong != expected) {
                    stale.add(key)
                    return@forEach
                }
                current
            } else {
                if (hasMemoryId(proposal) || operation != MemoryOperation.Upsert.id) return@forEach
                null
            }
            val next = old?.deepCopy() ?: jsonObject(
                "kind" to proposal["kind"].asString,
                "status" to MemoryStatus.Active.name
            )
            proposal["body"]?.let { next.add("body", it.deepCopy()) }
            proposal["kind"]?.let { next.add("kind", it.deepCopy()) }
            next.addProperty(
                "status",
                if (operation == MemoryOperation.Invalidate.id) MemoryStatus.Invalidated.name else MemoryStatus.Active.name
            )
            next.addProperty("revision", (old?.get("revision")?.asLong ?: 0L) + 1L)
            next.addProperty("proposed", true)
            proposal["proposalId"]?.let { next.add("proposalId", it.deepCopy()) }
            if (old != null) view.remove(old)
            view.add(next)
        }
        return view
    }

    /**
     * 规划记忆变更，先校验证据、可见性及乐观版本，提交由统一执行器负责。
     *
     * @param context 本次调用的授权上下文。
     * @param arguments 此次调用的结构化参数。
     * @param operation 请求的本地变更类型。
     * @return 等待授权和提交的本地变更计划。
     */
    suspend fun planChange(
        context: ToolExecutionContext,
        arguments: JsonObject,
        operation: MemoryOperation,
    ): LocalChangePlan {
        val proposal = arguments.deepCopy().apply { addProperty("operation", operation.id) }
        try {
            // 提前拦截纯空白或超长正文，避免拖到最终回复提交事务中触发领域校验失败回滚。
            if (operation == MemoryOperation.Upsert) {
                val body = proposal["body"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()
                if (body.isBlank() || body.length > MemoryWriteValidator.MAX_BODY_LENGTH) {
                    throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
                }
            }
            // 新建记忆先归一化表名和 0 版本等常见冗余参数，再进入证据与去重校验。
            if (operation == MemoryOperation.Upsert && !hasMemoryId(proposal)) {
                normalizeNewMemoryIdentity(context, proposal)
            }
            mData.bindEvidence(context, proposal)
            proposal.addProperty("proposalId", context.invocationId)
            // 本次规划共用同一份可见记忆与暂存快照，提交时仍在事务内复核。
            val entries = mData.memories(context)
            val proposals = mData.proposals(context.token.runId)
            if (operation == MemoryOperation.Upsert && !hasMemoryId(proposal)) {
                reuseDuplicate(context, proposal, entries, proposals)?.let { return it }
            }
            val entry = extractMemoryKey(proposal)?.let { key ->
                val sources = entries.rollbackSources()
                val visible = memoryView(
                    entries = entries,
                    proposals = proposals,
                    sources = sources,
                ).firstOrNull { extractMemoryKey(it) == key }
                sources[key]?.let { source ->
                    // 本轮开始后才保存的保留修订可能与先前读到的回滚预估版本同号。
                    val limit = context.token.rollbackRevisionLimit
                    if (limit != null && source["retainedRevisionId"].asLong > limit) {
                        throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT)
                    }
                    proposal.add("rollbackSource", source)
                }
                bindParent(proposal, key, visible, proposals)
                visible
            }
            validateMemoryWrite(proposal, entry)
            val confirmation = if (operation == MemoryOperation.Promote) {
                promotionConfirmation(context, requireNotNull(entry), entries)
            } else null
            return staged(proposal, confirmation)
        } catch (error: CancellationException) {
            throw error
        } catch (error: ToolPreparationException) {
            throw error
        } catch (_: IllegalArgumentException) {
            throw ToolPreparationException(ToolErrorCode.INVALID_EVIDENCE_OR_REVISION)
        } catch (_: IllegalStateException) {
            throw ToolPreparationException(ToolErrorCode.INVALID_EVIDENCE_OR_REVISION)
        }
    }

    /**
     * 只允许沿实际看到的预览继续操作，防止恢复时把同版本的手工正文当成已确认正文。
     * @param proposal 待规划的修改或提升。
     * @param key 已有记忆的表名与主键。
     * @param entry 当前可见快照。
     * @param proposals 本轮已暂存的提案。
     * @throws ToolPreparationException 前序修改已失效，不能沿其预览版本继续操作。
     */
    private fun bindParent(
        proposal: JsonObject,
        key: Pair<String, Long>,
        entry: JsonObject?,
        proposals: List<JsonObject>
    ) {
        val parent = proposals.lastOrNull {
            val operation = it["operation"].asString
            operation in operations && operation != MemoryOperation.Promote.id && extractMemoryKey(
                it
            ) == key
        } ?: return
        val parentId = parent["proposalId"]?.takeUnless { it.isJsonNull }?.asString
        if (parentId == null || entry?.get("proposalId")
                ?.takeUnless { it.isJsonNull }?.asString != parentId
        ) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT)
        }
        proposal.addProperty("dependsOn", parentId)
    }

    /** 提升回执只标明复制来源，更新与作废才预报下一修订号。 */
    private fun staged(
        proposal: JsonObject,
        confirmation: ToolResult.AwaitingUser? = null
    ): LocalChangePlan {
        // 暂存提案只影响本轮预览，正式记忆要等待最终消息提交。
        val preview = jsonObject(
            "staged" to true, "action" to proposal["operation"].asString,
            "proposalId" to proposal["proposalId"].asString,
        )
        // 提升只创建角色副本，不消耗源条目的版本。
        if (proposal["operation"].asString == MemoryOperation.Promote.id) {
            preview.addProperty("sourceRevision", proposal["expectedRevision"].asLong)
            preview.addProperty("createsCharacterCopy", true)
        } else {
            preview.addProperty("nextRevision", (proposal["expectedRevision"]?.asLong ?: 0L) + 1L)
        }
        // 更新已有记忆沿用原可见范围，仅新建提案回显传入的 visibility 字段。
        if (!hasMemoryId(proposal)) {
            proposal["visibility"]?.takeUnless { it.isJsonNull }?.let { visibility ->
                preview.add("visibility", visibility)
            }
        }
        for (key in listOf("table", "memoryId")) {
            proposal[key]?.let { value -> preview.add(key, value) }
        }
        return LocalChangePlan(
            ToolResult.Success(preview, ToolWriteDisposition.Proposed),
            confirmation,
            proposal
        )
    }

    /** 同轮重复提案直接复用，已保存同内容条目转换为带版本的幂等更新。 */
    private fun reuseDuplicate(
        context: ToolExecutionContext,
        proposal: JsonObject, entries: List<MemoryEntry>, proposals: List<JsonObject>,
    ): LocalChangePlan? {
        // 同轮已提出相同内容时直接复用原提案，避免重复创建两条记忆。
        val privateId = privateReader(context, proposal)
        val duplicate = proposals.firstOrNull {
            it["operation"] == proposal["operation"] && it["body"] == proposal["body"] &&
                it["kind"] == proposal["kind"] && privateReader(context, it) == privateId &&
                (it["sourceMessageId"]?.asLong ?: 0L) == (proposal["sourceMessageId"]?.asLong
                ?: 0L) && !hasMemoryId(it)
        }
        if (duplicate != null) return staged(duplicate)
        entries.firstOrNull { entry ->
            entry.target == mData.target(context) && entry.privateCharacterId == privateId &&
                entry.fields.personaId == context.personaId && entry.fields.content.body == proposal["body"].asString &&
                entry.fields.content.kind == proposal["kind"].asString
        }
            ?.let { existing ->
                proposal.addProperty("memoryId", existing.ref.id)
                proposal.addProperty("table", existing.ref.table.name)
                proposal.addProperty("expectedRevision", existing.fields.currentRevision)
            }
        return null
    }

    /**
     * 提升确认使用叠加后的正文和源条目的受众，不能将当前会话的人设误当成源记忆的限制。
     * @param context 本次发言者及会话。
     * @param entry 叠加本轮有效提案的条目。
     * @param entries 已授权的持久化源条目。
     * @return 受限长度的结构化确认，策略允许自动提升时返回空。
     */
    private suspend fun promotionConfirmation(
        context: ToolExecutionContext,
        entry: JsonObject,
        entries: List<MemoryEntry>,
    ): ToolResult.AwaitingUser? {
        // 事件与关系不能由自动提升策略代为确认。
        if (mRuns.policy().autoPromoteMemory && entry["kind"].asString !in setOf(
                MemoryKind.event.name, MemoryKind.relationship.name
            )
        ) return null
        val characters = mMemories.targetInfo(mData.target(context)).characters
        val target = requireNotNull(characters.find { it.id == context.characterId })
        val key = extractMemoryKey(entry)
        val source = requireNotNull(entries.find { (it.ref.table.name to it.ref.id) == key })
        val personaId = source.fields.personaId
        val personas = if (personaId == null) emptyList() else mMemories.personas()
        val persona = personas.find { it.id == personaId }

        // 仅展示有界摘录，按码点截取避免拆开表情，完整正文仍留在提案中。
        val body = entry["body"].asString
        val total = body.codePointCount(0, body.length)
        val excerpt = body.substring(0, body.offsetByCodePoints(0, minOf(total, 1000)))
        val targetAmbiguous =
            target.name.isBlank() || mMemories.hasDuplicateCharacterName(target.name)
        val personaAmbiguous =
            persona == null || persona.name.isBlank() || personas.count { it.name == persona.name } > 1
        return ToolResult.AwaitingUser(
            "",
            kind = ToolUserRequestKind.LocalWriteConfirmation,
            details = jsonObject(
                "operation" to MemoryOperation.Promote.id,
                "targetName" to target.name.take(500),
                "targetId" to target.id.takeIf { targetAmbiguous || target.name.length > 500 },
                "personaName" to persona?.name?.take(500),
                "personaId" to personaId?.takeIf {
                    personaAmbiguous || (persona?.name?.length ?: 0) > 500
                },
                "excerpt" to excerpt,
                "truncated" to (total > 1000),
                "totalLength" to total,
            ),
        )
    }

    /** 检查提案是否指定了非空目标记忆主键。 */
    private fun hasMemoryId(proposal: JsonObject): Boolean =
        proposal["memoryId"]?.takeUnless { it.isJsonNull } != null

    /** 新建记忆时兼容当前会话表名与 0 版本，仍拒绝跨表、角色表和大于 0 的孤立版本。 */
    private fun normalizeNewMemoryIdentity(
        context: ToolExecutionContext,
        proposal: JsonObject,
    ) {
        // 校验可选表名必须属于当前会话表，禁止新建时误指角色只读表或另一类会话表。
        val expectedTable = when (context.token.conversation) {
            is ConversationRef.Single -> MemoryTable.Chat.name
            is ConversationRef.Group -> MemoryTable.Group.name
        }
        val table = proposal["table"]?.takeUnless { it.isJsonNull }?.asString
        if (table != null && table != expectedTable) {
            throw ToolPreparationException(
                if (table == MemoryTable.Character.name) ToolErrorCode.INHERITED_MEMORY_READ_ONLY else ToolErrorCode.INVALID_MEMORY_TABLE
            )
        }
        // 新建时仅允许省略或传 0 版本，非零版本缺少 memoryId 必须拒绝。
        val revision = proposal["expectedRevision"]?.takeUnless { it.isJsonNull }?.asLong
        if (revision != null && revision != 0L) {
            throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        }
        proposal.remove("memoryId")
        proposal.remove("table")
        proposal.remove("expectedRevision")
    }

    /** 参数的条件必填和乐观版本在准备阶段拒绝；未发生的剧情不能取得通用记忆提升资格。 */
    private fun validateMemoryWrite(
        proposal: JsonObject, view: JsonObject?,
    ) {
        val id = proposal["memoryId"]?.takeUnless { it.isJsonNull }?.asLong
        if (id == null) {
            if (proposal.has("table") || proposal.has("expectedRevision")) {
                throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
            }
            return
        }
        if (!proposal.has("table") || !proposal.has("expectedRevision")) {
            throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        }
        // 目标记忆必须存在于当前可见集，防止跨会话主键越权。
        if (view == null) throw ToolPreparationException(ToolErrorCode.MEMORY_NOT_VISIBLE)
        if (view["status"].asString != MemoryStatus.Active.name) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_PENDING_INVALIDATION)
        }
        if (view["table"].asString == MemoryTable.Character.name) {
            throw ToolPreparationException(ToolErrorCode.INHERITED_MEMORY_READ_ONLY)
        }
        // 连续提案使用叠加视图的版本；已提交来源不能越过尚未发生的前序变更。
        val visible = view["revision"].asLong
        if (visible != proposal["expectedRevision"].asLong) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT)
        }
    }

    private fun privateReader(context: ToolExecutionContext, proposal: JsonObject): Long? =
        context.characterId.takeIf { proposal["visibility"]?.asString == "private" }

    /**
     * 短事务内复核证据与修订，继承条目只能通过显式提升授权写入。
     *
     * @param context 本次调用的授权上下文。
     * @param proposal 尚待核验的本地变更提案。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 提案是否仍然有效并已写入。
     */
    override suspend fun commit(
        context: ToolExecutionContext,
        proposal: JsonObject,
        finalMessageId: Long
    ): Boolean {
        val source = mData.proposalSource(context, proposal, finalMessageId) ?: return false
        val sourceId = source.id
        val quote = proposal["evidence"]?.asString.orEmpty()
        val exact = AgentLocalDataRepository.matchEvidenceQuote(source.content, quote)
        val start = exact?.let(source.content::indexOf)
        val operation = proposal["operation"].asString
        // 引用只能来自当前可见集；写入继承条目必须显式提升授权，不能跨表偷偷改通用记忆。
        val key = extractMemoryKey(proposal)
        if (key == null && (hasMemoryId(proposal) || operation != MemoryOperation.Upsert.id)) return false
        val existing = key?.let { (table, id) ->
            mData.memories(context.copy(token = context.token.copy(replacingMessageId = null)))
                .firstOrNull { it.ref.id == id && it.ref.table.name == table }
                ?: return false
        }
        if (existing != null && existing.fields.currentRevision != proposal["expectedRevision"].asLong) return false
        if (operation == MemoryOperation.Promote.id) {
            requireNotNull(existing)
            return mMemories.tryPromote(
                target = existing.target,
                ref = existing.ref,
                expectedRevision = proposal["expectedRevision"].asLong,
                characterId = context.characterId
            ) != null
        }
        require(existing == null || existing.target == mData.target(context)) { "Inherited memory is read only" }
        val body =
            if (operation == MemoryOperation.Invalidate.id) requireNotNull(existing).fields.content.body else proposal["body"].asString
        val draft = MemoryDraft(
            body = body,
            kind = proposal["kind"]?.asString?.let(MemoryKind::valueOf)
                ?: existing?.fields?.content?.kind?.let(MemoryKind::valueOf) ?: MemoryKind.fact,
            status = if (operation == MemoryOperation.Invalidate.id) MemoryStatus.Invalidated else MemoryStatus.Active,
            importance = existing?.fields?.content?.importance ?: 50,
            pinned = existing?.fields?.content?.pinned ?: false,
            personaId = if (existing != null) existing.fields.personaId else context.personaId,
            privateCharacterId = if (existing != null) existing.privateCharacterId else privateReader(
                context,
                proposal
            ),
            overrideCharacterMemoryId = existing?.overrideCharacterMemoryId,
        )
        val evidence = MemorySourceFields(
            0,
            if (context.token.conversation is ConversationRef.Single) "ChatMessage" else "GroupMessage",
            "Observed",
            sourceKey = "${context.token.conversation.key}/$sourceId",
            chatMessageId = sourceId.takeIf { context.token.conversation is ConversationRef.Single },
            groupMessageId = sourceId.takeIf { context.token.conversation is ConversationRef.Group },
            authorKey = when {
                source.user -> "user"
                context.token.conversation is ConversationRef.Single -> "character/" + context.characterId
                source.speakerCharacterId != null -> "character/" + source.speakerCharacterId
                else -> source.speaker.orEmpty()
            },
            fingerprint = MemoryRestoreValidator.fingerprint(source.content),
            quote = exact ?: quote,
            rangeStart = start,
            rangeEnd = start?.let { it + exact.length },
            originRef = proposal["proposalId"]?.asString ?: context.invocationId,
            createdAt = System.currentTimeMillis()
        )
        mMemories.saveAgent(
            mData.target(context),
            draft,
            existing?.ref,
            proposal["expectedRevision"]?.asLong ?: 0,
            listOf(evidence),
            finalMessageId,
        )
        return true
    }

}
