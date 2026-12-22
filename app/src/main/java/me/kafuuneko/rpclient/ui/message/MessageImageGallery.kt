package me.kafuuneko.rpclient.ui.message

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.libs.media.MarkdownImageTarget
import me.kafuuneko.rpclient.libs.media.MarkdownImageUri
import me.kafuuneko.rpclient.libs.media.MessageImageAction
import me.kafuuneko.rpclient.libs.media.MessageImageSize
import me.kafuuneko.rpclient.libs.media.MessageImageState

private val IMAGE_TILE_SPACING = 6.dp
private val IMAGE_TILE_CORNER_RADIUS = 10.dp
private val THREE_PORTRAIT_GRID_HEIGHT = 224.dp

/**
 * 在消息内绘制自适应图片网格，普通态和编辑态使用相同的尺寸与裁切规则。
 *
 * - 单图按原始宽高比自适应展示，避免竖图被横框强裁，超长竖图顶部对齐并附带「长图」角标；
 * - 两图双拼在均为竖图时切为 4:5 比例；三图采用 1 大 + 2 小拼图；四图及以上采用 2×2 正方形网格。
 *
 * @param ids 当前消息或编辑草稿的图片标识，顺序由页面状态提供
 * @param state 缩略图、原始尺寸及处理状态
 * @param editing 是否显示编辑控件；添加入口由消息标题承载
 * @param imageHashes 已知的消息附件内容哈希映射，优先于状态缓存用于即时插入引用
 * @param onInsertImageRef 编辑态长按图片时向编辑框当前光标插入 Markdown 引用的回调
 * @param emit 图片用户行为回调
 */
@Composable
fun MessageImageGallery(
    ids: List<String>,
    state: MessageImageState,
    editing: Boolean,
    imageHashes: Map<String, String> = emptyMap(),
    onInsertImageRef: ((String) -> Unit)? = null,
    emit: (MessageImageAction) -> Unit,
) {
    if (ids.isEmpty()) return
    var expanded by remember(editing) { mutableStateOf(false) }

    when (ids.size) {
        1 -> SingleMessageImage(
            uuid = ids.first(),
            state = state,
            editing = editing,
            imageHashes = imageHashes,
            onInsertImageRef = onInsertImageRef,
            emit = emit,
        )

        2 -> TwoMessageImages(
            ids = ids,
            state = state,
            editing = editing,
            imageHashes = imageHashes,
            onInsertImageRef = onInsertImageRef,
            emit = emit,
        )

        3 -> ThreeMessageImages(
            ids = ids,
            state = state,
            editing = editing,
            imageHashes = imageHashes,
            onInsertImageRef = onInsertImageRef,
            emit = emit,
        )

        else -> MultiMessageImageGrid(
            ids = ids,
            expanded = expanded,
            state = state,
            editing = editing,
            imageHashes = imageHashes,
            onInsertImageRef = onInsertImageRef,
            onExpand = { expanded = true },
            emit = emit,
        )
    }
}

/** 渲染单张自适应比例的消息图片，支持竖图完整展示与超长图顶部对齐角标。 */
@Composable
private fun SingleMessageImage(
    uuid: String,
    state: MessageImageState,
    editing: Boolean,
    imageHashes: Map<String, String>,
    onInsertImageRef: ((String) -> Unit)?,
    emit: (MessageImageAction) -> Unit,
) {
    // 按实际可用宽度计算展示比例，超长图保留顶部内容。
    val size = resolveImageSize(uuid = uuid, state = state)
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val layout = AdaptiveImageLayout.calculateSingle(
            size = size,
            maxWidth = maxWidth,
        )
        key(uuid) {
            MessageImageTile(
                uuid = uuid,
                state = state,
                editing = editing,
                canMove = false,
                remaining = 0,
                imageAlignment = if (layout.isVerticallyCropped) {
                    Alignment.TopCenter
                } else {
                    Alignment.Center
                },
                showLongBadge = layout.isLongPortrait,
                imageHash = imageHashes[uuid] ?: state.hashes[uuid],
                onInsertImageRef = onInsertImageRef,
                modifier = Modifier.size(width = layout.width, height = layout.height),
                onOpen = { emit(MessageImageAction.Preview(listOf(uuid), 0)) },
                emit = emit,
            )
        }
    }
}

