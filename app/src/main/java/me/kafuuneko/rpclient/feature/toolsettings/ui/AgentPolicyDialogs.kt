package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.AgentLimitDraft
import me.kafuuneko.rpclient.feature.toolsettings.presentation.AgentLimitField
import me.kafuuneko.rpclient.feature.toolsettings.presentation.AgentToolItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.ui.agent.titleRes
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.RpCheckBadge
import me.kafuuneko.rpclient.ui.widgets.RpNumberStepper
import me.kafuuneko.rpclient.ui.widgets.RpPercentageSlider
import me.kafuuneko.rpclient.ui.widgets.draggableLazyListScrollIndicator

/** 分组展示应用级 Agent 可用工具，支持全选/清空并一次性提交保存。 */
@Composable
internal fun AgentToolsDialog(
    tools: List<AgentToolItem>,
    selectedToolIds: Set<String>,
    memoryReadOnly: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 按统一领域分组整理候选工具，并计算全选切换状态。
    val groupedTools = remember(tools) {
        ToolGroup.entries.mapNotNull { group ->
            val items = tools.filter { it.group == group }
            if (items.isEmpty()) null else group to items
        }
    }
    val allSelected = tools.isNotEmpty() && selectedToolIds.size == tools.size

    AppDialogScaffold(
        onDismissRequest = { ToolSettingsUiIntent.DismissDialog.emit() },
        title = stringResource(R.string.agent_select_tools),
        subtitle = stringResource(
            R.string.agent_tools_enabled_count,
            selectedToolIds.size,
            tools.size,
        ),
        subtitleMaxLines = 1,
        badgeIcon = Icons.Rounded.Build,
        compactHeader = true,
        confirmText = stringResource(R.string.save),
        dismissText = stringResource(R.string.cancel),
        onConfirm = { ToolSettingsUiIntent.SaveDialog.emit() },
        onDismiss = { ToolSettingsUiIntent.DismissDialog.emit() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = {
                        ToolSettingsUiIntent.SetAllDraftTools(enabled = !allSelected).emit()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (allSelected) R.string.agent_clear_all_tools else R.string.agent_select_all_tools,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            AgentToolsList(
                groupedTools = groupedTools,
                selectedToolIds = selectedToolIds,
                memoryReadOnly = memoryReadOnly,
                emit = emit,
            )
        }
    }
}

/** 惰性渲染按领域分组的工具多选列表。 */
@Composable
private fun AgentToolsList(
    groupedTools: List<Pair<ToolGroup, List<AgentToolItem>>>,
    selectedToolIds: Set<String>,
    memoryReadOnly: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 限制弹窗内列表高度并附带滚动条，避免工具项增多后挤占底部按钮。
    val listState = rememberLazyListState()
    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp)
            .draggableLazyListScrollIndicator(listState),
        contentPadding = PaddingValues(end = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        groupedTools.forEach { (group, groupTools) ->
            item(key = "group-${group.name}") {
                Text(
                    text = stringResource(group.titleRes()),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp, start = 2.dp),
                )
            }
            items(items = groupTools, key = { it.id }) { tool ->
                AgentToolPickerRow(
                    tool = tool,
                    selected = tool.id in selectedToolIds,
                    blockedByReadOnly = memoryReadOnly && tool.writesMemory,
                    onToggle = { ToolSettingsUiIntent.ToggleDraftTool(tool.id).emit() },
                )
            }
        }
    }
}

