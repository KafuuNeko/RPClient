package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator

/** Dialog 顶部状态徽标的色彩风格。 */
enum class DialogBadgeTone {
    Primary,

    Danger,

    Warning,

    Secondary,

    Neutral
}

/**
 * 现代化 Dialog 容器脚手架。
 *
 * 统一处理 28.dp 圆角、柔和微边框、分层 Elevation、Hero 状态徽标与自适应多语言操作按钮排版。
 * @param neutralText 可选的第三辅助动作文案，与 [onNeutral] 同时传入时在底部动作区纵向展示。
 * @param onNeutral 可选的第三辅助动作回调。
 * @param subtitleMaxLines 辅助文本的最大行数，统计信息可限制为单行。
 */
@Composable
fun AppDialogScaffold(
    onDismissRequest: () -> Unit,
    title: String,
    modifier: Modifier = Modifier,
    badgeIcon: ImageVector? = null,
    badgeTone: DialogBadgeTone = DialogBadgeTone.Primary,
    subtitle: String? = null,
    compactHeader: Boolean = false,
    confirmText: String = stringResource(R.string.confirm),
    dismissText: String? = stringResource(R.string.cancel),
    neutralText: String? = null,
    confirmEnabled: Boolean = true,
    isConfirmLoading: Boolean = false,
    confirmIsDestructive: Boolean = false,
    stackButtons: Boolean? = null,
    onConfirm: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = onDismissRequest,
    onNeutral: (() -> Unit)? = null,
    properties: DialogProperties = DialogProperties(usePlatformDefaultWidth = true),
    windowInset: Dp = 0.dp,
    fillMaxHeight: Boolean = false,
    scrollableContent: Boolean = false,
    subtitleMaxLines: Int = Int.MAX_VALUE,
    content: @Composable ColumnScope.() -> Unit = {},
) {
    val hasNeutralAction = neutralText != null && onNeutral != null
    val scrollHeaderAndContent = hasNeutralAction && !fillMaxHeight && !scrollableContent
    AppDialogWindow(
        onDismissRequest = onDismissRequest,
        properties = properties,
        windowInset = windowInset,
    ) {
        val surfaceModifier = if (fillMaxHeight) {
            modifier.fillMaxSize()
        } else {
            modifier
                .fillMaxWidth()
                .wrapContentHeight()
        }
        val columnModifier = if (fillMaxHeight) {
            Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 18.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp)
        }
        DialogPanelSurface(modifier = surfaceModifier) {
            Column(
                modifier = columnModifier,
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // 按钮先占据所需高度，长说明在剩余空间内滚动，编辑器保留自己的滚动视口。
                val sectionModifier = Modifier
                    .weight(weight = 1f, fill = fillMaxHeight)
                    .fillMaxWidth()
                val viewportModifier = if (scrollHeaderAndContent) {
                    val scrollState = rememberScrollState()
                    sectionModifier
                        .draggableScrollIndicator(scrollState)
                        .verticalScroll(scrollState)
                } else {
                    sectionModifier
                }
                Column(
                    modifier = viewportModifier,
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    AppDialogHeader(
                        title = title,
                        subtitle = subtitle,
                        subtitleMaxLines = subtitleMaxLines,
                        badgeIcon = badgeIcon,
                        badgeTone = badgeTone,
                        compact = compactHeader,
                    )
                    if (scrollHeaderAndContent) {
                        Column(modifier = Modifier.fillMaxWidth(), content = content)
                    } else {
                        AppDialogContent(
                            scrollable = scrollableContent,
                            fillHeight = fillMaxHeight,
                            content = content,
                        )
                    }
                }
                if (onConfirm != null || onDismiss != null || hasNeutralAction) {
                    // 双按钮按文案宽度排布，第三动作的排列由操作区统一处理。
                    AppDialogActions(
                        confirmText = confirmText,
                        dismissText = dismissText,
                        neutralText = neutralText,
                        confirmEnabled = confirmEnabled,
                        isConfirmLoading = isConfirmLoading,
                        confirmIsDestructive = confirmIsDestructive,
                        stacked = stackButtons ?: shouldStackActionButtons(
                            confirmText = confirmText,
                            dismissText = dismissText,
                        ),
                        onConfirm = onConfirm,
                        onDismiss = onDismiss,
                        onNeutral = onNeutral,
                    )
                }
            }
        }
    }
}

@Composable
private fun AppDialogHeader(
    title: String,
    subtitle: String?,
    subtitleMaxLines: Int,
    badgeIcon: ImageVector?,
    badgeTone: DialogBadgeTone,
    compact: Boolean,
) {
    // 两种标题布局共用行数约束，紧凑统计不会因布局切换重新换行。
    if (compact) {
        CompactDialogHeader(
            title = title,
            subtitle = subtitle,
            subtitleMaxLines = subtitleMaxLines,
            badgeIcon = badgeIcon,
            badgeTone = badgeTone
        )
    } else {
        HeroDialogHeader(
            title = title,
            subtitle = subtitle,
            subtitleMaxLines = subtitleMaxLines,
            badgeIcon = badgeIcon,
            badgeTone = badgeTone
        )
    }
}

