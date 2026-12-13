package me.kafuuneko.rpclient.libs.room.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import me.kafuuneko.rpclient.libs.room.entity.SceneState
import me.kafuuneko.rpclient.libs.room.entity.SceneStateRevision

/** 剧情当前快照及历史记录；范围与消息边界校验留在仓库。 */
@Dao
interface SceneStateDao {
    /**
     * 读取当前状态，不存在表示空初态。
     *
     * @param key 区分单聊和群聊的会话键。
     * @return 当前剧情快照，尚未创建时为空。
     */
    @Query("SELECT * FROM scene_states WHERE conversationKey = :key")
    suspend fun get(key: String): SceneState?

    /**
     * 初始化当前快照，禁止 REPLACE 删除修订历史。
     *
     * @param value 当前剧情状态快照。
     */
    @Insert
    suspend fun insert(value: SceneState)

    /**
     * 写入事务内已校验版本的新快照。
     *
     * @param value 当前剧情状态快照。
     */
    @Update
    suspend fun update(value: SceneState)

    /**
     * 按版本顺序读取保留窗口内的完整快照。
     *
     * @param key 区分单聊和群聊的会话键。
     * @return 指定会话的剧情状态修订记录。
     */
    @Query("SELECT * FROM scene_state_revisions WHERE conversationKey = :key ORDER BY revision")
    suspend fun revisions(key: String): List<SceneStateRevision>

    /**
     * 追加带已提交消息边界的修订。
     *
     * @param value 需要追加的剧情状态修订。
     */
    @Insert
    suspend fun insertRevision(value: SceneStateRevision)

    /**
     * 只保留最近修订；最早保留的完整快照同时作为基线。
     *
     * @param key 区分单聊和群聊的会话键。
     */
    @Query("DELETE FROM scene_state_revisions WHERE conversationKey = :key AND revision NOT IN (SELECT revision FROM scene_state_revisions WHERE conversationKey = :key ORDER BY revision DESC LIMIT 200)")
    suspend fun prune(key: String)

    /**
     * 指定楼层有修订时才加载快照。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param boundary 受本次变更影响的消息边界。
     * @return 是否存在锚定在该楼层的剧情修订。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM scene_state_revisions WHERE conversationKey = :key AND effectiveAfterMessageId = :boundary)")
    suspend fun hasFloor(key: String, boundary: Long): Boolean

    /**
     * 中间消息删除时将修订挂到前一个仍存在的普通楼层，版本顺序不变。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param deleted 被删除的消息楼层。
     * @param previous 保留在删除位置之前的楼层。
     */
    @Query("UPDATE scene_state_revisions SET effectiveAfterMessageId = :previous WHERE conversationKey = :key AND effectiveAfterMessageId = :deleted")
    suspend fun reanchor(key: String, deleted: Long, previous: Long)

    /**
     * 原位替换只撤回当前楼层。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param boundary 受本次变更影响的消息边界。
     */
    @Query("DELETE FROM scene_state_revisions WHERE conversationKey = :key AND effectiveAfterMessageId = :boundary")
    suspend fun deleteFloor(key: String, boundary: Long)

    /**
     * 删除截断点及之后的状态，使未来分支不能再次读到被删除的剧情。
     *
     * @param key 区分单聊和群聊的会话键。
     * @param boundary 受本次变更影响的消息边界。
     */
    @Query("DELETE FROM scene_state_revisions WHERE conversationKey = :key AND effectiveAfterMessageId >= :boundary AND effectiveAfterMessageId != 0")
    suspend fun deleteFrom(key: String, boundary: Long)
}
