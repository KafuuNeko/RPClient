package me.kafuuneko.rpclient.feature.toolsettings.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup

/** 应用通用的工具授权、记忆权限和运行限额。 */
data class AgentPolicyUiState(
    val tools: List<AgentToolItem> = emptyList(),
    val enabledToolIds: Set<String> = emptySet(),
    val memoryReadOnly: Boolean = false,
    val autoPromoteMemory: Boolean = false,
    val limits: AgentLimitDraft = AgentLimitDraft(),
)

/** 单个可选工具的展示元数据。 */
data class AgentToolItem(
    val id: String,
    @param:StringRes val labelRes: Int,
    val group: ToolGroup,
    val writesMemory: Boolean = false,
    val label: String? = null,
    val needsConfiguration: Boolean = false,
    val globallyDisabled: Boolean = false,
)

/** 单次运行成本与压缩水位的可编辑草稿。 */
data class AgentLimitDraft(
    val rounds: String = DEFAULT_ROUNDS.toString(),
    val calls: String = DEFAULT_CALLS.toString(),
    val requests: String = DEFAULT_REQUESTS.toString(),
    val tokens: String = DEFAULT_TOKENS.toString(),
    val seconds: String = DEFAULT_SECONDS.toString(),
    val toolSeconds: String = "30",
    val groupRequests: String = "32",
    val groupTokens: String = "256000",
    val autoBatches: String = "3",
    val groupSeconds: String = "900",
    val watermark: String = DEFAULT_WATERMARK.toString(),
) {
    companion object {
        const val DEFAULT_ROUNDS = 5
        const val DEFAULT_CALLS = 20
        const val DEFAULT_REQUESTS = 8
        const val DEFAULT_TOKENS = 64_000
        const val DEFAULT_SECONDS = 180
        const val DEFAULT_WATERMARK = 80
    }
}

/** 运行限额弹窗中的可编辑字段。 */
enum class AgentLimitField {
    Rounds, Calls, Requests, Tokens, Seconds, ToolSeconds, GroupRequests, GroupTokens,
    AutoBatches, GroupSeconds, Watermark
}
