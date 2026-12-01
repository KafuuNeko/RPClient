package me.kafuuneko.rpclient.feature.toolsettings.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.toolsettings.presentation.AgentPolicyItem
import me.kafuuneko.rpclient.feature.agent.model.builtinPolicyDescription
import me.kafuuneko.rpclient.feature.agent.model.builtinPolicyTitle
import me.kafuuneko.rpclient.feature.toolsettings.presentation.ToolSettingsUiIntent
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppCard
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.RpMetaPill
import me.kafuuneko.rpclient.ui.widgets.RpTagPill

/**
 * 渲染单个 Agent 策略预设卡片，与提示词预设列表保持统一的单选激活与详情操作层级。
 * - 点击未启用卡片直接切换为全局生效策略，点击已启用卡片直接打开策略详情。
 * - 中部汇总工具授权数量、运行限额与记忆模式胶囊，底部提供查看/编辑、复制与删除操作。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentPolicyCard(
    item: AgentPolicyItem,
    enabled: Boolean,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 激活态使用主色容器与实线高亮，非激活态回落标准表面以拉开视觉层次。
    val title = if (item.builtin) stringResource(builtinPolicyTitle(item.id)) else item.name
    val containerColor = if (item.active) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surface
    }
    val borderColor = if (item.active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    }
    val titleColor = if (item.active) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    val actionIconTint = if (item.active) {
        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
    }

    AppCard(
        onClick = {
            if (item.active) {
                ToolSettingsUiIntent.OpenPolicy(item.id).emit()
            } else {
                ToolSettingsUiIntent.ActivatePolicy(item.id).emit()
            }
        },
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                selected = item.active
                role = Role.RadioButton
            },
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(
            width = if (item.active) 1.5.dp else 0.8.dp,
            color = borderColor,
        ),
        colors = CardDefaults.cardColors(containerColor = containerColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            AgentPolicyCardHeader(
                title = title,
                item = item,
                enabled = enabled,
                titleColor = titleColor,
            )

            if (item.builtin) Text(
                stringResource(builtinPolicyDescription(item.id)),
                style = MaterialTheme.typography.bodySmall
            )
            AgentPolicyMetaRow(item = item)

            HorizontalDivider(
                thickness = 0.5.dp,
                color = if (item.active) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f)
                },
            )

            AgentPolicyCardActions(
                item = item,
                enabled = enabled,
                iconTint = actionIconTint,
                emit = emit,
            )
        }
    }
}

/** 渲染单选指示器、策略名称与当前启用或内置标记。 */
@Composable
private fun AgentPolicyCardHeader(
    title: String,
    item: AgentPolicyItem,
    enabled: Boolean,
    titleColor: Color,
) {
    // 单选按钮仅作为状态展示，整卡点击行为由外层卡片统一承接。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(
            selected = item.active,
            onClick = null,
            enabled = enabled,
        )
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (item.active) FontWeight.Bold else FontWeight.SemiBold,
            color = titleColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.active) {
            ActivePolicyBadge()
        } else if (item.builtin) {
            RpMetaPill(text = stringResource(R.string.prompt_template_builtin_badge))
        }
    }
}

