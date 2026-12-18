package me.kafuuneko.rpclient.ui.message

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.MarkdownImageTarget
import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageState

/**
 * 在文本框当前光标或选区位置插入 Markdown 图片引用，按前后字符自动补齐换行分隔并将光标置于引用末尾。
 *
 * @param reference 标准 Markdown 图片语法，如 `![](rpclient://image/<sha256>)`。
 */
internal fun TextFieldState.insertMarkdownImageReference(reference: String) {
    if (reference.isBlank()) return
    edit {
        val start = selection.min.coerceIn(minimumValue = 0, maximumValue = length)
        val end = selection.max.coerceIn(minimumValue = start, maximumValue = length)
        val bufferText = asCharSequence()
        val needsLeadingBreak = start > 0 && bufferText[start - 1] != '\n'
        val needsTrailingBreak = end < length && bufferText[end] != '\n'
        val prefix = if (needsLeadingBreak) "\n" else ""
        val suffix = if (needsTrailingBreak) "\n" else ""
        val inserted = "$prefix$reference$suffix"
        replace(start = start, end = end, text = inserted)
        selection = TextRange(start + prefix.length + reference.length)
    }
}

/**
 * 输入栏待发送图片抽屉托盘组件。
 *
 * - 在有附件、处理任务或错误提示时渲染；
 * - 长按任意草稿图片可直接在输入框当前光标处插入 Markdown 图片引用；
 * - 多图时左上角提供快捷前移按钮，右上角提供删除按钮。
 *
 * @param state 当前页面的图片状态。
 * @param enabled 页面是否允许修改附件。
 * @param modifier 修饰符。
 * @param onInsertImageRef 长按图片时向输入框当前光标插入引用语法的回调。
 * @param emit 图片操作的意图回调。
 */
@Composable
fun DraftAttachmentTray(
    state: MessageImageState,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onInsertImageRef: ((String) -> Unit)? = null,
    emit: (MessageImageAction) -> Unit,
) {
    val shouldHideImageDraft = state.draft.isEmpty()
        && (state.loadState.isSubmitting
        || !state.loadState.isBusy)
        && state.errorResId == null
    if (shouldHideImageDraft) return
    val currentEmit by rememberUpdatedState(emit)
    val currentOnInsertImageRef by rememberUpdatedState(onInsertImageRef)
    val hapticFeedback = LocalHapticFeedback.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.draft.forEachIndexed { index, uuid ->
                DisposableEffect(uuid) {
                    currentEmit(MessageImageAction.RegisterDisplay(uuid))
                    onDispose { currentEmit(MessageImageAction.ReleaseDisplay(uuid)) }
                }

                val hash = state.hashes[uuid]
                val canInsertRef = enabled
                    && !state.loadState.isBusy
                    && hash != null
                    && currentOnInsertImageRef != null
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .border(
                            border = BorderStroke(
                                width = 0.8.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            ),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .combinedClickable(
                            enabled = !state.loadState.isBusy,
                            onClick = {
                                currentEmit(MessageImageAction.Preview(state.draft, index))
                            },
                            onLongClickLabel = stringResource(R.string.image_insert_markdown_ref),
                            onLongClick = if (canInsertRef) {
                                {
                                    hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                    val reference = MarkdownImageUri.formatMarkdown(
                                        target = MarkdownImageTarget.LocalHash(requireNotNull(hash)),
                                    )
                                    currentOnInsertImageRef?.invoke(reference)
                                }
                            } else {
                                null
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    val bitmap = state.thumbnails[uuid]
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap,
                            contentDescription = stringResource(R.string.message_image),
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Text(
                            text = stringResource(if (state.thumbnails.containsKey(uuid)) R.string.image_missing else R.string.image_loading),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    if (state.loadState.isBusy) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.38f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White,
                            )
                        }
                    } else if (enabled) {
                        if (index > 0) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(3.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.58f))
                                    .clickable(
                                        onClick = {
                                            currentEmit(
                                                MessageImageAction.Move(
                                                    uuid = uuid,
                                                    editing = false,
                                                ),
                                            )
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = stringResource(R.string.image_move_earlier),
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(3.dp)
                                .size(20.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.58f))
                                .clickable(
                                    onClick = {
                                        currentEmit(
                                            MessageImageAction.Remove(
                                                uuid = uuid,
                                                editing = false
                                            )
                                        )
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = stringResource(R.string.delete),
                                tint = Color.White,
                                modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                }
            }

            // 未达到上限且未在处理中时展示追加图片卡片
            if (enabled && state.canAddDraft && !state.loadState.isBusy) {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f))
                        .border(
                            border = BorderStroke(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                            ),
                            shape = RoundedCornerShape(12.dp),
                        )
                        .clickable(
                            onClick = {
                                currentEmit(MessageImageAction.Choose(editing = false))
                            },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = stringResource(R.string.attach_images),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        if (state.loadState.isBusy) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.image_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.width(6.dp))
                TextButton(
                    onClick = { currentEmit(MessageImageAction.CancelProcessing) },
                    enabled = !state.loadState.isSubmitting,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.cancel),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        state.errorResId?.let { errorId ->
            Text(
                text = stringResource(errorId),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 4.dp, start = 2.dp),
            )
        }
    }
}
