package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.material3.SliderColors
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.libs.appearance.surfaceOpacity
import me.kafuuneko.rpclient.ui.theme.LocalAppDarkTheme
import me.kafuuneko.rpclient.ui.theme.LocalDialogControlOpacity

/**
 * 筛选项沿用所属区域的背景透明度和模糊度，标签与选择语义保持 Material 行为。
 * @param colors 通过 [pageFilterChipColors] 创建，避免外部自定义配色绕过透明度。
 */
@Composable
fun PageFilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape = FilterChipDefaults.shape,
    colors: SelectableChipColors = pageFilterChipColors(),
    elevation: SelectableChipElevation? = FilterChipDefaults.filterChipElevation(),
    border: BorderStroke? = FilterChipDefaults.filterChipBorder(enabled, selected),
    interactionSource: MutableInteractionSource? = null,
) {
    val opacity = controlSurfaceOpacity()
    val color = (border?.brush as? SolidColor)?.value
    val outline = if (opacity < 1f && color != null) BorderStroke(
        width = border.width,
        color = color.copy(alpha = color.alpha * opacity),
    ) else border
    // 背景避开最小触摸区域的上下留白，禁止模糊层变成方形的 48dp 底板。
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = label,
        modifier = modifier.controlBackground(
            CenteredControlShape(
                shape,
                FilterChipDefaults.Height
            )
        ),
        enabled = enabled,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        shape = shape,
        colors = colors,
        elevation = if (opacity < 1f) null else elevation,
        border = outline,
        interactionSource = interactionSource,
    )
}

/** 调整筛选项的填充色，保留调用方指定的文字和图标颜色。 */
@Composable
fun pageFilterChipColors(
    containerColor: Color = Color.Transparent,
    labelColor: Color = Color.Unspecified,
    iconColor: Color = Color.Unspecified,
    disabledContainerColor: Color = Color.Transparent,
    disabledLabelColor: Color = Color.Unspecified,
    disabledLeadingIconColor: Color = Color.Unspecified,
    disabledTrailingIconColor: Color = Color.Unspecified,
    selectedContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    disabledSelectedContainerColor: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f),
    selectedLabelColor: Color = Color.Unspecified,
    selectedLeadingIconColor: Color = Color.Unspecified,
    selectedTrailingIconColor: Color = Color.Unspecified,
): SelectableChipColors {
    val opacity = controlSurfaceOpacity()
    // 完全透明时通过强调文字保留选中反馈；不对整个控件使用 alpha。
    return FilterChipDefaults.filterChipColors(
        containerColor = containerColor.copy(alpha = containerColor.alpha * opacity),
        labelColor = labelColor,
        iconColor = iconColor,
        disabledContainerColor = disabledContainerColor.copy(alpha = disabledContainerColor.alpha * opacity),
        disabledLabelColor = disabledLabelColor,
        disabledLeadingIconColor = disabledLeadingIconColor,
        disabledTrailingIconColor = disabledTrailingIconColor,
        selectedContainerColor = selectedContainerColor.copy(alpha = selectedContainerColor.alpha * opacity),
        disabledSelectedContainerColor = disabledSelectedContainerColor.copy(alpha = disabledSelectedContainerColor.alpha * opacity),
        selectedLabelColor = if (opacity < 1f) MaterialTheme.colorScheme.primary else selectedLabelColor,
        selectedLeadingIconColor = selectedLeadingIconColor,
        selectedTrailingIconColor = selectedTrailingIconColor,
    )
}

/** 开关仅调整轨道与描边，滑块位置、颜色及触摸范围继续表达开启或关闭状态。 */
@Composable
fun PageSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SwitchColors = SwitchDefaults.colors(),
    interactionSource: MutableInteractionSource? = null,
) {
    val opacity = interactiveSurfaceOpacity()
    val emphasizeThumb = !LocalAppDarkTheme.current && opacity < 1f
    fun Color.track() = copy(alpha = alpha * opacity)
    // 内部轨道与外层最小触摸尺寸不同，取样只落在居中的胶囊范围。
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.controlBackground(
            CenteredControlShape(
                shape = CircleShape,
                height = 32.dp,
                width = 52.dp
            )
        ),
        thumbContent = thumbContent,
        enabled = enabled,
        colors = colors.copy(
            // 亮色透明轨道不再能承托浅色滑块，开启时用原轨道强调色保证前景可见。
            checkedThumbColor = if (emphasizeThumb) colors.checkedTrackColor else colors.checkedThumbColor,
            checkedIconColor = if (emphasizeThumb) colors.checkedThumbColor else colors.checkedIconColor,
            checkedTrackColor = colors.checkedTrackColor.track(),
            uncheckedTrackColor = colors.uncheckedTrackColor.track(),
            checkedBorderColor = colors.checkedBorderColor.track(),
            uncheckedBorderColor = colors.uncheckedBorderColor.track(),
            disabledCheckedTrackColor = colors.disabledCheckedTrackColor.track(),
            disabledUncheckedTrackColor = colors.disabledUncheckedTrackColor.track(),
            disabledCheckedBorderColor = colors.disabledCheckedBorderColor.track(),
            disabledUncheckedBorderColor = colors.disabledUncheckedBorderColor.track(),
        ),
        interactionSource = interactionSource,
    )
}

