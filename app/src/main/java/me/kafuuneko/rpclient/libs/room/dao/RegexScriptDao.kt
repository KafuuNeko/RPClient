package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import me.kafuuneko.rpclient.libs.room.entity.RegexCharacterAuthorization
import me.kafuuneko.rpclient.libs.room.entity.RegexGroup
import me.kafuuneko.rpclient.libs.room.entity.RegexScriptEntity

/** Regex 脚本和角色授权的数据库访问入口。 */
@Dao
interface RegexScriptDao {
    /**
     * 统计各组脚本数量。
     *
     * @return 含全局组和禁用脚本的非空组计数。
     */
    @Query("SELECT groupId, COUNT(*) AS size FROM regex_entries GROUP BY groupId")
    suspend fun sizes(): List<RegexGroupSize>

    /**
     * 创建普通组。
     *
     * @param group 待写入的名称和目录位置。
     * @return 新组主键。
     */
    @Insert
    suspend fun insertGroup(group: RegexGroup): Long

    /**
     * 更新组名称、顺序或修订号。
     *
     * @param group 已校验修订的组快照。
     */
    @Update
    suspend fun updateGroup(group: RegexGroup)

    /**
     * 批量写入同一事务准备好的有序条目。
     *
     * @param scripts 含所属组及执行顺序的条目。
     */
    @Insert
    suspend fun insertScripts(scripts: List<RegexScriptEntity>)

    /**
     * 按目录顺序加载普通组。
     *
     * @return 排序相同时按主键稳定排列的组列表。
     */
    @Query("SELECT * FROM regex_groups ORDER BY sortOrder,id")
    suspend fun groups(): List<RegexGroup>

    /**
     * 读取指定普通组。
     *
     * @param id 组主键。
     * @return 组快照，已删除时为空。
     */
    @Query("SELECT * FROM regex_groups WHERE id=:id")
    suspend fun group(id: Long): RegexGroup?

    /**
     * 批量读取绑定目标。
     *
     * @param ids 候选普通组主键。
     * @return 实际存在的组，不保证与输入同序。
     */
    @Query("SELECT * FROM regex_groups WHERE id IN (:ids)")
    suspend fun groups(ids: List<Long>): List<RegexGroup>

    /**
     * 脚本变化后推进所属组的修订号。
     *
     * @param id 所属普通组主键。
     */
    @Query("UPDATE regex_groups SET revision=revision+1 WHERE id=:id")
    suspend fun touch(id: Long)

    /**
     * 移除已清理条目和授权的普通组。
     *
     * @param id 待删除组主键。
     */
    @Query("DELETE FROM regex_groups WHERE id=:id")
    suspend fun deleteGroup(id: Long)

    /**
     * 分组加载有序条目。
     *
     * @param ids 目标组主键，可含全局组。
     * @return 先按组、再按执行顺序和本地行号排列的脚本。
     */
    @Query("SELECT * FROM regex_entries WHERE groupId IN (:ids) ORDER BY groupId,sortOrder,rowId")
    suspend fun entries(ids: List<Long>): List<RegexScriptEntity>

    /**
     * 读取全局组。
     *
     * @return 按执行顺序排列的全局脚本。
     */
    @Query("SELECT * FROM regex_entries WHERE groupId=0 ORDER BY sortOrder,rowId")
    suspend fun getGlobalScripts(): List<RegexScriptEntity>

    /**
     * 读取角色绑定组的全部脚本，授权由调用方另行校验。
     *
     * @param characterId 角色主键。
     * @return 按执行顺序排列的绑定脚本。
     */
    @Query("SELECT * FROM regex_entries WHERE groupId=(SELECT regexGroupId FROM character WHERE id=:characterId) ORDER BY sortOrder,rowId")
    suspend fun getCharacterScripts(characterId: Long): List<RegexScriptEntity>

