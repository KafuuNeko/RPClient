package me.kafuuneko.rpclient.feature.toolsettings

import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinDefaultDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinParamDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolUsage
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HtmlFieldDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpBindingDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.HttpToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.KeyValueDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.SearchPresetItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolConnectionListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolHeadersMode
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsContentState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsDialogState
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsEditorMode
import me.kafuuneko.rpclient.libs.agent.connection.DefaultSearchToolPresets
import me.kafuuneko.rpclient.libs.agent.connection.HtmlExtraction
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolBinding
import me.kafuuneko.rpclient.libs.agent.connection.ResponseFormat
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolConnection
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolKind
import me.kafuuneko.rpclient.libs.agent.connection.HttpToolMapping
import me.kafuuneko.rpclient.libs.agent.connection.ToolBindingTarget
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigCodec
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigRepository
import me.kafuuneko.rpclient.libs.agent.connection.ToolConfigurationStatus
import me.kafuuneko.rpclient.libs.agent.connection.ToolCredentialRepository
import me.kafuuneko.rpclient.libs.agent.model.AgentJson
import me.kafuuneko.rpclient.libs.agent.model.ToolConfigValidationException
import me.kafuuneko.rpclient.libs.agent.model.ToolErrorCode
import me.kafuuneko.rpclient.libs.agent.runtime.AgentRequestBudget
import me.kafuuneko.rpclient.libs.agent.tool.AgentToolDefinition
import me.kafuuneko.rpclient.libs.agent.tool.SearchMode
import me.kafuuneko.rpclient.libs.agent.tool.ToolDiscovery
import me.kafuuneko.rpclient.libs.agent.tool.ToolSchema
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideCodec
import me.kafuuneko.rpclient.libs.agent.tool.catalog.BuiltinToolOverrideData
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolCatalog
import me.kafuuneko.rpclient.libs.agent.tool.catalog.builtinToolDescription
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderProtocol
import me.kafuuneko.rpclient.libs.llm.tool.ToolWireRequest
import me.kafuuneko.rpclient.libs.prompt.request.PromptTokenizerRegistry
import me.kafuuneko.rpclient.libs.room.entity.ToolConnection
import me.kafuuneko.rpclient.libs.room.entity.ToolDefinition
import me.kafuuneko.rpclient.libs.room.repository.AgentRunRepository
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository


/**
 * 工具设置的配置编辑与展示投影服务。
 * - ViewModel 仅协调用户动作，本服务不持有页面状态。
 * - 保存经权威仓库单次校验，预览复用运行工厂的冻结解析器。
 */
