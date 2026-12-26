package me.kafuuneko.rpclient.feature.mcpsettings.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpDetailTab
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsPageState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpUiError
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpCapabilities
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerDetail
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSummary
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpToolCatalogItem
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpToolParameterInfo
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpTransportType
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface

/**
 * MCP 服务器管理页 Compose 主入口。
 * - 按状态树互斥渲染服务器列表、服务器详情与新增/编辑表单。
 * - 结束过渡态继续渲染 [McpSettingsUiState.Finished.previous] 并屏蔽交互，避免闪白。
 *
 * @param uiState 当前管理页状态树。
 * @param emit 将用户交互意图发送至 ViewModel。
 */
@Composable
fun McpSettingsLayout(
    uiState: McpSettingsUiState,
    emit: McpSettingsUiIntent.() -> Unit = {},
) {
    // 结束过渡期只复用上一帧画面，不能再次向已结束的页面派发操作。
    BackHandler(enabled = uiState is McpSettingsUiState.Normal) {
        McpSettingsUiIntent.Back.emit()
    }
    when (uiState) {
        McpSettingsUiState.None -> Unit
        is McpSettingsUiState.Finished -> McpSettingsLayout(
            uiState = uiState.previous,
            emit = {},
        )

        is McpSettingsUiState.Normal -> {
            when (val page = uiState.page) {
                McpSettingsPageState.ServerList -> {
                    McpServerListScreen(
                        localNetworkBanner = uiState.localNetworkBanner,
                        servers = uiState.servers,
                        busy = uiState.busy,
                        refreshingServerId = uiState.refreshingServerId,
                        emit = emit,
                    )
                }

                is McpSettingsPageState.Detail -> {
                    McpServerDetailScreen(
                        localNetworkBanner = uiState.localNetworkBanner,
                        state = page,
                        busy = uiState.busy,
                        refreshing = uiState.refreshingServerId == page.detail.summary.id,
                        emit = emit,
                    )
                }

                is McpSettingsPageState.Editor -> {
                    McpServerEditorScreen(
                        state = page,
                        busy = uiState.busy,
                        emit = emit,
                    )
                }
            }
            DialogSwitch(state = uiState, emit = emit)
        }
    }
}

/** 将传输方式枚举映射为本地化显示名称。 */
@Composable
internal fun McpTransportType.label(): String = when (this) {
    McpTransportType.StreamableHttp -> stringResource(R.string.mcp_transport_streamable_http)
    McpTransportType.LegacySse -> stringResource(R.string.mcp_transport_sse_legacy)
}

/** 将结构化错误映射为完整的本地化错误文案。 */
@Composable
internal fun McpUiError.resolveText(): String = if (httpStatus != null) {
    stringResource(messageRes, httpStatus)
} else {
    stringResource(messageRes)
}

/**
 * 渲染带浅底与细描边的语义状态胶囊，与 Agent 工具页保持统一视觉密度。
 *
 * @param text 状态的本地化说明。
 * @param color 区分状态的语义颜色。
 * @param modifier 外部布局约束与样式。
 */