@Composable
private fun CompactDialogHeader(
    title: String,
    subtitle: String?,
    subtitleMaxLines: Int,
    badgeIcon: ImageVector?,
    badgeTone: DialogBadgeTone,
) {
    // 徽标与文字并列，辅助信息按调用方提供的行数占用标题空间。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (badgeIcon != null) {
            val (containerColor, contentColor) = resolveBadgeColors(badgeTone)
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .background(dialogControlColor(containerColor), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = badgeIcon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = contentColor,
                )
            }
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun HeroDialogHeader(
    title: String,
    subtitle: String?,
    subtitleMaxLines: Int,
    badgeIcon: ImageVector?,
    badgeTone: DialogBadgeTone,
) {
    // 强调型标题使用居中排版，默认仍允许较长说明完整换行。
    if (badgeIcon != null) {
        val (containerColor, contentColor) = resolveBadgeColors(badgeTone)
        Box(
            modifier = Modifier
                .size(58.dp)
                .background(dialogControlColor(containerColor.copy(alpha = 0.35f)), CircleShape)
                .padding(5.dp)
                .background(dialogControlColor(containerColor), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = badgeIcon,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
                tint = contentColor,
            )
        }
    }
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
        )
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle,
                maxLines = subtitleMaxLines,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun ColumnScope.AppDialogContent(
    scrollable: Boolean,
    fillHeight: Boolean,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scrollState = rememberScrollState()
    val contentModifier = Modifier
        .weight(weight = 1f, fill = fillHeight)
        .fillMaxWidth()
    val modifier = if (scrollable) {
        // 普通正文由容器滚动，编辑器则使用受约束的内部视口，避免重复滚动。
        val scrollableModifier =
            if (fillHeight) contentModifier else contentModifier.heightIn(max = 380.dp)
        scrollableModifier
            .draggableScrollIndicator(scrollState)
            .verticalScroll(scrollState)
    } else {
        contentModifier
    }
    Column(modifier = modifier, content = content)
}

@Composable
private fun AppDialogActions(
    confirmText: String,
    dismissText: String?,
    neutralText: String?,
    confirmEnabled: Boolean,
    isConfirmLoading: Boolean,
    confirmIsDestructive: Boolean,
    stacked: Boolean,
    onConfirm: (() -> Unit)?,
    onDismiss: (() -> Unit)?,
    onNeutral: (() -> Unit)?,
) {
    val haptic = LocalHapticFeedback.current
    // 破坏性确认操作附加长按触觉反馈，防止误触。
    val confirmAction = onConfirm?.let { confirmCallback ->
        {
            if (confirmIsDestructive) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            }
            confirmCallback()
        }
    }
    val hasNeutralAction = neutralText != null && onNeutral != null
    // 存在第三动作或文字过长时按主次顺序全宽纵向排布，否则保持左右等分。
    if (stacked || hasNeutralAction) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            confirmAction?.let { callback ->
                DialogConfirmButton(
                    text = confirmText,
                    enabled = confirmEnabled,
                    loading = isConfirmLoading,
                    destructive = confirmIsDestructive,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = callback,
                )
            }
            if (hasNeutralAction) {
                DialogNeutralButton(
                    text = neutralText,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onNeutral,
                )
            }
            if (dismissText != null && onDismiss != null) {
                DialogDismissButton(
                    text = dismissText,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onDismiss,
                )
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dismissText != null && onDismiss != null) {
                DialogDismissButton(
                    text = dismissText,
                    modifier = Modifier.weight(1f),
                    onClick = onDismiss,
                )
            }
            confirmAction?.let { callback ->
                DialogConfirmButton(
                    text = confirmText,
                    enabled = confirmEnabled,
                    loading = isConfirmLoading,
                    destructive = confirmIsDestructive,
                    modifier = Modifier.weight(1f),
                    onClick = callback,
                )
            }
        }
    }
}

