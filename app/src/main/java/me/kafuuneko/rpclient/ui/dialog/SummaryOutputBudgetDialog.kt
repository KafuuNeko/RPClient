package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.kafuuneko.rpclient.R

/**
 * 提示用户为摘要输入腾出上下文，并提供直接前往摘要设置的入口。
 * @param responseTokens 本次摘要预留的输出 Token 数。
 * @param contextTokens 本次所选摘要模型的上下文上限。
 * @param onDismissRequest 用户关闭提示。
 * @param onOpenSettings 用户前往通用摘要设置。
 */
@Composable
internal fun SummaryOutputBudgetDialog(
    responseTokens: Int,
    contextTokens: Int,
    onDismissRequest: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    // 展示本次请求实际使用的两项额度，便于判断应调整的预算。
    AppWarningDialog(
        onDismissRequest = onDismissRequest,
        title = stringResource(R.string.summary_output_budget_too_high_title),
        message = stringResource(
            R.string.summary_output_budget_too_high_message,
            stringResource(R.string.summary_response_tokens),
            responseTokens,
            contextTokens,
        ),
        confirmText = stringResource(R.string.summary_go_to_settings),
        onConfirm = onOpenSettings,
    )
}

/**
 * 询问是否用更高预算重试当前摘要。
 * @param proposedTokens 本次重试建议使用的输出 Token 数。
 * @param onDecision 用户是否确认重试，关闭弹窗时也会报告拒绝。
 */
@Composable
internal fun SummaryBudgetIncreaseDialog(proposedTokens: Int, onDecision: (Boolean) -> Unit) {
    AppConfirmDialog(
        onDismissRequest = { onDecision(false) },
        title = stringResource(R.string.summary_token_limit_title),
        message = stringResource(R.string.summary_budget_increase_message, proposedTokens),
        confirmText = stringResource(R.string.summary_budget_increase_retry),
        onConfirm = { onDecision(true) },
    )
}
