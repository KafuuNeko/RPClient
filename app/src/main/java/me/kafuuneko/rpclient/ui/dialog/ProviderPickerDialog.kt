package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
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
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.ProviderBrandBadge
import me.kafuuneko.rpclient.ui.widgets.ProviderStatusBadge
import me.kafuuneko.rpclient.ui.widgets.RpIconBubble

/**
 * 通用模型配置选择器弹窗中的候选项。
 *
 * @param id 模型配置唯一标识
 * @param name 模型配置显示名称
 * @param providerType 供应商类型，用于展示品牌图标
 * @param model 当前配置的模型名称
 * @param isEnabled 是否启用
 * @param isConfigured 关键连接参数是否已配置完整
 */
data class ProviderPickerDialogItem(
    val id: Long,
    val name: String,
    val providerType: LLMProviderType,
    val model: String,
    val isEnabled: Boolean = true,
    val isConfigured: Boolean = true,
)

/**
 * 通用模型配置单选切换弹窗。
 *
 * - 点选任一候选行后立即回调 [onSelect]，由调用方更新选中状态并决定关闭时机；
 * - 可通过 [onSelectFollowGlobal] 在列表首位展示「跟随全局模型」单选行；
 * - 可通过 [manageText] 与 [onManage] 附带底部管理入口按钮，未提供时仅展示关闭按钮。
 *
 * @param onDismissRequest 关闭弹窗回调
 * @param providers 候选模型配置列表
 * @param selectedProviderId 当前选中的模型配置 ID
 * @param onSelect 选中某个模型配置时的回调
 * @param modifier 弹窗外层修饰符
 * @param title 弹窗标题
 * @param subtitle 可选标题下方说明文本
 * @param badgeIcon 标题栏图标
 * @param badgeTone 标题栏图标色彩风格
 * @param followGlobalSubtitle 跟随全局模型单选行的副标题摘要（如当前全局模型名）
 * @param onSelectFollowGlobal 传入时在列表首位展示「跟随全局模型」单选项（当 [selectedProviderId] 为 0L 时高亮选中）
 * @param manageText 可选管理入口按钮文案，需与 [onManage] 同时传入
 * @param onManage 可选管理入口回调
 * @param dismissText 关闭按钮文案
 */
@Composable
fun ProviderPickerDialog(
    onDismissRequest: () -> Unit,
    providers: List<ProviderPickerDialogItem>,
    selectedProviderId: Long?,
    onSelect: (Long) -> Unit,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.settings_select_model_title),
    subtitle: String? = null,
    badgeIcon: ImageVector = Icons.Rounded.Dns,
    badgeTone: DialogBadgeTone = DialogBadgeTone.Primary,
    followGlobalSubtitle: String? = null,
    onSelectFollowGlobal: (() -> Unit)? = null,
    manageText: String? = null,
    onManage: (() -> Unit)? = null,
    dismissText: String = stringResource(R.string.close),
) {
    // 仅在文案与回调同时提供时展示管理按钮，兼容无管理跳转的纯选择场景。
    val hasManageAction = !manageText.isNullOrBlank() && onManage != null

    AppDialogScaffold(
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        title = title,
        subtitle = subtitle,
        badgeIcon = badgeIcon,
        badgeTone = badgeTone,
        compactHeader = true,
        confirmText = if (hasManageAction) manageText else "",
        dismissText = dismissText,
        onConfirm = if (hasManageAction) onManage else null,
        onDismiss = onDismissRequest,
        scrollableContent = true,
    ) {
        // 纵向渲染模型选项列表，由外层容器提供内容区滚动与高度约束。
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (onSelectFollowGlobal != null) {
                FollowGlobalProviderDialogRow(
                    subtitle = followGlobalSubtitle,
                    selected = selectedProviderId == 0L,
                    onClick = onSelectFollowGlobal,
                )
            }
            providers.forEach { provider ->
                ProviderPickerDialogRow(
                    provider = provider,
                    selected = provider.id == selectedProviderId,
                    onClick = { onSelect(provider.id) },
                )
            }
        }
    }
}

/** 弹窗首位的「跟随全局模型」单选行，清晰呈现当前全局模型与选中状态。 */
@Composable
private fun FollowGlobalProviderDialogRow(
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    }

    // 与下方具体模型卡片复用完全一致的圆角、描边与单选无障碍语义。
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .semantics {
                this.selected = selected
                role = Role.RadioButton
            }
            .clickable(onClick = onClick),
        shape = shape,
        color = containerColor,
        border = BorderStroke(
            width = if (selected) 1.2.dp else 0.5.dp,
            color = borderColor,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpIconBubble(
                icon = Icons.Rounded.AutoAwesome,
                size = 38.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = stringResource(R.string.follow_global_model),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(modifier = Modifier.width(4.dp))
            RadioButton(
                selected = selected,
                onClick = null,
            )
        }
    }
}

/** 弹窗内的单个模型单选行，展示品牌图标、模型名称、状态标签与单选框。 */
@Composable
private fun ProviderPickerDialogRow(
    provider: ProviderPickerDialogItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    // 按选中状态区分边框与底色，提供清晰的高亮反馈。
    val shape = RoundedCornerShape(16.dp)
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    }
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    }

    // 整行作为单选点击目标，并暴露无障碍单选语义。
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .semantics {
                this.selected = selected
                role = Role.RadioButton
            }
            .clickable(onClick = onClick),
        shape = shape,
        color = containerColor,
        border = BorderStroke(
            width = if (selected) 1.2.dp else 0.5.dp,
            color = borderColor,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProviderBrandBadge(
                providerType = provider.providerType,
                isEnabled = provider.isEnabled,
                size = 38.dp,
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = provider.name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = provider.model.ifBlank { stringResource(R.string.pending_config) },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            ProviderStatusBadge(
                isEnabled = provider.isEnabled,
                isConfigured = provider.isConfigured,
            )
            Spacer(modifier = Modifier.width(4.dp))
            RadioButton(
                selected = selected,
                onClick = null,
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 390)
@Composable
private fun ProviderPickerDialogPreview() {
    // 用多个服务检查选中项、模型信息与切换入口的相对位置。
    AppTheme(dynamicColor = false) {
        ProviderPickerDialog(
            onDismissRequest = {},
            providers = listOf(
                ProviderPickerDialogItem(
                    id = 1L,
                    name = "Gemini Neon",
                    providerType = LLMProviderType.Gemini,
                    model = "gemini-4-neon",
                    isEnabled = true,
                    isConfigured = true,
                ),
                ProviderPickerDialogItem(
                    id = 2L,
                    name = "OpenRouter",
                    providerType = LLMProviderType.OpenRouter,
                    model = "x-ai/grok-4.7",
                    isEnabled = true,
                    isConfigured = true,
                ),
            ),
            selectedProviderId = 1L,
            onSelect = {},
            manageText = stringResource(R.string.manage),
            onManage = {},
        )
    }
}
