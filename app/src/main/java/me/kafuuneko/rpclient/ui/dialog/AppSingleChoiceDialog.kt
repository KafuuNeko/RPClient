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
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface

/**
 * 通用单选列表弹窗的单个选项定义。
 *
 * @param value 选项对应的业务值
 * @param title 选项主标题
 * @param subtitle 可选选项说明文案
 * @param enabled 选项是否允许选择
 */
data class AppSingleChoiceOption<T>(
    val value: T,
    val title: String,
    val subtitle: String? = null,
    val enabled: Boolean = true,
)

/**
 * 通用单选列表对话框，适用于从有限枚举或配置项中即时择一的场景。
 *
 * - 点击选项后立即通过 [onSelect] 回传所选值，由调用方负责持久化与关闭弹窗；
 * - 列表内容自动启用滚动，适配长文案与多选项场景。
 *
 * @param onDismissRequest 关闭弹窗回调
 * @param title 弹窗标题
 * @param options 可供选择的选项列表
 * @param selectedValue 当前选中的值
 * @param onSelect 选中任一选项时的回调
 * @param modifier 弹窗外层修饰符
 * @param subtitle 可选标题下方说明文案
 * @param badgeIcon 可选标题栏图标
 * @param badgeTone 标题栏图标色彩风格
 * @param dismissText 关闭按钮文案
 */
@Composable
fun <T> AppSingleChoiceDialog(
    onDismissRequest: () -> Unit,
    title: String,
    options: List<AppSingleChoiceOption<T>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badgeIcon: ImageVector? = null,
    badgeTone: DialogBadgeTone = DialogBadgeTone.Primary,
    dismissText: String = stringResource(R.string.close),
) {
    // 复用统一对话框脚手架，点击选项即刻触发业务选择，底部仅保留关闭操作。
    AppDialogScaffold(
        modifier = modifier,
        onDismissRequest = onDismissRequest,
        title = title,
        subtitle = subtitle,
        badgeIcon = badgeIcon,
        badgeTone = badgeTone,
        compactHeader = true,
        confirmText = "",
        onConfirm = null,
        dismissText = dismissText,
        onDismiss = onDismissRequest,
        scrollableContent = true,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            options.forEach { option ->
                SingleChoiceOptionRow(
                    option = option,
                    isSelected = option.value == selectedValue,
                    onClick = { onSelect(option.value) },
                )
            }
        }
    }
}

/** 单选列表对话框中的单行卡片选项。 */
@Composable
private fun <T> SingleChoiceOptionRow(
    option: AppSingleChoiceOption<T>,
    isSelected: Boolean,
    onClick: () -> Unit,
) {
    // 按选中和禁用状态分别计算容器底色、描边和文案透明度。
    val shape = RoundedCornerShape(14.dp)
    val containerColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f)
    }
    val borderColor = if (isSelected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f)
    }
    val titleColor = if (option.enabled) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
    }
    val subtitleColor = if (option.enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    }

    // 整行响应点击并透出单选角色，便于无障碍与测试定位。
    AppSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .semantics {
                selected = isSelected
                role = Role.RadioButton
            }
            .clickable(enabled = option.enabled, onClick = onClick),
        shape = shape,
        color = containerColor,
        border = BorderStroke(
            width = if (isSelected) 1.2.dp else 0.5.dp,
            color = borderColor,
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = option.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = titleColor,
                )
                if (!option.subtitle.isNullOrBlank()) {
                    Text(
                        text = option.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            RadioButton(
                selected = isSelected,
                enabled = option.enabled,
                onClick = null,
            )
        }
    }
}

@Preview(widthDp = 360, showBackground = true)
@Composable
private fun AppSingleChoiceDialogPreview() {
    // 用当前代写输出方式检查列表能否明确区分已选项。
    AppTheme(dynamicColor = false) {
        AppSingleChoiceDialog(
            onDismissRequest = {},
            title = stringResource(R.string.user_writing_output_title),
            badgeIcon = Icons.Rounded.Edit,
            options = listOf(
                AppSingleChoiceOption(
                    value = "draft",
                    title = stringResource(R.string.user_writing_output_draft),
                ),
                AppSingleChoiceOption(
                    value = "message",
                    title = stringResource(R.string.user_writing_output_message),
                ),
            ),
            selectedValue = "draft",
            onSelect = {},
        )
    }
}
