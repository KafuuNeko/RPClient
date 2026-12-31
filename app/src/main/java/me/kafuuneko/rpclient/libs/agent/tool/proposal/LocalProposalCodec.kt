package me.kafuuneko.rpclient.libs.agent.tool.proposal

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
import me.kafuuneko.rpclient.libs.agent.tool.exactLongOrNull
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRollbackSource
import me.kafuuneko.rpclient.libs.memory.MemoryTable
import me.kafuuneko.rpclient.utils.jsonArray
import me.kafuuneko.rpclient.utils.jsonObject

/**
 * 强类型延后提案与加密检查点 JSON 之间的唯一编解码边界。
 * - 自定义业务字段只存放在独立载荷内，不参与根节点的身份与证据校验。
 * - 集中收拢 JSON 字段名、空值处理和数值读取，避免业务层直接索引裸 JSON。
 */
object LocalProposalCodec {
    /**
     * 将强类型提案编码为可写入本机检查点的 JSON 对象。
     *
     * @param proposal 待持久化的领域提案。
     * @return 供检查点持久化的独立快照。
     * @throws IllegalArgumentException 提案缺少用于去重和依赖校验的身份。
     */
    fun encode(proposal: LocalProposal): JsonObject {
        require(proposal.proposalId.isNotBlank()) { "Missing proposal ID" }
        // 证据只由提案本身提供，自定义载荷不能覆盖这些元数据。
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

            is CustomProposal -> jsonObject(
                "operation" to proposal.operation,
                "proposalId" to proposal.proposalId,
                "sourceMessageId" to proposal.evidence?.sourceMessageId,
                "sourceFingerprint" to proposal.evidence?.sourceFingerprint,
                "payload" to proposal.payload,
            )
        }
    }

    /**
     * 将检查点内存储的 JSON 提案还原为强类型对象。
     *
     * @param raw 从本机检查点解密读取的提案对象。
     * @return 对应领域或自定义类型的延后提案。
     * @throws IllegalArgumentException 提案身份、载荷、可见性或整数无效。
     */
    fun decode(raw: JsonObject): LocalProposal {
        // 只从根节点读取身份和证据，不能让扩展工具的同名业务参数改变授权依据。
        val operation = raw.requiredString("operation")
        val proposalId = raw.requiredString("proposalId")
        require(proposalId.isNotBlank()) { "Missing proposal ID" }
        val evidence = decodeEvidence(raw)
        return when (operation) {
            MemoryOperation.Upsert.id -> decodeUpsert(raw, proposalId, evidence)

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
                changes = decodeSceneChanges(raw.getAsJsonArray("changes")),
                evidenceQuote = raw.optionalString("evidence").orEmpty(),
                evidence = evidence,
            )

            else -> {
                val payload = raw["payload"]
                require(payload != null && payload.isJsonObject) { "Invalid custom proposal payload" }
                CustomProposal(
                    operation = operation,
                    proposalId = proposalId,
                    evidence = evidence,
                    payload = payload.asJsonObject.deepCopy(),
                )
            }
        }
    }

    /**
     * 按新建或修改所需的成对身份恢复记忆，未知可见性不能降级为共享。
     * @param raw 解密后的记忆提案。
     * @param proposalId 用于去重和同轮依赖的提案标识。
     * @param evidence 根节点绑定的证据。
     * @return 保留原始受众和回滚依据的记忆提案。
     * @throws IllegalArgumentException 修改身份不完整或可见性无效。
     */
    private fun decodeUpsert(
        raw: JsonObject,
        proposalId: String,
        evidence: ProposalEvidenceRef?,
    ): MemoryProposal.Upsert {
        // 已持久化的修改必须有乐观锁，新建则不允许携带孤立的版本号。
        val target = decodeOptionalMemoryRef(raw)
        val revision = raw.optionalLong("expectedRevision")
        require((target == null) == (revision == null)) { "Incomplete memory update identity" }
        val visibility = raw.optionalString("visibility")?.let {
            requireNotNull(MemoryVisibility.fromWireValue(it)) { "Unknown memory visibility" }
        }
        // 保留同轮依赖与重生成前的来源，提交时仍需复核两者。
        return MemoryProposal.Upsert(
            proposalId = proposalId,
            target = target,
            expectedRevision = revision,
            body = raw.requiredString("body"),
            kind = MemoryKind.valueOf(raw.requiredString("kind")),
            visibility = visibility,
            evidenceQuote = raw.optionalString("evidence").orEmpty(),
            evidence = evidence,
            rollbackSource = decodeRollbackIdentity(raw),
            dependsOn = raw.optionalString("dependsOn"),
        )
    }

    /**
     * 将原生值或 JSON 文本转换为剧情增量，省略值和 JSON 空值均表示删除。
     * @param changes 经工具契约校验的剧情路径变更。
     * @return 可直接应用或编码的剧情增量。
     * @throws IllegalArgumentException 同一项变更指定了两种值或 JSON 文本无效。
     */
    fun parseSceneChanges(changes: JsonArray): List<SceneStateChange> =
        changes.mapIndexed { index, element ->
            val change = element.asJsonObject
            if (change.has("value") && change.has("value_json")) {
                SceneStateCodec.invalidChange(
                    index,
                    ".value_json",
                    "Supply either value or value_json, not both."
                )
            }
            val value = change["value"] ?: change.optionalString("value_json")?.let { encoded ->
                // 解析器异常可能带入原始文本，只公开数组位置和改正方法。
                try {
                    AgentJson.parse(encoded)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    SceneStateCodec.invalidChange(
                        index,
                        ".value_json",
                        "Supply one valid JSON value or use value directly."
                    )
                }
            }
            SceneStateChange(
                path = scenePath(change),
                value = value?.takeUnless { it.isJsonNull },
            )
        }

    /** 检查点只保存已解析的值，拒绝把未转换的工具参数误判为删除。 */
    private fun decodeSceneChanges(changes: JsonArray): List<SceneStateChange> =
        changes.map { element ->
            val change = element.asJsonObject
            require(!change.has("value_json")) { "Unexpected encoded scene value in checkpoint" }
            SceneStateChange(
                path = scenePath(change),
                value = change["value"]?.takeUnless { it.isJsonNull })
        }

    private fun scenePath(change: JsonObject): List<String> =
        change.getAsJsonArray("path").map { it.asString }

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
        get(key)?.takeUnless { it.isJsonNull }?.let {
            require(it.isJsonPrimitive && it.asJsonPrimitive.isString) { "Invalid string proposal field: $key" }
            it.asString
        }

    private fun JsonObject.requiredLong(key: String): Long =
        requireNotNull(optionalLong(key)) { "Missing proposal field: $key" }

    private fun JsonObject.optionalLong(key: String): Long? =
        get(key)?.takeUnless { it.isJsonNull }?.let {
            requireNotNull(it.exactLongOrNull()) { "Invalid integer proposal field: $key" }
        }
}
