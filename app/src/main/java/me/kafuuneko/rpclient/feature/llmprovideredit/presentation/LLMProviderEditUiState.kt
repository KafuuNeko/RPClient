package me.kafuuneko.rpclient.feature.llmprovideredit.presentation

import me.kafuuneko.rpclient.feature.llmprovideredit.model.LLMProviderEditForm
import me.kafuuneko.rpclient.libs.llm.catalog.LLMModelCatalogFailure
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMAvailableModel
import me.kafuuneko.rpclient.libs.llm.catalog.model.LLMModelContextLimit
import me.kafuuneko.rpclient.libs.llm.model.ImageQuality
import me.kafuuneko.rpclient.model.LocalNetworkBannerState

/** 模型配置创建/编辑页面状态树。 */
sealed class LLMProviderEditUiState {
    data object None : LLMProviderEditUiState()

    /** 模型配置表单、连接测试和未保存确认的稳定页面状态。 */
    data class Normal(
        /** 当前流程采用的处理模式。 */
        val mode: LLMProviderEditMode,
        /** 当前页面正在编辑的表单数据。 */
        val form: LLMProviderEditForm,
        /** ViewModel 根据用户设置与可信目录解析，Compose 只控制显示。 */
        val showImageTokenEstimator: Boolean = true,
        /** 进入编辑页时保存的初始表单快照。 */
        val initialForm: LLMProviderEditForm = form,
        /** 局域网访问授权提示条状态，随页面权限与当前服务地址实时收敛。 */
        val localNetworkBannerState: LocalNetworkBannerState = LocalNetworkBannerState.Hidden,
        /** API Key 为空且命中已知官方服务地址时展示对应平台的创建入口。 */
        val canCreateApiKey: Boolean = false,
        /** 当前页面数据库或资源操作的加载状态。 */
        val loadState: LLMProviderEditLoadState = LLMProviderEditLoadState.None,
        /** 正则脚本编辑页测试区域的状态。 */
        val testState: LLMProviderEditTestState = LLMProviderEditTestState.None,
        /** 高级请求体和 OpenRouter 路由选项的编辑状态。 */
        val requestExtensionsState: LLMProviderEditRequestExtensionsState =
            LLMProviderEditRequestExtensionsState(),
        /** 在线模型目录的加载、筛选和选择状态。 */
        val modelCatalogState: LLMProviderEditModelCatalogState =
            LLMProviderEditModelCatalogState.Idle,
        /** 当前模型的上下文检测进度和可采用的建议。 */
        val contextLimitState: LLMProviderEditContextLimitState = LLMProviderEditContextLimitState.Idle,
        /** 当前页面互斥展示的对话框状态。 */
        val dialogState: LLMProviderEditDialogState = LLMProviderEditDialogState.None
    ) : LLMProviderEditUiState()

    data class Finished(val previous: LLMProviderEditUiState) : LLMProviderEditUiState()

    companion object {
        fun finished(previous: LLMProviderEditUiState): LLMProviderEditUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 请求扩展面板的可渲染状态，避免 Compose 直接解析模型配置 JSON。 */
data class LLMProviderEditRequestExtensionsState(
    /** 当前模型配置是否使用 OpenRouter 供应商能力。 */
    val isOpenRouter: Boolean = false,
    /** 当前高级请求配置是否包含首选供应商。 */
    val usesPreferredProvider: Boolean = false,
    /** OpenRouter 路由时优先选择的上游供应商。 */
    val preferredProvider: String = "",
    /** 首选上游不可用时是否允许 OpenRouter 回退。 */
    val allowFallbacks: Boolean = true,
    /** 图片质量控件与协议可选范围，由 ViewModel 生成。 */
    val imageQuality: LLMProviderEditImageQualityState = LLMProviderEditImageQualityState(),
)

/** 图片质量控件的独立渲染状态；Compose 不解析 JSON 或猜测模型能力。 */
data class LLMProviderEditImageQualityState(
    val selected: ImageQuality = ImageQuality.Auto,
    val options: List<ImageQuality> = emptyList(),
)

/** 模型配置页面当前是新增还是编辑。 */
enum class LLMProviderEditMode {
    Create,

    Edit
}

/** 模型配置保存操作状态。 */
sealed class LLMProviderEditLoadState {
    data object None : LLMProviderEditLoadState()

    data object Saving : LLMProviderEditLoadState()
}

/** 最小生成请求连接测试的生命周期与结果。 */
sealed class LLMProviderEditTestState {
    data object None : LLMProviderEditTestState()

    data object Testing : LLMProviderEditTestState()

    data class Success(val message: String?) : LLMProviderEditTestState()

    data class Failed(
        /** 失败是否属于网络连接错误，用于按需展示局域网授权引导。 */
        val isNetworkFailure: Boolean = false,
    ) : LLMProviderEditTestState()
}

/** 模型目录查询的生命周期与可渲染结果。 */
sealed class LLMProviderEditModelCatalogState {
    data object Idle : LLMProviderEditModelCatalogState()

    data object Loading : LLMProviderEditModelCatalogState()

    data class Loaded(
        /** 当前页或模型目录已经加载的模型列表。 */
        val models: List<LLMAvailableModel>
    ) : LLMProviderEditModelCatalogState()

    data class Failed(
        /** 导致当前失败状态的已分类异常。 */
        val failure: LLMModelCatalogFailure
    ) : LLMProviderEditModelCatalogState()
}

/** 预算字段旁的独立检测状态，查询结果在用户采用前不会写进表单。 */
sealed class LLMProviderEditContextLimitState {
    data object Idle : LLMProviderEditContextLimitState()

    data object Loading : LLMProviderEditContextLimitState()

    data class Available(val limit: LLMModelContextLimit) : LLMProviderEditContextLimitState()

    data object Unavailable : LLMProviderEditContextLimitState()

    data class Failed(val failure: LLMModelCatalogFailure) : LLMProviderEditContextLimitState()
}

/** 模型配置编辑页互斥显示的确认对话框。 */
sealed class LLMProviderEditDialogState {
    data object None : LLMProviderEditDialogState()

    data object UnsavedChangesConfirm : LLMProviderEditDialogState()

    data object ApiKeyEditor : LLMProviderEditDialogState()

    data class CustomHeadersEditor(val initialValue: String = "") : LLMProviderEditDialogState()

    data class RequestBodyPatchEditor(val initialValue: String) : LLMProviderEditDialogState()

    data class ModelPicker(
        /** 当前列表使用的搜索关键词。 */
        val searchQuery: String,
        /** 当前状态包含的列表项。 */
        val items: List<LLMAvailableModel>
    ) : LLMProviderEditDialogState()
}
