package me.kafuuneko.rpclient.feature.vectorsettings

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.CredentialState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorDialog
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorField
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorForm
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorPage
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorProfileItem
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiIntent
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState
import me.kafuuneko.rpclient.feature.vectorsettings.presentation.VectorSettingsUiState.Normal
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
 * 世界书向量设置的状态持有者。
 * - 隔离认证草稿，地址变更时清空旧凭据。
 * - 保存前测试固定文本，自动索引和聊天查询独立授权。
 */
class VectorSettingsViewModel :
    CoreViewModelWithEvent<VectorSettingsUiIntent, VectorSettingsUiState>(
        VectorSettingsUiState.None
    ), KoinComponent {
    private val mRepository by inject<VectorRepository>()
    private var mHeaders: Headers? = null
    private val mIndex by inject<VectorIndexManager>()
    private lateinit var mCatalog: VectorCatalog
    private var mSource: VectorProfile? = null
    private var mDuplicate = false
    private var mRoot = VectorPage.Recall

    /** 两个入口共享导航与草稿生命周期，首次打开不发送网络请求。 */
    @UiIntentObserver(VectorSettingsUiIntent.Init::class)
    private fun onInit(intent: VectorSettingsUiIntent.Init) {
        if (!isStateOf<VectorSettingsUiState.None>()) return
        mRoot = if (intent.manage) VectorPage.Profiles else VectorPage.Recall
        perform(Normal(page = mRoot)) {}
    }

    /** 退回列表、入口页或关闭页面，离开编辑器时销毁凭据草稿。 */
    @UiIntentObserver(VectorSettingsUiIntent.Back::class)
    private fun onBack() {
        val state = getOrNull<Normal>() ?: return
        when {
            state.busy -> VectorSettingsUiState.Finished(state).setup()
            state.dirty -> state.copy(dialog = VectorDialog.Discard).setup()
            else -> leave(state)
        }
    }

    private fun leave(state: Normal) {
        mHeaders = null
        mSource = null
        when (state.page) {
            mRoot -> VectorSettingsUiState.Finished(state.copy(dialog = null)).setup()
            VectorPage.Editor -> screen(VectorPage.Profiles).setup()
            else -> screen(mRoot).setup()
        }
    }

    /** 在召回参数与服务列表之间切换，不隐式保存未提交的修改。 */
    @UiIntentObserver(VectorSettingsUiIntent.SwitchPage::class)
    private fun onSwitchPage() {
        val state = idle()?.takeUnless { it.dirty } ?: return
        val page = if (state.page == VectorPage.Recall) VectorPage.Profiles else VectorPage.Recall
        screen(page).setup()
    }

    /** 新增、编辑和复制共用表单，凭据只保留存在性提示。 */
    @UiIntentObserver(VectorSettingsUiIntent.OpenEditor::class)
    private fun onOpenEditor(intent: VectorSettingsUiIntent.OpenEditor) {
        val state = idle()?.takeIf { it.page == VectorPage.Profiles } ?: return
        val source = intent.id?.let { id -> profile(id) ?: return }
        mSource = source
        mDuplicate = intent.duplicate
        mHeaders = null
        // 复制时要求填写独立名称，不在普通状态中存储认证值。
        val form = VectorForm(
            name = if (mDuplicate) "" else source?.name.orEmpty(),
            url = source?.url?.removeSuffix("/embeddings").orEmpty(),
            model = source?.model.orEmpty(),
            dimensions = source?.dimensions?.toString().orEmpty(),
        )
        state.copy(
            page = VectorPage.Editor, form = form, credentials = savedCredentials(),
            address = source?.url, dimension = source?.actualDimension, failure = null,
        ).setup()
    }

    private fun profile(id: String) = mCatalog.profiles.firstOrNull { it.profileId == id }

    /** 切换前根据目标空间统计仍需建索引的书，确认期间固定同一份服务快照。 */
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
                        address = target.url
                    ),
                ).setup()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (isStateOf<Normal>()) state.copy(failure = VectorFailure.Storage).setup()
            }
        }
    }

    /** 删除前明确显示所选连接，删除默认项不会隐式切换。 */
    @UiIntentObserver(VectorSettingsUiIntent.Delete::class)
    private fun onDelete(intent: VectorSettingsUiIntent.Delete) {
        val state = idle()?.takeIf { it.page == VectorPage.Profiles } ?: return
        val target = profile(intent.id) ?: return
        mSource = target
        state.copy(dialog = VectorDialog.Delete(target.name)).setup()
    }

    private fun idle() = getOrNull<Normal>()?.takeUnless { it.busy || !::mCatalog.isInitialized }

    /** 地址预览显示规范化后实际调用的路径。 */
    @UiIntentObserver(VectorSettingsUiIntent.Edit::class)
    private fun onEdit(intent: VectorSettingsUiIntent.Edit) {
        val state = idle() ?: return
        val value = intent.value
        val form = with(state.form) {
            when (intent.field) {
                VectorField.Name -> copy(name = value)
                VectorField.Url -> copy(url = value)
                VectorField.Model -> copy(model = value)
                VectorField.Dimensions -> copy(dimensions = value)
                VectorField.Recent -> copy(recent = value)
                VectorField.Threshold -> copy(threshold = value)
                VectorField.Limit -> copy(limit = value)
            }
        }
        if (state.page != VectorPage.Editor) {
            state.copy(form = form, dirty = true, failure = null).setup()
            return
        }
        val address = embeddingUrl(form.url)
        // 修改目的地后不携带之前编辑的认证值，避免误发给其他服务器。
        if (state.address != address) mHeaders = null
        val credentials = if (address != mSource?.url && mSource?.encryptedHeaders != null)
            CredentialState.Clear else savedCredentials()
        state.copy(
            form = form, dirty = true, address = address, failure = null,
            credentials = if (mHeaders == null) credentials else state.credentials,
        ).setup()
    }

    /** 进入不回填明文的临时编辑器。 */
    @UiIntentObserver(VectorSettingsUiIntent.EditCredentials::class)
    private fun onEditCredentials() {
        idle()?.copy(dialog = VectorDialog.Credentials)?.setup()
    }

    /** 用一组新认证替换全部旧认证，空输入表示明确清空。 */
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
            dirty = true, dialog = null, failure = null,
            credentials = if (headers.size == 0) CredentialState.Clear else CredentialState.Replace,
        ).setup()
    }

    /** 已生效的连接修改前提示授权与索引影响，普通参数修改独立保存。 */
    @UiIntentObserver(VectorSettingsUiIntent.Save::class)
    private fun onSave() {
        val state = idle() ?: return
        if (state.page == VectorPage.Recall) {
            val form = state.form
            val prefs = mCatalog.settings.preferences.copy(
                recent = form.recent.toIntOrNull() ?: 0,
                threshold = form.threshold.replace(',', '.').toDoubleOrNull() ?: Double.NaN,
                limit = form.limit.toIntOrNull() ?: 0,
            )
            perform(state, notify = true) { mRepository.configure(prefs) }
            return
        }
        // 复测、改名和复制不会主动清空默认连接的索引。
        val source = mSource
        val replace = source != null && !mDuplicate && source.profileId == state.current?.id &&
            (source.url != state.address || source.model != state.form.model.trim() ||
                source.dimensions?.toString()
                    .orEmpty() != state.form.dimensions || mHeaders != null)
        if (replace) state.copy(dialog = VectorDialog.Replace).setup() else saveProfile(state)
    }

    /** 空维度交由服务选择，其他非法输入留给仓库统一拒绝。 */
    private fun saveProfile(state: Normal) {
        val form = state.form
        val options = VectorOptions(
            name = form.name, url = form.url, model = form.model,
            dimensions = if (form.dimensions.isBlank()) null else form.dimensions.toIntOrNull()
                ?: 0,
        )
        perform(state, page = VectorPage.Profiles, notify = true) {
            mRepository.saveProfile(mSource, options, mHeaders, duplicate = mDuplicate)
        }
    }

    /** 关闭立即生效，开启聊天查询必须确认上传目的地。 */
    @UiIntentObserver(VectorSettingsUiIntent.Toggle::class)
    private fun onToggle() {
        val state = idle()?.takeUnless { it.dirty } ?: return
        val address = mCatalog.settings.profile?.url ?: return
        if (!state.enabled) state.copy(dialog = VectorDialog.Consent(address)).setup()
        else permissions(state, enabled = false)
    }

    /** 自动索引单独授权，聊天开关不决定正文是否允许上传。 */
    @UiIntentObserver(VectorSettingsUiIntent.ToggleAutoIndex::class)
    private fun onToggleAutoIndex() {
        val state = idle()?.takeUnless { it.dirty } ?: return
        val address = mCatalog.settings.profile?.url ?: return
        if (!state.autoIndex) state.copy(dialog = VectorDialog.AutoConsent(address)).setup()
        else permissions(state, autoIndex = false)
    }

    private fun permissions(
        state: Normal,
        enabled: Boolean = state.enabled,
        autoIndex: Boolean = state.autoIndex
    ) {
        val prefs = mCatalog.settings.preferences.copy(enabled = enabled, autoIndex = autoIndex)
        perform(state) { mRepository.configure(prefs) }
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
            is VectorDialog.Consent -> permissions(state, enabled = true)
            is VectorDialog.AutoConsent -> permissions(state, autoIndex = true)
            VectorDialog.Reset -> perform(state, notify = true) { mRepository.reset(revision) }
            VectorDialog.Discard -> leave(state)
            is VectorDialog.Select -> perform(state) {
                mRepository.select(
                    revision,
                    requireNotNull(mSource)
                )
            }

            is VectorDialog.Delete -> perform(state) {
                mRepository.delete(
                    revision,
                    requireNotNull(mSource)
                )
            }

            VectorDialog.Replace -> saveProfile(state)
            else -> Unit
        }
    }

    /** 放弃本次确认。 */
    @UiIntentObserver(VectorSettingsUiIntent.Dismiss::class)
    private fun onDismiss() {
        idle()?.copy(dialog = null)?.setup()
    }

    private fun savedCredentials() =
        if (mSource?.encryptedHeaders != null) CredentialState.Saved else CredentialState.Empty

    /** 仅将安全的元数据投影到列表，授权弹窗使用实际请求地址。 */
    private fun screen(page: VectorPage): Normal {
        val settings = mCatalog.settings
        val prefs = settings.preferences
        val profiles = mCatalog.profiles.map {
            VectorProfileItem(
                id = it.profileId, name = it.name, model = it.model,
                dimension = it.actualDimension, selected = it.profileId == prefs.defaultId,
            )
        }
        // 普通列表和召回页都不携带实际服务地址。
        return Normal(
            page = page,
            profiles = profiles,
            current = profiles.firstOrNull { it.selected },
            form = VectorForm(
                recent = prefs.recent.toString(), threshold = prefs.threshold.toString(),
                limit = prefs.limit.toString()
            ),
            enabled = prefs.enabled,
            autoIndex = prefs.autoIndex,
            dimension = settings.actualDimension,
            failure = VectorFailure.Dimension.takeIf { settings.needsRetest },
        )
    }

    /** 后台执行读写或固定文本测试，验证失败时保留编辑草稿。 */
    private fun perform(
        state: Normal, page: VectorPage = state.page, notify: Boolean = false,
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
                screen(page).setup()
                if (notify) AppViewEvent.PopupToastMessageByResId(R.string.tool_settings_saved)
                    .tryEmit()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                // 旧修订失效时重新读取，不把过时的凭据草稿转移到其他连接。
                if (!isStateOf<Normal>()) return@launch
                val failure = (error as? VectorException)?.failure ?: VectorFailure.Storage
                if (failure == VectorFailure.Changed) perform(Normal(page = mRoot)) {}
                else state.copy(dialog = null, failure = failure).setup()
            }
        }
    }
}
