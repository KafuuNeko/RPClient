package me.kafuuneko.rpclient.feature.imagesend.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiIntent
import me.kafuuneko.rpclient.feature.imagesend.presentation.ImageSendUiState
import me.kafuuneko.rpclient.libs.media.ImageSendMode
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.PageButton
import me.kafuuneko.rpclient.ui.widgets.PageFilterChip
import me.kafuuneko.rpclient.ui.widgets.PageOutlinedTextField
import me.kafuuneko.rpclient.ui.widgets.RpSettingsGroup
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
            }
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
