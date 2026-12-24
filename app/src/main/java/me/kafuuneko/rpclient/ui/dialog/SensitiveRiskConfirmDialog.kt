package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.ui.theme.AppTheme

/**
 * 敏感操作风险提示弹窗中的单个正文段落。
 *
 * @property text 展示给用户的风险说明或补充提示。
 * @property highlighted 为 true 时以警示底板和高对比度错误色加粗文字直接高亮显示。
 */
data class SensitiveRiskParagraph(
    val text: String,
    val highlighted: Boolean = false,
)

/**
 * 涉及敏感数据记录或明文导出时的二次确认风险警告对话框。
 *
 * 界面结构与安全设计：
 * - 复用 [AppDialogScaffold] 的危险徽标、半透明窗口适配和可滚动正文区域，确保小屏与大字号下按钮不被遮挡；
 * - 重要风险段落使用警示卡片与错误色加粗文字直接高亮，普通补充说明使用次级文字以形成清晰层次；
 * - 确认按钮默认采用破坏性危险色调并附带触觉反馈，降低用户误触风险。
 *
 * @param onDismissRequest 取消或关闭对话框的回调。
 * @param title 弹窗主标题。
 * @param paragraphs 按展示顺序排列的风险提示段落列表。
 * @param confirmText 确认继续操作的按钮文案。
 * @param onConfirm 用户确认承担风险并继续操作时的回调。
 * @param modifier 弹窗容器修饰符。
 * @param subtitle 标题下方简短的场景说明文案。
 * @param badgeIcon 顶部徽标图标，默认使用安全盾牌图标。
 * @param dismissText 取消按钮文案，默认使用通用取消文案。
 * @param confirmEnabled 确认按钮是否可点击，用于在后台任务忙碌期间防重复提交。
 */
@Composable
fun SensitiveRiskConfirmDialog(
    onDismissRequest: () -> Unit,
    title: String,
    paragraphs: List<SensitiveRiskParagraph>,
    confirmText: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badgeIcon: ImageVector = Icons.Rounded.Security,
    dismissText: String = stringResource(R.string.cancel),
    confirmEnabled: Boolean = true,
) {
    // 复用公共弹窗脚手架，保留可滚动正文区并启用危险确认视觉与触觉提示。
    AppDialogScaffold(
        onDismissRequest = onDismissRequest,
        title = title,
        modifier = modifier,
        badgeIcon = badgeIcon,
        badgeTone = DialogBadgeTone.Danger,
        subtitle = subtitle,
        confirmText = confirmText,
        dismissText = dismissText,
        confirmEnabled = confirmEnabled,
        confirmIsDestructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismissRequest,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            usePlatformDefaultWidth = true,
        ),
        scrollableContent = true,
    ) {
        // 纵向依次展示高亮核心风险与常规补充说明，避免整段堆叠难以辨认重点。
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            paragraphs.forEach { paragraph ->
                if (paragraph.highlighted) {
                    HighlightedRiskParagraphCard(text = paragraph.text)
                } else {
                    Text(
                        text = paragraph.text,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp,
                    )
                }
            }
        }
    }
}

/** 直接高亮核心风险段落的警示卡片，图标置顶以适配多语言长句与大字号。 */
@Composable
private fun HighlightedRiskParagraphCard(text: String) {
    val errorColor = MaterialTheme.colorScheme.error
    // 仅底板响应半透明弹窗缩放，文字与警告图标始终保持不透明错误色以确保高对比度。
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = dialogControlColor(errorColor.copy(alpha = 0.12f)),
        border = BorderStroke(
            width = 1.dp,
            color = errorColor.copy(alpha = 0.36f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                imageVector = Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = errorColor,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp),
            )
            Text(
                text = text,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = errorColor,
                lineHeight = 20.sp,
            )
        }
    }
}

@Preview(
    name = "SensitiveRiskConfirmDialog - Light",
    widthDp = 390,
    heightDp = 844,
    showBackground = true,
)
@Composable
private fun SensitiveRiskConfirmDialogLightPreview() {
    AppTheme(dynamicColor = false) {
        SensitiveRiskConfirmDialog(
            onDismissRequest = {},
            title = "开启调试模式？",
            subtitle = "调试模式仅用于排查网络与模型请求问题。",
            paragraphs = listOf(
                SensitiveRiskParagraph(
                    text = "开启后将以明文记录敏感数据。原始 HTTP 与模型请求日志会包含 API 密钥、认证与自定义请求头、工具与 MCP 凭据、请求地址、私密对话、提示词及完整响应。",
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = "切勿在未脱敏的情况下分享导出日志或截图。排查完成后请及时关闭调试模式并清空日志。",
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = "调试日志仅保存在本机且不会包含在完整备份中；持续记录会增加本地存储占用。",
                    highlighted = false,
                ),
            ),
            confirmText = "确认开启",
            onConfirm = {},
        )
    }
}

@Preview(
    name = "SensitiveRiskConfirmDialog - Dark",
    widthDp = 412,
    heightDp = 892,
    showBackground = true,
)
@Composable
private fun SensitiveRiskConfirmDialogDarkPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        SensitiveRiskConfirmDialog(
            onDismissRequest = {},
            title = "导出未加密备份？",
            subtitle = "即将把应用数据导出为未加密的 ZIP 压缩包。",
            paragraphs = listOf(
                SensitiveRiskParagraph(
                    text = "导出的备份 ZIP 文件完全未加密，将以明文包含模型 API 密钥、自定义请求头、私密对话、故事、角色卡、世界书、偏好设置及附件等敏感数据。",
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = "任何获得此文件的人都可直接读取你的 API 密钥与私密内容。请仅保存在受信任的私密位置，切勿公开上传或分享给他人。",
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = "本机调试请求日志不会被打包进备份归档。",
                    highlighted = false,
                ),
            ),
            confirmText = "确认导出",
            onConfirm = {},
        )
    }
}

@Preview(
    name = "SensitiveRiskConfirmDialog - Small / Large Text",
    widthDp = 320,
    heightDp = 640,
    fontScale = 1.5f,
    showBackground = true,
)
@Composable
private fun SensitiveRiskConfirmDialogSmallPreview() {
    AppTheme(dynamicColor = false) {
        SensitiveRiskConfirmDialog(
            onDismissRequest = {},
            title = "Export Unencrypted Backup?",
            subtitle = "RPClient will export your app data into an unencrypted ZIP archive.",
            paragraphs = listOf(
                SensitiveRiskParagraph(
                    text = "This backup ZIP is not encrypted and stores sensitive data in plain text, including model API keys, custom headers, private conversations, stories, characters, World Books, preferences, and attached files.",
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = "Anyone who obtains this file can directly read your API keys and private content. Save it only in a trusted private location and never upload or share it publicly.",
                    highlighted = true,
                ),
                SensitiveRiskParagraph(
                    text = "Local debug request logs are not included in the backup archive.",
                    highlighted = false,
                ),
            ),
            confirmText = "Continue Export",
            onConfirm = {},
        )
    }
}
