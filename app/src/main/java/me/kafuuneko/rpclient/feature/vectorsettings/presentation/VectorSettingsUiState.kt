package me.kafuuneko.rpclient.feature.vectorsettings.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.feature.vectorsettings.model.VectorProviderPreset
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.embedding.VectorFailure
import me.kafuuneko.rpclient.model.ModelCatalogState

/** 世界书全局 Token 预算配置快照。 */
data class VectorWorldBookBudgetState(
    val budgetPercent: Int = 25,
    val budgetCap: Int = 0,
    val overflowAlert: Boolean = true,
)

/** 世界书设置页通过数值弹窗即时编辑的参数类别。 */
enum class VectorRecallParameter {
    BudgetCap,

    Recent,

    Threshold,

    Limit
}

/** 设置页只展示端点元数据，凭据明文不参与状态保存。 */
sealed class VectorSettingsUiState {
    data object None : VectorSettingsUiState()

    data class Normal(
        val page: VectorPage = VectorPage.Recall,
        val profiles: List<VectorProfileItem> = emptyList(),
        val current: VectorProfileItem? = null,
        val budget: VectorWorldBookBudgetState = VectorWorldBookBudgetState(),
        val recent: Int = 2,
        val threshold: Double = 0.6,
        val limit: Int = 5,
        val isCreating: Boolean = false,
        val activePreset: VectorProviderPreset = VectorProviderPreset.Custom,
        val form: VectorForm = VectorForm(),
        val modelCatalogState: ModelCatalogState = ModelCatalogState.Idle,
        val autoIndex: Boolean = false,
        val address: String? = null,
        val credentials: CredentialState = CredentialState.Empty,
        val dimension: Int? = null,
        val enabled: Boolean = false,
        val busy: Boolean = false,
        val dirty: Boolean = false,
        val failure: VectorFailure? = null,
        val dialog: VectorDialog? = null,
    ) : VectorSettingsUiState()

    data class Finished(val previous: VectorSettingsUiState) : VectorSettingsUiState()
}

/** 列表仅展示名称、模型和测试结果，端点地址只供编辑与确认。 */
data class VectorProfileItem(
    val id: String,
    val name: String,
    val model: String,
    val dimension: Int?,
    val selected: Boolean,
)

enum class VectorPage { Recall, Profiles, Editor }

enum class CredentialState { Empty, Saved, Replace, Clear }

/** 连接地址与受影响书籍数只在相应的确认窗口存活。 */
sealed interface VectorDialog {
    data object Help : VectorDialog

    data object Credentials : VectorDialog

    data class ModelPicker(
        val searchQuery: String,
        val items: List<LLMAvailableModel>,
    ) : VectorDialog

    data object Reset : VectorDialog

    data object Discard : VectorDialog

    data object Replace : VectorDialog

    /** 失败原因独立于表单滚动位置，状态中仅保存本地文案和 HTTP 状态码。 */
    data class SaveFailed(
        @param:StringRes val reasonRes: Int,
        val httpStatus: Int? = null,
        val reloadProfiles: Boolean = false,
    ) : VectorDialog

    data class EditNumeric(
        val parameter: VectorRecallParameter,
        val draftValue: String,
    ) : VectorDialog

    data class Consent(val address: String) : VectorDialog

    data class AutoConsent(val address: String) : VectorDialog

    data class Select(
        val name: String,
        val affectedBooks: Int,
        val address: String,
    ) : VectorDialog

    data class Delete(val name: String) : VectorDialog
}

enum class VectorField { Name, Url, Model, Dimensions }

data class VectorForm(
    val name: String = "",
    val url: String = "",
    val model: String = "",
    val dimensions: String = "",
)
