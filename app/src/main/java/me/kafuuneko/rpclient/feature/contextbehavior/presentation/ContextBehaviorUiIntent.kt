package me.kafuuneko.rpclient.feature.contextbehavior.presentation

import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior

/** 上下文行为设置页可接收的全部用户意图。 */
sealed class ContextBehaviorUiIntent {
    data object Init : ContextBehaviorUiIntent()

    data object Resume : ContextBehaviorUiIntent()

    data object Back : ContextBehaviorUiIntent()

    data class SelectExampleDialogueBehavior(
        val behavior: ExampleDialogueBehavior,
    ) : ContextBehaviorUiIntent()

    data class ChangeMaxHistoryMessages(val value: String) : ContextBehaviorUiIntent()

    data class ToggleIncludeThinkInContext(val enabled: Boolean) : ContextBehaviorUiIntent()

    data class ToggleContextTrimmingAlert(val enabled: Boolean) : ContextBehaviorUiIntent()
}
