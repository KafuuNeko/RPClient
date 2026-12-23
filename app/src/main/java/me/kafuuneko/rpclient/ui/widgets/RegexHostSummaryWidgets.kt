package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.regex.RegexHostSummary
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentVioletColor

/**
 * 单聊、群聊与故事设置页共用的正则规则状态摘要分区。
 *
 * 与 [SessionWorldBookSettingsSection] 保持一致的卡片层次，在跳转配置页前直接呈现生效概况。
 *
 * @param summary 当前宿主会话或故事的轻量正则配置摘要
 * @param isStory 是否为故事场景，故事支持总开关显式关闭
 * @param onOpenRegexSettings 点击进入专属正则生效链配置页的回调
 */
@Composable
internal fun SessionRegexSettingsSection(
    summary: RegexHostSummary,
    isStory: Boolean = false,
    onOpenRegexSettings: () -> Unit,
) {
    // 故事关闭正则时不把保存的组数显示为实际执行数量。
    val isDisabled = isStory && !summary.enabled
    val subtitle = if (isDisabled) {
        stringResource(R.string.regex_host_summary_story_off)
    } else {
        stringResource(
            R.string.regex_host_summary_session,
            summary.autoGroupCount,
            summary.manualGroupCount,
        )
    }
    // 摘要和入口共用一行，点击后再加载各组的完整配置。
    SettingsSection(title = stringResource(R.string.regex_groups)) {
        AppSurface(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpenRegexSettings),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.40f),
            border = BorderStroke(
                width = 0.8.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
            ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RpIconBubble(
                    icon = Icons.Rounded.Code,
                    size = 34.dp,
                    iconSize = 18.dp,
                    contentColor = AccentVioletColor,
                    containerColor = AccentVioletColor.copy(alpha = 0.14f),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.regex_session_entry_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/**
 * 角色编辑页与自定义预设详情页共用的绑定正则组摘要入口卡片。
 *
 * @param summary 当前角色或预设的正则组绑定摘要
 * @param isCharacter 是否为角色场景，角色已绑定时附带授权状态胶囊
 * @param enabled 入口是否可点击
 * @param onClick 点击进入单选绑定页的回调
 */
@Composable
internal fun BoundRegexGroupCard(
    summary: RegexHostSummary,
    isCharacter: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    // 未绑定和已绑定但没有条目是两种不同状态。
    val boundName = summary.boundGroupName
    val subtitle = if (boundName == null) {
        stringResource(R.string.regex_unbound)
    } else {
        stringResource(R.string.regex_host_summary_bound, boundName, summary.boundGroupSize)
    }
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
        border = BorderStroke(
            width = 0.8.dp,
            color = if (boundName != null) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpIconBubble(
                icon = Icons.Rounded.Code,
                size = 34.dp,
                iconSize = 18.dp,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.regex_bound_group_label),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 只有角色组存在独立的授权开关，预设绑定不展示授权标记。
            if (isCharacter && boundName != null) {
                Spacer(modifier = Modifier.width(6.dp))
                val authorized = summary.enabled
                AppSurface(
                    shape = RoundedCornerShape(8.dp),
                    color = if (authorized) {
                        AccentEmeraldColor.copy(alpha = 0.16f)
                    } else {
                        AccentAmberColor.copy(alpha = 0.16f)
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (authorized) R.string.regex_authorized else R.string.regex_unauthorized,
                        ),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (authorized) AccentEmeraldColor else AccentAmberColor,
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