/** 集中展示工具启用数、限额摘要与特殊记忆权限标签。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentPolicyMetaRow(item: AgentPolicyItem) {
    // 缩进对齐标题起点，按重要程度依次展示内置标记、工具授权数、限额和记忆模式。
    FlowRow(
        modifier = Modifier.padding(start = 34.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (item.builtin && item.active) {
            PolicyMetaChip(
                text = stringResource(R.string.prompt_template_builtin_badge),
                onActiveCard = true,
            )
        }
        if (item.totalToolCount > 0) {
            val toolsLabel = stringResource(
                R.string.agent_tools_enabled_count,
                item.enabledToolCount,
                item.totalToolCount,
            )
            if (item.active) {
                PolicyMetaChip(text = toolsLabel, onActiveCard = true, emphasized = true)
            } else {
                RpTagPill(text = toolsLabel)
            }
        }
        PolicyMetaChip(
            text = stringResource(
                R.string.agent_limits_summary,
                item.maxToolRounds,
                item.maxToolCalls,
                item.compactionWatermarkPercent,
            ),
            onActiveCard = item.active,
        )
        if (item.memoryReadOnly) {
            PolicyMetaChip(
                text = stringResource(R.string.agent_memory_read_only),
                onActiveCard = item.active,
            )
        } else if (item.autoPromoteMemory) {
            PolicyMetaChip(
                text = stringResource(R.string.agent_auto_promote),
                onActiveCard = item.active,
            )
        }
    }
}

/** 渲染激活态卡片右上角的实心主色状态徽章。 */
@Composable
private fun ActivePolicyBadge() {
    // 激活态卡片底板已为主色容器，徽章使用实心主色确保清晰对比度。
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.primary,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color = MaterialTheme.colorScheme.onPrimary, shape = CircleShape),
            )
            Text(
                text = stringResource(R.string.agent_policy_active),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** 渲染策略卡片的元信息胶囊，激活态下使用浅表面托底确保可读性。 */
@Composable
private fun PolicyMetaChip(
    text: String,
    onActiveCard: Boolean,
    emphasized: Boolean = false,
) {
    // 非激活态直接复用通用元信息胶囊，激活态使用半透明表面与主色容器拉开层次。
    if (!onActiveCard) {
        RpMetaPill(text = text)
        return
    }
    AppSurface(
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = if (emphasized) 0.28f else 0.16f),
        ),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (emphasized) FontWeight.SemiBold else FontWeight.Normal,
            color = if (emphasized) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 渲染底部左侧查看/编辑胶囊与右侧复制、删除图标按钮。 */
@Composable
private fun AgentPolicyCardActions(
    item: AgentPolicyItem,
    enabled: Boolean,
    iconTint: Color,
    emit: ToolSettingsUiIntent.() -> Unit,
) {
    // 左侧固定进入独立策略编辑页，右侧收拢复制与自定义策略删除入口。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OpenPolicyPill(
            builtin = item.builtin,
            onActiveCard = item.active,
            enabled = enabled,
            onClick = { ToolSettingsUiIntent.OpenPolicy(item.id).emit() },
        )
        Spacer(modifier = Modifier.weight(1f))
        IconButton(
            onClick = { ToolSettingsUiIntent.CopyPolicy(item.id).emit() },
            enabled = enabled,
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = stringResource(R.string.copy),
                tint = iconTint,
                modifier = Modifier.size(19.dp),
            )
        }
        if (!item.builtin) {
            IconButton(
                onClick = { ToolSettingsUiIntent.ShowDeletePolicy(item.id).emit() },
                enabled = enabled,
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

/** 卡片左下角进入独立详情或编辑页的胶囊操作按钮。 */
@Composable
private fun OpenPolicyPill(
    builtin: Boolean,
    onActiveCard: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 根据卡片激活态切换胶囊配色，保证详情入口在主色背景和普通表面上均醒目可点。
    val containerColor = if (onActiveCard) {
        MaterialTheme.colorScheme.surface.copy(alpha = 0.90f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.52f)
    }
    val contentColor = if (onActiveCard) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onPrimaryContainer
    }
    AppSurface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = if (builtin) Icons.Rounded.Visibility else Icons.Rounded.Edit,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = stringResource(if (builtin) R.string.agent_policy_view else R.string.edit),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                softWrap = false,
            )
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun AgentPolicyCardPreview() {
    // 同时核对内置生效状态与自定义只读策略的信息密度。
    AppTheme(darkTheme = true, dynamicColor = false) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AgentPolicyCard(
                item = AgentPolicyItem(
                    id = -1L,
                    name = "",
                    builtin = true,
                    active = true,
                    enabledToolCount = 15,
                    totalToolCount = 15,
                    maxToolRounds = 5,
                    maxToolCalls = 20,
                    compactionWatermarkPercent = 80,
                ),
                enabled = true,
                emit = {},
            )
            AgentPolicyCard(
                item = AgentPolicyItem(
                    id = 1L,
                    name = "Safe Read-Only",
                    builtin = false,
                    active = false,
                    enabledToolCount = 9,
                    totalToolCount = 15,
                    memoryReadOnly = true,
                    maxToolRounds = 3,
                    maxToolCalls = 12,
                    compactionWatermarkPercent = 75,
                ),
                enabled = true,
                emit = {},
            )
        }
    }
}
