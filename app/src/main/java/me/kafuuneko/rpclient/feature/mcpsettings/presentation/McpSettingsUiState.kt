package me.kafuuneko.rpclient.feature.mcpsettings.presentation

import androidx.annotation.StringRes
import me.kafuuneko.rpclient.libs.llm.LocalNetworkAccess
import me.kafuuneko.rpclient.libs.llm.isExplicitLocalNetworkHost
import me.kafuuneko.rpclient.libs.llm.mayRequireToolLocalNetworkAccess
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.model.resolveLocalNetworkBannerState
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpSecretEditMode
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerDetail
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSummary
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpTransportType

/**
 * MCP 管理页主状态树，与界面视图结构一一对应。
 * - 不直接持有 Room 实体、API 密钥正文或自定义请求头值。
 * - 通过 [Finished] 携带上一帧可渲染状态，防止销毁 Activity 时闪白。
 */
sealed interface McpSettingsUiState {
    data object None : McpSettingsUiState

    data class Normal(
        val servers: List<McpServerSummary> = emptyList(),
        val page: McpSettingsPageState = McpSettingsPageState.ServerList,
        val dialog: McpSettingsDialogState = McpSettingsDialogState.None,
        val busy: Boolean = false,
        val refreshingServerId: String? = null,
        val localNetworkAccess: LocalNetworkAccess = LocalNetworkAccess.Available,
    ) : McpSettingsUiState {
        val localNetworkBanner: LocalNetworkBannerState = resolveLocalNetworkBannerState(
            mayRequireLocalNetwork = when (page) {
                is McpSettingsPageState.Detail -> page.detail.summary.let {
                    it.allowLocal && mayRequireToolLocalNetworkAccess(
                        it.displayUrl
                    )
                }

                // 列表仅提示启用的局域网服务，分流域名仍可从详情页手动授权。
                McpSettingsPageState.ServerList -> servers.any {
                    it.enabled && it.allowLocal && isExplicitLocalNetworkHost(it.displayUrl)
                }

                is McpSettingsPageState.Editor -> false
            },
            localNetworkAccess = localNetworkAccess,
        )
    }

    data class Finished(val previous: McpSettingsUiState) : McpSettingsUiState
}

/** 详情页分段标签，对应概览、工具、提示词与资源四个视图。 */
enum class McpDetailTab {
    Overview,
    Tools,
    Prompts,
    Resources,
}

/** 详情页与编辑表单展示的本地化结构化错误。 */
data class McpUiError(
    @param:StringRes val messageRes: Int,
    val httpStatus: Int? = null,
)

/** 管理页内部子页面状态：服务器列表、服务器详情与新增/编辑表单互斥呈现。 */
sealed interface McpSettingsPageState {
    /** 服务器列表视图。 */
    data object ServerList : McpSettingsPageState

    /**
     * 单个 MCP 服务器详情视图。
     *
     * @property detail 已加载的脱敏服务器详情、指令及目录。
     * @property selectedTab 当前选中的详情分段标签。
     * @property expandedToolNames 当前展开参数与 Schema 预览的工具原名集合。
     * @property lastError 最近一次刷新失败时的分类错误提示。
     */
    data class Detail(
        val detail: McpServerDetail,
        val selectedTab: McpDetailTab = McpDetailTab.Overview,
        val expandedToolNames: Set<String> = emptySet(),
        val lastError: McpUiError? = null,
    ) : McpSettingsPageState

    /**
     * MCP 服务器新增/编辑表单视图；密钥与请求头值仅留存于输入控件瞬态，不进入状态树。
     *
     * @property returnToDetailId 从详情页进入编辑时记录返回目标 ID；从列表进入时为 null。
     * @property existingId 编辑已有连接时的目标 ID；新建时为 null。
     * @property name 服务器显示名草稿。
     * @property url 服务器地址草稿。
     * @property transport 当前选择的传输方式。
     * @property allowLocal 是否允许访问本机与局域网地址。
     * @property hasExistingBearer 已有连接是否保存了 Bearer API 密钥。
     * @property bearerMode 本次保存对 API 密钥的处理策略。
     * @property existingHeaderNames 已有连接保存的自定义请求头名称列表（不含值）。
     * @property headersMode 本次保存对自定义请求头的处理策略。
     * @property validationError 保存前校验失败的本地化错误。
     */
    data class Editor(
        val returnToDetailId: String? = null,
        val existingId: String? = null,
        val name: String = "",
        val url: String = "",
        val transport: McpTransportType = McpTransportType.StreamableHttp,
        val allowLocal: Boolean = false,
        val hasExistingBearer: Boolean = false,
        val bearerMode: McpSecretEditMode = McpSecretEditMode.Replace,
        val existingHeaderNames: List<String> = emptyList(),
        val headersMode: McpSecretEditMode = McpSecretEditMode.Replace,
        val validationError: McpUiError? = null,
    ) : McpSettingsPageState {
        val isEditing: Boolean get() = existingId != null
    }
}

/** MCP 管理页互斥弹窗状态。 */
sealed interface McpSettingsDialogState {
    data object None : McpSettingsDialogState

    data class DeleteServer(
        val serverId: String,
        val serverName: String,
    ) : McpSettingsDialogState
}
