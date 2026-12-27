package me.kafuuneko.rpclient.feature.llmprovideredit

import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.llmprovideredit.model.CredentialEditMode
import me.kafuuneko.rpclient.feature.llmprovideredit.model.LLMProviderCredentialResolver
import me.kafuuneko.rpclient.feature.llmprovideredit.model.LLMProviderEditForm
import me.kafuuneko.rpclient.feature.llmprovideredit.model.ProviderPreset
import me.kafuuneko.rpclient.feature.llmprovideredit.model.filterForSearch
import me.kafuuneko.rpclient.feature.llmprovideredit.model.hasUnsavedChangesFrom
import me.kafuuneko.rpclient.feature.llmprovideredit.model.headerPreview
import me.kafuuneko.rpclient.feature.llmprovideredit.model.toEditForm
import me.kafuuneko.rpclient.feature.llmprovideredit.model.toRequestExtensionsState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditContextLimitState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditDialogState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditLoadState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditMode
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditModelCatalogState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditTestState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiIntent
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditUiState
import me.kafuuneko.rpclient.feature.llmprovideredit.presentation.LLMProviderEditViewEvent
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.llm.GenerationFailure
import me.kafuuneko.rpclient.libs.llm.ImageInputCapabilityResolver
import me.kafuuneko.rpclient.libs.llm.LLMClientFactory
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.LocalNetworkPermissionStore
import me.kafuuneko.rpclient.libs.llm.classifyGenerationFailure
import me.kafuuneko.rpclient.libs.llm.mayRequireLocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.resolveKnownProviderApiKeyUrl
import me.kafuuneko.rpclient.libs.llm.adapter.CLIENT_IMAGE_OPTIONS_KEY
import me.kafuuneko.rpclient.libs.llm.adapter.hasValidOpenRouterRoutingPreferences
import me.kafuuneko.rpclient.libs.llm.adapter.validateRequestBodyPatch
import me.kafuuneko.rpclient.libs.llm.adapter.withImageQuality
import me.kafuuneko.rpclient.libs.llm.adapter.withOpenRouterFallbacks
import me.kafuuneko.rpclient.libs.llm.adapter.withOpenRouterPreferredProvider
import me.kafuuneko.rpclient.libs.llm.adapter.withOpenRouterPreferredProviderEnabled
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogRepository
import me.kafuuneko.rpclient.libs.llm.catalog.classifyModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.model.ImageInputSetting
import me.kafuuneko.rpclient.libs.llm.model.ImageTokenEstimatorType
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderCapabilities
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderConfig
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.entity.MAX_TOKEN_ESTIMATE_RESERVE_PERCENT
import me.kafuuneko.rpclient.libs.room.entity.MIN_TOKEN_ESTIMATE_RESERVE_PERCENT
import me.kafuuneko.rpclient.libs.room.entity.toConfig
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.model.resolveLocalNetworkBannerState
import me.kafuuneko.rpclient.utils.formatJsonPretty
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 模型配置编辑页状态持有者。
 *
 * 核心职责：
 * - 管理模型提供商全量配置（基础信息、协议类型、Base URL、认证凭据、模型名称、生成参数、Token 预算等）；
 * - 维护预设模板（Provider Preset）的一键套用与能力参数（Capabilities）自动适配；
 * - 调度模型目录与上下文检测，用户可以将服务声明填入预算字段。
 * - 提供即时连通性测试（Test Connectivity）及结果渲染；
 * - 管理请求头与请求体补丁（RequestBodyPatch）JSON 格式校验与 OpenRouter 路由偏好快捷配置；
 * - 安全管理 API Key 临时替换态与敏感内存清理。
 */