    /**
     * 读取预设绑定组的全部脚本。
     *
     * @param presetId 预设主键。
     * @return 按执行顺序排列的绑定脚本。
     */
    @Query("SELECT * FROM regex_entries WHERE groupId=(SELECT regexGroupId FROM prompt_presets WHERE id=:presetId) ORDER BY sortOrder,rowId")
    suspend fun getPresetScripts(presetId: Long): List<RegexScriptEntity>

    /**
     * 清除组内条目，保留组和绑定。
     *
     * @param id 目标组主键。
     */
    @Query("DELETE FROM regex_entries WHERE groupId=:id")
    suspend fun clear(id: Long)

    /**
     * 批量查询角色的组绑定。
     *
     * @param ids 角色主键集合。
     * @return 不含角色正文的绑定信息。
     */
    @Query("SELECT id,name,regexGroupId FROM character WHERE id IN (:ids)")
    suspend fun characters(ids: List<Long>): List<RegexOwner>

    /**
     * 查找所有已绑定普通组的角色。
     *
     * @return 包含未授权角色的绑定列表。
     */
    @Query("SELECT id,name,regexGroupId FROM character WHERE regexGroupId IS NOT NULL")
    suspend fun boundCharacters(): List<RegexOwner>

    /**
     * 查找所有已绑定普通组的预设。
     *
     * @return 预设主键、名称和绑定组。
     */
    @Query("SELECT id,name,regexGroupId FROM prompt_presets WHERE regexGroupId IS NOT NULL")
    suspend fun boundPresets(): List<RegexOwner>

    /**
     * 更新角色的组指针，授权由仓库同步处理。
     *
     * @param id 角色主键。
     * @param groupId 普通组主键，空值表示解除绑定。
     * @return 更新行数。
     */
    @Query("UPDATE character SET regexGroupId=:groupId WHERE id=:id")
    suspend fun bindCharacter(id: Long, groupId: Long?): Int

    /**
     * 更新预设绑定与修订号。
     *
     * @param id 预设主键。
     * @param groupId 普通组主键，空值表示解除绑定。
     * @param delta 本次修订增量。
     * @return 更新行数。
     */
    @Query("UPDATE prompt_presets SET regexGroupId=:groupId, revision=revision+:delta WHERE id=:id")
    suspend fun bindPreset(id: Long, groupId: Long?, delta: Int): Int

    /**
     * 解除组绑定前撤销引用该组的角色授权。
     *
     * @param id 待解除的组主键。
     */
    @Query("DELETE FROM regex_character_authorizations WHERE characterId IN (SELECT id FROM character WHERE regexGroupId=:id)")
    suspend fun revokeGroup(id: Long)

    /**
     * 推进引用指定组的预设修订号。
     *
     * @param id 普通组主键。
     */
    @Query("UPDATE prompt_presets SET revision=revision+1 WHERE regexGroupId=:id")
    suspend fun touchPresets(id: Long)

    /**
     * 角色绑定变化后使相关故事的旧快照失效。
     *
     * @param id 角色主键。
     */
    @Query("UPDATE stories SET revision=revision+1 WHERE id IN (SELECT storyId FROM story_characters WHERE characterId=:id)")
    suspend fun touchStories(id: Long)

    /**
     * 按原修订保存故事正则开关和附加组。
     *
     * @param id 故事主键。
     * @param ids 编码后的有序组列表。
     * @param enabled 故事正则开关。
     * @param revision 打开编辑页时的修订号。
     * @return 更新行数，零表示目标消失或修订冲突。
     */
    @Query("UPDATE stories SET regexEnabled=:enabled,enabledRegexGroupIds=:ids,revision=revision+1 WHERE id=:id AND revision=:revision")
    suspend fun saveStory(id: Long, ids: String, enabled: Boolean, revision: Long): Int

