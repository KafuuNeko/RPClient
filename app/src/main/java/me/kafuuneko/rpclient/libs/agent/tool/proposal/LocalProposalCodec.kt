package me.kafuuneko.rpclient.libs.agent.tool.proposal

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRollbackSource
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 强类型延后提案与加密检查点 JSON 之间的唯一编解码边界。
 * - 保持既有检查点字段名与结构兼容，避免应用升级中断等待中的运行。
 * - 集中收拢 JSON 字段名、空值处理和数值读取，避免业务层直接索引裸 JSON。
 */
object LocalProposalCodec {
    private val RESERVED_CUSTOM_KEYS = setOf(
        "operation",
        "proposalId",
        "sourceMessageId",
        "sourceFingerprint",
    )

    /**
     * 将强类型提案编码为可写入本机检查点的 JSON 对象。
     *
     * @param proposal 待持久化的领域提案。
     * @return 保持检查点字段约定的 JSON 快照。
     */
    fun encode(proposal: LocalProposal): JsonObject {
        // 统一沿用既有检查点字段键名，确保运行中升级的等待检查点无损兼容。
        return when (proposal) {
            is MemoryProposal.Upsert -> encodeMemoryBase(proposal).apply {
                addProperty("body", proposal.body)
                addProperty("kind", proposal.kind.name)
                proposal.visibility?.let { addProperty("visibility", it.wireValue) }
            }

            is MemoryProposal.Invalidate -> encodeMemoryBase(proposal)
            is MemoryProposal.Promote -> encodeMemoryBase(proposal)
            is SceneUpdateProposal -> jsonObject(
                "operation" to proposal.operation,
                "proposalId" to proposal.proposalId,
                "expectedRevision" to proposal.expectedRevision,
                "evidence" to proposal.evidenceQuote.takeIf(String::isNotEmpty),
                "sourceMessageId" to proposal.evidence?.sourceMessageId,
                "sourceFingerprint" to proposal.evidence?.sourceFingerprint,
                "changes" to encodeSceneChanges(proposal.changes),
            )

            is CustomProposal -> proposal.payload.deepCopy().apply {
                addProperty("operation", proposal.operation)
                addProperty("proposalId", proposal.proposalId)
                proposal.evidence?.let { ref ->
                    addProperty("sourceMessageId", ref.sourceMessageId)
                    ref.sourceFingerprint?.let { addProperty("sourceFingerprint", it) }
                }
            }
        }
    }

    /**
     * 将检查点内存储的 JSON 提案还原为强类型对象。
     *
     * @param raw 从本机检查点解密读取的提案对象。
     * @return 对应领域或自定义类型的延后提案。
     */
    fun decode(raw: JsonObject): LocalProposal {
        val operation = raw.requiredString("operation")
        val proposalId = raw.optionalString("proposalId").orEmpty()
        val evidence = decodeEvidence(raw)
        return when (operation) {
            MemoryOperation.Upsert.id -> MemoryProposal.Upsert(
                proposalId = proposalId,
                target = decodeOptionalMemoryRef(raw),
                expectedRevision = raw.optionalLong("expectedRevision"),
                body = raw.requiredString("body"),
                kind = MemoryKind.valueOf(raw.requiredString("kind")),
                visibility = MemoryVisibility.fromWireValue(raw.optionalString("visibility")),
                evidenceQuote = raw.optionalString("evidence").orEmpty(),
                evidence = evidence,
                rollbackSource = decodeRollbackIdentity(raw),
                dependsOn = raw.optionalString("dependsOn"),
            )

            MemoryOperation.Invalidate.id -> MemoryProposal.Invalidate(
                proposalId = proposalId,
                target = decodeRequiredMemoryRef(raw),
                expectedRevision = raw.requiredLong("expectedRevision"),
                evidenceQuote = raw.optionalString("evidence").orEmpty(),
                evidence = evidence,
                rollbackSource = decodeRollbackIdentity(raw),
                dependsOn = raw.optionalString("dependsOn"),
            )

            MemoryOperation.Promote.id -> MemoryProposal.Promote(
                proposalId = proposalId,
                target = decodeRequiredMemoryRef(raw),
                expectedRevision = raw.requiredLong("expectedRevision"),
                evidenceQuote = raw.optionalString("evidence").orEmpty(),
                evidence = evidence,
                rollbackSource = decodeRollbackIdentity(raw),
                dependsOn = raw.optionalString("dependsOn"),
            )

            SCENE_UPDATE_OPERATION -> SceneUpdateProposal(
                proposalId = proposalId,
                expectedRevision = raw.requiredLong("expectedRevision"),
                changes = parseSceneChanges(raw.getAsJsonArray("changes")),
                evidenceQuote = raw.optionalString("evidence").orEmpty(),
                evidence = evidence,
            )

            else -> {
                // 保留自定义提案中的扩展字段，避免通用外框字段重复混入载荷。
                val extra = JsonObject()
                raw.entrySet().forEach { (key, value) ->
                    if (key !in RESERVED_CUSTOM_KEYS) extra.add(key, value.deepCopy())
                }
                CustomProposal(
                    operation = operation,
                    proposalId = proposalId,
                    evidence = evidence,
                    payload = extra,
                )
            }
        }
    }

