package me.kafuuneko.rpclient.feature.mcpsettings.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSummary
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentBlueColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.LocalNetworkAccessBanner
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageSwitch
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpTagPill
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

/**
 * MCP 服务器列表页，遵循项目模型列表与工具连接卡的 Material 3 层次规范。
 *
 * @param servers 已保存的脱敏服务器摘要列表。
 * @param busy 是否有进行中的刷新或读写任务。
 * @param refreshingServerId 当前正在刷新目录的服务器 ID。
 * @param localNetworkBanner 当前页面的系统局域网授权入口。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun McpServerListScreen(
    localNetworkBanner: LocalNetworkBannerState,
    servers: List<McpServerSummary>,
    busy: Boolean,
    refreshingServerId: String?,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 列表只使用本机快照，刷新状态按连接标识绑定到对应卡片。
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    AppPageScaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            Column {
                AppTopBar(
                    title = stringResource(R.string.mcp_servers),
                    onBack = { McpSettingsUiIntent.Back.emit() },
                    actions = {
                        IconButton(
                            onClick = { McpSettingsUiIntent.CreateServer.emit() },
                            enabled = !busy,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.mcp_add_server),
                            )
                        }
                    },
                )
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
    ) { paddingValues ->
        RpLazyColumn(
            modifier = Modifier
                .padding(paddingValues)
                .fillMaxSize()
                .background(pageCanvasColor()),
            contentPadding = PaddingValues(
                start = 18.dp,
                top = 12.dp,
                end = 18.dp,
                bottom = bottomInset + 28.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (localNetworkBanner is LocalNetworkBannerState.Visible) {
                item(key = "tool-local-network") {
                    LocalNetworkAccessBanner(
                        bannerState = localNetworkBanner,
                        onClick = { McpSettingsUiIntent.AllowLocalNetwork().emit() },
                        onOpenSettings = {
                            McpSettingsUiIntent.AllowLocalNetwork(openSettings = true).emit()
                        },
                        accessLabelRes = R.string.tool_settings_lan_allow,
                    )
                }
            }
            if (servers.isEmpty() && !busy) {
                item(key = "mcp-empty") {
                    EmptyMcpServersCard(
                        enabled = !busy,
                        onCreate = { McpSettingsUiIntent.CreateServer.emit() },
                    )
                }
            } else {
                item(key = "mcp-hint") {
                    Text(
                        text = stringResource(R.string.mcp_setup_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
                items(
                    items = servers,
                    key = { server -> server.id },
                ) { server ->
                    McpServerCard(
                        server = server,
                        busy = busy,
                        isRefreshing = refreshingServerId == server.id,
                        emit = emit,
                    )
                }
            }
        }
    }
}

/**
 * 暂无 MCP 服务器时的居中引导卡片。
 *
 * @param enabled 操作后的启用状态。
 * @param onCreate 请求打开新建服务器表单的回调。
 */
@Composable
private fun EmptyMcpServersCard(
    enabled: Boolean,
    onCreate: () -> Unit,
) {
    // 空列表保留新增入口，加载期间由父级决定是否展示此引导。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Hub,
                size = 54.dp,
                contentColor = AccentBlueColor,
                containerColor = AccentBlueColor.copy(alpha = 0.14f),
            )
            Text(
                text = stringResource(R.string.mcp_empty_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = stringResource(R.string.mcp_empty_desc),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(4.dp))
            PageButton(
                onClick = onCreate,
                enabled = enabled,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Add,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = stringResource(R.string.mcp_add_server))
            }
        }
    }
}

