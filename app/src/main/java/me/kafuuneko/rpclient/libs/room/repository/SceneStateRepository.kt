package me.kafuuneko.rpclient.libs.room.repository

import java.util.TreeMap
import androidx.room.withTransaction
import me.kafuuneko.rpclient.libs.agent.model.AgentRunState
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneHistoryAction
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
import me.kafuuneko.rpclient.libs.agent.model.ToolInvocationState
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.ChatMessage
import me.kafuuneko.rpclient.libs.room.entity.SceneState
import me.kafuuneko.rpclient.libs.room.entity.SceneStateRevision

/**
 * 会话剧情状态及消息边界上的修订管理。
 * - 增量修改和撤销采用 expectedRevision，避免工具间丢失更新。
 * - 分支复制有效快照，删除消息时同步回滚，最近保留 200 个完整修订。
 */
class SceneStateRepository(
    private val mDatabase: AppDatabase,
    private val mRuns: AgentRunRepository
) {
    private val mDao = mDatabase.getSceneStateDao()

    /**
     * 读取当前快照，不会为普通会话初始化运行状态。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 当前剧情状态，不存在时提供初始状态。
     */
    suspend fun get(conversation: ConversationRef): SceneState =
        mDao.get(conversation.key) ?: SceneState(conversation.key)

    /**
     * 读取保留窗口内的历史快照，调用方可据相邻版本生成差异。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @return 指定会话的剧情状态修订记录。
     */
    suspend fun revisions(conversation: ConversationRef): List<SceneStateRevision> =
        mDao.revisions(conversation.key)

    /**
     * 复核版本与生效边界，避免覆盖同轮之前的剧情变更。
     * 调用方须先初始化会话状态，并在提交正文的同一事务中应用提案。
     *
     * @param conversation 持有剧情状态的会话。
     * @param expectedRevision 提案基于的修订号。
     * @param changes 本次已验证的剧情增量。
     * @param boundary 剧情生效的消息主键，会话起点使用零。
     */
    internal suspend fun applyAgentProposal(
        conversation: ConversationRef,
        expectedRevision: Long,
        changes: List<SceneStateChange>,
        boundary: Long
    ) {
        val current = get(conversation)
        check(current.revision == expectedRevision) { "Scene revision conflict" }
        validateBoundary(conversation, boundary)
        check(
            boundary >= (mDao.revisions(conversation.key).lastOrNull()?.effectiveAfterMessageId
                ?: 0)
        ) { "Scene boundary cannot move backwards" }
        append(current, SceneStateCodec.apply(current.stateJson, changes), boundary)
    }

    /**
     * 在分支事务中复制截断点有效的剧情状态，重映射消息边界。
     *
     * @param source 提供剧情快照的原会话。
     * @param target 继承剧情状态的同类型分支会话。
     * @param messageIds 已复制消息从原会话主键到分支主键的映射。
     */
    suspend fun copyBranch(
        source: ConversationRef,
        target: ConversationRef,
        messageIds: Map<Long, Long>
    ) = mDatabase.withTransaction {
        require(source::class == target::class && source != target) { "Invalid scene branch owner" }
        // 分支只继承消息前缀内已经生效的状态，不复制运行或协议检查点。
        val floors = TreeMap(messageIds)
        val lastFloor = floors.keys.lastOrNull() ?: 0L
        val revision = mDao.revisions(source.key)
            .lastOrNull { it.effectiveAfterMessageId <= lastFloor }
            ?: return@withTransaction
        mRuns.ensureConversationState(target)
        append(
            SceneState(target.key),
            revision.stateJson,
            floors.floorEntry(revision.effectiveAfterMessageId)?.value ?: 0
        )
    }

    /**
     * 重生成只预览替换边界之前的快照，成功提交时再持久化同一修订。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param replacingId 即将原位替换的消息主键。
     * @return 当前生成边界可见的剧情状态。
     */
    suspend fun forGeneration(conversation: ConversationRef, replacingId: Long?): SceneState =
        mDatabase.withTransaction {
            val current = get(conversation)
            if (replacingId == null) return@withTransaction current
            val history = revisions(conversation)
            val affected = if (conversation is ConversationRef.Group) {
                history.any { it.effectiveAfterMessageId >= replacingId }
            } else history.lastOrNull()?.effectiveAfterMessageId == replacingId
            if (!affected) return@withTransaction current
            val retained = history.lastOrNull { it.effectiveAfterMessageId < replacingId }
            current.copy(revision = current.revision + 1, stateJson = retained?.stateJson ?: "{}")
        }

    /**
     * 单条历史改删保留后续剧情；只有时间线尾部才撤回对应楼层。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param boundary 受本次变更影响的消息边界。
     * @param deleting 是否删除该消息并重新锚定修订。
     */
    internal suspend fun rewindForEdit(
        conversation: ConversationRef,
        boundary: Long,
        deleting: Boolean = false
    ) {
        // 根据后续消息是否存在区分单层替换与历史回退。
        if (!mDao.hasFloor(conversation.key, boundary)) return
        val hasLaterMessage = when (conversation) {
            is ConversationRef.Single -> mDatabase.getChatMessageDao()
                .getMessageCountAfterId(conversation.id, boundary) > 0

            is ConversationRef.Group -> mDatabase.getGroupChatMessageDao()
                .getMessageCountAfterId(conversation.id, boundary) > 0
        }
        if (!hasLaterMessage) rollbackExactFloor(conversation, boundary)
        else if (deleting) {
            val previous = when (conversation) {
                is ConversationRef.Single -> mDatabase.getChatMessageDao()
                    .previousFloor(conversation.id, boundary)

                is ConversationRef.Group -> mDatabase.getGroupChatMessageDao()
                    .previousFloor(conversation.id, boundary)
            }
            mDao.reanchor(conversation.key, boundary, previous)
        }
    }

    /** 原位重生成只删除被替换楼层的剧情。同一正文事务内保持版本号单调。 */
    internal suspend fun rollbackExactFloor(conversation: ConversationRef, boundary: Long) {
        require(boundary > 0) { "Invalid scene floor" }
        val current = mDao.get(conversation.key) ?: return
        val history = revisions(conversation)
        if (history.none { it.effectiveAfterMessageId == boundary }) return
        mDao.deleteFloor(conversation.key, boundary)
        if (history.last().effectiveAfterMessageId == boundary) {
            restoreSnapshot(current, history.lastOrNull { it.effectiveAfterMessageId != boundary })
        }
    }

    /**
     * 截断会话时回到边界之前最后一份快照。
     *
     * @param conversation 当前单聊或群聊的唯一标识。
     * @param boundary 受本次变更影响的消息边界。
     */
    suspend fun rollbackFrom(conversation: ConversationRef, boundary: Long) =
        mDatabase.withTransaction {
            truncateHistory(conversation, boundary, revokeActive = true)
        }

    /** 已授权的回复提交不能撤销自身，独立历史删除仍须撤销当前运行。 */
    internal suspend fun truncateHistory(
        conversation: ConversationRef,
        boundary: Long,
        revokeActive: Boolean,
    ) {
        require(boundary > 0) { "Invalid scene rollback boundary" }
        val current = mDao.get(conversation.key) ?: return
        val history = revisions(conversation)
        if (history.none { it.effectiveAfterMessageId >= boundary }) return
        if (revokeActive) mRuns.revoke(conversation)
        mDao.deleteFrom(conversation.key, boundary)
        restoreSnapshot(current, history.lastOrNull { it.effectiveAfterMessageId < boundary })
    }

    private suspend fun restoreSnapshot(current: SceneState, retained: SceneStateRevision?) {
        append(
            current,
            retained?.stateJson ?: "{}",
            retained?.effectiveAfterMessageId ?: 0,
            retained?.undoRevision ?: -1
        )
    }

    /**
     * 解析保留窗口内的目标快照，只有撤销能回到没有实体记录的会话起点。
     *
     * @param history 当前会话按修订号升序排列的历史。
     * @param action 用户选中的历史操作。
     * @return 可用的目标快照，目标已被裁剪、删除或无需恢复时返回空。
     */
    fun historyTarget(
        history: List<SceneStateRevision>,
        action: SceneHistoryAction,
    ): SceneStateRevision? {
        val last = history.lastOrNull() ?: return null
        val revision = when (action) {
            SceneHistoryAction.Undo -> last.undoRevision
            SceneHistoryAction.Redo -> last.redoRevision
            is SceneHistoryAction.Restore -> action.revision
        }
        // 起点只作为空快照参与撤销，不额外占用历史窗口。
        if (revision == 0L && action == SceneHistoryAction.Undo) {
            return last.copy(revision = 0, stateJson = "{}", undoRevision = -1, redoRevision = -1)
        }
        if (revision <= 0 || revision >= last.revision) return null
        val target = history.find { it.revision == revision } ?: return null
        if (action is SceneHistoryAction.Restore && target.stateJson == last.stateJson) return null
        return target
    }

    /**
     * 在同一事务内复核修订与等待任务，提交新快照后才使用户确认取消的任务失效。
     *
     * @param conversation 被操作的单聊或群聊。
     * @param expectedRevision 用户查看或确认时的剧情修订号。
     * @param action 撤销、重做或指定快照恢复。
     * @param confirmedInvocationId 用户明确同意取消的待答调用，空值不允许取消任何任务。
     * @return 当前修订、目标或任务不再匹配时返回 false，保留原状态。
     */
    suspend fun changeHistory(
        conversation: ConversationRef,
        expectedRevision: Long,
        action: SceneHistoryAction,
        confirmedInvocationId: String? = null,
    ): Boolean = mDatabase.withTransaction {
        val current = mDao.get(conversation.key) ?: return@withTransaction false
        if (current.revision != expectedRevision) return@withTransaction false
        val history = revisions(conversation)
        val target = historyTarget(history, action) ?: return@withTransaction false
        val last = history.last()
        if (last.revision != current.revision) return@withTransaction false

        // 已恢复执行或刚换成另一条提问时，旧确认不能中断新任务。
        val run = mRuns.active(conversation)
        if (run != null) {
            if (run.state != AgentRunState.WaitingForUser || confirmedInvocationId == null) {
                return@withTransaction false
            }
            val waiting = mRuns.invocations(run.id)
                .firstOrNull { it.state == ToolInvocationState.AwaitingUser }
            if (waiting?.id != confirmedInvocationId) return@withTransaction false
        } else if (confirmedInvocationId != null) return@withTransaction false

        // 撤销和重做分别继承目标的同向链，反向指回当前快照。指定恢复视为一次新编辑。
        append(
            current = current,
            json = target.stateJson,
            boundary = last.effectiveAfterMessageId,
            undoRevision = if (action == SceneHistoryAction.Undo) target.undoRevision else current.revision,
            redoRevision = when (action) {
                SceneHistoryAction.Undo -> current.revision
                SceneHistoryAction.Redo -> target.redoRevision
                is SceneHistoryAction.Restore -> -1
            },
        )
        if (run != null) mRuns.revoke(conversation)
        true
    }

    /**
     * 在调用方的事务中同步更新当前快照、追加修订并裁剪历史。
     *
     * @param current 当前会话的剧情快照，提供单调递增的修订基准。
     * @param json 本次修订生效后的完整剧情状态。
     * @param boundary 修订生效的消息主键，会话起点使用零。
     * @param undoRevision 下次撤销的目标修订，负值表示无法继续撤销。
     * @param redoRevision 下次重做的目标修订，新增剧情和时间线回退默认清空。
     */
    private suspend fun append(
        current: SceneState,
        json: String,
        boundary: Long,
        undoRevision: Long = current.revision,
        redoRevision: Long = -1,
    ) {
        // 当前快照和撤销链共享单调版本，撤销也需要分配新版本。
        val next = current.copy(
            revision = current.revision + 1,
            stateJson = json,
            updatedAt = System.currentTimeMillis()
        )
        if (mDao.get(current.conversationKey) == null) mDao.insert(next) else mDao.update(next)
        mDao.insertRevision(
            SceneStateRevision(
                conversationKey = next.conversationKey,
                revision = next.revision,
                effectiveAfterMessageId = boundary,
                stateJson = json,
                createdAt = next.updatedAt,
                undoRevision = undoRevision,
                redoRevision = redoRevision,
            )
        )
        // 新快照和可见修订已经写入，再裁剪超出保留窗口的记录。
        mDao.prune(next.conversationKey)
    }

    private suspend fun validateBoundary(conversation: ConversationRef, boundary: Long) {
        require(boundary >= 0) { "Invalid scene boundary" }
        if (boundary == 0L) return
        val valid = when (conversation) {
            is ConversationRef.Single -> mDatabase.getChatMessageDao()
                .getMessageById(boundary)
                ?.let { it.sessionId == conversation.id && it.source != ChatMessage.Source.Summary } == true

            is ConversationRef.Group -> mDatabase.getGroupChatMessageDao()
                .getMessageById(boundary)?.sessionId == conversation.id
        }
        require(valid) { "Scene boundary belongs to another conversation" }
    }
}
