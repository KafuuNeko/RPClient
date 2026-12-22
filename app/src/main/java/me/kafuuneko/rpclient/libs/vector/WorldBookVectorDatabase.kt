package me.kafuuneko.rpclient.libs.vector

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

/** 连接独立保存凭据与实测维度，切换默认连接不改变已有空间。 */
@Entity(tableName = "vector_profiles")
internal data class VectorProfile(
    @PrimaryKey val profileId: String,
    val name: String,
    val url: String,
    val model: String,
    val dimensions: Int?,
    val encryptedHeaders: ByteArray?,
    val credentialRevision: String,
    val version: String,
    val actualDimension: Int?,
    val spaceId: String,
)

/** 默认服务、聊天授权与保存时上传授权只在当前设备生效。 */
@Entity(tableName = "vector_settings")
internal data class VectorPreferences(
    @PrimaryKey val id: Int = 1,
    val defaultId: String? = null,
    val revision: String = "",
    val enabled: Boolean = false,
    val autoIndex: Boolean = false,
    val recent: Int = 2,
    val threshold: Double = 0.6,
    val limit: Int = 5,
)

/** 单次联表读取，避免把新连接与上一个目的地的授权拼到一起。 */
internal data class VectorSettings(
    @Embedded val preferences: VectorPreferences = VectorPreferences(),
    @Embedded val profile: VectorProfile? = null,
) {
    val revision get() = preferences.revision
    val spaceId get() = profile?.spaceId.orEmpty()
    val actualDimension get() = profile?.actualDimension
    val ready get() = actualDimension != null && spaceId.isNotBlank()
    val needsRetest get() = profile != null && !ready
}

/** 向量缓存只按空间与内容寻址，不将条目 ID 当作正文身份。 */
@Entity(tableName = "worldbook_embedding_cache", primaryKeys = ["spaceId", "contentHash"])
internal data class CachedEmbedding(
    val spaceId: String,
    val contentHash: String,
    val dimension: Int,
    val vectorBlob: ByteArray,
    val createdAt: Long,
    val lastUsedAt: Long = createdAt,
)

internal data class CacheSize(val spaceId: String, val contentHash: String, val bytes: Long)

private const val CURRENT_SETTINGS =
    "SELECT s.*, p.* FROM vector_settings s LEFT JOIN vector_profiles p ON s.defaultId=p.profileId WHERE s.id=1"

/** 设置与批次读写共享事务，所有 IN 参数由仓库分批。 */
@Dao
internal interface VectorDao {
    /**
     * 读取当前设备配置。
     *
     * @return 设备端已保存的向量设置，首次使用时为空。
     */
    @Query(CURRENT_SETTINGS)
    suspend fun settings(): VectorSettings?

    /**
     * 观察授权和空间切换。
     *
     * @return 随授权或空间切换更新的配置流。
     */
    @Query(CURRENT_SETTINGS)
    fun observeSettings(): Flow<VectorSettings?>

    /**
     * 原子替换配置快照。
     *
     * @param settings 待替换的设备端向量偏好。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(settings: VectorPreferences)

    /**
     * 区分首次添加与删除默认项后尚未重新选择，避免读取所有凭据密文。
     *
     * @return 是否至少存在一个已保存的连接。
     */
    @Query("SELECT EXISTS(SELECT 1 FROM vector_profiles)")
    suspend fun hasProfiles(): Boolean

    /**
     * 读取全部连接供管理页使用。
     *
     * @return 供管理页选择的连接列表。
     */
    @Query("SELECT * FROM vector_profiles ORDER BY name COLLATE NOCASE, profileId")
    suspend fun profiles(): List<VectorProfile>

    /**
     * 按稳定标识读取当前连接。
     *
     * @param id 连接的稳定标识。
     * @return 匹配的连接，已删除时为空。
     */
    @Query("SELECT * FROM vector_profiles WHERE profileId=:id")
    suspend fun profile(id: String): VectorProfile?

