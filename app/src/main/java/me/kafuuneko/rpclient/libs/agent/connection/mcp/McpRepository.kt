package me.kafuuneko.rpclient.libs.agent.connection.mcp

import android.content.Context
import android.util.AtomicFile
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolAuthorization
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.model.ToolExecutionContext
import me.kafuuneko.rpclient.libs.agent.model.ToolPreparationException
import me.kafuuneko.rpclient.libs.agent.tool.AgentTool
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.ToolAction
import me.kafuuneko.rpclient.libs.agent.tool.ToolRegistry
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.httplog.HttpLogInterceptor
import me.kafuuneko.rpclient.libs.room.AppDatabase
import me.kafuuneko.rpclient.libs.room.entity.McpConnection
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.utils.jsonObject

/** 兼容旧调用方的连接列表快照模型。 */
data class McpListing(
    val connection: McpConnection,
    val version: String?,
    val tools: List<String>,
    val skipped: Int,
)

/** 详情展示工具条目及其对应的契约指纹（不兼容工具无指纹）。 */
private data class CompiledToolItem(
    val item: McpToolCatalogItem,
    val digest: String?,
)

/** 一组凭据修订对应的已编译本机目录快照。 */
private data class CompiledCatalog(
    val version: String,
    val expires: Long,
    val updatedAt: Long?,
    val serverName: String?,
    val serverVersion: String?,
    val instructions: String?,
    val capabilities: McpCapabilities,
    val contracts: List<McpToolContract>,
    val toolItems: List<CompiledToolItem>,
    val prompts: List<McpPromptCatalogItem>,
    val resources: List<McpResourceCatalogItem>,
    val skipped: Int,
    val approvedDigests: Set<String>,
) {
    /**
     * 将目录核准状态附加到运行时工具定义。
     *
     * @param contract 当前服务器的已编译契约。
     * @return 带本次核准状态的工具定义。
     */
    fun definition(contract: McpToolContract): AgentToolDefinition =
        contract.definition.copy(
            mcpCatalogApproved = contract.definition.configurationDigest in approvedDigests,
        )

    /**
     * 按当前核准摘要构造工具列表。
     *
     * @return 保留不兼容项的展示目录。
     */
    fun catalogTools(): List<McpToolCatalogItem> = toolItems.map { entry ->
        entry.item.copy(approved = entry.digest != null && entry.digest in approvedDigests)
    }

    /**
     * 统计仍需用户核准的可用工具。
     *
     * @return 当前契约尚未核准的数量。
     */
    fun unapprovedCount(): Int =
        contracts.count { it.definition.configurationDigest !in approvedDigests }
}

/**
 * MCP 连接、授权修订与本机工具目录的权威仓库。
 * - 配置互斥锁保护密文引用、快照发布与撤权，网络 I/O 始终在锁外执行。
 * - 设备私有目录与 Room 索引只通过不可复用的随机凭据引用关联。
 * - 向上层暴露脱敏领域模型（[McpServerSummary] / [McpServerDetail]），屏蔽 Room 实体与密文细节。
 */
