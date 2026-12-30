package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.model.ToolUserRequestKind
import me.kafuuneko.rpclient.libs.agent.runtime.AgentLocalDataRepository
import me.kafuuneko.rpclient.libs.agent.runtime.AgentMessage
import me.kafuuneko.rpclient.libs.agent.tool.MemoryPromotionDetails
import me.kafuuneko.rpclient.libs.agent.tool.ToolConfirmationDetailsCodec
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.agent.tool.ToolWriteDisposition
import me.kafuuneko.rpclient.libs.agent.tool.base.LocalChangePlan
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalCommitSession
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposalHandler
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryOperation
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryRollbackIdentity
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryVisibility
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposalEvidenceRef
import me.kafuuneko.rpclient.libs.agent.tool.proposal.ProposedWrite
import me.kafuuneko.rpclient.libs.memory.MemoryDraft
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRestoreValidator
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.libs.memory.MemoryWriteValidator
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.entity.MemorySourceFields
import me.kafuuneko.rpclient.libs.room.entity.ProposalOutcome
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.MemoryRepository
import me.kafuuneko.rpclient.utils.jsonObject

/** 叠加本轮待提交提案后的记忆只读预览项，供检索、读取和写入校验共用。 */
data class MemoryPreviewEntry(
    val ref: MemoryRef? = null,
    val revision: Long,
    val kind: MemoryKind,
    val status: MemoryStatus,
    val body: String,
    val proposed: Boolean,
    val proposalId: String? = null,
) {
    /** 转换为模型搜索结果项的有界 JSON 视图。 */
    fun toSearchItemJson(): JsonObject = jsonObject(
        "memoryId" to ref?.id,
        "table" to ref?.table?.name,
        "revision" to revision,
        "kind" to kind.name,
        "status" to status.name,
        "proposed" to proposed,
        "proposalId" to proposalId,
        "excerpt" to body.take(180),
    )
}

/**
 * 从工具动态入参中解析目标记忆引用，供读取与写入边界共用。
 *
 * @param arguments 工具调用的结构化参数。
 * @return 合法的表名与正整数主键；缺失或非法时返回空。
 */
internal fun parseMemoryRefOrNull(arguments: JsonObject): MemoryRef? {
    val id = arguments["memoryId"]?.takeUnless { it.isJsonNull }?.asLong?.takeIf { it > 0L }
        ?: return null
    val tableName = arguments["table"]?.takeUnless { it.isJsonNull }?.asString ?: return null
    val table = MemoryTable.entries.firstOrNull { it.name == tableName } ?: return null
    return MemoryRef(table = table, id = id)
}

/**
 * 提取回滚预览的强类型持久化来源，供规划、后续工具读取和最终回滚前复核。
 *
 * @return 按强类型 [MemoryRef] 索引的回滚来源身份，不进入模型可见的记忆视图。
 */
internal fun List<MemoryEntry>.rollbackSources(): Map<MemoryRef, MemoryRollbackIdentity> =
    buildMap {
        for (entry in this@rollbackSources) {
            val source = entry.rollbackSource ?: continue
            put(entry.ref, MemoryRollbackIdentity(uuid = entry.fields.uuid, source = source))
        }
    }