@Composable
private fun DialogConfirmButton(
    text: String,
    enabled: Boolean,
    loading: Boolean,
    destructive: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = if (destructive) {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
        )
    } else {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
        )
    }
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        colors = dialogButtonColors(
            colors = colors,
            fadedContentColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        ),
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.5.dp,
                color = if (destructive) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DialogNeutralButton(
    text: String,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val resolvedBorder = dialogControlColor(MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
    // 高透明弹窗下保留最低描边可见度，避免第三辅助动作退化成无边界纯文字。
    val borderColor = resolvedBorder.copy(alpha = resolvedBorder.alpha.coerceAtLeast(0.20f))
    OutlinedButton(
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(16.dp),
        colors = dialogButtonColors(
            colors = ButtonDefaults.outlinedButtonColors(
                contentColor = MaterialTheme.colorScheme.primary,
            ),
            fadedContentColor = MaterialTheme.colorScheme.primary,
        ),
        border = BorderStroke(width = 1.dp, color = borderColor),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun DialogDismissButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(
        colors = dialogButtonColors(ButtonDefaults.filledTonalButtonColors()),
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(16.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 估算文本在移动端按钮中的视觉宽度（CJK 字符按 2.0 计算，西文字符按 1.0 计算）。 */
private fun String.estimatedVisualWidth(): Float {
    return fold(initial = 0f) { acc, char ->
        val isWideCharacter =
            char.code in 0x4E00..0x9FFF || char.code in 0x3400..0x4DBF || char.code in 0x3000..0x303F || char.code in 0xFF00..0xFFEF
        if (isWideCharacter) {
            acc + 2.0f
        } else {
            acc + 1.0f
        }
    }
}

/** 智能判定是否需要将按钮转为全宽纵向堆叠模式。 */
private fun shouldStackActionButtons(
    confirmText: String?,
    dismissText: String?,
): Boolean {
    if (confirmText == null || dismissText == null) return false
    val confirmWidth = confirmText.estimatedVisualWidth()
    val dismissWidth = dismissText.estimatedVisualWidth()
    return confirmWidth > 9.0f || dismissWidth > 9.0f || (confirmWidth + dismissWidth) > 17.0f
}

@Composable
private fun resolveBadgeColors(tone: DialogBadgeTone): Pair<Color, Color> {
    return when (tone) {
        DialogBadgeTone.Primary -> Pair(
            first = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
            second = MaterialTheme.colorScheme.primary,
        )

        DialogBadgeTone.Danger -> Pair(
            first = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
            second = MaterialTheme.colorScheme.error,
        )

        DialogBadgeTone.Warning -> Pair(
            first = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
            second = MaterialTheme.colorScheme.tertiary,
        )

        DialogBadgeTone.Secondary -> Pair(
            first = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
            second = MaterialTheme.colorScheme.secondary,
        )

        DialogBadgeTone.Neutral -> Pair(
            first = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
            second = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Preview(name = "AppDialogScaffold - Primary Light", showBackground = true)
@Composable
private fun AppDialogScaffoldPrimaryPreview() {
    AppTheme(dynamicColor = false) {
        AppDialogScaffold(
            onDismissRequest = {},
            badgeIcon = Icons.Rounded.Info,
            badgeTone = DialogBadgeTone.Primary,
            title = "保存当前修改",
            subtitle = "所有变更将立即生效并同步至本地数据库。",
            confirmText = "保存",
            dismissText = "取消",
            onConfirm = {},
        )
    }
}

@Preview(name = "AppDialogScaffold - Danger Dark", showBackground = true)
@Composable
private fun AppDialogScaffoldDangerPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            AppDialogScaffold(
                onDismissRequest = {},
                badgeIcon = Icons.Rounded.DeleteOutline,
                badgeTone = DialogBadgeTone.Danger,
                title = "彻底删除会话",
                subtitle = "删除后将无法恢复，包含的所有聊天消息将被清空。",
                confirmText = "确认删除",
                dismissText = "取消",
                confirmIsDestructive = true,
                onConfirm = {},
            )
        }
    }
}

@Preview(name = "AppDialogScaffold - Long Text Stacked", showBackground = true)
@Composable
private fun AppDialogScaffoldStackedPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            AppDialogScaffold(
                onDismissRequest = {},
                badgeTone = DialogBadgeTone.Warning,
                title = "世界书预算可能过低",
                subtitle = "该世界书的固定预算为 25 Token，可能不足。是否改为跟随全局预算？",
                confirmText = "跟随全局",
                dismissText = "保留导入预算",
                onConfirm = {},
            )
        }
    }
}

@Preview(name = "AppDialogScaffold - Three Actions", showBackground = true)
@Composable
private fun AppDialogScaffoldThreeActionsPreview() {
    // 同时放置三个操作，检查长标签下的按钮换行与主操作位置。
    AppTheme(dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            AppDialogScaffold(
                onDismissRequest = {},
                badgeTone = DialogBadgeTone.Danger,
                title = "生成失败",
                subtitle = "无法连接模型服务。若服务部署在局域网内，请先前往配置允许局域网访问。",
                confirmText = "重试",
                neutralText = "前往配置",
                dismissText = "取消",
                onConfirm = {},
                onNeutral = {},
            )
        }
    }
}