class McpRepository(
    context: Context,
    db: AppDatabase,
    private val mConfigurations: ToolConfigRepository,
    private val mRuns: AgentRunRepository,
    private val mHttpLogs: HttpLogInterceptor,
) {
    private val mDao = db.getMcpConnectionDao()
    private val mCredentials = ToolCredentialRepository.forMcp(context)
    private val mDirectory = File(context.noBackupFilesDir, "mcp_catalogs")
    private val mMutex = Mutex()
    private val mRefreshLocks = ConcurrentHashMap<String, Mutex>()
    private val mSnapshots = mutableMapOf<String, CompiledCatalog>()
    private val mClients = mutableMapOf<String, McpClient>()
    private val mActiveJobs = mutableMapOf<String, MutableSet<Job>>()

    /**
     * 读取全部 MCP 服务器摘要，供管理列表页渲染；打开页面不发起任何网络请求。
     *
     * @return 按名称排序的脱敏服务器摘要列表。
     */
    suspend fun summaries(): List<McpServerSummary> = withContext(Dispatchers.IO) {
        mMutex.withLock {
            mDao.all().map { row -> toSummary(row, cached(row)) }
        }
    }

    /**
     * 读取指定 MCP 服务器的完整详情（概览、指令、能力、工具、提示词与资源）。
     *
     * @param id MCP 连接 ID。
     * @return 对应服务器详情；连接不存在时返回 null。
     */
    suspend fun detail(id: String): McpServerDetail? = withContext(Dispatchers.IO) {
        mMutex.withLock {
            val row = mDao.find(id) ?: return@withContext null
            val catalog = cached(row)
            McpServerDetail(
                summary = toSummary(row, catalog),
                instructions = catalog?.instructions,
                capabilities = catalog?.capabilities ?: McpCapabilities(),
                tools = catalog?.catalogTools().orEmpty(),
                prompts = catalog?.prompts.orEmpty(),
                resources = catalog?.resources.orEmpty(),
            )
        }
    }

    /**
     * 读取已有连接的编辑表单非敏感元数据，不向页面暴露 API 密钥与自定义请求头值。
     *
     * @param id MCP 连接 ID。
     * @return 编辑表单元数据；连接不存在时返回 null。
     */
    suspend fun editorMeta(id: String): McpEditorBindingMeta? = withContext(Dispatchers.IO) {
        // 编辑时只公开已有密钥标记和头名称，密文内容不能回填到页面。
        mMutex.withLock {
            val row = mDao.find(id) ?: return@withContext null
            val secret = binding(row)
            val endpoint = secret?.let(McpEndpoint::decode)
            val headers = secret?.objectOrNull("headers")
            McpEditorBindingMeta(
                id = row.id,
                name = row.name,
                url = endpoint?.displayUrl ?: row.displayUrl.substringBefore('?'),
                hasExistingQuery = endpoint?.url?.encodedQuery != null,
                transport = McpTransportType.fromPersisted(
                    raw = secret?.stringOrNull("transport") ?: row.transport
                ),
                hasBearer = !secret?.stringOrNull("bearer").isNullOrEmpty(),
                headerNames = headers?.keySet()?.toList()?.sorted().orEmpty(),
            )
        }
    }

    /**
     * 保存新增或编辑后的 MCP 服务器配置；凭据与传输变更会自动撤销旧修订并要求重新刷新。
     *
     * @param input 结构化保存输入，敏感字段按 [McpSecretEditMode] 决定保留、替换或清除。
     * @return 保存后的连接 ID。
     */
    suspend fun saveServer(input: McpServerSaveInput): String = withContext(Dispatchers.IO) {
        val trimmedName = input.name.trim()
        if (trimmedName.isEmpty() || trimmedName.length > MAX_NAME_LENGTH) {
            throw McpException(McpErrorCode.InvalidName)
        }
        // 读取旧连接与已有密文以合并保留中的密钥或请求头。
        val existingRow = input.existingId?.let { id ->
            mMutex.withLock { mDao.find(id) }
                ?: throw McpException(McpErrorCode.ConnectionMissing)
        }
        val existingSecret = existingRow?.let { mMutex.withLock { binding(it) } }
        val old = existingSecret?.let(McpEndpoint::decode)
        val url = old?.resolveEditedUrl(
            input = input.url, mode = input.queryMode,
            originalUrl = requireNotNull(existingSecret.stringOrNull("url")),
        ) ?: input.url.trim()
        if (input.bearerMode == McpSecretEditMode.Replace && input.bearerValue.isBlank() &&
            !existingSecret?.stringOrNull("bearer").isNullOrBlank()
        ) throw McpException(McpErrorCode.EmptyBearerReplacement)
        val resolvedBearer = when (input.bearerMode) {
            McpSecretEditMode.KeepExisting -> existingSecret?.stringOrNull("bearer").orEmpty()
            McpSecretEditMode.Replace -> input.bearerValue.trim()
            McpSecretEditMode.Clear -> ""
        }
        val existingHeaders = existingSecret?.objectOrNull("headers")
        val resolvedHeaders = when (input.headersMode) {
            McpSecretEditMode.KeepExisting -> existingHeaders
                ?.entrySet()
                ?.mapNotNull { (key, value) ->
                    if (value.isJsonPrimitive && value.asJsonPrimitive.isString) {
                        key to value.asString
                    } else {
                        null
                    }
                }
                .orEmpty()

            McpSecretEditMode.Replace -> {
                // 页面重建会丢失尚未保存的敏感输入，已有请求头只能通过显式清除操作删除。
                if (input.customHeaders.isEmpty() && (existingHeaders?.size() ?: 0) > 0) {
                    throw McpException(McpErrorCode.EmptyHeaderReplacement)
                }
                input.customHeaders
            }

            McpSecretEditMode.Clear -> emptyList()
        }

        // 严格校验目标地址、传输方式和请求头后再写入本机密文与 Room。
        val nextBinding = McpEndpoint.binding(
            url = url,
            bearer = resolvedBearer,
            customHeaders = resolvedHeaders,
            transport = input.transport,
        )
        // 地址已通过协议校验。跨源变更必须显式替换或清除旧密钥及自定义请求头。
        val keepsBearer =
            input.bearerMode == McpSecretEditMode.KeepExisting && resolvedBearer.isNotEmpty()
        val keepsHeaders =
            input.headersMode == McpSecretEditMode.KeepExisting && resolvedHeaders.isNotEmpty()
        if (old != null && (keepsBearer || keepsHeaders) &&
            !old.isSameOrigin(McpEndpoint.decode(nextBinding).url)
        ) {
            throw McpException(McpErrorCode.OriginChanged)
        }
        return@withContext persistConnection(
            existing = existingRow,
            name = trimmedName,
            binding = nextBinding
        )
    }

    /**
     * 按连接 ID 手动刷新服务器元信息与完整目录，永远不触发 tools/call。
     *
     * @param id MCP 连接 ID。
     */
    suspend fun refreshById(id: String) = withContext(Dispatchers.IO) {
        val row = mMutex.withLock { mDao.find(id) }
            ?: throw McpException(McpErrorCode.ConnectionMissing)
        load(row = row, force = true)
    }

    /**
     * 按连接 ID 启用或停用 MCP 服务器；停用时立即取消该连接所有在途请求。
     *
     * @param id MCP 连接 ID。
     * @param enabled 目标启用状态。
     * @param expectedCatalogRevision 用户看到的目录修订，停用时忽略。
     */
    suspend fun setEnabled(id: String, enabled: Boolean, expectedCatalogRevision: String?) =
        withContext(Dispatchers.IO) {
            mMutex.withLock {
                val row = mDao.find(id) ?: throw McpException(McpErrorCode.ConnectionMissing)
                if (enabled) requireCurrentCatalog(row, expectedCatalogRevision)
                updateEnabled(row, enabled)
            }
        }

    /**
     * 核准指定已启用 MCP 服务器当前本机快照中的全部兼容工具定义，不触发网络请求。
     *
     * @param id MCP 连接 ID。
     * @param expectedCatalogRevision 用户核对过的目录修订。
     */
    suspend fun approveCatalogById(id: String, expectedCatalogRevision: String?) =
        withContext(Dispatchers.IO) {
            mMutex.withLock {
                val row = mDao.find(id) ?: throw McpException(McpErrorCode.ConnectionMissing)
                requireCurrentCatalog(row, expectedCatalogRevision)
                if (!row.enabled) return@withLock
                approveSnapshot(row)
                mConfigurations.invalidate()
            }
        }

    /**
     * 按连接 ID 删除连接及其本机密文与目录缓存，旧 ID 永不复用。
     *
     * @param id MCP 连接 ID。
     */
    suspend fun deleteById(id: String) = withContext(Dispatchers.IO) {
        mMutex.withLock {
            val row = mDao.find(id) ?: return@withContext
            mDao.delete(row.id)
            revoke(row.id)
            row.credentialRef?.let { removeFiles(it) }
            mConfigurations.invalidate()
        }
    }

    /**
     * 兼容集成测试读取已发布目录索引。
     *
     * @return 已保存的服务器与本机目录快照。
     */
    suspend fun listings(): List<McpListing> = withContext(Dispatchers.IO) {
        mMutex.withLock {
            mDao.all().map { row ->
                val catalog = cached(row)
                McpListing(
                    connection = row,
                    version = catalog?.version,
                    tools = catalog?.contracts.orEmpty().map { it.name },
                    skipped = catalog?.skipped ?: 0,
                )
            }
        }
    }

    /** 仅在本机解密读取连接绑定，备份恢复后缺失的绑定返回 null。 */
    internal suspend fun binding(row: McpConnection): JsonObject? =
        row.credentialRef
            ?.let { ref -> mCredentials.read(ref) }
            ?.let { raw -> runCatching { AgentJson.parse(raw).asJsonObject }.getOrNull() }

    /** 兼容集成测试保存已构造绑定。 */
    internal suspend fun save(existing: McpConnection?, name: String, binding: JsonObject) {
        persistConnection(existing = existing, name = name.trim(), binding = binding)
    }

    /**
     * 兼容集成测试按实体启停连接。
     *
     * @param row 目标服务器的持久化记录。
     * @param enabled 操作后的启用状态。
     */
    suspend fun enable(row: McpConnection, enabled: Boolean) = withContext(Dispatchers.IO) {
        mMutex.withLock {
            require(mDao.find(row.id) == row) { "Stale MCP connection revision" }
            updateEnabled(row, enabled)
        }
    }

    /**
     * 兼容集成测试按实体删除连接。
     *
     * @param row 目标服务器的持久化记录。
     */
    suspend fun delete(row: McpConnection) = withContext(Dispatchers.IO) {
        mMutex.withLock {
            require(mDao.find(row.id) == row) { "Stale MCP connection revision" }
            mDao.delete(row.id)
            revoke(row.id)
            row.credentialRef?.let { removeFiles(it) }
            mConfigurations.invalidate()
        }
    }

    /**
     * 兼容集成测试手动刷新目录。
     *
     * @param row 目标服务器的持久化记录。
     */
    suspend fun refresh(row: McpConnection) = load(row = row, force = true)

    /**
     * 仅针对当前策略已授权的 MCP 工具所属连接检查目录有效期。
     * - 单个服务刷新失败时跳过该服务，不影响其余已就绪连接参与本轮。
     *
     * @param allows 校验当前策略的工具开关和当前定义的核准状态。
     * @return 本轮确认就绪的 MCP 工具 ID 集合。
     */
    internal suspend fun prepare(
        allows: (ToolAuthorization) -> Boolean,
    ): Set<String> = withContext(Dispatchers.IO) {
        // 只刷新本机已有授权的目录，单台服务器不可用时继续准备其他连接。
        val rows = mMutex.withLock {
            mDao.all().filter { row ->
                val catalog = if (row.enabled) cached(row) else null
                catalog != null && catalog.contracts.any { allows(catalog.definition(it)) }
            }
        }
        val ready = mutableSetOf<String>()
        for (row in rows) {
            try {
                load(row = row, force = false)
                mMutex.withLock {
                    cached(row)?.contracts?.mapTo(ready) { it.definition.toolId }
                }
            } catch (error: CancellationException) {
                currentCoroutineContext().ensureActive()
            } catch (_: Exception) {
                continue
            }
        }
        ready
    }

    /** 返回当前已发布的 MCP 工具句柄，供 [ToolRegistry] 统一编入目录。 */
    internal suspend fun tools(includeDisabled: Boolean = false): List<McpAgentTool> =
        withContext(Dispatchers.IO) {
            mMutex.withLock {
                mDao.all().filter { includeDisabled || it.enabled }.flatMap { row ->
                    val catalog = cached(row) ?: return@flatMap emptyList()
                    catalog.contracts.map { contract ->
                        McpAgentTool(
                            row = row,
                            contract = contract,
                            definition = catalog.definition(contract),
                            mRepository = this@McpRepository
                        )
                    }
                }
            }
        }

    /** 派发前实时复核连接启用状态、凭据修订与工具定义指纹是否仍有效。 */
    internal suspend fun enabled(row: McpConnection, tool: McpToolContract): Boolean =
        withContext(Dispatchers.IO) {
            mMutex.withLock {
                val current = mDao.find(row.id)
                current?.enabled == true &&
                    current.credentialRef == row.credentialRef &&
                    matches(current, tool)
            }
        }

    /**
     * 在连接级授权保护下向远端 MCP 服务派发一次工具调用。
     * - 派发前复查连接启用态、协议版本及会话策略授权，绝不在失败后自动重发。
     * - 收到可验证的 RPC 错误或协议结果异常时返回已确认终态错误，网络中断则返回未知终态。
     *
     * @param row 目标连接索引记录。
     * @param tool 已审核的工具契约。
     * @param args 已校验的参数对象。
     * @param context 当前 Agent 执行上下文。
     * @return 规范化且已脱敏的 [ToolResult]。
     */
    internal suspend fun call(
        row: McpConnection,
        tool: McpToolContract,
        args: JsonObject,
        context: ToolExecutionContext,
    ): ToolResult = operation(row = row, requireEnabled = true) {
        val ref = requireNotNull(row.credentialRef) { "Missing MCP credential reference" }
        // 复用仍存活的连接客户端，旧版 SSE 断开或缓存缺失时按需重建并重新握手。
        val existingClient = mMutex.withLock { mClients[ref]?.takeIf(McpClient::isAlive) }
        val endpoint = McpEndpoint.decode(
            binding = requireNotNull(binding(row)) { "Missing MCP credential binding" }
        )
        val client =
            existingClient ?: McpClient(mEndpoint = endpoint, logs = mHttpLogs).also { created ->
                try {
                    created.connect()
                } catch (error: Exception) {
                    created.close()
                    throw error
                }
                if (endpoint.transport == McpTransportType.StreamableHttp) {
                    mMutex.withLock { mClients[ref] = created }
                }
            }
        val shouldCloseAfterCall = existingClient == null &&
            endpoint.transport == McpTransportType.LegacySse

        try {
            // 握手期间若发生策略变更、停用或版本变化，立即中止派发。
            require(client.version == tool.version && enabled(row, tool)) {
                "MCP tool authorization changed before dispatch"
            }
            val definition = mMutex.withLock { cached(row)?.definition(tool) ?: tool.definition }
            mRuns.authorizeTool(context.token, definition)
            currentCoroutineContext().ensureActive()
            try {
                val terminal = client.call(tool, args)
                // 只有协议明确报告失败时才允许模型修正后再调用。回执校验失败由执行器保留为未知结果。
                client.result(tool = tool, terminal = terminal)
            } catch (error: McpRpcError) {
                ToolResult.RecoverableError(
                    code = "mcp_rpc_error",
                    hint = error.code.toString(),
                    confirmedTerminal = true,
                )
            } catch (_: IOException) {
                evictClient(ref, client)
                return@operation ToolResult.FatalError(ToolErrorCode.TOOL_OUTCOME_UNKNOWN)
            }
        } finally {
            if (shouldCloseAfterCall) {
                client.close()
            }
        }
    }

    /** 恢复整库前中止全部在途请求并清空内存客户端与快照缓存。 */
    suspend fun reset() = withContext(Dispatchers.IO) {
        mMutex.withLock {
            mActiveJobs.keys.toList().forEach(::revoke)
            mClients.values.forEach { client -> runCatching { client.close() } }
            mSnapshots.clear()
            mClients.clear()
            mConfigurations.invalidate()
        }
    }

    /** 数据库替换完成后清理旧库的本机加密凭据与目录快照文件。 */
    suspend fun clearLocalBindings() = withContext(Dispatchers.IO) {
        mMutex.withLock {
            mCredentials.prune(emptySet())
            mDirectory.listFiles().orEmpty().forEach { it.delete() }
            mRefreshLocks.clear()
        }
    }

    /** 核准前试算和实际核准必须使用完全相同的工具集合。 */
    private fun CompiledCatalog.approvalDigests(): Set<String> =
        contracts.mapTo(linkedSetOf()) { it.definition.configurationDigest }

    /** 排序消除工具重排影响，空目录也要绑定凭据与协议版本。 */
    private fun CompiledCatalog.revision(row: McpConnection): String =
        AgentJson.digest(
            "${row.credentialRef}|${version}|${
                approvalDigests().sorted().joinToString("|")
            }"
        )

    /** 由调用方持有目录锁直至核准落盘，防止刷新在比较与写入间替换目录。 */
    private fun requireCurrentCatalog(row: McpConnection, expected: String?) {
        if (expected == null || cached(row)?.revision(row) != expected) {
            throw McpException(McpErrorCode.CatalogChanged)
        }
    }

    /** 将当前本机快照中的全部兼容工具指纹写入已核准列表，供启用或手动核准复用。 */
    private suspend fun approveSnapshot(row: McpConnection) = withContext(NonCancellable) {
        val catalog = cached(row) ?: throw McpException(McpErrorCode.ProtocolError)
        val ref = row.credentialRef ?: throw McpException(McpErrorCode.ProtocolError)
        if (binding(row) == null) throw McpException(McpErrorCode.ProtocolError)
        val raw = readSnapshot(ref) ?: throw McpException(McpErrorCode.ProtocolError)
        val approved = catalog.approvalDigests()
        writeSnapshot(ref = ref, raw = raw, approvedDigests = approved)
        mSnapshots[ref] = catalog.copy(approvedDigests = approved)
    }

    /** 启用操作接纳当前凭据修订的工具定义，后续刷新只继承已接纳的指纹直到用户显式核准。 */
    private suspend fun updateEnabled(row: McpConnection, enabled: Boolean) =
        withContext(NonCancellable) {
            if (enabled) approveSnapshot(row)
            if (row.enabled != enabled) mDao.save(row.copy(enabled = enabled))
            if (!enabled) revoke(row.id)
            mConfigurations.invalidate()
        }

    /**
     * 保存 MCP 连接，区分纯重命名与实际绑定变更。
     * - 重命名保留目录和启用状态，新增绑定在数据库提交失败时回收新凭据。
     * @param existing 编辑前的连接，新增时为空。
     * @param name 用户填写的连接名。
     * @param binding 即将保存的完整配置。
     * @return 成功保存的连接标识。
     */
    private suspend fun persistConnection(
        existing: McpConnection?,
        name: String,
        binding: JsonObject,
    ): String = withContext(Dispatchers.IO) {
        val endpoint = McpEndpoint.decode(binding)
        if (name.isEmpty() || name.length > MAX_NAME_LENGTH) {
            throw McpException(McpErrorCode.InvalidName)
        }
        mMutex.withLock {
            val old = existing?.let { target ->
                mDao.find(target.id) ?: throw McpException(McpErrorCode.ConnectionMissing)
            }
            // 仅修改名称且连接绑定未变化时保留原修订、启用状态与目录快照。
            if (old != null && binding(old) == binding) {
                mDao.save(
                    row = old.copy(
                        name = name,
                        displayUrl = endpoint.displayUrl,
                        transport = endpoint.transport.persistedValue,
                    )
                )
                mConfigurations.invalidate()
                return@withLock old.id
            }
            // 完整绑定先写入本机密文再提交 Room；取消或写库失败时回收新密文。
            withContext(NonCancellable) {
                val ref = mCredentials.save(binding.toString())
                val row = McpConnection(
                    id = old?.id ?: UUID.randomUUID().toString(),
                    name = name,
                    host = endpoint.url.host,
                    enabled = false,
                    credentialRef = ref,
                    displayUrl = endpoint.displayUrl,
                    transport = endpoint.transport.persistedValue,
                )
                try {
                    mDao.save(row)
                } catch (error: Exception) {
                    mCredentials.delete(ref)
                    throw error
                }
                revoke(row.id)
                old?.credentialRef?.let { removeFiles(it) }
                mConfigurations.invalidate()
                row.id
            }
        }
    }

    /**
     * 按连接加载并发布工具目录。
     * - 发布前复核绑定版本，丢弃刷新期间已删除或替换的连接结果。
     * - 只保留仍由已发布目录持有的客户端。
     * @param row 开始加载时的连接快照。
     * @param force 是否跳过现有目录的复用判断。
     */
    private suspend fun load(row: McpConnection, force: Boolean): Unit =
        withContext(Dispatchers.IO) {
            val ref = row.credentialRef ?: throw McpException(McpErrorCode.ConnectionMissing)
            mRefreshLocks.getOrPut(row.id) { Mutex() }.withLock {
                if (!force && mMutex.withLock {
                        (cached(row)?.expires ?: 0L) > System.currentTimeMillis()
                    }
                ) {
                    return@withLock
                }
                operation(row = row, requireEnabled = false) {
                    try {
                        withTimeout(REFRESH_TIMEOUT_MS) {
                            val secret = binding(row)
                                ?: throw McpException(McpErrorCode.ConnectionMissing)
                            val endpoint = McpEndpoint.decode(secret)
                            val client = McpClient(mEndpoint = endpoint, logs = mHttpLogs)
                            var keepClient = false
                            try {
                                client.connect()
                                val fetched = client.fetchCatalog(includeAuxiliary = force)
                                val raw = if (force) {
                                    fetched
                                } else {
                                    mergeCachedAuxiliary(ref, fetched)
                                }
                                val catalog = compile(row, raw)
                                // 发布前再次比对连接修订，防止迟到的刷新覆盖新配置或已删除记录。
                                mMutex.withLock {
                                    currentCoroutineContext().ensureActive()
                                    val latest = mDao.find(row.id)
                                    if (latest == null || latest.credentialRef != row.credentialRef) {
                                        throw McpException(McpErrorCode.ConnectionMissing)
                                    }
                                    val approved = cached(latest)?.approvedDigests.orEmpty()
                                    writeSnapshot(
                                        ref = ref,
                                        raw = raw,
                                        approvedDigests = approved,
                                        availableDigests = catalog.approvalDigests(),
                                    )
                                    mClients.remove(ref)?.close()
                                    if (endpoint.transport == McpTransportType.StreamableHttp) {
                                        mClients[ref] = client
                                        keepClient = true
                                    }
                                    mSnapshots[ref] = catalog.copy(approvedDigests = approved)
                                    mConfigurations.invalidate()
                                }
                            } finally {
                                if (!keepClient) {
                                    client.close()
                                }
                            }
                        }
                    } catch (error: TimeoutCancellationException) {
                        throw McpException(code = McpErrorCode.Timeout, cause = error)
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: McpException) {
                        throw error
                    } catch (error: McpHttpError) {
                        val code = if (error.status in setOf(401, 403)) {
                            McpErrorCode.AuthFailed
                        } else {
                            McpErrorCode.HttpError
                        }
                        throw McpException(code = code, httpStatus = error.status, cause = error)
                    } catch (error: McpRpcError) {
                        throw McpException(
                            code = McpErrorCode.ProtocolError,
                            rpcCode = error.code,
                            cause = error,
                        )
                    } catch (error: IOException) {
                        throw McpException(code = McpErrorCode.NetworkError, cause = error)
                    }
                }
            }
        }

    private suspend fun <T> operation(
        row: McpConnection,
        requireEnabled: Boolean,
        block: suspend () -> T,
    ): T = coroutineScope {
        // 注册在途任务前重验绑定版本，避免切换目标后仍发出旧请求。
        val job = currentCoroutineContext().job
        mMutex.withLock {
            val current = mDao.find(row.id)
            if (current == null || current.credentialRef != row.credentialRef || (requireEnabled && !current.enabled)) {
                throw McpException(McpErrorCode.ConnectionMissing)
            }
            mActiveJobs.getOrPut(row.id) { mutableSetOf() }.add(job)
        }
        try {
            block()
        } finally {
            withContext(NonCancellable) {
                mMutex.withLock { mActiveJobs[row.id]?.remove(job) }
            }
        }
    }

    private suspend fun evictClient(ref: String, target: McpClient) {
        mMutex.withLock {
            if (mClients[ref] === target) {
                mClients.remove(ref)?.close()
            }
        }
    }

    private fun revoke(id: String) {
        mActiveJobs.remove(id)?.forEach { it.cancel() }
    }

    private suspend fun removeFiles(ref: String) {
        mSnapshots.remove(ref)
        mClients.remove(ref)?.close()
        snapshotFile(ref).delete()
        mCredentials.delete(ref)
    }

    private fun matches(row: McpConnection, tool: McpToolContract): Boolean =
        cached(row)?.contracts?.any { existing ->
            existing.definition.toolId == tool.definition.toolId &&
                existing.definition.configurationDigest == tool.definition.configurationDigest
        } == true

    private fun snapshotFile(ref: String): AtomicFile {
        require(UUID.fromString(ref).toString() == ref) { "Invalid MCP snapshot reference" }
        return AtomicFile(File(mDirectory, ref))
    }

    /**
     * 在替换可用文件前，用读回时的同一组限制检查最终目录。
     * @param ref 绑定本机连接的快照标识。
     * @param raw 已合并辅助信息的目录。
     * @param approvedDigests 本次实际保存的核准范围。
     * @param availableDigests 用户以后选择全部核准时的指纹，仅供容量试算。
     */
    private fun writeSnapshot(
        ref: String,
        raw: JsonObject,
        approvedDigests: Set<String>,
        availableDigests: Set<String> = approvedDigests,
    ) {
        // 指纹长度固定，全部核准扩大列表时才需要额外校验。试算不修改实际授权。
        if (availableDigests.size > approvedDigests.size) {
            checkedSnapshot(raw, availableDigests)
        }
        val bytes = checkedSnapshot(raw, approvedDigests)
        check(mDirectory.isDirectory || mDirectory.mkdirs()) {
            "Failed to create MCP catalog directory"
        }
        val target = snapshotFile(ref)
        val stream = target.startWrite()
        try {
            stream.write(bytes)
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
    }

    /** 只复制根对象，让提示词、资源与核准列表一起接受字节数、深度和节点上限检查。 */
    private fun checkedSnapshot(raw: JsonObject, approved: Set<String>): ByteArray {
        val text = JsonObject().apply {
            raw.entrySet().forEach { (key, value) -> add(key, value) }
            add(APPROVED_TOOL_DIGESTS, JsonArray().apply { approved.forEach { add(it) } })
        }.toString()
        try {
            parseSnapshot(text)
        } catch (error: IllegalArgumentException) {
            throw McpException(code = McpErrorCode.CatalogLimitExceeded, cause = error)
        }
        return text.toByteArray(Charsets.UTF_8)
    }

    private fun parseSnapshot(text: String): JsonObject = AgentJson.parse(
        raw = text,
        maxBytes = MCP_LIMIT + 4096 + MAX_APPROVAL_BYTES,
        maxDepth = 48
    ).asJsonObject

    private fun readSnapshot(ref: String): JsonObject? = runCatching {
        val text = snapshotFile(ref).openRead().bufferedReader().use { it.readText() }
        parseSnapshot(text)
    }.getOrNull()

    private fun mergeCachedAuxiliary(ref: String, fetched: JsonObject): JsonObject {
        val previous = readSnapshot(ref) ?: return fetched
        return fetched.deepCopy().apply {
            previous.arrayOrNull("prompts")?.let { add("prompts", it) }
            previous.arrayOrNull("resources")?.let { add("resources", it) }
        }
    }

    private fun cached(row: McpConnection): CompiledCatalog? {
        val ref = row.credentialRef ?: return null
        return mSnapshots[ref] ?: readSnapshot(ref)?.let { raw ->
            runCatching { compile(row, raw) }.getOrNull()?.also { mSnapshots[ref] = it }
        }
    }

    /**
     * 从服务端或本地快照编译工具与详情目录。
     * - 工具原名同时标识执行契约和界面条目，不能把脱敏标记注册为工具。
     * - 提示词和资源只用于展示，在脱敏后按各自的稳定标识去重。
     *
     * @param row 当前连接的权威配置。
     * @param raw 已完成传输层脱敏的目录。
     * @return 共享同一组工具标识与核准信息的目录快照。
     */
    private fun compile(row: McpConnection, raw: JsonObject): CompiledCatalog {
        val version = raw.stringOrNull("version")
            ?: throw McpException(McpErrorCode.ProtocolError)
        val entries = raw.arrayOrNull("tools") ?: JsonArray()
        val contracts = mutableListOf<McpToolContract>()
        val toolItems = mutableListOf<CompiledToolItem>()
        val seenNames = mutableSetOf<String>()

        // 逐条编译工具契约：可用工具加入 Agent 注册列表，不兼容工具仍保留展示元数据供用户排查。
        for (element in entries) {
            if (!element.isJsonObject) continue
            val toolObj = element.asJsonObject
            val name = toolObj.stringOrNull("name") ?: continue
            if (name.isBlank() || name == "[redacted]" || !seenNames.add(name)) continue
            val compiled = runCatching {
                McpToolContract(
                    row = row,
                    version = version,
                    raw = toolObj
                )
            }.getOrNull()
            val inputSchema = toolObj.objectOrNull("inputSchema")
            if (compiled != null) {
                contracts.add(compiled)
                toolItems.add(
                    CompiledToolItem(
                        item = McpToolCatalogItem(
                            name = compiled.name,
                            title = compiled.title,
                            description = compiled.description,
                            compatible = true,
                            parameters = McpToolContract.extractParameters(inputSchema),
                            inputSchemaJson = McpToolContract.formatSchemaPreview(inputSchema),
                        ),
                        digest = compiled.definition.configurationDigest,
                    )
                )
            } else {
                toolItems.add(
                    CompiledToolItem(
                        item = McpToolCatalogItem(
                            name = name,
                            title = toolObj.stringOrNull("title"),
                            description = toolObj.stringOrNull("description").orEmpty(),
                            compatible = false,
                            parameters = McpToolContract.extractParameters(inputSchema),
                            inputSchemaJson = McpToolContract.formatSchemaPreview(inputSchema),
                        ),
                        digest = null,
                    )
                )
            }
        }

        // 编译提示词与资源摘要，供详情页标签页展示。
        val prompts = raw.arrayOrNull("prompts").orEmptyObjects().mapNotNull { obj ->
            val name = obj.stringOrNull("name") ?: return@mapNotNull null
            val args = obj.arrayOrNull("arguments").orEmptyObjects().mapNotNull { argObj ->
                val argName = argObj.stringOrNull("name") ?: return@mapNotNull null
                McpPromptArgumentInfo(
                    name = argName,
                    description = argObj.stringOrNull("description").orEmpty(),
                    required = argObj.booleanOrNull("required") == true,
                )
            }
            McpPromptCatalogItem(
                name = name,
                title = obj.stringOrNull("title"),
                description = obj.stringOrNull("description").orEmpty(),
                arguments = args,
            )
        }.distinctBy { it.name }
        val resources = raw.arrayOrNull("resources").orEmptyObjects().mapNotNull { obj ->
            val uri = obj.stringOrNull("uri") ?: return@mapNotNull null
            McpResourceCatalogItem(
                uri = uri,
                name = obj.stringOrNull("name") ?: uri,
                title = obj.stringOrNull("title"),
                description = obj.stringOrNull("description").orEmpty(),
                mimeType = obj.stringOrNull("mimeType"),
            )
        }.distinctBy { it.uri }
        val capsObj = raw.objectOrNull("capabilities")
        val capabilities = McpCapabilities(
            tools = capsObj?.booleanOrNull("tools") ?: contracts.isNotEmpty(),
            prompts = capsObj?.booleanOrNull("prompts") ?: prompts.isNotEmpty(),
            resources = capsObj?.booleanOrNull("resources") ?: resources.isNotEmpty(),
            logging = capsObj?.booleanOrNull("logging") == true,
        )
        return CompiledCatalog(
            version = version,
            expires = raw.longOrNull("expires") ?: 0L,
            updatedAt = raw.longOrNull("updatedAt"),
            serverName = raw.stringOrNull("serverName"),
            serverVersion = raw.stringOrNull("serverVersion"),
            instructions = raw.stringOrNull("instructions"),
            capabilities = capabilities,
            contracts = contracts,
            toolItems = toolItems,
            prompts = prompts,
            resources = resources,
            skipped = entries.size() - contracts.size + (raw.intOrNull("skippedTools") ?: 0),
            approvedDigests = raw.arrayOrNull(APPROVED_TOOL_DIGESTS)?.mapNotNull {
                it.takeIf { value -> value.isJsonPrimitive && value.asJsonPrimitive.isString }?.asString
            }?.toSet().orEmpty(),
        )
    }

    private fun toSummary(row: McpConnection, catalog: CompiledCatalog?): McpServerSummary =
        McpServerSummary(
            // 列表只保留脱敏地址和目录统计，完整绑定由凭据仓库独立维护。
            id = row.id,
            name = row.name,
            host = row.host,
            displayUrl = row.displayUrl.ifBlank { row.host },
            transport = McpTransportType.fromPersisted(row.transport),
            enabled = row.enabled,
            hasCredential = row.credentialRef != null,
            catalogRevision = catalog?.revision(row),
            protocolVersion = catalog?.version,
            serverName = catalog?.serverName,
            serverVersion = catalog?.serverVersion,
            compatibleToolCount = catalog?.contracts?.size ?: 0,
            incompatibleToolCount = catalog?.skipped ?: 0,
            unapprovedToolCount = if (row.enabled) catalog?.unapprovedCount() ?: 0 else 0,
            promptCount = catalog?.prompts?.size ?: 0,
            resourceCount = catalog?.resources?.size ?: 0,
            updatedAtMillis = catalog?.updatedAt,
        )

    private fun JsonArray?.orEmptyObjects(): List<JsonObject> =
        this?.mapNotNull { element -> if (element.isJsonObject) element.asJsonObject else null }
            .orEmpty()

    private companion object {
        const val MAX_NAME_LENGTH = 100
        const val REFRESH_TIMEOUT_MS = 30_000L
        const val APPROVED_TOOL_DIGESTS = "approvedToolDigests"

        // 最多 200 个工具，每个 SHA-256 指纹占 64 个字符。
        const val MAX_APPROVAL_BYTES = 16 * 1024
    }
}