/** 滑块轨道与刻度跟随所属区域，手柄保持实色以便定位和拖动。 */
@Composable
fun pageSliderColors(colors: SliderColors = SliderDefaults.colors()): SliderColors {
    val opacity = interactiveSurfaceOpacity()
    fun Color.track() = copy(alpha = alpha * opacity)
    return colors.copy(
        activeTrackColor = colors.activeTrackColor.track(),
        inactiveTrackColor = colors.inactiveTrackColor.track(),
        activeTickColor = colors.activeTickColor.track(),
        inactiveTickColor = colors.inactiveTickColor.track(),
        disabledActiveTrackColor = colors.disabledActiveTrackColor.track(),
        disabledInactiveTrackColor = colors.disabledInactiveTrackColor.track(),
        disabledActiveTickColor = colors.disabledActiveTickColor.track(),
        disabledInactiveTickColor = colors.disabledInactiveTickColor.track(),
    )
}

/** 输入框底板和描边继承所属栏位；弹窗优先使用独立控件参数，文字与标签保持原色。 */
@Composable
fun pageOutlinedTextFieldColors(colors: TextFieldColors = OutlinedTextFieldDefaults.colors()): TextFieldColors {
    val opacity = controlSurfaceOpacity().coerceAtLeast(MIN_INTERACTIVE_SURFACE_OPACITY)
    return colors.copy(
        focusedContainerColor = colors.focusedContainerColor.copy(alpha = colors.focusedContainerColor.alpha * opacity),
        unfocusedContainerColor = colors.unfocusedContainerColor.copy(alpha = colors.unfocusedContainerColor.alpha * opacity),
        disabledContainerColor = colors.disabledContainerColor.copy(alpha = colors.disabledContainerColor.alpha * opacity),
        errorContainerColor = colors.errorContainerColor.copy(alpha = colors.errorContainerColor.alpha * opacity),
        focusedIndicatorColor = colors.focusedIndicatorColor.copy(alpha = colors.focusedIndicatorColor.alpha * opacity),
        unfocusedIndicatorColor = colors.unfocusedIndicatorColor.copy(alpha = colors.unfocusedIndicatorColor.alpha * opacity),
        disabledIndicatorColor = colors.disabledIndicatorColor.copy(alpha = colors.disabledIndicatorColor.alpha * opacity),
        errorIndicatorColor = colors.errorIndicatorColor.copy(alpha = colors.errorIndicatorColor.alpha * opacity),
    )
}

/**
 * 不定进度线性进度条：前景与轨道均跟随所属区域透明度并保留最低可见度，避免高透明页面出现生硬实色条或完全消失。
 *
 * @param modifier 进度条布局修饰符。
 * @param color 前景基础色。
 * @param trackColor 轨道基础色。
 * @param strokeCap 线段端点样式。
 */
@Composable
fun PageLinearProgressIndicator(
    modifier: Modifier = Modifier,
    color: Color = ProgressIndicatorDefaults.linearColor,
    trackColor: Color = ProgressIndicatorDefaults.linearTrackColor,
    strokeCap: StrokeCap = ProgressIndicatorDefaults.LinearStrokeCap,
) {
    LinearProgressIndicator(
        modifier = modifier,
        color = pageProgressIndicatorColor(color),
        trackColor = pageInteractiveTrackColor(trackColor),
        strokeCap = strokeCap,
    )
}

/**
 * 确定进度线性进度条：沿用与不定进度条一致的区域透明度与最低可见度下限。
 *
 * @param progress 当前进度的读取函数。
 * @param modifier 进度条布局修饰符。
 * @param color 前景基础色。
 * @param trackColor 轨道基础色。
 * @param strokeCap 线段端点样式。
 */
