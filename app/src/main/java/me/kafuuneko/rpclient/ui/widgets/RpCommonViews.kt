package me.kafuuneko.rpclient.ui.widgets

import android.annotation.SuppressLint
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.ui.widgets.PageSwitch as Switch

/** 页面主标题，带辅助说明，统一页面顶部视觉规范。 */
@Composable
fun RpPageTitle(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onBackground,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
        )
    }
}

/**
 * 内容区段标题，右侧支持快捷操作入口。
 *
 * @param title 区段标题。
 * @param action 可选的右侧操作文案。
 * @param onAction 点击右侧操作时回传事件。
 * @param modifier 整行标题的布局与交互修饰符。
 */
@Composable
fun RpSectionHeader(
    title: String,
    action: String? = null,
    onAction: () -> Unit = {},
    @SuppressLint("ModifierParameter") modifier: Modifier = Modifier,
) {
    // 外部点击修饰符覆盖完整标题行，包括标题与操作文字之间的留白。
    Row(
        modifier = modifier.padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = MaterialTheme.colorScheme.onBackground,
        )
        if (action != null) {
            TextButton(
                onClick = onAction,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = action,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

/**
 * 展示统一圆角头像，图片不可用时使用文字占位。
 *
 * @param text 头像不可用时显示的文字。
 * @param color 占位文字、背景与边框的强调色。
 * @param modifier 头像布局与尺寸。
 * @param shape 头像裁剪形状。
 * @param image 已解码的头像图片；为空时保留文字占位样式。
 */
@Composable
fun RpAvatar(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(16.dp),
    image: ImageBitmap? = null,
) {
    Surface(
        modifier = modifier.size(46.dp),
        shape = shape,
        color = color.copy(alpha = 0.14f),
        border = BorderStroke(width = 0.5.dp, color = color.copy(alpha = 0.28f)),
    ) {
        // 图片沿用 Surface 的裁剪与边框，文字占位仍保留原有布局。
        if (image != null) {
            Image(
                bitmap = image,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = text,
                    color = color,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/** 用于列表项或卡片的微光圆角图标背景。 */
@Composable
fun RpIconBubble(
    icon: ImageVector,
    modifier: Modifier = Modifier,
    size: Dp = 38.dp,
    iconSize: Dp = (size.value * 20f / 38f).dp,
    shape: Shape = RoundedCornerShape((size.value * 13f / 38f).dp),
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    contentColor: Color = MaterialTheme.colorScheme.primary,
) {
    // 图标底板继承所在内容区，图标本身保持原有强调色。
    AppSurface(
        modifier = modifier.size(size),
        shape = shape,
        color = containerColor,
        border = BorderStroke(width = 0.5.dp, color = contentColor.copy(alpha = 0.15f)),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/** 现代圆形勾选状态徽章，未选中时为空心环，选中时为实心强调色底板，保证高对比度与易辨识度。 */
@Composable
fun RpCheckBadge(
    selected: Boolean,
    modifier: Modifier = Modifier,
    indeterminate: Boolean = false,
    size: Dp = 22.dp,
    onClick: (() -> Unit)? = null,
    selectedColor: Color = MaterialTheme.colorScheme.primary,
    onSelectedColor: Color = MaterialTheme.colorScheme.onPrimary,
) {
    val active = selected || indeterminate
    val badgeSurface = @Composable {
        val selectionDecoration = if (active) {
            Modifier.background(selectedColor, CircleShape)
        } else {
            Modifier.border(
                width = 2.dp,
                color = MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
        }
        Box(
            modifier = Modifier
                .size(size)
                .then(other = selectionDecoration),
            contentAlignment = Alignment.Center,
        ) {
            if (active) {
                Icon(
                    imageVector = if (selected) Icons.Rounded.Check else Icons.Rounded.Remove,
                    contentDescription = null,
                    tint = onSelectedColor,
                    modifier = Modifier.size((size.value * 14f / 22f).dp),
                )
            }
        }
    }

    if (onClick != null) {
        Box(
            modifier = modifier
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClick,
                )
                .padding(6.dp),
            contentAlignment = Alignment.Center,
        ) {
            badgeSurface()
        }
    } else {
        Box(
            modifier = modifier,
            contentAlignment = Alignment.Center,
        ) {
            badgeSurface()
        }
    }
}

/** 可自动换行的标签集合。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RpTagRow(
    tags: List<String>,
    modifier: Modifier = Modifier,
    maxCount: Int = tags.size,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        tags.take(maxCount).forEach { tag ->
            RpTagPill(tag)
        }
    }
}

/** 单个强调标签，采用胶囊结构与轻量填充，去除粗糙黑边。 */
@Composable
fun RpTagPill(text: String) {
    AppSurface(
        modifier = Modifier.widthIn(max = 240.dp),
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.40f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
        ),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 可自动换行的弱化元信息集合。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RpMetaRow(items: List<String>) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { item ->
            RpMetaPill(item)
        }
    }
}

/** 单个弱化元信息标签。 */
@Composable
fun RpMetaPill(text: String) {
    AppSurface(
        modifier = Modifier.widthIn(max = 240.dp),
        shape = RoundedCornerShape(9.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.60f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f)
        ),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 列表管理页通用的居中空态引导卡片。
 *
 * 与模型管理、预设管理、向量端点及正则组管理页保持一致的圆角、留白与按钮换行策略。
 *
 * @param icon 空态主体图标。
 * @param title 空态主标题。
 * @param modifier 外层卡片修饰符。
 * @param subtitle 可选辅助说明文案。
 * @param iconColor 图标前景色。
 * @param iconContainerColor 图标徽章背景色。
 * @param actions 可选底部操作区，支持主次按钮在窄屏自动居中换行。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RpEmptyStateCard(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    actions: (@Composable () -> Unit)? = null,
) {
    // 居中纵排避免长译文与右侧按钮互相挤压，并在自定义壁纸下复用统一卡片表面。
    AppCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        ),
        border = BorderStroke(
            width = 0.8.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 顶部大号图标徽章建立视觉焦点，与下方说明文案保持呼吸间距。
            RpIconBubble(
                icon = icon,
                size = 52.dp,
                contentColor = iconColor,
                containerColor = iconContainerColor,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            // 操作区使用 FlowRow 居中排布，多语言长按钮在窄屏自动换行而不裁切。
            if (actions != null) {
                Spacer(modifier = Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(
                        space = 8.dp,
                        alignment = Alignment.CenterHorizontally,
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    actions()
                }
            }
        }
    }
}

/** 带图标、标题和可选操作区的现代化信息卡片。 */
@Composable
fun RpInfoCard(
    modifier: Modifier = Modifier,
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    AppCard(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(15.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RpIconBubble(icon)
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.82f),
                    )
                }
            }
            trailing?.invoke()
        }
    }
}

/** 使用项目统一圆角与背景色的内容面板。 */
@Composable
fun RpPanel(content: @Composable ColumnScope.() -> Unit) {
    AppCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

/** 现代分组设置卡片容器，统一设置页卡片层次规范。 */
@Composable
fun RpSettingsGroup(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(20.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    AppCard(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
        ),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            content = content,
        )
    }
}

/** 分组卡片内部的浅色内嵌分割线。 */
@Composable
fun RpSettingsDivider(
    modifier: Modifier = Modifier,
    startIndent: Boolean = true,
) {
    HorizontalDivider(
        modifier = modifier.padding(
            start = if (startIndent) 58.dp else 16.dp,
            end = 16.dp,
        ),
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f),
    )
}

/** 现代设置页标准列表行项，支持多彩微光图标、主副标题与尾部扩展。 */
@Composable
fun RpSettingsTile(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null,
) {
    val clickableModifier = if (onClick != null && enabled) {
        Modifier.clickable(onClick = onClick)
    } else {
        Modifier
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(clickableModifier)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            RpIconBubble(
                icon = icon,
                contentColor = if (enabled) iconColor else iconColor.copy(alpha = 0.38f),
                containerColor = if (enabled) iconContainerColor else iconContainerColor.copy(alpha = 0.25f),
            )
            Spacer(modifier = Modifier.width(14.dp))
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            RpMarqueeText(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.40f)
                },
            )
            if (!subtitle.isNullOrBlank()) {
                RpMarqueeText(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.40f)
                    },
                )
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

/** 现代设置页带 Switch 开关的标准行项。 */
@Composable
fun RpSettingsSwitchTile(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    enabled: Boolean = true,
) {
    RpSettingsTile(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconColor = iconColor,
        iconContainerColor = iconContainerColor,
        enabled = enabled,
        modifier = modifier,
        onClick = if (enabled) {
            { onCheckedChange(!checked) }
        } else null,
        trailing = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
            )
        },
    )
}

/** 现代设置页带数值标签与跳转箭头的标准行项。 */
@Composable
fun RpSettingsValueTile(
    title: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    iconContainerColor: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    enabled: Boolean = true,
) {
    RpSettingsTile(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconColor = iconColor,
        iconContainerColor = iconContainerColor,
        enabled = enabled,
        modifier = modifier,
        onClick = onClick,
        trailing = {
            val opacity = generalOpacity(LocalGeneralSurfaceKind.current)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                // 数值胶囊跟随区域透明度并保留最低底色与边框，防止高透明模式下退化为无边界文本。
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = pageInteractivePillColor(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                        opacity = opacity,
                    ),
                    border = pageInteractivePillBorder(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                        opacity = opacity,
                    ),
                ) {
                    Text(
                        text = value,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = pageTranslucentSecondaryTextColor(opacity).copy(
                        alpha = if (opacity < 1f) 0.72f else 0.50f,
                    ),
                    modifier = Modifier.size(18.dp),
                )
            }
        },
    )
}

/** 项目统一的小号垂直间距。 */
@Composable
fun RpSpacerSmall() {
    Spacer(modifier = Modifier.height(8.dp))
}
