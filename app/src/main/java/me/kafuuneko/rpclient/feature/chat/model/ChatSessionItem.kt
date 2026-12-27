package me.kafuuneko.rpclient.feature.chat.model

import me.kafuuneko.rpclient.libs.room.model.PersonaSelection

/** 单聊页面使用的会话设置快照，不直接暴露 Room 实体。 */
data class ChatSessionItem(
    val persona: PersonaSelection = PersonaSelection(),
    val inheritedDescription: String = "",
    /** 当前记录或列表项的唯一标识。 */
    val id: Long,
    /** 供界面展示或持久化的标题。 */
    val title: String,
    /** 当前会话的摘要正文。 */
    val summarize: String,
    /** 仅供当前会话 Prompt 使用的用户备注。 */
    val userNote: String,
    /** 当前会话或 Prompt 使用的用户名称。 */
    val userName: String,
    /** 当前会话或 Prompt 使用的用户设定。 */
    val userDescription: String,
    /** 当前会话的创建者备注覆盖，空白表示继承角色卡。 */
    val creatorNotes: String,
    /** 当前会话的自动摘要是否暂停。 */
    val autoSummaryPaused: Boolean,
    /** 当前会话或分组包含的消息数量。 */
    val messageCount: Int,
    /** 当前会话已启用的世界书条目 ID 集合。 */
    val enabledLorebookEntryIds: Set<Long>,
    /** 是否允许注入当前角色卡的示例对话。 */
    val includeCharacterExamples: Boolean = true,
    /** 当前会话是否继承关联角色的通用记忆。 */
    val inheritCharacterMemory: Boolean = true,
    /** 当前会话生成回复前是否自动召回记忆。 */
    val autoRecallMemory: Boolean = true,
    /** 当前摘要是否已覆盖最新普通消息。 */
    val canResummarize: Boolean = false
)
