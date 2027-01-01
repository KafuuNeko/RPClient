package me.kafuuneko.rpclient.libs.vector

import android.util.LruCache
import androidx.room.withTransaction
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.embedding.EmbeddingClient
import me.kafuuneko.rpclient.libs.llm.embedding.MAX_DIMENSION
import me.kafuuneko.rpclient.libs.llm.embedding.VectorException
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingUrl
import me.kafuuneko.rpclient.libs.security.DeviceKey
import okhttp3.Headers

/** 编辑器提交的连接参数，凭据由单独的瞬时参数传入。 */
internal data class VectorOptions(
    val name: String, val url: String, val model: String, val dimensions: Int?,
)

/** 管理页的一致性快照，禁止直接作为页面状态使用。 */
internal data class VectorCatalog(val settings: VectorSettings, val profiles: List<VectorProfile>)

/**
 * 设备端点与缓存的事务边界。
 * - 配置变更废止旧授权，查询偏好与向量空间相互独立。
 * - HTTP 在事务外执行，返回结果只能用于原修订。
 */
internal class VectorRepository(
    private val mDb: WorldBookVectorDatabase,
    private val mClient: EmbeddingClient,
) {
    private val mDao = mDb.vectors()

    // 热读复用少量已提交的 BLOB。每次查询仍须先从 Room 验证空间和候选键。
    private val mHot = object : LruCache<Pair<String, String>, CachedEmbedding>(4 * 1024 * 1024) {
        /**
         * 按向量载荷和每项附加开销核算内存缓存。
         *
         * @param key 向量空间和内容组成的缓存键。
         * @param value 待计量的缓存记录。
         * @return 该记录计入缓存预算的字节数。
         */
        override fun sizeOf(key: Pair<String, String>, value: CachedEmbedding) =
            value.vectorBlob.size + 256
    }
    val changes: Flow<VectorSettings?> = mDao.observeSettings()

    /**
     * 返回当前设置，首次使用保持关闭。
     *
     * @return 当前向量服务及其授权设置。
     */
    suspend fun settings(): VectorSettings = mDao.settings() ?: VectorSettings()

    /** 在同一事务读取默认连接及列表，避免编辑期间默认标识错位。 */
    suspend fun catalog() = mDb.withTransaction { VectorCatalog(settings(), mDao.profiles()) }

    /**
     * 查询未保存草稿的模型目录，不写入配置或触发索引更新。
     *
     * @param source 当前编辑或复制的原始连接。
     * @param url 表单中的服务地址。
     * @param headers 临时认证草稿，空集合表示明确清空。
     * @return 当前地址可查询到的模型。
     */
    suspend fun listModels(
        source: VectorProfile?,
        url: String,
        headers: Headers?,
    ): List<LLMAvailableModel> = withContext(Dispatchers.IO) {
        val address = embeddingUrl(url) ?: throw VectorException(VectorFailure.InvalidSettings)
        verifySource(source)
        val auth = resolveHeaders(source = source, url = address, headers = headers)
        mClient.listModels(url = address, headers = auth)
    }

    /** 查询与测试共用认证规则，只有同一目标且未重新绑定时才解密旧凭据。 */
    private fun resolveHeaders(source: VectorProfile?, url: String, headers: Headers?): Headers {
        if (headers != null) return headers
        if (source == null || source.url != url) return Headers.Builder().build()
        return decrypt(source)
    }

    /**
     * 使用固定文本验证草稿，通过后才替换连接。失败保留原配置。
     *
     * @param source 编辑或复制时选中的原始连接，新增时为空。
     * @param options 待验证的端点和模型选项。
     * @param duplicate 复制时创建独立空间，绝不继承授权。
     * @param headers 未编辑凭据时为 null，显式清空时为空集合。
     * @return 已提交的连接。
     */
    suspend fun saveProfile(
        source: VectorProfile?,
        options: VectorOptions,
        headers: Headers?,
        duplicate: Boolean = false,
    ): VectorProfile = withContext(Dispatchers.IO) {
        val url = embeddingUrl(options.url)
        if (url == null || options.name.isBlank() || options.model.isBlank() ||
            options.dimensions?.let { it !in 1..MAX_DIMENSION } == true
        ) throw VectorException(VectorFailure.InvalidSettings)
        // 地址改变后绝不继承旧服务凭据。复制同地址的配置时用新随机数重新加密。
        val original = source?.takeUnless { duplicate }
        val auth = resolveHeaders(source = source, url = url, headers = headers)
        val credentials = nonce()
        val encrypted = if (auth.size == 0) null else encrypt(auth, credentials)
        verifySource(source)
        val model = options.model.trim()
        val dimension = mClient.embed(
            url = url, model = model, dimensions = options.dimensions, headers = auth,
            texts = listOf("RPClient embedding test"),
        ).single().size

        // 仅改名或复测同一连接保留索引。实际请求参数变化时清理该连接的旧空间。
        val reuse = original != null && original.url == url && headers == null &&
            original.model == model &&
            original.dimensions == options.dimensions && original.actualDimension == dimension
        val profile = VectorProfile(
            profileId = original?.profileId ?: nonce(),
            name = options.name.trim(),
            url = url,
            model = model,
            dimensions = options.dimensions,
            encryptedHeaders = encrypted,
            credentialRevision = credentials,
            version = nonce(),
            actualDimension = dimension,
            spaceId = if (reuse) requireNotNull(original).spaceId else nonce(),
        )
        mDb.withTransaction {
            verifySource(source)
            val prefs = settings().preferences
            val first = prefs.defaultId == null && !mDao.hasProfiles()
            if (!reuse && original != null) discardProfileCache(original)
            mDao.save(profile)
            if (first || (!reuse && prefs.defaultId == profile.profileId)) {
                mDao.save(prefs.forDestination(profile.profileId))
            }
        }
        profile
    }

    /** 校验编辑草稿基于的版本，避免慢速测试覆盖另一个页面的改动。 */
    private suspend fun verifySource(source: VectorProfile?) {
        if (source != null && mDao.profile(source.profileId)?.version != source.version) changed()
    }

    /**
     * 选择默认连接仅切换读取空间，切回时已有内容仍然可用。
     *
     * @param revision 用户确认时的配置版本。
     * @param target 要启用的连接。
     */
    suspend fun select(revision: String, target: VectorProfile) = mDb.withTransaction {
        val current = requireRevision(revision)
        verifySource(target)
        if (target.actualDimension == null) throw VectorException(VectorFailure.Dimension)
        if (target.profileId != current.preferences.defaultId) {
            mDao.save(current.preferences.forDestination(target.profileId))
        }
    }

    /**
     * 删除默认项后保持未选择，禁止自动将请求转到其他服务。
     *
     * @param revision 用户确认时的配置版本。
     * @param target 待移除的连接。
     */
    suspend fun delete(revision: String, target: VectorProfile) = mDb.withTransaction {
        val current = requireRevision(revision)
        verifySource(target)
        if (current.preferences.defaultId == target.profileId) {
            mDao.save(current.preferences.forDestination(null))
        }
        discardProfileCache(target)
        mDao.deleteProfile(target.profileId)
    }

    /**
     * 保存查询范围与独立授权。旧批次不得跨越关闭、重新开启或切换服务的边界。
     *
     * @param preferences 用户选择的查询配置与授权。
     * @return 保存后生效的配置快照。
     */
    suspend fun configure(preferences: VectorPreferences): VectorSettings = mDb.withTransaction {
        val current = requireRevision(preferences.revision)
        if (preferences.defaultId != current.preferences.defaultId ||
            (!current.ready && (preferences.enabled || preferences.autoIndex))
        ) changed()
        if (preferences.recent !in 1..10 || preferences.threshold !in 0.0..1.0 ||
            preferences.limit !in 1..20
        ) throw VectorException(VectorFailure.InvalidSettings)
        mDao.save(preferences.copy(revision = nonce()))
        settings()
    }

    /**
     * 仅重置默认服务的索引，不影响其他模型。
     *
     * @param revision 用户确认重置时的配置版本。
     * @return 重置完成后的向量配置。
     */
    suspend fun reset(revision: String): VectorSettings = mDb.withTransaction {
        val current = requireRevision(revision)
        val profile = current.profile ?: changed()
        discardProfileCache(profile)
        mDao.save(profile.copy(spaceId = nonce(), version = nonce()))
        mDao.save(current.preferences.copy(revision = nonce()))
        settings()
    }

    /** 恢复前撤销所有自动上传权限，并使旧任务失效。 */
    suspend fun revoke() = mDb.withTransaction {
        val prefs = settings().preferences
        mDao.save(prefs.forDestination(prefs.defaultId))
    }

    /** 每次切换都撤销两类持续授权，旧索引按连接保留。 */
    private fun VectorPreferences.forDestination(id: String?) =
        copy(defaultId = id, revision = nonce(), enabled = false, autoIndex = false)

    private suspend fun requireRevision(revision: String): VectorSettings =
        settings().also { if (it.revision != revision) changed() }

    private suspend fun discardProfileCache(profile: VectorProfile) {
        mDao.discardSpace(profile.spaceId)
        mHot.evictAll()
    }

    /**
     * 手动构建由调用方逐次确认，聊天和自动构建还须校验对应的设备授权。
     *
     * @param snapshot 操作开始时冻结的服务与授权。
     * @param query 是否用于聊天查询。
     */
    suspend fun checkCurrent(snapshot: VectorSettings, query: Boolean) {
        val current = requireRevision(snapshot.revision)
        if (!current.ready || current.spaceId != snapshot.spaceId ||
            (query && !current.preferences.enabled)
        ) changed()
    }

    /**
     * 请求前后复核默认连接，实测维度漂移时撤销该空间的使用资格。
     *
     * @param snapshot 请求开始时的配置快照。
     * @param texts 按输入顺序提交的正文。
     * @param query 是否用于查询向量。
     * @return 与输入逐项对应的向量。
     */
    suspend fun embed(
        snapshot: VectorSettings, texts: List<String>, query: Boolean
    ): List<FloatArray> {
        val profile = snapshot.profile ?: changed()
        val headers = decrypt(profile)
        checkCurrent(snapshot, query)
        val result = try {
            mClient.embed(
                url = profile.url, model = profile.model, dimensions = profile.dimensions,
                headers = headers, texts = texts, expected = profile.actualDimension, query = query,
            )
        } catch (error: VectorException) {
            // 迟到的错误不能撤销另一连接的授权。
            if (error.failure == VectorFailure.Dimension) invalidate(snapshot)
            throw error
        }
        checkCurrent(snapshot, query)
        return result
    }

    private suspend fun invalidate(snapshot: VectorSettings) = mDb.withTransaction {
        val current = requireRevision(snapshot.revision)
        val profile = current.profile ?: changed()
        discardProfileCache(profile)
        mDao.save(profile.copy(version = nonce(), actualDimension = null, spaceId = ""))
        mDao.save(current.preferences.forDestination(profile.profileId))
    }

    /**
     * 对本次候选做轻量存在性检查，未命中时不上传聊天内容。
     *
     * @param snapshot 本轮向量空间与维度。
     * @param keys 候选正文的内容键。
     * @return 已有可用向量的内容键。
     */
    suspend fun available(snapshot: VectorSettings, keys: Collection<String>): Set<String> {
        val dimension = snapshot.actualDimension ?: return emptySet()
        return keys.chunked(800).flatMap { mDao.available(snapshot.spaceId, dimension, it) }.toSet()
    }

    /**
     * 观察本空间有效的内容键，列表无需读取向量本身。
     *
     * @param snapshot 需要观察的空间与维度。
     * @return 随索引提交而变化的内容键列表。
     */
    fun observeKeys(snapshot: VectorSettings) =
        mDao.observeKeys(snapshot.spaceId, snapshot.actualDimension ?: 0)

    /**
     * 扫描按块释放 BLOB，超大世界书也不持有全库向量。
     *
     * @param snapshot 当前有效的空间快照。
     * @param keys 限定本轮扫描范围的内容键。
     * @param visit 逐条消费缓存的处理函数。
     */
    suspend fun scan(
        snapshot: VectorSettings,
        keys: Collection<String>,
        visit: (CachedEmbedding) -> Unit
    ) {
        val now = System.currentTimeMillis()
        val space = snapshot.spaceId
        // 先消费所有热键再加载冷键，防止大书顺序扫描时反复挤出尚未访问的热键。
        val cold = mutableListOf<String>()
        val used = mutableListOf<String>()
        fun consume(row: CachedEmbedding) {
            visit(row)
            if (now - row.lastUsedAt >= 60_000) used += row.contentHash
        }
        for (key in keys) {
            val row = mHot.get(space to key)
            if (row != null) consume(row) else cold += key
        }
        for (chunk in cold.chunked(128)) {
            mDao.read(space, chunk).forEach { row ->
                consume(row)
                mHot.put(space to row.contentHash, row)
            }
        }
        // 合并同一分钟内的使用记录，避免热读频繁改写 SQLite 页。
        for (chunk in used.chunked(800)) {
            mDao.touch(space, chunk, now)
            chunk.forEach { hash ->
                val key = space to hash
                mHot.get(key)?.let { mHot.put(key, it.copy(lastUsedAt = now)) }
            }
        }
    }

    /**
     * 每个合法批次独立发布，先淘汰旧空间，再限制有效载荷为 64 MiB。
     *
     * @param snapshot 构建任务开始时的配置。
     * @param rows 已完成校验的同一批向量。
     */
    suspend fun publish(snapshot: VectorSettings, rows: List<CachedEmbedding>) {
        // 先发布同一批结果，仅在超限后读取逐项大小并确定淘汰顺序。
        if (rows.isEmpty()) return
        mDb.withTransaction {
            checkCurrent(snapshot, query = false)
            mDao.insert(rows)
            rows.forEach { mHot.remove(it.spaceId to it.contentHash) }
            if (mDao.payloadBytes() <= MAX_CACHE_BYTES) return@withTransaction
            var remaining = MAX_CACHE_BYTES
            val evicted = mDao.sizes(snapshot.spaceId).filter {
                remaining -= it.bytes
                remaining < 0
            }
            evicted.groupBy { it.spaceId }.forEach { (space, items) ->
                discard(space, items.map { it.contentHash })
            }
        }
    }

    /**
     * 用户主动构建时回收已经没有任何条目引用的正文。
     *
     * @param snapshot 当前向量空间快照。
     * @param live 仍有条目引用的内容键。
     */
    suspend fun prune(snapshot: VectorSettings, live: Set<String>) {
        mDb.withTransaction {
            checkCurrent(snapshot, query = false)
            val obsolete =
                mDao.sizes(snapshot.spaceId).filter { it.spaceId == snapshot.spaceId }
                    .map { it.contentHash }.filterNot { it in live }
            discard(snapshot.spaceId, obsolete)
        }
    }

    /** 磁盘回收同步释放热缓存，避免保留已经删除的条目。 */
    private suspend fun discard(space: String, hashes: List<String>) {
        hashes.chunked(800).forEach { mDao.delete(space, it) }
        hashes.forEach { mHot.remove(space to it) }
    }

    private fun encrypt(headers: Headers, revision: String): ByteArray {
        val json =
            JsonObject().apply { headers.forEach { (name, value) -> addProperty(name, value) } }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, DeviceKey.get(KEY, create = true))
        cipher.updateAAD(revision.toByteArray())
        return cipher.iv + cipher.doFinal(json.toString().toByteArray())
    }

    /** 解密失败时禁止静默降级为匿名上传。 */
    private fun decrypt(settings: VectorProfile): Headers {
        val bytes = settings.encryptedHeaders ?: return Headers.Builder().build()
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                DeviceKey.get(KEY, create = false),
                GCMParameterSpec(128, bytes, 0, 12)
            )
            // 校验密文对应的凭据版本，防止跨配置误用旧请求头。
            cipher.updateAAD(settings.credentialRevision.toByteArray())
            val json = JsonParser.parseString(
                String(
                    cipher.doFinal(bytes, 12, bytes.size - 12),
                    Charsets.UTF_8
                )
            )
            Headers.Builder().apply {
                json.asJsonObject.entrySet().forEach { (name, value) -> set(name, value.asString) }
            }.build()
        } catch (_: Exception) {
            throw VectorException(VectorFailure.Credentials)
        }
    }

    private fun changed(): Nothing = throw VectorException(VectorFailure.Changed)
    private fun nonce() = UUID.randomUUID().toString()

    private companion object {
        const val MAX_CACHE_BYTES = 64L * 1024 * 1024
        const val KEY = "rpclient.worldbook.embedding.v1"
    }
}