/**
 * 面向 Agent 运行时的远程 MCP 工具适配器，统一走外发写入确认和有界脱敏结果通道。
 */
internal class McpAgentTool(
    val row: McpConnection,
    val contract: McpToolContract,
    override val definition: AgentToolDefinition,
    private val mRepository: McpRepository,
) : AgentTool {
    override val discoveryTerms: List<String> get() = listOf(row.name)

    /**
     * 在使用前复核连接与工具契约。
     *
     * @return 当前工具是否仍可用。
     */
    override suspend fun isEnabled(): Boolean = mRepository.enabled(row, contract)

    /**
     * 在派发前复核远端契约及参数映射。
     *
     * @param context 本次工具运行环境。
     * @param arguments 已经过输入校验的参数。
     * @return 通过复核后待执行的操作。
     */
    override suspend fun prepare(
        context: ToolExecutionContext,
        arguments: JsonObject,
    ): ToolAction {
        // 调用前重新核对工具契约，目录变化后不能沿用旧授权。
        try {
            contract.headerValues(arguments)
        } catch (_: Exception) {
            throw ToolPreparationException(ToolErrorCode.INVALID_TOOL_ARGUMENTS)
        }
        return ToolAction.ExternalWrite(
            destinationHost = row.host,
            parameterSummary = jsonObject(
                "server" to row.name,
                "tool" to contract.name,
                "arguments" to arguments,
            ),
        ) {
            mRepository.call(row, contract, arguments, context)
        }
    }
}