/** 渲染两张并排图片；均为竖图时采用 4:5 竖排双拼以减少人像与立绘裁切。 */
@Composable
private fun TwoMessageImages(
    ids: List<String>,
    state: MessageImageState,
    editing: Boolean,
    imageHashes: Map<String, String>,
    onInsertImageRef: ((String) -> Unit)?,
    emit: (MessageImageAction) -> Unit,
) {
    // 两张图都为竖图时才切换双拼比例，避免横图被过度裁切。
    val sizes = ids.map { uuid -> resolveImageSize(uuid = uuid, state = state) }
    val allPortrait = sizes.all { size -> size != null && size.aspectRatio < 0.85f }
    val aspectRatio = if (allPortrait) 0.8f else 1f
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING),
    ) {
        ids.forEachIndexed { index, uuid ->
            val alignTop = AdaptiveImageLayout.shouldAlignTopInTile(sizes[index])
            key(uuid) {
                MessageImageTile(
                    uuid = uuid,
                    state = state,
                    editing = editing,
                    canMove = index > 0,
                    remaining = 0,
                    imageAlignment = if (alignTop) Alignment.TopCenter else Alignment.Center,
                    showLongBadge = false,
                    imageHash = imageHashes[uuid] ?: state.hashes[uuid],
                    onInsertImageRef = onInsertImageRef,
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(aspectRatio),
                    onOpen = { emit(MessageImageAction.Preview(ids, index)) },
                    emit = emit,
                )
            }
        }
    }
}

/** 渲染三张图片的 1 大 + 2 小拼图，按首图方向自动切换左右或上下主次布局。 */
@Composable
private fun ThreeMessageImages(
    ids: List<String>,
    state: MessageImageState,
    editing: Boolean,
    imageHashes: Map<String, String>,
    onInsertImageRef: ((String) -> Unit)?,
    emit: (MessageImageAction) -> Unit,
) {
    val sizes = ids.map { uuid -> resolveImageSize(uuid = uuid, state = state) }
    val firstIsLandscape = (sizes.firstOrNull()?.aspectRatio ?: 1f) > 1.05f
    if (firstIsLandscape) {
        // 首图为横图时采用上 1 宽图 + 下 2 方图布局，保证首图视野完整。
        Column(verticalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING)) {
            key(ids[0]) {
                MessageImageTile(
                    uuid = ids[0],
                    state = state,
                    editing = editing,
                    canMove = false,
                    remaining = 0,
                    imageAlignment = Alignment.Center,
                    showLongBadge = false,
                    imageHash = imageHashes[ids[0]] ?: state.hashes[ids[0]],
                    onInsertImageRef = onInsertImageRef,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(1.6f),
                    onOpen = { emit(MessageImageAction.Preview(ids, 0)) },
                    emit = emit,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING),
            ) {
                for (index in 1..2) {
                    val uuid = ids[index]
                    val alignTop = AdaptiveImageLayout.shouldAlignTopInTile(sizes[index])
                    key(uuid) {
                        MessageImageTile(
                            uuid = uuid,
                            state = state,
                            editing = editing,
                            canMove = true,
                            remaining = 0,
                            imageAlignment = if (alignTop) Alignment.TopCenter else Alignment.Center,
                            showLongBadge = false,
                            imageHash = imageHashes[uuid] ?: state.hashes[uuid],
                            onInsertImageRef = onInsertImageRef,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1.15f),
                            onOpen = { emit(MessageImageAction.Preview(ids, index)) },
                            emit = emit,
                        )
                    }
                }
            }
        }
    } else {
        // 首图为竖图或方图时采用左 1 竖主图 + 右 2 叠放小图，兼顾竖图展示与整体紧凑感。
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(THREE_PORTRAIT_GRID_HEIGHT),
            horizontalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING),
        ) {
            val firstAlignTop = AdaptiveImageLayout.shouldAlignTopInTile(sizes[0])
            key(ids[0]) {
                MessageImageTile(
                    uuid = ids[0],
                    state = state,
                    editing = editing,
                    canMove = false,
                    remaining = 0,
                    imageAlignment = if (firstAlignTop) Alignment.TopCenter else Alignment.Center,
                    showLongBadge = false,
                    imageHash = imageHashes[ids[0]] ?: state.hashes[ids[0]],
                    onInsertImageRef = onInsertImageRef,
                    modifier = Modifier
                        .weight(1.32f)
                        .fillMaxHeight(),
                    onOpen = { emit(MessageImageAction.Preview(ids, 0)) },
                    emit = emit,
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING),
            ) {
                for (index in 1..2) {
                    val uuid = ids[index]
                    val alignTop = AdaptiveImageLayout.shouldAlignTopInTile(sizes[index])
                    key(uuid) {
                        MessageImageTile(
                            uuid = uuid,
                            state = state,
                            editing = editing,
                            canMove = true,
                            remaining = 0,
                            imageAlignment = if (alignTop) Alignment.TopCenter else Alignment.Center,
                            showLongBadge = false,
                            imageHash = imageHashes[uuid] ?: state.hashes[uuid],
                            onInsertImageRef = onInsertImageRef,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            onOpen = { emit(MessageImageAction.Preview(ids, index)) },
                            emit = emit,
                        )
                    }
                }
            }
        }
    }
}