@Composable
internal fun McpStatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    // 使用同一语义色区分状态，文字同时保留可读的状态说明。
    AppSurface(
        modifier = modifier,
        shape = RoundedCornerShape(9.dp),
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(width = 0.5.dp, color = color.copy(alpha = 0.28f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 渲染卡片底部的紧凑带图标操作胶囊。
 *
 * @param icon 操作或空状态使用的图标。
 * @param label 当前字段或操作的显示名称。
 * @param enabled 操作后的启用状态。
 * @param emphasized 是否突出显示主操作。
 * @param onClick 用户触发该操作时的回调。
 */
@Composable
internal fun McpActionPill(
    icon: ImageVector,
    label: String,
    enabled: Boolean,
    emphasized: Boolean,
    onClick: () -> Unit,
) {
    // 禁用态与执行态共用点击入口，避免进度切换期间重复提交。
    val containerColor = when {
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.32f)
        emphasized -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.40f)
        emphasized -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    AppSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(
            width = 0.5.dp,
            color = if (emphasized && enabled) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            },
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/**
 * 渲染详情页与编辑页通用的内联错误提示卡片。
 *
 * @param error 供页面展示的脱敏错误信息。
 * @param modifier 外部布局约束与样式。
 */
@Composable
internal fun McpErrorBanner(
    error: McpUiError,
    modifier: Modifier = Modifier,
) {
    // 错误文本来自本地映射，只在允许的类别中附加 HTTP 状态码。
    val tint = MaterialTheme.colorScheme.error
    AppSurface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = tint.copy(alpha = 0.10f),
        border = BorderStroke(width = 0.7.dp, color = tint.copy(alpha = 0.30f)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .padding(top = 1.dp)
                    .size(18.dp),
            )
            Text(
                text = error.resolveText(),
                style = MaterialTheme.typography.bodySmall,
                color = tint,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Preview(name = "MCP List", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun McpSettingsListPreview() {
    // 同时展示已启用和已停用的服务，检查两种连接状态的操作入口。
    AppTheme(dynamicColor = false) {
        McpSettingsLayout(
            uiState = McpSettingsUiState.Normal(
                servers = listOf(
                    McpServerSummary(
                        id = "1",
                        name = "DeepWiki",
                        host = "mcp.deepwiki.com",
                        displayUrl = "https://mcp.deepwiki.com/mcp",
                        transport = McpTransportType.StreamableHttp,
                        enabled = true,
                        hasCredential = true,
                        protocolVersion = "2026-07-28",
                        serverName = "DeepWiki",
                        serverVersion = "4.0.2",
                        compatibleToolCount = 3,
                        incompatibleToolCount = 0,
                        promptCount = 0,
                        resourceCount = 0,
                        updatedAtMillis = 1L,
                    ),
                    McpServerSummary(
                        id = "2",
                        name = "Local SSE",
                        host = "192.168.1.20",
                        displayUrl = "http://192.168.1.20:8080/sse",
                        transport = McpTransportType.LegacySse,
                        enabled = false,
                        hasCredential = true,
                        protocolVersion = null,
                        serverName = null,
                        serverVersion = null,
                        compatibleToolCount = 0,
                        incompatibleToolCount = 0,
                        promptCount = 0,
                        resourceCount = 0,
                        updatedAtMillis = null,
                    ),
                ),
            ),
        )
    }
}

@Preview(name = "MCP Detail", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun McpSettingsDetailPreview() {
    // 预览仅标记凭据已配置，不在示例数据中放入真实密钥。
    val summary = McpServerSummary(
        id = "1",
        name = "DeepWiki",
        host = "mcp.deepwiki.com",
        displayUrl = "https://mcp.deepwiki.com/mcp",
        transport = McpTransportType.StreamableHttp,
        enabled = true,
        hasCredential = true,
        protocolVersion = "2026-07-28",
        serverName = "DeepWiki",
        serverVersion = "4.0.2",
        compatibleToolCount = 3,
        incompatibleToolCount = 0,
        promptCount = 0,
        resourceCount = 0,
        updatedAtMillis = 1L,
    )
    AppTheme(dynamicColor = false) {
        McpSettingsLayout(
            uiState = McpSettingsUiState.Normal(
                servers = listOf(summary),
                page = McpSettingsPageState.Detail(
                    detail = McpServerDetail(
                        summary = summary,
                        instructions = "DeepWiki MCP provides AI-powered documentation for GitHub repositories.",
                        capabilities = McpCapabilities(
                            tools = true,
                            prompts = true,
                            resources = true
                        ),
                        tools = listOf(
                            McpToolCatalogItem(
                                name = "ask_wiki_question",
                                title = "Ask Wiki Question",
                                description = "Ask any question about a GitHub repository codebase.",
                                compatible = true,
                                approved = true,
                                parameters = listOf(
                                    McpToolParameterInfo(
                                        name = "repoName",
                                        typeLabel = "string | array",
                                        required = true,
                                        description = "owner/repo"
                                    ),
                                    McpToolParameterInfo(
                                        name = "question",
                                        typeLabel = "string",
                                        required = true,
                                        description = "Question to ask"
                                    ),
                                ),
                                inputSchemaJson = "{}",
                            ),
                        ),
                        prompts = emptyList(),
                        resources = emptyList(),
                    ),
                    selectedTab = McpDetailTab.Overview,
                ),
            ),
        )
    }
}

@Preview(name = "MCP Editor", showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun McpSettingsEditorPreview() {
    AppTheme(dynamicColor = false) {
        McpSettingsLayout(
            uiState = McpSettingsUiState.Normal(
                page = McpSettingsPageState.Editor(
                    name = "DeepWiki",
                    url = "https://mcp.deepwiki.com/mcp",
                    transport = McpTransportType.StreamableHttp,
                ),
            ),
        )
    }
}