    /**
     * 分页读取已选择附加组的单聊。
     *
     * @param after 上一页末条主键，不含该行。
     * @return 按主键升序的宿主及其选择。
     */
    @Query("SELECT id,enabledRegexGroupIds FROM chat_sessions WHERE id>:after AND enabledRegexGroupIds<>'[]' ORDER BY id LIMIT 200")
    suspend fun readChatIds(after: Long): List<RegexSelectionRow>

    /**
     * 更新单聊附加组。
     *
     * @param id 单聊主键。
     * @param ids 编码后的有序组列表。
     * @return 更新行数。
     */
    @Query("UPDATE chat_sessions SET enabledRegexGroupIds=:ids WHERE id=:id")
    suspend fun writeChatIds(id: Long, ids: String): Int

    /**
     * 分页读取已选择附加组的群聊。
     *
     * @param after 上一页末条主键，不含该行。
     * @return 按主键升序的宿主及其选择。
     */
    @Query("SELECT id,enabledRegexGroupIds FROM group_chat_sessions WHERE id>:after AND enabledRegexGroupIds<>'[]' ORDER BY id LIMIT 200")
    suspend fun readGroupIds(after: Long): List<RegexSelectionRow>

    /**
     * 更新群聊附加组。
     *
     * @param id 群聊主键。
     * @param ids 编码后的有序组列表。
     * @return 更新行数。
     */
    @Query("UPDATE group_chat_sessions SET enabledRegexGroupIds=:ids WHERE id=:id")
    suspend fun writeGroupIds(id: Long, ids: String): Int

    /**
     * 分页读取已选择附加组的故事。
     *
     * @param after 上一页末条主键，不含该行。
     * @return 按主键升序的宿主及其选择。
     */
    @Query("SELECT id,enabledRegexGroupIds FROM stories WHERE id>:after AND enabledRegexGroupIds<>'[]' ORDER BY id LIMIT 200")
    suspend fun readStoryIds(after: Long): List<RegexSelectionRow>

    /**
     * 更新故事附加组并推进故事修订号。
     *
     * @param id 故事主键。
     * @param ids 编码后的有序组列表。
     * @return 更新行数。
     */
    @Query("UPDATE stories SET enabledRegexGroupIds=:ids,revision=revision+1 WHERE id=:id")
    suspend fun writeStoryIds(id: Long, ids: String): Int

    /**
     * 批量检查候选角色的脚本授权。
     *
     * @param characterIds 候选角色主键。
     * @return 已授权的角色主键。
     */
    @Query(
        """
        SELECT characterId FROM regex_character_authorizations
        WHERE characterId IN (:characterIds)
        """
    )
    suspend fun getAuthorizedCharacterIds(characterIds: List<Long>): List<Long>

    /**
     * 检查角色是否已获执行授权。
     *
     * @param characterId 角色主键。
     * @return 是否存在授权记录。
     */
    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM regex_character_authorizations
            WHERE characterId = :characterId
        )
        """
    )
    suspend fun isCharacterAuthorized(characterId: Long): Boolean

    /**
     * 批量补充授权，保留已有记录。
     *
     * @param authorizations 已确认允许执行的角色授权。
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun authorizeCharacters(authorizations: List<RegexCharacterAuthorization>)

    /**
     * 保存单个角色的执行授权。
     *
     * @param authorization 角色授权记录。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun authorizeCharacter(authorization: RegexCharacterAuthorization)

    /**
     * 撤销单个角色的执行授权，不改变绑定。
     *
     * @param characterId 角色主键。
     */
    @Query(
        """
        DELETE FROM regex_character_authorizations
        WHERE characterId = :characterId
        """
    )
    suspend fun revokeCharacterAuthorization(characterId: Long)

}

/** 读取来源时不加载角色正文。 */
data class RegexOwner(val id: Long, val name: String, val regexGroupId: Long?)

/** 删除组时分批检查有序引用。 */
data class RegexSelectionRow(val id: Long, val enabledRegexGroupIds: String)

/** 目录统计按组汇总，空组由仓库补零。 */
data class RegexGroupSize(val groupId: Long, val size: Int)
