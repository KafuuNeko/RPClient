package me.kafuuneko.rpclient.libs.groupchat

import me.kafuuneko.rpclient.libs.room.entity.GroupChatMessage
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.repository.GroupChatMemberData

/** 群聊批次待发言的角色队列，模式、触发消息与首位替换目标作为同一快照推进。 */
internal data class GroupChatReplyBatch(
    val sessionId: Long,
    val speakers: List<GroupChatMemberData>,
    val generationMode: GroupChatGenerationMode,
    val persona: UserPersona,
    val triggerUserMessageId: Long?,
    /** 仅作用于当前队列首位角色的原位覆盖目标，完成后推进后续角色时清空。 */
    val replacingReply: GroupChatMessage? = null,
    /** 标记 [replacingReply] 来自上次流式中断产生的残缺回复，与设置页重生成区分自动续聊规则。 */
    val isPartialReplacement: Boolean = false,
    /** 气泡重生成时冻结的历史，成功提交前禁止删除原回复和后续消息。 */
    val truncateFingerprint: String? = null,
) {
    /**
     * 当前发言提交后推进队列，仅首位角色使用指定的生成模式和替换目标。
     *
     * @return 移除当前发言者并重置替换目标的剩余批次。
     */
    fun afterSpeaker(): GroupChatReplyBatch = copy(
        speakers = speakers.drop(1),
        generationMode = GroupChatGenerationMode.Normal,
        replacingReply = null,
        isPartialReplacement = false,
        truncateFingerprint = null,
    )
}
