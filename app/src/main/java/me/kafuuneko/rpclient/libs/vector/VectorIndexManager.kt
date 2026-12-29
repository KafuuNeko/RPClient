package me.kafuuneko.rpclient.libs.vector

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.llm.embedding.VectorException
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure
import me.kafuuneko.rpclient.libs.room.dao.VectorEntry
import me.kafuuneko.rpclient.libs.room.repository.LorebookRepository

/** 仅向页面提供计数和脱敏的最近任务状态。 */
data class VectorIndexStatus(
    val ready: Int, val pending: Int, val failed: Int,
    val running: Boolean, val canStart: Boolean, val completed: Boolean,
    val failure: VectorFailure?,
    val profileName: String?, val model: String?,
)

/** 确认时锁定连接与条目正文指纹，排队期间不持有原文。 */
internal data class VectorIndexRequest(
    val revision: String, val destination: String,
    val entries: Map<Long, Map<Long, String>>, val rebuild: Boolean,
    val automatic: Boolean = false,
)

private data class BuildStatus(
    val revision: String, val running: Boolean = true,
    val failed: Map<String, VectorFailure> = emptyMap(),
    val error: VectorFailure? = null,
)

private data class IndexedText(
    val entry: VectorEntry,
    val key: String = vectorHash(entry.content.trim())
)

/**
 * 应用级索引任务队列。
 * - 同时只构建一本书，页面重新订阅即可继续看到已提交的进度。
 * - 进程重启不自动发送请求，下一次手动操作从未提交内容继续。
 */
