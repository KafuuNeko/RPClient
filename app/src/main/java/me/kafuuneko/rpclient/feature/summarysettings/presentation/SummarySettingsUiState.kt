package me.kafuuneko.rpclient.feature.summarysettings.presentation

import me.kafuuneko.rpclient.feature.summarysettings.model.SummaryProviderItem
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionPosition
import me.kafuuneko.rpclient.libs.prompt.model.SummaryInjectionRole
import me.kafuuneko.rpclient.libs.prompt.model.SummaryMode
import me.kafuuneko.rpclient.libs.prompt.summary.DEFAULT_SUMMARY_CONTEXT_PERCENT

/** 摘要设置页状态树，按通用摘要与对话摘要两个分段标签组织子节点。 */
sealed class SummarySettingsUiState {
    data object None : SummarySettingsUiState()

    data class Normal(
        /** 当前展示的摘要设置分段标签。 */
        val selectedTab: SummarySettingsTab = SummarySettingsTab.General,
        /** 通用摘要参数（模型、目标字数、回复 Token 上限）。 */
        val generalState: SummaryGeneralState,
        /** 对话自动摘要触发条件、模式与注入策略。 */
        val conversationState: SummaryConversationState,
    ) : SummarySettingsUiState()

    data class Finished(val previous: SummarySettingsUiState) : SummarySettingsUiState()

    companion object {
        /**
         * 构造页面结束状态，避免重复包裹 [Finished] 造成递归渲染。
         *
         * @param previous 退出前最后一次可渲染的状态。
         * @return 保留原画面的结束状态。
         */
        fun finished(previous: SummarySettingsUiState): SummarySettingsUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}

/** 摘要设置页内部分段标签。 */
enum class SummarySettingsTab {
    General,

    Conversation
}

/** 通用摘要参数面板状态。 */
data class SummaryGeneralState(
    val selectedProviderId: Long = 0L,
    val providers: List<SummaryProviderItem> = emptyList(),
    val wordsLimit: Int,
    val responseTokens: Int,
)

/** 对话摘要行为面板状态。 */
data class SummaryConversationState(
    val autoSummaryEnabled: Boolean,
    val summaryByContextEnabled: Boolean = false,
    val triggerContextPercent: Int = DEFAULT_SUMMARY_CONTEXT_PERCENT,
    val triggerMessageCount: Int,
    val mode: SummaryMode = SummaryMode.Raw,
    val maxMessagesPerRequest: Int,
    val injectionState: SummaryInjectionState,
)

/** 摘要注入位置；仅聊天历史内部注入需要额外的深度与角色配置。 */
sealed class SummaryInjectionState(
    val position: SummaryInjectionPosition,
) {
    data object None : SummaryInjectionState(SummaryInjectionPosition.None)

    data object BeforeMain : SummaryInjectionState(SummaryInjectionPosition.BeforeMain)

    data object AfterMain : SummaryInjectionState(SummaryInjectionPosition.AfterMain)

    data class InChat(
        val depth: Int,
        val role: SummaryInjectionRole,
    ) : SummaryInjectionState(SummaryInjectionPosition.InChat)
}

/** 按注入位置枚举构建对应的注入配置子状态。 */
internal fun SummaryInjectionPosition.toSummaryInjectionState(
    depth: Int,
    role: SummaryInjectionRole,
): SummaryInjectionState {
    return when (this) {
        SummaryInjectionPosition.None -> SummaryInjectionState.None
        SummaryInjectionPosition.BeforeMain -> SummaryInjectionState.BeforeMain
        SummaryInjectionPosition.AfterMain -> SummaryInjectionState.AfterMain
        SummaryInjectionPosition.InChat -> SummaryInjectionState.InChat(
            depth = depth,
            role = role,
        )
    }
}
