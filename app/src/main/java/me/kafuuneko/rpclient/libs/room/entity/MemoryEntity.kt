package me.kafuuneko.rpclient.libs.room.entity

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/** 各角色及会话的当前记忆快照；身份键和修订由仓库事务维护。 */
@Entity(
    tableName = "memories",
    foreignKeys = [
        ForeignKey(
            entity = Character::class,
            parentColumns = ["id"],
            childColumns = ["characterId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ChatSession::class,
            parentColumns = ["id"],
            childColumns = ["chatSessionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GroupChatSession::class,
            parentColumns = ["id"],
            childColumns = ["groupSessionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = Character::class,
            parentColumns = ["id"],
            childColumns = ["privateCharacterId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = UserPersona::class,
            parentColumns = ["id"],
            childColumns = ["personaId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = MemoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["overrideCharacterMemoryId"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = GroupChatMember::class,
            parentColumns = ["sessionId", "characterId"],
            childColumns = ["groupSessionId", "privateCharacterId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [
        Index(value = ["uuid"], unique = true),
        Index(value = ["ownerKey", "slotKey", "subjectKey", "factKey"], unique = true),
        Index(value = ["ownerKey", "status", "pinned", "importance"]),
        Index(value = ["groupSessionId", "privateCharacterId"]),
        Index("characterId"), Index("chatSessionId"), Index("groupSessionId"),
        Index("personaId"), Index("privateCharacterId"), Index("overrideCharacterMemoryId"),
    ],
)
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val scope: String,
    val ownerKey: String,
    val characterId: Long? = null,
    val chatSessionId: Long? = null,
    val groupSessionId: Long? = null,
    val privateCharacterId: Long? = null,
    val overrideCharacterMemoryId: Long? = null,
    @Embedded val fields: MemoryFields,
)

/** 条目的不可变修订；删除条目时由外键清理。 */
@Entity(
    tableName = "memory_revisions",
    foreignKeys = [ForeignKey(
        entity = MemoryEntity::class,
        parentColumns = ["id"],
        childColumns = ["entryId"],
        onDelete = ForeignKey.CASCADE
    )],
    indices = [Index(
        value = ["entryId", "revision"],
        unique = true
    ), Index(value = ["entryId", "effectiveAfterMessageId"])],
)
data class MemoryRevisionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @Embedded val fields: MemoryRevisionFields,
    val effectiveAfterMessageId: Long = 0,
)

/** 修订证据显式引用消息或摘要，不依赖 Agent 表即可存活。 */
@Entity(
    tableName = "memory_sources",
    foreignKeys = [
        ForeignKey(
            entity = MemoryRevisionEntity::class,
            parentColumns = ["id"],
            childColumns = ["revisionId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ChatMessage::class,
            parentColumns = ["id"],
            childColumns = ["chatMessageId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GroupChatMessage::class,
            parentColumns = ["id"],
            childColumns = ["groupMessageId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = GroupChatSummary::class,
            parentColumns = ["id"],
            childColumns = ["groupSummaryId"],
            onDelete = ForeignKey.CASCADE
        ),
    ],
    indices = [Index(
        value = ["revisionId", "sourceKey"]
    ), Index("chatMessageId"), Index("groupMessageId"), Index("groupSummaryId")],
)
data class MemorySourceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @Embedded val fields: MemorySourceFields,
)