class VectorIndexManager internal constructor(
    private val mVectors: VectorRepository,
    private val mBooks: LorebookRepository,
) {
    private val mScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mProgress = MutableStateFlow<Map<Long, BuildStatus>>(emptyMap())
    private val mSerial = Mutex()
    private val mJobs = mutableMapOf<Job, Long>()
    private val mQueued = MutableStateFlow<Set<Long>>(emptySet())
    private var mRestoring = false

    /**
     * 按当前空间、条目与提交状态计算计数，同文的多条记录分别计数。
     *
     * @return 按世界书标识归集的索引状态流。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun statuses(): Flow<Map<Long, VectorIndexStatus>> {
        val books = mBooks.observeVectorEntries().map { rows ->
            rows.filter { it.content.isNotBlank() }
                .groupBy({ it.lorebookId }, { vectorHash(it.content.trim()) })
        }
        return mVectors.changes.flatMapLatest { current ->
            val config = current ?: VectorSettings()
            val ready = mVectors.observeKeys(config).map { it.toSet() }
            combine(books, ready, mProgress, mQueued) { entries, keys, progress, queued ->
                // 切换空间或修改正文后，不沿用其他内容的失败记录。
                entries.mapValues { (book, items) ->
                    val state = progress[book]?.takeIf { it.revision == config.revision }
                    val missing = items.filterNot { it in keys }
                    val errors = missing.mapNotNull { state?.failed?.get(it) }
                    val failure = when {
                        config.needsRetest -> VectorFailure.Dimension
                        !config.ready -> VectorFailure.Changed
                        else -> state?.error ?: items.firstNotNullOfOrNull { item ->
                            state?.failed?.get(item)
                        }
                    }
                    VectorIndexStatus(
                        ready = items.size - missing.size,
                        pending = missing.size - errors.size,
                        failed = errors.size,
                        running = book in queued || state?.running == true,
                        canStart = config.ready && book !in queued,
                        completed = state != null && book !in queued && !state.running && missing.isEmpty() && failure == null,
                        failure = failure,
                        profileName = config.profile?.name, model = config.profile?.model,
                    )
                }
            }
        }.flowOn(Dispatchers.IO)
    }

    /**
     * 切换默认配置前统计目标向量空间中缺少缓存正文的世界书数量，不发起网络请求。
     *
     * @param profile 待评估的目标向量配置快照。
     * @return 目标空间至少存在一条未索引非空条目的世界书数量。
     */
    internal suspend fun pendingBooks(profile: VectorProfile): Int = withContext(Dispatchers.IO) {
        val target = VectorSettings(profile = profile)
        val entries = mBooks.observeVectorEntries().first().filter { it.content.isNotBlank() }
            .map { it.lorebookId to vectorHash(it.content.trim()) }
        val ready = mVectors.available(target, entries.map { it.second }.toSet())
        entries.filterNot { it.second in ready }.map { it.first }.distinct().size
    }

    /**
     * 冻结单本或多本手动建索引时的默认连接版本与条目指纹快照。
     *
     * - 仅保存世界书条目主键与内容哈希，不将正文带入确认弹窗状态。
     * - 增量更新（`rebuild = false`）会跳过已有缓存指纹，重建（`rebuild = true`）则会重新请求所有非空条目。
     *
     * @param books 用户选择的世界书主键集合。
     * @param rebuild 是否忽略已有缓存并强制重新请求所有非空条目的向量。
     * @return 待确认的任务快照，包含当前配置版本、目标地址和条目指纹。
     * @throws VectorException 当前默认向量配置未就绪或缺少连接配置时抛出。
     */
    internal suspend fun prepare(books: Set<Long>, rebuild: Boolean): VectorIndexRequest =
        withContext(Dispatchers.IO) {
            val config = mVectors.settings()
            val profile = config.profile
            if (!config.ready || profile == null) throw VectorException(VectorFailure.Changed)
            // 确认期间只保留指纹与主键，不把正文带入页面状态。
            val entries = books.associateWith { book ->
                mBooks.vectorEntries(book).filter { it.content.isNotBlank() }
                    .associate { it.id to vectorHash(it.content.trim()) }
            }.filterValues { it.isNotEmpty() }
            VectorIndexRequest(config.revision, profile.url, entries, rebuild)
        }

    /**
     * 仅对用户刚刚保存的单条世界书正文触发增量补建。
     *
     * - 导入世界书、仅修改触发关键词或切换默认模型均不触发本入口。
     * - 未开启自动索引、该世界书已关闭向量召回或正文为空时静默跳过。
     * - 除协程取消外，捕获内部异常并记为本地存储错误，避免阻断用户正文保存流程。
     *
     * @param book 所属世界书主键。
     * @param entry 本次保存的条目主键。
     * @param content 编辑器传入的当前正文；从列表直接启用时为空，将按主键从仓库读取。
     */
    internal suspend fun afterSave(book: Long, entry: Long, content: String? = null) {
        var revision = ""
        try {
            val config = mVectors.settings()
            revision = config.revision
            if (!config.ready || !config.preferences.autoIndex) return
            if (mBooks.getBookSummary(book)?.vectorEnabled == false) return
            // 从列表直接启用时没有编辑器草稿，只读取这一条正文。
            val text =
                content ?: mBooks.vectorEntries(listOf(entry)).singleOrNull()?.content ?: return
            if (text.isBlank()) return
            val keys = mapOf(book to mapOf(entry to vectorHash(text.trim())))
            start(VectorIndexRequest(config.revision, "", keys, rebuild = false, automatic = true))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // 本地条目已提交，索引错误不能将本次保存报告为失败。
            mProgress.update {
                it + (book to BuildStatus(
                    revision,
                    running = false,
                    error = VectorFailure.Storage
                ))
            }
        }
    }

    /**
     * 按世界书粒度排队并串行执行向量构建任务。
     *
     * - 整库恢复阶段（`mRestoring` 为真）会直接忽略新请求，防止写入即将替换的数据库。
     * - 每本世界书独立登记协程句柄，支持通过 [cancel] 精准取消单本书而不影响其余排队任务。
     *
     * @param request 冻结了配置版本、目标条目指纹及增量/重建标志的索引任务请求。
     */
    @Synchronized
    internal fun start(request: VectorIndexRequest) {
        if (mRestoring) return
        // 每本书单独注册任务，可取消其中一本而保留其余任务。
        for (book in request.entries.keys) {
            val job = mScope.launch(start = CoroutineStart.LAZY) {
                mSerial.withLock { build(book, request) }
            }
            mJobs[job] = book
            mQueued.value = mJobs.values.toSet()
            job.invokeOnCompletion {
                synchronized(this) {
                    mJobs.remove(job)
                    mQueued.value = mJobs.values.toSet()
                }
            }
            job.start()
        }
    }

    /**
     * 停止当前书的在途 HTTP 调用，保留已提交批次。
     *
     * @param book 要停止构建的世界书标识。
     */
    @Synchronized
    fun cancel(book: Long) {
        mJobs.filterValues { it == book }.keys.forEach { it.cancel() }
    }

    /**
     * 整库恢复通过校验后关闭新索引入口，等待全部在途任务退出并撤销空间授权。
     *
     * - 退出过程中若发生异常，会恢复接收状态并将异常继续抛给恢复流程。
     */
    suspend fun beforeRestore() {
        val running = synchronized(this) {
            mRestoring = true
            mJobs.keys.toList()
        }
        try {
            running.forEach { it.cancel() }
            running.joinAll()
            mVectors.revoke()
            mProgress.value = emptyMap()
        } catch (error: Exception) {
            synchronized(this) { mRestoring = false }
            throw error
        }
    }

    /** 按本书当前快照筛选，超长单条只在本地标记失败。 */
    private suspend fun build(book: Long, request: VectorIndexRequest) {
        var status = BuildStatus(request.revision)
        fun report(next: BuildStatus) {
            status = next
            mProgress.update { it + (book to next) }
        }
        try {
            val snapshot = mVectors.settings()
            if (request.revision != snapshot.revision) return
            // 排队期间可能撤回自动索引授权，或单独关闭了本书。
            if (request.automatic) {
                if (!snapshot.preferences.autoIndex) return
                if (mBooks.getBookSummary(book)?.vectorEnabled == false) return
            }
            report(status)
            mVectors.checkCurrent(snapshot, query = false)
            val expected = request.entries.getValue(book)
            val items = mBooks.vectorEntries(expected.keys.toList()).asSequence()
                .filter { it.lorebookId == book }.map { IndexedText(it) }
                .filter { expected[it.entry.id] == it.key }.groupBy { it.key }
            val ready =
                if (request.rebuild) emptySet() else mVectors.available(snapshot, items.keys)
            val pending = items.filterKeys { it !in ready }
                .mapValues { it.value.first().entry.content.trim() }
            val tooLong = pending.filterValues { it.toByteArray().size > MAX_INPUT_BYTES }
            report(status.copy(failed = tooLong.mapValues { VectorFailure.TooLong }))

            // 身份、限流及网络错误停止任务，输入错误只影响当前批次。
            for (batch in vectorBatches(pending - tooLong.keys)) {
                currentCoroutineContext().ensureActive()
                try {
                    publishBatch(snapshot, items, batch)
                } catch (error: VectorException) {
                    report(status.copy(failed = status.failed + batch.mapValues { error.failure }))
                    if (error.failure != VectorFailure.Input) throw error
                }
            }
            // 多本任务只由一个子任务清理孤立缓存，避免为每本书重新扫描全库。
            if (request.automatic || book != request.entries.keys.first()) return
            val live = mBooks.observeVectorEntries().first()
                .mapTo(mutableSetOf()) { vectorHash(it.content.trim()) }
            mVectors.prune(snapshot, live)
        } catch (error: CancellationException) {
            status = status.copy(error = VectorFailure.Cancelled)
            throw error
        } catch (error: Exception) {
            status =
                status.copy(error = (error as? VectorException)?.failure ?: VectorFailure.Storage)
        } finally {
            report(status.copy(running = false))
        }
    }

    /** 同文条目仅发送一次，发出前与落库前都必须仍有原条目引用该正文。 */
    private suspend fun publishBatch(
        snapshot: VectorSettings, items: Map<String, List<IndexedText>>, batch: Map<String, String>,
    ) {
        val entries = batch.keys.flatMap { items.getValue(it) }.associateBy { it.entry.id }
        suspend fun currentKeys(): Set<String> = mBooks.vectorEntries(entries.keys.toList())
            .mapNotNull { entry ->
                val original = entries.getValue(entry.id)
                original.key.takeIf {
                    entry.lorebookId == original.entry.lorebookId &&
                        entry.content.trim() == original.entry.content.trim()
                }
            }.toSet()
        // 索引任务绝不把中途编辑的新正文替换进已确认的批次。
        val valid = currentKeys()
        val keys = batch.keys.filter { it in valid }
        if (keys.isEmpty()) return
        val result = mVectors.embed(snapshot, keys.map(batch::getValue), query = false)
        val stillCurrent = currentKeys()
        val now = System.currentTimeMillis()
        val rows = keys.mapIndexedNotNull { index, key ->
            if (key !in stillCurrent) return@mapIndexedNotNull null
            val vector = result[index]
            CachedEmbedding(snapshot.spaceId, key, vector.size, vector.vectorBlob(), now)
        }
        mVectors.publish(snapshot, rows)
    }
}
