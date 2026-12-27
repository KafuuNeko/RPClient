package me.kafuuneko.rpclient.feature.main.presentation

import androidx.compose.ui.graphics.ImageBitmap
import me.kafuuneko.rpclient.feature.main.model.MainProviderItem
import me.kafuuneko.rpclient.feature.main.model.toMainProviderItem
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.llm.model.supportsSampling
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.summary.DEFAULT_SUMMARY_CONTEXT_PERCENT
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.model.PersonaSelection
import me.kafuuneko.rpclient.libs.search.SearchIndexState
import me.kafuuneko.rpclient.model.AppThemeMode

/** 设置首页展示的向量化服务摘要，不包含端点地址与凭据信息。 */
sealed class MainVectorSummaryState {
    data object Empty : MainVectorSummaryState()

    data class ConfiguredWithoutDefault(val profileCount: Int) : MainVectorSummaryState()

    data class DefaultReady(
        val profileName: String,
        val model: String,
        val dimension: Int,
    ) : MainVectorSummaryState()

    data class DefaultNeedsRetest(val profileName: String) : MainVectorSummaryState()
}

/** 全局自动记忆召回额度的可编辑项。 */
enum class MainMemoryLimitField {
    MaxItems,
    MaxTokens,
}

/** 设置首页“记忆”分区状态，包含新建会话默认自动召回开关与全局召回上限。 */
data class MainMemorySettingsState(
    val defaultAutoRecall: Boolean = true,
    val maxItems: Int = 6,
    val maxTokens: Int = 512,
) {
    /** 任一上限为零即代表全局自动召回已关闭。 */
    val recallEnabled: Boolean get() = maxItems > 0 && maxTokens > 0
}

/** 设置首页展示的摘要专用模型脱敏摘要。 */
data class MainSummaryProviderOverview(
    val name: String,
    val isEnabled: Boolean,
)

/** 设置首页展示的摘要记忆配置概览。 */
data class MainSummaryOverviewState(
    val autoSummaryEnabled: Boolean = false,
    val summaryByContextEnabled: Boolean = false,
    val triggerContextPercent: Int = DEFAULT_SUMMARY_CONTEXT_PERCENT,
    val triggerMessageCount: Int = 20,
    val selectedProvider: MainSummaryProviderOverview? = null,
)

/** 设置首页展示的上下文行为配置概览。 */
data class MainContextBehaviorSummaryState(
    val exampleDialogueBehavior: ExampleDialogueBehavior = ExampleDialogueBehavior.default,
    val maxHistoryMessages: Int = 0,
)

/** 设置首页“提示词与上下文”分区状态，仅承载概览行展示所需摘要。 */
data class MainPromptMemorySummaryState(
    val activePromptPresetName: String? = null,
    val summaryOverviewState: MainSummaryOverviewState = MainSummaryOverviewState(),
    val worldBookBudgetPercent: Int = 25,
    val worldBookVectorRecallEnabled: Boolean = false,
    val contextBehaviorSummary: MainContextBehaviorSummaryState = MainContextBehaviorSummaryState(),
)

/** 设置首页展示的 Agent 策略、工具与 MCP 运行概览，不含端点地址与凭据。 */
data class MainAgentSummaryState(
    /** 新建单聊或群聊时默认是否启用 Agent 模式。 */
    val defaultEnabled: Boolean = false,
    /** 当前生效策略是否为内置默认平衡策略。 */
    val activePolicyBuiltin: Boolean = true,
    /** 当前生效自定义策略的名称，内置策略为空。 */
    val activePolicyName: String = "",
    /** 当前已启用的 HTTP 工具数量。 */
    val enabledHttpToolCount: Int = 0,
    /** 当前已启用的 MCP 服务器数量。 */
    val enabledMcpServerCount: Int = 0,
    /** 已配置的 MCP 服务器总数。 */
    val totalMcpServerCount: Int = 0,
    /** 所有 MCP 服务器中等待用户核准的工具总数。 */
    val pendingReviewMcpToolCount: Int = 0,
)

/** 设置首页“对话与写作体验”分区状态，图片发送仅保留已落库配置用于摘要展示。 */
data class MainExperienceSettingsState(
    val streamEnabled: Boolean = true,
    val separateThinkWhenEditing: Boolean = true,
    val storyMarkdownRenderingEnabled: Boolean = false,
    val impersonationOutput: ImpersonationOutput = ImpersonationOutput.Message,
    val imageSendSettings: ImageSendSettings = ImageSendSettings(),
    val imageCaptionEnabled: Boolean = false,
)

