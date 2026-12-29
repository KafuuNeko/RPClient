@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolListItem
import me.kafuuneko.rpclient.feature.toolsettings.presentation.BuiltinToolUsage
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.libs.agent.tool.catalog.ToolGroup
import me.kafuuneko.rpclient.ui.agent.titleRes
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillBorder
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillColor

/** 按领域分组渲染内置工具设置卡，保持与会话选择弹窗一致的分组标题。 */
@Composable
internal fun BuiltinToolGroupCard(
    group: ToolGroup,
    items: List<BuiltinToolListItem>,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 顶部渲染共享分组标题，组内依次排列工具摘要行与分隔线。
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(group.titleRes()),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 4.dp),
        )
        RpSettingsGroup {
            items.forEachIndexed { index, item ->
                if (index > 0) RpSettingsDivider(startIndent = false)
                BuiltinToolRow(
                    item = item,
                    busy = busy,
                    emit = emit,
                )
            }
        }
    }
}

/** 渲染单个内置工具条目行，支持点击编辑与已自定义条目的快捷重置。 */
@Composable
internal fun BuiltinToolRow(
    item: BuiltinToolListItem,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 沿用提示词预设列表行设计：左侧主色强调条标示已自定义条目，点击进入结构化编辑器。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !busy) { ToolSettingsUiIntent.EditBuiltin(item.id).emit() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item.customized) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(36.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.primary),
            )
            Spacer(modifier = Modifier.width(10.dp))
        }
        BuiltinToolRowBody(
            item = item,
            modifier = Modifier.weight(1f),
        )
        // 已自定义条目提供行内重置快捷按钮，操作经 Intent 交由 ViewModel 处理。
        if (item.customized) {
            IconButton(
                onClick = { ToolSettingsUiIntent.ResetBuiltinOverride(item.id).emit() },
                enabled = !busy,
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = stringResource(R.string.reset),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** 展示内置工具名称、加载方式、自定义标记、稳定 ID 与生效说明摘要。 */
@Composable
private fun BuiltinToolRowBody(
    item: BuiltinToolListItem,
    modifier: Modifier = Modifier,
) {
    // 优先呈现自定义展示名，常驻用强调胶囊、按需用中性胶囊、内容覆写用琥珀徽标拉开层次。
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = item.customDisplayName ?: stringResource(item.defaultLabelRes),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (item.customized) FontWeight.Bold else FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            item.resident?.let { resident ->
                BuiltinResidencyBadge(
                    text = stringResource(
                        if (resident) R.string.tool_settings_resident else R.string.tool_settings_on_demand,
                    ),
                    resident = resident,
                )
            }
            if (item.customized) {
                StatusPill(
                    text = stringResource(R.string.tool_settings_customized_badge),
                    color = AccentAmberColor,
                )
            }
        }
        Text(
            text = item.id,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.descriptionPreview.isNotBlank()) {
            Text(
                text = item.descriptionPreview,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 展示策略生效后的内置工具首轮估算与批量加载切换，风格与同页配置卡片保持一致。 */
@Composable
internal fun BuiltinUsageCard(
    usage: BuiltinToolUsage,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 底部可点击胶囊自带上下触控留白，启用操作栏时收紧底部外边距使视觉上下对称。
    RpSettingsGroup {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 16.dp,
                    top = 14.dp,
                    end = 16.dp,
                    bottom = if (usage.discoveryEnabled) 6.dp else 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            BuiltinUsageHeading(usage = usage)

            if (usage.discoveryEnabled) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                )
                BuiltinUsageActions(
                    usage = usage,
                    busy = busy,
                    emit = emit,
                )
            }
        }
    }
}

/** 渲染图标徽章、估算 Token 标题以及常驻/按需数量胶囊。 */
@Composable
private fun BuiltinUsageHeading(usage: BuiltinToolUsage) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RpIconBubble(
            icon = Icons.Rounded.Bolt,
            size = 40.dp,
            contentColor = AccentIndigoColor,
            containerColor = AccentIndigoColor.copy(alpha = 0.14f),
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.tool_settings_resident_tokens, usage.tokens),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            // 关闭按需发现时以单枚警示胶囊标示直接加载状态，避免冗长说明文字。
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (usage.discoveryEnabled) {
                    BuiltinResidencyBadge(
                        text = stringResource(
                            R.string.tool_settings_resident_count,
                            usage.residentCount,
                        ),
                        resident = true,
                    )
                    BuiltinResidencyBadge(
                        text = stringResource(
                            R.string.tool_settings_on_demand_count,
                            usage.onDemandCount,
                        ),
                        resident = false,
                    )
                } else {
                    StatusPill(
                        text = stringResource(
                            R.string.tool_settings_discovery_disabled,
                            usage.residentCount,
                        ),
                        color = AccentAmberColor,
                    )
                }
            }
        }
    }
}