/** 渲染四张及以上的 2×2 正方形网格，编辑态支持点击 +N 展开全部图片。 */
@Composable
private fun MultiMessageImageGrid(
    ids: List<String>,
    expanded: Boolean,
    state: MessageImageState,
    editing: Boolean,
    imageHashes: Map<String, String>,
    onInsertImageRef: ((String) -> Unit)?,
    onExpand: () -> Unit,
    emit: (MessageImageAction) -> Unit,
) {
    // 多图默认收为四格；编辑时可展开剩余图片，避免隐藏附件无法删除或调整顺序。
    val visibleIds = if (expanded) ids else ids.take(4)
    val columns = 2
    Column(verticalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING)) {
        visibleIds.chunked(columns).forEachIndexed { rowIndex, rowIds ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(IMAGE_TILE_SPACING),
            ) {
                rowIds.forEachIndexed { columnIndex, uuid ->
                    val index = rowIndex * columns + columnIndex
                    val remaining = if (!expanded && index == 3 && ids.size > 4) ids.size - 3 else 0
                    val alignTop = AdaptiveImageLayout.shouldAlignTopInTile(
                        size = resolveImageSize(uuid = uuid, state = state),
                    )
                    key(uuid) {
                        MessageImageTile(
                            uuid = uuid,
                            state = state,
                            editing = editing,
                            canMove = index > 0,
                            remaining = remaining,
                            imageAlignment = if (alignTop) Alignment.TopCenter else Alignment.Center,
                            showLongBadge = false,
                            imageHash = imageHashes[uuid] ?: state.hashes[uuid],
                            onInsertImageRef = onInsertImageRef,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f),
                            onOpen = {
                                if (editing && remaining > 0) onExpand()
                                else emit(MessageImageAction.Preview(ids, index))
                            },
                            emit = emit,
                        )
                    }
                }
                // 展开后的末行仍沿用双列宽度，不因只剩一张图片而突然放大。
                repeat(columns - rowIds.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 优先读取原始 EXIF 校正尺寸；无元数据（如 Preview 占位）时回退至已解码位图尺寸。 */
internal fun resolveImageSize(uuid: String, state: MessageImageState): MessageImageSize? {
    state.dimensions[uuid]?.let { size -> return size }
    val bitmap = state.thumbnails[uuid] ?: return null
    if (bitmap.width <= 0 || bitmap.height <= 0) return null
    return MessageImageSize(width = bitmap.width, height = bitmap.height)
}

@Composable
private fun MessageImageTile(
    uuid: String,
    state: MessageImageState,
    editing: Boolean,
    canMove: Boolean,
    remaining: Int,
    imageAlignment: Alignment,
    showLongBadge: Boolean,
    imageHash: String?,
    onInsertImageRef: ((String) -> Unit)?,
    modifier: Modifier,
    onOpen: () -> Unit,
    emit: (MessageImageAction) -> Unit,
) {
    val currentEmit by rememberUpdatedState(emit)
    val currentOnInsertImageRef by rememberUpdatedState(onInsertImageRef)
    val hapticFeedback = LocalHapticFeedback.current
    // 只注册实际显示的缩略图，重排或折叠后释放离开组合的图片引用。
    DisposableEffect(uuid) {
        currentEmit(MessageImageAction.RegisterDisplay(uuid))
        onDispose { currentEmit(MessageImageAction.ReleaseDisplay(uuid)) }
    }
    val canInsertImageRef = editing
        && !state.loadState.isBusy
        && remaining == 0
        && imageHash != null
        && currentOnInsertImageRef != null
    val tileShape = RoundedCornerShape(IMAGE_TILE_CORNER_RADIUS)
    Box(
        modifier = modifier
            .clip(tileShape)
            .background(LocalContentColor.current.copy(alpha = 0.08f))
            .border(
                border = BorderStroke(
                    width = 0.5.dp,
                    color = LocalContentColor.current.copy(alpha = 0.14f),
                ),
                shape = tileShape,
            )
            .combinedClickable(
                onClick = onOpen,
                onLongClickLabel = stringResource(R.string.image_insert_markdown_ref),
                onLongClick = if (canInsertImageRef) {
                    {
                        hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                        val reference = MarkdownImageUri.formatMarkdown(
                            target = MarkdownImageTarget.LocalHash(requireNotNull(imageHash)),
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
                alignment = imageAlignment,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
            )
        } else {
            Text(
                text = stringResource(
                    id = if (state.thumbnails.containsKey(uuid)) R.string.image_missing else R.string.image_loading,
                ),
                modifier = Modifier.padding(6.dp),
                style = MaterialTheme.typography.labelSmall,
            )
        }
        if (showLongBadge && bitmap != null && remaining == 0) {
            LongImageBadge(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
            )
        }
        MessageImageOverlay(
            remaining = remaining,
            editable = editing,
            canMove = canMove,
            processing = state.loadState.isBusy,
            onMoveEarlier = { emit(MessageImageAction.Move(uuid = uuid, editing = true)) },
            onRemove = { emit(MessageImageAction.Remove(uuid = uuid, editing = true)) },
        )
    }
}

/** 超长竖图右下角提示角标，提示用户下方仍有内容可点击全屏查看。 */
@Composable
internal fun LongImageBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(R.string.image_long_badge),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = Color.White,
        )
    }
}

@Composable
private fun MessageImageOverlay(
    remaining: Int,
    editable: Boolean,
    canMove: Boolean,
    processing: Boolean,
    onMoveEarlier: () -> Unit,
    onRemove: () -> Unit,
) {
    // 编辑控件覆盖在图片内，不参与网格测量，切换状态时图片位置保持不变。
    Box(Modifier.fillMaxSize()) {
        if (remaining > 0) {
            val description = stringResource(R.string.image_more_count, remaining)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.65f))
                    .semantics { contentDescription = description },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "+$remaining",
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        } else if (editable) {
            if (canMove) {
                IconButton(
                    onClick = onMoveEarlier,
                    enabled = !processing,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .size(40.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(R.string.image_move_earlier),
                        tint = Color.White.copy(alpha = if (processing) 0.38f else 1f),
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.58f))
                            .border(
                                width = 0.5.dp,
                                color = Color.White.copy(alpha = 0.45f),
                                shape = CircleShape,
                            )
                            .padding(3.dp),
                    )
                }
            }
            IconButton(
                onClick = onRemove,
                enabled = !processing,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(40.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.delete),
                    tint = Color.White.copy(alpha = if (processing) 0.38f else 1f),
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.58f))
                        .border(
                            width = 0.5.dp,
                            color = Color.White.copy(alpha = 0.45f),
                            shape = CircleShape
                        )
                        .padding(3.dp),
                )
            }
        }
    }
}

