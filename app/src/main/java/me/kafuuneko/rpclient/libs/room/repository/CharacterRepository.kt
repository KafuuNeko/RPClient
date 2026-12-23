package me.kafuuneko.rpclient.libs.room.repository

import me.kafuuneko.rpclient.libs.regex.cloneGroup
import androidx.room.withTransaction
import com.google.gson.Gson
import me.kafuuneko.rpclient.libs.memory.MemoryTarget
import me.kafuuneko.rpclient.libs.regex.RegexScriptCodec
import me.kafuuneko.rpclient.libs.regex.createGroup
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.Character
import me.kafuuneko.rpclient.libs.room.entity.CharacterLLMProviderAssociation
import me.kafuuneko.rpclient.libs.room.model.CharacterContent
import me.kafuuneko.rpclient.libs.room.model.MessageType
import me.kafuuneko.rpclient.libs.room.model.PreparedFile
import me.kafuuneko.rpclient.libs.room.model.RecentCharacterOverview
import me.kafuuneko.rpclient.utils.toJsonString
import me.kafuuneko.rpclient.utils.toStringList

/**
 * 角色卡读写和关联内容查询的业务仓库。
 *
 * - 编排角色卡、模型绑定和关联文件的事务保存与删除。
 * - 提供角色概览及同一快照内的单聊、群聊和故事关联查询。
 */
