package me.kafuuneko.rpclient.feature.imagesend.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.imagesend.model.ImageSendField
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageCaptionDialog
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageCaptionSettingsState
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiIntent
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiState
import me.kafuuneko.rpclient.libs.llm.model.LLMProviderType
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.AppDialogScaffold
import me.kafuuneko.rpclient.ui.dialog.DialogBadgeTone
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialog
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialogItem
import me.kafuuneko.rpclient.ui.theme.AccentAmberColor
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSectionHeader
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsTile
import me.kafuuneko.rpclient.ui.widgets.SettingsDetailScaffold
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground

/**
 * 图片发送高级设置页 Compose 主入口。
 *
 * @param uiState 当前模式、自定义输入草稿及图片描述配置状态树。
 * @param emit 将交互意图发送至 ViewModel。
 */
@Composable
fun ImageSendLayout(
    uiState: ImageSendUiState,
    emit: ImageSendUiIntent.() -> Unit,
) {
    // 只有正常页面接管返回，退出过渡继续渲染上一帧。
    BackHandler(enabled = uiState is ImageSendUiState.Normal) {
        ImageSendUiIntent.Back.emit()
    }
    when (uiState) {
        ImageSendUiState.None -> Unit
        is ImageSendUiState.Finished -> ImageSendLayout(
            uiState = uiState.previous,
            emit = {},
        )

        is ImageSendUiState.Normal -> {
            SettingsDetailScaffold(
                title = stringResource(R.string.image_send_title),
                onBack = { ImageSendUiIntent.Back.emit() },
                actions = {
                    IconButton(
                        enabled = !uiState.captions.clearing,
                        onClick = {
                            ImageSendUiIntent.ShowCaptionDialog(ImageCaptionDialog.Help).emit()
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.HelpOutline,
                            contentDescription = stringResource(R.string.image_send_help_title),
                        )
                    }
                },
            ) {
                item(key = "image_send_mode_header") {
                    RpSectionHeader(title = stringResource(R.string.image_send_mode_section))
                }
                item(key = "image_send_panel") {
                    ImageSendPanel(
                        state = uiState,
                        emit = emit,
                    )
                }
                item(key = "image_captions_header") {
                    RpSectionHeader(title = stringResource(R.string.image_caption_title))
                }
                item(key = "image_captions") {
                    CaptionOptions(
                        state = uiState.captions,
                        emit = emit,
                    )
                }
            }
            DialogSwitch(
                state = uiState.captions,
                emit = emit,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ImageSendPanel(
    state: ImageSendUiState.Normal,
    emit: ImageSendUiIntent.() -> Unit,
) {
    // 窄屏与较长译文允许选项芯片自动换行，详细规则统一收拢至顶部帮助说明弹窗。
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ImageSendMode.entries.forEach { mode ->
                    PageFilterChip(
                        selected = state.mode == mode,
                        onClick = { ImageSendUiIntent.SelectMode(mode).emit() },
                        label = { Text(text = stringResource(mode.titleRes())) },
                        shape = RoundedCornerShape(10.dp),
                    )
                }
            }
            if (state.mode == ImageSendMode.Custom) {
                ImageSendLimits(
                    state = state,
                    emit = emit,
                )
            }
        }
    }
}

/** 自定义字段纵向排列，校验错误留在面板内并保留用户输入以便修正。 */
@Composable
private fun ImageSendLimits(
    state: ImageSendUiState.Normal,
    emit: ImageSendUiIntent.() -> Unit,
) {
    // 参数仅在点击保存并通过校验后生效，输入过程不影响正在发送的请求。
    ImageLimitField(
        value = state.maxFileKiB,
        label = R.string.image_send_max_file,
        onChange = { value -> ImageSendUiIntent.ChangeLimit(ImageSendField.FileKiB, value).emit() },
    )
    ImageLimitField(
        value = state.maxWidth,
        label = R.string.image_send_max_width,
        onChange = { value -> ImageSendUiIntent.ChangeLimit(ImageSendField.Width, value).emit() },
    )
    ImageLimitField(
        value = state.maxHeight,
        label = R.string.image_send_max_height,
        onChange = { value -> ImageSendUiIntent.ChangeLimit(ImageSendField.Height, value).emit() },
    )
    state.errorResId?.let { errorResId ->
        Text(
            text = stringResource(errorResId),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
    PageButton(
        onClick = { ImageSendUiIntent.SaveLimits.emit() },
        enabled = state.hasChanges,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(text = stringResource(R.string.save))
    }
}

/** 数字键盘仅提供输入便利，具体合法性由 ViewModel 统一校验。 */
@Composable
private fun ImageLimitField(
    value: String,
    @StringRes label: Int,
    onChange: (String) -> Unit,
) {
    // 保留未完成的数字输入，让用户能在原位置修正。
    val shape = RoundedCornerShape(12.dp)
    PageOutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(text = stringResource(label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        shape = shape,
        modifier = Modifier
            .fillMaxWidth()
            .generalContentBackground(
                shape = shape,
                hasLabel = true,
            ),
    )
}

@StringRes
private fun ImageSendMode.titleRes(): Int = when (this) {
    ImageSendMode.Auto -> R.string.image_send_auto
    ImageSendMode.Original -> R.string.image_send_original
    ImageSendMode.Custom -> R.string.image_send_custom
}

@Composable
private fun CaptionOptions(
    state: ImageCaptionSettingsState,
    emit: ImageSendUiIntent.() -> Unit,
) {
    val globalLabel = stringResource(R.string.follow_global_model)
    val selected = state.selected
    val selectedLabel = selected?.let { provider -> formatProviderSummary(provider) }
    val subtitle = when {
        selectedLabel == null && state.selectedProviderId == 0L -> globalLabel
        selectedLabel == null -> stringResource(R.string.disabled)
        state.selectedProviderId == 0L -> "$globalLabel · $selectedLabel"
        else -> selectedLabel
    }
    // 允许关闭期间预先选好目标，启用后不会先把图片交给其他模型。
    RpSettingsGroup {
        RpSettingsSwitchTile(
            title = stringResource(R.string.image_caption_title),
            checked = state.enabled,
            onCheckedChange = { enabled -> ImageSendUiIntent.ToggleCaptions(enabled).emit() },
            icon = Icons.Rounded.Image,
            iconColor = AccentSkyColor,
            iconContainerColor = AccentSkyColor.copy(alpha = 0.14f),
        )
        RpSettingsDivider()
        RpSettingsTile(
            title = stringResource(R.string.image_caption_model),
            subtitle = subtitle,
            icon = Icons.Rounded.Dns,
            iconColor = AccentIndigoColor,
            iconContainerColor = AccentIndigoColor.copy(alpha = 0.14f),
            onClick = { ImageSendUiIntent.ShowCaptionDialog(ImageCaptionDialog.Provider).emit() },
            trailing = { ImageSendChevron() },
        )
        RpSettingsDivider()
        RpSettingsTile(
            title = stringResource(R.string.image_caption_clear),
            icon = Icons.Rounded.CleaningServices,
            iconColor = AccentAmberColor,
            iconContainerColor = AccentAmberColor.copy(alpha = 0.14f),
            onClick = { ImageSendUiIntent.ShowCaptionDialog(ImageCaptionDialog.Clear).emit() },
            trailing = { ImageSendChevron() },
        )
    }
}

@Composable
private fun DialogSwitch(
    state: ImageCaptionSettingsState,
    emit: ImageSendUiIntent.() -> Unit,
) {
    val dismiss = { ImageSendUiIntent.ShowCaptionDialog(null).emit() }
    val globalSummary = state.globalProvider?.let { provider -> formatProviderSummary(provider) }
    when (state.dialog) {
        null -> Unit
        ImageCaptionDialog.Help -> ImageSendHelpDialog(onDismiss = dismiss)
        ImageCaptionDialog.Provider -> ProviderPickerDialog(
            onDismissRequest = dismiss,
            title = stringResource(R.string.image_caption_model),
            providers = state.providers,
            selectedProviderId = state.selectedProviderId,
            onSelect = { providerId -> ImageSendUiIntent.SelectCaptionProvider(providerId).emit() },
            followGlobalSubtitle = globalSummary,
            onSelectFollowGlobal = { ImageSendUiIntent.SelectCaptionProvider(0L).emit() },
        )
        // 缓存清理保留消息中已经采用的文字。
        ImageCaptionDialog.Clear -> AppConfirmDialog(
            onDismissRequest = dismiss,
            title = stringResource(R.string.image_caption_clear),
            message = stringResource(R.string.image_caption_clear_hint),
            badgeIcon = Icons.Rounded.CleaningServices,
            isConfirmLoading = state.clearing,
            onConfirm = { ImageSendUiIntent.ClearCaptionCache.emit() },
        )
    }
}

/** 展示图片压缩发送模式与图片描述规则的统一帮助说明弹窗，风格对齐世界书设置帮助弹窗。 */
@Composable
private fun ImageSendHelpDialog(onDismiss: () -> Unit) {
    AppDialogScaffold(
        onDismissRequest = onDismiss,
        title = stringResource(R.string.image_send_help_title),
        badgeIcon = Icons.AutoMirrored.Rounded.HelpOutline,
        badgeTone = DialogBadgeTone.Primary,
        compactHeader = true,
        scrollableContent = true,
        confirmText = stringResource(R.string.close),
        dismissText = null,
        onConfirm = onDismiss,
        onDismiss = null,
    ) {
        // 按页面分区纵向说明发送模式与图片描述行为，避免设置页正文堆砌长段文字。
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ImageSendHelpSectionCard(title = stringResource(R.string.image_send_mode_section)) {
                ImageSendHelpEntry(
                    title = stringResource(R.string.image_send_auto),
                    description = stringResource(R.string.image_send_auto_description),
                )
                ImageSendHelpEntry(
                    title = stringResource(R.string.image_send_original),
                    description = stringResource(R.string.image_send_original_description),
                )
                ImageSendHelpEntry(
                    title = stringResource(R.string.image_send_custom),
                    description = stringResource(R.string.image_send_custom_description),
                )
            }
            ImageSendHelpSectionCard(title = stringResource(R.string.image_caption_title)) {
                Text(
                    text = stringResource(R.string.image_caption_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
                )
                ImageSendHelpEntry(
                    title = stringResource(R.string.image_caption_clear),
                    description = stringResource(R.string.image_caption_clear_hint),
                )
            }
        }
    }
}

/** 帮助弹窗中的分区卡片，复用 AppSurface 自动跟随透明弹窗外观设置。 */
@Composable
private fun ImageSendHelpSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    // 背景与边框使用弹窗表面色，跟随页面的透明度设置。
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(
            width = 0.5.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // 固定分区标题的层级，具体说明沿用调用方提供的排版。
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

/** 帮助弹窗中的单项说明条目，以标题与副文本分层呈现。 */
@Composable
private fun ImageSendHelpEntry(
    title: String,
    description: String,
) {
    // 标题和说明作为同一个帮助项紧邻显示，项间距由外层列表控制。
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 与主设置页及世界书设置页一致的右侧跳转箭头。 */
@Composable
private fun ImageSendChevron() {
    Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
        modifier = Modifier.size(18.dp),
    )
}

/** 格式化模型配置摘要，避免模型标识为空时出现尾随分隔符。 */
@Composable
private fun formatProviderSummary(provider: ProviderPickerDialogItem): String {
    val modelLabel = provider.model.ifBlank { stringResource(R.string.pending_config) }
    return listOf(provider.name, modelLabel)
        .filter(String::isNotBlank)
        .joinToString(separator = " · ")
}

/** 预览自定义图片压缩与自动描述同时开启时的设置页。 */
@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ImageSendLayoutPreview() {
    // 固定配色，便于对比自定义压缩模式的控件状态。
    AppTheme(dynamicColor = false) {
        ImageSendLayout(
            uiState = ImageSendUiState.Normal(
                mode = ImageSendMode.Custom,
                // 开启描述并沿用全局模型，覆盖没有单独选择模型时的显示。
                captions = ImageCaptionSettingsState(
                    enabled = true,
                    selectedProviderId = 0L,
                    globalProviderId = 1L,
                    providers = listOf(
                        ProviderPickerDialogItem(
                            id = 1L,
                            name = "Gemini Flash",
                            providerType = LLMProviderType.Gemini,
                            model = "gemini-2.5-flash",
                        ),
                    ),
                ),
            ),
            emit = {},
        )
    }
}

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ImageSendHelpDialogPreview() {
    AppTheme(dynamicColor = false) {
        ImageSendHelpDialog(onDismiss = {})
    }
}
