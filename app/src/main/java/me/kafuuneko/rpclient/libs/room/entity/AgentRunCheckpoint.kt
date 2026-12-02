package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Entity
import androidx.room.ForeignKey

/** 同一运行的冻结计划及各次工具结果分别存储，避免保存一次结果时重写整个会话。 */
@Entity(
    tableName = "agent_run_checkpoints",
    primaryKeys = ["runId", "slot"],
    foreignKeys = [ForeignKey(
        entity = AgentRun::class, parentColumns = ["id"],
        childColumns = ["runId"], onDelete = ForeignKey.CASCADE
    )],
)
data class AgentRunCheckpoint(
    val runId: String,
    val slot: String,
    val payload: ByteArray,
    val updatedAt: Long,
) {
    override fun equals(other: Any?): Boolean =
        this === other || other is AgentRunCheckpoint && runId == other.runId && slot == other.slot &&
            updatedAt == other.updatedAt && payload.contentEquals(other.payload)

    override fun hashCode(): Int =
        ((runId.hashCode() * 31 + slot.hashCode()) * 31 + payload.contentHashCode()) * 31 + updatedAt.hashCode()
}
