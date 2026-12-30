package me.kafuuneko.rpclient.feature.vectorsettings

import androidx.lifecycle.viewModelScope
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.vectorsettings.model.VectorProviderPreset
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.CredentialState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorDialog
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorField
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorForm
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorPage
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorProfileItem
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorRecallParameter
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiIntent
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState.Normal
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorWorldBookBudgetState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.AppViewEvent
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.llm.embedding.VectorException
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingHeaders
import me.kafuuneko.rpclient.libs.llm.embedding.embeddingUrl
import me.kafuuneko.rpclient.libs.vector.VectorCatalog
import me.kafuuneko.rpclient.libs.vector.VectorIndexManager
import me.kafuuneko.rpclient.libs.vector.VectorOptions
import me.kafuuneko.rpclient.libs.vector.VectorProfile
import me.kafuuneko.rpclient.libs.vector.VectorRepository
import okhttp3.Headers
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 向量化 API 管理与统一世界书设置的状态持有者。
 *
 * - 入口区分纯向量化端点管理（[VectorPage.Profiles]）与世界书全局设置（[VectorPage.Recall]）。
 * - 隔离认证草稿，地址变更时清空旧凭据，保存前以固定文本验证端点维度。
 * - 世界书预算与召回参数通过数值弹窗或滑块即时校验并保存，不引入互斥脏状态锁。
 */
