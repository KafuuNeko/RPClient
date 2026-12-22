package me.kafuuneko.rpclient.feature.summarysettings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.feature.summarysettings.model.toSummaryProviderItem
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummaryConversationState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummaryGeneralState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummaryInjectionState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsTab
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsUiIntent
import me.kafuuneko.rpclient.feature.summarysettings.presentation.SummarySettingsUiState
import me.kafuuneko.rpclient.feature.summarysettings.presentation.toSummaryInjectionState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.summary.SUMMARY_CONTEXT_PERCENT_RANGE
import me.kafuuneko.rpclient.libs.room.repository.LLMRepository
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * 全局摘要记忆设置页的状态持有者。
 *
 * 核心职责：
 * - 加载可用摘要专用模型列表与通用/对话两类摘要持久化偏好。
 * - 服务主设置页进入及单聊、群聊、故事编辑器的预算预警直达入口。
 * - 校验并即时保存字数目标、回复 Token、触发阈值及 Prompt 注入策略。
 */
class SummarySettingsViewModel :
    CoreViewModelWithEvent<SummarySettingsUiIntent, SummarySettingsUiState>(
        initStatus = SummarySettingsUiState.None,
    ), KoinComponent {
    private val mLLMRepository by inject<LLMRepository>()

    /** 初始化加载模型列表及全部摘要偏好。 */
    @UiIntentObserver(SummarySettingsUiIntent.Init::class)
    private suspend fun onInit() {
        if (!isStateOf<SummarySettingsUiState.None>()) return
        buildNormalState(selectedTab = SummarySettingsTab.General).setup()
    }

    /** 页面恢复可见时刷新模型列表与配置，并保留当前所在标签页。 */
    @UiIntentObserver(SummarySettingsUiIntent.Resume::class)
    private suspend fun onResume() {
        val current = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val refreshed = buildNormalState(selectedTab = current.selectedTab)
        val latest = getOrNull<SummarySettingsUiState.Normal>() ?: return
        refreshed.copy(selectedTab = latest.selectedTab).setup()
    }

    /** 结束摘要设置页并保留上一帧画面。 */
    @UiIntentObserver(SummarySettingsUiIntent.Back::class)
    private fun onBack() {
        if (uiStateFlow.value is SummarySettingsUiState.Finished) return
        SummarySettingsUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 切换通用摘要与对话摘要两个分段标签。
     *
     * @param intent 选中的摘要设置页签。
     */
    @UiIntentObserver(SummarySettingsUiIntent.SelectTab::class)
    private fun onSelectTab(intent: SummarySettingsUiIntent.SelectTab) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        if (uiState.selectedTab == intent.tab) return
        uiState.copy(selectedTab = intent.tab).setup()
    }

    /**
     * 选择摘要专用模型配置，ID 为 0 时跟随当前全局对话模型。
     *
     * @param intent 要使用的摘要模型标识。
     */
    @UiIntentObserver(SummarySettingsUiIntent.SelectProvider::class)
    private fun onSelectProvider(intent: SummarySettingsUiIntent.SelectProvider) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val general = uiState.generalState
        if (intent.providerId != 0L && general.providers.none { it.id == intent.providerId }) {
            return
        }
        AppModel.summaryLLMProvider = intent.providerId
        // 切离已禁用模型后立即从候选列表收敛掉无效禁用项。
        val visibleProviders = general.providers.filter { provider ->
            provider.isEnabled || provider.id == intent.providerId
        }
        uiState.copy(
            generalState = general.copy(
                selectedProviderId = intent.providerId,
                providers = visibleProviders,
            ),
        ).setup()
    }

    /**
     * 修改摘要期望控制的目标字数上限。
     *
     * @param intent 新的摘要目标字数。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ChangeWordsLimit::class)
    private fun onChangeWordsLimit(intent: SummarySettingsUiIntent.ChangeWordsLimit) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val value = parseClampedInt(value = intent.value, minimum = 50)
        AppModel.summaryWordsLimit = value
        uiState.copy(generalState = uiState.generalState.copy(wordsLimit = value)).setup()
    }

    /**
     * 修改摘要请求预留的最大回复 Token 数。
     *
     * @param intent 要为摘要响应预留的 Token 数。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ChangeResponseTokens::class)
    private fun onChangeResponseTokens(intent: SummarySettingsUiIntent.ChangeResponseTokens) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val value = parseClampedInt(value = intent.value, minimum = 128)
        AppModel.summaryResponseTokens = value
        uiState.copy(generalState = uiState.generalState.copy(responseTokens = value)).setup()
    }

    /**
     * 切换是否开启长对话自动摘要。
     *
     * @param intent 自动摘要开关。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ToggleAutoSummary::class)
    private fun onToggleAutoSummary(intent: SummarySettingsUiIntent.ToggleAutoSummary) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        AppModel.autoSummaryEnabled = intent.enabled
        uiState.copy(
            conversationState = uiState.conversationState.copy(autoSummaryEnabled = intent.enabled),
        ).setup()
    }

    /**
     * 切换自动摘要的触发依据（按输入预算占比 / 按消息条数）。
     *
     * @param intent 按上下文占比或消息数触发的选择。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ToggleSummaryByContext::class)
    private fun onToggleSummaryByContext(intent: SummarySettingsUiIntent.ToggleSummaryByContext) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        AppModel.summaryByContextEnabled = intent.enabled
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                summaryByContextEnabled = intent.enabled,
            ),
        ).setup()
    }

    /**
     * 更新按输入预算占比触发自动摘要的百分比阈值。
     *
     * @param intent 新的上下文占比阈值。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ChangeTriggerContextPercent::class)
    private fun onChangeTriggerContextPercent(
        intent: SummarySettingsUiIntent.ChangeTriggerContextPercent,
    ) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val value = intent.value.coerceIn(SUMMARY_CONTEXT_PERCENT_RANGE)
        AppModel.summaryTriggerContextPercent = value
        uiState.copy(
            conversationState = uiState.conversationState.copy(triggerContextPercent = value),
        ).setup()
    }

    /**
     * 修改按新增消息数触发自动摘要的条数阈值。
     *
     * @param intent 触发摘要的新增消息数。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ChangeTriggerMessageCount::class)
    private fun onChangeTriggerMessageCount(
        intent: SummarySettingsUiIntent.ChangeTriggerMessageCount,
    ) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val value = parseClampedInt(value = intent.value, minimum = 1)
        AppModel.summaryTriggerMessageCount = value
        uiState.copy(
            conversationState = uiState.conversationState.copy(triggerMessageCount = value),
        ).setup()
    }

    /**
     * 选择单聊与群聊生成摘要时使用的历史素材模式。
     *
     * @param intent 待采用的摘要素材模式。
     */
    @UiIntentObserver(SummarySettingsUiIntent.SelectMode::class)
    private fun onSelectMode(intent: SummarySettingsUiIntent.SelectMode) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        AppModel.summaryMode = intent.mode.persistedValue
        uiState.copy(
            conversationState = uiState.conversationState.copy(mode = intent.mode),
        ).setup()
    }

    /**
     * 修改 Raw 模式下单次摘要请求包含的最大历史消息条数。
     *
     * @param intent 单次摘要读取的历史条数上限。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ChangeMaxMessagesPerRequest::class)
    private fun onChangeMaxMessagesPerRequest(
        intent: SummarySettingsUiIntent.ChangeMaxMessagesPerRequest,
    ) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val value = parseClampedInt(value = intent.value, minimum = 0)
        AppModel.summaryMaxMessagesPerRequest = value
        uiState.copy(
            conversationState = uiState.conversationState.copy(maxMessagesPerRequest = value),
        ).setup()
    }

    /**
     * 选择摘要内容注入到 Prompt 上下文的位置。
     *
     * @param intent 摘要在上下文中的目标位置。
     */
    @UiIntentObserver(SummarySettingsUiIntent.SelectInjectionPosition::class)
    private fun onSelectInjectionPosition(intent: SummarySettingsUiIntent.SelectInjectionPosition) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        AppModel.summaryInjectionPosition = intent.position.persistedValue
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                injectionState = buildInjectionState(intent.position),
            ),
        ).setup()
    }

    /**
     * 修改摘要注入聊天历史内部时的倒数深度。
     *
     * @param intent 从最近消息倒数的注入深度。
     */
    @UiIntentObserver(SummarySettingsUiIntent.ChangeInjectionDepth::class)
    private fun onChangeInjectionDepth(intent: SummarySettingsUiIntent.ChangeInjectionDepth) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val injection = uiState.conversationState.injectionState
            as? SummaryInjectionState.InChat
            ?: return
        val value = parseClampedInt(value = intent.value, minimum = 0)
        AppModel.summaryInjectionDepth = value
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                injectionState = injection.copy(depth = value),
            ),
        ).setup()
    }

    /**
     * 选择摘要注入为历史消息时使用的消息角色。
     *
     * @param intent 摘要使用的消息角色。
     */
    @UiIntentObserver(SummarySettingsUiIntent.SelectInjectionRole::class)
    private fun onSelectInjectionRole(intent: SummarySettingsUiIntent.SelectInjectionRole) {
        val uiState = getOrNull<SummarySettingsUiState.Normal>() ?: return
        val injection = uiState.conversationState.injectionState
            as? SummaryInjectionState.InChat
            ?: return
        AppModel.summaryInjectionRole = intent.role.persistedValue
        uiState.copy(
            conversationState = uiState.conversationState.copy(
                injectionState = injection.copy(role = intent.role),
            ),
        ).setup()
    }

    /** 装配摘要设置页全量状态。 */
    private suspend fun buildNormalState(
        selectedTab: SummarySettingsTab,
    ): SummarySettingsUiState.Normal {
        // 在 IO 线程读取全部模型，仅保留已启用项及当前已选中的旧项。
        val allProviders = withContext(Dispatchers.IO) {
            mLLMRepository.getAllProviders()
        }
        val selectedProviderId = AppModel.summaryLLMProvider
        val visibleProviders = allProviders
            .filter { provider -> provider.isEnabled || provider.id == selectedProviderId }
            .map { provider -> provider.toSummaryProviderItem() }
        val injectionPosition = SummaryInjectionPosition.fromPersistedValue(
            AppModel.summaryInjectionPosition,
        )
        return SummarySettingsUiState.Normal(
            selectedTab = selectedTab,
            generalState = SummaryGeneralState(
                selectedProviderId = selectedProviderId,
                providers = visibleProviders,
                wordsLimit = AppModel.summaryWordsLimit,
                responseTokens = AppModel.summaryResponseTokens,
            ),
            conversationState = SummaryConversationState(
                autoSummaryEnabled = AppModel.autoSummaryEnabled,
                summaryByContextEnabled = AppModel.summaryByContextEnabled,
                triggerContextPercent = AppModel.summaryTriggerContextPercent.coerceIn(
                    SUMMARY_CONTEXT_PERCENT_RANGE,
                ),
                triggerMessageCount = AppModel.summaryTriggerMessageCount,
                mode = SummaryMode.fromPersistedValue(AppModel.summaryMode),
                maxMessagesPerRequest = AppModel.summaryMaxMessagesPerRequest,
                injectionState = buildInjectionState(injectionPosition),
            ),
        )
    }

    private fun buildInjectionState(position: SummaryInjectionPosition): SummaryInjectionState {
        return position.toSummaryInjectionState(
            depth = AppModel.summaryInjectionDepth,
            role = SummaryInjectionRole.fromPersistedValue(AppModel.summaryInjectionRole),
        )
    }

    private fun parseClampedInt(value: String, minimum: Int): Int {
        return value.toIntOrNull()?.coerceAtLeast(minimum) ?: minimum
    }
}
