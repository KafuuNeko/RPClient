package me.kafuuneko.rpclient.libs.agent.runtime

import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.model.ConversationRef
import me.kafuuneko.rpclient.libs.room.model.PersonaDeletionPreview
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.CharacterRepository
import me.kafuuneko.rpclient.libs.room.repository.ChatRepository
import me.kafuuneko.rpclient.libs.room.repository.ContentSearchRepository
import me.kafuuneko.rpclient.libs.room.repository.GroupChatRepository
import me.kafuuneko.rpclient.libs.room.repository.UserPersonaRepository

/**
 * 数据替换与身份删除的运行生命周期桥接，延迟取得管理器以避免仓库循环依赖。
 * - 任何数据库关闭之前先撤销执行资格并停止搜索工作器。
 * - 本机恢复载荷不进入备份，替换完成后全部清理。
 */
class AgentDataLifecycle(
    private val mManager: () -> AgentRunManager,
    private val mMcp: McpRepository,
    private val mRuns: AgentRunRepository,
    private val mChats: ChatRepository,
    private val mGroups: GroupChatRepository,
    private val mCharacters: CharacterRepository,
    private val mPersonas: UserPersonaRepository,
    private val mSearch: ContentSearchRepository,
    private val mConfigurations: ToolConfigRepository,
) {
    /** 暂存备份验证成功后调用，不能在 Room 事务或文件变更锁内等待运行退出。 */
    suspend fun beforeRestore() {
        mManager().stopAll()
        mMcp.reset()
        mSearch.stop()
    }

    /** 数据库替换成功后清理旧库 ID 对应的本机检查点。 */
    suspend fun afterRestore() {
        mMcp.clearLocalBindings()
        mConfigurations.invalidate()
        mManager().clearCheckpoints()
    }

    /**
     * 删除人设前中止所有使用该实际身份的运行，覆盖跟随默认的会话。
     *
     * @param confirmed 用户确认时看到的删除范围。
     * @return 实际删除成功返回 true，数据变化时由页面重新确认。
     */
    suspend fun deletePersona(confirmed: PersonaDeletionPreview): Boolean {
        val id = confirmed.persona.id
        val active = mRuns.activeForPersona(id)
        // 确认已过期时避免打断运行。停止过程也可能写入数据，删除事务仍须复核。
        if (active.isNotEmpty() && mPersonas.previewDeletion(id) != confirmed) return false
        active.forEach { mManager().stop(it) }
        return mPersonas.delete(confirmed)
    }

    /**
     * 删除会话及其附件前先撤回已存在的执行授权。
     *
     * @param ref 即将删除的单聊或群聊。
     */
    suspend fun deleteConversation(ref: ConversationRef) {
        val manager = mManager()
        manager.stop(ref)
        when (ref) {
            is ConversationRef.Single -> mChats.deleteSession(ref.id)
            is ConversationRef.Group -> mGroups.deleteSession(ref.id)
        }
        manager.clearConversation(ref)
    }

    /**
     * 检查关联对话的用户确认，再终止受角色删除影响的运行。
     *
     * @param ids 目标角色的主键集合。
     * @param chatsConfirmed 用户是否已确认一并删除关联会话。
     * @param lorebookId 需要一并处理的关联世界书主键。
     * @return 是否已完成关联数据检查和角色删除。
     */
    suspend fun deleteCharacters(
        ids: List<Long>,
        chatsConfirmed: Boolean,
        lorebookId: Long? = null
    ): Boolean {
        if (!chatsConfirmed && mCharacters.hasAssociatedChats(ids)) return false
        val manager = mManager()
        mRuns.activeForCharacters(ids).forEach { manager.stop(it) }
        // 角色删除只级联删除单聊，仍存在的群聊保留其检查器记录。
        val deletedSessions =
            mCharacters.deleteCharactersWithSessions(ids, chatsConfirmed, lorebookId)
                ?: return false
        deletedSessions.forEach { manager.clearConversation(ConversationRef.Single(it)) }
        return true
    }
}
