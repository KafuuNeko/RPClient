package me.kafuuneko.rpclient.feature.agentpolicy.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyForm
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyToolGroup
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentPolicyUiIntent
import me.kafuuneko.rpclient.feature.agentpolicy.presentation.AgentToolItem
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.ui.agent.titleRes
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.RpCheckBadge
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpTagPill

/**
 * 向策略详情页主惰性列表追加页内工具授权分区。
 * - 顶部展示工具总启用计数与全选/全不选快捷操作。
 * - 下方按领域分组展示卡片，支持分组批量开关与单条直接点击切换。
 */
internal fun LazyListScope.agentPolicyToolsItems(
    form: AgentPolicyForm,
    enabled: Boolean,
    editable: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    // 先渲染工具总计数与全局批操作头部，再按领域分组输出独立卡片。
    item(key = "tools-section-header") {
        ToolsSectionHeader(
            enabledCount = form.enabledVisibleCount,
            totalCount = form.tools.size,
            allSelected = form.allToolsSelected,
            showBatchAction = editable && form.tools.isNotEmpty(),
            enabled = enabled,
            onToggleAll = {
                AgentPolicyUiIntent.SetAllTools(enabled = !form.allToolsSelected).emit()
            },
        )
    }

    form.toolGroups.forEach { (group, groupTools) ->
        item(key = "tools-group-${group.name}") {
            ToolGroupCard(
                group = group,
                state = groupTools,
                enabled = enabled,
                editable = editable,
                emit = emit,
            )
        }
    }
}

/** 展示工具分区标题、已启用计数胶囊与全局全选/全不选入口。 */
@Composable
private fun ToolsSectionHeader(
    enabledCount: Int,
    totalCount: Int,
    allSelected: Boolean,
    showBatchAction: Boolean,
    enabled: Boolean,
    onToggleAll: () -> Unit,
) {
    // 左侧展示标题和实时授权计数，右侧仅在可编辑时暴露一键全选/全不选按钮。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, start = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.agent_select_tools),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
        )
        RpTagPill(
            text = stringResource(R.string.agent_tools_enabled_count, enabledCount, totalCount),
        )
        Spacer(modifier = Modifier.weight(1f))
        if (showBatchAction) {
            TextButton(
                onClick = onToggleAll,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = stringResource(
                        if (allSelected) {
                            R.string.agent_clear_all_tools
                        } else {
                            R.string.agent_select_all_tools
                        },
                    ),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** 按领域分组渲染工具卡片，多条目分组提供便捷的组内全选/清空操作。 */
@Composable
private fun ToolGroupCard(
    group: ToolGroup,
    state: AgentPolicyToolGroup,
    enabled: Boolean,
    editable: Boolean,
    emit: AgentPolicyUiIntent.() -> Unit,
) {
    // 分组标题位于卡片外侧，与内置工具列表保持统一层次。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = stringResource(group.titleRes()),
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.agent_tools_enabled_count,
                        state.enabledCount,
                        state.rows.size
                    ),
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (editable && state.rows.size > 1) {
                Text(
                    text = stringResource(
                        if (state.allSelected) {
                            R.string.agent_clear_all_tools
                        } else {
                            R.string.agent_select_all_tools
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.40f)
                    },
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = enabled) {
                            AgentPolicyUiIntent.SetGroupTools(
                                group = group,
                                enabled = !state.allSelected,
                            ).emit()
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        RpSettingsGroup {
            state.rows.forEachIndexed { index, row ->
                if (index > 0) RpSettingsDivider(startIndent = false)
                AgentPolicyToolRow(
                    tool = row.item,
                    selected = row.selected,
                    blockedByReadOnly = row.blockedByReadOnly,
                    enabled = enabled,
                    editable = editable,
                    onToggle = { AgentPolicyUiIntent.ToggleTool(row.item.id).emit() },
                )
            }
        }
    }
}

/** 渲染单个工具授权行，直观标示只读记忆拦截、全局停用与待配置状态。 */
@Composable
private fun AgentPolicyToolRow(
    tool: AgentToolItem,
    selected: Boolean,
    blockedByReadOnly: Boolean,
    enabled: Boolean,
    editable: Boolean,
    onToggle: () -> Unit,
) {
    // 写入类工具在只读记忆开启时保留原勾选并弱化徽章颜色，便于解除只读后自动恢复。
    val dimmed = blockedByReadOnly || tool.globallyDisabled
    val titleColor = when {
        dimmed -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
        !editable -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val checkColor = when {
        blockedByReadOnly -> MaterialTheme.colorScheme.outline
        !editable -> MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.primary
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled && editable, onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = tool.label ?: stringResource(tool.labelRes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (selected && !dimmed) FontWeight.SemiBold else FontWeight.Medium,
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (blockedByReadOnly) {
                Text(
                    text = stringResource(R.string.agent_tool_read_only_blocked),
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentAmberColor,
                )
            }
            if (tool.reviewRequired && !selected) {
                Text(
                    text = stringResource(
                        if (editable) {
                            R.string.mcp_review_required
                        } else {
                            R.string.mcp_review_required_readonly
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = AccentAmberColor,
                )
            }
            tool.contractPreview?.let { preview ->
                var expanded by remember(tool.id, tool.mcpDigest) { mutableStateOf(false) }
                Row(
                    modifier = Modifier
                        .padding(top = 4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { expanded = !expanded }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Code,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(R.string.mcp_definition),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    AppSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                        border = BorderStroke(
                            width = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        ),
                    ) {
                        Text(
                            text = preview,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
            }
            if (tool.globallyDisabled) {
                Text(
                    text = stringResource(R.string.agent_tool_globally_disabled),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (tool.needsConfiguration) {
                Text(
                    text = stringResource(R.string.tool_settings_needs_configuration),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Spacer(modifier = Modifier.width(12.dp))
        RpCheckBadge(
            selected = selected,
            selectedColor = checkColor,
        )
    }
}