    /**
     * 解析剧情增量数组，同时兼容工具入参中的 `value` 与 `value_json` 两种编码形式。
     *
     * @param changes 剧情路径变更 JSON 数组。
     * @return 供剧情状态编解码器校验与应用的增量列表。
     */
    fun parseSceneChanges(changes: JsonArray): List<SceneStateChange> = changes.map { element ->
        val change = element.asJsonObject
        require(!(change.has("value") && change.has("value_json"))) { "Conflicting scene values" }
        val path = change.getAsJsonArray("path").map { it.asString }
        val value = if (change.has("value")) {
            change["value"].takeUnless { it.isJsonNull }
        } else {
            change["value_json"]?.takeUnless { it.isJsonNull }?.asString?.let { AgentJson.parse(it) }
        }
        SceneStateChange(path = path, value = value)
    }

    private fun encodeMemoryBase(proposal: MemoryProposal): JsonObject = jsonObject(
        "operation" to proposal.operation,
        "proposalId" to proposal.proposalId,
        "memoryId" to proposal.target?.id,
        "table" to proposal.target?.table?.name,
        "expectedRevision" to proposal.expectedRevision,
        "evidence" to proposal.evidenceQuote.takeIf(String::isNotEmpty),
        "sourceMessageId" to proposal.evidence?.sourceMessageId,
        "sourceFingerprint" to proposal.evidence?.sourceFingerprint,
        "rollbackSource" to proposal.rollbackSource?.let(::encodeRollbackIdentity),
        "dependsOn" to proposal.dependsOn,
    )

    private fun encodeRollbackIdentity(identity: MemoryRollbackIdentity): JsonObject = jsonObject(
        "uuid" to identity.uuid,
        "headRevision" to identity.source.headRevision,
        "retainedRevisionId" to identity.source.retainedRevisionId,
    )

    private fun encodeSceneChanges(changes: List<SceneStateChange>): JsonArray = jsonArray(
        changes.map { change ->
            JsonObject().apply {
                add("path", JsonArray().apply { change.path.forEach(::add) })
                change.value?.let { add("value", it.deepCopy()) }
            }
        }
    )

    private fun decodeEvidence(raw: JsonObject): ProposalEvidenceRef? {
        val messageId = raw.optionalLong("sourceMessageId")?.takeIf { it > 0L } ?: return null
        return ProposalEvidenceRef(
            sourceMessageId = messageId,
            sourceFingerprint = raw.optionalString("sourceFingerprint"),
        )
    }

    private fun decodeOptionalMemoryRef(raw: JsonObject): MemoryRef? {
        val id = raw.optionalLong("memoryId")
        val table = raw.optionalString("table")
        if (id == null && table == null) return null
        require(id != null && id > 0L && !table.isNullOrBlank()) { "Incomplete memory reference" }
        return MemoryRef(table = MemoryTable.valueOf(table), id = id)
    }

    private fun decodeRequiredMemoryRef(raw: JsonObject): MemoryRef =
        requireNotNull(decodeOptionalMemoryRef(raw)) { "Missing memory reference" }

    private fun decodeRollbackIdentity(raw: JsonObject): MemoryRollbackIdentity? {
        val element = raw["rollbackSource"]?.takeUnless { it.isJsonNull } ?: return null
        val node = element.asJsonObject
        return MemoryRollbackIdentity(
            uuid = node.requiredString("uuid"),
            source = MemoryRollbackSource(
                headRevision = node.requiredLong("headRevision"),
                retainedRevisionId = node.requiredLong("retainedRevisionId"),
            ),
        )
    }

    private fun JsonObject.requiredString(key: String): String =
        requireNotNull(optionalString(key)) { "Missing proposal field: $key" }

    private fun JsonObject.optionalString(key: String): String? =
        get(key)?.takeUnless { it.isJsonNull }?.asString

    private fun JsonObject.requiredLong(key: String): Long =
        requireNotNull(optionalLong(key)) { "Missing proposal field: $key" }

    private fun JsonObject.optionalLong(key: String): Long? =
        get(key)?.takeUnless { it.isJsonNull }?.asLong
}
