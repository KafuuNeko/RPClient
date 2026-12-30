package me.kafuuneko.rpclient.libs.agent.tool.proposal

import com.google.gson.JsonObject
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.memory.MemoryKind
import me.kafuuneko.rpclient.libs.memory.MemoryRef
import me.kafuuneko.rpclient.libs.memory.MemoryRollbackSource

/** 记忆操作的持久化身份，类名变化不改变检查点编码。 */
enum class MemoryOperation(val id: String) {
    Upsert("upsert_memory"),
    Invalidate("invalidate_memory"),
    Promote("promote_memory_scope"),
}

/** 剧情状态更新操作的持久化身份。 */
internal const val SCENE_UPDATE_OPERATION = "update_scene_state"

/** 新建记忆的可见范围取值，避免在业务层散落原始协议字符串。 */
enum class MemoryVisibility(val wireValue: String) {
    Shared("shared"),
    Private("private"),
    ;

    companion object {
        /** 按协议取值解析可见范围，未知值返回空。 */
        fun fromWireValue(value: String?): MemoryVisibility? =
            entries.firstOrNull { it.wireValue == value }
    }
}

/** 提案绑定的历史消息依据；为空时表示以本轮最终提交的角色回复作为依据。 */
data class ProposalEvidenceRef(
    val sourceMessageId: Long,
    val sourceFingerprint: String?,
)

/** 绑定到具体记忆 UUID 的回滚来源身份，以强类型值语义替代裸 JSON 对象比对。 */
data class MemoryRollbackIdentity(
    val uuid: String,
    val source: MemoryRollbackSource,
)

/**
 * 延后到本地最终回复事务提交的强类型变更提案。
 * - 内置记忆与剧情提案采用封闭类型表达，编译期保障字段完整与空值语义。
 * - 自定义工具可通过 [CustomProposal] 接入统一提交管道，无需改动执行器或提交器。
 */
sealed interface LocalProposal {
    val operation: String
    val proposalId: String
    val evidence: ProposalEvidenceRef?
}

/** 记忆领域延后提案的共同契约，承载目标身份、乐观版本、回滚基线与前序依赖。 */
sealed interface MemoryProposal : LocalProposal {
    val target: MemoryRef?
    val expectedRevision: Long?
    val evidenceQuote: String
    val rollbackSource: MemoryRollbackIdentity?
    val dependsOn: String?

    /** 新建或更新单条记忆的延后提案。 */
    data class Upsert(
        override val proposalId: String,
        override val target: MemoryRef? = null,
        override val expectedRevision: Long? = null,
        val body: String,
        val kind: MemoryKind,
        val visibility: MemoryVisibility? = null,
        override val evidenceQuote: String = "",
        override val evidence: ProposalEvidenceRef? = null,
        override val rollbackSource: MemoryRollbackIdentity? = null,
        override val dependsOn: String? = null,
    ) : MemoryProposal {
        override val operation: String get() = MemoryOperation.Upsert.id
    }

    /** 将已有会话记忆标记为失效的延后提案。 */
    data class Invalidate(
        override val proposalId: String,
        override val target: MemoryRef,
        override val expectedRevision: Long,
        override val evidenceQuote: String = "",
        override val evidence: ProposalEvidenceRef? = null,
        override val rollbackSource: MemoryRollbackIdentity? = null,
        override val dependsOn: String? = null,
    ) : MemoryProposal {
        override val operation: String get() = MemoryOperation.Invalidate.id
    }

    /** 将可见会话记忆提升为当前发言角色记忆的延后提案。 */
    data class Promote(
        override val proposalId: String,
        override val target: MemoryRef,
        override val expectedRevision: Long,
        override val evidenceQuote: String = "",
        override val evidence: ProposalEvidenceRef? = null,
        override val rollbackSource: MemoryRollbackIdentity? = null,
        override val dependsOn: String? = null,
    ) : MemoryProposal {
        override val operation: String get() = MemoryOperation.Promote.id
    }
}

/** 剧情状态增量更新的延后提案。 */
data class SceneUpdateProposal(
    override val proposalId: String,
    val expectedRevision: Long,
    val changes: List<SceneStateChange>,
    val evidenceQuote: String = "",
    override val evidence: ProposalEvidenceRef? = null,
) : LocalProposal {
    override val operation: String get() = SCENE_UPDATE_OPERATION
}

/** 允许外部扩展或测试注册的自定义延后提案，保留统一的身份与证据契约。 */
data class CustomProposal(
    override val operation: String,
    override val proposalId: String,
    override val evidence: ProposalEvidenceRef? = null,
    val payload: JsonObject = JsonObject(),
) : LocalProposal

/** 已完成调用暂存的待提交写入，只有最终正文接受时才会在同一短事务内生效。 */
data class ProposedWrite(
    val runId: String,
    val invocationIds: List<String>,
    val toolId: String,
    val writesMemory: Boolean,
    val confirmationGranted: Boolean,
    val proposal: LocalProposal,
)
