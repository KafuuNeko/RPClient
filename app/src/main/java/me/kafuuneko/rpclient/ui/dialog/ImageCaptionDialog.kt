package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.CaptionAction
import me.kafuuneko.rpclient.libs.media.CaptionEditorState
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.ui.theme.AppTheme
import me.kafuuneko.rpclient.ui.widgets.AppSurface
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator
import me.kafuuneko.rpclient.ui.widgets.rememberBoundTextFieldState

/**
 * 图片查看器中的描述编辑弹窗分发入口。
 * - 草稿图片只允许手动填写，已提交附件在存在可用识图模型时支持确认后重新识别。
 * - 复用内嵌圆角编辑视口与顶部紧凑工具条，与提示词/记忆编辑器保持一致的视觉层次。
 *
 * @param state 当前附件的描述草稿、识图进度与报错状态。
 * @param emit 将编辑、保存与重新识别操作回传至协调器。
 */
@Composable
internal fun CaptionDialogSwitch(
    state: CaptionEditorState,
    emit: (MessageImageAction) -> Unit,
) {
    val retryLabel = stringResource(R.string.image_caption_retry)
    // 重新识别前先展示模型与费用确认框，避免误触触发视觉模型请求。
    if (state.confirming && state.modelName != null) {
        AppConfirmDialog(
            title = retryLabel,
            message = stringResource(R.string.image_caption_retry_hint, state.modelName),
            badgeIcon = Icons.Rounded.AutoAwesome,
            confirmText = retryLabel,
            onDismissRequest = { emit(CaptionAction.ConfirmRecognition(show = false)) },
            onConfirm = { emit(CaptionAction.Recognize) },
        )
        return
    }
    ImageCaptionEditorDialog(
        state = state,
        emit = emit,
    )
}

/** 图片描述多行编辑弹窗主体，支持一步撤销清空、重新识别与内联校验提示。 */
@Composable
private fun ImageCaptionEditorDialog(
    state: CaptionEditorState,
    emit: (MessageImageAction) -> Unit,
) {
    // 仅记录一键清空前的文本快照，手动继续编辑或重新识别后自动失效。
    var undoSnapshot by remember { mutableStateOf<String?>(null) }
    var ignoreNextManualEdit by remember { mutableStateOf(false) }

    val textFieldState = rememberBoundTextFieldState(value = state.text) { updated ->
        if (ignoreNextManualEdit) {
            ignoreNextManualEdit = false
        } else if (undoSnapshot != null) {
            undoSnapshot = null
        }
        emit(CaptionAction.Change(text = updated))
    }

    // 不自动拉起键盘，查看已有描述时保留阅读空间；允许清空后恢复按需识别。
    AppDialogScaffold(
        onDismissRequest = { emit(CaptionAction.Close) },
        title = stringResource(R.string.image_caption_description),
        badgeIcon = Icons.AutoMirrored.Rounded.Notes,
        badgeTone = DialogBadgeTone.Primary,
        compactHeader = true,
        confirmText = stringResource(R.string.save),
        dismissText = stringResource(R.string.cancel),
        confirmEnabled = !state.recognizing && state.error == null && state.text.trim() != state.original,
        onConfirm = { emit(CaptionAction.Save) },
        onDismiss = { emit(CaptionAction.Close) },
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CaptionEditorToolbar(
                canRecognize = state.modelName != null,
                recognizing = state.recognizing,
                canClear = state.text.isNotEmpty() && !state.recognizing,
                undoAvailable = undoSnapshot != null && !state.recognizing,
                onRecognizeClick = {
                    undoSnapshot = null
                    emit(CaptionAction.ConfirmRecognition(show = true))
                },
                onUndoClick = {
                    val snapshot = undoSnapshot ?: return@CaptionEditorToolbar
                    ignoreNextManualEdit = true
                    undoSnapshot = null
                    textFieldState.setTextAndPlaceCursorAtEnd(snapshot)
                },
                onClearClick = {
                    undoSnapshot = state.text
                    ignoreNextManualEdit = true
                    textFieldState.setTextAndPlaceCursorAtEnd("")
                },
            )
            CaptionEditorViewport(
                state = textFieldState,
                enabled = !state.recognizing,
                hasError = state.error != null,
            )
            state.error?.let { errorResId ->
                CaptionErrorBanner(message = stringResource(errorResId))
            }
        }
    }
}

