package me.kafuuneko.rpclient.libs.prompt.summary

import me.kafuuneko.rpclient.libs.prompt.model.PromptInspection

internal const val DEFAULT_SUMMARY_CONTEXT_PERCENT = 80
internal val SUMMARY_CONTEXT_PERCENT_RANGE = 1..100

/**
 * 判断裁剪前的估算量是否达到输入预算占比阈值。
 * @param thresholdPercent 用户设置的百分比。
 * @return 达到阈值时为 true；预算无效时为 false。
 */
internal fun PromptInspection.reachesSummaryContextThreshold(thresholdPercent: Int): Boolean {
    if (promptBudget <= 0) return false
    // 使用长整数交叉相乘，避免百万级上下文的舍入误差和极值溢出。
    val threshold = thresholdPercent.coerceIn(SUMMARY_CONTEXT_PERCENT_RANGE)
    return inputTokensBeforeTrimming.toLong() * 100 >= promptBudget.toLong() * threshold
}