/** 展示单个工具的选择卡片，启用只读记忆时标明写入类工具暂不生效。 */
@Composable
private fun AgentToolPickerRow(
    tool: AgentToolItem,
    selected: Boolean,
    blockedByReadOnly: Boolean,
    onToggle: () -> Unit,
) {
    // 按选中态切换高亮边框，对只读拦截、全局停用及缺配置给出明确辅助提示。
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            },
        ),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.24f)
        },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                val dimmed = blockedByReadOnly || tool.globallyDisabled
                Text(
                    text = tool.label ?: stringResource(tool.labelRes),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (dimmed) {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (blockedByReadOnly) {
                    Text(
                        text = stringResource(R.string.agent_tool_read_only_blocked),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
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
            Spacer(modifier = Modifier.width(10.dp))
            RpCheckBadge(selected = selected)
        }
    }
}

/** 使用统一数值步进器与百分比滑块调整 Agent 单次运行的限额与压缩水位。 */
@Composable
internal fun AgentLimitsDialog(
    draft: AgentLimitDraft,
    errorRes: Int?,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 弹窗仅渲染草稿并回传字段变更，具体边界校验在保存时由协调器统一执行。
    AppDialogScaffold(
        onDismissRequest = { ToolSettingsUiIntent.DismissDialog.emit() },
        title = stringResource(R.string.agent_limits_title),
        subtitle = stringResource(R.string.agent_limits_desc),
        badgeIcon = Icons.Rounded.Tune,
        compactHeader = true,
        scrollableContent = true,
        confirmText = stringResource(R.string.save),
        dismissText = stringResource(R.string.cancel),
        onConfirm = { ToolSettingsUiIntent.SaveDialog.emit() },
        onDismiss = { ToolSettingsUiIntent.DismissDialog.emit() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier
            .padding(horizontal = 20.dp)
            .widthIn(max = 520.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AgentLimitStepperFields(draft = draft, emit = emit)
            AgentAdditionalLimitFields(draft = draft, emit = emit)
            RpPercentageSlider(
                title = stringResource(R.string.agent_limit_watermark),
                value = draft.watermark.toIntOrNull() ?: AgentLimitDraft.DEFAULT_WATERMARK,
                helper = stringResource(R.string.agent_limit_watermark_desc),
                valueRange = 10..100,
                onValueChange = { value ->
                    ToolSettingsUiIntent.ChangeLimit(AgentLimitField.Watermark, value.toString())
                        .emit()
                },
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(onClick = { ToolSettingsUiIntent.ResetDefaultLimits.emit() }) {
                    Text(stringResource(R.string.agent_reset_defaults))
                }
            }
            errorRes?.let { resId ->
                Text(
                    text = stringResource(resId),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

/** 渲染轮次、调用次数、模型请求、Token 与主动耗时五项限额步进器。 */
@Composable
private fun AgentLimitStepperFields(
    draft: AgentLimitDraft,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 轮次、工具调用与请求次数步进项。
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_rounds),
        value = draft.rounds,
        min = 1,
        max = 50,
        step = 1,
        onValueChange = { value ->
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.Rounds, value).emit()
        },
    )
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_calls),
        value = draft.calls,
        min = 1,
        max = 200,
        step = 1,
        onValueChange = { value ->
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.Calls, value).emit()
        },
    )
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_requests),
        value = draft.requests,
        min = 1,
        max = 50,
        step = 1,
        onValueChange = { value ->
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.Requests, value).emit()
        },
    )
    // Token 预算与主动耗时步进项。
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_tokens),
        value = draft.tokens,
        min = 1_000,
        max = 2_000_000,
        step = 4_000,
        onValueChange = { value ->
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.Tokens, value).emit()
        },
    )
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_seconds),
        value = draft.seconds,
        min = 10,
        max = 3_600,
        step = 30,
        onValueChange = { value ->
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.Seconds, value).emit()
        },
    )
}

/** 渲染单工具超时与群聊批次限额。 */
@Composable
private fun AgentAdditionalLimitFields(
    draft: AgentLimitDraft,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 单工具超时独立于整次运行的活跃时间。
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_tool_seconds),
        value = draft.toolSeconds,
        min = 1, max = 3_600, step = 5,
        onValueChange = {
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.ToolSeconds, it).emit()
        },
    )
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_group_requests),
        value = draft.groupRequests,
        min = 1, max = 500, step = 1,
        onValueChange = {
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.GroupRequests, it).emit()
        },
    )
    // 群聊成员共享同一批次的 Token、自动轮次与活跃时间预算。
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_group_tokens),
        value = draft.groupTokens,
        min = 1_000, max = 10_000_000, step = 16_000,
        onValueChange = {
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.GroupTokens, it).emit()
        },
    )
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_auto_batches),
        value = draft.autoBatches,
        min = 1, max = 50, step = 1,
        onValueChange = {
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.AutoBatches, it).emit()
        },
    )
    RpNumberStepper(
        title = stringResource(R.string.agent_limit_group_seconds),
        value = draft.groupSeconds,
        min = 1, max = 10_800, step = 60,
        onValueChange = {
            ToolSettingsUiIntent.ChangeLimit(AgentLimitField.GroupSeconds, it).emit()
        },
    )
}