/** 编辑器顶部紧凑操作栏，左侧承接重新识别与清空撤销胶囊，右侧放置清空图标按钮。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptionEditorToolbar(
    canRecognize: Boolean,
    recognizing: Boolean,
    canClear: Boolean,
    undoAvailable: Boolean,
    onRecognizeClick: () -> Unit,
    onUndoClick: () -> Unit,
    onClearClick: () -> Unit,
) {
    val hasAnyAction = canRecognize || canClear || undoAvailable
    if (!hasAnyAction) return
    val haptic = LocalHapticFeedback.current

    // 左侧文字胶囊允许窄屏自动换行，右侧保持固定尺寸清空按钮。
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (canRecognize) {
                CaptionToolbarPill(
                    text = stringResource(
                        if (recognizing) {
                            R.string.image_caption_processing
                        } else {
                            R.string.image_caption_retry
                        },
                    ),
                    icon = Icons.Rounded.AutoAwesome,
                    loading = recognizing,
                    highlighted = false,
                    enabled = !recognizing,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onRecognizeClick()
                    },
                )
            }
            if (undoAvailable) {
                CaptionToolbarPill(
                    text = stringResource(R.string.prompt_editor_undo),
                    icon = Icons.AutoMirrored.Rounded.Undo,
                    loading = false,
                    highlighted = true,
                    enabled = true,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onUndoClick()
                    },
                )
            }
        }
        if (canClear) {
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onClearClick()
                },
                modifier = Modifier.size(36.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.prompt_editor_clear),
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.80f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 顶部工具栏圆角操作胶囊，风格与提示词编辑器保持一致并适配高透明弹窗。 */
@Composable
private fun CaptionToolbarPill(
    text: String,
    icon: ImageVector,
    loading: Boolean,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    // 高亮态突出清空后的撤销入口，常规态承载重新识别与识别中加载反馈。
    val containerColor = if (highlighted) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.78f)
    } else {
        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
    }
    val contentColor = if (highlighted) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    val shape = RoundedCornerShape(9.dp)
    AppSurface(
        shape = shape,
        color = dialogControlColor(containerColor),
        border = if (highlighted) {
            BorderStroke(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.30f),
            )
        } else {
            BorderStroke(
                width = 0.5.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
            )
        },
        modifier = Modifier
            .clip(shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
            } else {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(14.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 内嵌圆角多行文本编辑视口，避免单行输入框尾图标占据右侧空间并与滚动条冲突。 */
@Composable
private fun CaptionEditorViewport(
    state: TextFieldState,
    enabled: Boolean,
    hasError: Boolean,
) {
    val scrollState = rememberScrollState()
    var isFocused by remember { mutableStateOf(false) }
    val borderColor = when {
        hasError -> MaterialTheme.colorScheme.error
        isFocused && enabled -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    }
    val borderWidth = if (hasError || (isFocused && enabled)) 1.5.dp else 1.dp
    val shape = RoundedCornerShape(16.dp)

    // 滚动状态直接交给 BasicTextField 与右侧指示器共享，保证长描述阅读流畅。
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 128.dp, max = 240.dp)
            .clip(shape)
            .background(dialogControlColor(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)))
            .border(
                width = borderWidth,
                color = borderColor,
                shape = shape,
            )
            .padding(14.dp),
    ) {
        if (state.text.isEmpty()) {
            Text(
                text = stringResource(R.string.image_caption_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
        }
        BasicTextField(
            state = state,
            enabled = enabled,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 100.dp)
                .onFocusChanged { focusState -> isFocused = focusState.isFocused }
                .draggableScrollIndicator(scrollState),
            scrollState = scrollState,
            textStyle = MaterialTheme.typography.bodyMedium.copy(
                color = if (enabled) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.55f)
                },
                lineHeight = 22.sp,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        )
    }
}

/** 校验超长或识图失败时的紧凑内联错误提示条。 */
@Composable
private fun CaptionErrorBanner(message: String) {
    // 错误提示沿用主题错误色，避免在自定义背景上丢失对比。
    val errorColor = MaterialTheme.colorScheme.error
    AppSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = errorColor.copy(alpha = 0.12f),
        border = BorderStroke(
            width = 0.6.dp,
            color = errorColor.copy(alpha = 0.35f),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ErrorOutline,
                contentDescription = null,
                tint = errorColor,
                modifier = Modifier.size(16.dp),
            )
            // 图标只作辅助，完整失败原因由可换行的文字表达。
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = errorColor,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Preview(name = "ImageCaptionDialog - Light", showBackground = true)
@Composable
private fun ImageCaptionDialogLightPreview() {
    AppTheme(dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            CaptionDialogSwitch(
                state = CaptionEditorState(
                    text = "黄昏的海滩边停着一艘白色帆船，远处的晚霞映在水面上。",
                    original = "黄昏的海滩边停着一艘白色帆船，远处的晚霞映在水面上。",
                    modelName = "Gemini · gemini-2.5-flash",
                ),
                emit = {},
            )
        }
    }
}

@Preview(name = "ImageCaptionDialog - Recognizing Dark", showBackground = true)
@Composable
private fun ImageCaptionDialogRecognizingPreview() {
    AppTheme(darkTheme = true, dynamicColor = false) {
        Box(modifier = Modifier.fillMaxSize()) {
            CaptionDialogSwitch(
                state = CaptionEditorState(
                    text = "黄昏的海滩边停着一艘白色帆船。",
                    original = "黄昏的海滩边停着一艘白色帆船。",
                    modelName = "Gemini · gemini-2.5-flash",
                    recognizing = true,
                    error = R.string.image_caption_error,
                ),
                emit = {},
            )
        }
    }
}
