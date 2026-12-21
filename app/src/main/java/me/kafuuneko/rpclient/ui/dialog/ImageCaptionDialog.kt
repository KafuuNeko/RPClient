package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.CaptionAction
import me.kafuuneko.rpclient.libs.media.CaptionEditorState
import me.kafuuneko.rpclient.libs.media.MessageImageAction

/** 查看器中的描述面板。草稿只允许手填，识图结果由用户确认后保存。 */
@Composable
internal fun CaptionDialogSwitch(
    state: CaptionEditorState,
    emit: (MessageImageAction) -> Unit,
) {
    val retry = stringResource(R.string.image_caption_retry)
    if (state.confirming && state.modelName != null) {
        AppConfirmDialog(
            title = retry,
            message = stringResource(R.string.image_caption_retry_hint, state.modelName),
            badgeIcon = Icons.AutoMirrored.Rounded.Notes,
            onDismissRequest = { emit(CaptionAction.ConfirmRecognition(false)) },
            onConfirm = { emit(CaptionAction.Recognize) },
        )
        return
    }
    // 不自动拉起键盘，查看已有说明时保留阅读空间。允许清空后恢复按需识别。
    AppInputDialog(
        title = stringResource(R.string.image_caption_description),
        subtitle = stringResource(state.source),
        badgeIcon = Icons.AutoMirrored.Rounded.Notes,
        value = state.text,
        onValueChange = { emit(CaptionAction.Change(it)) },
        placeholder = stringResource(R.string.image_caption_empty),
        singleLine = false,
        minLines = 3,
        maxLines = 8,
        autoFocus = false,
        enabled = !state.recognizing,
        confirmEnabled = !state.recognizing && state.error == null && state.text.trim() != state.original,
        confirmText = stringResource(R.string.save),
        onConfirm = { emit(CaptionAction.Save) },
        onDismissRequest = { emit(CaptionAction.Close) },
    ) {
        state.error?.let {
            Text(
                text = stringResource(it),
                color = MaterialTheme.colorScheme.error
            )
        }
        if (state.modelName != null) {
            TextButton(
                enabled = !state.recognizing,
                onClick = { emit(CaptionAction.ConfirmRecognition(true)) },
            ) {
                Text(text = if (state.recognizing) stringResource(R.string.image_caption_processing) else retry)
            }
        }
    }
}