/**
 * 记忆写入领域服务，同时承担准备、叠加预览和最终回复提案提交。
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
        memoryView(mData.memories(context), mData.proposals(context.token.runId))

    /**
     * 在已提交的记忆之上按顺序预演本轮提案，供后续工具读取与写入校验。
     *
     * @param entries 当前会话允许读取的记忆。
     * @param proposals 尚未提交的本轮强类型操作。
     * @param sources 与预览一起读取的回滚来源。
     * @return 带提案标记和预览版本的临时记忆列表。
     */
    private fun memoryView(
        entries: List<MemoryEntry>,
        proposals: List<LocalProposal>,
        sources: Map<MemoryRef, MemoryRollbackIdentity> = entries.rollbackSources(),
    ): List<MemoryPreviewEntry> {
        // 先加载数据库内当前会话可见的已提交记忆快照。
        val view = entries.map { entry ->
            MemoryPreviewEntry(
                ref = entry.ref,
                revision = entry.fields.currentRevision,
                kind = MemoryKind.valueOf(entry.fields.content.kind),
                status = MemoryStatus.valueOf(entry.fields.content.status),
                body = entry.fields.content.body,
                proposed = false,
            )
        }.toMutableList()
        // 前序修改过期后，后续提案即使碰巧与手工版本同号也不能继续叠加。
        val stale = mutableSetOf<MemoryRef>()
        proposals.filterIsInstance<MemoryProposal>().forEach { proposal ->
            if (proposal is MemoryProposal.Promote) return@forEach
            val target = proposal.target
            val old = if (target != null) {
                if (target in stale) return@forEach
                val current = view.firstOrNull { it.ref == target }
                val sourceChanged = proposal.rollbackSource != sources[target]
                if (sourceChanged || current == null || current.revision != proposal.expectedRevision) {
                    stale.add(target)
                    return@forEach
                }
                current
            } else {
                if (proposal !is MemoryProposal.Upsert) return@forEach
                null
            }
            val next = when (proposal) {
                is MemoryProposal.Upsert -> MemoryPreviewEntry(
                    ref = old?.ref,
                    revision = (old?.revision ?: 0L) + 1L,
                    kind = proposal.kind,
                    status = MemoryStatus.Active,
                    body = proposal.body,
                    proposed = true,
                    proposalId = proposal.proposalId,
                )

                is MemoryProposal.Invalidate -> requireNotNull(old).copy(
                    status = MemoryStatus.Invalidated,
                    revision = old.revision + 1L,
                    proposed = true,
                    proposalId = proposal.proposalId,
                )

                is MemoryProposal.Promote -> return@forEach
            }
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
        try {
            val request = parseRequest(context, arguments, operation)
            val evidence = mData.bindEvidence(context, request.sourceMessageId)
            // 本次规划共用同一份可见记忆与暂存快照，提交时仍在事务内复核。
            val entries = mData.memories(context)
            val proposals = mData.proposals(context.token.runId)
            var target = request.target
            var expectedRevision = request.expectedRevision
            if (operation == MemoryOperation.Upsert && !request.hasTargetIdentity) {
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
            val resolution = if (request.hasTargetIdentity || target != null) {
                resolveExistingTarget(
                    context = context,
                    target = target,
                    expectedRevision = expectedRevision,
                    entries = entries,
                    proposals = proposals,
                )
            } else {
                null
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
            val confirmation = if (proposal is MemoryProposal.Promote) {
                promotionConfirmation(context, requireNotNull(resolution).visible, entries)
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
        return MemoryCommitSession(mContext = context, mRollbackSources = rollbackSources)
    }

    /** 单次最终回复短事务内的记忆提案提交会话。 */
    private inner class MemoryCommitSession(
        private val mContext: ToolExecutionContext,
        private val mRollbackSources: Map<MemoryRef, MemoryRollbackIdentity>,
    ) : LocalProposalCommitSession {
        private val mAppliedProposals = mutableSetOf<String>()
        private val mFailedTargets = mutableSetOf<MemoryRef>()

        override suspend fun commit(
            write: ProposedWrite,
            policy: AgentPolicy,
            enabledTools: Set<String>,
            finalMessageId: Long,
            verifyEvidence: suspend (ProposalEvidenceRef?) -> Boolean,
        ): ProposalOutcome {
            val proposal = write.proposal as? MemoryProposal
                ?: error("Unexpected proposal type for memory commit session")
            val target = proposal.target
            val isPromotion = proposal is MemoryProposal.Promote
            // 保持冲突优先于策略拒绝、策略优先于证据校验的既定裁决顺序。
            val outcome = when {
                target != null && proposal.rollbackSource != mRollbackSources[target] ->
                    ProposalOutcome.Conflict

                proposal.dependsOn != null && proposal.dependsOn !in mAppliedProposals ->
                    ProposalOutcome.Conflict

                target != null && target in mFailedTargets ->
                    ProposalOutcome.Conflict

                write.toolId !in enabledTools || policy.memoryReadOnly && write.writesMemory ->
                    ProposalOutcome.PolicyRejected

                isPromotion && !write.confirmationGranted &&
                    (!policy.autoPromoteMemory || requiresExplicitConsent(mContext, target)) ->
                    ProposalOutcome.PolicyRejected

                else -> {
                    val source = mData.proposalSource(mContext, proposal.evidence, finalMessageId)
                    when {
                        source == null -> ProposalOutcome.EvidenceRejected
                        commitMemory(
                            mContext,
                            proposal,
                            source,
                            finalMessageId
                        ) -> ProposalOutcome.Applied

                        else -> ProposalOutcome.Conflict
                    }
                }
            }
            // 提升不会改源版本，自身失败不阻断后续编辑或独立条目。
            if (outcome == ProposalOutcome.Applied) {
                if (proposal.proposalId.isNotBlank()) mAppliedProposals.add(proposal.proposalId)
            } else if (target != null && !isPromotion) {
                mFailedTargets.add(target)
            }
            return outcome
        }
    }

    /** 解析并前置校验工具动态入参，隔离 JSON 读取边界与核心领域逻辑。 */
    private fun parseRequest(
        context: ToolExecutionContext,
        arguments: JsonObject,
        operation: MemoryOperation,
    ): ParsedMemoryRequest {
        val body = if (operation == MemoryOperation.Upsert) {
            val text = arguments["body"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()
            // 提前拦截纯空白或超长正文，避免拖到最终回复提交事务中触发领域校验失败回滚。
            if (text.isBlank() || text.length > MemoryWriteValidator.MAX_BODY_LENGTH) {
                throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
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
        val visibility = if (operation == MemoryOperation.Upsert) {
            MemoryVisibility.fromWireValue(
                arguments["visibility"]?.takeUnless { it.isJsonNull }?.asString
            )
        } else {
            null
        }
        val rawMemoryId = arguments["memoryId"]?.takeUnless { it.isJsonNull }?.asLong
        val hasTable = arguments.has("table")
        val rawTable = arguments["table"]?.takeUnless { it.isJsonNull }?.asString
        val hasExpectedRevision = arguments.has("expectedRevision")
        val rawExpectedRevision =
            arguments["expectedRevision"]?.takeUnless { it.isJsonNull }?.asLong
        val sourceMessageId =
            arguments["sourceMessageId"]?.takeUnless { it.isJsonNull }?.asLong ?: 0L
        val evidenceQuote =
            arguments["evidence"]?.takeUnless { it.isJsonNull }?.asString.orEmpty()

        // 新建记忆先归一化表名和 0 版本等常见冗余参数，再进入证据与去重校验。
        if (operation == MemoryOperation.Upsert && rawMemoryId == null) {
            validateNewMemoryIdentity(context, rawTable, rawExpectedRevision)
            return ParsedMemoryRequest(
                hasTargetIdentity = false,
                target = null,
                expectedRevision = null,
                body = body,
                kind = kind,
                visibility = visibility,
                sourceMessageId = sourceMessageId,
                evidenceQuote = evidenceQuote,
            )
        }
        if (rawMemoryId == null) {
            if (operation != MemoryOperation.Upsert || hasTable || hasExpectedRevision) {
                throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
            }
        }
        if (!hasTable || !hasExpectedRevision) {
            throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        }
        val target = parseMemoryRefOrNull(arguments)
        val expectedRevision = rawExpectedRevision
            ?: throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        return ParsedMemoryRequest(
            hasTargetIdentity = true,
            target = target,
            expectedRevision = expectedRevision,
            body = body,
            kind = kind,
            visibility = visibility,
            sourceMessageId = sourceMessageId,
            evidenceQuote = evidenceQuote,
        )
    }

    /** 新建记忆时兼容当前会话表名与 0 版本，仍拒绝跨表、角色表和大于 0 的孤立版本。 */
    private fun validateNewMemoryIdentity(
        context: ToolExecutionContext,
        table: String?,
        revision: Long?,
    ) {
        // 区分只读角色表与跨会话表错误，避免模型误将继承表当作新建目标。
        val expectedTable = when (context.token.conversation) {
            is ConversationRef.Single -> MemoryTable.Chat.name
            is ConversationRef.Group -> MemoryTable.Group.name
        }
        if (table != null && table != expectedTable) {
            throw ToolPreparationException(
                if (table == MemoryTable.Character.name) {
                    ToolErrorCode.INHERITED_MEMORY_READ_ONLY
                } else {
                    ToolErrorCode.INVALID_MEMORY_TABLE
                }
            )
        }
        // 新建条目仅接受缺省或 0 版本，拒绝孤立的非零预期修订号。
        if (revision != null && revision != 0L) {
            throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        }
    }

    /** 校验已有目标记忆的可见性、回滚来源边界、前序提案依赖与乐观版本号。 */
    private fun resolveExistingTarget(
        context: ToolExecutionContext,
        target: MemoryRef?,
        expectedRevision: Long?,
        entries: List<MemoryEntry>,
        proposals: List<LocalProposal>,
    ): ExistingTargetResolution {
        val revision =
            expectedRevision
                ?: throw ToolPreparationException(ToolErrorCode.INCOMPLETE_MEMORY_IDENTITY)
        val sources = entries.rollbackSources()
        val visible = target?.let { key ->
            memoryView(entries = entries, proposals = proposals, sources = sources)
                .firstOrNull { it.ref == key }
        }
        val rollbackSource = target?.let { key ->
            sources[key]?.also { source ->
                // 本轮开始后才保存的保留修订可能与先前读到的回滚预估版本同号。
                val limit = context.token.rollbackRevisionLimit
                if (limit != null && source.source.retainedRevisionId > limit) {
                    throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT)
                }
            }
        }
        val dependsOn = target?.let { key -> resolveParentProposalId(key, visible, proposals) }
        // 目标记忆必须存在于当前可见集，防止跨会话主键越权。
        if (visible == null) throw ToolPreparationException(ToolErrorCode.MEMORY_NOT_VISIBLE)
        if (visible.status != MemoryStatus.Active) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_PENDING_INVALIDATION)
        }
        if (visible.ref?.table == MemoryTable.Character) {
            throw ToolPreparationException(ToolErrorCode.INHERITED_MEMORY_READ_ONLY)
        }
        // 连续提案使用叠加视图的版本；已提交来源不能越过尚未发生的前序变更。
        if (visible.revision != revision) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT)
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
        val parentId = parent.proposalId.takeIf(String::isNotBlank)
        if (parentId == null || visible?.proposalId != parentId) {
            throw ToolPreparationException(ToolErrorCode.MEMORY_REVISION_CONFLICT)
        }
        return parentId
    }

    /** 按操作类型构造对应的强类型记忆提案。 */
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

    /** 提升回执只标明复制来源，更新与作废才预报下一修订号。 */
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

    /** 同轮重复提案直接复用，已保存同内容条目转换为带版本的幂等更新。 */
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
        if (mRuns.policy().autoPromoteMemory && entry.kind !in AUTO_PROMOTE_BLOCKED_KINDS) {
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

    /** 最终提交时按实际源条目复核强制确认的记忆类别。 */
    private suspend fun requiresExplicitConsent(
        context: ToolExecutionContext,
        target: MemoryRef?,
    ): Boolean {
        if (target == null) return true
        val current = context.copy(token = context.token.copy(replacingMessageId = null))
        return mData.memories(current).any { entry ->
            entry.ref == target && MemoryKind.valueOf(entry.fields.content.kind) in AUTO_PROMOTE_BLOCKED_KINDS
        }
    }

    private fun privateReader(
        context: ToolExecutionContext,
        visibility: MemoryVisibility?,
    ): Long? = context.characterId.takeIf { visibility == MemoryVisibility.Private }

    /**
     * 短事务内复核修订并落库记忆，继承条目只能通过显式提升授权写入。
     *
     * @param context 本次调用的授权上下文。
     * @param proposal 已通过冲突与策略复核的强类型记忆提案。
     * @param source 已通过指纹核验的依据消息。
     * @param finalMessageId 本次最终提交的角色消息主键。
     * @return 提案是否仍然有效并已写入。
     */
    private suspend fun commitMemory(
        context: ToolExecutionContext,
        proposal: MemoryProposal,
        source: AgentMessage,
        finalMessageId: Long,
    ): Boolean {
        val sourceId = source.id
        val quote = proposal.evidenceQuote
        val exact = AgentLocalDataRepository.matchEvidenceQuote(source.content, quote)
        val start = exact?.let(source.content::indexOf)
        // 引用只能来自当前可见集；写入继承条目必须显式提升授权，不能跨表偷偷改通用记忆。
        val existing = proposal.target?.let { target ->
            mData.memories(context.copy(token = context.token.copy(replacingMessageId = null)))
                .firstOrNull { it.ref == target }
                ?: return false
        }
        if (existing != null && existing.fields.currentRevision != proposal.expectedRevision) {
            return false
        }
        if (proposal is MemoryProposal.Promote) {
            val promotedSource = requireNotNull(existing)
            return mMemories.tryPromote(
                target = promotedSource.target,
                ref = promotedSource.ref,
                expectedRevision = proposal.expectedRevision,
                characterId = context.characterId,
            ) != null
        }
        require(existing == null || existing.target == mData.target(context)) {
            "Inherited memory is read only"
        }
        val draft = when (proposal) {
            is MemoryProposal.Upsert -> MemoryDraft(
                body = proposal.body,
                kind = proposal.kind,
                status = MemoryStatus.Active,
                importance = existing?.fields?.content?.importance ?: 50,
                pinned = existing?.fields?.content?.pinned ?: false,
                personaId = if (existing != null) existing.fields.personaId else context.personaId,
                privateCharacterId = if (existing != null) {
                    existing.privateCharacterId
                } else {
                    privateReader(context, proposal.visibility)
                },
                overrideCharacterMemoryId = existing?.overrideCharacterMemoryId,
            )

            is MemoryProposal.Invalidate -> {
                val targetEntry = requireNotNull(existing)
                MemoryDraft(
                    body = targetEntry.fields.content.body,
                    kind = MemoryKind.valueOf(targetEntry.fields.content.kind),
                    status = MemoryStatus.Invalidated,
                    importance = targetEntry.fields.content.importance,
                    pinned = targetEntry.fields.content.pinned,
                    personaId = targetEntry.fields.personaId,
                    privateCharacterId = targetEntry.privateCharacterId,
                    overrideCharacterMemoryId = targetEntry.overrideCharacterMemoryId,
                )
            }

            is MemoryProposal.Promote -> error("Unreachable promotion branch")
        }
        val evidence = MemorySourceFields(
            revisionId = 0,
            sourceKind = if (context.token.conversation is ConversationRef.Single) {
                "ChatMessage"
            } else {
                "GroupMessage"
            },
            confidence = "Observed",
            sourceKey = "${context.token.conversation.key}/$sourceId",
            chatMessageId = sourceId.takeIf { context.token.conversation is ConversationRef.Single },
            groupMessageId = sourceId.takeIf { context.token.conversation is ConversationRef.Group },
            authorKey = when {
                source.user -> "user"
                context.token.conversation is ConversationRef.Single -> "character/${context.characterId}"
                source.speakerCharacterId != null -> "character/${source.speakerCharacterId}"
                else -> source.speaker.orEmpty()
            },
            fingerprint = MemoryRestoreValidator.fingerprint(source.content),
            quote = exact ?: quote,
            rangeStart = start,
            rangeEnd = start?.let { it + exact.length },
            originRef = proposal.proposalId.ifBlank { context.invocationId },
            createdAt = System.currentTimeMillis(),
        )
        mMemories.saveAgent(
            target = mData.target(context),
            draft = draft,
            ref = existing?.ref,
            expectedRevision = proposal.expectedRevision ?: 0L,
            evidence = listOf(evidence),
            floorMessageId = finalMessageId,
        )
        return true
    }

    private data class ParsedMemoryRequest(
        val hasTargetIdentity: Boolean,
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

    companion object {
        private val AUTO_PROMOTE_BLOCKED_KINDS = setOf(MemoryKind.event, MemoryKind.relationship)
    }
}
