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
    /**
     * 比较检查点身份、时间与密文内容，按字节判断载荷是否相同。
     *
     * @param other 需要比较的检查点对象。
     * @return 两个检查点是否包含相同的持久化内容。
     */
    override fun equals(other: Any?): Boolean =
        this === other || other is AgentRunCheckpoint && runId == other.runId && slot == other.slot &&
            updatedAt == other.updatedAt && payload.contentEquals(other.payload)

    /**
     * 使用与相等性判断相同的字段和密文字节计算散列。
     *
     * @return 与检查点内容一致的散列值。
     */
    override fun hashCode(): Int =
        ((runId.hashCode() * 31 + slot.hashCode()) * 31 + payload.contentHashCode()) * 31 + updatedAt.hashCode()
}
