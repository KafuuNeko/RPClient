package me.kafuuneko.rpclient.libs.agent.tool.builtin.memory

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.tool.exactLongOrNull
import me.kafuuneko.rpclient.libs.agent.tool.proposal.LocalProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryProposal
import me.kafuuneko.rpclient.libs.agent.tool.proposal.MemoryRollbackIdentity
import me.kafuuneko.rpclient.libs.memory.MemoryEntry
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryStatus
import me.kafuuneko.rpclient.libs.memory.MemoryTable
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
    /**
     * 转换为模型搜索结果项的有界 JSON 视图。
     * @return 仅含可见身份、预览状态和有限正文摘录的搜索结果。
     */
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
    val id = arguments["memoryId"]?.exactLongOrNull()
    val table = arguments["table"]?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }
    return memoryRefOrNull(id, table?.asString)
}

/**
 * 从已按目标精度解析的主键和表名构造记忆引用。
 * @param id 记忆主键。
 * @param tableName 工具提供的表名。
 * @return 有效引用，主键非正或表名未知时为空。
 */
internal fun memoryRefOrNull(id: Long?, tableName: String?): MemoryRef? {
    if (id == null || id <= 0L) return null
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
 * 在已提交的记忆之上按顺序预演本轮提案，供后续工具读取与写入校验。
 *
 * @param entries 当前会话允许读取的记忆。
 * @param proposals 尚未提交的本轮强类型操作。
 * @param sources 与预览一起读取的回滚来源。
 * @return 带提案标记和预览版本的临时记忆列表。
 */
internal fun buildMemoryPreview(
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

            is MemoryProposal.Invalidate -> requireNotNull(old) { "Missing invalidation preview" }.copy(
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