class LLMProviderEditViewModel :
    CoreViewModelWithEvent<LLMProviderEditUiIntent, LLMProviderEditUiState>(
        LLMProviderEditUiState.None
    ), KoinComponent {
    private val mLLMRepository by inject<LLMRepository>()
    private val mLLMClientFactory by inject<LLMClientFactory>()
    private val mModelCatalogRepository by inject<LLMModelCatalogRepository>()

    /** 当前连接测试任务；重复测试或离开页面时用于取消旧请求。 */
    private var mTestJob: Job? = null

    /** 模型目录查询与生成测试互不替代，因此使用独立任务管理取消。 */
    private val mImageCapabilities by inject<ImageInputCapabilityResolver>()
    private var mModelCatalogJob: Job? = null
    private var mContextDetectionJob: Job? = null
    private var mApiKeyReplacement: String? = null
    private var mInitialApiKey = ""
    private var mInitialCustomHeaders = ""
    private var mReplacementCustomHeaders = ""
    private val mLocalNetworkPermissionStore by inject<LocalNetworkPermissionStore>()
    private var mLocalNetworkAccess = LocalNetworkAccess.Available

    /** 初始化编辑页，依据传入的提供商 ID 读取配置或展示空白创建表单。 */
    @UiIntentObserver(LLMProviderEditUiIntent.Init::class)
    private suspend fun onInit(intent: LLMProviderEditUiIntent.Init) {
        if (!isStateOf<LLMProviderEditUiState.None>()) return
        val provider = intent.providerId?.let { mLLMRepository.getProviderById(it) }
        mInitialApiKey = provider?.apiKey.orEmpty()
        mInitialCustomHeaders = provider?.customHeadersJson.orEmpty()
        val form = provider?.toEditForm() ?: LLMProviderEditForm()
        LLMProviderEditUiState.Normal(
            mode = if (provider == null) LLMProviderEditMode.Create else LLMProviderEditMode.Edit,
            form = form,
            showImageTokenEstimator = form.canEstimateImages(),
            localNetworkBannerState = form.toLocalNetworkBannerState(mLocalNetworkAccess),
            canCreateApiKey = form.resolveApiKeyCreationUrl() != null,
            requestExtensionsState = form.toRequestExtensionsState(),
        ).setup()
    }

    /**
     * 同步系统局域网权限并刷新模型编辑页的授权入口。
     * @param intent 页面宿主上报的系统权限说明标记。
     */
    @UiIntentObserver(LLMProviderEditUiIntent.LocalNetworkPermissionChanged::class)
    private suspend fun onLocalNetworkPermissionChanged(
        intent: LLMProviderEditUiIntent.LocalNetworkPermissionChanged,
    ) {
        // 权限回调可能先于页面初始化，加载完成后也使用这份快照。
        val access = mLocalNetworkPermissionStore.sync(showRationale = intent.showRationale)
        mLocalNetworkAccess = access
        val state = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        state.copy(
            localNetworkBannerState = state.form.toLocalNetworkBannerState(access),
        ).setup()
    }

    /**
     * 根据授权记录及用户选择，发起局域网权限请求或打开系统设置。
     * @param intent 用户选择的授权入口。
     */
    @UiIntentObserver(LLMProviderEditUiIntent.AllowLocalNetwork::class)
    private fun onAllowLocalNetwork(intent: LLMProviderEditUiIntent.AllowLocalNetwork) {
        val state = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        val banner = state.localNetworkBannerState as? LocalNetworkBannerState.Visible ?: return
        LLMProviderEditViewEvent.RequestLocalNetworkAccess(
            openSettings = intent.openSettings || banner.openSettings,
        ).tryEmit()
    }

    /** 处理返回操作，检查未保存修改并弹出二次确认弹窗。 */
    @UiIntentObserver(LLMProviderEditUiIntent.Back::class)
    private fun onBack() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        if (uiState.loadState is LLMProviderEditLoadState.Saving) return
        // 页面退出确认期间不继续执行网络操作，已完成的建议仍可采用。
        cancelNetworkTasks()
        // 存在未保存修改时弹出防误退确认弹窗
        if (uiState.form.hasUnsavedChangesFrom(uiState.initialForm)) {
            uiState.copy(
                testState = LLMProviderEditTestState.None,
                modelCatalogState = if (
                    uiState.modelCatalogState is LLMProviderEditModelCatalogState.Loading
                ) {
                    LLMProviderEditModelCatalogState.Idle
                } else {
                    uiState.modelCatalogState
                },
                contextLimitState = if (uiState.contextLimitState == LLMProviderEditContextLimitState.Loading) {
                    LLMProviderEditContextLimitState.Idle
                } else {
                    uiState.contextLimitState
                },
                dialogState = LLMProviderEditDialogState.UnsavedChangesConfirm,
            ).setup()
            return
        }
        finishPage()
    }

    /** 套用内置服务商预设模板（如 OpenAI、Claude、Gemini、OpenRouter 等）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ApplyPresetTemplate::class)
    private fun onApplyPresetTemplate(intent: LLMProviderEditUiIntent.ApplyPresetTemplate) {
        val preset = intent.preset
        // 获取协议对应的默认能力开关（如是否默认发送 temperature/top_p）
        val capabilities = LLMProviderCapabilities.forProtocol(preset.protocol)
        val formattedPatch = formatJsonPretty(preset.defaultRequestBodyPatchJson).ifBlank { "{}" }
        // 更新表单字段并重置模型目录状态
        updateForm(invalidateModelCatalog = true) {
            copy(
                name = if (name.isBlank() || ProviderPreset.entries.any { providerPreset -> providerPreset.displayName == name }) preset.displayName else name,
                providerType = preset.providerType,
                protocol = preset.protocol,
                baseUrl = preset.baseUrl,
                model = preset.defaultModel,
                requestBodyPatchJson = formattedPatch,
                sendTemperature = capabilities.defaultSendTemperature,
                sendTopP = capabilities.defaultSendTopP,
                localTokenEstimatorType = preset.defaultLocalTokenEstimatorType,
                imageTokenEstimatorType = ImageTokenEstimatorType.Automatic,
                useServerReportedUsage = preset.defaultUseServerReportedUsage,
            )
        }
    }

    /** 保存图片预估类别，不改变实际发送参数。 */
    @UiIntentObserver(LLMProviderEditUiIntent.SelectImageTokenEstimator::class)
    private fun onSelectImageTokenEstimator(intent: LLMProviderEditUiIntent.SelectImageTokenEstimator) =
        updateForm { copy(imageTokenEstimatorType = intent.value) }

    /** 修改通用图片画质，估算与发送共同读取同一份模型配置。 */
    @UiIntentObserver(LLMProviderEditUiIntent.SelectImageQuality::class)
    private fun onSelectImageQuality(intent: LLMProviderEditUiIntent.SelectImageQuality) {
        val form = getOrNull<LLMProviderEditUiState.Normal>()?.form ?: return
        val updated = runCatching { form.requestBodyPatchJson.withImageQuality(intent.value) }
            .getOrElse {
                AppViewEvent.PopupToastMessageByResId(R.string.request_body_patch_invalid).tryEmit()
                return
            }
        updateForm { copy(requestBodyPatchJson = updated) }
    }

    /** 切换能力时保留原类别，只更新可选状态。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeImageInput::class)
    private fun onChangeImageInput(intent: LLMProviderEditUiIntent.ChangeImageInput) =
        updateForm { copy(imageInputSetting = intent.value) }

    /**
     * 用户覆盖原生工具能力，不触发额外付费探测。
     *
     * @param intent 当前模型的工具调用能力选项。
     */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeToolCalling::class)
    private fun onChangeToolCalling(intent: LLMProviderEditUiIntent.ChangeToolCalling) =
        updateForm { copy(toolCallingSetting = intent.value) }

    /** 修改模型配置显示名称。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeName::class)
    private fun onChangeName(intent: LLMProviderEditUiIntent.ChangeName) =
        updateForm { copy(name = intent.value) }

    /** 修改服务提供商类型（Provider Type）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeProviderType::class)
    private fun onChangeProviderType(intent: LLMProviderEditUiIntent.ChangeProviderType) =
        updateForm(invalidateModelCatalog = true) {
            copy(providerType = intent.value)
        }

    /**
     * 修改通信协议，切换 Gemini 接口时同步尚未自定义的模板字段。
     * @param intent 用户选择的目标协议。
     */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeProtocol::class)
    private fun onChangeProtocol(intent: LLMProviderEditUiIntent.ChangeProtocol) {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        if (uiState.form.protocol == intent.value) return
        updateForm(invalidateModelCatalog = true) {
            val capabilities = LLMProviderCapabilities.forProtocol(intent.value)
            val geminiPresets = listOf(ProviderPreset.Gemini, ProviderPreset.GeminiInteractions)
            val previousPreset = geminiPresets.firstOrNull { it.protocol == protocol }
            val nextPreset = geminiPresets.firstOrNull { it.protocol == intent.value }
            val switchesGeminiProtocol = previousPreset != null && nextPreset != null &&
                previousPreset != nextPreset
            // 两个 Gemini 接口来回切换时，只转换可识别的模板值，保留自定义网关和参数。
            val usesDefaultBaseUrl = baseUrl.trim().trimEnd('/') == previousPreset?.baseUrl
            val migratedPatchJson = if (previousPreset != null && nextPreset != null &&
                switchesGeminiProtocol
            ) {
                migrateGeminiDefaultPatchOrNull(
                    currentPatchJson = requestBodyPatchJson,
                    previousDefaultPatchJson = previousPreset.defaultRequestBodyPatchJson,
                    nextDefaultPatchJson = nextPreset.defaultRequestBodyPatchJson,
                )
            } else null
            copy(
                protocol = intent.value,
                baseUrl = nextPreset?.baseUrl
                    ?.takeIf { switchesGeminiProtocol && usesDefaultBaseUrl } ?: baseUrl,
                requestBodyPatchJson = migratedPatchJson ?: requestBodyPatchJson,
                sendTemperature = capabilities.defaultSendTemperature,
                sendTopP = capabilities.defaultSendTopP,
            )
        }
    }

    /**
     * 切换 Gemini 默认协议补丁，同时保留独立于协议的客户端图片选项。
     * @param currentPatchJson 当前表单补丁，空白等同于空对象。
     * @param previousDefaultPatchJson 原协议的默认补丁。
     * @param nextDefaultPatchJson 目标协议的默认补丁。
     * @return 迁移后的补丁；自定义或无效补丁返回 null，交由原有校验处理。
     */
    private fun migrateGeminiDefaultPatchOrNull(
        currentPatchJson: String,
        previousDefaultPatchJson: String,
        nextDefaultPatchJson: String,
    ): String? = runCatching {
        // 客户端选项不会发送到服务端，不能影响协议模板的识别。
        val current = JsonParser.parseString(currentPatchJson.ifBlank { "{}" }).asJsonObject
        val clientOptions = current.remove(CLIENT_IMAGE_OPTIONS_KEY)
        val previousDefault = JsonParser.parseString(previousDefaultPatchJson).asJsonObject
        if (current != previousDefault) return@runCatching null
        val nextDefault = JsonParser.parseString(nextDefaultPatchJson).asJsonObject
        if (clientOptions != null) nextDefault.add(CLIENT_IMAGE_OPTIONS_KEY, clientOptions)
        formatJsonPretty(nextDefault.toString()).ifBlank { "{}" }
    }.getOrNull()

    /** 修改接口基础地址（Base URL）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeBaseUrl::class)
    private fun onChangeBaseUrl(intent: LLMProviderEditUiIntent.ChangeBaseUrl) =
        updateForm(invalidateModelCatalog = true) {
            copy(baseUrl = intent.value)
        }

    /** 弹出 API Key 凭据编辑弹窗。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ShowApiKeyEditor::class)
    private fun onShowApiKeyEditor() = showDialog(LLMProviderEditDialogState.ApiKeyEditor)

    /** 打开当前已知官方服务商的 API Key 创建页；自定义地址或已有密钥时不执行跳转。 */
    @UiIntentObserver(LLMProviderEditUiIntent.OpenApiKeyCreation::class)
    private fun onOpenApiKeyCreation() {
        val state = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        val url = state.form.resolveApiKeyCreationUrl() ?: return
        LLMProviderEditViewEvent.OpenExternalUrl(url).tryEmit()
    }

    /** 确认替换为新的 API Key。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ConfirmApiKeyReplacement::class)
    private fun onConfirmApiKeyReplacement(
        intent: LLMProviderEditUiIntent.ConfirmApiKeyReplacement,
    ) {
        if (intent.value.isBlank()) {
            AppViewEvent.PopupToastMessageByResId(R.string.api_key_required).tryEmit()
            return
        }
        mApiKeyReplacement = intent.value
        updateForm(invalidateModelCatalog = true) {
            copy(apiKeyEditMode = CredentialEditMode.Replace)
        }
        closeDialog()
    }

    /** 清空当前已配置的 API Key。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ClearApiKey::class)
    private fun onClearApiKey() {
        mApiKeyReplacement = null
        updateForm(invalidateModelCatalog = true) {
            copy(apiKeyEditMode = CredentialEditMode.Clear)
        }
    }

    /** 保持已持久化的原 API Key 不变。 */
    @UiIntentObserver(LLMProviderEditUiIntent.KeepExistingApiKey::class)
    private fun onKeepExistingApiKey() {
        mApiKeyReplacement = null
        updateForm(invalidateModelCatalog = true) {
            copy(apiKeyEditMode = CredentialEditMode.KeepExisting)
        }
    }

    /** 手动修改目标模型标识名称（Model）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeModel::class)
    private fun onChangeModel(intent: LLMProviderEditUiIntent.ChangeModel) =
        updateForm { copy(model = intent.value) }

    /** 在线拉取服务商支持的全部可用模型目录。 */
    @UiIntentObserver(LLMProviderEditUiIntent.QueryModels::class)
    private fun onQueryModels() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        if (mModelCatalogJob?.isActive == true) return
        // 校验 Base URL 与认证参数
        val provider = uiState.form.toCatalogConfigOrNullWithToast() ?: return
        // 进入模型目录拉取中状态
        uiState.copy(modelCatalogState = LLMProviderEditModelCatalogState.Loading).setup()
        mModelCatalogJob = viewModelScope.launch {
            val runningJob = currentCoroutineContext()[Job]
            try {
                // 在 IO 线程请求接口获取模型列表
                val models = withContext(Dispatchers.IO) {
                    mModelCatalogRepository.listModels(provider)
                }
                val latestState = getOrNull<LLMProviderEditUiState.Normal>() ?: return@launch
                // 目录提供有效建议时可替换旧失败，进行中的检测和已有建议优先保留。
                val contextLimitState = when (val previous = latestState.contextLimitState) {
                    LLMProviderEditContextLimitState.Idle ->
                        catalogContextLimitState(models, latestState.form.model)

                    LLMProviderEditContextLimitState.Unavailable,
                    is LLMProviderEditContextLimitState.Failed -> {
                        val catalogLimit = catalogContextLimitState(models, latestState.form.model)
                        if (catalogLimit is LLMProviderEditContextLimitState.Available) catalogLimit
                        else previous
                    }

                    LLMProviderEditContextLimitState.Loading,
                    is LLMProviderEditContextLimitState.Available -> previous
                }
                latestState.copy(
                    showImageTokenEstimator = latestState.form.canEstimateImages(),
                    modelCatalogState = LLMProviderEditModelCatalogState.Loaded(models = models),
                    contextLimitState = contextLimitState,
                ).setup()
            } catch (_: CancellationException) {
                // 用户主动取消或修改连接配置时，不应显示查询失败
            } catch (throwable: Throwable) {
                // 分类错误类型并展示对应的失败状态
                val failure = classifyModelCatalogFailure(throwable) ?: return@launch
                val latestState = getOrNull<LLMProviderEditUiState.Normal>() ?: return@launch
                latestState.copy(modelCatalogState = LLMProviderEditModelCatalogState.Failed(failure = failure))
                    .setup()
            } finally {
                if (mModelCatalogJob === runningJob) mModelCatalogJob = null
            }
        }
    }

    /** 取消当前正在执行的模型目录查询任务。 */
    @UiIntentObserver(LLMProviderEditUiIntent.CancelModelQuery::class)
    private fun onCancelModelQuery() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        cancelModelCatalogQuery()
        if (uiState.modelCatalogState is LLMProviderEditModelCatalogState.Loading) {
            uiState.copy(modelCatalogState = LLMProviderEditModelCatalogState.Idle).setup()
        }
    }

    /** 打开可用模型选择弹窗。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ShowModelPicker::class)
    private fun onShowModelPicker() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        val catalogState = uiState.modelCatalogState
            as? LLMProviderEditModelCatalogState.Loaded
            ?: return
        if (catalogState.models.isEmpty()) return
        uiState.copy(
            dialogState = LLMProviderEditDialogState.ModelPicker(
                searchQuery = "",
                items = catalogState.models,
            ),
        ).setup()
    }

    /** 在模型选择弹窗中根据关键词过滤模型。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeModelSearch::class)
    private fun onChangeModelSearch(intent: LLMProviderEditUiIntent.ChangeModelSearch) {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        val dialogState = uiState.dialogState
            as? LLMProviderEditDialogState.ModelPicker
            ?: return
        val models = (
            uiState.modelCatalogState as? LLMProviderEditModelCatalogState.Loaded
            )?.models ?: return
        uiState.copy(
            dialogState = dialogState.copy(
                searchQuery = intent.value,
                items = models.filterForSearch(intent.value),
            ),
        ).setup()
    }

    /** 在弹窗中选中某个模型并填入表单。 */
    @UiIntentObserver(LLMProviderEditUiIntent.SelectAvailableModel::class)
    private fun onSelectAvailableModel(intent: LLMProviderEditUiIntent.SelectAvailableModel) {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        if (uiState.dialogState !is LLMProviderEditDialogState.ModelPicker) return
        updateForm { copy(model = intent.modelId) }
        closeDialog()
    }

    /** 打开自定义 HTTP Header 编辑弹窗。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ShowCustomHeadersEditor::class)
    private fun onShowCustomHeadersEditor() {
        showDialog(LLMProviderEditDialogState.CustomHeadersEditor)
    }

    /**
     * 用户主动编辑时才为弹窗局部文本框提供原文，不写入页面或可恢复状态。
     * @return 当前有效的请求头，弹窗未打开时为空。
     */
    internal fun customHeadersForEditor(): String {
        val state = getOrNull<LLMProviderEditUiState.Normal>() ?: return ""
        if (state.dialogState != LLMProviderEditDialogState.CustomHeadersEditor) return ""
        return formatJsonPretty(state.form.resolveCustomHeaders())
    }

    /** 确认替换自定义 Header JSON 内容。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ConfirmCustomHeadersReplacement::class)
    private fun onConfirmCustomHeadersReplacement(
        intent: LLMProviderEditUiIntent.ConfirmCustomHeadersReplacement,
    ) {
        val isObject = runCatching {
            JsonParser.parseString(intent.value).isJsonObject
        }.getOrDefault(defaultValue = false)
        if (!isObject) {
            AppViewEvent.PopupToastMessageByResId(R.string.custom_headers_json_invalid).tryEmit()
            return
        }
        // 只有校验通过后才替换私有草稿，预览不参与实际请求。
        mReplacementCustomHeaders = formatJsonPretty(intent.value)
        updateForm(invalidateModelCatalog = true) {
            copy(
                customHeadersEditMode = CredentialEditMode.Replace,
                customHeadersPreview = headerPreview(mReplacementCustomHeaders),
            )
        }
        closeDialog()
    }

    /** 清空自定义 Header。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ClearCustomHeaders::class)
    private fun onClearCustomHeaders() {
        mReplacementCustomHeaders = ""
        updateForm(invalidateModelCatalog = true) {
            copy(
                customHeadersEditMode = CredentialEditMode.Clear,
                customHeadersPreview = "",
            )
        }
    }

    /** 保留已持久化的自定义 Header 不变。 */
    @UiIntentObserver(LLMProviderEditUiIntent.KeepExistingCustomHeaders::class)
    private fun onKeepExistingCustomHeaders() {
        mReplacementCustomHeaders = ""
        updateForm(invalidateModelCatalog = true) {
            copy(
                customHeadersEditMode = CredentialEditMode.KeepExisting,
                customHeadersPreview = headerPreview(mInitialCustomHeaders),
            )
        }
    }

    /** 打开请求体补丁（RequestBodyPatch）编辑弹窗。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ShowRequestBodyPatchDialog::class)
    private fun onShowRequestBodyPatchDialog() {
        val form = getOrNull<LLMProviderEditUiState.Normal>()?.form ?: return
        showDialog(LLMProviderEditDialogState.RequestBodyPatchEditor(form.requestBodyPatchJson))
    }

    /** 校验并确认回写请求体补丁 JSON 字符串。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ConfirmRequestBodyPatch::class)
    private fun onConfirmRequestBodyPatch(intent: LLMProviderEditUiIntent.ConfirmRequestBodyPatch) {
        val form = getOrNull<LLMProviderEditUiState.Normal>()?.form ?: return
        val value = intent.value.trim().ifBlank { "{}" }
        // 校验补丁是否覆盖受保护的协议保留字段
        if (validateRequestBodyPatch(
                patchJson = value,
                protocol = form.protocol,
            ).isFailure
        ) {
            AppViewEvent.PopupToastMessageByResId(R.string.request_body_patch_invalid).tryEmit()
            return
        }
        // 校验 OpenRouter 专属路由配置合法性
        if (form.providerType == LLMProviderType.OpenRouter
            && !value.hasValidOpenRouterRoutingPreferences()
        ) {
            AppViewEvent.PopupToastMessageByResId(R.string.request_body_patch_invalid).tryEmit()
            return
        }
        val formatted = formatJsonPretty(value).ifBlank { "{}" }
        updateForm {
            copy(requestBodyPatchJson = formatted)
        }
        closeDialog()
    }

    /** 切换 OpenRouter 优先提供商（Preferred Provider）开关。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ToggleOpenRouterPreferredProvider::class)
    private fun onToggleOpenRouterPreferredProvider(
        intent: LLMProviderEditUiIntent.ToggleOpenRouterPreferredProvider,
    ) = updateForm {
        val updated = formatJsonPretty(
            raw = requestBodyPatchJson.withOpenRouterPreferredProviderEnabled(intent.value),
        ).ifBlank { "{}" }
        copy(requestBodyPatchJson = updated)
    }

    /** 修改 OpenRouter 优先提供商名称。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeOpenRouterPreferredProvider::class)
    private fun onChangeOpenRouterPreferredProvider(
        intent: LLMProviderEditUiIntent.ChangeOpenRouterPreferredProvider,
    ) = updateForm {
        val updated = formatJsonPretty(
            raw = requestBodyPatchJson.withOpenRouterPreferredProvider(intent.value),
        ).ifBlank { "{}" }
        copy(requestBodyPatchJson = updated)
    }

    /** 切换 OpenRouter 允许回退（Allow Fallbacks）开关。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ToggleOpenRouterFallbacks::class)
    private fun onToggleOpenRouterFallbacks(
        intent: LLMProviderEditUiIntent.ToggleOpenRouterFallbacks,
    ) = updateForm {
        val updated =
            formatJsonPretty(requestBodyPatchJson.withOpenRouterFallbacks(intent.value)).ifBlank { "{}" }
        copy(requestBodyPatchJson = updated)
    }

    /** 修改采样温度（Temperature）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeTemperature::class)
    private fun onChangeTemperature(intent: LLMProviderEditUiIntent.ChangeTemperature) =
        updateForm { copy(temperature = intent.value) }

    /** 修改核采样概率（Top P）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeTopP::class)
    private fun onChangeTopP(intent: LLMProviderEditUiIntent.ChangeTopP) =
        updateForm { copy(topP = intent.value) }

    /** 修改单次最大生成 Token 数（Max Tokens）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeMaxTokens::class)
    private fun onChangeMaxTokens(intent: LLMProviderEditUiIntent.ChangeMaxTokens) =
        updateForm { copy(maxTokens = intent.value) }

    /** 修改模型上下文总窗口大小（Context Tokens）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeContextTokens::class)
    private fun onChangeContextTokens(intent: LLMProviderEditUiIntent.ChangeContextTokens) =
        updateForm { copy(contextTokens = intent.value) }

    /** 查询表单当前模型的上下文来源与上限，用户确认后才会采用。 */
    @UiIntentObserver(LLMProviderEditUiIntent.DetectContextLimit::class)
    private fun onDetectContextLimit() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        if (mContextDetectionJob?.isActive == true) return
        val provider = uiState.form.toCatalogConfigOrNullWithToast() ?: return
        if (provider.model.isBlank()) {
            AppViewEvent.PopupToastMessageByResId(R.string.model_name_required).tryEmit()
            return
        }

        // 限制候选接口的总等待时长，表单仍可编辑或保存。
        uiState.copy(contextLimitState = LLMProviderEditContextLimitState.Loading).setup()
        mContextDetectionJob = viewModelScope.launch {
            val runningJob = currentCoroutineContext()[Job]
            try {
                val state = detectContextLimit(provider)
                val current = getOrNull<LLMProviderEditUiState.Normal>() ?: return@launch
                // 切换模型、连接身份或离开页面时，旧结果不能写回当前表单。
                if (mContextDetectionJob === runningJob) current.copy(contextLimitState = state)
                    .setup()
            } finally {
                if (mContextDetectionJob === runningJob) mContextDetectionJob = null
            }
        }
    }

    /**
     * 读取上下文建议并把网络结果折叠为可渲染的编辑状态。
     * @param provider 启动检测时的连接与模型快照。
     * @return 建议值、未提供或经过分类的失败。
     */
    private suspend fun detectContextLimit(provider: LLMProviderConfig): LLMProviderEditContextLimitState {
        return try {
            // 多个候选端点共用一次检测时限，避免逐个等待拖住表单。
            val limit = withTimeout(15_000) {
                withContext(Dispatchers.IO) { mModelCatalogRepository.detectContextLimit(provider) }
            }
            if (limit == null) LLMProviderEditContextLimitState.Unavailable
            else LLMProviderEditContextLimitState.Available(limit)
        } catch (_: TimeoutCancellationException) {
            LLMProviderEditContextLimitState.Failed(LLMModelCatalogFailure.Network)
        } catch (error: Exception) {
            // 未实现探测端点等同于未提供建议，连接和鉴权失败仍需提示。
            val failure = classifyModelCatalogFailure(error) ?: throw error
            if (failure == LLMModelCatalogFailure.UnsupportedEndpoint) {
                LLMProviderEditContextLimitState.Unavailable
            } else {
                LLMProviderEditContextLimitState.Failed(failure)
            }
        }
    }

    /** 用选定建议填充预算，保留用户单独设置的输出预留。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ApplyDetectedContextLimit::class)
    private fun onApplyDetectedContextLimit() {
        val state = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        val available =
            state.contextLimitState as? LLMProviderEditContextLimitState.Available ?: return
        val replyTokens = state.form.maxTokens.trim().toIntOrNull()
        if (replyTokens != null && replyTokens >= available.limit.tokens) {
            AppViewEvent.PopupToastMessageByResId(R.string.max_tokens_must_be_less_than_context)
                .tryEmit()
            return
        }
        updateForm { copy(contextTokens = available.limit.tokens.toString()) }
    }

    /** 修改 Token 估算预留比例（Token Estimate Reserve Percent）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeTokenEstimateReservePercent::class)
    private fun onChangeTokenEstimateReservePercent(
        intent: LLMProviderEditUiIntent.ChangeTokenEstimateReservePercent,
    ) = updateForm { copy(tokenEstimateReservePercent = intent.value) }

    /** 固定本地 Token 预估器，手动选择会优先于模型与协议自动识别。 */
    @UiIntentObserver(LLMProviderEditUiIntent.SelectLocalTokenEstimator::class)
    private fun onSelectLocalTokenEstimator(
        intent: LLMProviderEditUiIntent.SelectLocalTokenEstimator,
    ) = updateForm { copy(localTokenEstimatorType = intent.value) }

    /** 切换是否在请求中显式携带 Temperature 参数。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ToggleSendTemperature::class)
    private fun onToggleSendTemperature(intent: LLMProviderEditUiIntent.ToggleSendTemperature) =
        updateForm { copy(sendTemperature = intent.value) }

    /** 切换是否在请求中显式携带 Top P 参数。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ToggleSendTopP::class)
    private fun onToggleSendTopP(intent: LLMProviderEditUiIntent.ToggleSendTopP) =
        updateForm { copy(sendTopP = intent.value) }

    /** 切换是否优先采用服务端上报的 Token 用量。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ToggleUseServerReportedUsage::class)
    private fun onToggleUseServerReportedUsage(
        intent: LLMProviderEditUiIntent.ToggleUseServerReportedUsage,
    ) = updateForm { copy(useServerReportedUsage = intent.value) }

    /** 选择 Prompt 提示词后处理模式（如角色名转换、格式剥离等）。 */
    @UiIntentObserver(LLMProviderEditUiIntent.SelectPostProcessingMode::class)
    private fun onSelectPostProcessingMode(
        intent: LLMProviderEditUiIntent.SelectPostProcessingMode,
    ) = updateForm { copy(promptPostProcessingMode = intent.value) }

    /** 切换全局启用/停用状态。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ToggleEnabled::class)
    private fun onToggleEnabled(intent: LLMProviderEditUiIntent.ToggleEnabled) =
        updateForm { copy(isEnabled = intent.value) }

    /** 更新模型级系统指令，沿用表单的未保存变更保护。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ChangeSystemPrompt::class)
    private fun onChangeSystemPrompt(intent: LLMProviderEditUiIntent.ChangeSystemPrompt) =
        updateForm { copy(systemPrompt = intent.value) }

    /** 校验完整表单并保存配置至数据库。 */
    @UiIntentObserver(LLMProviderEditUiIntent.SaveClick::class)
    private suspend fun onSaveClick() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        val provider = uiState.form.toProviderOrNullWithToast() ?: return
        cancelNetworkTasks()
        uiState.copy(loadState = LLMProviderEditLoadState.Saving).setup()
        withContext(Dispatchers.IO) { mLLMRepository.saveProvider(provider) }
        AppViewEvent.PopupToastMessageByResId(
            message = if (uiState.mode == LLMProviderEditMode.Create) R.string.model_created else R.string.model_saved,
        ).tryEmit()
        finishPage()
    }

    /** 发起即时连通性测试，发送短提示词验证模型接口连通性与凭据正确性。 */
    @UiIntentObserver(LLMProviderEditUiIntent.TestClick::class)
    private fun onTestClick() {
        if (!isStateOf<LLMProviderEditUiState.Normal>()) return
        if (mTestJob?.isActive == true) return
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        // 校验表单基本连接参数
        val provider = uiState.form.toProviderOrNullWithToast() ?: return
        uiState.copy(testState = LLMProviderEditTestState.Testing).setup()
        mTestJob = viewModelScope.launch {
            val runningJob = currentCoroutineContext()[Job]
            try {
                // 在 IO 线程创建 Client 发送测试探针
                val response = withContext(Dispatchers.IO) {
                    mLLMClientFactory.create(provider.toConfig()).generate(
                        message = "Please reply with a short English sentence: Model test successful.",
                    )
                }
                val latestState = getOrNull<LLMProviderEditUiState.Normal>() ?: return@launch
                // 测试成功，展示模型响应内容
                latestState.copy(
                    testState = LLMProviderEditTestState.Success(
                        message = response.content.takeIf { text -> text.isNotBlank() },
                    ),
                ).setup()
            } catch (_: CancellationException) {
                // 用户主动取消测试属于正常操作，不展示失败
            } catch (throwable: Throwable) {
                val failure = classifyGenerationFailure(throwable) ?: return@launch
                val latestState = getOrNull<LLMProviderEditUiState.Normal>() ?: return@launch
                // 测试失败，保留网络故障标记以便 Android 17 提示局域网权限
                latestState.copy(
                    testState = LLMProviderEditTestState.Failed(
                        isNetworkFailure = failure == GenerationFailure.Network,
                    ),
                ).setup()
            } finally {
                if (mTestJob === runningJob) mTestJob = null
            }
        }
    }

    /** 取消当前正在执行的连通性测试。 */
    @UiIntentObserver(LLMProviderEditUiIntent.CancelTest::class)
    private fun onCancelTest() {
        if (!isStateOf<LLMProviderEditUiState.Normal>()) return
        cancelTest()
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        if (uiState.testState is LLMProviderEditTestState.Testing) {
            uiState.copy(testState = LLMProviderEditTestState.None).setup()
        }
    }

    /** 取消连接测试协程。 */
    private fun cancelTest() {
        mTestJob?.cancel()
        mTestJob = null
    }

    override fun onCleared() {
        cancelNetworkTasks()
        clearSensitiveDrafts()
        super.onCleared()
    }

    /** 确认放弃未保存的修改并退出。 */
    @UiIntentObserver(LLMProviderEditUiIntent.ConfirmDiscardChanges::class)
    private fun onConfirmDiscardChanges() {
        if (!isStateOf<LLMProviderEditUiState.Normal>()) return
        cancelNetworkTasks()
        finishPage()
    }

    /** 关闭当前弹窗。 */
    @UiIntentObserver(LLMProviderEditUiIntent.DismissDialog::class)
    private fun onDismissDialog() {
        closeDialog()
    }

    /**
     * 统一更新表单字段，并清理测试结果。
     *
     * @param invalidateModelCatalog 是否同时使模型目录状态失效
     * @param block 表单更新闭包
     */
    private fun updateForm(
        invalidateModelCatalog: Boolean = false,
        block: LLMProviderEditForm.() -> LLMProviderEditForm,
    ) {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        cancelTest()
        val updatedForm = uiState.form.block()
        if (invalidateModelCatalog) cancelModelCatalogQuery()
        // 目录只依赖连接身份，单个模型的运行窗口还随模型 ID 变化。
        val modelChanged = updatedForm.model.trim() != uiState.form.model.trim()
        if (invalidateModelCatalog || modelChanged) cancelContextDetection()
        val catalog = uiState.modelCatalogState as? LLMProviderEditModelCatalogState.Loaded
        val contextLimitState = when {
            invalidateModelCatalog -> LLMProviderEditContextLimitState.Idle
            modelChanged -> catalogContextLimitState(catalog?.models.orEmpty(), updatedForm.model)
            else -> uiState.contextLimitState
        }
        uiState.copy(
            form = updatedForm,
            showImageTokenEstimator = updatedForm.canEstimateImages(),
            localNetworkBannerState = updatedForm.toLocalNetworkBannerState(mLocalNetworkAccess),
            canCreateApiKey = updatedForm.resolveApiKeyCreationUrl() != null,
            requestExtensionsState = updatedForm.toRequestExtensionsState(),
            testState = LLMProviderEditTestState.None,
            modelCatalogState = if (invalidateModelCatalog) {
                LLMProviderEditModelCatalogState.Idle
            } else {
                uiState.modelCatalogState
            },
            contextLimitState = contextLimitState,
        ).setup()
    }

    /** 结合系统权限状态与当前服务地址解析局域网授权横幅状态。 */
    private fun LLMProviderEditForm.toLocalNetworkBannerState(
        access: LocalNetworkAccess,
    ): LocalNetworkBannerState = resolveLocalNetworkBannerState(
        mayRequireLocalNetwork = mayRequireLocalNetworkAccess(
            providerType = providerType,
            baseUrl = baseUrl,
        ),
        localNetworkAccess = access,
    )

    /** 仅在当前配置尚未填写 API Key 且 Base URL 命中已知官方主机时返回创建页地址。 */
    private fun LLMProviderEditForm.resolveApiKeyCreationUrl(): String? {
        val isApiKeyEmpty = when (apiKeyEditMode) {
            CredentialEditMode.KeepExisting -> !hasExistingApiKey
            CredentialEditMode.Replace -> false
            CredentialEditMode.Clear -> true
        }
        if (!isApiKeyEmpty) return null
        return resolveKnownProviderApiKeyUrl(baseUrl)
    }

    /** 从当前目录查找所选模型的元数据，作为预算输入框旁的建议。 */
    private fun catalogContextLimitState(
        models: List<LLMAvailableModel>,
        modelId: String,
    ): LLMProviderEditContextLimitState {
        val limit = models.singleOrNull { it.id == modelId.trim() }?.contextLimit
            ?: return LLMProviderEditContextLimitState.Idle
        return LLMProviderEditContextLimitState.Available(limit)
    }

    /** 使用与模型目录查询相同的连接身份，不让无关数字表单错误影响能力显示。 */
    private fun LLMProviderEditForm.canEstimateImages(): Boolean {
        val provider = LLMProviderConfig(
            providerId = id,
            name = name.trim(),
            providerType = providerType,
            protocol = protocol,
            baseUrl = baseUrl.trim(),
            apiKey = resolveApiKey().orEmpty().trim(),
            model = model.trim(),
            customHeadersJson = resolveCustomHeaders().trim(),
            requestBodyPatchJson = requestBodyPatchJson.trim().ifBlank { "{}" },
            imageInputSetting = imageInputSetting,
        )
        return mImageCapabilities.resolve(provider) != ImageInputSetting.Unsupported
    }

    /** 将表单转换为用于模型目录查询的临时 Config 对象。 */
    private fun LLMProviderEditForm.toCatalogConfigOrNullWithToast(): LLMProviderConfig? {
        if (baseUrl.isBlank()) {
            AppViewEvent.PopupToastMessageByResId(R.string.base_url_empty).tryEmit()
            return null
        }
        val apiKey = resolveApiKey() ?: return null
        return LLMProviderConfig(
            providerId = id,
            name = name.trim(),
            providerType = providerType,
            protocol = protocol,
            baseUrl = baseUrl.trim(),
            apiKey = apiKey.trim(),
            model = model.trim(),
            customHeadersJson = resolveCustomHeaders().trim(),
            requestBodyPatchJson = requestBodyPatchJson.trim().ifBlank { "{}" },
        )
    }

    /**
     * 校验表单并转换为数据库实体，失败时给出对应提示。
     *
     * 校验规则：
     * - 名称、Base URL、Model 不能为空；
     * - Max Tokens 不能大于等于 Context Tokens；
     * - Token 估算预留比例需在合法范围；
     * - RequestBodyPatch 需为合法 JSON 且不能覆盖协议保留字段；
     * - 凭据需能正确解析。
     */
    private fun LLMProviderEditForm.toProviderOrNullWithToast(): LLMProvider? {
        // 校验基础必填项
        if (name.isBlank()) {
            AppViewEvent.PopupToastMessageByResId(R.string.model_name_empty).tryEmit()
            return null
        }
        if (baseUrl.isBlank()) {
            AppViewEvent.PopupToastMessageByResId(R.string.base_url_empty).tryEmit()
            return null
        }
        if (model.isBlank()) {
            AppViewEvent.PopupToastMessageByResId(R.string.model_name_required).tryEmit()
            return null
        }
        // 校验 Token 预算合理性
        val parsedMaxTokens = maxTokens.toIntOrNull()
        val parsedContextTokens = contextTokens.toIntOrNull()
        if (parsedMaxTokens != null
            && parsedContextTokens != null
            && parsedMaxTokens >= parsedContextTokens
        ) {
            AppViewEvent.PopupToastMessageByResId(R.string.max_tokens_must_be_less_than_context)
                .tryEmit()
            return null
        }
        // 校验预留百分比
        if (tokenEstimateReservePercent !in
            MIN_TOKEN_ESTIMATE_RESERVE_PERCENT..MAX_TOKEN_ESTIMATE_RESERVE_PERCENT
        ) {
            AppViewEvent.PopupToastMessageByResId(R.string.token_estimate_reserve_invalid).tryEmit()
            return null
        }
        // 校验请求体补丁 JSON 格式与协议保护字段
        if (validateRequestBodyPatch(
                patchJson = requestBodyPatchJson,
                protocol = protocol,
            ).isFailure
        ) {
            AppViewEvent.PopupToastMessageByResId(R.string.request_body_patch_invalid).tryEmit()
            return null
        }
        // 校验 OpenRouter 专用路由偏好配置
        if (providerType == LLMProviderType.OpenRouter
            && !requestBodyPatchJson.hasValidOpenRouterRoutingPreferences()
        ) {
            AppViewEvent.PopupToastMessageByResId(R.string.request_body_patch_invalid).tryEmit()
            return null
        }
        // 解析 API Key 凭据
        val apiKey = resolveApiKey() ?: return null
        val provider = toProviderOrNull(apiKey = apiKey, customHeadersJson = resolveCustomHeaders())
        if (provider == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.generation_params_invalid).tryEmit()
        }
        return provider
    }

    /** 保存、连接测试、目录和图片能力共用同一份真实配置。 */
    private fun LLMProviderEditForm.resolveCustomHeaders(): String = when (customHeadersEditMode) {
        CredentialEditMode.KeepExisting -> mInitialCustomHeaders
        CredentialEditMode.Replace -> mReplacementCustomHeaders
        CredentialEditMode.Clear -> ""
    }

    /** 依据当前的凭据编辑模式解析最终的 API Key 字符串。 */
    private fun LLMProviderEditForm.resolveApiKey() = LLMProviderCredentialResolver.resolveApiKey(
        form = this,
        initialApiKey = mInitialApiKey,
        apiKeyReplacement = mApiKeyReplacement,
    )

    /** 取消模型目录查询协程任务。 */
    private fun cancelModelCatalogQuery() {
        mModelCatalogJob?.cancel()
        mModelCatalogJob = null
    }

    /** 丢弃正在读取旧模型上下文的任务。 */
    private fun cancelContextDetection() {
        mContextDetectionJob?.cancel()
        mContextDetectionJob = null
    }

    /** 统一取消编辑表单发起的网络任务。 */
    private fun cancelNetworkTasks() {
        cancelTest()
        cancelModelCatalogQuery()
        cancelContextDetection()
    }

    /** 显示指定弹窗。 */
    private fun showDialog(dialogState: LLMProviderEditDialogState) {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        uiState.copy(dialogState = dialogState).setup()
    }

    /** 关闭当前弹窗。 */
    private fun closeDialog() {
        val uiState = getOrNull<LLMProviderEditUiState.Normal>() ?: return
        uiState.copy(dialogState = LLMProviderEditDialogState.None).setup()
    }

    /** 结束编辑页并清理敏感凭据内存。 */
    private fun finishPage() {
        clearSensitiveDrafts()
        LLMProviderEditUiState.finished(uiStateFlow.value).setup()
    }

    /** 清理内存中暂存的敏感明文 API Key 与 Custom Headers。 */
    private fun clearSensitiveDrafts() {
        mApiKeyReplacement = null
        mInitialApiKey = ""
        mInitialCustomHeaders = ""
        mReplacementCustomHeaders = ""
    }

}
