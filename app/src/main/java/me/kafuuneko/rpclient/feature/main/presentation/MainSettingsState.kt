package me.kafuuneko.rpclient.feature.main.presentation

import androidx.annotation.StringRes
import androidx.compose.ui.graphics.ImageBitmap
import me.kafuuneko.rpclient.feature.main.model.MainProviderItem
import me.kafuuneko.rpclient.feature.main.model.toMainProviderItem
import me.kafuuneko.rpclient.libs.chat.ImpersonationOutput
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.libs.media.ImageSendSettings
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior
import me.kafuuneko.rpclient.libs.prompt.model.PromptPostProcessingMode
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.summary.DEFAULT_SUMMARY_CONTEXT_PERCENT
import me.kafuuneko.rpclient.libs.llm.model.supportsSampling
import me.kafuuneko.rpclient.libs.room.entity.LLMProvider
import me.kafuuneko.rpclient.libs.room.model.PersonaSelection
import me.kafuuneko.rpclient.libs.search.SearchIndexState
import me.kafuuneko.rpclient.model.AppThemeMode

/** 全局设置页层级路由目标，将重型配置表单收拢到对应二级视图。 */
enum class MainSettingsDestination {
    Overview,

    UserIdentity,

    Generation,

    Summary,

    ContextBehavior,

    ImageSend
}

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