@Composable
fun PageLinearProgressIndicator(
    progress: () -> Float,
    modifier: Modifier = Modifier,
    color: Color = ProgressIndicatorDefaults.linearColor,
    trackColor: Color = ProgressIndicatorDefaults.linearTrackColor,
    strokeCap: StrokeCap = ProgressIndicatorDefaults.LinearStrokeCap,
) {
    LinearProgressIndicator(
        progress = progress,
        modifier = modifier,
        color = pageProgressIndicatorColor(color),
        trackColor = pageInteractiveTrackColor(trackColor),
        strokeCap = strokeCap,
    )
}

/**
 * 进度轨道与占比底槽底色跟随所属区域透明度，并保留最低可见度以避免完全透明时失去边界。
 * - 亮色半透明卡片内自动复用 [nestedSurfaceColor] 拉开轨道与父底板色差。
 * - [minAlpha] 可为自带基础 alpha 的轨道提供最终透明度下限，同时不超过原色自身的 alpha。
 *
 * @param color 轨道基础色。
 * @param minOpacity 区域透明度下限。
 * @param minAlpha 合成后颜色的最低不透明度。
 * @return 当前区域可用的轨道颜色。
 */
@Composable
fun pageInteractiveTrackColor(
    color: Color = MaterialTheme.colorScheme.surfaceVariant,
    minOpacity: Float = MIN_PROGRESS_TRACK_OPACITY,
    minAlpha: Float = 0f,
): Color {
    val opacity = generalOpacity(LocalGeneralSurfaceKind.current).coerceAtLeast(minOpacity)
    val resolvedAlpha = (color.alpha * opacity).coerceAtLeast(minAlpha.coerceAtMost(color.alpha))
    return nestedSurfaceColor(color, opacity).copy(alpha = resolvedAlpha)
}

/**
 * 交互徽章与数值胶囊的半透明底色：随所在区域透明度平滑过渡，并保留最低有效底色，避免 0% 透明时退化为无边界裸文本。
 *
 * @param color 控件在完全不透明时的原始底色（可包含基础 alpha）。
 * @param opacity 当前所属区域不透明度，默认自动读取页面或弹窗上下文；会话顶栏等独立透明度场景可显式传入。
 * @param minAlpha 最低有效底色 alpha，不会超过原色自身的 alpha。
 * @return 保留最低可见度的徽章底色。
 */
@Composable
fun pageInteractivePillColor(
    color: Color,
    opacity: Float = generalOpacity(LocalGeneralSurfaceKind.current),
    minAlpha: Float = MIN_INTERACTIVE_PILL_ALPHA,
): Color {
    val clampedOpacity = opacity.coerceIn(0f, 1f)
    val effectiveMin = minAlpha.coerceAtMost(color.alpha)
    val resolvedAlpha = (color.alpha * clampedOpacity).coerceAtLeast(effectiveMin)
    return nestedSurfaceColor(color, clampedOpacity).copy(alpha = resolvedAlpha)
}

/**
 * 交互徽章与数值胶囊的细描边：随所属区域透明度衰减，并在完全透明模式下保留柔和轮廓边界。
 *
 * @param color 描边在不透明时的原始颜色。
 * @param width 描边宽度，默认 `0.5.dp`。
 * @param opacity 当前所属区域不透明度，默认自动读取页面或弹窗上下文。
 * @param minAlpha 描边最低有效 alpha，不会超过原色自身的 alpha。
 * @return 适配当前区域透明度的细描边。
 */
@Composable
fun pageInteractivePillBorder(
    color: Color,
    width: Dp = 0.5.dp,
    opacity: Float = generalOpacity(LocalGeneralSurfaceKind.current),
    minAlpha: Float = MIN_INTERACTIVE_PILL_BORDER_ALPHA,
): BorderStroke {
    val clampedOpacity = opacity.coerceIn(0f, 1f)
    val effectiveMin = minAlpha.coerceAtMost(color.alpha)
    val resolvedAlpha = (color.alpha * clampedOpacity).coerceAtLeast(effectiveMin)
    return BorderStroke(width = width, color = color.copy(alpha = resolvedAlpha))
}

/**
 * 进度条与占比条前景随区域透明度柔和过渡，但保留更高的可见度下限，确保加载和占比信号在壁纸上仍清晰可辨。
 *
 * @param color 指示条基础色。
 * @param minOpacity 前景不透明度下限。
 * @return 当前区域的进度前景色。
 */