/**
 * 在消息标题右侧提供添加入口；处理期间同位置展示可取消的进度指示。
 *
 * @param state 图片编辑与处理状态
 * @param emit 图片用户行为回调
 */
@Composable
fun MessageImageEditButton(state: MessageImageState, emit: (MessageImageAction) -> Unit) {
    val contentColor = LocalContentColor.current
    // 处理进度替换添加图标，不额外插入整行控件，以保持标题和图片的位置稳定。
    IconButton(
        onClick = {
            emit(
                if (state.loadState.isBusy) MessageImageAction.CancelProcessing else MessageImageAction.Choose(
                    editing = true
                )
            )
        },
        enabled = !state.loadState.isSubmitting && (state.loadState.isBusy || state.canAddEditing),
        modifier = Modifier.size(32.dp),
    ) {
        if (state.loadState.isBusy) {
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator(
                    modifier = Modifier.size(26.dp),
                    color = contentColor,
                    strokeWidth = 1.5.dp,
                )
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = stringResource(R.string.cancel),
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.Add,
                contentDescription = stringResource(R.string.attach_images),
                modifier = Modifier
                    .size(24.dp)
                    .border(
                        border = BorderStroke(
                            width = 1.dp,
                            color = LocalContentColor.current.copy(alpha = 0.72f)
                        ),
                        shape = CircleShape,
                    )
                    .padding(2.dp),
            )
        }
    }
}
