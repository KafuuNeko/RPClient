package me.kafuuneko.rpclient.feature.mcpsettings.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpDetailTab
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsPageState
import me.kafuuneko.rpclient.feature.mcpsettings.presentation.McpSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpCapabilities
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpPromptCatalogItem
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpResourceCatalogItem
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerDetail
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpServerSummary
import me.kafuuneko.rpclient.libs.agent.connection.mcp.McpToolCatalogItem
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentBlueColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.ui.widgets.AppPageScaffold
import me.kafuuneko.rpclient.ui.widgets.LocalNetworkAccessBanner
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.AppTopBar
import me.kafuuneko.rpclient.ui.widgets.PageLinearProgressIndicator
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedButton
import me.kafuuneko.rpclient.ui.widgets.PageSwitch
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpLazyColumn
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpPanel
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSegmentedTabs
import me.kafuuneko.rpclient.ui.widgets.RpTagPill
import me.kafuuneko.rpclient.ui.widgets.pageCanvasColor

/**
 * 单个 MCP 服务器详情页。
 * - 顶部卡片汇总远端服务名称、版本、启停开关、地址、传输方式与协商协议版本。
 * - 下方通过分段标签切换「概览」「工具」「提示词」「资源」四个内容分区。
 *
 * @param state 当前服务器详情子状态。
 * @param busy 是否有进行中的后台任务。
 * @param refreshing 当前服务器是否正在刷新。
 * @param localNetworkBanner 当前页面的系统局域网授权入口。
 * @param emit 用户交互意图回调。
 */