@Composable
fun pageProgressIndicatorColor(
    color: Color = MaterialTheme.colorScheme.primary,
    minOpacity: Float = MIN_PROGRESS_INDICATOR_OPACITY,
): Color {
    val opacity = generalOpacity(LocalGeneralSurfaceKind.current).coerceAtLeast(minOpacity)
    return color.copy(alpha = color.alpha * opacity)
}

/**
 * 半透明表面上的次级交互文字色：不透明时保持 [onSurfaceVariant] 层级，高透明时平滑抬升至 [onSurface] 以防融入壁纸。
 */
@Composable
internal fun pageTranslucentSecondaryTextColor(opacity: Float): Color {
    val clamped = opacity.coerceIn(0f, 1f)
    if (clamped >= 1f) return MaterialTheme.colorScheme.onSurfaceVariant
    val variantRatio = ((clamped - SECONDARY_TEXT_FULL_CONTRAST_THRESHOLD) /
        (1f - SECONDARY_TEXT_FULL_CONTRAST_THRESHOLD)).coerceIn(0f, 1f)
    return lerp(
        start = MaterialTheme.colorScheme.onSurface,
        stop = MaterialTheme.colorScheme.onSurfaceVariant,
        fraction = variantRatio,
    )
}

/**
 * 读取交互控件所属栏位的不透明度，弹窗优先使用独立控件参数。
 * - 会话及故事编辑页自行绘制底板且未启用通用容器装饰，仍需直接读取页面区域参数，避免高透明下按钮与筛选项保持实色。
 */
@Composable
internal fun controlSurfaceOpacity(
    kind: PageSurfaceKind = LocalGeneralSurfaceKind.current,
): Float = LocalDialogControlOpacity.current
    ?: LocalPageBackground.current?.settings?.surfaceOpacity(kind)
    ?: 1f

/** 交互轨道和输入边框最多衰减 90%，避免内容区完全透明时失去操作边界。 */
@Composable
private fun interactiveSurfaceOpacity(): Float =
    generalOpacity(LocalGeneralSurfaceKind.current).coerceAtLeast(MIN_INTERACTIVE_SURFACE_OPACITY)

/** 交互轨道、开关与边框的最低相对不透明度。 */
internal const val MIN_INTERACTIVE_SURFACE_OPACITY = 0.1f

/** 进度条与占比条背景轨道的最低相对不透明度，确保 0% 透明时轨道轮廓依然清晰。 */
internal const val MIN_PROGRESS_TRACK_OPACITY = 0.16f

/** 交互徽章与数值胶囊的最低有效底色透明度，防止完全透明时退化为裸文本。 */
internal const val MIN_INTERACTIVE_PILL_ALPHA = 0.20f

/** 交互徽章与数值胶囊描边的最低有效透明度，在高透明壁纸上保持清晰轮廓。 */
internal const val MIN_INTERACTIVE_PILL_BORDER_ALPHA = 0.14f

/** 进度条与占比条前景的最低相对不透明度。 */
internal const val MIN_PROGRESS_INDICATOR_OPACITY = 0.45f

/** 背景不透明度低于该阈值时，分段标签等次级交互文字切换为完整主前景色以保证对比度。 */
private const val SECONDARY_TEXT_FULL_CONTRAST_THRESHOLD = 0.35f

/** 嵌套控件复用父底板的模糊，独立控件才需要局部取样。 */
@Composable
private fun Modifier.controlBackground(shape: Shape): Modifier =
    if (LocalGeneralPageSurfaces.current && !LocalPageSurfaceCovered.current)
        pageSurfaceBlur(LocalGeneralSurfaceKind.current, shape) else this

/** Material 的触摸区域大于实际底板，将取样轮廓居中到控件的可见背景。 */
private data class CenteredControlShape(val shape: Shape, val height: Dp, val width: Dp? = null) :
    Shape {
    /** 保持触摸坐标不变，只缩小绘制轮廓。 */
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val bounds = with(density) {
            Size(
                width = width?.toPx()?.coerceAtMost(size.width) ?: size.width,
                height = height.toPx().coerceAtMost(size.height),
            )
        }
        val path = when (val outline = shape.createOutline(bounds, layoutDirection, density)) {
            is Outline.Rectangle -> Path().apply { addRect(outline.rect) }
            is Outline.Rounded -> Path().apply { addRoundRect(outline.roundRect) }
            is Outline.Generic -> Path().apply { addPath(outline.path) }
        }
        path.translate(Offset((size.width - bounds.width) / 2, (size.height - bounds.height) / 2))
        return Outline.Generic(path)
    }
}