class CharacterRepository(
    private val mAppDatabase: AppDatabase,
    private val mGson: Gson,
    private val mRegexCodec: RegexScriptCodec,
    private val mImages: MessageImageRepository,
    private val mMemory: MemoryRepository
) {
    private val mCharacterDao = mAppDatabase.getCharacterDao()
    private val mCharacterLLMProviderAssociationDao =
        mAppDatabase.getCharacterLLMProviderAssociationDao()
    private val mRegexDao = mAppDatabase.getRegexScriptDao()

    /**
     * 返回首页资源入口所需的角色数量。
     *
     * @return 角色卡总数。
     */
    suspend fun countCharacters(): Int = mCharacterDao.countCharacters()

    /**
     * 按最近关联内容的活动时间返回角色概览。
     *
     * @return 按最近活动倒序排列的角色概览。
     */
    suspend fun getRecentCharacters(): List<RecentCharacterOverview> =
        mCharacterDao.getRecentCharacters()

    /**
     * 在同一快照读取角色名称、关联内容和轻量预览。
     *
     * @param characterId 角色 ID。
     * @return 名称与内容快照，角色被删除时返回 null。
     */
    suspend fun getCharacterContent(characterId: Long): CharacterContent? =
        mAppDatabase.withTransaction {
            val name = mCharacterDao.getCharacterName(characterId) ?: return@withTransaction null
            CharacterContent(
                name = name,
                items = mCharacterDao.getCharacterContent(
                    characterId = characterId,
                    singleMessageType = MessageType.Single,
                    groupMessageType = MessageType.Group,
                ),
            )
        }

    /**
     * 获取所有角色。
     *
     * @return 角色列表。
     */
    suspend fun getAllCharacters(): List<Character> {
        return mCharacterDao.getAllCharacters()
    }

    /**
     * 根据角色 id 获取角色详情。
     *
     * @param id 角色 id。
     * @return 匹配的角色；如果不存在则返回 null。
     */
    suspend fun getCharacterById(id: Long): Character? {
        return mCharacterDao.getCharacterById(id)
    }

    /**
     * 保存角色。
     *
     * 当 id 为 0 时创建新角色；否则更新已有角色。
     *
     * @param character 要保存的角色。
     * @return 保存后的角色 id。
     */
    suspend fun saveCharacter(character: Character): Long {
        return mAppDatabase.withTransaction {
            saveCharacterInTransaction(character)
        }
    }

    /**
     * 保存角色及其回复模型配置绑定。
     *
     * [llmProviderId] 为 0 时删除关联记录，使角色跟随全局模型配置；角色数据和关联关系在
     * 同一事务内提交，避免只保存其中一部分。
     *
     * @param character 要保存的角色。
     * @param llmProviderId 显式绑定的模型配置 ID；0 表示跟随全局设置。
     * @return 保存后的角色 ID。
     */
    suspend fun saveCharacterWithLLMProvider(
        character: Character,
        llmProviderId: Long,
    ): Long {
        return mAppDatabase.withTransaction {
            val characterId = saveCharacterInTransaction(character)
            if (llmProviderId == 0L) {
                mCharacterLLMProviderAssociationDao.deleteByCharacterId(characterId)
            } else {
                mCharacterLLMProviderAssociationDao.insertOrReplace(
                    data = CharacterLLMProviderAssociation(
                        characterId = characterId,
                        llmProviderId = llmProviderId,
                    ),
                )
            }
            characterId
        }
    }

    /**
     * 角色、模型绑定及背景在同一个文件事务中提交，失败时保留原图片和可重试草稿。
     *
     * @param character 待保存的角色字段。
     * @param llmProviderId 模型配置 ID；0 表示跟随全局配置。
     * @param backgroundUuid 保留的原背景索引；null 表示移除。
     * @param prepared 新选图片的暂存凭据；非空时优先发布该图片。
     * @return 保存后的角色 ID。
     */
    suspend fun saveCharacterWithAppearance(
        character: Character,
        llmProviderId: Long,
        backgroundUuid: String?,
        prepared: PreparedFile?,
    ): Long = mImages.mutate(listOfNotNull(prepared)) {
        // 已有角色被删除后不得创建孤立背景，也不允许挪用其他所有者的索引。
        val previous = mCharacterDao.getCharacterById(character.id)
        require(character.id == 0L || previous != null) { "Character no longer exists" }
        val uuid = prepared?.file?.uuid ?: backgroundUuid
        require(uuid == null || prepared != null || previous?.backgroundFileUuid == uuid) {
            "Stale character background reference"
        }
        val id =
            saveCharacterWithLLMProvider(character.copy(backgroundFileUuid = uuid), llmProviderId)
        previous?.backgroundFileUuid?.takeIf { text -> text != uuid }
            ?.let { text -> removeFiles(listOf(text)) }
        id
    }

    /**
     * 获取角色显式绑定的回复模型配置 ID。
     *
     * @param characterId 角色 ID。
     * @return 模型配置 ID；没有关联记录时返回 0，表示跟随全局设置。
     */
    suspend fun getLLMProviderId(characterId: Long): Long {
        return mCharacterLLMProviderAssociationDao.getLLMProviderId(characterId) ?: 0L
    }

    /**
     * 更新已有角色。
     *
     * @param character 要更新的角色。
     */
    suspend fun updateCharacter(character: Character) {
        saveCharacter(character)
    }

    /**
     * 在事务内重读角色并只修改扩展 JSON，保留同时期提交的其他角色字段。
     *
     * @return 更新后的角色；角色已不存在时返回 null。
     */
    suspend fun updateCharacterExtensions(
        id: Long,
        transform: (String) -> String,
    ): Character? {
        return mAppDatabase.withTransaction {
            val current = mCharacterDao.getCharacterById(id) ?: return@withTransaction null
            val updated = current.copy(extensionsJson = transform(current.extensionsJson))
            saveCharacterInTransaction(updated)
            mCharacterDao.getCharacterById(id)
        }
    }

    /**
     * 检查所选角色是否包含需要确认的单聊。
     *
     * @param ids 目标角色的主键集合。
     * @return 是否至少有一个角色仍关联会话。
     */
    suspend fun hasAssociatedChats(ids: List<Long>): Boolean =
        ids.chunked(900).any { mCharacterDao.hasAssociatedChats(it) }

    /**
     * 删除指定角色。
     *
     * @param id 角色 id。
     */
    suspend fun deleteCharacter(id: Long) {
        deleteCharacters(ids = listOf(id), chatsConfirmed = true)
    }

    /**
     * 在同一事务内检查对话关联并删除所选角色、单聊与专属附件。
     *
     * @param ids 要删除的角色 ID，重复项只处理一次。
     * @param chatsConfirmed 用户是否已确认处理关联对话。
     * @param lorebookId 单卡编辑时已选择一并删除的世界书 ID。
     * @return 无需进一步确认时返回 true，存在未确认的对话关联时整批保留并返回 false。
     */
    suspend fun deleteCharacters(
        ids: List<Long>,
        chatsConfirmed: Boolean,
        lorebookId: Long? = null,
    ): Boolean = deleteCharactersWithSessions(ids, chatsConfirmed, lorebookId) != null

    /**
     * 在删除事务内收集实际级联删除的单聊，供提交后清理会话缓存。
     * @param ids 待删除的角色主键。
     * @param chatsConfirmed 用户是否已确认处理关联对话。
     * @param lorebookId 一并删除的世界书主键。
     * @return 已删除的单聊主键列表，仍需用户确认时返回 null。
     */
    internal suspend fun deleteCharactersWithSessions(
        ids: List<Long>,
        chatsConfirmed: Boolean,
        lorebookId: Long?,
    ): List<Long>? {
        if (ids.isEmpty()) return emptyList()
        val characterIds = ids.distinct()
        return mImages.mutate {
            // 分批绑定 ID，在同一事务内检查整个选择，防止并发创建的对话绕过确认。
            if (!chatsConfirmed && characterIds.chunked(900)
                    .any { mCharacterDao.hasAssociatedChats(it) }
            ) {
                return@mutate null
            }
            // 世界书也在对话确认后处理，取消时不会提前解除绑定或删除条目。
            if (lorebookId != null) mAppDatabase.deleteLorebookInTransaction(lorebookId)
            val deletedSessions = mutableListOf<Long>()
            for (id in characterIds) {
                val character = mCharacterDao.getCharacterById(id) ?: continue
                mAppDatabase.getChatSessionDao().getSessionsByCharacterId(id).forEach { session ->
                    deletedSessions.add(session.id)
                    mMemory.conversationDeleted(MemoryTarget.Chat(session.id))
                    mImages.deleteInTransaction(
                        mutation = this,
                        type = MessageType.Single,
                        ids = mAppDatabase.getChatMessageDao().getMessageIdsBySessionId(session.id),
                    )
                }
                // 群聊用户图片不属于角色；角色头像和背景在事务提交后统一回收。
                mCharacterLLMProviderAssociationDao.deleteByCharacterId(id)
                mCharacterDao.deleteCharacterById(id)
                removeFiles(
                    listOfNotNull(
                        character.avatar.takeIf { it.isNotBlank() },
                        character.backgroundFileUuid
                    )
                )
            }
            deletedSessions
        }
    }

    /**
     * 获取角色的所有开场白列表。
     *
     * @param id 角色 id。
     * @return 开场白列表；如果角色不存在或开场白为空则返回空列表。
     */
    suspend fun getCharacterFirstMessages(id: Long): List<String> {
        return getCharacterById(id)?.getChatFirstMessageList() ?: emptyList()
    }

    /**
     * 更新角色的开场白列表。
     * 自动使用 "<START>" 将列表拼接为字符串并保存。
     *
     * @param id 角色 id。
     * @param messages 开场白列表。
     * @return 更新是否成功（如果角色不存在则返回 false）。
     */
    suspend fun updateCharacterFirstMessages(id: Long, messages: List<String>): Boolean {
        val character = getCharacterById(id) ?: return false
        val newFirstMessages = messages.joinToString("<START>")
        updateCharacter(character.copy(firstMessages = newFirstMessages))
        return true
    }

    /**
     * 获取角色的所有标签列表。
     * 自动将 JSON 字符串解析为列表。
     *
     * @param id 角色 id。
     * @return 标签列表；如果角色不存在或解析失败则返回空列表。
     */
    suspend fun getCharacterTags(id: Long): List<String> {
        val character = getCharacterById(id) ?: return emptyList()
        return mGson.toStringList(character.characterTags)
    }

    /**
     * 更新角色的标签列表。
     * 自动将其转换为 JSON 字符串并保存。
     *
     * @param id 角色 id。
     * @param tags 标签列表。
     * @return 更新是否成功（如果角色不存在则返回 false）。
     */
    suspend fun updateCharacterTags(id: Long, tags: List<String>): Boolean {
        val character = getCharacterById(id) ?: return false
        updateCharacter(character.copy(characterTags = mGson.toJsonString(tags)))
        return true
    }

    /**
     * 保存角色并在同一事务内提取显式提供的 `extensions.regex_scripts`。
     *
     * 本地 Character 只保留未知扩展；Regex 表是脚本的唯一权威来源。扩展中没有该字段时保留
     * 既有脚本，显式空数组则清空对应角色脚本。
     */
    private suspend fun saveCharacterInTransaction(character: Character): Long {
        val extraction = mRegexCodec.extractFromCharacterExtensions(character.extensionsJson)
        val persistedCharacter = if (extraction.hadRegexScripts) {
            character.copy(extensionsJson = extraction.extensionsJson)
        } else {
            character
        }
        // 资料编辑页可能持有旧快照，只有显式扩展或绑定操作可以换组。
        val binding = mCharacterDao.getCharacterById(character.id)?.regexGroupId
        val characterId = if (persistedCharacter.id == 0L) {
            // 从本地角色建立副本时复制内容，副本仍需单独授权。
            val copiedGroup =
                character.regexGroupId?.takeUnless { extraction.hadRegexScripts }?.let {
                    mRegexDao.cloneGroup(it, character.name)
                }
            mCharacterDao.insertOrReplace(persistedCharacter.copy(regexGroupId = copiedGroup))
        } else {
            mCharacterDao.update(persistedCharacter.copy(regexGroupId = binding))
            persistedCharacter.id
        }
        if (extraction.hadRegexScripts) {
            val group = extraction.scripts.takeIf { it.isNotEmpty() }?.let {
                mRegexDao.createGroup(character.name.ifBlank { "#$characterId" }, it, mGson)
            }
            mRegexDao.revokeCharacterAuthorization(characterId)
            mRegexDao.bindCharacter(characterId, group)
            mRegexDao.touchStories(characterId)
        }
        return characterId
    }
}