/** 全局设置概览页状态树，各子节点与设置页分区卡片一一对应。 */
data class MainSettingsState(
    /** 用户身份紧凑卡状态。 */
    val identityState: MainUserIdentitySummaryState,
    /** 外观主题与明暗快切卡状态。 */
    val appearanceState: MainAppearanceSettingsState,
    /** 当前激活对话模型快切卡与生成参数摘要状态。 */
    val providerState: MainProviderSettingsState,
    /** 已启用的对话模型数量，用于模型管理入口摘要展示。 */
    val enabledProviderCount: Int = 0,
    /** 全部已创建的对话模型数量，用于模型管理入口摘要展示。 */
    val totalProviderCount: Int = 0,
    /** 向量化 API 端点配置摘要。 */
    val vectorSummaryState: MainVectorSummaryState = MainVectorSummaryState.Empty,
    /** 提示词、摘要、世界书与上下文行为分组摘要。 */
    val promptMemoryState: MainPromptMemorySummaryState = MainPromptMemorySummaryState(),
    /** Agent 与工具分组状态及子入口摘要。 */
    val agentSummaryState: MainAgentSummaryState = MainAgentSummaryState(),
    /** 记忆分组状态，承载默认自动召回开关、召回额度与目录入口。 */
    val memorySettingsState: MainMemorySettingsState = MainMemorySettingsState(),
    /** 对话与写作体验分组状态。 */
    val experienceState: MainExperienceSettingsState = MainExperienceSettingsState(),
    /** 会话数据导入读取状态。 */
    val chatDataManagementState: MainChatDataManagementState = MainChatDataManagementState.Idle,
    /** 搜索加速开关与应用级索引维护进度。 */
    val searchIndexState: SearchIndexState = SearchIndexState.Disabled,
    /** 调试功能区域状态。 */
    val debugState: MainDebugSettingsState,
    /** 当前安装包版本名称，用于关于入口副标题展示。 */
    val appVersionName: String = "",
)

/** 应用外观快切面板状态。 */
data class MainAppearanceSettingsState(
    /** 用户当前选择的配色主题模式。 */
    val themeMode: AppThemeMode,
)

/** 用户身份概览卡片状态，承载快速人设切换、头像预览与描述首行摘要。 */
data class MainUserIdentitySummaryState(
    val persona: PersonaSelection = PersonaSelection(),
    val userName: String,
    val descriptionPreview: String,
    val avatarState: MainUserAvatarState,
)

/** 用户头像展示状态。 */
sealed class MainUserAvatarState {
    data object None : MainUserAvatarState()

    data class Configured(val image: ImageBitmap?) : MainUserAvatarState()
}

/** 对话模型快切卡与生成参数入口状态；无可用模型时返回 Empty。 */
sealed class MainProviderSettingsState {
    data object Empty : MainProviderSettingsState()

    data class Available(
        /** 当前选中的模型配置 ID。 */
        val selectedProviderId: Long,
        /** 当前允许快速切换的已启用模型配置列表。 */
        val providers: List<MainProviderItem>,
        /** 当前模型的生成参数只读摘要。 */
        val generationSummary: MainGenerationSummaryState,
    ) : MainProviderSettingsState()
}

/** 当前模型配置在设置首页展示的生成参数摘要。 */
data class MainGenerationSummaryState(
    val temperature: Float,
    val topP: Float,
    val maxTokens: Int,
    val contextTokens: Int,
    val supportsSampling: Boolean = true,
)

/** 对话数据管理面板的文件读取状态。 */
sealed class MainChatDataManagementState {
    data object Idle : MainChatDataManagementState()

    data object Reading : MainChatDataManagementState()
}

/** Debug 设置面板状态。 */
data class MainDebugSettingsState(
    /** 是否启用调试模式。 */
    val enabled: Boolean,
    /** 是否自动淘汰超出上限的旧请求日志。 */
    val autoPruneEnabled: Boolean = true,
)

/** 将 LLMProvider 的生成参数映射为设置首页摘要模型。 */
internal fun LLMProvider.toGenerationSummaryState(): MainGenerationSummaryState {
    return MainGenerationSummaryState(
        temperature = temperature,
        topP = topP,
        maxTokens = maxTokens,
        contextTokens = contextTokens,
        supportsSampling = protocol.supportsSampling,
    )
}

/** 构建供应商配置概览子状态，无可用供应商时返回 Empty。 */
internal fun buildProviderSettingsState(
    providers: List<LLMProvider>,
    selectedProvider: LLMProvider?,
): MainProviderSettingsState {
    if (selectedProvider == null) return MainProviderSettingsState.Empty
    return MainProviderSettingsState.Available(
        selectedProviderId = selectedProvider.id,
        providers = providers.map { it.toMainProviderItem() },
        generationSummary = selectedProvider.toGenerationSummaryState(),
    )
}
