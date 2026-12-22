package me.kafuuneko.rpclient.feature.contextbehavior

import me.kafuuneko.rpclient.feature.contextbehavior.presentation.ContextBehaviorUiIntent
import me.kafuuneko.rpclient.feature.contextbehavior.presentation.ContextBehaviorUiState
import me.kafuuneko.rpclient.libs.AppModel
import me.kafuuneko.rpclient.libs.core.CoreViewModelWithEvent
import me.kafuuneko.rpclient.libs.core.UiIntentObserver
import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior

/**
 * 上下文与提示词行为设置页的状态持有者。
 *
 * 核心职责：
 * - 读取与保存示例对话注入行为、历史消息条数上限、思考块上下文回传及裁剪风险提示。
 * - 所有配置均属于轻量全局偏好，直接通过 [AppModel] 持久化并同步发布不可变状态。
 */
class ContextBehaviorViewModel :
    CoreViewModelWithEvent<ContextBehaviorUiIntent, ContextBehaviorUiState>(
        initStatus = ContextBehaviorUiState.None,
    ) {

    /** 初始化加载全局上下文行为偏好。 */
    @UiIntentObserver(ContextBehaviorUiIntent.Init::class)
    private fun onInit() {
        if (!isStateOf<ContextBehaviorUiState.None>()) return
        readNormalState().setup()
    }

    /** 页面恢复可见时同步最新偏好快照。 */
    @UiIntentObserver(ContextBehaviorUiIntent.Resume::class)
    private fun onResume() {
        if (!isStateOf<ContextBehaviorUiState.Normal>()) return
        readNormalState().setup()
    }

    /** 结束页面并保留上一帧画面。 */
    @UiIntentObserver(ContextBehaviorUiIntent.Back::class)
    private fun onBack() {
        if (uiStateFlow.value is ContextBehaviorUiState.Finished) return
        ContextBehaviorUiState.finished(uiStateFlow.value).setup()
    }

    /**
     * 更新示例对话进入 Prompt 时的处理行为。
     *
     * @param intent 选定的示例对话处理策略。
     */
    @UiIntentObserver(ContextBehaviorUiIntent.SelectExampleDialogueBehavior::class)
    private fun onSelectExampleDialogueBehavior(
        intent: ContextBehaviorUiIntent.SelectExampleDialogueBehavior,
    ) {
        val uiState = getOrNull<ContextBehaviorUiState.Normal>() ?: return
        AppModel.exampleDialogueBehavior = intent.behavior.persistedValue
        uiState.copy(exampleDialogueBehavior = intent.behavior).setup()
    }

    /**
     * 更新普通生成读取的最近历史消息条数上限，非正数回退为 0 表示不限制。
     *
     * @param intent 新的历史消息条数上限。
     */
    @UiIntentObserver(ContextBehaviorUiIntent.ChangeMaxHistoryMessages::class)
    private fun onChangeMaxHistoryMessages(
        intent: ContextBehaviorUiIntent.ChangeMaxHistoryMessages,
    ) {
        val uiState = getOrNull<ContextBehaviorUiState.Normal>() ?: return
        val value = intent.value.toIntOrNull()?.coerceAtLeast(0) ?: 0
        AppModel.maxPromptHistoryMessages = value
        uiState.copy(maxHistoryMessages = value).setup()
    }

    /**
     * 切换历史消息中的思考过程是否回传给模型作为上下文。
     *
     * @param intent 推理内容回传开关。
     */
    @UiIntentObserver(ContextBehaviorUiIntent.ToggleIncludeThinkInContext::class)
    private fun onToggleIncludeThinkInContext(
        intent: ContextBehaviorUiIntent.ToggleIncludeThinkInContext,
    ) {
        val uiState = getOrNull<ContextBehaviorUiState.Normal>() ?: return
        AppModel.includeThinkInContext = intent.enabled
        uiState.copy(includeThinkInContext = intent.enabled).setup()
    }

    /**
     * 切换历史消息因超出预算被裁剪时是否提示用户。
     *
     * @param intent 历史裁剪提示开关。
     */
    @UiIntentObserver(ContextBehaviorUiIntent.ToggleContextTrimmingAlert::class)
    private fun onToggleContextTrimmingAlert(
        intent: ContextBehaviorUiIntent.ToggleContextTrimmingAlert,
    ) {
        val uiState = getOrNull<ContextBehaviorUiState.Normal>() ?: return
        AppModel.contextTrimmingAlert = intent.enabled
        uiState.copy(contextTrimmingAlert = intent.enabled).setup()
    }

    private fun readNormalState(): ContextBehaviorUiState.Normal {
        return ContextBehaviorUiState.Normal(
            exampleDialogueBehavior = ExampleDialogueBehavior.fromPersistedValue(
                AppModel.exampleDialogueBehavior,
            ),
            maxHistoryMessages = AppModel.maxPromptHistoryMessages.coerceAtLeast(0),
            includeThinkInContext = AppModel.includeThinkInContext,
            contextTrimmingAlert = AppModel.contextTrimmingAlert,
        )
    }
}