    /**
     * 保存已验证的连接或标记维度失效。
     *
     * @param profile 最新的连接配置和验证状态。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(profile: VectorProfile)

    /**
     * 删除用户选中的连接。
     *
     * @param id 待移除的连接标识。
     */
    @Query("DELETE FROM vector_profiles WHERE profileId=:id")
    suspend fun deleteProfile(id: String)

    /**
     * 查询可用的本机内容键，不加载向量。
     *
     * @param space 目标模型的向量空间。
     * @param dimension 当前模型实测维度。
     * @return 空间和维度均匹配的内容键流。
     */
    @Query("SELECT contentHash FROM worldbook_embedding_cache WHERE spaceId=:space AND dimension=:dimension AND length(vectorBlob)=4*dimension")
    fun observeKeys(space: String, dimension: Int): Flow<List<String>>

    /**
     * 发送前仅判断是否存在可用候选。
     *
     * @param space 目标向量空间。
     * @param dimension 当前实测维度。
     * @param keys 本轮候选内容键。
     * @return 当前可读取的候选键。
     */
    @Query("SELECT contentHash FROM worldbook_embedding_cache WHERE spaceId=:space AND dimension=:dimension AND length(vectorBlob)=4*dimension AND contentHash IN (:keys)")
    suspend fun available(space: String, dimension: Int, keys: List<String>): List<String>

    /**
     * 分块加载本次作用域内的向量。
     *
     * @param space 目标向量空间。
     * @param keys 本批需要读取的内容键。
     * @return 当前批次命中的缓存记录。
     */
    @Query("SELECT * FROM worldbook_embedding_cache WHERE spaceId=:space AND contentHash IN (:keys)")
    suspend fun read(space: String, keys: List<String>): List<CachedEmbedding>

    /**
     * 同一批次的向量同时发布。
     *
     * @param rows 同一空间内的向量记录。
     */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(rows: List<CachedEmbedding>)

    /**
     * 仅更新实际读取的内容，避免逐条写入。
     *
     * @param space 实际读取的向量空间。
     * @param keys 本次命中的内容键。
     * @param now 本次访问时间。
     */
    @Query("UPDATE worldbook_embedding_cache SET lastUsedAt=:now WHERE spaceId=:space AND contentHash IN (:keys)")
    suspend fun touch(space: String, keys: List<String>, now: Long)

    /**
     * 未达到容量上限时不加载全库的淘汰顺序。
     *
     * @return 向量缓存载荷占用的总字节数。
     */
    @Query("SELECT COALESCE(SUM(length(vectorBlob)), 0) FROM worldbook_embedding_cache")
    suspend fun payloadBytes(): Long

    /**
     * 当前空间优先保留最近使用的记录。
     *
     * @param space 优先保留的活动向量空间。
     * @return 用于选择淘汰对象的大小与访问记录。
     */
    @Query("SELECT spaceId, contentHash, length(vectorBlob) AS bytes FROM worldbook_embedding_cache ORDER BY (spaceId=:space) DESC, lastUsedAt DESC, createdAt DESC, contentHash")
    suspend fun sizes(space: String): List<CacheSize>

    /**
     * 按空间分批清理超限和孤立内容。
     *
     * @param space 要清理的向量空间。
     * @param keys 待删除的内容键。
     */
    @Query("DELETE FROM worldbook_embedding_cache WHERE spaceId=:space AND contentHash IN (:keys)")
    suspend fun delete(space: String, keys: List<String>)

    /**
     * 删除、编辑或重置连接时仅释放其原有空间。
     *
     * @param space 已停用或需要重建的空间。
     */
    @Query("DELETE FROM worldbook_embedding_cache WHERE spaceId = :space")
    suspend fun discardSpace(space: String)
}

/** 与主库和请求日志隔离的本机向量库，位于系统不备份目录。 */
@Database(
    entities = [VectorPreferences::class, VectorProfile::class, CachedEmbedding::class],
    version = 1,
    exportSchema = true
)
internal abstract class WorldBookVectorDatabase : RoomDatabase() {
    /**
     * 获取设备配置和向量缓存接口。
     *
     * @return 向量配置与索引缓存的访问接口。
     */
    abstract fun vectors(): VectorDao
}
