package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.theme.ProviderAvailableColor
import me.kafuuneko.rpclient.ui.theme.ProviderDisabledColor
import me.kafuuneko.rpclient.ui.theme.ProviderPendingColor

/**
 * 供应商类型图标徽章，供模型列表、设置首页快切卡与模型选择弹窗统一复用。
 *
 * @param providerType 模型供应商类型
 * @param isEnabled 是否启用，禁用时自动降低图标与底色饱和度
 * @param size 徽章边长，圆角与内嵌图标按比例缩放
 * @param contentDescription 无障碍描述，纯装饰场景传 null
 */
@Composable
fun ProviderBrandBadge(
    providerType: LLMProviderType,
    isEnabled: Boolean = true,
    size: Dp = 42.dp,
    contentDescription: String? = null,
) {
    // 按供应商类型映射固定品牌色与图标，保持跨页面视觉一致。
    val (brandColor, brandIcon) = when (providerType) {
        LLMProviderType.ChatGPT -> Color(0xFF10A37F) to Icons.Rounded.SmartToy
        LLMProviderType.Gemini -> Color(0xFF4E82EE) to Icons.Rounded.AutoAwesome
        LLMProviderType.Claude -> Color(0xFFD97706) to Icons.Rounded.Psychology
        LLMProviderType.DeepSeek -> Color(0xFF0066FF) to Icons.Rounded.Memory
        LLMProviderType.Grok -> Color(0xFF475569) to Icons.Rounded.Bolt
        LLMProviderType.OpenRouter -> Color(0xFF7C3AED) to Icons.Rounded.Hub
        LLMProviderType.Custom -> MaterialTheme.colorScheme.primary to Icons.Rounded.Dns
    }
    val activeColor = if (isEnabled) brandColor else brandColor.copy(alpha = 0.40f)
    val cornerRadius = (size.value * 13f / 42f).dp
    val iconSize = (size.value * 22f / 42f).dp

    AppSurface(
        modifier = Modifier.size(size),
        shape = RoundedCornerShape(cornerRadius),
        color = activeColor.copy(alpha = if (isEnabled) 0.14f else 0.08f),
        border = BorderStroke(
            width = 0.5.dp,
            color = activeColor.copy(alpha = if (isEnabled) 0.28f else 0.15f),
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = brandIcon,
                contentDescription = contentDescription,
                tint = activeColor,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * 展示模型配置可用性的胶囊状态标签（可用 / 待配置 / 未启用）。
 *
 * @param isEnabled 模型配置是否已启用
 * @param isConfigured 模型配置必填参数是否完整
 */
@Composable
fun ProviderStatusBadge(
    isEnabled: Boolean,
    isConfigured: Boolean,
) {
    // 禁用优先级高于待配置，避免已停用模型误提示配置缺失。
    val dotColor = when {
        !isEnabled -> ProviderDisabledColor
        !isConfigured -> ProviderPendingColor
        else -> ProviderAvailableColor
    }
    val statusText = when {
        !isEnabled -> stringResource(R.string.not_enabled)
        !isConfigured -> stringResource(R.string.pending_config)
        else -> stringResource(R.string.available)
    }

    AppSurface(
        shape = RoundedCornerShape(8.dp),
        color = dotColor.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 0.5.dp,
            color = dotColor.copy(alpha = 0.28f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(color = dotColor, shape = CircleShape),
            )
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = dotColor,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun ProviderBadgesPreview() {
    AppTheme(dynamicColor = false) {
        Row(
            modifier = Modifier.padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProviderBrandBadge(providerType = LLMProviderType.Gemini, isEnabled = true)
            ProviderBrandBadge(providerType = LLMProviderType.Claude, isEnabled = false)
            ProviderStatusBadge(isEnabled = true, isConfigured = true)
            ProviderStatusBadge(isEnabled = true, isConfigured = false)
        }
    }
}