class ToolSettingsEditor(
    private val mConfigurations: ToolConfigRepository,
    private val mCredentials: ToolCredentialRepository,
    private val mCatalog: ToolCatalog,
    private val mToolStatus: ToolConfigurationStatus,
    private val mRuns: AgentRunRepository,
    private val mModels: LLMRepository,
    private val mTokenizers: PromptTokenizerRegistry,
) {
    /**
     * 读取内置工具的可编辑部分，不允许更换底层执行器。
     *
     * @param id 目标工具的稳定标识。
     * @return 指定工具的原始值、当前覆盖及生效预览；未知 ID 返回 null。
     */
    suspend fun builtin(id: String): ToolSettingsDialogState.BuiltinEditor? {
        val registration = mCatalog.find(id) ?: return null
        val definition = registration.specification.definition()
        val existingRaw = mConfigurations.overrides().firstOrNull { it.toolId == id }
            ?.configJson
        val override = runCatching { BuiltinToolOverrideCodec.decode(existingRaw) }
            .getOrDefault(BuiltinToolOverrideData())
        val defaultLabelRes = registration.labelRes
        // 从权威 Schema 派生真实参数列表与允许调整的分页默认值键。
        val params = definition.parameters.properties.map { (paramName, schema) ->
            BuiltinParamDraft(
                name = paramName,
                typeLabel = schema.type.name.lowercase(),
                required = paramName in definition.parameters.required,
                defaultDescription = schema.description,
                overrideDescription = override.parameterDescriptions[paramName].orEmpty(),
            )
        }
        val editableDefaults = registration.specification.editableDefaults.map { spec ->
            val propertyType = definition.parameters.properties[spec.key]?.type
            BuiltinDefaultDraft(
                key = spec.key,
                labelRes = spec.labelRes,
                value = override.defaults[spec.key]?.let {
                    formatDefault(
                        value = it,
                        type = propertyType
                    )
                }
                    .orEmpty(),
                originalValue = formatDefault(value = spec.defaultValue, type = propertyType),
                numeric = propertyType in setOf(ToolSchema.Type.Integer, ToolSchema.Type.Number),
            )
        }
        val editor = ToolSettingsDialogState.BuiltinEditor(
            toolId = definition.toolId,
            defaultLabelRes = defaultLabelRes,
            originalDescription = definition.description,
            resident = (override.resident
                ?: definition.resident).takeUnless { id == ToolDiscovery.ID },
            displayName = override.displayName,
            description = override.description,
            usageHint = override.usageHint,
            parameters = params,
            editableDefaults = editableDefaults,
            effectiveDescription = mCatalog.resolve(
                id = id,
                raw = existingRaw
            ).definition.description,
            customized = existingRaw != null,
        )
        return editor
    }

    /**
     * 即时预览只组合说明文字，完整参数及覆写契约在保存时校验。
     *
     * @param draft 本次编辑的表单快照。
     * @return 合并用户说明与使用提示后的编辑草稿。
     */
    fun preview(draft: ToolSettingsDialogState.BuiltinEditor): ToolSettingsDialogState.BuiltinEditor =
        draft.copy(
            effectiveDescription = builtinToolDescription(
                original = draft.originalDescription,
                override = draft.description,
                usageHint = draft.usageHint
            )
        )

    /**
     * 保存连接时才合并瞬态请求头，编辑期间不回填已存值。
     * @param draft 连接及认证方式草稿。
     * @param headers 仅本次提交有效的请求头，保留和清空模式均忽略此列表。
     */
    suspend fun saveConnectionDraft(
        draft: ToolSettingsDialogState.ConnectionEditor,
        headers: List<KeyValueDraft>
    ) {
        val timeoutSeconds = draft.timeoutSeconds.trim().toLongOrNull()
            ?: throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_LIMITS,
                message = "Invalid timeout"
            )
        // 忽略完全空白的键值对行；填写了键或值其中一项但另一项缺键时明确报错。
        val queryMap = linkedMapOf<String, String>()
        draft.queryParams.forEach { row ->
            val key = row.key.trim()
            if (key.isEmpty() && row.value.isEmpty()) return@forEach
            if (key.isEmpty() || key in queryMap) throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_MAPPING,
                message = "Empty or duplicate query key"
            )
            queryMap[key] = row.value
        }
        val headerMap = linkedMapOf<String, String>()
        val replacements =
            if (draft.headersMode == ToolHeadersMode.Replace) headers else emptyList()
        replacements.forEach { row ->
            val key = row.key.trim()
            if (key.isEmpty() && row.value.isEmpty()) return@forEach
            if (key.isEmpty() || headerMap.keys.any {
                    it.equals(
                        key,
                        ignoreCase = true
                    )
                }) throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_HEADERS,
                message = "Empty or duplicate header name"
            )
            headerMap[key] = row.value
        }
        // 旋转会清空瞬态输入，只有显式清除才允许删除已保存的头。
        if (draft.savedHeaderNames.isNotEmpty() && draft.headersMode == ToolHeadersMode.Replace && headerMap.isEmpty()) {
            throw ToolConfigValidationException(
                ToolErrorCode.EMPTY_HEADER_REPLACEMENT,
                "Missing replacement headers"
            )
        }
        val config = HttpToolConnection(
            url = draft.url.trim(),
            method = draft.method,
            query = queryMap,
            headers = headerMap,
            authMode = draft.authMode,
            authHeader = draft.authHeader.trim().ifEmpty { defaultAuthFieldName(draft.authMode) },
            credentialRef = draft.credentialRef,
            timeoutMillis = if (draft.timeoutEdited) timeoutSeconds * 1000L else draft.originalTimeoutMillis,
            maxResponseBytes = draft.maxResponseBytes,
        )
        mConfigurations.save(
            value = ToolConnection(
                id = draft.id,
                name = draft.name.trim(),
                configJson = HttpToolConfigCodec.encode(config),
                enabled = draft.enabled,
            ),
            keepHeaders = draft.headersMode == ToolHeadersMode.KeepExisting,
        )
    }

    /**
     * 保存结构化 HTTP 工具表单至权威配置仓库。
     *
     * @param draft 本次编辑的表单快照。
     */
    suspend fun saveToolDraft(draft: ToolSettingsDialogState.ToolEditor) {
        mConfigurations.save(toolDraft(draft))
    }

    /**
     * 预览与保存使用相同的请求和映射，未选中的格式不参与验证。
     *
     * @param draft 编辑器当前的请求与响应映射草稿。
     * @return 可供预览和保存的工具定义。
     */
    fun toolDraft(draft: ToolSettingsDialogState.ToolEditor): ToolDefinition {
        val mappingJson = if (draft.kind == HttpToolKind.ReadUrl) "{}" else {
            HttpToolConfigCodec.encode(responseMapping(draft))
        }
        // 网页读取工具只使用内置参数约束，不保存连接与响应规则。
        return ToolDefinition(
            id = draft.id,
            name = draft.name.trim(),
            description = draft.description.trim(),
            parametersJson = draft.parametersJson,
            mappingJson = mappingJson,
            connectionId = if (draft.kind == HttpToolKind.ReadUrl) null else draft.connectionId,
            kind = draft.kind,
            enabled = draft.enabled,
        )
    }

    /** HTML 直接产出结果行，不接收与 JSON 指针相冲突的配置。 */
    private fun responseMapping(draft: ToolSettingsDialogState.ToolEditor): HttpToolMapping {
        val mapping = HttpToolMapping(
            body = ToolConfigCodec.parse(draft.bodyJson.ifBlank { "{}" }),
            bindings = requestBindings(draft), searchMode = draft.searchMode, format = draft.format
        )
        if (draft.format == ResponseFormat.Html) return mapping.copy(html = draft.html.toExtraction())
        // 用户可以省略指针的起始斜杠，空根路径保持原义。
        val fields = linkedMapOf<String, String>()
        draft.fields.forEach { row ->
            val key = row.key.trim()
            val path = row.value.trim()
            if (key.isEmpty() && path.isEmpty()) return@forEach
            if (key.isEmpty() || key in fields) throw ToolConfigValidationException(
                code = ToolErrorCode.INVALID_MAPPING,
                message = "Empty or duplicate field name"
            )
            fields[key] = pointer(path)
        }
        return mapping.copy(
            responsePath = pointer(draft.responsePath),
            errorPath = pointer(draft.errorPath).ifEmpty { null },
            nextCursorPath = pointer(draft.nextCursorPath).ifEmpty { null },
            fields = fields
        )
    }

    private fun pointer(value: String): String = value.trim().let {
        if (it.isEmpty() || it.startsWith('/')) it else "/$it"
    }

    /** 参数与 JSON 正文目标使用指针，查询参数保留原始键名。 */
    private fun requestBindings(draft: ToolSettingsDialogState.ToolEditor): List<HttpToolBinding> {
        return draft.bindings.mapNotNull { row ->
            val argument = row.argument.trim()
            val path = row.path.trim()
            if (argument.isEmpty() && path.isEmpty()) return@mapNotNull null
            HttpToolBinding(
                argument = pointer(argument), target = row.target,
                path = if (row.target == ToolBindingTarget.Body) pointer(path) else path
            )
        }
    }

    /** 避免重名输出字段在构造映射时被静默覆盖。 */
    private fun HtmlDraft.toExtraction(): HtmlExtraction {
        // 先规范化输出字段名，再根据数量变化识别被映射覆盖的重名项。
        val output = fields.associate { (name, rule) ->
            name.trim() to rule.copy(
                selector = rule.selector.trim(),
                attribute = rule.attribute.trim().lowercase()
            )
        }
        if (fields.size != output.size) throw ToolConfigValidationException(
            code = ToolErrorCode.INVALID_MAPPING, message = "Duplicate HTML field"
        )
        return HtmlExtraction(
            item = item.trim(),
            empty = empty.trim(),
            challenge = challenge.trim(),
            fields = output
        )
    }

    /**
     * 保存内置工具稀疏覆写表单；全部清空时自动恢复内置默认配置。
     *
     * @param draft 本次编辑的表单快照。
     */
    suspend fun saveBuiltinDraft(draft: ToolSettingsDialogState.BuiltinEditor) {
        mConfigurations.saveOverride(id = draft.toolId, raw = encodeBuiltin(draft))
    }

    /** @return 未产生 IO 的稀疏覆写 JSON，编辑预览与保存共用。 */
    private fun encodeBuiltin(draft: ToolSettingsDialogState.BuiltinEditor): String {
        val spec = mCatalog.find(draft.toolId)?.specification
        val properties = spec?.prompt?.parameters?.properties.orEmpty()
        // 按目标参数类型解析可编辑默认值，字符串字段直接使用原文而非要求用户输入 JSON 引号。
        val defaults = draft.editableDefaults.filter { it.value.isNotBlank() }.associate { field ->
            val parsed = if (properties[field.key]?.type == ToolSchema.Type.String) {
                JsonPrimitive(field.value.trim())
            } else {
                try {
                    AgentJson.parse(field.value)
                } catch (_: Exception) {
                    throw ToolConfigValidationException(
                        code = ToolErrorCode.INVALID_OVERRIDE,
                        message = "Invalid default value"
                    )
                }
            }
            field.key to parsed
        }
        // 剥离空白覆写项并序列化为紧凑稀疏 JSON，与运行期解析共享编码契约。
        val paramDescriptions = draft.parameters
            .associate { it.name to it.overrideDescription.trim() }
            .filterValues { it.isNotEmpty() }
        return BuiltinToolOverrideCodec.encode(
            data = BuiltinToolOverrideData(
                resident = draft.resident?.takeUnless { it == spec?.defaultResident },
                displayName = draft.displayName.trim(),
                description = draft.description.trim(),
                usageHint = draft.usageHint.trim(),
                parameterDescriptions = paramDescriptions,
                defaults = defaults,
            ),
        )
    }

    /** 将默认参数 JSON 值格式化为表单展示文本，字符串类型隐藏外层引号。 */
    private fun formatDefault(value: JsonElement, type: ToolSchema.Type?): String =
        if (type == ToolSchema.Type.String && value.isJsonPrimitive && value.asJsonPrimitive.isString) {
            value.asString
        } else {
            value.toString()
        }

    /**
     * 从数据库重新构建连接、HTTP 工具与内置工具的非敏感摘要列表。
     *
     * @return 按分区整理并移除敏感字段的工具列表状态。
     */
    suspend fun content(): ToolSettingsContentState {
        val rawConnections = mConfigurations.connections()
        val rawTools = mConfigurations.tools()
        val boundCounts = rawTools.mapNotNull { it.connectionId }.groupingBy { it }.eachCount()
        // 逐个检查连接 URL 与本机凭据可用性，不将密钥正文放入 UI 模型。
        val connectionItems = rawConnections.map { connection ->
            val readiness = mToolStatus.connectionState(connection)
            val config = readiness.configuration ?: HttpToolConnection("")
            val hasCredential = readiness.hasCredential
            val missing = readiness.needsConfiguration
            ToolConnectionListItem(
                id = connection.id,
                name = connection.name,
                url = config.url,
                method = config.method,
                authMode = config.authMode,
                authHeader = config.authHeader,
                hasCredential = hasCredential,
                enabled = connection.enabled,
                needsConfiguration = missing,
                boundToolCount = boundCounts[connection.id] ?: 0,
            )
        }
        val connectionMap = connectionItems.associateBy { it.id }
        val toolItems = rawTools.map { tool ->
            val bound = tool.connectionId?.let(connectionMap::get)
            val missing = mToolStatus.needsConfiguration(
                kind = tool.kind,
                connectionEnabled = bound?.enabled == true,
                connectionMissing = bound?.needsConfiguration ?: true
            )
            HttpToolListItem(
                id = tool.id,
                name = tool.name,
                description = tool.description,
                kind = tool.kind,
                enabled = tool.enabled,
                connectionName = bound?.name,
                connectionMethod = bound?.method,
                needsConfiguration = missing,
            )
        }
        // 内置工具按统一顺序展示本地化默认名、自定义名及简要描述。
        val overrides = mConfigurations.overrides().associate { it.toolId to it.configJson }
        val definitions = mCatalog.registrations.map { registration ->
            val id = registration.specification.toolId
            mCatalog.resolve(id, overrides[id]).definition
        }
        val builtinItems = mCatalog.registrations.zip(definitions) { registration, definition ->
            val id = registration.specification.toolId
            val group = registration.specification.group
            val overrideObject = overrides[id]?.let {
                runCatching { ToolConfigCodec.parse(it) }.getOrNull()
            }
            val overrideData = overrides[id]?.let {
                runCatching { BuiltinToolOverrideCodec.decode(it) }.getOrNull()
            }
            BuiltinToolListItem(
                id = id,
                defaultLabelRes = registration.labelRes,
                customDisplayName = overrideData?.displayName?.takeIf { it.isNotBlank() },
                group = group,
                descriptionPreview = definition.description,
                resident = definition.resident.takeUnless { id == ToolDiscovery.ID },
                // 仅调整常驻偏好不标为已自定义，避免批量切换后满屏亮起内容覆写徽章。
                customized = overrideObject?.let(BuiltinToolOverrideCodec::hasContentOverride) == true,
            )
        }
        return ToolSettingsContentState(
            tools = toolItems,
            searchPresets = DefaultSearchToolPresets.all.map { preset ->
                SearchPresetItem(id = preset.tool.id, name = preset.connection.name)
            },
            connections = connectionItems,
            builtins = builtinItems,
            builtinUsage = builtinUsage(definitions),
        )
    }

    /** 仅重算当前策略与所选模型下的内置工具首轮开销，供内置页签返回刷新复用。 */
    suspend fun builtinUsage(): BuiltinToolUsage {
        val overrides = mConfigurations.overrides().associate { it.toolId to it.configJson }
        val definitions = mCatalog.registrations.map { registration ->
            val id = registration.specification.toolId
            mCatalog.resolve(id, overrides[id]).definition
        }
        return builtinUsage(definitions)
    }

    /** 只估算当前策略可见的内置声明，使用所选模型的协议与本地分词器。 */
    private suspend fun builtinUsage(definitions: List<AgentToolDefinition>): BuiltinToolUsage {
        val policy = mRuns.policy()
        val permissions = mRuns.toolPermissions(policy)
        // 策略禁用发现器或限额不足以完成“发现-执行-回复”链路时，运行期回退为直接声明。
        val discoveryAvailable = permissions.isEnabled(ToolDiscovery.ID) &&
            AgentRequestBudget.allowsDiscovery(policy)
        val available = definitions.filter(permissions::allows)
        val effective = if (discoveryAvailable) {
            available
        } else {
            available.filterNot { it.toolId == ToolDiscovery.ID }
        }
        val index = ToolDiscovery.builtinIndex(effective)
        val initial =
            ToolDiscovery.initialBuiltins(effective).map { ToolDiscovery.withIndex(it, index) }
        val resident = initial.count { it.toolId != ToolDiscovery.ID }
        val editable = definitions.filterNot { it.toolId == ToolDiscovery.ID }
        val defaultMap = mCatalog.registrations.associate {
            it.specification.toolId to it.specification.defaultResident
        }

        // 没有选中模型时使用通用协议及项目的离线估算器，不带入服务端配置或凭据。
        val provider = mModels.getSelectedProvider()
        val protocol = provider?.protocol ?: LLMProviderProtocol.OpenAICompatible
        val text = ToolWireRequest.declarationText(protocol, initial)
        return BuiltinToolUsage(
            residentCount = resident,
            onDemandCount = available.count { it.toolId != ToolDiscovery.ID } - resident,
            tokens = if (text.isEmpty()) 0 else mTokenizers.resolve(provider).countText(text),
            discoveryEnabled = discoveryAvailable,
            allResident = editable.isNotEmpty() && editable.all { it.resident },
            allOnDemand = editable.isNotEmpty() && editable.none { it.resident },
            isDefaultResidency = editable.all { it.resident == defaultMap[it.toolId] },
        )
    }

    /**
     * 将连接实体解析为结构化表单草稿。
     *
     * @param value 供编辑器读取的原始配置记录。
     * @param mode 新建、编辑或复制模式。
     * @return 不含凭据和请求头正文的连接草稿。
     */
    suspend fun buildConnectionEditor(
        value: ToolConnection,
        mode: ToolSettingsEditorMode,
    ): ToolSettingsDialogState.ConnectionEditor {
        // 解析连接配置并仅探测凭据存在性，完整保留原 maxResponseBytes 不做静默取整。
        val config = HttpToolConfigCodec.connection(value.configJson)
        val hasCredential = config.credentialRef?.let { mCredentials.read(it) != null } == true
        return ToolSettingsDialogState.ConnectionEditor(
            id = value.id,
            mode = mode,
            name = value.name,
            url = config.url,
            method = config.method,
            authMode = config.authMode,
            authHeader = config.authHeader,
            credentialRef = config.credentialRef,
            hasCredential = hasCredential,
            originalTimeoutMillis = config.timeoutMillis,
            timeoutSeconds = (config.timeoutMillis / 1000L).toString(),
            maxResponseBytes = config.maxResponseBytes,
            queryParams = config.query.map { (k, v) -> KeyValueDraft(key = k, value = v) },
            savedHeaderNames = if (mode == ToolSettingsEditorMode.Edit) config.headers.keys.toList() else emptyList(),
            enabled = value.enabled,
        )
    }

    /**
     * 将工具实体解析为结构化表单草稿。
     *
     * @param value 供编辑器读取的原始配置记录。
     * @param mode 新建、编辑或复制模式。
     * @return 含参数约束和映射配置的工具草稿。
     */
    fun buildToolEditor(
        value: ToolDefinition,
        mode: ToolSettingsEditorMode,
    ): ToolSettingsDialogState.ToolEditor {
        // 格式化 Schema 与静态请求体供独立代码编辑器使用，并派生参数摘要标签。
        val prettyParams = runCatching {
            ToolConfigCodec.pretty(ToolConfigCodec.parse(value.parametersJson))
        }.getOrDefault(value.parametersJson)
        val mapping = runCatching { HttpToolConfigCodec.mapping(value.mappingJson) }
            .getOrDefault(HttpToolMapping())
        val prettyBody = runCatching { ToolConfigCodec.pretty(mapping.body) }.getOrDefault("{}")
        return ToolSettingsDialogState.ToolEditor(
            id = value.id,
            mode = mode,
            kind = value.kind,
            name = value.name,
            description = value.description,
            connectionId = value.connectionId,
            parametersJson = prettyParams,
            parameterSummary = summarizeSchema(prettyParams),
            searchMode = if (mode == ToolSettingsEditorMode.Copy && mapping.searchMode == SearchMode.Automatic)
                SearchMode.Manual else mapping.searchMode,
            format = mapping.format,
            html = mapping.html?.let { rules ->
                HtmlDraft(
                    item = rules.item, empty = rules.empty, challenge = rules.challenge,
                    fields = rules.fields.map { (name, rule) -> HtmlFieldDraft(name, rule) }
                )
            } ?: HtmlDraft(),
            responsePath = mapping.responsePath,
            errorPath = mapping.errorPath.orEmpty(),
            nextCursorPath = mapping.nextCursorPath.orEmpty(),
            bodyJson = prettyBody,
            bindings = mapping.bindings.map {
                HttpBindingDraft(
                    argument = it.argument,
                    target = it.target,
                    path = it.path
                )
            },
            fields = mapping.fields.map { (k, v) -> KeyValueDraft(key = k, value = v) },
            enabled = value.enabled,
        )
    }

}
