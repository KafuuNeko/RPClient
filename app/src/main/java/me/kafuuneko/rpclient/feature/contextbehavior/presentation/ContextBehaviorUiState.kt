package me.kafuuneko.rpclient.feature.contextbehavior.presentation

import me.kafuuneko.rpclient.libs.prompt.model.ExampleDialogueBehavior

/** 上下文与提示词行为设置页状态树。 */
sealed class ContextBehaviorUiState {
    data object None : ContextBehaviorUiState()

    data class Normal(
        /** 示例对话进入 Prompt 时采用的全局处理方式。 */
        val exampleDialogueBehavior: ExampleDialogueBehavior,
        /** 普通生成最多读取的最近历史消息数，0 表示不限制。 */
        val maxHistoryMessages: Int,
        /** 后续请求上下文是否包含历史消息中的思考块。 */
        val includeThinkInContext: Boolean,
        /** 上下文裁剪风险提示是否启用。 */
        val contextTrimmingAlert: Boolean,
    ) : ContextBehaviorUiState()

    data class Finished(val previous: ContextBehaviorUiState) : ContextBehaviorUiState()

    companion object {
        /**
         * 构造页面结束状态，避免重复包裹 [Finished] 造成递归渲染。
         *
         * @param previous 退出前最后一次可渲染的状态。
         * @return 保留原画面的结束状态。
         */
        fun finished(previous: ContextBehaviorUiState): ContextBehaviorUiState {
            if (previous is Finished) return previous
            return Finished(previous)
        }
    }
}