/** 渲染对齐内容左缘的批量加载胶囊操作栏，窄屏自动折行并保持紧凑行距。 */
@Composable
private fun BuiltinUsageActions(
    usage: BuiltinToolUsage,
    busy: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 沿用快捷模板栏的流式行距，抵消可点击胶囊自带的 48dp 触控留白。
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        BuiltinUsageActionPill(
            icon = Icons.Rounded.Bolt,
            label = stringResource(R.string.tool_settings_resident_all),
            emphasized = usage.allResident,
            enabled = !busy,
            onClick = { ToolSettingsUiIntent.SetAllBuiltinResidency(true).emit() },
        )
        BuiltinUsageActionPill(
            icon = Icons.Rounded.AutoAwesome,
            label = stringResource(R.string.tool_settings_on_demand_all),
            emphasized = usage.allOnDemand,
            enabled = !busy,
            onClick = { ToolSettingsUiIntent.SetAllBuiltinResidency(false).emit() },
        )
        BuiltinUsageActionPill(
            icon = Icons.Rounded.RestartAlt,
            label = stringResource(R.string.tool_settings_residency_reset),
            emphasized = false,
            enabled = !busy && !usage.isDefaultResidency,
            onClick = { ToolSettingsUiIntent.SetAllBuiltinResidency(null).emit() },
        )
    }
}

/** 兼容毛玻璃半透明壁纸的加载方式徽章：常驻使用主色轮廓，按需使用弱化中性底板。 */
@Composable
private fun BuiltinResidencyBadge(
    text: String,
    resident: Boolean,
) {
    // 随区域透明度保留最低底色与细描边，防止自定义壁纸下退化为无边界裸字。
    val containerColor = if (resident) {
        pageInteractivePillColor(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.50f),
            minAlpha = 0.22f,
        )
    } else {
        pageInteractivePillColor(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.60f),
            minAlpha = 0.14f,
        )
    }
    val border = if (resident) {
        pageInteractivePillBorder(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
            minAlpha = 0.18f,
        )
    } else {
        pageInteractivePillBorder(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
            minAlpha = 0.12f,
        )
    }
    val textColor = if (resident) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    // 单行省略展示，避免窄屏或大字号下胶囊撑高列表行。
    Surface(
        modifier = Modifier.widthIn(max = 240.dp),
        shape = RoundedCornerShape(9.dp),
        color = containerColor,
        border = border,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (resident) FontWeight.SemiBold else FontWeight.Normal,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 半透明壁纸下依然保持清晰轮廓的紧凑胶囊操作按钮。 */
@Composable
private fun BuiltinUsageActionPill(
    icon: ImageVector,
    label: String,
    emphasized: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 按禁用、当前已选中与普通可点三态计算胶囊底色、边框及前景色。
    val containerColor = when {
        !enabled -> pageInteractivePillColor(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f),
            minAlpha = 0.10f,
        )

        emphasized -> pageInteractivePillColor(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f),
            minAlpha = 0.28f,
        )

        else -> pageInteractivePillColor(
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            minAlpha = 0.18f,
        )
    }
    val border = when {
        !enabled -> pageInteractivePillBorder(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
            minAlpha = 0.08f,
        )

        emphasized -> pageInteractivePillBorder(
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
            minAlpha = 0.22f,
        )

        else -> pageInteractivePillBorder(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.32f),
            minAlpha = 0.14f,
        )
    }
    val contentColor = when {
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.40f)
        emphasized -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    // 沿用同页操作胶囊尺寸，图标与单行文案横向紧凑排列。
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = border,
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

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun BuiltinToolsSectionPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            BuiltinUsageCard(
                usage = BuiltinToolUsage(
                    residentCount = 6,
                    onDemandCount = 11,
                    tokens = 1417,
                    discoveryEnabled = true,
                    isDefaultResidency = true,
                ),
                busy = false,
                emit = {},
            )
            BuiltinToolGroupCard(
                group = ToolGroup.Lore,
                items = listOf(
                    BuiltinToolListItem(
                        id = "search_lore",
                        defaultLabelRes = R.string.agent_tool_search_lore,
                        group = ToolGroup.Lore,
                        descriptionPreview = "Search enabled lore entries for this conversation.",
                        resident = true,
                    ),
                    BuiltinToolListItem(
                        id = "read_lore_entry",
                        defaultLabelRes = R.string.agent_tool_read_lore_entry,
                        group = ToolGroup.Lore,
                        descriptionPreview = "Read full details for a lore entry by ID.",
                        resident = false,
                        customized = true,
                    ),
                ),
                busy = false,
                emit = {},
            )
        }
    }
}
