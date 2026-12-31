package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.tool.MemoryPromotionDetails
import me.kafuuneko.rpclient.libs.agent.tool.ToolConfirmationDetailsCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.longArgument
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCommitSession
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalHandler
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryOperation
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryRollbackIdentity
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryVisibility
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposalEvidenceRef
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposedWrite
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.memory.MemoryWriteValidator
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.utils.jsonObject

private const val REVISION_HINT =
    "expectedRevision is stale. Read the current revision and check that the correction is still needed."

/**
 * 识别新建与更新的参数组合，禁止把残缺的更新请求降级为新建。
 * @param conversation 当前会话决定可写的记忆表。
 * @param operation 获取工具授权的记忆操作。
 * @param id 显式传入的记忆主键。
 * @param table 目标表名。
 * @param revision 预期修订号。
 * @return 已有记录的引用，新建时为空。
 */
internal fun memoryWriteTarget(
    conversation: ConversationRef,
    operation: MemoryOperation,
    id: Long?,
    table: String?,
    revision: Long?,
): MemoryRef? {
    // 现有记录只能根据完整身份修改，不推断缺少的表名或修订号。
    if (operation != MemoryOperation.Upsert || id != null) {
        if (id == null || table == null || revision == null) {
            throw ToolPreparationException(
                ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY,
                "Provide memoryId, table and expectedRevision together. Use revision from search_memory as expectedRevision."
            )
        }
        return memoryRefOrNull(id, table)
            ?: throw ToolPreparationException(ToolErrorCode.MEMORY_NOT_VISIBLE)
    }

    // 新建时沿用当前会话范围，禁止跨表或把非零版本当作初始状态。
    val expectedTable = when (conversation) {
        is ConversationRef.Single -> MemoryTable.Chat.name
        is ConversationRef.Group -> MemoryTable.Group.name
    }
    if (table != null && table != expectedTable) {
        val code = if (table == MemoryTable.Character.name) {
            ToolErrorCode.INHERITED_MEMORY_READ_ONLY
        } else ToolErrorCode.INVALID_MEMORY_TABLE
        throw ToolPreparationException(
            code,
            "Omit table for a new memory. Only the current conversation is writable."
        )
    }
    if (revision != null && revision != 0L) {
        throw ToolPreparationException(
            ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY,
            "expectedRevision requires memoryId and table for an update. Omit all three for a new memory."
        )
    }
    return null
}