/** 单个 MCP 服务器摘要卡片，点击整卡进入服务器详情页。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpServerCard(
    server: McpServerSummary,
    busy: Boolean,
    isRefreshing: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    val activeAccent = if (server.enabled) {
        AccentBlueColor
    } else {
        AccentBlueColor.copy(alpha = 0.45f)
    }
    val displayAddress = server.displayUrl
        .removePrefix("https://")
        .removePrefix("http://")

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(enabled = !busy) {
                McpSettingsUiIntent.OpenServerDetail(server.id).emit()
            },
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            width = if (server.enabled) 1.dp else 0.8.dp,
            color = when {
                !server.hasCredential -> MaterialTheme.colorScheme.error.copy(alpha = 0.40f)
                server.hasPendingReview -> AccentAmberColor.copy(alpha = 0.45f)
                server.enabled -> MaterialTheme.colorScheme.primary.copy(alpha = 0.40f)
                else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            },
        ),
        colors = CardDefaults.cardColors(
            containerColor = if (server.enabled) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 首行展示服务图标、名称、版本、脱敏地址与启用开关。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RpIconBubble(
                    icon = Icons.Rounded.Hub,
                    size = 42.dp,
                    contentColor = activeAccent,
                    containerColor = activeAccent.copy(alpha = 0.14f),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = server.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        server.serverVersion?.let { ver ->
                            RpMetaPill(text = ver)
                        }
                    }
                    Text(
                        text = displayAddress,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (!server.hasCredential) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PageSwitch(
                    checked = server.enabled,
                    enabled = !busy && (server.enabled || server.canEnable),
                    onCheckedChange = { checked ->
                        McpSettingsUiIntent.ToggleServerEnabled(server.id, checked).emit()
                    },
                )
            }

            // 次行以胶囊标签汇总传输方式、协议版本、工具状态与局域网权限。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                RpTagPill(text = server.transport.label())
                server.protocolVersion?.let { version ->
                    RpMetaPill(text = version)
                }
                when {
                    !server.hasCredential -> {
                        McpStatusPill(
                            text = stringResource(R.string.mcp_status_reconfigure),
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    server.protocolVersion == null -> {
                        McpStatusPill(
                            text = stringResource(R.string.mcp_status_not_connected),
                            color = AccentAmberColor,
                        )
                    }

                    server.compatibleToolCount > 0 -> {
                        McpStatusPill(
                            text = stringResource(
                                R.string.mcp_tools_count,
                                server.compatibleToolCount
                            ),
                            color = AccentEmeraldColor,
                        )
                    }

                    else -> {
                        RpMetaPill(
                            text = stringResource(R.string.mcp_tools_count, 0),
                        )
                    }
                }
                if (server.hasPendingReview) {
                    McpStatusPill(
                        text = stringResource(
                            R.string.mcp_pending_review_count,
                            server.unapprovedToolCount,
                        ),
                        color = AccentAmberColor,
                    )
                }
                if (server.incompatibleToolCount > 0) {
                    McpStatusPill(
                        text = stringResource(
                            R.string.mcp_incompatible_count,
                            server.incompatibleToolCount,
                        ),
                        color = AccentAmberColor,
                    )
                }
                if (server.allowLocal) {
                    McpStatusPill(
                        text = stringResource(R.string.tool_settings_allow_private),
                        color = AccentAmberColor,
                    )
                }
            }

            if (server.hasPendingReview) {
                Text(
                    text = stringResource(R.string.mcp_pending_review_list_hint),
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentAmberColor,
                )
            }

            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
            )

            // 底部快捷操作区：刷新目录、编辑配置与删除确认。
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                McpActionPill(
                    icon = Icons.Rounded.Refresh,
                    label = stringResource(R.string.content_search_refresh),
                    enabled = !busy && server.hasCredential,
                    emphasized = !isRefreshing,
                    onClick = { McpSettingsUiIntent.RefreshServer(server.id).emit() },
                )
                McpActionPill(
                    icon = Icons.Rounded.Edit,
                    label = stringResource(R.string.edit),
                    enabled = !busy,
                    emphasized = false,
                    onClick = { McpSettingsUiIntent.EditServer(server.id).emit() },
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(
                    onClick = {
                        McpSettingsUiIntent.ShowDeleteDialog(server.id, server.name).emit()
                    },
                    enabled = !busy,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = stringResource(R.string.delete),
                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}
