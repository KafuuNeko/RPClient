package me.kafuuneko.rpclient.libs.memory

import me.kafuuneko.rpclient.libs.room.entity.MemoryFields

/** 编辑目标由类别和正 ID 唯一确定，不按名称或跨表主键推断。 */
sealed interface MemoryTarget {
    val id: Long

    val table: MemoryTable
        get() = when (this) {
            is Character -> MemoryTable.Character
            is Chat -> MemoryTable.Chat
            is Group -> MemoryTable.Group
        }

    val ownerKey: String get() = "${table.name.lowercase()}:$id"

    data class Character(override val id: Long) : MemoryTarget
    data class Chat(override val id: Long) : MemoryTarget
    data class Group(override val id: Long) : MemoryTarget
}

/** 作用域同时用于本地引用和便携包，不能省略类别。 */
enum class MemoryTable { Character, Chat, Group }

/** 稳定定位条目，并保留调用者期望的作用域。 */
data class MemoryRef(val table: MemoryTable, val id: Long)

/** 保存的事实类别与生效状态。 */
enum class MemoryKind { fact, event, preference, promise, relationship, clue }
enum class MemoryStatus { Active, Disputed, Invalidated }

/** 重生成预览的实际来源。预计恢复后的版本号可能与并发编辑撞号，不能用它代替这两项。 */
data class MemoryRollbackSource(
    val headRevision: Long,
    val retainedRevisionId: Long,
)

/** 跨表共用的只读条目，不暴露 DAO 或页面状态。 */
data class MemoryEntry(
    val ref: MemoryRef,
    val target: MemoryTarget,
    val privateCharacterId: Long?,
    val overrideCharacterMemoryId: Long?,
    val fields: MemoryFields,
    val rollbackSource: MemoryRollbackSource? = null,
)

/** 用户提交的内容与范围；普通修改不允许隐式改变条目身份。 */
data class MemoryDraft(
    val body: String,
    val kind: MemoryKind = MemoryKind.fact,
    val status: MemoryStatus = MemoryStatus.Active,
    val importance: Int = 50,
    val pinned: Boolean = false,
    val personaId: Long? = null,
    val privateCharacterId: Long? = null,
    val overrideCharacterMemoryId: Long? = null,
) {
    val estimatedTokens: Int get() = (body.length / 3.5).toInt()
    val hasValidBody: Boolean get() = body.isNotBlank() && body.length <= MemoryWriteValidator.MAX_BODY_LENGTH
}

/** 条目已被另一编辑器修改，调用方保留草稿并提供刷新入口。 */
class MemoryConflictException : IllegalStateException("Memory revision changed")

/** 目标已被删除，页面应提示后结束，而不是转向其他范围。 */
class MemoryTargetMissingException : IllegalStateException("Memory target no longer exists")