/**
 * 记忆写入领域服务，负责规划、预览与提升确认。
 * - 不持有当前调用状态，不自行开启跨网络或检查点 IO 的事务。
 * - 通过强类型提案与提交会话完整收拢回滚复核、依赖链与提升授权规则。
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
     * @return 合并当前运行待处理提案后的强类型记忆视图。
     */
    suspend fun memoryView(context: ToolExecutionContext): List<MemoryPreviewEntry> =
        buildMemoryPreview(mData.memories(context), mData.proposals(context.token.runId))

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
        try {
            val request = parseRequest(context, arguments, operation)
            val evidence = mData.bindEvidence(context, request.sourceMessageId)
            // 本次规划共用同一份可见记忆与暂存快照，提交时仍在事务内复核。
            val entries = mData.memories(context)
            val proposals = mData.proposals(context.token.runId)
            var target = request.target
            var expectedRevision = request.expectedRevision
            if (operation == MemoryOperation.Upsert && request.target == null) {
                findDuplicateOrExisting(context, request, entries, proposals)?.let { match ->
                    when (match) {
                        is DuplicateMatch.ReuseProposal -> return staged(match.proposal)
                        is DuplicateMatch.ExistingEntry -> {
                            target = match.entry.ref
                            expectedRevision = match.entry.fields.currentRevision
                        }
                    }
                }
            }
            // 重复内容可能定位到已保存条目，与显式目标共用同一套版本和依赖校验。
            val resolution = target?.let { ref ->
                resolveExistingTarget(
                    context = context,
                    target = ref,
                    expectedRevision = expectedRevision,
                    entries = entries,
                    proposals = proposals,
                )
            }
            val proposal = buildProposal(
                operation = operation,
                proposalId = context.invocationId,
                request = request,
                target = target,
                expectedRevision = expectedRevision,
                evidence = evidence,
                rollbackSource = resolution?.rollbackSource,
                dependsOn = resolution?.dependsOn,
            )
            // 提升需要向用户展示已核验的源条目，其余操作直接暂存。
            val confirmation = if (proposal is MemoryProposal.Promote) {
                val source = requireNotNull(resolution) { "Missing promotion target" }
                promotionConfirmation(context, source.visible, entries)
            } else {
                null
            }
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
     * 在截断或替换历史消息前捕获回滚基线，并建立单次回复事务内的记忆提交会话。
     *
     * @param context 本次最终提交的授权上下文。
     * @param proposals 本批待核验的全部延后提案。
     * @return 封装回滚复核、依赖链与显式授权判断的记忆提交会话。
     */
    override suspend fun beginCommit(
        context: ToolExecutionContext,
        proposals: List<ProposedWrite>,
    ): LocalProposalCommitSession {
        // 截断或原位替换会删除旧修订，必须在同一事务内先固定实际来源，再按提案逐条比较。
        val rollbackSources = if (context.token.replacingMessageId != null &&
            proposals.any { it.proposal is MemoryProposal }
        ) {
            mData.memories(context).rollbackSources()
        } else {
            emptyMap()
        }
        return MemoryCommitSession(
            mData = mData,
            mMemories = mMemories,
            mContext = context,
            mRollbackSources = rollbackSources,
        )
    }

    /**
     * 在查询证据和可见记忆前，校验目标身份并将动态入参转换为写入请求。
     * @param context 决定新建目标表的会话上下文。
     * @param arguments 模型提供的工具参数。
     * @param operation 本次记忆操作。
     * @return 规范化后的规划输入。
     * @throws ToolPreparationException 目标身份不完整、数值越界或正文无效。
     */
    private fun parseRequest(
        context: ToolExecutionContext,
        arguments: JsonObject,
        operation: MemoryOperation,
    ): ParsedMemoryRequest {
        val body = if (operation == MemoryOperation.Upsert) {
            val text = arguments["body"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            // 提前拦截纯空白或超长正文，避免拖到最终回复提交事务中触发领域校验失败回滚。
            if (text.isBlank() || text.length > MemoryWriteValidator.MAX_BODY_LENGTH) {
                throw ToolPreparationException(
                    ToolErrorCode.INVALID_TOOL_ARGUMENTS,
                    "body must contain nonblank memory text within the length limit."
                )
            }
            text
        } else {
            ""
        }
        val kind = if (operation == MemoryOperation.Upsert) {
            MemoryKind.valueOf(arguments["kind"].asString)
        } else {
            null
        }
        val visibility = arguments["visibility"]?.let {
            MemoryVisibility.fromWireValue(it.asString)
                ?: throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
        }
        // 非法主键不可被当作缺省值，否则原本的更新会变成新建。
        val id = arguments.longArgument("memoryId")
        val table = arguments["table"]?.takeUnless { it.isJsonNull }?.asString
        val revision = arguments.longArgument("expectedRevision")
        val target = memoryWriteTarget(
            conversation = context.token.conversation,
            operation = operation,
            id = id,
            table = table,
            revision = revision,
        )
        // 新建时允许的冗余表名和零版本不进入持久化提案。
        return ParsedMemoryRequest(
            target = target,
            expectedRevision = revision.takeIf { target != null },
            body = body,
            kind = kind,
            visibility = visibility,
            sourceMessageId = arguments.longArgument("sourceMessageId") ?: 0L,
            evidenceQuote = arguments["evidence"]?.takeUnless { it.isJsonNull }?.asString.orEmpty(),
        )
    }

    /**
     * 校验已有记忆的可见性、回滚边界、同轮依赖与乐观版本。
     * @param context 包含本轮回滚修订上限的调用上下文。
     * @param target 已有记忆的表与主键。
     * @param expectedRevision 写入所依赖的预览版本。
     * @param entries 当前可见的持久化条目。
     * @param proposals 本轮已暂存的提案。
     * @return 通过校验的目标预览、回滚来源与前序依赖。
     * @throws ToolPreparationException 目标不可修改、版本过期或依赖失效。
     */
    private fun resolveExistingTarget(
        context: ToolExecutionContext,
        target: MemoryRef,
        expectedRevision: Long?,
        entries: List<MemoryEntry>,
        proposals: List<LocalProposal>,
    ): ExistingTargetResolution {
        val revision =
            expectedRevision
                ?: throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        val sources = entries.rollbackSources()
        val visible =
            buildMemoryPreview(entries, proposals, sources).firstOrNull { it.ref == target }
        val rollbackSource = sources[target]
        // 本轮开始后才保存的保留修订可能与先前读到的回滚预估版本同号。
        val limit = context.token.rollbackRevisionLimit
        if (limit != null && rollbackSource != null && rollbackSource.source.retainedRevisionId > limit) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT, REVISION_HINT)
        }
        val dependsOn = resolveParentProposalId(target, visible, proposals)
        // 目标记忆必须存在于当前可见集，防止跨会话主键越权。
        if (visible == null) throw ToolPreparationException(
            ToolErrorCode.MEMORY_NOT_VISIBLE,
            "Check table and memoryId against a visible search_memory result. Do not guess IDs."
        )
        if (visible.status != MemoryStatus.Active) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_PENDING_INVALIDATION)
        }
        if (target.table == MemoryTable.Character) {
            throw ToolPreparationException(ToolErrorCode.INHERITED_MEMORY_READ_ONLY)
        }
        // 连续提案使用叠加视图的版本；已提交来源不能越过尚未发生的前序变更。
        if (visible.revision != revision) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT, REVISION_HINT)
        }
        return ExistingTargetResolution(
            visible = visible,
            rollbackSource = rollbackSource,
            dependsOn = dependsOn,
        )
    }

    /**
     * 只允许沿实际看到的预览继续操作，防止恢复时把同版本的手工正文当成已确认正文。
     *
     * @param target 已有记忆的强类型表名与主键。
     * @param visible 当前可见快照。
     * @param proposals 本轮已暂存的提案。
     * @return 前序未提交提案的标识；无前序修改时为空。
     * @throws ToolPreparationException 前序修改已失效，不能沿其预览版本继续操作。
     */
    private fun resolveParentProposalId(
        target: MemoryRef,
        visible: MemoryPreviewEntry?,
        proposals: List<LocalProposal>,
    ): String? {
        val parent = proposals.filterIsInstance<MemoryProposal>().lastOrNull { proposal ->
            proposal !is MemoryProposal.Promote && proposal.target == target
        } ?: return null
        if (visible?.proposalId != parent.proposalId) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT, REVISION_HINT)
        }
        return parent.proposalId
    }

    /**
     * 根据规划结果构造可在最终回复事务内复核的记忆提案。
     * @param operation 记忆操作类型。
     * @param proposalId 用于同轮去重与依赖校验的调用标识。
     * @param request 经校验的变更内容与可见范围。
     * @param target 显式指定或去重后定位的记忆，新建时为空。
     * @param expectedRevision 目标记忆的预览版本，与目标同时存在。
     * @param evidence 绑定的来源消息，缺省时以最终回复为依据。
     * @param rollbackSource 重生成前冻结的回滚依据。
     * @param dependsOn 需要先成功提交的前序提案标识。
     * @return 与操作类型对应的待提交提案。
     */
    private fun buildProposal(
        operation: MemoryOperation,
        proposalId: String,
        request: ParsedMemoryRequest,
        target: MemoryRef?,
        expectedRevision: Long?,
        evidence: ProposalEvidenceRef?,
        rollbackSource: MemoryRollbackIdentity?,
        dependsOn: String?,
    ): MemoryProposal {
        // Upsert 允许新建或更新，作废与提升已在前置校验中确保目标引用与修订号非空。
        return when (operation) {
            MemoryOperation.Upsert -> MemoryProposal.Upsert(
                proposalId = proposalId,
                target = target,
                expectedRevision = expectedRevision,
                body = request.body,
                kind = requireNotNull(request.kind),
                visibility = request.visibility,
                evidenceQuote = request.evidenceQuote,
                evidence = evidence,
                rollbackSource = rollbackSource,
                dependsOn = dependsOn,
            )

            MemoryOperation.Invalidate -> MemoryProposal.Invalidate(
                proposalId = proposalId,
                target = requireNotNull(target),
                expectedRevision = requireNotNull(expectedRevision),
                evidenceQuote = request.evidenceQuote,
                evidence = evidence,
                rollbackSource = rollbackSource,
                dependsOn = dependsOn,
            )

            MemoryOperation.Promote -> MemoryProposal.Promote(
                proposalId = proposalId,
                target = requireNotNull(target),
                expectedRevision = requireNotNull(expectedRevision),
                evidenceQuote = request.evidenceQuote,
                evidence = evidence,
                rollbackSource = rollbackSource,
                dependsOn = dependsOn,
            )
        }
    }

    /**
     * 生成本轮预览回执，提升只标明复制来源，不改变原条目的修订。
     * @param proposal 需要随最终回复提交的记忆提案。
     * @param confirmation 需要显式授权时展示的确认请求。
     * @return 供执行器暂存并在必要时等待用户确认的计划。
     */
    private fun staged(
        proposal: MemoryProposal,
        confirmation: ToolResult.AwaitingUser? = null,
    ): LocalChangePlan {
        // 暂存提案只影响本轮预览，正式记忆要等待最终消息提交。
        val preview = jsonObject(
            "staged" to true,
            "action" to proposal.operation,
            "proposalId" to proposal.proposalId,
        )
        // 提升只创建角色副本，不消耗源条目的版本。
        when (proposal) {
            is MemoryProposal.Promote -> {
                preview.addProperty("sourceRevision", proposal.expectedRevision)
                preview.addProperty("createsCharacterCopy", true)
            }

            else -> {
                preview.addProperty("nextRevision", (proposal.expectedRevision ?: 0L) + 1L)
            }
        }
        // 更新已有记忆沿用原可见范围，仅新建提案回显传入的 visibility 字段。
        if (proposal is MemoryProposal.Upsert && proposal.target == null) {
            proposal.visibility?.let { preview.addProperty("visibility", it.wireValue) }
        }
        proposal.target?.let { target ->
            preview.addProperty("table", target.table.name)
            preview.addProperty("memoryId", target.id)
        }
        return LocalChangePlan(
            result = ToolResult.Success(preview, ToolWriteDisposition.Proposed),
            confirmation = confirmation,
            stagedProposal = proposal,
        )
    }

    /**
     * 优先复用同轮相同来源的提案，再在相同受众范围内查找已保存的条目。
     * @param context 决定目标会话与发言者的上下文。
     * @param request 尚未指定主键的新建请求。
     * @param entries 当前可见的持久化条目。
     * @param proposals 本轮已暂存的提案。
     * @return 可直接复用的提案或需按版本更新的条目，未命中时为空。
     */
    private fun findDuplicateOrExisting(
        context: ToolExecutionContext,
        request: ParsedMemoryRequest,
        entries: List<MemoryEntry>,
        proposals: List<LocalProposal>,
    ): DuplicateMatch? {
        // 同轮已提出相同内容时直接复用原提案，避免重复创建两条记忆。
        val privateId = privateReader(context, request.visibility)
        val duplicate =
            proposals.filterIsInstance<MemoryProposal.Upsert>().firstOrNull { existing ->
                existing.target == null &&
                    existing.body == request.body &&
                    existing.kind == request.kind &&
                    privateReader(context, existing.visibility) == privateId &&
                    (existing.evidence?.sourceMessageId ?: 0L) == request.sourceMessageId
            }
        if (duplicate != null) return DuplicateMatch.ReuseProposal(duplicate)
        val existing = entries.firstOrNull { entry ->
            entry.target == mData.target(context) &&
                entry.privateCharacterId == privateId &&
                entry.fields.personaId == context.personaId &&
                entry.fields.content.body == request.body &&
                entry.fields.content.kind == request.kind?.name
        }
        return existing?.let(DuplicateMatch::ExistingEntry)
    }

    /**
     * 提升确认使用叠加后的正文和源条目的受众，不能将当前会话的人设误当成源记忆的限制。
     *
     * @param context 本次发言者及会话。
     * @param entry 叠加本轮有效提案的条目。
     * @param entries 已授权的持久化源条目。
     * @return 受限长度的结构化确认，策略允许自动提升时返回空。
     */
    private suspend fun promotionConfirmation(
        context: ToolExecutionContext,
        entry: MemoryPreviewEntry,
        entries: List<MemoryEntry>,
    ): ToolResult.AwaitingUser? {
        // 事件与关系不能由自动提升策略代为确认。
        if (mRuns.policy().autoPromoteMemory && !entry.kind.requiresPromotionConfirmation) {
            return null
        }
        val characters = mMemories.targetInfo(mData.target(context)).characters
        val target = requireNotNull(characters.find { it.id == context.characterId })
        val source = requireNotNull(entries.find { it.ref == entry.ref })
        val personaId = source.fields.personaId
        val personas = if (personaId == null) emptyList() else mMemories.personas()
        val persona = personas.find { it.id == personaId }

        // 仅展示有界摘录，按码点截取避免拆开表情，完整正文仍留在提案中。
        val body = entry.body
        val total = body.codePointCount(0, body.length)
        val excerpt = body.substring(0, body.offsetByCodePoints(0, minOf(total, 1000)))
        val targetAmbiguous =
            target.name.isBlank() || mMemories.hasDuplicateCharacterName(target.name)
        val personaAmbiguous =
            persona == null || persona.name.isBlank() || personas.count { it.name == persona.name } > 1
        val details = MemoryPromotionDetails(
            targetName = target.name.take(500),
            targetId = target.id.takeIf { targetAmbiguous || target.name.length > 500 },
            personaName = persona?.name?.take(500),
            personaId = personaId?.takeIf {
                personaAmbiguous || (persona?.name?.length ?: 0) > 500
            },
            excerpt = excerpt,
            truncated = total > 1000,
            totalLength = total,
        )
        return ToolResult.AwaitingUser(
            question = "",
            kind = ToolUserRequestKind.LocalWriteConfirmation,
            details = ToolConfirmationDetailsCodec.encodePromotion(details),
        )
    }

    private data class ParsedMemoryRequest(
        val target: MemoryRef?,
        val expectedRevision: Long?,
        val body: String,
        val kind: MemoryKind?,
        val visibility: MemoryVisibility?,
        val sourceMessageId: Long,
        val evidenceQuote: String,
    )

    private data class ExistingTargetResolution(
        val visible: MemoryPreviewEntry,
        val rollbackSource: MemoryRollbackIdentity?,
        val dependsOn: String?,
    )

    private sealed interface DuplicateMatch {
        data class ReuseProposal(val proposal: MemoryProposal.Upsert) : DuplicateMatch
        data class ExistingEntry(val entry: MemoryEntry) : DuplicateMatch
    }
}

/** 提案规划和最终提交都必须对事件与关系重新核实显式授权。 */
internal val MemoryKind.requiresPromotionConfirmation: Boolean
    get() = this == MemoryKind.event || this == MemoryKind.relationship

/** 私有记忆只能归属当前发言者，去重与最终保存使用相同的受众规则。 */
internal fun privateReader(
    context: ToolExecutionContext,
    visibility: MemoryVisibility?,
): Long? = context.characterId.takeIf { visibility == MemoryVisibility.Private }
