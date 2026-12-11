package me.kafuuneko.rpclient.libs.room.repository

import java.util.TreeMap
import androidx.room.withTransaction
import me.kafuuneko.rpclient.libs.agent.model.AgentExecutionToken
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.agent.model.SceneStateChange
import me.kafuuneko.rpclient.libs.agent.model.SceneStateCodec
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

    /** 读取当前快照，不会为普通会话初始化运行状态。 */
    suspend fun get(conversation: ConversationRef): SceneState =
        mDao.get(conversation.key) ?: SceneState(conversation.key)

    /** 读取保留窗口内的历史快照，调用方可据相邻版本生成差异。 */
    suspend fun revisions(conversation: ConversationRef): List<SceneStateRevision> =
        mDao.revisions(conversation.key)

    /**
     * 应用有界增量；用户编辑撤销当前运行，Agent 编辑必须持有有效执行令牌。
     * @param effectiveAfterMessageId 已提交的生效消息；0 表示会话起点。
     */
    suspend fun update(
        conversation: ConversationRef,
        expectedRevision: Long,
        changes: List<SceneStateChange>,
        effectiveAfterMessageId: Long,
        token: AgentExecutionToken? = null,
    ): SceneState {
        val current = get(conversation)
        val json = SceneStateCodec.apply(current.stateJson, changes)
        var result: SceneState? = null
        val commit: suspend () -> Unit = {
            val latest = get(conversation)
            check(latest.revision == expectedRevision && latest == current) { "Scene revision conflict" }
            validateBoundary(conversation, effectiveAfterMessageId)
            val previousBoundary =
                mDao.revisions(conversation.key).lastOrNull()?.effectiveAfterMessageId ?: 0
            check(effectiveAfterMessageId >= previousBoundary) { "Scene boundary cannot move backwards" }
            result = append(latest, json, effectiveAfterMessageId)
        }
        // JSON 转换与校验先在事务外执行，事务只复核版本和持久化。
        if (token != null) {
            require(token.conversation == conversation) { "Invalid scene execution owner" }
            mRuns.commitAuthorized(token, commit)
        } else mDatabase.withTransaction { mRuns.revoke(conversation); commit() }
        return requireNotNull(result)
    }

    /** 仅供已获执行器或正文提交事务授权的内置工具调用，不另行撤权或嵌套校验旧历史时钟。 */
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

    /** 在分支事务中复制截断点有效的剧情状态，重映射消息边界。 */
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

    /** 重生成只预览替换边界之前的快照，成功提交时再持久化同一修订。 */
    suspend fun forGeneration(conversation: ConversationRef, replacingId: Long?): SceneState =
        mDatabase.withTransaction {
            val current = get(conversation)
            if (replacingId == null) return@withTransaction current
            val history = revisions(conversation)
            if (history.lastOrNull()?.effectiveAfterMessageId != replacingId) return@withTransaction current
            val retained = history.lastOrNull { it.effectiveAfterMessageId < replacingId }
            current.copy(revision = current.revision + 1, stateJson = retained?.stateJson ?: "{}")
        }

    /** 单条历史改删保留后续剧情；只有时间线尾部才撤回对应楼层。 */
    internal suspend fun rewindForEdit(
        conversation: ConversationRef,
        boundary: Long,
        deleting: Boolean = false
    ) {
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

    /** 截断会话时回到边界之前最后一份快照。 */
    suspend fun rollbackFrom(conversation: ConversationRef, boundary: Long) =
        mDatabase.withTransaction {
            require(boundary > 0) { "Invalid scene rollback boundary" }
            val current = mDao.get(conversation.key) ?: return@withTransaction
            val history = revisions(conversation)
            if (history.none { it.effectiveAfterMessageId >= boundary }) return@withTransaction
            mRuns.revoke(conversation)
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

    /** 保留窗口内存在撤销目标时，允许继续回到该快照或会话起点。 */
    fun canUndo(history: List<SceneStateRevision>): Boolean {
        val target = history.lastOrNull()?.undoRevision ?: return false
        return target == 0L || history.any { it.revision == target }
    }

    /** 撤销也追加修订，但下一次撤销沿目标快照的历史继续向前。 */
    suspend fun undo(conversation: ConversationRef, expectedRevision: Long) =
        mDatabase.withTransaction {
            val current = get(conversation)
            check(current.revision == expectedRevision) { "Scene revision conflict" }
            val history = revisions(conversation)
            if (!canUndo(history)) return@withTransaction
            val last = history.last()
            val target = history.find { it.revision == last.undoRevision }
            mRuns.revoke(conversation)
            append(
                current,
                target?.stateJson ?: "{}",
                last.effectiveAfterMessageId,
                target?.undoRevision ?: -1
            )
            Unit
        }

    private suspend fun append(
        current: SceneState,
        json: String,
        boundary: Long,
        undoRevision: Long = current.revision
    ): SceneState {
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
                undoRevision = undoRevision
            )
        )
        // 新快照和可见修订已经写入，再裁剪超出保留窗口的记录。
        mDao.prune(next.conversationKey)
        return next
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
