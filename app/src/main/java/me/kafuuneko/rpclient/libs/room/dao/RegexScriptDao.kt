package me.kafuuneko.rpclient.libs.room.dao

import me.kafuuneko.rpclient.libs.room.entity.RegexGroup
import androidx.room.Update
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import me.kafuuneko.rpclient.libs.room.entity.RegexCharacterAuthorization
import me.kafuuneko.rpclient.libs.room.entity.RegexScriptEntity

/** Regex 脚本和角色授权的数据库访问入口。 */
@Dao
interface RegexScriptDao {
    @Query("SELECT groupId, COUNT(*) AS size FROM regex_entries GROUP BY groupId")
    suspend fun sizes(): List<RegexGroupSize>

    @Insert
    suspend fun insertGroup(group: RegexGroup): Long

    @Update
    suspend fun updateGroup(group: RegexGroup)

    @Insert
    suspend fun insertScripts(scripts: List<RegexScriptEntity>)

    @Query("SELECT * FROM regex_groups ORDER BY sortOrder,id")
    suspend fun groups(): List<RegexGroup>

    @Query("SELECT * FROM regex_groups WHERE id=:id")
    suspend fun group(id: Long): RegexGroup?

    @Query("SELECT * FROM regex_groups WHERE id IN (:ids)")
    suspend fun groups(ids: List<Long>): List<RegexGroup>

    @Query("UPDATE regex_groups SET revision=revision+1 WHERE id=:id")
    suspend fun touch(id: Long)

    @Query("DELETE FROM regex_groups WHERE id=:id")
    suspend fun deleteGroup(id: Long)

    @Query("SELECT * FROM regex_entries WHERE groupId IN (:ids) ORDER BY groupId,sortOrder,rowId")
    suspend fun entries(ids: List<Long>): List<RegexScriptEntity>

    @Query("SELECT * FROM regex_entries WHERE groupId=0 ORDER BY sortOrder,rowId")
    suspend fun getGlobalScripts(): List<RegexScriptEntity>

    @Query("SELECT * FROM regex_entries WHERE groupId=(SELECT regexGroupId FROM character WHERE id=:characterId) ORDER BY sortOrder,rowId")
    suspend fun getCharacterScripts(characterId: Long): List<RegexScriptEntity>

    @Query("SELECT * FROM regex_entries WHERE groupId=(SELECT regexGroupId FROM prompt_presets WHERE id=:presetId) ORDER BY sortOrder,rowId")
    suspend fun getPresetScripts(presetId: Long): List<RegexScriptEntity>

    @Query("DELETE FROM regex_entries WHERE groupId=:id")
    suspend fun clear(id: Long)

    @Query("SELECT id,name,regexGroupId FROM character WHERE id IN (:ids)")
    suspend fun characters(ids: List<Long>): List<RegexOwner>

    @Query("SELECT id,name,regexGroupId FROM character WHERE regexGroupId IS NOT NULL")
    suspend fun boundCharacters(): List<RegexOwner>

    @Query("SELECT id,name,regexGroupId FROM prompt_presets WHERE regexGroupId IS NOT NULL")
    suspend fun boundPresets(): List<RegexOwner>

    @Query("UPDATE character SET regexGroupId=:groupId WHERE id=:id")
    suspend fun bindCharacter(id: Long, groupId: Long?): Int

    @Query("UPDATE prompt_presets SET regexGroupId=:groupId, revision=revision+:delta WHERE id=:id")
    suspend fun bindPreset(id: Long, groupId: Long?, delta: Int): Int

    @Query("DELETE FROM regex_character_authorizations WHERE characterId IN (SELECT id FROM character WHERE regexGroupId=:id)")
    suspend fun revokeGroup(id: Long)

    @Query("UPDATE prompt_presets SET revision=revision+1 WHERE regexGroupId=:id")
    suspend fun touchPresets(id: Long)

    @Query("UPDATE stories SET revision=revision+1 WHERE id IN (SELECT storyId FROM story_characters WHERE characterId=:id)")
    suspend fun touchStories(id: Long)

    @Query("UPDATE stories SET regexEnabled=:enabled,enabledRegexGroupIds=:ids,revision=revision+1 WHERE id=:id AND revision=:revision")
    suspend fun saveStory(id: Long, ids: String, enabled: Boolean, revision: Long): Int

    @Query("SELECT id,enabledRegexGroupIds FROM chat_sessions WHERE id>:after AND enabledRegexGroupIds<>'[]' ORDER BY id LIMIT 200")
    suspend fun readChatIds(after: Long): List<RegexSelectionRow>

    @Query("UPDATE chat_sessions SET enabledRegexGroupIds=:ids WHERE id=:id")
    suspend fun writeChatIds(id: Long, ids: String): Int

    @Query("SELECT id,enabledRegexGroupIds FROM group_chat_sessions WHERE id>:after AND enabledRegexGroupIds<>'[]' ORDER BY id LIMIT 200")
    suspend fun readGroupIds(after: Long): List<RegexSelectionRow>

    @Query("UPDATE group_chat_sessions SET enabledRegexGroupIds=:ids WHERE id=:id")
    suspend fun writeGroupIds(id: Long, ids: String): Int

    @Query("SELECT id,enabledRegexGroupIds FROM stories WHERE id>:after AND enabledRegexGroupIds<>'[]' ORDER BY id LIMIT 200")
    suspend fun readStoryIds(after: Long): List<RegexSelectionRow>

    @Query("UPDATE stories SET enabledRegexGroupIds=:ids,revision=revision+1 WHERE id=:id")
    suspend fun writeStoryIds(id: Long, ids: String): Int

    @Query(
        """
        SELECT characterId FROM regex_character_authorizations
        WHERE characterId IN (:characterIds)
        """
    )
    suspend fun getAuthorizedCharacterIds(characterIds: List<Long>): List<Long>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM regex_character_authorizations
            WHERE characterId = :characterId
        )
        """
    )
    suspend fun isCharacterAuthorized(characterId: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun authorizeCharacters(authorizations: List<RegexCharacterAuthorization>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun authorizeCharacter(authorization: RegexCharacterAuthorization)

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

data class RegexGroupSize(val groupId: Long, val size: Int)
