package me.kafuuneko.rpclient.libs.room.repository

import androidx.room.withTransaction
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.ChatSession
import me.kafuuneko.rpclient.libs.room.entity.GroupChatSession
import me.kafuuneko.rpclient.libs.room.entity.UserPersona
import me.kafuuneko.rpclient.libs.room.model.PersonaDeletionPreview
import me.kafuuneko.rpclient.libs.room.model.PersonaSelection

/**
 * 管理可被多个会话绑定的用户身份。
 * - 默认项的切换与创建共同提交。
 * - 故事禁用人设时只返回中性宏上下文。
 */
class UserPersonaRepository(
    private val mDatabase: AppDatabase,
    private val mFiles: FileRepository,
) {
    private val mDao = mDatabase.getUserPersonaDao()

    /**
     * 返回人设选择快照。
     * @param id 当前会话或草稿的绑定 ID，省略时采用全局默认项。
     * @return 名称候选项和独立的选中 ID。
     */
    suspend fun selection(id: Long? = null) = mDatabase.withTransaction {
        PersonaSelection(mDao.list(), id ?: mDao.active().id)
    }

    /**
     * 单聊和群聊可显式选中「跟随默认人设」，预览仍使用真实姓名。
     * @param id 会话绑定 ID，省略时预选当前默认人设。
     * @return 候选项、选中 ID 和默认人设的显示名称。
     */
    suspend fun chatSelection(id: Long? = null) = mDatabase.withTransaction {
        val active = mDao.active()
        PersonaSelection(mDao.list(), id ?: active.id, followDefaultName = active.name)
    }

    /**
     * 读取聊天实际继承的姓名、描述和头像。
     * @param id 会话绑定 ID，跟随默认项时读取当前默认指针。
     * @return 未应用会话覆盖的完整人设。
     */
    suspend fun chatPersona(id: Long): UserPersona =
        if (id == UserPersona.FOLLOW_DEFAULT) active() else mDao.get(id)

    /**
     * 解析可能在设置页停留期间被删除的人设选项。
     * @param id 草稿选择的身份 ID，支持跟随默认项。
     * @return 当前完整人设；显式身份已被删除时返回 null。
     */
    suspend fun chatPersonaOrNull(id: Long): UserPersona? =
        if (id == UserPersona.FOLLOW_DEFAULT) active() else mDao.find(id)

    /**
     * 返回创建会话时的默认项。
     * @return 当前默认指针指向的完整人设。
     */
    suspend fun active() = mDao.active()

    /**
     * 获取指定人设或故事专用的中性上下文。
     * @param id 人设正 ID，故事的禁用值为 [UserPersona.NONE]。
     * @return 禁用时返回不含头像和描述的中性身份。
     */
    suspend fun get(id: Long) = if (id == UserPersona.NONE) UserPersona(id = id) else mDao.get(id)

    /**
     * 解析当前单聊的有效身份。
     * @param session 带有绑定 ID 和两个独立覆盖字段的会话。
     * @return 名称与描述逐字段合并后的身份快照。
     */
    suspend fun resolve(session: ChatSession) =
        chatPersona(session.userPersonaId).withOverrides(session.userName, session.userDescription)

    /**
     * 解析当前群聊的有效身份。
     * @param session 带有绑定 ID 和两个独立覆盖字段的群聊。
     * @return 名称与描述逐字段合并后的身份快照。
     */
    suspend fun resolve(session: GroupChatSession) =
        chatPersona(session.userPersonaId).withOverrides(session.userName, session.userDescription)

    /**
     * 在同一读取事务中冻结单聊绑定、默认指针及字段覆盖，供一次发送复用。
     * @param sessionId 目标单聊 ID。
     * @return 当前有效身份；会话已删除时返回 null。
     */
    suspend fun resolveChat(sessionId: Long): UserPersona? = mDatabase.withTransaction {
        mDatabase.getChatSessionDao().getSessionById(sessionId)?.let { resolve(it) }
    }

    /**
     * 在同一事务内创建并启用新人设。
     * @param name 用户输入的非空白名称。
     * @return 新建的人设 ID。
     */
    suspend fun create(name: String) = mDatabase.withTransaction {
        require(name.isNotBlank())
        val id = mDao.insert(UserPersona(name = name.trim()))
        select(id)
        id
    }

    /**
     * 选择已有的默认人设。
     * @param id 目标人设 ID，仅更新全局默认指针。
     */
    suspend fun select(id: Long) {
        check(mDao.select(id) == 1)
    }

    /**
     * 在一致的快照中确定删除影响，最后一个人设没有现成的替代项。
     *
     * @param id 待删除的人设 ID。
     * @return 供确认和提交时比对的快照，人设已不存在时返回 null。
     */
    suspend fun previewDeletion(id: Long): PersonaDeletionPreview? = mDatabase.withTransaction {
        val persona = mDao.find(id) ?: return@withTransaction null
        val defaultId = mDao.active().id
        val replacementId = if (defaultId == id) {
            mDao.list().firstOrNull { it.id != id }?.id
        } else defaultId
        PersonaDeletionPreview(
            persona = persona,
            wasDefault = defaultId == id,
            replacementId = replacementId,
            memories = mDatabase.getMemoryDao().personaMemoryVersions(id),
        )
    }

    /**
     * 在解绑和级联删除前复核用户确认的快照，任何变化都要求重新确认。
     * - 逐条比较记忆身份和版本，覆盖数量相同的替换与原地修订。
     * - 文件事务内只检查执行权，停止任务由调用方在事务外完成。
     *
     * @param confirmed 用户已确认的删除范围。
     * @return 删除成功返回 true，目标消失、快照过期或出现新运行时返回 false。
     */
    suspend fun delete(confirmed: PersonaDeletionPreview): Boolean = mFiles.mutate {
        val persona = confirmed.persona
        val id = persona.id
        // 复核和所有写入共享同一事务，预览时没有记忆也不能跳过检查。
        if (previewDeletion(id) != confirmed) return@mutate false
        if (mDatabase.getAgentRunDao().activeRuns().any { it.personaId == id }) return@mutate false

        // 删除默认项时启用最早的剩余人设，最后一项则新建初始人设。
        if (confirmed.wasDefault) {
            select(confirmed.replacementId ?: mDao.insert(UserPersona()))
        }
        // 保留会话发言名，故事停用人设，已确认的记忆、修订和证据交给外键清理。
        mDao.detachChats(id = id, name = persona.name, wasDefault = confirmed.wasDefault)
        mDao.detachGroups(id = id, name = persona.name, wasDefault = confirmed.wasDefault)
        mDao.detachStories(id)
        mDao.delete(id)
        persona.avatarFileUuid?.let { removeFiles(listOf(it)) }
        true
    }

    /**
     * 保存名称，保留已有描述与头像。
     * @param id 被编辑的人设 ID。
     * @param name 已按输入规则处理的名称。
     */
    suspend fun rename(id: Long, name: String) = mDao.rename(id, name)

    /**
     * 保存描述原文。
     * @param id 被编辑的人设 ID。
     * @param value 含空白、换行及宏的原始描述。
     */
    suspend fun describe(id: Long, value: String) = mDao.describe(id, value)

    /**
     * 在同一文件事务里替换头像并释放旧引用。
     * @param id 被编辑的人设 ID。
     * @param uuid 文件仓库为本头像签发的独立 UUID，null 表示清空。
     */
    suspend fun setAvatar(id: Long, uuid: String?) = mFiles.mutate {
        val persona = mDao.find(id)
        if (persona == null) {
            uuid?.let { removeFiles(listOf(it)) }
            return@mutate
        }
        val old = persona.avatarFileUuid
        mDao.setAvatar(id, uuid)
        if (old != null && old != uuid) removeFiles(listOf(old))
    }
}