/** 普通回复记忆召回上限摘要。 */
data class MainMemorySummaryState(
    val maxItems: Int = 6,
    val maxTokens: Int = 512,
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

/** 全局设置页状态树，各子状态与设置页的可渲染面板一一对应。 */
data class MainSettingsState(
    /** 当前设置层级所处的页面，默认展示分层概览目录。 */
    val destination: MainSettingsDestination = MainSettingsDestination.Overview,
    /** 设置页中应用配色主题的状态。 */
    val appearanceState: MainAppearanceSettingsState,
    /** 设置页中全局用户身份区域的状态。 */
    val identityState: MainUserIdentityState,
    /** 设置页中模型配置选择和参数状态。 */
    val providerState: MainProviderSettingsState,
    /** 已启用的对话模型数量，用于模型管理入口摘要展示。 */
    val enabledProviderCount: Int = 0,
    /** 全部已创建的对话模型数量，用于模型管理入口摘要展示。 */
    val totalProviderCount: Int = 0,
    /** 向量化 API 端点配置摘要。 */
    val vectorSummaryState: MainVectorSummaryState = MainVectorSummaryState.Empty,
    /** 世界书全局语义召回开关状态，供世界书入口摘要展示。 */
    val worldBookVectorRecallEnabled: Boolean = false,
    /** 角色记忆中心普通召回额度摘要。 */
    val memorySummaryState: MainMemorySummaryState = MainMemorySummaryState(),
    /** Agent 与工具分组状态及子入口摘要。 */
    val agentSummaryState: MainAgentSummaryState = MainAgentSummaryState(),
    /** 设置页中 Prompt 行为选项的状态。 */
    val promptBehaviorState: MainPromptBehaviorState,
    /** 设置页中世界书 Prompt 预算选项的状态。 */
    val worldInfoBudgetState: MainWorldInfoBudgetState,
    /** 设置页中自动摘要选项的状态。 */
    val summaryState: MainSummarySettingsState,
    /** 设置页中会话数据管理区域的状态。 */
    val chatDataManagementState: MainChatDataManagementState = MainChatDataManagementState.Idle,
    /** 设置页中调试功能区域的状态。 */
    val debugState: MainDebugSettingsState,
    /** 设置页中图片发送方式和自定义参数草稿。 */
    val imageSendState: MainImageSendState = MainImageSendState(),
    /** 搜索加速开关与应用级索引维护进度。 */
    val searchIndexState: SearchIndexState = SearchIndexState.Disabled,
    /** 单聊与群聊的消息编辑是否分离思考链。 */
    val separateThinkWhenEditing: Boolean = true,
    /** 扮演用户生成结果写入聊天记录或可编辑输入框。 */
    val impersonationOutput: ImpersonationOutput = ImpersonationOutput.Message,
    /** 当前启用的自定义提示词预设名称，为空表示使用系统默认预设。 */
    val activePromptPresetName: String? = null,
    /** 当前安装包版本名称，用于关于入口副标题展示。 */
    val appVersionName: String = "",
)

/** 应用外观设置面板状态。 */
data class MainAppearanceSettingsState(
    /** 用户当前选择的配色主题模式。 */
    val themeMode: AppThemeMode,
    /** 故事章节默认使用 Markdown 预览，关闭时保留原文编辑方式。 */
    val storyMarkdownRenderingEnabled: Boolean = false
)

/** 用户名称、描述和头像面板状态。 */
data class MainUserIdentityState(
    val persona: PersonaSelection = PersonaSelection(),
    /** 当前会话或 Prompt 使用的用户名称。 */
    val userName: String,
    /** 当前会话或 Prompt 使用的用户设定。 */
    val userDescription: String,
    /** 全局用户头像的加载与编辑状态。 */
    val avatarState: MainUserAvatarState
)

/**
 * 用户头像的配置状态。
 *
 * [Configured.image] 允许为空，以保留“头像已配置但文件暂时无法解码”时的清除入口。
 */
sealed class MainUserAvatarState {
    data object None : MainUserAvatarState()

    data class Configured(val image: ImageBitmap?) : MainUserAvatarState()
}

/** 模型配置面板状态；生成参数只在至少存在一个可用模型配置时进入状态树。 */
sealed class MainProviderSettingsState {
    data object Empty : MainProviderSettingsState()

    data class Available(
        /** 当前选中的模型配置 ID。 */
        val selectedProviderId: Long,
        /** 当前页面或设置允许选择的模型配置列表。 */
        val providers: List<MainProviderItem>,
        /** 模型生成参数编辑区域的状态。 */
        val generationParametersState: MainGenerationParametersState
    ) : MainProviderSettingsState()
}

/** 当前模型配置的生成参数快照。 */
data class MainGenerationParametersState(
    /** 控制模型输出随机性的温度参数。 */
    val temperature: Float,
    /** 限制模型候选词累计概率的 Top P 参数。 */
    val topP: Float,
    /** 单次生成允许返回的最大 Token 数。 */
    val maxTokens: Int,
    /** 模型输入与输出共享的上下文 Token 上限。 */
    val contextTokens: Int,
    /** 当前协议是否允许编辑采样参数。 */
    val supportsSampling: Boolean = true,
)

/** Prompt 行为面板状态。 */
data class MainPromptBehaviorState(
    /** 当前模型配置对应的 Prompt 后处理设置。 */
    val providerPostProcessingState: MainProviderPostProcessingState,
    /** 示例对话进入 Prompt 时采用的全局处理方式。 */
    val exampleDialogueBehavior: ExampleDialogueBehavior,
    /** 后续请求上下文是否包含历史消息中的推理块。 */
    val includeThinkInContext: Boolean,
    /** 普通生成最多读取的最近历史消息数，0 表示不限制。 */
    val maxHistoryMessages: Int,
    /** 上下文裁剪风险提示是否启用。 */
    val contextTrimmingAlert: Boolean,
    /** 当前会话是否启用流式生成。 */
    val streamEnabled: Boolean,
)

/** 仅在存在当前模型配置时允许修改其 Prompt 后处理模式。 */
sealed class MainProviderPostProcessingState {
    data object Unavailable : MainProviderPostProcessingState()

    data class Available(
        /** 当前流程采用的处理模式。 */
        val mode: PromptPostProcessingMode
    ) : MainProviderPostProcessingState()
}

/** 世界书 Prompt 预算面板状态。 */
data class MainWorldInfoBudgetState(
    /** 世界书预算占可用上下文的百分比。 */
    val budgetPercent: Int,
    /** 世界书预算允许使用的绝对 Token 上限。 */
    val budgetCap: Int,
    /** 世界书固定预算超过可用上下文时是否提示。 */
    val overflowAlert: Boolean
)

enum class MainSummarySettingsTab {
    General,

    Conversation
}

/** 通用摘要参数与对话摘要行为面板状态。 */
data class MainSummarySettingsState(
    /** 单聊与群聊生成摘要时采用的历史选择策略。 */
    val mode: SummaryMode = SummaryMode.Raw,
    /** 当前选中的模型配置 ID。 */
    val selectedProviderId: Long = 0L,
    /** 当前页面或设置允许选择的模型配置列表。 */
    val providers: List<MainProviderItem> = emptyList(),
    /** 是否启用达到阈值后自动生成摘要。 */
    val autoSummaryEnabled: Boolean,
    /** 触发自动摘要所需的新增消息数量。 */
    val triggerMessageCount: Int,
    /** 自动摘要期望控制的最大字数。 */
    val wordsLimit: Int,
    /** 单次摘要请求允许处理的最大消息数。 */
    val maxMessagesPerRequest: Int,
    /** 当前设置为模型回复预留的 Token 数。 */
    val responseTokens: Int,
    /** 摘要注入 Prompt 的角色与深度设置。 */
    val injectionState: MainSummaryInjectionState,
    /** 当前界面选中的标签页。 */
    val selectedTab: MainSummarySettingsTab = MainSummarySettingsTab.General,
    /** 自动摘要根据回复前的输入预算占比触发。 */
    val summaryByContextEnabled: Boolean = false,
    /** 用户配置的输入预算占比阈值。 */
    val triggerContextPercent: Int = DEFAULT_SUMMARY_CONTEXT_PERCENT,
)

/** 摘要注入位置；只有聊天历史内注入需要额外的深度和角色。 */
sealed class MainSummaryInjectionState(
    val position: SummaryInjectionPosition
) {
    data object None : MainSummaryInjectionState(SummaryInjectionPosition.None)

    data object BeforeMain : MainSummaryInjectionState(SummaryInjectionPosition.BeforeMain)

    data object AfterMain : MainSummaryInjectionState(SummaryInjectionPosition.AfterMain)

    data class InChat(
        /** 当前内容相对聊天末尾的插入或扫描深度。 */
        val depth: Int,
        /** 摘要注入聊天历史内部时采用的消息角色。 */
        val role: SummaryInjectionRole
    ) : MainSummaryInjectionState(SummaryInjectionPosition.InChat)
}

/** 图片发送面板；输入草稿与已保存配置分离，非法输入不会影响正在准备的请求。 */
data class MainImageSendState(
    val mode: ImageSendMode = ImageSendMode.Auto,
    val maxFileKiB: String = "2048",
    val maxWidth: String = "1536",
    val maxHeight: String = "1536",
    val hasChanges: Boolean = false,
    @param:StringRes val errorResId: Int? = null
) {
    companion object {
        /**
         * 从已校验偏好创建面板草稿。
         * @param settings 当前已保存参数。
         * @return 未修改的可编辑面板状态。
         */
        fun from(settings: ImageSendSettings): MainImageSendState = MainImageSendState(
            mode = settings.mode,
            maxFileKiB = settings.maxFileKiB.toString(),
            maxWidth = settings.maxWidth.toString(),
            maxHeight = settings.maxHeight.toString(),
        )
    }
}

internal fun SummaryInjectionPosition.toMainSummaryInjectionState(
    depth: Int,
    role: SummaryInjectionRole,
): MainSummaryInjectionState {
    return when (this) {
        SummaryInjectionPosition.None -> MainSummaryInjectionState.None
        SummaryInjectionPosition.BeforeMain -> MainSummaryInjectionState.BeforeMain
        SummaryInjectionPosition.AfterMain -> MainSummaryInjectionState.AfterMain
        SummaryInjectionPosition.InChat -> MainSummaryInjectionState.InChat(
            depth = depth,
            role = role,
        )
    }
}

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

/** 将 LLMProvider 的生成参数映射为可编辑状态模型。 */
internal fun LLMProvider.toGenerationParametersState(): MainGenerationParametersState {
    return MainGenerationParametersState(
        temperature = temperature,
        topP = topP,
        maxTokens = maxTokens,
        contextTokens = contextTokens,
        supportsSampling = protocol.supportsSampling,
    )
}

/** 构建供应商配置子状态，无可用供应商时返回 Empty。 */
internal fun buildProviderSettingsState(
    providers: List<LLMProvider>,
    selectedProvider: LLMProvider?,
): MainProviderSettingsState {
    if (selectedProvider == null) return MainProviderSettingsState.Empty
    return MainProviderSettingsState.Available(
        selectedProviderId = selectedProvider.id,
        providers = providers.map { it.toMainProviderItem() },
        generationParametersState = selectedProvider.toGenerationParametersState(),
    )
}

/** 解析当前供应商生效的 Prompt 后处理模式枚举。 */
internal fun LLMProvider.postProcessingMode(): PromptPostProcessingMode {
    return PromptPostProcessingMode.fromOrdinal(promptPostProcessingMode)
}
