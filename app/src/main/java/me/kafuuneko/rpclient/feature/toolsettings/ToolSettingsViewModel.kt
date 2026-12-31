package me.kafuuneko.rpclient.feature.toolsettings

import androidx.annotation.StringRes
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonObject
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agentpolicy.AgentPolicyActivity
import me.kafuuneko.rpclient.feature.toolsettings.presentation.AgentPolicyItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlFieldDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpBindingDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.KeyValueDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolCodeEditorTarget
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsContentState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsTab
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsViewEvent
import me.kafuuneko.rpclient.libs.agent.connection.DefaultSearchToolPresets
import me.kafuuneko.rpclient.libs.agent.connection.HttpAgentTools
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolKind
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolResultCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolAuthMode
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigTransferRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolHttpMethod
import me.kafuuneko.rpclient.libs.agent.connection.ToolNetworkPolicy
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolResult
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 工具配置页状态持有者与业务控制器。
 * - 管理 HTTP 连接、HTTP 工具、内置工具覆写、真实测试和 JSON 便携包导入导出。
 * - 密钥仅经一次性保存意图写入 Keystore，不进入页面状态树，复制连接时主动剥离旧凭据引用。
 * - 工具测试使用独立可取消任务，返回键或关闭弹窗会立即中止测试请求而非锁死页面。
 */