class VectorSettingsViewModel :
    CoreViewModelWithEvent<VectorSettingsUiIntent, VectorSettingsUiState>(
        VectorSettingsUiState.None,
    ), KoinComponent {
    private val mRepository by inject<VectorRepository>()
    private val mIndex by inject<VectorIndexManager>()
    private var mHeaders: Headers? = null
    private lateinit var mCatalog: VectorCatalog
    private var mSource: VectorProfile? = null
    private var mDuplicate = false
    private var mAppliedPresetName: String? = null
    private var mRoot = VectorPage.Recall

    /**
     * 两个入口共享数据加载与草稿生命周期，首次打开不发送网络请求。
     *
     * @param intent 确定设置入口的初始化参数。
     */
    @UiIntentObserver(VectorSettingsUiIntent.Init::class)
    private fun onInit(intent: VectorSettingsUiIntent.Init) {
        if (!isStateOf<VectorSettingsUiState.None>()) return
        mRoot = if (intent.manage) VectorPage.Profiles else VectorPage.Recall
        perform(Normal(page = mRoot, budget = readBudgetState())) {}
    }

    /** 退回列表、入口页或关闭页面，离开编辑器时销毁凭据草稿。 */
    @UiIntentObserver(VectorSettingsUiIntent.Back::class)
    private fun onBack() {
        val state = getOrNull<Normal>() ?: return
        if (state.page == VectorPage.Editor && state.busy) return
        when {
            state.busy -> VectorSettingsUiState.Finished(state).setup()
            state.page == VectorPage.Editor && state.dirty -> {
                state.copy(dialog = VectorDialog.Discard).setup()
            }

            else -> leave(state)
        }
    }

    private fun leave(state: Normal) {
        mHeaders = null
        mSource = null
        mAppliedPresetName = null
        when (state.page) {
            mRoot -> VectorSettingsUiState.Finished(state.copy(dialog = null)).setup()
            VectorPage.Editor -> screen(VectorPage.Profiles).setup()
            else -> screen(mRoot).setup()
        }
    }

    /** 从世界书设置页进入向量化 API 列表选择或配置默认端点。 */
    @UiIntentObserver(VectorSettingsUiIntent.SwitchPage::class)
    private fun onSwitchPage() {
        val state = idle()?.takeIf { it.page == VectorPage.Recall } ?: return
        screen(VectorPage.Profiles).setup()
    }

    /**
     * 新增、编辑和复制共用端点表单，凭据只保留存在性提示。
     *
     * @param intent 目标连接及新增、编辑或复制方式。
     */
    @UiIntentObserver(VectorSettingsUiIntent.OpenEditor::class)
    private fun onOpenEditor(intent: VectorSettingsUiIntent.OpenEditor) {
        val state = idle()?.takeIf { it.page == VectorPage.Profiles } ?: return
        val source = intent.id?.let { id -> profile(id) ?: return }
        mSource = source
        mDuplicate = intent.duplicate
        mHeaders = null
        mAppliedPresetName = null
        // 复制时要求填写独立名称，不在普通状态中存储认证值。
        val form = VectorForm(
            name = if (mDuplicate) "" else source?.name.orEmpty(),
            url = source?.url?.removeSuffix("/embeddings").orEmpty(),
            model = source?.model.orEmpty(),
            dimensions = source?.dimensions?.toString().orEmpty(),
        )
        state.copy(
            page = VectorPage.Editor,
            isCreating = source == null,
            activePreset = VectorProviderPreset.matchByAddress(source?.url),
            form = form,
            credentials = savedCredentials(),
            address = source?.url,
            dimension = source?.actualDimension,
            dirty = false,
            failure = null,
        ).setup()
    }

    /**
     * 新建向量化端点时套用平台预设模板，自动填入标准地址与推荐模型。
     *
     * 规则与安全约束：
     * - 仅在新建模式且无进行中任务时触发，避免误改已有端点配置。
     * - 名称为空或仍为上次预设自动填充值时同步更新，保留用户手工输入的自定义名称。
     * - 切换预设导致目标地址变化时立即清空临时认证草稿，防止将原平台凭据误发至其他服务商。
     *
     * @param intent 用户选择的平台预设及当前语言下的默认展示名。
     */
    @UiIntentObserver(VectorSettingsUiIntent.ApplyPreset::class)
    private fun onApplyPreset(intent: VectorSettingsUiIntent.ApplyPreset) {
        val state = idle()?.takeIf { it.page == VectorPage.Editor && it.isCreating } ?: return
        val preset = intent.preset
        val isCustom = preset == VectorProviderPreset.Custom
        val targetName = if (isCustom) {
            ""
        } else {
            intent.defaultName.trim().ifBlank { preset.fallbackLabel }
        }
        // 仅在名称为空或仍为上次预设填充值时替换，保留用户手工输入的自定义名称。
        val currentName = state.form.name
        val shouldReplaceName = currentName.isBlank() ||
            (mAppliedPresetName != null && currentName == mAppliedPresetName)
        val nextName = if (shouldReplaceName) targetName else currentName
        val nextForm = VectorForm(
            name = nextName,
            url = preset.baseUrl,
            model = preset.defaultModel,
            dimensions = "",
        )
        val nextAddress = embeddingUrl(nextForm.url)
        // 目标地址变更时清空临时凭据，避免将旧平台密钥发送给新平台。
        if (state.address != nextAddress) mHeaders = null
        val nextCredentials = if (mHeaders == null) CredentialState.Empty else state.credentials
        mAppliedPresetName = if (shouldReplaceName && targetName.isNotEmpty()) targetName else null
        val hasDraft = nextForm.name.isNotBlank() ||
            nextForm.url.isNotBlank() ||
            nextForm.model.isNotBlank() ||
            nextForm.dimensions.isNotBlank() ||
            mHeaders != null
        state.copy(
            activePreset = preset,
            form = nextForm,
            address = nextAddress,
            credentials = nextCredentials,
            dirty = hasDraft,
            failure = null,
        ).setup()
    }

    /**
     * 点选当前平台预设的推荐模型快捷标签，填入对应模型标识。
     *
     * @param intent 用户点选的推荐模型标识。
     */
    @UiIntentObserver(VectorSettingsUiIntent.SelectSuggestedModel::class)
    private fun onSelectSuggestedModel(intent: VectorSettingsUiIntent.SelectSuggestedModel) {
        val state = idle()?.takeIf { it.page == VectorPage.Editor && it.isCreating } ?: return
        val model = intent.model.trim()
        if (model.isEmpty() || state.form.model == model) return
        state.copy(
            form = state.form.copy(model = model),
            dirty = true,
            failure = null,
        ).setup()
    }

    private fun profile(id: String) = mCatalog.profiles.firstOrNull { it.profileId == id }

    /**
     * 切换前根据目标空间统计仍需建索引的书，确认期间固定同一份服务快照。
     *
     * @param intent 准备设为默认的向量服务。
     */
    @UiIntentObserver(VectorSettingsUiIntent.SelectDefault::class)
    private fun onSelectDefault(intent: VectorSettingsUiIntent.SelectDefault) {
        val state = idle()?.takeIf { it.page == VectorPage.Profiles } ?: return
        val target = profile(intent.id) ?: return
        mSource = target
        state.copy(busy = true).setup()
        viewModelScope.launch {
            try {
                // 统计仅使用本机内容指纹，无须上传正文。
                val count = mIndex.pendingBooks(target)
                if (!isStateOf<Normal>()) return@launch
                state.copy(
                    dialog = VectorDialog.Select(
                        name = target.name,
                        affectedBooks = count,
                        address = target.url,
                    ),
                ).setup()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (isStateOf<Normal>()) state.copy(failure = VectorFailure.Storage).setup()
            }
        }
    }

    /**
     * 删除前明确显示所选连接，删除默认项不会隐式切换。
     *
     * @param intent 请求删除的连接标识。
     */
    @UiIntentObserver(VectorSettingsUiIntent.Delete::class)
    private fun onDelete(intent: VectorSettingsUiIntent.Delete) {
        val state = idle()?.takeIf { it.page == VectorPage.Profiles } ?: return
        val target = profile(intent.id) ?: return
        mSource = target
        state.copy(dialog = VectorDialog.Delete(target.name)).setup()
    }

    private fun idle() = getOrNull<Normal>()?.takeUnless { it.busy || !::mCatalog.isInitialized }

    /**
     * 编辑端点字段并同步规范化后的实际请求地址，地址变更立即清空未保存凭据。
     *
     * @param intent 本次修改的端点字段与新值。
     */
    @UiIntentObserver(VectorSettingsUiIntent.Edit::class)
    private fun onEdit(intent: VectorSettingsUiIntent.Edit) {
        val state = idle()?.takeIf { it.page == VectorPage.Editor } ?: return
        val value = intent.value
        val form = when (intent.field) {
            VectorField.Name -> state.form.copy(name = value)
            VectorField.Url -> state.form.copy(url = value)
            VectorField.Model -> state.form.copy(model = value)
            VectorField.Dimensions -> state.form.copy(dimensions = value)
        }
        val address = embeddingUrl(form.url)
        // 修改目的地后不携带之前编辑的认证值，避免误发给其他服务器。
        if (state.address != address) mHeaders = null
        val credentials = if (address != mSource?.url && mSource?.encryptedHeaders != null) {
            CredentialState.Clear
        } else {
            savedCredentials()
        }
        state.copy(
            form = form,
            activePreset = VectorProviderPreset.matchByAddress(address),
            dirty = true,
            address = address,
            failure = null,
            credentials = if (mHeaders == null) credentials else state.credentials,
        ).setup()
    }

    /** 进入不回填明文的临时鉴权编辑器。 */
    @UiIntentObserver(VectorSettingsUiIntent.EditCredentials::class)
    private fun onEditCredentials() {
        idle()?.takeIf { it.page == VectorPage.Editor }
            ?.copy(dialog = VectorDialog.Credentials)
            ?.setup()
    }

    /**
     * 用一组新认证替换全部旧认证，空输入表示明确清空。
     *
     * @param intent 用户提交的认证配置。
     */
    @UiIntentObserver(VectorSettingsUiIntent.Bind::class)
    private fun onBind(intent: VectorSettingsUiIntent.Bind) {
        val state = idle()?.takeIf { it.dialog == VectorDialog.Credentials } ?: return
        val headers = try {
            embeddingHeaders(intent.key, intent.headers)
        } catch (_: IllegalArgumentException) {
            AppViewEvent.PopupToastMessageByResId(R.string.vector_invalid).tryEmit()
            return
        }
        // 认证信息只在内存中停留到提交或离开表单。
        mHeaders = headers
        state.copy(
            dirty = true,
            dialog = null,
            failure = null,
            credentials = if (headers.size == 0) CredentialState.Clear else CredentialState.Replace,
        ).setup()
    }

    /** 保存端点配置；修改当前生效默认连接前弹窗提醒缓存与授权变更。 */
    @UiIntentObserver(VectorSettingsUiIntent.Save::class)
    private fun onSave() {
        val state = idle()?.takeIf { it.page == VectorPage.Editor } ?: return
        // 复测、改名和复制不会主动清空默认连接的索引。
        val source = mSource
        val replace = source != null
            && !mDuplicate
            && source.profileId == state.current?.id
            && (source.url != state.address
            || source.model != state.form.model.trim()
            || source.dimensions?.toString().orEmpty() != state.form.dimensions
            || mHeaders != null)
        if (replace) state.copy(dialog = VectorDialog.Replace).setup() else saveProfile(state)
    }

    /** 空维度交由服务选择，其他非法输入留给仓库统一拒绝。 */
    private fun saveProfile(state: Normal) {
        val form = state.form
        val options = VectorOptions(
            name = form.name,
            url = form.url,
            model = form.model,
            dimensions = if (form.dimensions.isBlank()) {
                null
            } else {
                form.dimensions.toIntOrNull() ?: 0
            },
        )
        perform(state = state, page = VectorPage.Profiles, notify = true) {
            mRepository.saveProfile(mSource, options, mHeaders, duplicate = mDuplicate)
        }
    }

    /** 关闭立即生效，开启聊天查询必须确认上传目的地。 */
    @UiIntentObserver(VectorSettingsUiIntent.Toggle::class)
    private fun onToggle() {
        val state = idle()?.takeIf { it.page == VectorPage.Recall } ?: return
        val address = mCatalog.settings.profile?.url ?: return
        if (!state.enabled) {
            state.copy(dialog = VectorDialog.Consent(address)).setup()
        } else {
            permissions(state = state, enabled = false)
        }
    }

    /** 自动索引单独授权，聊天开关不决定正文是否允许上传。 */
    @UiIntentObserver(VectorSettingsUiIntent.ToggleAutoIndex::class)
    private fun onToggleAutoIndex() {
        val state = idle()?.takeIf { it.page == VectorPage.Recall } ?: return
        val address = mCatalog.settings.profile?.url ?: return
        if (!state.autoIndex) {
            state.copy(dialog = VectorDialog.AutoConsent(address)).setup()
        } else {
            permissions(state = state, autoIndex = false)
        }
    }

    /**
     * 更新世界书占输入上下文预算的百分比并持久化。
     *
     * @param intent 允许世界书占用的预算比例。
     */
    @UiIntentObserver(VectorSettingsUiIntent.ChangeBudgetPercent::class)
    private fun onChangeBudgetPercent(intent: VectorSettingsUiIntent.ChangeBudgetPercent) {
        val state = getOrNull<Normal>()?.takeIf { it.page == VectorPage.Recall } ?: return
        val percent = intent.value.coerceIn(minimumValue = 0, maximumValue = 100)
        AppModel.worldInfoBudgetPercent = percent
        state.copy(budget = state.budget.copy(budgetPercent = percent)).setup()
    }

    /**
     * 切换世界书条目超出独立预算时是否提示用户。
     *
     * @param intent 世界书预算溢出提示开关。
     */
    @UiIntentObserver(VectorSettingsUiIntent.ToggleBudgetOverflowAlert::class)
    private fun onToggleBudgetOverflowAlert(
        intent: VectorSettingsUiIntent.ToggleBudgetOverflowAlert,
    ) {
        val state = getOrNull<Normal>()?.takeIf { it.page == VectorPage.Recall } ?: return
        AppModel.worldInfoOverflowAlert = intent.enabled
        state.copy(budget = state.budget.copy(overflowAlert = intent.enabled)).setup()
    }

    /** 打开世界书设置说明弹窗，展示预算计算规则、默认向量化状态与召回参数解释。 */
    @UiIntentObserver(VectorSettingsUiIntent.ShowHelpDialog::class)
    private fun onShowHelpDialog() {
        val state = getOrNull<Normal>()?.takeIf { it.page == VectorPage.Recall && !it.busy }
            ?: return
        state.copy(dialog = VectorDialog.Help).setup()
    }

    /**
     * 打开世界书预算上限或语义召回参数的数值编辑弹窗。
     *
     * @param intent 待编辑的数值配置项。
     */
    @UiIntentObserver(VectorSettingsUiIntent.ShowNumericDialog::class)
    private fun onShowNumericDialog(intent: VectorSettingsUiIntent.ShowNumericDialog) {
        val state = getOrNull<Normal>()?.takeIf { it.page == VectorPage.Recall && !it.busy }
            ?: return
        val draft = when (intent.parameter) {
            VectorRecallParameter.BudgetCap -> state.budget.budgetCap.toString()
            VectorRecallParameter.Recent -> state.recent.toString()
            VectorRecallParameter.Threshold -> String.format(Locale.US, "%.2f", state.threshold)
            VectorRecallParameter.Limit -> state.limit.toString()
        }
        state.copy(
            dialog = VectorDialog.EditNumeric(
                parameter = intent.parameter,
                draftValue = draft,
            ),
        ).setup()
    }

    /**
     * 更新数值编辑弹窗中的草稿文本。
     *
     * @param intent 当前数值输入文本。
     */
    @UiIntentObserver(VectorSettingsUiIntent.ChangeNumericDraft::class)
    private fun onChangeNumericDraft(intent: VectorSettingsUiIntent.ChangeNumericDraft) {
        val state = getOrNull<Normal>() ?: return
        val dialog = state.dialog as? VectorDialog.EditNumeric ?: return
        state.copy(dialog = dialog.copy(draftValue = intent.value)).setup()
    }

    /** 校验并保存数值编辑弹窗中的参数，非法输入保留弹窗并给出提示。 */
    @UiIntentObserver(VectorSettingsUiIntent.ConfirmNumericDialog::class)
    private fun onConfirmNumericDialog() {
        val state = getOrNull<Normal>()?.takeIf { !it.busy } ?: return
        val dialog = state.dialog as? VectorDialog.EditNumeric ?: return
        val raw = dialog.draftValue.trim()
        // 预算上限属于本地轻量偏好，校验后直接写入 AppModel 并关闭弹窗。
        if (dialog.parameter == VectorRecallParameter.BudgetCap) {
            val cap = raw.toIntOrNull()?.takeIf { it >= 0 }
            if (cap == null) {
                AppViewEvent.PopupToastMessageByResId(R.string.vector_invalid).tryEmit()
                return
            }
            AppModel.worldInfoBudgetCap = cap
            state.copy(
                dialog = null,
                budget = state.budget.copy(budgetCap = cap),
            ).setup()
            return
        }
        if (!::mCatalog.isInitialized) return
        // 语义召回参数统一交由 VectorRepository 校验范围并落库。
        val base = mCatalog.settings.preferences
        val updated = when (dialog.parameter) {
            VectorRecallParameter.Recent -> {
                val value = raw.toIntOrNull()?.takeIf { it in 1..10 }
                if (value == null) null else base.copy(recent = value)
            }

            VectorRecallParameter.Threshold -> {
                val value = raw.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.0..1.0 }
                if (value == null) null else base.copy(threshold = value)
            }

            VectorRecallParameter.Limit -> {
                val value = raw.toIntOrNull()?.takeIf { it in 1..20 }
                if (value == null) null else base.copy(limit = value)
            }

            VectorRecallParameter.BudgetCap -> null
        }
        if (updated == null) {
            AppViewEvent.PopupToastMessageByResId(R.string.vector_invalid).tryEmit()
            return
        }
        perform(state = state, notify = true) { mRepository.configure(updated) }
    }

    private fun permissions(
        state: Normal,
        enabled: Boolean = state.enabled,
        autoIndex: Boolean = state.autoIndex,
    ) {
        val prefs = mCatalog.settings.preferences.copy(enabled = enabled, autoIndex = autoIndex)
        perform(state = state) { mRepository.configure(prefs) }
    }

    /** 重置前展示缓存失效范围。 */
    @UiIntentObserver(VectorSettingsUiIntent.Reset::class)
    private fun onReset() {
        idle()?.copy(dialog = VectorDialog.Reset)?.setup()
    }

    /** 只执行当前对话框对应的动作。 */
    @UiIntentObserver(VectorSettingsUiIntent.Confirm::class)
    private fun onConfirm() {
        val state = idle() ?: return
        val revision = mCatalog.settings.revision
        // 所有跨页面操作都校验用户确认的修订和连接版本。
        when (state.dialog) {
            is VectorDialog.Consent -> permissions(state = state, enabled = true)
            is VectorDialog.AutoConsent -> permissions(state = state, autoIndex = true)
            VectorDialog.Reset -> perform(state = state, notify = true) {
                mRepository.reset(revision)
            }

            VectorDialog.Discard -> leave(state)
            is VectorDialog.Select -> perform(state = state) {
                mRepository.select(revision, requireNotNull(mSource))
            }

            is VectorDialog.Delete -> perform(state = state) {
                mRepository.delete(revision, requireNotNull(mSource))
            }

            VectorDialog.Replace -> saveProfile(state)
            else -> Unit
        }
    }

    /** 放弃本次确认。 */
    @UiIntentObserver(VectorSettingsUiIntent.Dismiss::class)
    private fun onDismiss() {
        getOrNull<Normal>()?.takeUnless { it.busy }?.copy(dialog = null)?.setup()
    }

    private fun savedCredentials() =
        if (mSource?.encryptedHeaders != null) CredentialState.Saved else CredentialState.Empty

    private fun readBudgetState() = VectorWorldBookBudgetState(
        budgetPercent = AppModel.worldInfoBudgetPercent.coerceIn(0, 100),
        budgetCap = AppModel.worldInfoBudgetCap.coerceAtLeast(0),
        overflowAlert = AppModel.worldInfoOverflowAlert,
    )

    /** 仅将安全的元数据投影到列表，授权弹窗使用实际请求地址。 */
    private fun screen(page: VectorPage): Normal {
        val settings = mCatalog.settings
        val prefs = settings.preferences
        val profiles = mCatalog.profiles.map { profile ->
            VectorProfileItem(
                id = profile.profileId,
                name = profile.name,
                model = profile.model,
                dimension = profile.actualDimension,
                selected = profile.profileId == prefs.defaultId,
            )
        }
        // 普通列表和召回页都不携带实际服务地址。
        return Normal(
            page = page,
            profiles = profiles,
            current = profiles.firstOrNull { item -> item.selected },
            budget = readBudgetState(),
            recent = prefs.recent,
            threshold = prefs.threshold,
            limit = prefs.limit,
            enabled = prefs.enabled,
            autoIndex = prefs.autoIndex,
            dimension = settings.actualDimension,
            failure = VectorFailure.Dimension.takeIf { settings.needsRetest },
        )
    }

    /** 后台执行读写或固定文本测试，验证失败时保留编辑草稿。 */
    private fun perform(
        state: Normal,
        page: VectorPage = state.page,
        notify: Boolean = false,
        block: suspend () -> Unit,
    ) {
        state.copy(busy = true, dialog = null, failure = null).setup()
        viewModelScope.launch {
            try {
                val catalog = withContext(Dispatchers.IO) {
                    block()
                    mRepository.catalog()
                }
                if (!isStateOf<Normal>()) return@launch
                mCatalog = catalog
                mHeaders = null
                mSource = null
                mAppliedPresetName = null
                screen(page).setup()
                if (notify) {
                    AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_saved).tryEmit()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 旧修订失效时重新读取，不把过时的凭据草稿转移到其他连接。
                if (!isStateOf<Normal>()) return@launch
                val failure = (error as? VectorException)?.failure ?: VectorFailure.Storage
                if (failure == VectorFailure.Changed) {
                    perform(Normal(page = mRoot, budget = readBudgetState())) {}
                } else {
                    state.copy(dialog = null, failure = failure).setup()
                }
            }
        }
    }
}