@Composable
internal fun McpServerDetailScreen(
    localNetworkBanner: LocalNetworkBannerState,
    state: McpSettingsPageState.Detail,
    busy: Boolean,
    refreshing: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 详情以当前目录快照为准，只有用户主动连接才刷新远端资源。
    val detail = state.detail
    val summary = detail.summary
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    AppPageScaffold(
        modifier = Modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets(left = 0.dp),
        topBar = {
            Column {
                AppTopBar(
                    title = summary.name,
                    onBack = { McpSettingsUiIntent.Back.emit() },
                    actions = {
                        IconButton(
                            onClick = { McpSettingsUiIntent.EditServer(summary.id).emit() },
                            enabled = !busy,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = stringResource(R.string.edit),
                            )
                        }
                        IconButton(
                            onClick = { McpSettingsUiIntent.RefreshServer(summary.id).emit() },
                            enabled = !busy && summary.hasCredential,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.content_search_refresh),
                            )
                        }
                    },
                )
                if (busy || refreshing) {
                    PageLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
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
            item(key = "detail-summary") {
                ServerSummaryCard(
                    summary = summary,
                    busy = busy,
                    emit = emit,
                )
            }

            state.lastError?.let { error ->
                item(key = "detail-error") {
                    McpErrorBanner(error = error)
                }
            }

            if (!summary.hasCredential || summary.protocolVersion == null) {
                item(key = "detail-connect-cta") {
                    ServerConnectCalloutCard(
                        summary = summary,
                        busy = busy,
                        emit = emit,
                    )
                }
            } else if (summary.hasPendingReview) {
                item(key = "detail-pending-review") {
                    ServerPendingReviewCard(
                        summary = summary,
                        selectedTab = state.selectedTab,
                        busy = busy,
                        emit = emit,
                    )
                }
            }

            item(key = "detail-tabs") {
                McpDetailSegmentedTabs(
                    detail = detail,
                    selectedTab = state.selectedTab,
                    onSelectTab = { tab -> McpSettingsUiIntent.SelectDetailTab(tab).emit() },
                )
            }

            when (state.selectedTab) {
                McpDetailTab.Overview -> {
                    item(key = "overview-capabilities") {
                        ServerCapabilitiesCard(
                            summary = summary,
                            capabilities = detail.capabilities,
                        )
                    }
                    item(key = "overview-instructions") {
                        ServerInstructionsCard(instructions = detail.instructions)
                    }
                }

                McpDetailTab.Tools -> {
                    if (detail.tools.isEmpty()) {
                        item(key = "tools-empty") {
                            DetailTabEmptyCard(
                                icon = Icons.Rounded.Build,
                                message = stringResource(R.string.mcp_empty_tools),
                            )
                        }
                    } else {
                        items(
                            items = detail.tools,
                            key = { tool -> "tool-${tool.name}" },
                        ) { tool ->
                            McpToolDetailCard(
                                tool = tool,
                                pendingReview = summary.enabled && tool.compatible && !tool.approved,
                                expanded = tool.name in state.expandedToolNames,
                                onToggleExpand = {
                                    McpSettingsUiIntent.ToggleToolExpanded(tool.name).emit()
                                },
                            )
                        }
                    }
                }

                McpDetailTab.Prompts -> {
                    if (detail.prompts.isEmpty()) {
                        item(key = "prompts-empty") {
                            DetailTabEmptyCard(
                                icon = Icons.Rounded.Forum,
                                message = stringResource(R.string.mcp_empty_prompts),
                            )
                        }
                    } else {
                        items(
                            items = detail.prompts,
                            key = { prompt -> "prompt-${prompt.name}" },
                        ) { prompt ->
                            McpPromptDetailCard(prompt = prompt)
                        }
                    }
                }

                McpDetailTab.Resources -> {
                    if (detail.resources.isEmpty()) {
                        item(key = "resources-empty") {
                            DetailTabEmptyCard(
                                icon = Icons.Rounded.Description,
                                message = stringResource(R.string.mcp_empty_resources),
                            )
                        }
                    } else {
                        items(
                            items = detail.resources,
                            key = { resource -> "resource-${resource.uri}" },
                        ) { resource ->
                            McpResourceDetailCard(resource = resource)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 服务器概览卡片：图标、远端名称与版本、状态点、开关以及关键连接参数表。
 *
 * @param summary 已脱敏的服务器摘要。
 * @param busy 是否正在处理后台操作。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun ServerSummaryCard(
    summary: McpServerSummary,
    busy: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 区分全局启用和目录就绪状态，已保存地址并不代表连接可用。
    val (statusColor, statusLabel) = when {
        !summary.hasCredential -> MaterialTheme.colorScheme.error to stringResource(R.string.mcp_status_reconfigure)
        summary.hasPendingReview -> AccentAmberColor to stringResource(R.string.mcp_status_pending_review)
        summary.enabled -> AccentEmeraldColor to stringResource(R.string.mcp_status_enabled)
        summary.protocolVersion != null -> AccentBlueColor to stringResource(R.string.mcp_status_ready)
        else -> AccentAmberColor to stringResource(R.string.mcp_status_not_connected)
    }

    RpPanel {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Hub,
                size = 46.dp,
                contentColor = if (summary.enabled) AccentBlueColor else MaterialTheme.colorScheme.primary,
                containerColor = if (summary.enabled) {
                    AccentBlueColor.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                },
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = summary.serverName ?: summary.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    summary.serverVersion?.let { version ->
                        RpMetaPill(text = version)
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .background(color = statusColor, shape = CircleShape),
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = statusColor,
                    )
                }
            }
            PageSwitch(
                checked = summary.enabled,
                enabled = !busy && (summary.enabled || summary.canEnable),
                onCheckedChange = { checked ->
                    McpSettingsUiIntent.ToggleServerEnabled(summary.id, checked).emit()
                },
            )
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        )

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DetailMetaRow(
                label = stringResource(R.string.mcp_server_url_label),
                value = summary.displayUrl,
            )
            DetailMetaRow(
                label = stringResource(R.string.mcp_transport_label),
                value = summary.transport.label(),
            )
            DetailMetaRow(
                label = stringResource(R.string.mcp_protocol_version),
                value = summary.protocolVersion ?: "—",
            )
            if (summary.allowLocal) {
                DetailMetaRow(
                    label = stringResource(R.string.mcp_network_security_section),
                    value = stringResource(R.string.tool_settings_allow_private),
                )
            }
        }
    }
}

/**
 * 键值元信息行，兼顾窄屏换行与清晰对齐。
 *
 * @param label 当前字段或操作的显示名称。
 * @param value 允许展示的字段内容。
 */
@Composable
private fun DetailMetaRow(
    label: String,
    value: String,
) {
    // 为动态值保留可换行空间，长协议版本或地址不应挤掉字段名。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 未连接或备份恢复后缺少凭据时的引导操作卡。
 *
 * @param summary 已脱敏的服务器摘要。
 * @param busy 是否正在处理后台操作。
 * @param emit 将用户操作交回页面处理的回调。
 */
@Composable
private fun ServerConnectCalloutCard(
    summary: McpServerSummary,
    busy: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 连接操作只同步目录，实际调用还需独立授权。
    val needsReconfigure = !summary.hasCredential
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(
                    if (needsReconfigure) {
                        R.string.mcp_reconfigure_detail_hint
                    } else {
                        R.string.mcp_not_connected_detail_hint
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PageButton(
                onClick = {
                    if (needsReconfigure) {
                        McpSettingsUiIntent.EditServer(summary.id).emit()
                    } else {
                        McpSettingsUiIntent.RefreshServer(summary.id).emit()
                    }
                },
                enabled = !busy,
                shape = RoundedCornerShape(12.dp),
            ) {
                Icon(
                    imageVector = if (needsReconfigure) Icons.Rounded.Edit else Icons.Rounded.Refresh,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = stringResource(
                        if (needsReconfigure) R.string.edit else R.string.mcp_connect_and_refresh,
                    ),
                )
            }
        }
    }
}

/** 已启用服务器存在未核准的新增或变更工具定义时的复核引导卡片。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerPendingReviewCard(
    summary: McpServerSummary,
    selectedTab: McpDetailTab,
    busy: Boolean,
    emit: McpSettingsUiIntent.() -> Unit,
) {
    // 使用琥珀色底板突出未核准提醒，窄屏下操作按钮自动折行避免拥挤。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = AccentAmberColor.copy(alpha = 0.10f),
        ),
        border = BorderStroke(
            width = 0.7.dp,
            color = AccentAmberColor.copy(alpha = 0.35f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = stringResource(
                    R.string.mcp_pending_review_detail_hint,
                    summary.unapprovedToolCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PageButton(
                    onClick = { McpSettingsUiIntent.ApproveServerCatalog(summary.id).emit() },
                    enabled = !busy,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(text = stringResource(R.string.mcp_approve_current_definitions))
                }
                if (selectedTab != McpDetailTab.Tools) {
                    PageOutlinedButton(
                        onClick = {
                            McpSettingsUiIntent.SelectDetailTab(McpDetailTab.Tools).emit()
                        },
                        enabled = !busy,
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Build,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.mcp_view_tools))
                    }
                }
            }
        }
    }
}

/**
 * 详情页四段分段选项卡，动态展示工具、提示词与资源计数。
 *
 * @param detail 当前服务器已加载的目录详情。
 * @param selectedTab 当前显示的详情分区。
 * @param onSelectTab 切换到指定分区的回调。
 */
@Composable
private fun McpDetailSegmentedTabs(
    detail: McpServerDetail,
    selectedTab: McpDetailTab,
    onSelectTab: (McpDetailTab) -> Unit,
) {
    // 选中项跟随详情状态，刷新计数时保持用户正在浏览的分区。
    val toolTotal = detail.tools.size
    val promptTotal = detail.prompts.size
    val resourceTotal = detail.resources.size
    RpSegmentedTabs(
        tabs = McpDetailTab.entries,
        selectedTab = selectedTab,
        onTabSelected = onSelectTab,
        tabLabel = { tab ->
            when (tab) {
                McpDetailTab.Overview -> stringResource(R.string.mcp_tab_overview)
                McpDetailTab.Tools -> if (toolTotal > 0) {
                    stringResource(R.string.mcp_tab_tools_count, toolTotal)
                } else {
                    stringResource(R.string.mcp_tab_tools)
                }

                McpDetailTab.Prompts -> if (promptTotal > 0) {
                    stringResource(R.string.mcp_tab_prompts_count, promptTotal)
                } else {
                    stringResource(R.string.mcp_tab_prompts)
                }

                McpDetailTab.Resources -> if (resourceTotal > 0) {
                    stringResource(R.string.mcp_tab_resources_count, resourceTotal)
                } else {
                    stringResource(R.string.mcp_tab_resources)
                }
            }
        },
    )
}

/**
 * 概览页能力摘要与目录统计卡片。
 *
 * @param summary 已脱敏的服务器摘要。
 * @param capabilities 握手时声明的协议能力。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ServerCapabilitiesCard(
    summary: McpServerSummary,
    capabilities: McpCapabilities,
) {
    // 这里只展示握手声明的能力，具体可用项以各分区的目录为准。
    RpPanel {
        RpSectionHeader(title = stringResource(R.string.mcp_capabilities))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (capabilities.tools || summary.compatibleToolCount > 0) {
                McpStatusPill(
                    text = stringResource(
                        R.string.mcp_tab_tools_count,
                        summary.compatibleToolCount
                    ),
                    color = AccentEmeraldColor,
                )
            }
            if (summary.hasPendingReview) {
                McpStatusPill(
                    text = stringResource(
                        R.string.mcp_pending_review_count,
                        summary.unapprovedToolCount,
                    ),
                    color = AccentAmberColor,
                )
            }
            if (summary.incompatibleToolCount > 0) {
                McpStatusPill(
                    text = stringResource(
                        R.string.mcp_incompatible_count,
                        summary.incompatibleToolCount,
                    ),
                    color = AccentAmberColor,
                )
            }
            if (capabilities.prompts || summary.promptCount > 0) {
                McpStatusPill(
                    text = stringResource(R.string.mcp_tab_prompts_count, summary.promptCount),
                    color = AccentIndigoColor,
                )
            }
            if (capabilities.resources || summary.resourceCount > 0) {
                McpStatusPill(
                    text = stringResource(R.string.mcp_tab_resources_count, summary.resourceCount),
                    color = AccentVioletColor,
                )
            }
            if (capabilities.logging) {
                RpMetaPill(text = stringResource(R.string.mcp_capability_logging))
            }
            if (!capabilities.tools && !capabilities.prompts && !capabilities.resources && !capabilities.logging) {
                RpMetaPill(text = stringResource(R.string.mcp_status_not_connected))
            }
        }
    }
}

/**
 * 概览页服务端指令卡片，支持文本选中复制。
 *
 * @param instructions 服务器随目录返回的使用说明。
 */
@Composable
private fun ServerInstructionsCard(instructions: String?) {
    // 将服务器说明作为只读文本展示，不将内容当作本地操作指令。
    RpPanel {
        RpSectionHeader(title = stringResource(R.string.mcp_server_instructions))
        if (instructions.isNullOrBlank()) {
            Text(
                text = stringResource(R.string.mcp_no_instructions),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            )
        } else {
            SelectionContainer {
                Text(
                    text = instructions,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/**
 * 单个 MCP 工具详情卡，支持展开查看结构化参数清单与原始 JSON Schema。
 *
 * @param tool 已加载的工具契约及兼容性信息。
 * @param pendingReview 工具定义是否仍待用户核准。
 * @param expanded 当前内容是否展开。
 * @param onToggleExpand 切换参数详情可见性的回调。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpToolDetailCard(
    tool: McpToolCatalogItem,
    pendingReview: Boolean,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
) {
    // 协议兼容性与用户核准分别展示，避免把可解析的工具误标为可执行。
    val needsAttention = !tool.compatible || pendingReview
    val statusLabelRes = when {
        !tool.compatible -> R.string.mcp_tool_incompatible
        pendingReview -> R.string.mcp_tool_pending_review
        else -> R.string.mcp_tool_compatible
    }
    val statusColor = if (needsAttention) AccentAmberColor else AccentEmeraldColor

    AppCard(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onToggleExpand),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.6.dp,
            color = if (needsAttention) {
                AccentAmberColor.copy(alpha = 0.40f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            },
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = tool.title ?: tool.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (tool.title != null && tool.title != tool.name) {
                        Text(
                            text = tool.name,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                McpStatusPill(
                    text = stringResource(statusLabelRes),
                    color = statusColor,
                )
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (tool.description.isNotBlank()) {
                Text(
                    text = tool.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                    )
                    if (!tool.compatible) {
                        Text(
                            text = stringResource(R.string.mcp_tool_incompatible_reason),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmberColor,
                        )
                    } else if (pendingReview) {
                        Text(
                            text = stringResource(R.string.mcp_tool_pending_review_reason),
                            style = MaterialTheme.typography.labelSmall,
                            color = AccentAmberColor,
                        )
                    }
                    Text(
                        text = stringResource(R.string.mcp_tool_parameters),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (tool.parameters.isEmpty()) {
                        Text(
                            text = stringResource(R.string.mcp_tool_no_parameters),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            tool.parameters.forEach { param ->
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        RpTagPill(text = param.name)
                                        RpMetaPill(text = param.typeLabel)
                                        if (param.required) {
                                            McpStatusPill(
                                                text = stringResource(R.string.mcp_tool_required_badge),
                                                color = AccentAmberColor,
                                            )
                                        }
                                    }
                                    if (param.description.isNotBlank()) {
                                        Text(
                                            text = param.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(start = 2.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Text(
                        text = stringResource(R.string.mcp_raw_schema),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    AppSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                        border = BorderStroke(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        ),
                    ) {
                        SelectionContainer {
                            Text(
                                text = tool.inputSchemaJson,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 单个 MCP 提示词模板展示卡片。
 *
 * @param prompt 当前提示词的目录信息。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun McpPromptDetailCard(prompt: McpPromptCatalogItem) {
    // 目录预览仅显示提示词声明，不向服务器提交参数。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = prompt.title ?: prompt.name,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            if (prompt.title != null && prompt.title != prompt.name) {
                Text(
                    text = prompt.name,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (prompt.description.isNotBlank()) {
                Text(
                    text = prompt.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (prompt.arguments.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    prompt.arguments.forEach { arg ->
                        val suffix = if (arg.required) " *" else ""
                        RpMetaPill(text = "${arg.name}$suffix")
                    }
                }
            }
        }
    }
}

/**
 * 单个 MCP 资源条目展示卡片，仅呈现受限元数据，不自动抓取远端资源正文。
 *
 * @param resource 当前资源的目录信息。
 */
@Composable
private fun McpResourceDetailCard(resource: McpResourceCatalogItem) {
    // 只呈现资源元信息，打开详情不自动下载远端内容。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = resource.title ?: resource.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                resource.mimeType?.let { mime ->
                    RpMetaPill(text = mime)
                }
            }
            SelectionContainer {
                Text(
                    text = resource.uri,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (resource.description.isNotBlank()) {
                Text(
                    text = resource.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * 详情子标签为空时的居中占位卡片。
 *
 * @param icon 操作或空状态使用的图标。
 * @param message 当前分区的空状态说明。
 */
@Composable
private fun DetailTabEmptyCard(
    icon: ImageVector,
    message: String,
) {
    // 空目录对应当前分区，其他分区的能力和连接状态仍然有效。
    AppCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.30f),
        ),
        border = BorderStroke(
            width = 0.6.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            RpIconBubble(
                icon = icon,
                size = 44.dp,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.60f),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
