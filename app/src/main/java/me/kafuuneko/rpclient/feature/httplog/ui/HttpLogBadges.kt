package me.kafuuneko.rpclient.feature.httplog.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ElectricBolt
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.httplog.model.formatDurationSecondsValue
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentEmeraldColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentRedColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.TokenUsageLatencyColor
import me.kafuuneko.rpclient.ui.widgets.LocalGeneralSurfaceKind
import me.kafuuneko.rpclient.ui.widgets.generalOpacity
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillBorder
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillColor

/**
 * 展示 HTTP 请求方法的语义色彩胶囊，适配自定义壁纸高透明模式。
 *
 * @param method HTTP 请求方法名（如 GET、POST、DELETE）。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun HttpMethodBadge(
    method: String,
    modifier: Modifier = Modifier,
) {
    val normalized = method.uppercase(Locale.US)
    val accent = when (normalized) {
        "GET", "HEAD", "OPTIONS" -> AccentSkyColor
        "POST" -> AccentIndigoColor
        "PUT", "PATCH" -> AccentAmberColor
        "DELETE" -> AccentRedColor
        else -> MaterialTheme.colorScheme.primary
    }
    val opacity = generalOpacity(LocalGeneralSurfaceKind.current)
    // 保留最低底色与细描边，避免完全透明壁纸下方法徽章退化为无边界文字。
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(7.dp),
        color = pageInteractivePillColor(color = accent.copy(alpha = 0.14f), opacity = opacity),
        border = pageInteractivePillBorder(color = accent.copy(alpha = 0.30f), opacity = opacity),
    ) {
        Text(
            text = normalized,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.3.sp,
            color = accent,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 展示 HTTP 响应状态码或异常/进行中状态的语义胶囊。
 * - 成功（2xx）为翠绿，重定向（3xx）与进行中为天蓝，客户端错误（4xx）为琥珀，服务端错误与网络异常为红。
 * - 流式请求先收到 200 后中断时保留状态码并附带错误图标，避免掩盖中断事实。
 *
 * @param status HTTP 状态码，尚未收到响应或连接前失败时为 null。
 * @param failed 是否发生网络异常、取消或提前中断。
 * @param statusMessage 可选的响应原因短语（如 OK），仅在详情总览展示。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun HttpStatusBadge(
    status: Int?,
    failed: Boolean,
    statusMessage: String? = null,
    modifier: Modifier = Modifier,
) {
    val accent = resolveStatusAccentColor(status = status, failed = failed)
    val label = when {
        status != null && !statusMessage.isNullOrBlank() -> "$status $statusMessage"
        status != null -> status.toString()
        failed -> stringResource(R.string.error)
        else -> stringResource(R.string.http_log_pending)
    }
    val showErrorIcon = failed || (status != null && status >= 500)
    val opacity = generalOpacity(LocalGeneralSurfaceKind.current)
    // 状态徽章作为列表核心分诊锚点，在透明主题下保持柔和底色与清晰轮廓。
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = pageInteractivePillColor(color = accent.copy(alpha = 0.13f), opacity = opacity),
        border = pageInteractivePillBorder(color = accent.copy(alpha = 0.28f), opacity = opacity),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (showErrorIcon) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(12.dp),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(color = accent, shape = CircleShape),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = if (status != null) FontFamily.Monospace else FontFamily.Default,
                fontWeight = FontWeight.SemiBold,
                color = accent,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * 展示轻量技术元信息胶囊（如协议版本、Content-Type、压缩编码、Base64 标记或页码）。
 *
 * @param text 胶囊展示文本。
 * @param accentColor 可选强调色；为空时使用中性次级表面配色。
 * @param monospace 是否采用等宽字体展示。
 * @param modifier 外部布局修饰符。
 */
@Composable
internal fun HttpMetaPill(
    text: String,
    accentColor: Color? = null,
    monospace: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val opacity = generalOpacity(LocalGeneralSurfaceKind.current)
    // 跟随页面透明度并保留最低有效底色与轮廓，保证高透明壁纸下清晰可读。
    val containerBase = accentColor?.copy(alpha = 0.13f)
        ?: MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    val borderBase = accentColor?.copy(alpha = 0.28f)
        ?: MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.26f)
    val contentColor = accentColor ?: MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = pageInteractivePillColor(color = containerBase, opacity = opacity),
        border = pageInteractivePillBorder(color = borderBase, opacity = opacity),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = if (monospace) FontFamily.Monospace else FontFamily.Default,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 展示请求耗时或进行中状态，统一复用统计页的闪电图标与延迟语义色。
 *
 * @param durationMillis 请求耗时（毫秒），进行中或未完成时为 null。
 * @param failed 是否已经失败；失败且无耗时时不展示进行中文案。
 */
@Composable
internal fun HttpDurationLabel(
    durationMillis: Long?,
    failed: Boolean,
) {
    // 达到 1 秒及以上自动转为秒级展示，避免长流式请求毫秒数过长影响扫读。
    if (durationMillis != null) {
        val durationText = if (durationMillis >= 1_000L) {
            stringResource(
                R.string.http_log_duration_seconds,
                formatDurationSecondsValue(durationMillis),
            )
        } else {
            stringResource(R.string.token_usage_duration, durationMillis)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ElectricBolt,
                contentDescription = null,
                tint = TokenUsageLatencyColor,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = durationText,
                style = MaterialTheme.typography.labelSmall,
                color = TokenUsageLatencyColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
        return
    }
    if (!failed) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Schedule,
                contentDescription = null,
                tint = AccentSkyColor,
                modifier = Modifier.size(13.dp),
            )
            Text(
                text = stringResource(R.string.http_log_pending),
                style = MaterialTheme.typography.labelSmall,
                color = AccentSkyColor,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** 按 HTTP 状态码区间与失败标记映射统一语义色。 */
internal fun resolveStatusAccentColor(status: Int?, failed: Boolean): Color {
    return when {
        failed -> AccentRedColor
        status == null -> AccentSkyColor
        status in 200..299 -> AccentEmeraldColor
        status in 400..499 -> AccentAmberColor
        status >= 500 -> AccentRedColor
        else -> AccentSkyColor
    }
}
