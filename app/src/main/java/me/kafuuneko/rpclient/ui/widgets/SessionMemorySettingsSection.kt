package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.ui.widgets.PageSwitch as Switch

/**
 * 单聊与群聊设置页共用的会话记忆策略与条目管理分区。
 * - 两个记忆开关采用即时持久化语义，与同分区内的“管理记忆”入口保持状态一致。
 * - 关闭自动召回记忆后，回复前不再自动预注入记忆，但 Agent 仍可通过记忆工具按需读取。
 *
 * @param inheritCharacterMemory 当前会话是否继承关联角色的通用记忆
 * @param autoRecallMemory 当前会话回复前是否自动召回并注入相关记忆
 * @param enabled 开关与入口是否允许交互
 * @param onToggleInherit 切换角色通用记忆继承开关的回调
 * @param onToggleAutoRecall 切换自动召回记忆开关的回调
 * @param onOpenMemory 点击进入当前会话记忆管理页的回调
 */
@Composable
internal fun SessionMemorySettingsSection(
    inheritCharacterMemory: Boolean,
    autoRecallMemory: Boolean,
    enabled: Boolean = true,
    onToggleInherit: (Boolean) -> Unit,
    onToggleAutoRecall: (Boolean) -> Unit,
    onOpenMemory: () -> Unit,
) {
    // 沿用 Agent 设置分区“开关在上、分割线居中、管理入口在下”的统一卡片层次。
    SettingsSection(title = stringResource(R.string.memory_section_title)) {
        SessionMemorySwitchRow(
            title = stringResource(R.string.memory_inherit),
            subtitle = stringResource(R.string.memory_inherit_desc),
            checked = inheritCharacterMemory,
            enabled = enabled,
            onCheckedChange = onToggleInherit,
        )
        SessionMemorySwitchRow(
            title = stringResource(R.string.memory_recall),
            subtitle = stringResource(R.string.memory_recall_desc),
            checked = autoRecallMemory,
            enabled = enabled,
            onCheckedChange = onToggleAutoRecall,
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        )
        SettingsActionRow(
            icon = Icons.Rounded.Psychology,
            title = stringResource(R.string.memory_editor),
            enabled = enabled,
            onClick = onOpenMemory,
        )
    }
}

@Composable
private fun SessionMemorySwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    // 整行点击与右侧开关同步触发，副标题保留多行自然换行以免说明被截断。
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = { onCheckedChange(!checked) })
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                },
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f)
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                },
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}
