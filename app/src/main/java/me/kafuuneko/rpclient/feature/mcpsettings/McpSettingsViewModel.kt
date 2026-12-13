package me.kafuuneko.rpclient.feature.mcpsettings

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsDialogState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsPageState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsViewEvent
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpUiError
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpErrorCode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpException
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpSecretEditMode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSaveInput
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * MCP 服务器管理页 ViewModel（状态持有者与业务调度器）。
 * - 统一管理服务器列表、详情浏览（概览/工具/提示词/资源）及新增编辑流转。
 * - 通过 [McpRepository] 执行脱敏配置读写与目录刷新，错误统一映射为本地化资源。
 * - 页面返回或离开时按优先级关闭弹窗、中止在途网络请求或回退至上一视图。
 */
class McpSettingsViewModel :
    CoreViewModelWithEvent<McpSettingsUiIntent, McpSettingsUiState>(
        initStatus = McpSettingsUiState.None,
    ),
    KoinComponent {

    private val mMcpRepository by inject<McpRepository>()
    private var mActionJob: Job? = null

    private val mLocalNetworkPermissionStore by inject<LocalNetworkPermissionStore>()

    /**
     * 同步工具服务器需要的系统授权，保留当前表单及后台任务。
     * @param intent 宿主查询到的权限说明标记。
     */
    @UiIntentObserver(McpSettingsUiIntent.LocalNetworkPermissionChanged::class)
    private suspend fun onLocalNetworkPermissionChanged(intent: McpSettingsUiIntent.LocalNetworkPermissionChanged) {
        val access = mLocalNetworkPermissionStore.sync(intent.showRationale)
        val state = getOrNull<McpSettingsUiState.Normal>() ?: return
        state.copy(localNetworkAccess = access).setup()
    }

    /**
     * 仅在仍有待授权的连接时发出系统操作。
     * @param intent 用户选择的授权入口。
     */
    @UiIntentObserver(McpSettingsUiIntent.AllowLocalNetwork::class)
    private fun onAllowLocalNetwork(intent: McpSettingsUiIntent.AllowLocalNetwork) {
        val state = getOrNull<McpSettingsUiState.Normal>() ?: return
        val banner = state.localNetworkBanner as? LocalNetworkBannerState.Visible ?: return
        McpSettingsViewEvent.RequestLocalNetworkAccess(intent.openSettings || banner.openSettings)
            .tryEmit()
    }

    /** 首次进入管理页时加载已保存的 MCP 服务器列表，不触发任何网络请求。 */
    @UiIntentObserver(McpSettingsUiIntent.Init::class)
    private fun onInit() {
        if (!isStateOf<McpSettingsUiState.None>()) return
        McpSettingsUiState.Normal(busy = true).setup()
        mActionJob = viewModelScope.launch {
            try {
                val servers = mMcpRepository.summaries()
                getOrNull<McpSettingsUiState.Normal>()?.copy(servers = servers, busy = false)
                    ?.setup()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                getOrNull<McpSettingsUiState.Normal>()?.copy(busy = false)?.setup()
            }
        }
    }

    /**
     * 处理返回行为：优先取消正在执行的网络任务，其次关闭弹窗或退出编辑/详情子页，最终结束 Activity。
     */
    @UiIntentObserver(McpSettingsUiIntent.Back::class)
    private suspend fun onBack() {
        // 优先处理在途操作和弹窗，避免返回时销毁尚需恢复的父页面。
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) {
            mActionJob?.cancel()
            return
        }
        if (uiState.dialog != McpSettingsDialogState.None) {
            uiState.copy(dialog = McpSettingsDialogState.None).setup()
            return
        }
        when (val page = uiState.page) {
            McpSettingsPageState.ServerList -> {
                McpSettingsUiState.Finished(previous = uiState).setup()
            }

            is McpSettingsPageState.Detail -> {
                uiState.copy(page = McpSettingsPageState.ServerList).setup()
            }

            is McpSettingsPageState.Editor -> {
                val targetDetailId = page.returnToDetailId
                if (targetDetailId != null) {
                    val detail = mMcpRepository.detail(targetDetailId)
                    if (detail != null) {
                        uiState.copy(page = McpSettingsPageState.Detail(detail = detail)).setup()
                        return
                    }
                }
                uiState.copy(page = McpSettingsPageState.ServerList).setup()
            }
        }
    }

    /** 关闭当前显示的业务确认弹窗。 */
    @UiIntentObserver(McpSettingsUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        uiState.copy(dialog = McpSettingsDialogState.None).setup()
    }

    /**
     * 打开指定 MCP 服务器详情页并读取本机缓存的指令、能力、工具、提示词与资源。
     *
     * @param intent 要查看本地目录的服务器标识。
     */
    @UiIntentObserver(McpSettingsUiIntent.OpenServerDetail::class)
    private fun onOpenServerDetail(intent: McpSettingsUiIntent.OpenServerDetail) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        launchAction {
            val detail = mMcpRepository.detail(intent.serverId)
            val current = getOrNull<McpSettingsUiState.Normal>() ?: return@launchAction
            if (detail != null) {
                current.copy(page = McpSettingsPageState.Detail(detail = detail)).setup()
            } else {
                current.copy(servers = mMcpRepository.summaries()).setup()
            }
        }
    }

    /**
     * 切换详情页当前选中的分段标签。
     *
     * @param intent 用户选择的服务器详情分区。
     */
    @UiIntentObserver(McpSettingsUiIntent.SelectDetailTab::class)
    private fun onSelectDetailTab(intent: McpSettingsUiIntent.SelectDetailTab) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        val detailPage = uiState.page as? McpSettingsPageState.Detail ?: return
        if (detailPage.selectedTab == intent.tab) return
        uiState.copy(page = detailPage.copy(selectedTab = intent.tab)).setup()
    }

    /**
     * 展开或折叠详情页单个工具的参数列表与原始 Schema 预览。
     *
     * @param intent 要展开或收起的工具标识。
     */
    @UiIntentObserver(McpSettingsUiIntent.ToggleToolExpanded::class)
    private fun onToggleToolExpanded(intent: McpSettingsUiIntent.ToggleToolExpanded) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        val detailPage = uiState.page as? McpSettingsPageState.Detail ?: return
        val updated = if (intent.toolName in detailPage.expandedToolNames) {
            detailPage.expandedToolNames - intent.toolName
        } else {
            detailPage.expandedToolNames + intent.toolName
        }
        uiState.copy(page = detailPage.copy(expandedToolNames = updated)).setup()
    }

    /** 进入新增 MCP 服务器全屏表单。 */
    @UiIntentObserver(McpSettingsUiIntent.CreateServer::class)
    private fun onCreateServer() {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        uiState.copy(
            page = McpSettingsPageState.Editor(
                returnToDetailId = null,
                existingId = null,
            ),
        ).setup()
    }

    /**
     * 读取非敏感元数据并进入编辑 MCP 服务器表单，密钥和请求头值不进入 UiState。
     *
     * @param intent 要读取编辑元数据的连接标识。
     */
    @UiIntentObserver(McpSettingsUiIntent.EditServer::class)
    private fun onEditServer(intent: McpSettingsUiIntent.EditServer) {
        // 编辑器只取凭据存在性及请求头名称，原值留在本机密文中。
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        val returnToDetailId = (uiState.page as? McpSettingsPageState.Detail)?.detail?.summary?.id
        launchAction {
            val meta = mMcpRepository.editorMeta(intent.serverId) ?: return@launchAction
            val current = getOrNull<McpSettingsUiState.Normal>() ?: return@launchAction
            current.copy(
                page = McpSettingsPageState.Editor(
                    returnToDetailId = returnToDetailId,
                    existingId = meta.id,
                    name = meta.name,
                    url = meta.url,
                    transport = meta.transport,
                    allowLocal = meta.allowLocal,
                    hasExistingBearer = meta.hasBearer,
                    bearerMode = if (meta.hasBearer) {
                        McpSecretEditMode.KeepExisting
                    } else {
                        McpSecretEditMode.Replace
                    },
                    existingHeaderNames = meta.headerNames,
                    headersMode = if (meta.headerNames.isNotEmpty()) {
                        McpSecretEditMode.KeepExisting
                    } else {
                        McpSecretEditMode.Replace
                    },
                ),
            ).setup()
        }
    }

    /**
     * 更新编辑表单中的服务器名称草稿并清除旧校验错误。
     *
     * @param intent 用户输入的服务器显示名称。
     */
    @UiIntentObserver(McpSettingsUiIntent.ChangeEditorName::class)
    private fun onChangeEditorName(intent: McpSettingsUiIntent.ChangeEditorName) {
        updateEditor { editor -> editor.copy(name = intent.value, validationError = null) }
    }

    /**
     * 更新编辑表单中的服务器地址草稿并清除旧校验错误。
     *
     * @param intent 用户输入的服务器地址。
     */
    @UiIntentObserver(McpSettingsUiIntent.ChangeEditorUrl::class)
    private fun onChangeEditorUrl(intent: McpSettingsUiIntent.ChangeEditorUrl) {
        updateEditor { editor -> editor.copy(url = intent.value, validationError = null) }
    }

    /**
     * 切换编辑表单中的传输方式（Streamable HTTP / 旧版 SSE）。
     *
     * @param intent 本连接使用的 MCP 传输方式。
     */
    @UiIntentObserver(McpSettingsUiIntent.SelectEditorTransport::class)
    private fun onSelectEditorTransport(intent: McpSettingsUiIntent.SelectEditorTransport) {
        updateEditor { editor ->
            editor.copy(transport = intent.transport, validationError = null)
        }
    }

    /**
     * 切换编辑表单中的局域网与本机地址访问开关。
     *
     * @param intent 是否允许该服务器访问局域网地址。
     */
    @UiIntentObserver(McpSettingsUiIntent.ToggleEditorAllowLocal::class)
    private fun onToggleEditorAllowLocal(intent: McpSettingsUiIntent.ToggleEditorAllowLocal) {
        updateEditor { editor ->
            editor.copy(allowLocal = intent.enabled, validationError = null)
        }
    }

    /** 切换已有 API 密钥为替换模式，允许输入新密钥覆盖原值。 */
    @UiIntentObserver(McpSettingsUiIntent.StartReplaceBearer::class)
    private fun onStartReplaceBearer() {
        updateEditor { editor ->
            editor.copy(bearerMode = McpSecretEditMode.Replace, validationError = null)
        }
    }

    /** 标记保存时清除已有的 API 密钥。 */
    @UiIntentObserver(McpSettingsUiIntent.ClearBearer::class)
    private fun onClearBearer() {
        updateEditor { editor ->
            editor.copy(bearerMode = McpSecretEditMode.Clear, validationError = null)
        }
    }

    /** 撤销 API 密钥的替换或清除操作，恢复保持原有密钥。 */
    @UiIntentObserver(McpSettingsUiIntent.KeepExistingBearer::class)
    private fun onKeepExistingBearer() {
        updateEditor { editor ->
            editor.copy(bearerMode = McpSecretEditMode.KeepExisting, validationError = null)
        }
    }

    /** 切换已有自定义请求头为替换模式，显示结构化键值编辑行。 */
    @UiIntentObserver(McpSettingsUiIntent.StartReplaceHeaders::class)
    private fun onStartReplaceHeaders() {
        updateEditor { editor ->
            editor.copy(headersMode = McpSecretEditMode.Replace, validationError = null)
        }
    }

    /** 标记保存时清除已有的自定义请求头。 */
    @UiIntentObserver(McpSettingsUiIntent.ClearHeaders::class)
    private fun onClearHeaders() {
        updateEditor { editor ->
            editor.copy(headersMode = McpSecretEditMode.Clear, validationError = null)
        }
    }

    /** 撤销自定义请求头的替换或清除操作，恢复保持原有请求头。 */
    @UiIntentObserver(McpSettingsUiIntent.KeepExistingHeaders::class)
    private fun onKeepExistingHeaders() {
        updateEditor { editor ->
            editor.copy(headersMode = McpSecretEditMode.KeepExisting, validationError = null)
        }
    }

    /**
     * 校验并保存 MCP 服务器配置；保存过程不隐式发起网络请求。
     * - 校验失败时保留表单内容并就地展示具体本地化错误。
     * - 从详情页进入编辑保存后返回刷新后的详情页，从列表新建后返回列表页。
     *
     * @param intent 包含瞬态输入的密钥与自定义请求头映射的保存意图。
     */
    @UiIntentObserver(McpSettingsUiIntent.SaveEditor::class)
    private fun onSaveEditor(intent: McpSettingsUiIntent.SaveEditor) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        val editor = uiState.page as? McpSettingsPageState.Editor ?: return
        if (uiState.busy) return

        // 编辑已有密钥且留空时自动退回保持原密钥，避免误清空已保存凭据。
        val effectiveBearerMode = if (
            editor.hasExistingBearer &&
            editor.bearerMode == McpSecretEditMode.Replace &&
            intent.bearerValue.isBlank()
        ) {
            McpSecretEditMode.KeepExisting
        } else {
            editor.bearerMode
        }
        val input = McpServerSaveInput(
            existingId = editor.existingId,
            name = editor.name,
            url = editor.url,
            transport = editor.transport,
            allowLocal = editor.allowLocal,
            bearerMode = effectiveBearerMode,
            bearerValue = intent.bearerValue,
            headersMode = editor.headersMode,
            customHeaders = intent.customHeaders,
        )

        launchAction(
            onError = { error ->
                val mapped = mapError(error)
                updateEditor { currentEditor -> currentEditor.copy(validationError = mapped) }
            },
        ) {
            val savedId = mMcpRepository.saveServer(input)
            val updatedServers = mMcpRepository.summaries()
            val current = getOrNull<McpSettingsUiState.Normal>() ?: return@launchAction
            val nextPage = if (editor.returnToDetailId != null) {
                mMcpRepository.detail(savedId)?.let { detail ->
                    McpSettingsPageState.Detail(detail = detail)
                } ?: McpSettingsPageState.ServerList
            } else {
                McpSettingsPageState.ServerList
            }
            current.copy(servers = updatedServers, page = nextPage).setup()
        }
    }

    /**
     * 手动连接并刷新指定 MCP 服务器的元信息、能力与目录。
     * - 详情页刷新失败时同步在页面内展示结构化错误卡片，列表页失败时弹出分类 Toast。
     *
     * @param intent 指向目标服务器 ID 的刷新意图。
     */
    @UiIntentObserver(McpSettingsUiIntent.RefreshServer::class)
    private fun onRefreshServer(intent: McpSettingsUiIntent.RefreshServer) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return

        // 清除当前详情页的旧错误提示并标记正在刷新的服务器 ID。
        val clearedPage = (uiState.page as? McpSettingsPageState.Detail)
            ?.takeIf { it.detail.summary.id == intent.serverId }
            ?.copy(lastError = null)
            ?: uiState.page
        uiState.copy(page = clearedPage).setup()

        launchAction(
            refreshingServerId = intent.serverId,
            onError = { error ->
                val mapped = mapError(error)
                val current = getOrNull<McpSettingsUiState.Normal>()
                val detailPage = current?.page as? McpSettingsPageState.Detail
                if (detailPage != null && detailPage.detail.summary.id == intent.serverId) {
                    current.copy(page = detailPage.copy(lastError = mapped)).setup()
                } else {
                    emitErrorToast(mapped)
                }
            },
        ) {
            mMcpRepository.refreshById(intent.serverId)
            syncCurrentState(targetDetailId = intent.serverId)
        }
    }

    /**
     * 核准已启用 MCP 服务器当前本机快照中的全部兼容工具定义，不触发网络请求。
     *
     * @param intent 指向目标服务器 ID 的核准意图。
     */
    @UiIntentObserver(McpSettingsUiIntent.ApproveServerCatalog::class)
    private fun onApproveServerCatalog(intent: McpSettingsUiIntent.ApproveServerCatalog) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        launchAction(
            onError = { error -> emitErrorToast(mapError(error)) },
        ) {
            mMcpRepository.approveCatalogById(intent.serverId)
            syncCurrentState(targetDetailId = intent.serverId)
            AppViewEvent.PopupToastMessageByResId(R.string.mcp_catalog_approved).tryEmit()
        }
    }

    /**
     * 开启或停用指定 MCP 服务器；尚未刷新目录时给出明确提示而不隐式联网。
     *
     * @param intent 包含目标服务器 ID 与目标开关状态的意图。
     */
    @UiIntentObserver(McpSettingsUiIntent.ToggleServerEnabled::class)
    private fun onToggleServerEnabled(intent: McpSettingsUiIntent.ToggleServerEnabled) {
        // 未刷新目录的服务器不能直接启用，先引导用户完成连接验证。
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        val target = uiState.servers.firstOrNull { it.id == intent.serverId }
        if (intent.enabled && target != null && !target.canEnable) {
            val resId = if (!target.hasCredential) {
                R.string.mcp_reconfigure_detail_hint
            } else {
                R.string.mcp_enable_requires_refresh
            }
            AppViewEvent.PopupToastMessageByResId(resId).tryEmit()
            return
        }
        launchAction(
            onError = { error -> emitErrorToast(mapError(error)) },
        ) {
            mMcpRepository.setEnabled(intent.serverId, intent.enabled)
            syncCurrentState(targetDetailId = intent.serverId)
        }
    }

    /**
     * 显示删除指定 MCP 服务器的危险确认弹窗。
     *
     * @param intent 待删除服务器的标识。
     */
    @UiIntentObserver(McpSettingsUiIntent.ShowDeleteDialog::class)
    private fun onShowDeleteDialog(intent: McpSettingsUiIntent.ShowDeleteDialog) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (uiState.busy) return
        uiState.copy(
            dialog = McpSettingsDialogState.DeleteServer(
                serverId = intent.serverId,
                serverName = intent.serverName,
            ),
        ).setup()
    }

    /** 确认后删除服务器记录、加密凭据及本机快照，并回到列表视图。 */
    @UiIntentObserver(McpSettingsUiIntent.ConfirmDeleteServer::class)
    private fun onConfirmDeleteServer() {
        // 删除后重新读取目录，防止详情页继续指向已释放的连接。
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        val dialog = uiState.dialog as? McpSettingsDialogState.DeleteServer ?: return
        if (uiState.busy) return
        launchAction(
            onError = { error -> emitErrorToast(mapError(error)) },
        ) {
            mMcpRepository.deleteById(dialog.serverId)
            val updatedServers = mMcpRepository.summaries()
            val current = getOrNull<McpSettingsUiState.Normal>() ?: return@launchAction
            val nextPage = when (val page = current.page) {
                is McpSettingsPageState.Detail -> {
                    if (page.detail.summary.id == dialog.serverId) {
                        McpSettingsPageState.ServerList
                    } else {
                        page
                    }
                }

                else -> current.page
            }
            current.copy(
                servers = updatedServers,
                page = nextPage,
                dialog = McpSettingsDialogState.None,
            ).setup()
        }
    }

    private fun updateEditor(transform: (McpSettingsPageState.Editor) -> McpSettingsPageState.Editor) {
        val uiState = getOrNull<McpSettingsUiState.Normal>() ?: return
        val editor = uiState.page as? McpSettingsPageState.Editor ?: return
        uiState.copy(page = transform(editor)).setup()
    }

    private suspend fun syncCurrentState(targetDetailId: String) {
        // 用同一轮查询更新列表与详情，已删除的服务器回退到列表。
        val servers = mMcpRepository.summaries()
        val current = getOrNull<McpSettingsUiState.Normal>() ?: return
        val nextPage = when (val page = current.page) {
            is McpSettingsPageState.Detail -> {
                if (page.detail.summary.id == targetDetailId) {
                    val refreshed = mMcpRepository.detail(targetDetailId)
                    if (refreshed != null) {
                        page.copy(detail = refreshed, lastError = null)
                    } else {
                        McpSettingsPageState.ServerList
                    }
                } else {
                    page
                }
            }

            else -> page
        }
        current.copy(servers = servers, page = nextPage).setup()
    }

    private fun launchAction(
        refreshingServerId: String? = null,
        onError: (Exception) -> Unit = { error -> emitErrorToast(mapError(error)) },
        block: suspend () -> Unit,
    ) {
        // 串行处理管理操作，返回键只取消当前页面仍持有的任务。
        val initial = getOrNull<McpSettingsUiState.Normal>() ?: return
        if (initial.busy) return
        initial.copy(busy = true, refreshingServerId = refreshingServerId).setup()
        mActionJob = viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onError(error)
            } finally {
                getOrNull<McpSettingsUiState.Normal>()
                    ?.copy(busy = false, refreshingServerId = null)
                    ?.setup()
            }
        }
    }

    private fun mapError(error: Exception): McpUiError {
        // 按稳定错误类别映射提示，仅向界面传递允许展示的状态码。
        if (error is McpException) {
            return when (error.code) {
                McpErrorCode.InvalidName -> McpUiError(R.string.mcp_error_invalid_name)
                McpErrorCode.InvalidUrl -> McpUiError(R.string.mcp_error_invalid_url)
                McpErrorCode.HttpsRequired -> McpUiError(R.string.mcp_error_https_required)
                McpErrorCode.OriginChanged -> McpUiError(R.string.tool_settings_error_origin_changed)
                McpErrorCode.InvalidHeaders -> McpUiError(R.string.mcp_error_invalid_headers)
                McpErrorCode.EmptyHeaderReplacement -> McpUiError(R.string.mcp_error_empty_header_replacement)
                McpErrorCode.AddressBlocked -> McpUiError(R.string.mcp_error_address_blocked)
                McpErrorCode.AuthFailed -> McpUiError(R.string.tool_settings_test_auth_failed)
                McpErrorCode.HttpError -> McpUiError(
                    messageRes = R.string.mcp_error_http_status,
                    httpStatus = error.httpStatus,
                )

                McpErrorCode.Timeout -> McpUiError(R.string.tool_settings_test_timeout)
                McpErrorCode.NetworkError -> McpUiError(R.string.mcp_error_network)
                McpErrorCode.ProtocolError -> McpUiError(R.string.mcp_error_protocol)
                McpErrorCode.CatalogLimitExceeded -> McpUiError(R.string.mcp_error_catalog_limit)
                McpErrorCode.ConnectionMissing -> McpUiError(R.string.mcp_refresh_failed)
            }
        }
        return McpUiError(R.string.mcp_refresh_failed)
    }

    private fun emitErrorToast(error: McpUiError) {
        if (error.httpStatus != null) {
            McpSettingsViewEvent.ShowFormattedToast(error.messageRes, error.httpStatus).tryEmit()
        } else {
            AppViewEvent.PopupToastMessageByResId(error.messageRes).tryEmit()
        }
    }
}
