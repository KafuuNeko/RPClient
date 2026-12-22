package me.kafuuneko.rpclient.feature.imagesend.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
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
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.ui.dialog.AppConfirmDialog
import me.kafuuneko.rpclient.ui.dialog.ProviderPickerDialog
import me.kafuuneko.rpclient.ui.theme.AccentIndigoColor
import me.kafuuneko.rpclient.ui.theme.AccentSkyColor
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSettingsDivider
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
import me.kafuuneko.rpclient.ui.widgets.RpSettingsSwitchTile
import me.kafuuneko.rpclient.ui.widgets.RpSettingsTile
import me.kafuuneko.rpclient.ui.widgets.SettingsDetailScaffold
import me.kafuuneko.rpclient.ui.widgets.generalContentBackground

/**
 * 图片发送高级设置页 Compose 主入口。
 *
 * @param uiState 当前模式及自定义输入草稿状态树。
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
            ) {
                item(key = "image_send_panel") {
                    ImageSendPanel(
                        state = uiState,
                        emit = emit,
                    )
                }
                item(key = "image_captions") {
                    CaptionOptions(state = uiState.captions, emit = emit)
                }
                item(key = "image_caption_hint") {
                    Text(
                        text = stringResource(R.string.image_caption_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            }
            CaptionDialogSwitch(state = uiState.captions, emit = emit)
        }
    }
}

@Composable
private fun ImageSendPanel(
    state: ImageSendUiState.Normal,
    emit: ImageSendUiIntent.() -> Unit,
) {
    // 窄屏与较长译文允许选项芯片自动换行，避免挤压下方自定义参数输入区。
    RpSettingsGroup {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.image_send_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ImageSendMode.entries.forEach { mode ->
                    PageFilterChip(
                        selected = state.mode == mode,
                        onClick = { ImageSendUiIntent.SelectMode(mode).emit() },
                        label = { Text(stringResource(mode.titleRes())) },
                    )
                }
            }
            Text(
                text = stringResource(state.mode.descriptionRes()),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
        onChange = { ImageSendUiIntent.ChangeLimit(ImageSendField.FileKiB, it).emit() },
    )
    ImageLimitField(
        value = state.maxWidth,
        label = R.string.image_send_max_width,
        onChange = { ImageSendUiIntent.ChangeLimit(ImageSendField.Width, it).emit() },
    )
    ImageLimitField(
        value = state.maxHeight,
        label = R.string.image_send_max_height,
        onChange = { ImageSendUiIntent.ChangeLimit(ImageSendField.Height, it).emit() },
    )
    state.errorResId?.let { errorResId ->
        Text(
            text = stringResource(errorResId),
            color = MaterialTheme.colorScheme.error,
        )
    }
    PageButton(
        onClick = { ImageSendUiIntent.SaveLimits.emit() },
        enabled = state.hasChanges,
    ) {
        Text(stringResource(R.string.save))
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
    val shape = MaterialTheme.shapes.medium
    PageOutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(label)) },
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

@StringRes
private fun ImageSendMode.descriptionRes(): Int = when (this) {
    ImageSendMode.Auto -> R.string.image_send_auto_description
    ImageSendMode.Original -> R.string.image_send_original_description
    ImageSendMode.Custom -> R.string.image_send_custom_description
}

@Composable
private fun CaptionOptions(state: ImageCaptionSettingsState, emit: ImageSendUiIntent.() -> Unit) {
    val global = stringResource(R.string.follow_global_model)
    val selected = state.selected
    val subtitle = when {
        selected == null && state.selectedProviderId == 0L -> global
        selected == null -> stringResource(R.string.disabled)
        state.selectedProviderId == 0L -> "$global · ${selected.name} · ${selected.model}"
        else -> "${selected.name} · ${selected.model}"
    }
    // 允许关闭期间预先选好目标，启用后不会先把图片交给其他模型。
    RpSettingsGroup {
        RpSettingsSwitchTile(
            title = stringResource(R.string.image_caption_title),
            checked = state.enabled,
            onCheckedChange = { ImageSendUiIntent.ToggleCaptions(it).emit() },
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
            trailing = {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null
                )
            },
        )
        RpSettingsDivider()
        RpSettingsTile(
            title = stringResource(R.string.image_caption_clear),
            subtitle = stringResource(R.string.image_caption_clear_hint),
            icon = Icons.Rounded.CleaningServices,
            onClick = { ImageSendUiIntent.ShowCaptionDialog(ImageCaptionDialog.Clear).emit() },
        )
    }
}

@Composable
private fun CaptionDialogSwitch(
    state: ImageCaptionSettingsState,
    emit: ImageSendUiIntent.() -> Unit
) {
    val dismiss = { ImageSendUiIntent.ShowCaptionDialog(null).emit() }
    when (state.dialog) {
        null -> Unit
        ImageCaptionDialog.Provider -> ProviderPickerDialog(
            onDismissRequest = dismiss,
            title = stringResource(R.string.image_caption_model),
            providers = state.providers,
            selectedProviderId = state.selectedProviderId,
            onSelect = { ImageSendUiIntent.SelectCaptionProvider(it).emit() },
            manageText = stringResource(R.string.follow_global_model),
            onManage = { ImageSendUiIntent.SelectCaptionProvider(0L).emit() },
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

@Preview(widthDp = 390, heightDp = 844, showBackground = true)
@Composable
private fun ImageSendLayoutPreview() {
    AppTheme(dynamicColor = false) {
        ImageSendLayout(
            uiState = ImageSendUiState.Normal(mode = ImageSendMode.Custom),
            emit = {},
        )
    }
}
