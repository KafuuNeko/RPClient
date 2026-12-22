package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.ui.theme.AppTheme

private const val DEFAULT_MARQUEE_ITERATIONS = Int.MAX_VALUE
private const val DEFAULT_MARQUEE_INITIAL_DELAY_MILLIS = 1_200
private const val DEFAULT_MARQUEE_REPEAT_DELAY_MILLIS = 1_500
private val DEFAULT_MARQUEE_VELOCITY = 30.dp

/**
 * 统一参数的单行跑马灯文本组件。
 *
 * 参数与 Material 3 [Text] 的常用排版能力保持一致，固定单行不换行并在文本超出可用宽度时自动横向滚动，
 * 需要单行跑马灯效果时可直接替换 [Text] 使用。
 *
 * - 外部 [modifier] 先于 [basicMarquee] 生效，以保留调用方的宽度权重、内边距与点击区域。
 * - 默认持续循环滚动，并在首次启动与每轮重复之间保留统一停顿，兼顾阅读起点与视觉节奏。
 *
 * @param text 要展示的文本内容
 * @param modifier 文本容器的布局修饰符
 * @param color 文本颜色；默认沿用主题或样式颜色
 * @param fontSize 字号
 * @param fontStyle 字体样式
 * @param fontWeight 字重
 * @param fontFamily 字体族
 * @param letterSpacing 字间距
 * @param textDecoration 文本装饰线
 * @param textAlign 文本对齐方式
 * @param lineHeight 行高
 * @param onTextLayout 文本布局计算完成回调
 * @param style 文本排版样式
 * @param iterations 跑马灯循环次数，默认无限循环
 * @param initialDelayMillis 首次开始滚动前的延迟时长（毫秒）
 * @param repeatDelayMillis 每轮滚动结束后重新开始的间隔时长（毫秒）
 * @param velocity 跑马灯滚动速度（每秒移动的 Dp 距离）
 */
@Composable
fun RpMarqueeText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = LocalTextStyle.current,
    iterations: Int = DEFAULT_MARQUEE_ITERATIONS,
    initialDelayMillis: Int = DEFAULT_MARQUEE_INITIAL_DELAY_MILLIS,
    repeatDelayMillis: Int = DEFAULT_MARQUEE_REPEAT_DELAY_MILLIS,
    velocity: Dp = DEFAULT_MARQUEE_VELOCITY,
) {
    // 在外部修饰符之后附加跑马灯，确保宽度约束与内边距先生效，再于单行视口内横向滚动。
    Text(
        text = text,
        modifier = modifier.basicMarquee(
            iterations = iterations,
            initialDelayMillis = initialDelayMillis,
            repeatDelayMillis = repeatDelayMillis,
            velocity = velocity,
        ),
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        softWrap = false,
        maxLines = 1,
        onTextLayout = onTextLayout,
        style = style,
    )
}

@Preview(name = "Marquee text", showBackground = true, widthDp = 220)
@Composable
private fun RpMarqueeTextPreview() {
    // 用超出单行宽度的文本检查滚动和裁剪效果。
    AppTheme(dynamicColor = false) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            RpMarqueeText(
                text = "Short title",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            RpMarqueeText(
                text = "A very long single-line setting description that scrolls automatically",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
