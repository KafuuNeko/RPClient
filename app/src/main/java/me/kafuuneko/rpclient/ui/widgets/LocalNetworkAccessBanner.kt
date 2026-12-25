package me.kafuuneko.rpclient.ui.widgets

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.model.LocalNetworkBannerState
import me.kafuuneko.rpclient.model.ProviderBannerState
import me.kafuuneko.rpclient.ui.theme.AppTheme

/**
 * 渲染顶栏下方的模型状态互斥提示条，统一承载无模型引导与局域网授权引导。
 * @param bannerState 当前页面的互斥顶部提示条状态。
 * @param onOpenProviderSettings 无可用模型时点击提示条的回调。
 * @param onAllowLocalNetwork 点击授权入口的回调，参数为 true 时直接打开系统设置。
 * @param modifier 外部传入的布局修饰符。
 */
@Composable
internal fun ProviderStatusBanner(
    bannerState: ProviderBannerState,
    onOpenProviderSettings: () -> Unit,
    onAllowLocalNetwork: (openSettings: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // 无可用模型时优先引导配置，已有局域网模型时提供授权入口。
    when (bannerState) {
        ProviderBannerState.None -> Unit
        ProviderBannerState.NoProvider -> NoProviderBanner(
            onClick = onOpenProviderSettings,
            modifier = modifier,
        )

        is ProviderBannerState.LocalNetworkPermission -> LocalNetworkTopBanner(
            openSettings = bannerState.openSettings,
            onClick = { onAllowLocalNetwork(bannerState.openSettings) },
            onOpenSettings = { onAllowLocalNetwork(true) },
            modifier = modifier,
        )
    }
}

/**
 * 卡片样式的局域网访问授权提示条，供模型配置列表与编辑表单复用。
 * @param bannerState 已确认可见的局域网授权横幅状态。
 * @param onClick 用户点击授权提示条后的回调。
 * @param modifier 外部传入的布局修饰符。
 * @param accessLabelRes 直接申请权限时按模型或工具页面区分入口文案。
 * @param onOpenSettings 可选的系统设置入口，供没有本机拒绝记录时手动授权。
 */
@Composable
internal fun LocalNetworkAccessBanner(
    bannerState: LocalNetworkBannerState.Visible,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSettings: (() -> Unit)? = null,
    @StringRes accessLabelRes: Int = R.string.provider_lan_allow,
) {
    // 统一收敛在单张圆角卡片内，保证壁纸与半透明主题下主操作和兜底入口共用一致的底板。
    val shape = RoundedCornerShape(10.dp)
    AppSurface(
        shape = shape,
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.40f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.25f),
        ),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 主区域承载授权引导点击；无兜底入口时占满整张卡片。
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Dns,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = stringResource(if (bannerState.openSettings) R.string.provider_lan_open_settings else accessLabelRes),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
                    modifier = Modifier.size(16.dp),
                )
            }
            // 旧安装升级或授权历史缺失时，在卡片右侧保留紧凑的直达系统设置入口。
            if (!bannerState.openSettings && onOpenSettings != null) {
                LocalNetworkSettingsShortcut(
                    color = MaterialTheme.colorScheme.primary,
                    onClick = onOpenSettings,
                )
            }
        }
    }
}

/** 顶栏下方的通栏局域网授权提示条，样式与 [NoProviderBanner] 保持一致。 */
@Composable
private fun LocalNetworkTopBanner(
    openSettings: Boolean,
    onClick: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // 使用主色容器区分于阻断性的无模型错误提示，不干扰仍可走 VPN 的场景。
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.88f),
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .windowInsetsPadding(insets = WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clickable(role = Role.Button, onClick = onClick)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Dns,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                // 与无模型提示条保持一致的单行跑马灯高度，防止长译文拉高顶栏区域。
                RpMarqueeText(
                    text = stringResource(id = localNetworkBannerLabelResId(openSettings)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f),
                )
            }
            // 系统可能直接拒绝弹窗请求，此时用户仍能进入设置页授权。
            if (!openSettings) {
                LocalNetworkSettingsShortcut(
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    onClick = onOpenSettings,
                )
            }
        }
    }
}

/** 为局域网授权横幅提供独立于主操作的系统设置入口。 */
@Composable
private fun LocalNetworkSettingsShortcut(color: Color, onClick: () -> Unit) {
    // 分隔提示条的主操作和系统设置入口，避免将缺省授权动作误解为直接跳转。
    Box(
        modifier = Modifier
            .width(0.5.dp)
            .height(18.dp)
            .background(color.copy(alpha = 0.22f)),
    )
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.Settings,
            contentDescription = stringResource(R.string.provider_lan_open_settings),
            tint = color.copy(alpha = 0.85f),
            modifier = Modifier.size(16.dp),
        )
    }
}

/** 根据授权方式切换直接弹窗或跳转应用设置的引导文案。 */
private fun localNetworkBannerLabelResId(openSettings: Boolean): Int =
    if (openSettings) R.string.provider_lan_open_settings else R.string.provider_lan_allow

@Preview(name = "LocalNetworkAccessBanner - With Settings Shortcut", showBackground = true)
@Composable
private fun LocalNetworkAccessBannerWithSettingsPreview() {
    AppTheme(dynamicColor = false) {
        LocalNetworkAccessBanner(
            bannerState = LocalNetworkBannerState.Visible(openSettings = false),
            onClick = {},
            onOpenSettings = {},
            modifier = Modifier.padding(12.dp),
        )
    }
}

@Preview(name = "LocalNetworkAccessBanner - Settings Required", showBackground = true)
@Composable
private fun LocalNetworkAccessBannerSettingsRequiredPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        LocalNetworkAccessBanner(
            bannerState = LocalNetworkBannerState.Visible(openSettings = true),
            onClick = {},
            modifier = Modifier.padding(12.dp),
        )
    }
}
