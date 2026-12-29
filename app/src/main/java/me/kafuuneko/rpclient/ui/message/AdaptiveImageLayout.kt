package me.kafuuneko.rpclient.ui.message

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.libs.media.MessageImageSize

/** 单张图片在气泡中计算得出的渲染尺寸及裁切行为描述。 */
internal data class AdaptiveSingleImageLayout(
    /** 最终展示容器宽度。 */
    val width: Dp,
    /** 最终展示容器高度。 */
    val height: Dp,
    /** 是否因纵横比超过下限而在竖直方向发生裁切（裁切时采用顶部对齐以保留人像头部与长图标题）。 */
    val isVerticallyCropped: Boolean,
    /** 是否属于显著超长竖图，需要叠加「长图」角标提示用户点击查看全图。 */
    val isLongPortrait: Boolean,
)

/**
 * 聊天消息附件与 Markdown 图片共用的自适应尺寸计算器。
 *
 * - 常规比例（9:16 至 ~21:9）按原图比例完整展示，避免竖图被横框硬裁切；
 * - 超长竖图钳制至最小纵横比并切换为顶部对齐裁切，保留人物头部与截图首屏；
 * - 限制最大高度与最小边长，防止单图霸屏或过小难以点击。
 */
internal object AdaptiveImageLayout {
    /** 单图允许展示的最小宽高比（9:16），更修长的竖图按顶部裁切展示。 */
    const val MIN_SINGLE_ASPECT_RATIO = 0.5625f

    /** 单图允许展示的最大宽高比（约 21:9），超宽全景图按居中裁切展示。 */
    const val MAX_SINGLE_ASPECT_RATIO = 2.2f

    /** 原始宽高比低于此阈值（如 9:20 手机截图、1:3 长图）时展示「长图」提示角标。 */
    const val LONG_PORTRAIT_BADGE_THRESHOLD = 0.50f

    /** 多图网格中判定为竖图并优先使用顶部对齐裁切的宽高比阈值。 */
    const val PORTRAIT_TOP_ALIGN_THRESHOLD = 0.78f

    /** 单张图片在消息气泡内的最大展示高度。 */
    val SINGLE_MAX_HEIGHT = 300.dp

    /** 接近 1:1 的方图在单图展示时的单边软上限，避免方图在气泡内显得过大。 */
    val SINGLE_SQUARE_MAX_SIZE = 248.dp

    /** 单图容器最小宽/高，确保点击热区与编辑态右上角关闭按钮有充足空间。 */
    val SINGLE_MIN_WIDTH = 128.dp
    val SINGLE_MIN_HEIGHT = 104.dp

    /** 未知尺寸占位框默认宽度与高度（4:3 舒适比例）。 */
    val PLACEHOLDER_WIDTH = 216.dp
    val PLACEHOLDER_HEIGHT = 162.dp

    /**
     * 表格行内图片按自然尺寸排版，每个图像像素对应一个 dp，超过列宽或单图高度上限才等比缩小。
     * @param size 解码后的有效尺寸。
     * @param maxWidth 扣除单元格水平内边距后的最大宽度。
     * @return 行内占位尺寸，极端比例的短边至少保留一个 dp。
     */
    fun tableImageSize(size: MessageImageSize, maxWidth: Dp): DpSize {
        val scale = minOf(
            maxWidth / size.width,
            SINGLE_MAX_HEIGHT / size.height,
            1.dp,
        )
        return DpSize(
            width = (scale * size.width).coerceAtLeast(1.dp),
            height = (scale * size.height).coerceAtLeast(1.dp),
        )
    }

    /**
     * 根据原始图片尺寸与气泡可用最大宽/高，计算单图的展示布局参数。
     *
     * @param size 已校正 EXIF 方向的原始像素尺寸；尚未加载时为 null。
     * @param maxWidth 当前容器允许的最大宽度。
     * @param maxHeight 当前容器允许的最大高度。
     * @return 计算完成后的单图展示尺寸及裁切标记。
     */
    fun calculateSingle(
        size: MessageImageSize?,
        maxWidth: Dp,
        maxHeight: Dp = SINGLE_MAX_HEIGHT,
    ): AdaptiveSingleImageLayout {
        val safeMaxWidth = maxWidth.coerceAtLeast(SINGLE_MIN_WIDTH)
        val safeMaxHeight = maxHeight.coerceAtLeast(SINGLE_MIN_HEIGHT)
        // 尺寸尚未知时回退到均衡的 4:3 占位尺寸，避免初始为空高度导致剧烈跳动。
        if (size == null || size.width <= 0 || size.height <= 0) {
            return AdaptiveSingleImageLayout(
                width = minOf(PLACEHOLDER_WIDTH, safeMaxWidth),
                height = minOf(PLACEHOLDER_HEIGHT, safeMaxHeight),
                isVerticallyCropped = false,
                isLongPortrait = false,
            )
        }
        val naturalRatio = size.aspectRatio
        val displayRatio = naturalRatio.coerceIn(
            minimumValue = MIN_SINGLE_ASPECT_RATIO,
            maximumValue = MAX_SINGLE_ASPECT_RATIO,
        )
        // 近似方形的图片收窄至精致单边上限，避免 1:1 图片占满气泡高度显得臃肿。
        val isNearSquare = displayRatio in 0.85f..1.15f
        val effectiveMaxWidth = if (isNearSquare) {
            minOf(safeMaxWidth, SINGLE_SQUARE_MAX_SIZE)
        } else {
            safeMaxWidth
        }
        val effectiveMaxHeight = if (isNearSquare) {
            minOf(safeMaxHeight, SINGLE_SQUARE_MAX_SIZE)
        } else {
            safeMaxHeight
        }
        // 在包围框内按显示宽高比完整适配，再施加最小边长下限。
        val widthByHeight = effectiveMaxHeight * displayRatio
        var width: Dp
        var height: Dp
        if (widthByHeight <= effectiveMaxWidth) {
            width = widthByHeight
            height = effectiveMaxHeight
        } else {
            width = effectiveMaxWidth
            height = effectiveMaxWidth / displayRatio
        }
        if (width < SINGLE_MIN_WIDTH) {
            width = SINGLE_MIN_WIDTH
            height = (width / displayRatio).coerceAtMost(safeMaxHeight)
        }
        if (height < SINGLE_MIN_HEIGHT) {
            height = SINGLE_MIN_HEIGHT
            width = (height * displayRatio).coerceAtMost(safeMaxWidth)
        }
        return AdaptiveSingleImageLayout(
            width = width,
            height = height,
            isVerticallyCropped = naturalRatio < MIN_SINGLE_ASPECT_RATIO,
            isLongPortrait = naturalRatio < LONG_PORTRAIT_BADGE_THRESHOLD,
        )
    }

    /**
     * 根据原始宽高判断该图片在方格或裁剪展示中是否应优先顶部对齐。
     *
     * @param size 图片原始尺寸。
     * @return 竖图返回 true，避免居中裁切丢失人物头部或截图顶部内容。
     */
    fun shouldAlignTopInTile(size: MessageImageSize?): Boolean {
        if (size == null || size.width <= 0 || size.height <= 0) return false
        return size.aspectRatio < PORTRAIT_TOP_ALIGN_THRESHOLD
    }
}