class ToolSettingsViewModel :
    CoreViewModelWithEvent<ToolSettingsUiIntent, ToolSettingsUiState>(ToolSettingsUiState.None),
    KoinComponent {
    private val mConfigurations by inject<ToolConfigRepository>()
    private val mRuns by inject<AgentRunRepository>()
    private val mCredentials by inject<ToolCredentialRepository>()
    private val mTools by inject<HttpAgentTools>()
    private val mMcp by inject<McpRepository>()
    private val mEditor by inject<ToolSettingsEditor>()
    private val mTransfer by inject<ToolConfigTransferRepository>()
    private var mPendingExport: String? = null
    private var mTestJob: Job? = null

    private val mLocalNetworkPermissionStore by inject<LocalNetworkPermissionStore>()

    /**
     * 同步工具服务器需要的系统授权，保留当前表单及后台任务。
     * @param intent 宿主查询到的权限说明标记。
     */
    @UiIntentObserver(ToolSettingsUiIntent.LocalNetworkPermissionChanged::class)
    private suspend fun onLocalNetworkPermissionChanged(intent: ToolSettingsUiIntent.LocalNetworkPermissionChanged) {
        val access = mLocalNetworkPermissionStore.sync(intent.showRationale)
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        state.copy(localNetworkAccess = access).setup()
    }

    /**
     * 仅在仍有待授权的连接时发出系统操作。
     * @param intent 用户选择的授权入口。
     */
    @UiIntentObserver(ToolSettingsUiIntent.AllowLocalNetwork::class)
    private fun onAllowLocalNetwork(intent: ToolSettingsUiIntent.AllowLocalNetwork) {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val banner = state.localNetworkAction as? LocalNetworkBannerState.Visible ?: return
        ToolSettingsViewEvent.RequestLocalNetworkAccess(intent.openSettings || banner.openSettings)
            .tryEmit()
    }

    /**
     * 首次进入加载配置快照，屏幕旋转复用已有 ViewModel 状态。
     *
     * @param intent 是否直接打开策略分区。
     */
    @UiIntentObserver(ToolSettingsUiIntent.Init::class)
    private fun onInit(intent: ToolSettingsUiIntent.Init) {
        if (!isStateOf<ToolSettingsUiState.None>()) return
        ToolSettingsUiState.Normal(content = ToolSettingsContentState(tab = if (intent.openPolicy) ToolSettingsTab.Policy else ToolSettingsTab.Tools))
            .setup()
        perform { reload() }
    }

    /** 处理返回：优先关闭子代码编辑器或中止测试并关闭弹窗，顶层返回结束页面。 */
    @UiIntentObserver(ToolSettingsUiIntent.Back::class)
    private fun onBack() {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val dialog = state.dialog
        // 逐层退出嵌套子代码编辑器与运行中测试弹窗，确保网络请求立即取消。
        if (dialog is ToolSettingsDialogState.ToolEditor && dialog.activeCodeEditor != null) {
            state.copy(dialog = dialog.copy(activeCodeEditor = null)).setup()
            return
        }
        if (dialog is ToolSettingsDialogState.Test) {
            if (dialog.running && dialog.isWrite) return onCancelTest()
            cancelRunningTest()
            state.copy(dialog = dialog.draft ?: ToolSettingsDialogState.None).setup()
            return
        }
        // 持久化 IO 忙碌期间拦截普通返回，否则关闭弹窗或进入结束过渡态。
        if (state.busy) return
        if (dialog != ToolSettingsDialogState.None) {
            state.copy(dialog = ToolSettingsDialogState.None).setup()
        } else {
            ToolSettingsUiState.Finished(state).setup()
        }
    }

    /**
     * 切换管理分区。
     *
     * @param intent 本次切换到的设置分区。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SelectTab::class)
    private fun onSelectTab(intent: ToolSettingsUiIntent.SelectTab) {
        val state = ready() ?: return
        state.copy(content = state.content.copy(tab = intent.tab)).setup()
    }

    /** 从详情页或其他页面返回后，仅按当前分区按需刷新策略或内置工具估算。 */
    @UiIntentObserver(ToolSettingsUiIntent.Resume::class)
    private fun onResume() {
        when (ready()?.content?.tab) {
            ToolSettingsTab.Policy -> perform { reloadPolicies() }
            ToolSettingsTab.Builtins -> perform { reloadBuiltinUsage() }
            else -> Unit
        }
    }

    /** 用内置默认值打开新建草稿。 */
    @UiIntentObserver(ToolSettingsUiIntent.CreatePolicy::class)
    private fun onCreatePolicy() = openPolicy(id = AgentPolicy.BUILTIN_ID, createCopy = true)

    /**
     * 查看或编辑指定策略。
     *
     * @param intent 要查看的策略标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.OpenPolicy::class)
    private fun onOpenPolicy(intent: ToolSettingsUiIntent.OpenPolicy) =
        openPolicy(id = intent.id, createCopy = false)

    /**
     * 使用所选策略初始化新草稿。
     *
     * @param intent 创建副本时使用的来源策略。
     */
    @UiIntentObserver(ToolSettingsUiIntent.CopyPolicy::class)
    private fun onCopyPolicy(intent: ToolSettingsUiIntent.CopyPolicy) =
        openPolicy(id = intent.id, createCopy = true)

    /**
     * 切换应用正在使用的策略。
     *
     * @param intent 希望后续运行采用的策略。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ActivatePolicy::class)
    private fun onActivatePolicy(intent: ToolSettingsUiIntent.ActivatePolicy) = perform {
        withContext(Dispatchers.IO) { mRuns.activatePolicy(intent.id) }
        reloadPolicies()
    }

    /**
     * 确认对话框始终绑定发起删除时的策略。
     *
     * @param intent 待确认删除的自定义策略。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ShowDeletePolicy::class)
    private fun onShowDeletePolicy(intent: ToolSettingsUiIntent.ShowDeletePolicy) {
        val state = ready() ?: return
        val item =
            state.content.policies.firstOrNull { it.id == intent.id && !it.builtin } ?: return
        state.copy(dialog = ToolSettingsDialogState.DeletePolicy(item)).setup()
    }

    /** 通过宿主打开独立详情页，交接源策略 ID 及编辑模式。 */
    private fun openPolicy(id: Long, createCopy: Boolean) {
        if (ready()?.content?.tab != ToolSettingsTab.Policy) return
        AppViewEvent.StartActivity(
            activity = AgentPolicyActivity::class.java,
            extras = AgentPolicyActivity.extras(id = id, createCopy = createCopy),
        ).tryEmit()
    }

    /** 打开空白 HTTP 连接新建表单。 */
    @UiIntentObserver(ToolSettingsUiIntent.CreateConnection::class)
    private fun onCreateConnection() {
        val state = ready() ?: return
        val draft = ToolSettingsDialogState.ConnectionEditor(
            id = UUID.randomUUID().toString(),
            mode = ToolSettingsEditorMode.Create,
        )
        state.copy(dialog = draft).setup()
    }

    /**
     * 打开已有连接的结构化编辑表单。
     *
     * @param intent 需要编辑的连接标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.EditConnection::class)
    private fun onEditConnection(intent: ToolSettingsUiIntent.EditConnection) = perform {
        val source = mConfigurations.connection(intent.id) ?: return@perform
        val editor =
            mEditor.buildConnectionEditor(value = source, mode = ToolSettingsEditorMode.Edit)
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = editor)?.setup()
    }

    /**
     * 复制连接并清空原凭据引用，避免新目标主机意外继承旧站点密钥。
     *
     * @param intent 作为新草稿来源的连接标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.CopyConnection::class)
    private fun onCopyConnection(intent: ToolSettingsUiIntent.CopyConnection) = perform {
        val source = mConfigurations.connection(intent.id) ?: return@perform
        val copied =
            mEditor.buildConnectionEditor(value = source, mode = ToolSettingsEditorMode.Copy).copy(
                id = UUID.randomUUID().toString(),
                name = "${source.name} (2)",
                credentialRef = null,
                hasCredential = false,
            )
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = copied)?.setup()
    }

    /**
     * 立即切换连接全局启停状态。
     *
     * @param intent 连接标识及全局启用状态。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ToggleConnectionEnabled::class)
    private fun onToggleConnectionEnabled(intent: ToolSettingsUiIntent.ToggleConnectionEnabled) =
        perform {
            val connection = mConfigurations.connection(intent.id) ?: return@perform
            mConfigurations.save(connection.copy(enabled = intent.enabled))
            reload()
        }

    /**
     * 打开连接删除确认框，同时提示受影响的绑定工具数量。
     *
     * @param intent 将要解除工具绑定的连接标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ShowDeleteConnection::class)
    private fun onShowDeleteConnection(intent: ToolSettingsUiIntent.ShowDeleteConnection) {
        val state = ready() ?: return
        val item = state.content.connections.firstOrNull { it.id == intent.id } ?: return
        state.copy(
            dialog = ToolSettingsDialogState.Delete(
                id = item.id,
                name = item.name,
                tab = ToolSettingsTab.Connections,
                affectedToolCount = item.boundToolCount,
            ),
        ).setup()
    }

    /**
     * 打开连接加密凭据管理弹窗。
     *
     * @param intent 要管理加密凭据的连接。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ShowCredentialDialog::class)
    private fun onShowCredentialDialog(intent: ToolSettingsUiIntent.ShowCredentialDialog) {
        val state = ready() ?: return
        val item = state.content.connections.firstOrNull { it.id == intent.connectionId } ?: return
        state.copy(
            dialog = ToolSettingsDialogState.Credential(
                connectionId = item.id,
                connectionName = item.name,
                authMode = item.authMode,
                authHeader = item.authHeader,
                hasExisting = item.hasCredential,
            ),
        ).setup()
    }

    /**
     * 加密保存凭据并绑定至连接；无认证模式自动切为 Bearer，并清理未被引用的旧密文。
     *
     * @param intent 仅随本次保存传递的凭据正文。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SaveCredential::class)
    private fun onSaveCredential(intent: ToolSettingsUiIntent.SaveCredential) = perform(
        onError = ::showDialogError,
    ) {
        val dialog = getOrNull<ToolSettingsUiState.Normal>()?.dialog
            as? ToolSettingsDialogState.Credential ?: return@perform
        val connection = mConfigurations.connection(dialog.connectionId) ?: return@perform
        val config = HttpToolConfigCodec.connection(connection.configJson)
        // 先写入新密文再更新连接引用，写库失败时立即回滚新建密文文件。
        val reference = mCredentials.save(intent.secret)
        try {
            val nextAuthMode =
                config.authMode.takeUnless { it == ToolAuthMode.None } ?: ToolAuthMode.Bearer
            val nextAuthHeader = config.authHeader.ifBlank {
                defaultAuthFieldName(nextAuthMode)
            }
            mConfigurations.save(
                value = connection.copy(
                    configJson = HttpToolConfigCodec.encode(
                        value = config.copy(
                            credentialRef = reference,
                            authMode = nextAuthMode,
                            authHeader = nextAuthHeader,
                        ),
                    ),
                ),
            )
        } catch (error: Exception) {
            mCredentials.delete(reference)
            throw error
        }
        pruneUnusedCredentials()
        closeDialog()
        reload()
        AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_credential_saved).tryEmit()
    }

    /** 解绑当前连接的凭据并清理本机孤立密文文件。 */
    @UiIntentObserver(ToolSettingsUiIntent.ClearCredential::class)
    private fun onClearCredential() = perform(onError = ::showDialogError) {
        // 先清空数据库中的凭据引用，再回收未被任何连接引用的本地密文。
        val dialog = getOrNull<ToolSettingsUiState.Normal>()?.dialog
            as? ToolSettingsDialogState.Credential ?: return@perform
        val connection = mConfigurations.connection(dialog.connectionId) ?: return@perform
        val config = HttpToolConfigCodec.connection(connection.configJson)
        mConfigurations.save(
            value = connection.copy(
                configJson = HttpToolConfigCodec.encode(config.copy(credentialRef = null)),
            ),
        )
        pruneUnusedCredentials()
        closeDialog()
        reload()
        AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_credential_cleared).tryEmit()
    }

    /**
     * 更新连接名称草稿。
     *
     * @param intent 当前连接的显示名称。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeConnectionName::class)
    private fun onChangeConnectionName(intent: ToolSettingsUiIntent.ChangeConnectionName) {
        updateConnectionDraft { it.copy(name = intent.value.take(120), errorRes = null) }
    }

    /**
     * 更新连接目标 URL 草稿。
     *
     * @param intent 尚待校验的 HTTP 目标地址。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeConnectionUrl::class)
    private fun onChangeConnectionUrl(intent: ToolSettingsUiIntent.ChangeConnectionUrl) {
        updateConnectionDraft { it.copy(url = intent.value.take(4096), errorRes = null) }
    }

    /**
     * 切换连接 HTTP 方法。
     *
     * @param intent 连接使用的 HTTP 方法。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SelectConnectionMethod::class)
    private fun onSelectConnectionMethod(intent: ToolSettingsUiIntent.SelectConnectionMethod) {
        updateConnectionDraft { it.copy(method = intent.method, errorRes = null) }
    }

    /**
     * 切换连接认证方式，并在认证字段仍为默认值时自动适配建议名称。
     *
     * @param intent 连接使用的认证方式。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SelectConnectionAuthMode::class)
    private fun onSelectConnectionAuthMode(intent: ToolSettingsUiIntent.SelectConnectionAuthMode) {
        updateConnectionDraft { draft ->
            val previousDefaults = setOf("", "Authorization", "X-API-Key", "api_key")
            val nextHeader = if (draft.authHeader in previousDefaults) {
                defaultAuthFieldName(intent.authMode)
            } else {
                draft.authHeader
            }
            draft.copy(authMode = intent.authMode, authHeader = nextHeader, errorRes = null)
        }
    }

    /**
     * 更新连接认证头或 Query 认证参数名。
     *
     * @param intent 用于携带凭据的请求头或查询参数名。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeConnectionAuthHeader::class)
    private fun onChangeConnectionAuthHeader(intent: ToolSettingsUiIntent.ChangeConnectionAuthHeader) {
        updateConnectionDraft { it.copy(authHeader = intent.value.take(100), errorRes = null) }
    }

    /**
     * 更新连接超时时间草稿（秒）。
     *
     * @param intent 用户输入的超时秒数。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeConnectionTimeout::class)
    private fun onChangeConnectionTimeout(intent: ToolSettingsUiIntent.ChangeConnectionTimeout) {
        val digits = intent.value.filter { it.isDigit() }.take(3)
        updateConnectionDraft {
            it.copy(
                timeoutSeconds = digits,
                timeoutEdited = it.timeoutEdited || digits != it.timeoutSeconds,
                errorRes = null
            )
        }
    }

    /**
     * 记录请求头的处置方式，重建后仍能区分未填的替换值和主动清空。
     *
     * @param intent 用户选择的保留、替换或清空模式。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeHeadersMode::class)
    private fun onChangeHeadersMode(intent: ToolSettingsUiIntent.ChangeHeadersMode) {
        updateConnectionDraft { it.copy(headersMode = intent.mode, errorRes = null) }
    }

    /** 追加一条连接静态 Query 参数草稿。 */
    @UiIntentObserver(ToolSettingsUiIntent.AddConnectionQuery::class)
    private fun onAddConnectionQuery() {
        updateConnectionDraft {
            it.copy(
                queryParams = it.queryParams + KeyValueDraft(),
                errorRes = null
            )
        }
    }

    /**
     * 修改指定索引的静态 Query 参数。
     *
     * @param intent 目标行及最新查询参数键值。
     */
    @UiIntentObserver(ToolSettingsUiIntent.UpdateConnectionQuery::class)
    private fun onUpdateConnectionQuery(intent: ToolSettingsUiIntent.UpdateConnectionQuery) {
        updateConnectionDraft { draft ->
            if (intent.index !in draft.queryParams.indices) return@updateConnectionDraft draft
            val updated = draft.queryParams.toMutableList()
            updated[intent.index] =
                KeyValueDraft(key = intent.key.take(128), value = intent.value.take(2048))
            draft.copy(queryParams = updated, errorRes = null)
        }
    }

    /**
     * 删除指定索引的静态 Query 参数。
     *
     * @param intent 需要移除的查询参数行号。
     */
    @UiIntentObserver(ToolSettingsUiIntent.RemoveConnectionQuery::class)
    private fun onRemoveConnectionQuery(intent: ToolSettingsUiIntent.RemoveConnectionQuery) {
        updateConnectionDraft { draft ->
            if (intent.index !in draft.queryParams.indices) return@updateConnectionDraft draft
            draft.copy(
                queryParams = draft.queryParams.filterIndexed { idx, _ -> idx != intent.index },
                errorRes = null,
            )
        }
    }

    /** 仅在草稿中解绑，放弃编辑时原连接和凭据均保持不变。 */
    @UiIntentObserver(ToolSettingsUiIntent.UnbindConnectionCredential::class)
    private fun onUnbindConnectionCredential() {
        updateConnectionDraft {
            it.copy(
                credentialRef = null,
                hasCredential = false,
                errorRes = null
            )
        }
    }

    /**
     * 将临时请求头直接交给编辑器，提交成功后回收解绑的凭据。
     *
     * @param intent 本次提交的临时请求头行，处置方式取自连接草稿。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SaveConnection::class)
    private fun onSaveConnection(intent: ToolSettingsUiIntent.SaveConnection) =
        perform(onError = ::showDialogError) {
            val dialog =
                getOrNull<ToolSettingsUiState.Normal>()?.dialog as? ToolSettingsDialogState.ConnectionEditor
                    ?: return@perform
            withContext(Dispatchers.IO) {
                mEditor.saveConnectionDraft(
                    draft = dialog,
                    headers = intent.headers
                )
            }
            if (dialog.mode == ToolSettingsEditorMode.Edit && dialog.credentialRef == null) pruneUnusedCredentials()
            closeDialog()
            reload()
            AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_saved).tryEmit()
        }

    /** 打开空白自定义 HTTP 工具表单。 */
    @UiIntentObserver(ToolSettingsUiIntent.CreateTool::class)
    private fun onCreateTool() {
        val state = ready() ?: return
        val editor =
            mEditor.buildToolEditor(
                value = mConfigurations.newTool(),
                mode = ToolSettingsEditorMode.Create
            )
        state.copy(dialog = editor).setup()
    }

    /**
     * 打开网页搜索或网页读取模板表单；若默认函数名已存在则自动生成不冲突名称。
     *
     * @param intent 是否从网页读取模板创建工具。
     */
    @UiIntentObserver(ToolSettingsUiIntent.CreateTemplate::class)
    private fun onCreateTemplate(intent: ToolSettingsUiIntent.CreateTemplate) {
        val state = ready() ?: return
        val template = mConfigurations.template(intent.readUrl)
        val existingNames = state.content.tools.mapTo(HashSet()) { it.name }
        val uniqueName = suggestUniqueToolName(base = template.name, existing = existingNames)
        val editor = mEditor.buildToolEditor(
            value = template.copy(name = uniqueName),
            mode = ToolSettingsEditorMode.Create,
        )
        state.copy(dialog = editor).setup()
    }

    /**
     * 从原始预置创建手动搜索草稿，不覆盖用户已编辑的工具，也不重建已删除的连接。
     *
     * @param intent 选作草稿来源的搜索预置。
     */
    @UiIntentObserver(ToolSettingsUiIntent.CreateSearchPreset::class)
    private fun onCreateSearchPreset(intent: ToolSettingsUiIntent.CreateSearchPreset) {
        val state = ready() ?: return
        val source = DefaultSearchToolPresets.all.firstOrNull { it.tool.id == intent.id } ?: return
        val preset = source.tool
        val target = HttpToolConfigCodec.connection(source.connection.configJson)
        // 换址或停用的连接不能自动绑定到新建的模板。
        val connection = state.content.connections.firstOrNull {
            it.id == preset.connectionId && it.url == target.url && it.method == target.method && it.enabled
        }
        val name = suggestUniqueToolName(
            base = preset.name,
            existing = state.content.tools.mapTo(HashSet()) { it.name })
        val copy = preset.copy(
            id = UUID.randomUUID().toString(),
            name = name,
            connectionId = connection?.id
        )
        val editor = mEditor.buildToolEditor(value = copy, mode = ToolSettingsEditorMode.Create)
        state.copy(dialog = editor.copy(searchMode = SearchMode.Manual)).setup()
    }

    /**
     * 打开已有 HTTP 工具的结构化编辑表单。
     *
     * @param intent 要读取的自定义工具标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.EditTool::class)
    private fun onEditTool(intent: ToolSettingsUiIntent.EditTool) = perform {
        val source = mConfigurations.tool(intent.id) ?: return@perform
        val editor = mEditor.buildToolEditor(value = source, mode = ToolSettingsEditorMode.Edit)
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = editor)?.setup()
    }

    /**
     * 复制 HTTP 工具并分配新稳定身份与不冲突函数名。
     *
     * @param intent 用于创建独立副本的工具标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.CopyTool::class)
    private fun onCopyTool(intent: ToolSettingsUiIntent.CopyTool) = perform {
        val source = mConfigurations.tool(intent.id) ?: return@perform
        val existingNames = mConfigurations.tools().mapTo(HashSet()) { it.name }
        val copyName = suggestUniqueToolName(base = source.name, existing = existingNames)
        val copied = mEditor.buildToolEditor(
            value = source.copy(id = UUID.randomUUID().toString(), name = copyName),
            mode = ToolSettingsEditorMode.Copy,
        )
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = copied)?.setup()
    }

    /**
     * 立即切换 HTTP 工具全局启停状态。
     *
     * @param intent 工具标识及新的全局开关。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ToggleToolEnabled::class)
    private fun onToggleToolEnabled(intent: ToolSettingsUiIntent.ToggleToolEnabled) = perform {
        val tool = mConfigurations.tool(intent.id) ?: return@perform
        mConfigurations.save(tool.copy(enabled = intent.enabled))
        reload()
    }

    /**
     * 打开 HTTP 工具删除确认框。
     *
     * @param intent 待确认删除的工具标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ShowDeleteTool::class)
    private fun onShowDeleteTool(intent: ToolSettingsUiIntent.ShowDeleteTool) {
        val state = ready() ?: return
        val item = state.content.tools.firstOrNull { it.id == intent.id } ?: return
        state.copy(
            dialog = ToolSettingsDialogState.Delete(
                id = item.id,
                name = item.name,
                tab = ToolSettingsTab.Tools,
            ),
        ).setup()
    }

    /**
     * 更新 HTTP 工具模型函数名草稿。
     *
     * @param intent 提供给模型的函数名称。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeToolName::class)
    private fun onChangeToolName(intent: ToolSettingsUiIntent.ChangeToolName) {
        updateToolDraft { it.copy(name = intent.value.take(64), errorRes = null) }
    }

    /**
     * 更新 HTTP 工具面向模型的说明草稿。
     *
     * @param intent 工具用途和调用约束的描述文本。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeToolDescription::class)
    private fun onChangeToolDescription(intent: ToolSettingsUiIntent.ChangeToolDescription) {
        updateToolDraft { it.copy(description = intent.value.take(8000), errorRes = null) }
    }

    /**
     * 选择 HTTP 工具绑定的连接。
     *
     * @param intent 工具将绑定的连接标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SelectToolConnection::class)
    private fun onSelectToolConnection(intent: ToolSettingsUiIntent.SelectToolConnection) {
        updateToolDraft {
            val changed = it.connectionId != intent.id && it.searchMode == SearchMode.Automatic
            it.copy(
                connectionId = intent.id, errorRes = null,
                searchMode = if (changed) SearchMode.Manual else it.searchMode
            )
        }
    }

    /**
     * 设置是否向统一搜索入口开放当前工具。
     *
     * @param intent 当前工具的搜索参与方式。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SelectSearchMode::class)
    private fun onSelectSearchMode(intent: ToolSettingsUiIntent.SelectSearchMode) {
        updateToolDraft { it.copy(searchMode = intent.mode, errorRes = null) }
    }

    /**
     * 切换格式只改变当前使用的草稿。
     *
     * @param intent 需要切换到的响应格式。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SelectResponseFormat::class)
    private fun onSelectResponseFormat(intent: ToolSettingsUiIntent.SelectResponseFormat) {
        updateToolDraft { it.copy(format = intent.format, errorRes = null) }
    }

    /**
     * 编辑列表与页面状态标志。
     *
     * @param intent 列表、空状态与验证页的选择器。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeHtmlSelectors::class)
    private fun onChangeHtmlSelectors(intent: ToolSettingsUiIntent.ChangeHtmlSelectors) {
        updateToolDraft {
            val html =
                it.html.copy(item = intent.item, empty = intent.empty, challenge = intent.challenge)
            it.copy(html = html, errorRes = null)
        }
    }

    /** 增加空白提取规则。 */
    @UiIntentObserver(ToolSettingsUiIntent.AddHtmlField::class)
    private fun onAddHtmlField() {
        updateHtmlFields { if (size < 32) add(HtmlFieldDraft()) }
    }

    /**
     * 替换指定位置的字段及其有序转换。
     *
     * @param intent 字段位置和编辑后的提取规则。
     */
    @UiIntentObserver(ToolSettingsUiIntent.UpdateHtmlField::class)
    private fun onUpdateHtmlField(intent: ToolSettingsUiIntent.UpdateHtmlField) {
        updateHtmlFields { if (intent.index in indices) set(intent.index, intent.field) }
    }

    /**
     * 删除字段及所属转换链。
     *
     * @param intent 要移除的字段位置。
     */
    @UiIntentObserver(ToolSettingsUiIntent.RemoveHtmlField::class)
    private fun onRemoveHtmlField(intent: ToolSettingsUiIntent.RemoveHtmlField) {
        updateHtmlFields { if (intent.index in indices) removeAt(intent.index) }
    }

    private fun updateHtmlFields(change: MutableList<HtmlFieldDraft>.() -> Unit) {
        updateToolDraft {
            val fields = it.html.fields.toMutableList().apply(change).toList()
            it.copy(html = it.html.copy(fields = fields), errorRes = null)
        }
    }

    /**
     * 更新响应数据根路径。
     *
     * @param intent 选取响应内容的 JSON 指针。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeToolResponsePath::class)
    private fun onChangeToolResponsePath(intent: ToolSettingsUiIntent.ChangeToolResponsePath) {
        updateToolDraft { it.copy(responsePath = intent.value.take(1024), errorRes = null) }
    }

    /**
     * 更新业务错误判断路径。
     *
     * @param intent 识别远端错误字段的 JSON 指针。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeToolErrorPath::class)
    private fun onChangeToolErrorPath(intent: ToolSettingsUiIntent.ChangeToolErrorPath) {
        updateToolDraft { it.copy(errorPath = intent.value.take(1024), errorRes = null) }
    }

    /**
     * 更新远端下一页游标路径。
     *
     * @param intent 提取远端游标的 JSON 指针。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeToolNextCursorPath::class)
    private fun onChangeToolNextCursorPath(intent: ToolSettingsUiIntent.ChangeToolNextCursorPath) {
        updateToolDraft { it.copy(nextCursorPath = intent.value.take(1024), errorRes = null) }
    }

    /** 追加一条工具参数到请求的映射绑定。 */
    @UiIntentObserver(ToolSettingsUiIntent.AddToolBinding::class)
    private fun onAddToolBinding() {
        updateToolDraft { it.copy(bindings = it.bindings + HttpBindingDraft(), errorRes = null) }
    }

    /**
     * 修改指定索引的参数绑定。
     *
     * @param intent 映射行及参数绑定的最新内容。
     */
    @UiIntentObserver(ToolSettingsUiIntent.UpdateToolBinding::class)
    private fun onUpdateToolBinding(intent: ToolSettingsUiIntent.UpdateToolBinding) {
        updateToolDraft { draft ->
            if (intent.index !in draft.bindings.indices) return@updateToolDraft draft
            val updated = draft.bindings.toMutableList()
            updated[intent.index] = HttpBindingDraft(
                argument = intent.argument.take(256),
                target = intent.target,
                path = intent.path.take(256),
            )
            draft.copy(bindings = updated, errorRes = null)
        }
    }

    /**
     * 删除指定索引的参数绑定。
     *
     * @param intent 需要删除的参数映射行号。
     */
    @UiIntentObserver(ToolSettingsUiIntent.RemoveToolBinding::class)
    private fun onRemoveToolBinding(intent: ToolSettingsUiIntent.RemoveToolBinding) {
        updateToolDraft { draft ->
            if (intent.index !in draft.bindings.indices) return@updateToolDraft draft
            draft.copy(
                bindings = draft.bindings.filterIndexed { idx, _ -> idx != intent.index },
                errorRes = null,
            )
        }
    }

    /** 追加一条响应结果字段投影。 */
    @UiIntentObserver(ToolSettingsUiIntent.AddToolField::class)
    private fun onAddToolField() {
        updateToolDraft { it.copy(fields = it.fields + KeyValueDraft(), errorRes = null) }
    }

    /**
     * 修改指定索引的响应字段投影。
     *
     * @param intent 目标行及响应字段的映射内容。
     */
    @UiIntentObserver(ToolSettingsUiIntent.UpdateToolField::class)
    private fun onUpdateToolField(intent: ToolSettingsUiIntent.UpdateToolField) {
        updateToolDraft { draft ->
            if (intent.index !in draft.fields.indices) return@updateToolDraft draft
            val updated = draft.fields.toMutableList()
            updated[intent.index] =
                KeyValueDraft(key = intent.key.take(128), value = intent.value.take(512))
            draft.copy(fields = updated, errorRes = null)
        }
    }

    /**
     * 删除指定索引的响应字段投影。
     *
     * @param intent 需要移除的响应字段行号。
     */
    @UiIntentObserver(ToolSettingsUiIntent.RemoveToolField::class)
    private fun onRemoveToolField(intent: ToolSettingsUiIntent.RemoveToolField) {
        updateToolDraft { draft ->
            if (intent.index !in draft.fields.indices) return@updateToolDraft draft
            draft.copy(
                fields = draft.fields.filterIndexed { idx, _ -> idx != intent.index },
                errorRes = null,
            )
        }
    }

    /**
     * 在工具表单之上打开独立 JSON 代码编辑器，避免表单内双层滚动冲突。
     *
     * @param intent 要展开编辑的配置字段。
     */
    @UiIntentObserver(ToolSettingsUiIntent.OpenCodeEditor::class)
    private fun onOpenCodeEditor(intent: ToolSettingsUiIntent.OpenCodeEditor) {
        updateToolDraft { it.copy(activeCodeEditor = intent.target, errorRes = null) }
    }

    /**
     * 确认独立 JSON 代码编辑器修改并刷新参数摘要预览。
     *
     * @param intent 编辑目标及本次确认的 JSON 文本。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ApplyCodeEditor::class)
    private fun onApplyCodeEditor(intent: ToolSettingsUiIntent.ApplyCodeEditor) {
        // 截断超长文本并按编辑目标回填对应 JSON 草稿与摘要，同时关闭子编辑器。
        val text = intent.value.take(256 * 1024)
        updateToolDraft { draft ->
            when (intent.target) {
                ToolCodeEditorTarget.Parameters -> draft.copy(
                    parametersJson = text,
                    parameterSummary = summarizeSchema(text),
                    activeCodeEditor = null,
                    errorRes = null,
                )

                ToolCodeEditorTarget.RequestBody -> draft.copy(
                    bodyJson = text,
                    activeCodeEditor = null,
                    errorRes = null,
                )
            }
        }
    }

    /** 关闭独立 JSON 代码编辑器并保留原工具表单草稿。 */
    @UiIntentObserver(ToolSettingsUiIntent.DismissCodeEditor::class)
    private fun onDismissCodeEditor() {
        updateToolDraft { it.copy(activeCodeEditor = null) }
    }

    /**
     * 打开内置工具的结构化覆写编辑器，展示原始说明与真实参数清单。
     *
     * @param intent 要调整显示配置的内置工具。
     */
    @UiIntentObserver(ToolSettingsUiIntent.EditBuiltin::class)
    private fun onEditBuiltin(intent: ToolSettingsUiIntent.EditBuiltin) = perform {
        val editor =
            withContext(Dispatchers.IO) { mEditor.builtin(intent.toolId) } ?: return@perform
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = editor)?.setup()
    }

    /**
     * 恢复单个内置工具的默认说明与默认参数。
     *
     * @param intent 需要恢复默认定义的工具标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ResetBuiltinOverride::class)
    private fun onResetBuiltinOverride(intent: ToolSettingsUiIntent.ResetBuiltinOverride) =
        perform {
            mConfigurations.resetOverride(intent.toolId)
            val state = getOrNull<ToolSettingsUiState.Normal>()
            if (state?.dialog is ToolSettingsDialogState.BuiltinEditor &&
                state.dialog.toolId == intent.toolId
            ) {
                closeDialog()
            }
            reload()
            AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_reset_done).tryEmit()
        }

    /**
     * 仅更新可编辑工具的常驻草稿，发现器由目录自动管理。
     * @param intent 当前工具的常驻开关。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeBuiltinResident::class)
    private fun onChangeBuiltinResident(intent: ToolSettingsUiIntent.ChangeBuiltinResident) {
        updateBuiltinDraft { draft ->
            if (draft.resident == null) draft else draft.copy(
                resident = intent.resident,
                errorRes = null
            )
        }
    }

    /**
     * 批量操作只改变加载偏好，提交后按当前策略重新计量。
     * @param intent 全部常驻、全部按需或恢复内置默认偏好。
     */
    @UiIntentObserver(ToolSettingsUiIntent.SetAllBuiltinResidency::class)
    private fun onSetAllBuiltinResidency(intent: ToolSettingsUiIntent.SetAllBuiltinResidency) {
        val usage = ready()?.content?.builtinUsage
        // 策略关闭发现器或目标状态已生效时跳过无意义事务写入。
        if (usage != null) {
            val noOp = !usage.discoveryEnabled ||
                (intent.resident == true && usage.allResident) ||
                (intent.resident == false && usage.allOnDemand) ||
                (intent.resident == null && usage.isDefaultResidency)
            if (noOp) return
        }
        perform {
            withContext(Dispatchers.IO) { mConfigurations.setBuiltinResidency(intent.resident) }
            reload()
        }
    }

    /**
     * 更新内置工具自定义显示名称草稿。
     *
     * @param intent 本地列表使用的展示名称。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeBuiltinDisplayName::class)
    private fun onChangeBuiltinDisplayName(intent: ToolSettingsUiIntent.ChangeBuiltinDisplayName) {
        updateBuiltinDraft { it.copy(displayName = intent.value.take(120), errorRes = null) }
    }

    /**
     * 更新内置工具说明覆写草稿。
     *
     * @param intent 覆写后的工具描述。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeBuiltinDescription::class)
    private fun onChangeBuiltinDescription(intent: ToolSettingsUiIntent.ChangeBuiltinDescription) {
        updateBuiltinDraft { it.copy(description = intent.value.take(8000), errorRes = null) }
    }

    /**
     * 更新内置工具附加提示草稿。
     *
     * @param intent 额外提供给模型的使用提示。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeBuiltinUsageHint::class)
    private fun onChangeBuiltinUsageHint(intent: ToolSettingsUiIntent.ChangeBuiltinUsageHint) {
        updateBuiltinDraft { it.copy(usageHint = intent.value.take(8000), errorRes = null) }
    }

    /**
     * 更新内置工具单个参数的说明覆写草稿。
     *
     * @param intent 参数标识及其自定义说明。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeBuiltinParamDescription::class)
    private fun onChangeBuiltinParamDescription(
        intent: ToolSettingsUiIntent.ChangeBuiltinParamDescription,
    ) {
        updateBuiltinDraft { draft ->
            draft.copy(
                parameters = draft.parameters.map { param ->
                    if (param.name == intent.name) {
                        param.copy(overrideDescription = intent.value.take(2000))
                    } else {
                        param
                    }
                },
                errorRes = null,
            )
        }
    }

    /**
     * 更新内置工具可选分页默认值草稿。
     *
     * @param intent 允许覆写的参数标识和默认值文本。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeBuiltinDefault::class)
    private fun onChangeBuiltinDefault(intent: ToolSettingsUiIntent.ChangeBuiltinDefault) {
        updateBuiltinDraft { draft ->
            draft.copy(editableDefaults = draft.editableDefaults.map { field ->
                if (field.key == intent.key) field.copy(value = intent.value.take(4000)) else field
            }, errorRes = null)
        }
    }

    /** 完整校验并保存当前打开的工具或内置覆写弹窗；失败时保留草稿并展示具体错误。 */
    @UiIntentObserver(ToolSettingsUiIntent.SaveDialog::class)
    private fun onSaveDialog() = perform(onError = ::showDialogError) {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return@perform
        val saved = withContext(Dispatchers.IO) {
            when (val dialog = state.dialog) {
                is ToolSettingsDialogState.ToolEditor -> mEditor.saveToolDraft(dialog)
                is ToolSettingsDialogState.BuiltinEditor -> mEditor.saveBuiltinDraft(dialog)
                else -> return@withContext false
            }
            true
        }
        if (!saved) return@perform
        closeDialog()
        reload()
        AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_saved).tryEmit()
    }

    /** 确认删除所选策略、连接或 HTTP 工具。 */
    @UiIntentObserver(ToolSettingsUiIntent.ConfirmDelete::class)
    private fun onConfirmDelete() = perform {
        // 策略删除只刷新策略列表，连接删除需要清理孤立凭据。
        when (val dialog = getOrNull<ToolSettingsUiState.Normal>()?.dialog) {
            is ToolSettingsDialogState.DeletePolicy -> {
                withContext(Dispatchers.IO) { mRuns.deletePolicy(dialog.item.id) }
                closeDialog()
                reloadPolicies()
            }

            is ToolSettingsDialogState.Delete -> {
                withContext(Dispatchers.IO) {
                    if (dialog.tab == ToolSettingsTab.Connections) {
                        mConfigurations.deleteConnection(dialog.id)
                        pruneUnusedCredentials()
                    } else mConfigurations.deleteTool(dialog.id)
                }
                closeDialog()
                reload()
            }

            else -> return@perform
        }
        AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_deleted).tryEmit()
    }

    /** 关闭当前弹窗，若正在测试则立即取消测试请求。 */
    @UiIntentObserver(ToolSettingsUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        if (state.dialog is ToolSettingsDialogState.Test) {
            if (state.dialog.running && state.dialog.isWrite) return onCancelTest()
            cancelRunningTest()
            state.copy(dialog = state.dialog.draft ?: ToolSettingsDialogState.None).setup()
            return
        }
        if (state.busy) return
        state.copy(dialog = ToolSettingsDialogState.None).setup()
    }

    /** 校验未保存的规则并显示本次实际请求的方法与域名，等待用户确认。 */
    @UiIntentObserver(ToolSettingsUiIntent.PreviewTool::class)
    private fun onPreviewTool() = perform(onError = ::showDialogError) {
        val draft =
            getOrNull<ToolSettingsUiState.Normal>()?.dialog as? ToolSettingsDialogState.ToolEditor
                ?: return@perform
        val (tool, connection) = withContext(Dispatchers.IO) {
            mConfigurations.validateTool(mEditor.toolDraft(draft))
        }
        if (connection == null || !connection.enabled || !tool.enabled) throw ToolConfigValidationException(
            code = ToolErrorCode.MISSING_CONNECTION, message = "No enabled preview connection"
        )
        // 只将目标摘要和连接指纹带入弹窗，实际凭据仍由调用器读取。
        val config = HttpToolConfigCodec.connection(connection.configJson)
        val search = draft.searchMode != SearchMode.None
        val test = ToolSettingsDialogState.Test(
            toolId = tool.id, toolName = tool.name, draft = draft.copy(errorRes = null),
            isWrite = config.method in ToolHttpMethod.writes,
            confirmedDigest = AgentJson.digest(connection.configJson), search = search,
            destination = config.method + " " + ToolNetworkPolicy.url(config.url).host,
            arguments = if (search) "" else defaultTestArguments(tool.parametersJson)
        )
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = test)?.setup()
    }

    /**
     * 打开测试弹窗，并按工具参数 Schema 自动生成参数模板与提示。
     *
     * @param intent 要发起真实请求的工具标识。
     */
    @UiIntentObserver(ToolSettingsUiIntent.OpenTestDialog::class)
    private fun onOpenTestDialog(intent: ToolSettingsUiIntent.OpenTestDialog) = perform {
        val test = withContext(Dispatchers.IO) { savedTestDialog(intent.toolId) } ?: return@perform
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = test)?.setup()
    }

    /** 从同一份配置计算展示目标和待确认的指纹，避免在主线程解析完整映射。 */
    private suspend fun savedTestDialog(toolId: String): ToolSettingsDialogState.Test? {
        // 网页读取不绑定连接，由用户在参数中填写目标。
        val (tool, connection) = mConfigurations.savedTool(toolId) ?: return null
        val config =
            connection?.let { runCatching { HttpToolConfigCodec.connection(it.configJson) }.getOrNull() }
        val destination = when {
            tool.kind == HttpToolKind.ReadUrl -> ""
            config != null && config.url.isNotBlank() -> {
                val host = runCatching { ToolNetworkPolicy.url(config.url).host }.getOrDefault("")
                if (host.isNotBlank()) "${config.method} $host" else ""
            }

            else -> ""
        }
        // 生成参数提示与默认测试参数模板，打开待确认执行的测试弹窗。
        return ToolSettingsDialogState.Test(
            toolId = tool.id,
            toolName = tool.name,
            confirmedDigest = ToolConfigCodec.definition(tool, connection).configurationDigest,
            isWrite = config != null && config.method in ToolHttpMethod.writes,
            kind = tool.kind,
            destination = destination,
            parameterHints = summarizeSchema(tool.parametersJson),
            arguments = defaultTestArguments(tool.parametersJson),
        )
    }

    /**
     * 更新测试参数 JSON 草稿。
     *
     * @param intent 用户输入的测试参数 JSON。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ChangeTestArguments::class)
    private fun onChangeTestArguments(intent: ToolSettingsUiIntent.ChangeTestArguments) {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val test = state.dialog as? ToolSettingsDialogState.Test ?: return
        if (test.running) return
        state.copy(
            dialog = test.copy(
                arguments = intent.value.take(if (test.search) 2000 else 64 * 1024),
                preview = "", passed = null, statusRes = null, httpStatus = null, resultBytes = null
            )
        ).setup()
    }

    /** 在独立可取消协程中运行真实测试请求，更新映射状态和结果字节数。 */
    @UiIntentObserver(ToolSettingsUiIntent.RunTest::class)
    private fun onRunTest() {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val test = state.dialog as? ToolSettingsDialogState.Test ?: return
        if (test.running) return
        state.copy(
            dialog = test.copy(
                running = true,
                passed = null,
                statusRes = null,
                preview = "", httpStatus = null,
                resultBytes = null,
                truncated = false,
            ),
        ).setup()
        mTestJob?.cancel()
        mTestJob = viewModelScope.launch {
            try {
                // 清空旧结果后解析，JSON 出错时与请求失败共用同一状态回填。
                val result = withContext(Dispatchers.IO) {
                    runToolTest(test)
                }
                applyTestResult(toolId = test.toolId, result = result)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                applyTestFailure(toolId = test.toolId, errorRes = validationErrorResource(error))
            } finally {
                val latest = getOrNull<ToolSettingsUiState.Normal>()
                val latestTest = latest?.dialog as? ToolSettingsDialogState.Test
                if (mTestJob == coroutineContext[Job] && latestTest != null && latestTest.toolId == test.toolId && latestTest.running) {
                    // 异常中断且未收到明确结果时，写入仍可能已在远端生效。
                    val status = if (latestTest.isWrite) R.string.tool_settings_test_write_unknown
                    else R.string.tool_settings_test_cancelled
                    applyTestFailure(toolId = test.toolId, errorRes = status)
                }
            }
        }
    }

    /** 搜索草稿只要求输入关键词，其他工具使用完整的测试参数。 */
    private suspend fun runToolTest(test: ToolSettingsDialogState.Test): ToolResult {
        val arguments = if (test.search) JsonObject().apply {
            addProperty("query", test.arguments.trim())
        } else AgentJson.parse(test.arguments)
        if (!arguments.isJsonObject) throw ToolConfigValidationException(
            code = ToolErrorCode.INVALID_JSON, message = "Expected JSON object"
        )
        // 使用与正式调度相同的动态链接权限。
        val allowPrivate = mRuns.policy().allowPrivateNetworkAccess
        val draft = test.draft ?: return mTools.test(
            id = test.toolId,
            expectedDigest = test.confirmedDigest,
            arguments = arguments.asJsonObject,
            allowPrivateNetworkAccess = allowPrivate
        )
        val response = mTools.preview(
            draft = mEditor.toolDraft(draft),
            connectionDigest = test.confirmedDigest,
            arguments = arguments.asJsonObject,
            allowPrivateNetworkAccess = allowPrivate
        )
        return if (test.search && response is ToolResult.Success) searchPreview(
            response = response,
            allowPrivate = allowPrivate,
            isWrite = test.isWrite,
        ) else response
    }

    /** 中止正在进行中的工具测试请求。 */
    @UiIntentObserver(ToolSettingsUiIntent.CancelTest::class)
    private fun onCancelTest() {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val test = state.dialog as? ToolSettingsDialogState.Test ?: return
        if (!test.running) return
        cancelRunningTest()
        state.copy(
            dialog = test.copy(
                running = false,
                passed = false,
                statusRes = if (test.isWrite) R.string.tool_settings_test_write_unknown else R.string.tool_settings_test_cancelled,
            ),
        ).setup()
    }

    /** 打开系统导入器，取消选择不会影响已有配置。 */
    @UiIntentObserver(ToolSettingsUiIntent.ImportClick::class)
    private fun onImportClick() {
        val state = ready() ?: return
        if (state.choosingDocument) return
        state.copy(choosingDocument = true).setup()
        ToolSettingsViewEvent.OpenImporter.tryEmit()
    }

    /** 打开系统导出器前先冻结非敏感配置快照。 */
    @UiIntentObserver(ToolSettingsUiIntent.ExportClick::class)
    private fun onExportClick() = perform {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return@perform
        if (state.choosingDocument) return@perform
        mPendingExport = withContext(Dispatchers.IO) { mConfigurations.export() }
        getOrNull<ToolSettingsUiState.Normal>()?.copy(choosingDocument = true)?.setup()
        ToolSettingsViewEvent.OpenExporter.tryEmit()
    }

    /**
     * 事务导入便携 JSON 包，校验失败整包回滚并给出具体错误提示。
     *
     * @param intent 用户选择的文件位置，取消时为空。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ImportResult::class)
    private fun onImportResult(intent: ToolSettingsUiIntent.ImportResult) {
        getOrNull<ToolSettingsUiState.Normal>()?.copy(choosingDocument = false)?.setup()
        val uri = intent.uri ?: return
        perform {
            withContext(Dispatchers.IO) { mConfigurations.import(mTransfer.read(uri)) }
            reload()
            AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_import_success).tryEmit()
        }
    }

    /**
     * 将冻结快照写入用户选择的导出文档。
     *
     * @param intent 用户选择的写入位置，取消时为空。
     */
    @UiIntentObserver(ToolSettingsUiIntent.ExportResult::class)
    private fun onExportResult(intent: ToolSettingsUiIntent.ExportResult) {
        getOrNull<ToolSettingsUiState.Normal>()?.copy(choosingDocument = false)?.setup()
        val json = mPendingExport
        mPendingExport = null
        val uri = intent.uri ?: return
        perform {
            withContext(Dispatchers.IO) {
                mTransfer.write(
                    uri = uri,
                    json = requireNotNull(json) { "Missing export snapshot" })
            }
            AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_export_success).tryEmit()
        }
    }

    /** 页面销毁时中止尚未结束的测试协程。 */
    override fun onCleared() {
        cancelRunningTest()
        super.onCleared()
    }

    /** 重新读取权威配置，保持当前页签和弹窗草稿。 */
    private suspend fun reload() {
        val base = withContext(Dispatchers.IO) { mEditor.content() }
        val content = base.copy(policies = withContext(Dispatchers.IO) {
            policyItems(
                builtins = base.builtins,
                httpTools = base.tools
            )
        })
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        state.copy(content = content.copy(tab = state.content.tab)).setup()
    }

    /** 只刷新策略分区，避免策略页触发无关的连接检测与分词估算。 */
    private suspend fun reloadPolicies() {
        val current = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val items = withContext(Dispatchers.IO) {
            policyItems(
                builtins = current.content.builtins,
                httpTools = current.content.tools,
            )
        }
        val latest = getOrNull<ToolSettingsUiState.Normal>() ?: return
        latest.copy(content = latest.content.copy(policies = items)).setup()
    }

    /** 只刷新内置工具的首轮开销估算，同步策略或选中模型的变化。 */
    private suspend fun reloadBuiltinUsage() {
        val usage = withContext(Dispatchers.IO) { mEditor.builtinUsage() }
        val latest = getOrNull<ToolSettingsUiState.Normal>() ?: return
        latest.copy(content = latest.content.copy(builtinUsage = usage)).setup()
    }

    /** 汇总策略启用状态、当前可见工具授权数量及核心运行限额摘要。 */
    private suspend fun policyItems(
        builtins: List<BuiltinToolListItem>,
        httpTools: List<HttpToolListItem>,
    ): List<AgentPolicyItem> {
        val builtinIds = builtins.map { it.id }
        val remote = mMcp.tools(includeDisabled = true)
        return mRuns.policies().map { listing ->
            val policy = listing.policy
            val permissions = mRuns.toolPermissions(policy)
            // 工具数量与详情页口径一致：统计全部内置工具及已启用或已授权的 HTTP 工具。
            val visibleHttpIds = httpTools
                .filter { tool -> tool.enabled || permissions.isExplicitlyEnabled("http.${tool.id}") }
                .map { tool -> "http.${tool.id}" }
            val mcp =
                remote.filter { it.row.enabled || permissions.isExplicitlyEnabled(it.definition.toolId) }
            val enabledCount =
                mcp.count { permissions.allows(it.definition) } + builtinIds.count(permissions::isEnabled) +
                    visibleHttpIds.count(permissions::isEnabled)
            AgentPolicyItem(
                id = listing.id,
                name = listing.name,
                builtin = AgentPolicy.isBuiltin(listing.id),
                active = listing.active,
                allowPrivateNetworkAccess = policy.allowPrivateNetworkAccess,
                enabledToolCount = enabledCount,
                totalToolCount = builtinIds.size + visibleHttpIds.size + mcp.size,
                memoryReadOnly = policy.memoryReadOnly,
                autoPromoteMemory = policy.autoPromoteMemory,
                maxToolRounds = policy.maxToolRounds,
                maxToolCalls = policy.maxToolCalls,
                compactionWatermarkPercent = policy.compactionWatermarkPercent,
            )
        }
    }

    /** 清理本机凭据目录中已不被任何连接引用的密文文件。 */
    private suspend fun pruneUnusedCredentials() {
        val activeRefs = mConfigurations.connections().mapNotNull { connection ->
            runCatching { HttpToolConfigCodec.connection(connection.configJson).credentialRef }
                .getOrNull()
        }.toSet()
        mCredentials.prune(activeRefs)
    }

    /** 回填工具测试的映射状态、结果字节数及截断标记。 */
    private fun applyTestResult(toolId: String, result: ToolResult) {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val test = state.dialog as? ToolSettingsDialogState.Test ?: return
        if (test.toolId != toolId) return
        // 仅保留限长的映射预览，不展示远程错误正文。
        when (result) {
            is ToolResult.Success -> {
                val preview = when {
                    test.draft == null -> result.data.toString()
                    !test.search && test.draft.fields.isEmpty() && test.draft.html.fields.isEmpty() -> ""
                    else -> previewRows(result.data)
                }
                state.copy(
                    dialog = test.copy(
                        running = false,
                        passed = true,
                        statusRes = R.string.tool_settings_test_passed,
                        resultBytes = result.data.toString().toByteArray(Charsets.UTF_8).size,
                        truncated = result.truncated || preview.length > 2000,
                        preview = preview.take(2000),
                        httpStatus = HttpToolResultCodec.httpStatus(result),
                    ),
                ).setup()
            }

            is ToolResult.RecoverableError -> state.copy(
                dialog = test.copy(
                    running = false,
                    passed = false,
                    statusRes = testErrorResource(code = result.code),
                    preview = "",
                    httpStatus = result.httpStatus,
                    resultBytes = null,
                    truncated = false,
                ),
            ).setup()

            else -> state.copy(
                dialog = test.copy(
                    running = false,
                    passed = false,
                    statusRes = R.string.tool_settings_test_failed,
                    resultBytes = null,
                    truncated = false,
                ),
            ).setup()
        }
    }

    /** 回填测试失败状态。 */
    private fun applyTestFailure(toolId: String, @StringRes errorRes: Int) {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val test = state.dialog as? ToolSettingsDialogState.Test ?: return
        if (test.toolId != toolId) return
        state.copy(
            dialog = test.copy(
                running = false,
                passed = false,
                statusRes = errorRes,
                resultBytes = null,
                truncated = false,
            ),
        ).setup()
    }

    private fun cancelRunningTest() {
        mTestJob?.cancel()
        mTestJob = null
    }

    private fun updateConnectionDraft(
        transform: (ToolSettingsDialogState.ConnectionEditor) -> ToolSettingsDialogState.ConnectionEditor,
    ) {
        val state = ready() ?: return
        val dialog = state.dialog as? ToolSettingsDialogState.ConnectionEditor ?: return
        state.copy(dialog = transform(dialog)).setup()
    }

    private fun updateToolDraft(
        transform: (ToolSettingsDialogState.ToolEditor) -> ToolSettingsDialogState.ToolEditor,
    ) {
        val state = ready() ?: return
        val dialog = state.dialog as? ToolSettingsDialogState.ToolEditor ?: return
        state.copy(dialog = transform(dialog)).setup()
    }

    private fun updateBuiltinDraft(
        transform: (ToolSettingsDialogState.BuiltinEditor) -> ToolSettingsDialogState.BuiltinEditor,
    ) {
        val state = ready() ?: return
        val dialog = state.dialog as? ToolSettingsDialogState.BuiltinEditor ?: return
        state.copy(dialog = mEditor.preview(transform(dialog))).setup()
    }

    private fun showDialogError(@StringRes errorRes: Int) {
        val state = getOrNull<ToolSettingsUiState.Normal>() ?: return
        val nextDialog = when (val dialog = state.dialog) {
            is ToolSettingsDialogState.ConnectionEditor -> dialog.copy(errorRes = errorRes)
            is ToolSettingsDialogState.ToolEditor -> dialog.copy(errorRes = errorRes)
            is ToolSettingsDialogState.BuiltinEditor -> dialog.copy(errorRes = errorRes)
            is ToolSettingsDialogState.Credential -> dialog.copy(errorRes = errorRes)
            else -> {
                AppViewEvent.PopupToastMessageByResId(errorRes).tryEmit()
                dialog
            }
        }
        state.copy(dialog = nextDialog).setup()
    }

    private fun closeDialog() {
        getOrNull<ToolSettingsUiState.Normal>()?.copy(dialog = ToolSettingsDialogState.None)
            ?.setup()
    }

    private fun ready(): ToolSettingsUiState.Normal? =
        getOrNull<ToolSettingsUiState.Normal>()?.takeUnless { it.busy }

    /** 异步执行短时配置 IO，取消信号继续上抛，业务异常映射为具体本地化提示。 */
    private fun perform(
        onError: (Int) -> Unit = { resId ->
            AppViewEvent.PopupToastMessageByResId(resId).tryEmit()
        },
        block: suspend () -> Unit,
    ) {
        // 交互状态始终在主线程发布，磁盘及编码操作由调用方切换到 IO。
        val state = ready() ?: return
        state.copy(busy = true).setup()
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                onError(validationErrorResource(error))
            } finally {
                getOrNull<ToolSettingsUiState.Normal>()?.copy(busy = false)?.setup()
            }
        }
    }

}
