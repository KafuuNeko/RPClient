package me.kafuuneko.rpclient.feature.tokenusage

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToIndex
import me.kafuuneko.rpclient.feature.tokenusage.model.TokenUsageSummaryItem
import me.kafuuneko.rpclient.feature.tokenusage.model.toUiModel
import me.kafuuneko.rpclient.feature.tokenusage.presentation.TokenUsagePeriod
import me.kafuuneko.rpclient.feature.tokenusage.presentation.TokenUsageUiState
import me.kafuuneko.rpclient.feature.tokenusage.ui.TokenUsageLayout
import me.kafuuneko.rpclient.libs.room.model.LLMTokenUsageGroup
import me.kafuuneko.rpclient.ui.theme.AppTheme
import org.junit.Rule
import org.junit.Test

/** 验证排行在真实列表测量中保留端口不同的两组用量。 */
class TokenUsageRankingTest {
    @get:Rule
    val rule = createComposeRule()

    /** 从 HTTP 切到 HTTPS 后，两条历史的展示端点相同，必须能同时渲染。 */
    @Test
    fun defaultPortsCanShareTheSameDisplayedEndpoint() {
        val group = LLMTokenUsageGroup(
            effectiveModel = "model",
            apiHost = "example.org",
            apiPort = 80,
            requestCount = 1,
            inputTokens = 10,
            outputTokens = 5,
            latestTime = 1,
        )
        val state = TokenUsageUiState.Normal(
            selectedPeriod = TokenUsagePeriod.AllTime,
            summary = TokenUsageSummaryItem(requestCount = 2, inputTokens = 20, outputTokens = 10),
            groups = listOf(group, group.copy(apiPort = 443)).map { it.toUiModel(0.5f) },
            recentRecords = emptyList(),
        )
        rule.setContent { AppTheme(dynamicColor = false) { TokenUsageLayout(state) } }

        // 滚过筛选器和汇总卡片，让小屏设备也同时测量两行。
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(3)
        rule.onAllNodesWithText(group.apiHost).assertCountEquals(2)
    }
}
