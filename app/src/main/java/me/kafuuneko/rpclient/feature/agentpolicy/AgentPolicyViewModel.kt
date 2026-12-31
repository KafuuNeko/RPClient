package me.kafuuneko.rpclient.feature.agentpolicy

import com.google.gson.GsonBuilder
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpRepository
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchemaCodec
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyDialogState
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyForm
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyTab
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiIntent
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiState
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentToolItem
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigurationStatus
import me.kafuuneko.rpclient.libs.agent.model.AgentPolicyValidator
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideCodec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.room.entity.AgentPolicy
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 策略详情页的状态持有者。
 * - 单页草稿绑定打开时的策略 ID；新建及复制在保存时才分配 ID。
 * - 记忆权限、工具授权与运行限额均在页面内直接修改，保存时统一校验并落库。
 * - 浏览只读内置策略时支持原地转为自定义副本草稿，避免返回列表重复操作。
 */
class AgentPolicyViewModel :
    CoreViewModelWithEvent<AgentPolicyUiIntent, AgentPolicyUiState>(AgentPolicyUiState.Loading),
    KoinComponent {
    private val mMcp by inject<McpRepository>()
    private val mRuns by inject<AgentRunRepository>()
    private val mConfigurations by inject<ToolConfigRepository>()
    private val mToolStatus by inject<ToolConfigurationStatus>()
    private val mCatalog by inject<ToolCatalog>()
    private lateinit var mSource: AgentPolicy
    private lateinit var mInitialForm: AgentPolicyForm

    /**
     * 加载所选策略与当前可配置工具，新建时复用源策略的配置。
     *
     * @param intent 来源策略标识及是否创建副本。
     */
    @UiIntentObserver(AgentPolicyUiIntent.Init::class)
    private suspend fun onInit(intent: AgentPolicyUiIntent.Init) {
        if (!isStateOf<AgentPolicyUiState.Loading>()) return
        try {
            // 详情页查指定策略，避免已删除的自定义项意外打开默认策略。
            val (source, form) = withContext(Dispatchers.IO) {
                val source = checkNotNull(mRuns.policy(intent.id)) { "Agent policy is missing" }
                source to buildForm(source = source, creating = intent.createCopy)
            }
            mSource = source
            mInitialForm = form
            AgentPolicyUiState.Normal(
                form = form,
                builtin = AgentPolicy.isBuiltin(source.id) && !intent.createCopy,
                creating = intent.createCopy,
            ).setup()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            AgentPolicyUiState.Failed.setup()
        }
    }

    /** 返回前提示用户处理已变更的草稿。 */
    @UiIntentObserver(AgentPolicyUiIntent.Back::class)
    private fun onBack() {
        val state = uiStateFlow.value
        if (state is AgentPolicyUiState.Finished) return
        if (state is AgentPolicyUiState.Normal) {
            if (state.saving) return
            if (state.form != mInitialForm) {
                state.copy(dialog = AgentPolicyDialogState.Discard).setup()
                return
            }
        }
        AgentPolicyUiState.Finished(state).setup()
    }

    /**
     * 切换策略详情页的权限与限额分段。
     *
     * @param intent 本次切换到的设置分区。
     */
    @UiIntentObserver(AgentPolicyUiIntent.SelectTab::class)
    private fun onSelectTab(intent: AgentPolicyUiIntent.SelectTab) {
        val state = getOrNull<AgentPolicyUiState.Normal>() ?: return
        if (state.saving) return
        state.copy(selectedTab = intent.tab).setup()
    }

    /** 将只读内置策略原地解锁为新的自定义副本草稿。 */
    @UiIntentObserver(AgentPolicyUiIntent.DuplicateToCustom::class)
    private fun onDuplicateToCustom() {
        val state = getOrNull<AgentPolicyUiState.Normal>() ?: return
        if (!state.builtin || state.saving) return
        // 重置初始快照为新建空白名称的副本，避免立即返回时误弹放弃确认。
        val copiedForm = state.form.copy(name = "")
        mInitialForm = copiedForm
        state.copy(
            form = copiedForm,
            builtin = false,
            creating = true,
            limitsErrorRes = null,
            dialog = AgentPolicyDialogState.None,
        ).setup()
    }

    /** 放弃本页未保存的修改。 */
    @UiIntentObserver(AgentPolicyUiIntent.ConfirmDiscard::class)
    private fun onConfirmDiscard() {
        val state = getOrNull<AgentPolicyUiState.Normal>() ?: return
        if (state.dialog != AgentPolicyDialogState.Discard) return
        AgentPolicyUiState.Finished(state.copy(dialog = AgentPolicyDialogState.None)).setup()
    }

    /** 关闭离开确认弹窗并继续编辑当前草稿。 */
    @UiIntentObserver(AgentPolicyUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        val state = getOrNull<AgentPolicyUiState.Normal>() ?: return
        state.copy(dialog = AgentPolicyDialogState.None).setup()
    }

    /**
     * 更新本页的名称草稿。
     *
     * @param intent 用户输入的策略名称。
     */
    @UiIntentObserver(AgentPolicyUiIntent.ChangeName::class)
    private fun onChangeName(intent: AgentPolicyUiIntent.ChangeName) =
        updateForm { it.copy(name = intent.name.take(AgentPolicy.MAX_NAME_LENGTH)) }

    /**
     * 修改草稿中的记忆只读状态。
     *
     * @param intent 是否禁止工具写入记忆。
     */
    @UiIntentObserver(AgentPolicyUiIntent.ToggleMemoryReadOnly::class)
    private fun onToggleMemoryReadOnly(intent: AgentPolicyUiIntent.ToggleMemoryReadOnly) =
        updateForm { it.copy(memoryReadOnly = intent.enabled) }

    /**
     * 保留只读状态下暂不生效的自动提升偏好。
     *
     * @param intent 是否自动提升符合条件的记忆。
     */
    @UiIntentObserver(AgentPolicyUiIntent.ToggleAutoPromote::class)
    private fun onToggleAutoPromote(intent: AgentPolicyUiIntent.ToggleAutoPromote) =
        updateForm { if (it.memoryReadOnly) it else it.copy(autoPromoteMemory = intent.enabled) }

    /** 仅在允许更新剧情时修改主动维护偏好。 */
    @UiIntentObserver(AgentPolicyUiIntent.ToggleProactiveSceneState::class)
    private fun onToggleProactiveSceneState(intent: AgentPolicyUiIntent.ToggleProactiveSceneState) =
        updateForm { if (it.maintenanceAccess.scene) it.copy(proactiveSceneState = intent.enabled) else it }

    /** 记忆只读或保存工具停用时保留原偏好。 */
    @UiIntentObserver(AgentPolicyUiIntent.ToggleProactiveMemory::class)
    private fun onToggleProactiveMemory(intent: AgentPolicyUiIntent.ToggleProactiveMemory) =
        updateForm { if (it.maintenanceAccess.memory) it.copy(proactiveMemory = intent.enabled) else it }

    /**
     * 修改联网工具免确认草稿，随整份策略保存。
     * @param intent 包含开关的新状态。
     */
    @UiIntentObserver(AgentPolicyUiIntent.ToggleSkipExternalConfirmation::class)
    private fun onToggleSkipExternalConfirmation(intent: AgentPolicyUiIntent.ToggleSkipExternalConfirmation) =
        updateForm { it.copy(skipExternalConfirmation = intent.enabled) }

    /**
     * 设置模型指定的地址和跨源跳转能否访问本机与局域网。
     * @param intent 当前策略的私网访问选择。
     */
    @UiIntentObserver(AgentPolicyUiIntent.TogglePrivateNetworkAccess::class)
    private fun onTogglePrivateNetworkAccess(intent: AgentPolicyUiIntent.TogglePrivateNetworkAccess) =
        updateForm { it.copy(allowPrivateNetworkAccess = intent.enabled) }

    /**
     * 直接切换本页草稿中指定可见工具的授权状态。
     *
     * @param intent 目标工具及新的授权状态。
     */
    @UiIntentObserver(AgentPolicyUiIntent.ToggleTool::class)
    private fun onToggleTool(intent: AgentPolicyUiIntent.ToggleTool) {
        updateForm { form ->
            if (form.tools.none { it.id == intent.id }) return@updateForm form
            val updated = if (intent.id in form.enabledToolIds) {
                form.enabledToolIds - intent.id
            } else {
                form.enabledToolIds + intent.id
            }
            form.copy(enabledToolIds = updated)
        }
    }

    /**
     * 按领域分组批量启用或取消该组下的可见工具。
     *
     * @param intent 待批量调整的工具分组和目标状态。
     */
    @UiIntentObserver(AgentPolicyUiIntent.SetGroupTools::class)
    private fun onSetGroupTools(intent: AgentPolicyUiIntent.SetGroupTools) {
        updateForm { form ->
            val group = form.toolGroups[intent.group] ?: return@updateForm form
            val groupIds = group.rows.map { it.item.id }
            val updated = if (intent.enabled) {
                form.enabledToolIds + groupIds
            } else {
                form.enabledToolIds - groupIds
            }
            form.copy(enabledToolIds = updated)
        }
    }

    /**
     * 全选或清空当前可见工具，同时保留隐藏历史覆盖项。
     *
     * @param intent 当前可见工具的目标授权状态。
     */
    @UiIntentObserver(AgentPolicyUiIntent.SetAllTools::class)
    private fun onSetAllTools(intent: AgentPolicyUiIntent.SetAllTools) {
        updateForm { form ->
            val visible = form.tools.mapTo(linkedSetOf()) { it.id }
            val hidden = form.enabledToolIds - visible
            val updated = if (intent.enabled) hidden + visible else hidden
            form.copy(enabledToolIds = updated)
        }
    }

    /**
     * 直接更新页面草稿中的单项运行限额，并清除先前的校验错误。
     *
     * @param intent 要调整的限额字段和未校验的输入文本。
     */
    @UiIntentObserver(AgentPolicyUiIntent.ChangeLimit::class)
    private fun onChangeLimit(intent: AgentPolicyUiIntent.ChangeLimit) {
        val state = editable() ?: return
        state.copy(
            form = state.form.copy(
                limits = state.form.limits.change(
                    field = intent.field,
                    value = intent.value
                )
            ),
            limitsErrorRes = null,
        ).setup()
    }

    /** 在草稿中恢复应用内置的默认运行限额。 */
    @UiIntentObserver(AgentPolicyUiIntent.ResetDefaultLimits::class)
    private fun onResetDefaultLimits() {
        val state = editable() ?: return
        state.copy(
            form = state.form.copy(limits = AgentPolicy().toLimitDraft()),
            limitsErrorRes = null,
        ).setup()
    }

    /** 校验并保存整份有效草稿，限额非法时自动定位至限额分区提示错误。 */
    @UiIntentObserver(AgentPolicyUiIntent.Save::class)
    private suspend fun onSave() {
        val state = editable() ?: return
        if (state.dialog != AgentPolicyDialogState.None) return
        val form = state.form
        if (!AgentPolicyValidator.validName(form.name.trim())) return
        // 保存前先校验全部限额字段，避免异常吞没或留在无关页签看不到错误位置。
        if (form.limits != mInitialForm.limits &&
            runCatching { AgentPolicyValidator.validateLimits(form.limits.applyTo(mSource)) }.isFailure
        ) {
            state.copy(
                selectedTab = AgentPolicyTab.Limits,
                limitsErrorRes = R.string.agent_invalid_settings,
            ).setup()
            return
        }
        state.copy(saving = true, limitsErrorRes = null).setup()
        try {
            // 使用来源快照保留隐藏的工具覆盖，保存目标固定为打开时的 ID 或新建草稿。
            withContext(Dispatchers.IO) { mRuns.savePolicy(buildPolicy(state)) }
            AgentPolicyUiState.Finished(state).setup()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            state.setup()
            AppViewEvent.PopupToastMessageByResId(R.string.agent_policy_save_failed).tryEmit()
        }
    }

    private fun editable(): AgentPolicyUiState.Normal? =
        getOrNull<AgentPolicyUiState.Normal>()?.takeUnless { it.builtin || it.saving }

    private fun updateForm(update: (AgentPolicyForm) -> AgentPolicyForm) {
        val state = editable() ?: return
        state.copy(form = update(state.form)).setup()
    }

    /** 复用工具配置目录及其就绪状态，保留已授权但暂停的工具供用户撤销。 */
    private suspend fun buildForm(source: AgentPolicy, creating: Boolean): AgentPolicyForm {
        val permissions = mRuns.toolPermissions(source)
        val snapshot = mConfigurations.snapshot()
        val overrides = snapshot.overrides.associate { it.toolId to it.configJson }
        // 目录提供内置工具的稳定标签和权限属性，用户覆盖只替换展示名。
        val builtins = mCatalog.registrations.map { registration ->
            val specification = registration.specification
            val label = overrides[specification.toolId]?.let {
                runCatching { BuiltinToolOverrideCodec.decode(it).displayName }.getOrNull()
            }
            AgentToolItem(
                id = specification.toolId,
                labelRes = registration.labelRes,
                group = specification.group,
                label = label?.takeIf(String::isNotBlank),
                writesMemory = specification.writesMemory,
            )
        }
        // 一份连接可供多个工具共用，凭据就绪状态每个连接只读取一次。
        val connections = snapshot.connections.associateBy { it.id }
        val readiness = snapshot.connections.associate { it.id to mToolStatus.connectionState(it) }
        val http =
            snapshot.tools.filter { it.enabled || permissions.isExplicitlyEnabled("http.${it.id}") }
                .map { tool ->
                    AgentToolItem(
                        id = "http.${tool.id}",
                        labelRes = R.string.tool_settings_title,
                        group = ToolGroup.Network,
                        label = tool.name,
                        needsConfiguration = mToolStatus.needsConfiguration(
                            kind = tool.kind,
                            connectionEnabled = connections[tool.connectionId]?.enabled == true,
                            connectionMissing = readiness[tool.connectionId]?.needsConfiguration
                                ?: true,
                        ),
                        globallyDisabled = !tool.enabled,
                    )
                }
        val prettyGson = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
        val remote = mMcp.tools(includeDisabled = true)
            .filter { it.row.enabled || permissions.isExplicitlyEnabled(it.definition.toolId) }
            .map { tool ->
                val def = tool.definition
                val schemaJson = prettyGson.toJson(ToolSchemaCodec.encode(def.parameters))
                AgentToolItem(
                    id = def.toolId,
                    labelRes = R.string.mcp_servers,
                    group = ToolGroup.Mcp,
                    label = "${tool.row.name} · ${tool.contract.name}",
                    globallyDisabled = !tool.row.enabled,
                    contractPreview = "${def.description}\n\n$schemaJson",
                    mcpDigest = def.configurationDigest,
                    reviewRequired = permissions.isEnabled(def.toolId) && !permissions.isReviewed(
                        tool = def
                    ),
                )
            }
        val tools = builtins + http + remote
        return AgentPolicyForm(
            name = if (creating) "" else source.name,
            tools = tools,
            enabledToolIds = tools.filter { permissions.isEnabled(it.id) && !it.reviewRequired }
                .mapTo(linkedSetOf()) { it.id },
            memoryReadOnly = source.memoryReadOnly,
            autoPromoteMemory = source.autoPromoteMemory,
            proactiveSceneState = source.proactiveSceneState,
            proactiveMemory = source.proactiveMemory,
            skipExternalConfirmation = source.skipExternalConfirmation,
            allowPrivateNetworkAccess = source.allowPrivateNetworkAccess,
            limits = source.toLimitDraft(),
        )
    }

    /** 将当前页面草稿保存为目标策略，未修改的限额保留来源精度。 */
    private fun buildPolicy(state: AgentPolicyUiState.Normal): AgentPolicy {
        val form = state.form
        // 名称或权限的单独修改不必重新序列化原有限额和工具覆盖。
        val source =
            if (form.limits == mInitialForm.limits) mSource else form.limits.applyTo(mSource)
        // 只写入实际改动的行，待重新核准的 MCP 工具不会因编辑其他项而被显式关闭。
        val changedTools = form.tools.filter { tool ->
            (tool.id in form.enabledToolIds) != (tool.id in mInitialForm.enabledToolIds)
        }
        val overrides = if (changedTools.isEmpty()) source.toolOverridesJson else {
            mRuns.toolOverrides(
                policy = source,
                visibleIds = changedTools.mapTo(linkedSetOf()) { it.id },
                enabledIds = form.enabledToolIds
            )
        }
        return source.copy(
            id = if (state.creating) 0 else source.id,
            name = form.name.trim(),
            toolOverridesJson = overrides,
            mcpGrantsJson = JsonObject().apply {
                AgentPolicyValidator.mcpGrants(source).forEach(::addProperty)
                changedTools.filter { it.mcpDigest != null }.forEach { item ->
                    if (item.id in form.enabledToolIds) addProperty(
                        item.id,
                        item.mcpDigest
                    ) else remove(item.id)
                }
            }.toString(),
            memoryReadOnly = form.memoryReadOnly,
            autoPromoteMemory = form.autoPromoteMemory,
            proactiveSceneState = form.proactiveSceneState,
            proactiveMemory = form.proactiveMemory,
            skipExternalConfirmation = form.skipExternalConfirmation,
            allowPrivateNetworkAccess = form.allowPrivateNetworkAccess,
        )
    }
}
