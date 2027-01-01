package me.kafuuneko.rpclient.libs.groupchat

import java.util.UUID
import kotlinx.coroutines.delay
import me.kafuuneko.rpclient.libs.prompt.preset.PromptTemplateSnapshot
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.PromptPresetRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository

/** 外层群聊调度的检查点，等待玩家期间不会增加批数或主动耗时。 */
data class GroupChatReplySchedule(
    val triggerUserMessageId: Long? = null,
    val batchNumber: Int = 1,
    val previousActiveMillis: Long = 0,
    val allowAuto: Boolean = false,
    val publishedMessageIds: List<Long> = emptyList(),
    /** 仅气泡重生成的首轮携带，等待玩家回答期间仍需复核。 */
    val truncateFingerprint: String? = null,
)

/** 批次完成后供调用方衔接会话摘要，并报告自动发言是否达到限额。 */
internal data class GroupChatReplyCompletion(
    val templates: PromptTemplateSnapshot,
    /** 等待恢复后由原批次决定是否触发消息数摘要。 */
    val generationMode: GroupChatGenerationMode,
    val reachedAutoLimit: Boolean = false,
)

/**
 * 单次回复与自动接话共用的群聊批次调度器。
 * - 当前批次顺序及预设由调用方固定，等待恢复时沿用原批次身份。
 * - 自动接话使用上一批写入后的会话快照，保留玩家随时停用自动模式的行为。
 */
class GroupChatReplyScheduler(
    private val mGroups: GroupChatRepository,
    private val mPersonas: UserPersonaRepository,
    private val mPresets: PromptPresetRepository,
    private val mSelector: GroupChatSpeakerSelector,
) {
    /**
     * 顺序推进群聊批次，只有当前执行任务可以调度后继成员。
     * @param nextActiveMillis 自动接话前核算已用时长，返回 null 时结束自动批次。
     * @param generateBatch 生成并保存当前批次全部成员的回复。
     * @return 最后使用的预设与限额结果。
     */
    internal suspend fun run(
        initial: GroupChatReplyBatch,
        initialSchedule: GroupChatReplySchedule,
        resumedBatchId: String? = null,
        resumedTemplates: PromptTemplateSnapshot? = null,
        nextActiveMillis: suspend (String, GroupChatReplySchedule) -> Long? = { _, _ -> 0L },
        generateBatch: suspend (GroupChatReplyBatch, PromptTemplateSnapshot, String, GroupChatReplySchedule) -> Unit,
    ): GroupChatReplyCompletion {
        var batch = initial
        var schedule = initialSchedule
        var batchId = resumedBatchId ?: UUID.randomUUID().toString()
        var templates = resumedTemplates ?: mPresets.getActiveSnapshot()
        while (true) {
            if (batch.speakers.isNotEmpty()) generateBatch(batch, templates, batchId, schedule)
            if (!schedule.allowAuto) break
            // 当前批次结束后复核自动模式及共享预算，停用时不再选择成员。
            val session = mGroups.getSessionById(batch.sessionId) ?: break
            if (!session.allowsAutoReply()) break
            val activeMillis = nextActiveMillis(batchId, schedule)
                ?: return GroupChatReplyCompletion(
                    templates = templates,
                    generationMode = initial.generationMode,
                    reachedAutoLimit = true
                )
            delay(500)
            val data = mGroups.getSpeakerSelectionData(batch.sessionId) ?: break
            if (!data.session.allowsAutoReply()) break
            val speakers = mSelector.select(
                session = data.session,
                members = data.members,
                history = data.toSpeakerHistory(),
                activationText = data.latestNonSystemContent,
                isUserInput = false,
                manualCharacterId = null,
            )
            if (speakers.isEmpty()) break

            // 下一自动批次有独立请求和发言边界，继承累计时间但不继承旧触发消息。
            schedule = schedule.copy(
                triggerUserMessageId = null,
                batchNumber = schedule.batchNumber + 1,
                publishedMessageIds = emptyList(),
                truncateFingerprint = null,
                previousActiveMillis = activeMillis,
            )
            batch = GroupChatReplyBatch(
                sessionId = batch.sessionId,
                speakers = speakers,
                persona = mPersonas.resolve(data.session),
                generationMode = GroupChatGenerationMode.Normal,
                triggerUserMessageId = null,
            )
            batchId = UUID.randomUUID().toString()
            templates = mPresets.getActiveSnapshot()
        }
        return GroupChatReplyCompletion(templates, initial.generationMode)
    }

    private fun GroupChatSession.allowsAutoReply(): Boolean =
        autoModeEnabled && activationStrategy != GroupChatSession.ActivationStrategy.Manual
}
