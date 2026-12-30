package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.libs.core.ActivityPreview

/**
 * 项目统一顶部栏，按需显示返回按钮、主副标题与右侧操作区。
 *
 * @param modifier 顶栏外层修饰符
 * @param title 顶栏主标题
 * @param subtitle 可选副标题，用于标注当前归属范围或上下文名称
 * @param height 单行模式顶栏高度，携带副标题时自动提供充足双行高度
 * @param backIconPainter 返回图标绘制器
 * @param onBack 点击返回图标的回调
 * @param containerColor 顶栏底板基础颜色
 * @param backEnabled 是否允许点击返回按钮
 * @param actions 右侧操作按钮槽位
 */
@Composable
fun AppTopBar(
    modifier: Modifier = Modifier,
    title: String,
    subtitle: String? = null,
    height: Dp = 50.dp,
    backIconPainter: Painter = painterResource(R.drawable.ic_back),
    onBack: () -> Unit = {},
    containerColor: Color = MaterialTheme.colorScheme.background,
    backEnabled: Boolean = true,
    actions: @Composable () -> Unit = {},
) {
    val hasSubtitle = !subtitle.isNullOrBlank()
    val topBarOpacity = generalOpacity(PageSurfaceKind.TopBar)
    // 容器颜色由页面指定，前景与触摸区域保持不变。
    AppSurface(
        kind = PageSurfaceKind.TopBar,
        modifier = modifier
            .fillMaxWidth(),
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onBackground,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .windowInsetsPadding(insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = 10.dp)
                .then(
                    if (hasSubtitle) {
                        Modifier
                            .heightIn(min = height.coerceAtLeast(54.dp))
                            .padding(vertical = 4.dp)
                    } else {
                        Modifier.height(height)
                    },
                ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                modifier = Modifier
                    .size(32.dp)
                    .clickable(enabled = backEnabled, onClick = onBack)
                    .padding(4.dp),
                painter = backIconPainter,
                contentDescription = stringResource(R.string.back),
                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = if (backEnabled) 1f else 0.38f),
            )

            Spacer(modifier = Modifier.width(10.dp))

            // 有副标题时以紧凑双行呈现上下文，保证滚动列表时仍明确当前归属对象。
            if (hasSubtitle) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        maxLines = 1,
                        style = MaterialTheme.typography.labelSmall,
                        color = pageTranslucentSecondaryTextColor(topBarOpacity).copy(alpha = 0.82f),
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    modifier = Modifier.weight(1f),
                    text = title,
                    maxLines = 1,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            actions()
        }
    }
}

@Preview(heightDp = 50)
@Composable
private fun TitleBarDarkPreview() {
    ActivityPreview(darkTheme = true) {
        AppTopBar(title = "Test")
    }
}

@Preview(heightDp = 50)
@Composable
private fun TitleBarLightPreview() {
    ActivityPreview(darkTheme = false) {
        AppTopBar(title = "Test")
    }
}
