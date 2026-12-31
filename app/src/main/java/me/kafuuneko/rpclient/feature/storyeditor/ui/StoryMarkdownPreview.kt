package me.kafuuneko.rpclient.feature.storyeditor.ui

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuKeys
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.contextmenu.modifier.filterTextContextMenuComponents
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryDraftSnapshot
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditedTextRange
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorDocument
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryMarkdownContent
import me.kafuuneko.rpclient.libs.media.MarkdownImageTarget
import me.kafuuneko.rpclient.ui.dialog.MarkdownImageViewerDialog
import me.kafuuneko.rpclient.ui.widgets.MarkdownBlockContent
import me.kafuuneko.rpclient.ui.widgets.MarkdownQuoteFrame
import me.kafuuneko.rpclient.ui.widgets.draggableLazyListScrollIndicator

/**
 * 只组合可见的 Markdown 展示项，以原文偏移同步编辑器与阅读位置。
 * @param document 当前章节的文档版本与定位信息。
 * @param controller 编辑和预览共用的定位控制器。
 * @param isStreaming 是否正在接收续写片段。
 * @param onCopyChapterDraft 请求复制整章原文。
 * @param onCopyCodeBlock 请求复制一个代码块的原文。
 */
@Composable
internal fun StoryMarkdownPreview(
    document: StoryEditorDocument,
    controller: StoryMarkdownEditorController,
    isStreaming: Boolean,
    onCopyChapterDraft: () -> Unit,
    onCopyCodeBlock: (String) -> Unit,
) {
    StoryMarkdownParsingEffect(
        document = document,
        controller = controller,
        isStreaming = isStreaming,
    )
    val parsed = controller.markdown
    val scroll = controller.previewScroll
    val target = controller.previewTarget
    // 定位始终绑定已完成解析的草稿，避免滚动到旧版本的段落。
    LaunchedEffect(parsed, target, document.generatedRange, document.draftVersion) {
        if (parsed?.draft?.version != document.draftVersion || parsed.items.isEmpty()) return@LaunchedEffect
        val generated = document.generatedRange
        if (generated != null && controller.positionedGenerationVersion != document.draftVersion) {
            scroll.scrollToItem(parsed.indexAt(generated.start))
            controller.positionedGenerationVersion = document.draftVersion
            controller.previewTarget = null
        } else if (target != null) {
            // 首次解析期间的跳转也保留为待处理定位，在新列表挂载后完成。
            if (target == PREVIEW_END_OFFSET) {
                scroll.scrollToEnd(parsed.items.lastIndex)
            } else {
                scroll.scrollToItem(parsed.indexAt(target), controller.previewTargetInItem)
            }
            controller.previewTarget = null
        }
    }

    val range = (document.searchRange ?: document.latestEditedRange).takeIf {
        parsed?.draft?.version == document.draftVersion
    }
    var previewImage by remember { mutableStateOf<Pair<MarkdownImageTarget.RemoteUrl, String>?>(null) }
    Box(Modifier.fillMaxSize()) {
        StoryMarkdownList(
            parsed = parsed,
            range = range,
            scroll = scroll,
            onCopyChapterDraft = onCopyChapterDraft,
            onCopyCodeBlock = onCopyCodeBlock,
            onRemoteImageClick = { target, alt -> previewImage = target to alt },
        )
        if (parsed == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
        StoryMarkdownScrollControls(
            controller = controller,
            modifier = Modifier.fillMaxHeight().align(Alignment.TopEnd),
        )
    }
    previewImage?.let { (target, alt) ->
        MarkdownImageViewerDialog(
            target = target,
            alt = alt,
            onDismiss = { previewImage = null },
        )
    }
}

/** 在后台维护当前草稿的解析结果，保留可复用的已解析前缀。 */
@Composable
private fun StoryMarkdownParsingEffect(
    document: StoryEditorDocument,
    controller: StoryMarkdownEditorController,
    isStreaming: Boolean,
) {
    val access = LocalStoryDraftAccess.current
    val currentDocument by rememberUpdatedState(document)
    val followStreaming by rememberUpdatedState(isStreaming)
    val scroll = controller.previewScroll
    LaunchedEffect(controller, document.draftVersion) {
        val snapshot = if (access == null) {
            StoryDraftSnapshot(document.draftVersion, document.content)
        } else {
            access.read(document.chapterId) ?: return@LaunchedEffect
        }
        if (snapshot.version != document.draftVersion) return@LaunchedEffect

        // 后台工作完成前保留已经显示的块。进入同一草稿的预览时可以直接复用解析结果。
        val previous = controller.markdown
        val base = if (previous?.draft?.version == snapshot.version && previous.tail == null) {
            previous
        } else {
            val update = document.update?.takeIf { it.previousVersion == previous?.draft?.version }
            val committedTail = previous?.tail
            val canReuse = update != null && committedTail != null &&
                update.patch.start == committedTail.start && update.patch.replacedText.isEmpty() &&
                update.patch.insertedText == committedTail.text
            if (canReuse) {
                requireNotNull(previous).committed(snapshot)
            } else {
                withContext(Dispatchers.Default) { StoryMarkdownContent.parse(snapshot) { ensureActive() } }
            }
        }
        if (currentDocument.streamingTail == null || controller.markdown?.draft?.version != snapshot.version) {
            controller.markdown = base
        }

        // 过期流式解析可被取消，已解析完成的稳定前缀继续用于下一批增量。
        var parsed = previous?.takeIf { it.draft.version == snapshot.version } ?: base
        snapshotFlow { currentDocument.streamingTail }.collectLatest { tail ->
            val visibleEnd = scroll.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val wasAtEnd = !scroll.canScrollForward || visibleEnd >= parsed.items.lastIndex - 2
            parsed = when {
                tail == null -> base
                parsed.tail == tail -> parsed
                else -> withContext(Dispatchers.Default) {
                    val reusable = parsed.takeIf { tail.extendsTail(it.tail) } ?: base
                    reusable.append(tail) { ensureActive() }
                }
            }
            if (currentDocument.draftVersion != snapshot.version) return@collectLatest
            controller.markdown = parsed
            if (followStreaming && tail != null && wasAtEnd && controller.previewTarget == null && parsed.items.isNotEmpty()) {
                // 新项尚未测量时，以请求定位把滚动应用到接下来的一帧。
                scroll.requestScrollToItem(parsed.items.lastIndex)
                withFrameNanos { }
                scroll.scrollToEnd(parsed.items.lastIndex)
            }
        }
    }
}

/** 可见 Markdown 段落共享选区，离开视口的内容仍交由惰性列表回收。 */
@Composable
private fun StoryMarkdownList(
    parsed: StoryMarkdownContent?,
    range: StoryEditedTextRange?,
    scroll: LazyListState,
    onCopyChapterDraft: () -> Unit,
    onCopyCodeBlock: (String) -> Unit,
    onRemoteImageClick: (MarkdownImageTarget.RemoteUrl, String) -> Unit,
) {
    val items = parsed?.items.orEmpty()
    val indices = remember(parsed, range) {
        if (parsed == null || range == null) IntRange.EMPTY
        else parsed.indexAt(range.start)..parsed.indexAt(range.end - 1)
    }
    val accent = MaterialTheme.colorScheme.primary
    val selectionColors =
        remember(accent) { TextSelectionColors(accent, accent.copy(alpha = 0.35f)) }
    val selection = rememberSelectionState()
    val copyDraftLabel = stringResource(R.string.story_copy_draft)
    // 惰性列表的全选只包含已组合段落。整章复制由草稿负责，手动选区仍可单独复制。
    val selectionModifier = Modifier
        .fillMaxSize()
        .filterTextContextMenuComponents { it.key != TextContextMenuKeys.SelectAllKey }
        .appendTextContextMenuComponents {
            item(key = R.string.story_copy_draft, label = copyDraftLabel) {
                onCopyChapterDraft()
                selection.clear()
                close()
            }
        }
    CompositionLocalProvider(LocalTextSelectionColors provides selectionColors) {
        // 跨段落与代码分片拖选需要共用选择协调器。列表仍只组合可见区域。
        SelectionContainer(state = selection, modifier = selectionModifier) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .draggableLazyListScrollIndicator(
                        state = scroll,
                        color = accent.copy(alpha = 0.9f)
                    )
                    .padding(end = 40.dp),
                state = scroll,
            ) {
                itemsIndexed(
                    items = items,
                    key = { _, item -> item.sourceStart },
                    contentType = { _, item -> item.block::class },
                ) { index, item ->
                    val highlight =
                        if (index in indices && range != null) item.localHighlight(range) else emptyList()
                    // 同一引用内部的间隔由外框绘制，避免分片之间露出页面底色。
                    val sharedAbove = item.sharedQuoteDepth(items.getOrNull(index - 1))
                    if (index > 0 && sharedAbove == 0) Spacer(Modifier.height(16.dp))
                    MarkdownQuoteFrame(
                        depth = item.quotePath.size,
                        sharedAbove = sharedAbove,
                        sharedBelow = item.sharedQuoteDepth(items.getOrNull(index + 1)),
                    ) {
                        MarkdownBlockContent(
                            block = item.block,
                            isUser = false,
                            highlightedSourceRanges = if (item.inlineContent == null) highlight else emptyList(),
                            highlightedRanges = if (item.inlineContent != null) highlight else emptyList(),
                            inlineContent = item.inlineContent,
                            fullCodeText = item.fullCodeText,
                            showCodeHeader = item.showCodeHeader,
                            onCopyCodeBlock = onCopyCodeBlock,
                            onRemoteImageClick = onRemoteImageClick,
                        )
                    }
                }
            }
        }
    }
}

/** 保持原文切换与首尾定位按钮独立于可选正文。 */
@Composable
private fun StoryMarkdownScrollControls(
    controller: StoryMarkdownEditorController,
    modifier: Modifier = Modifier,
) {
    // 定位请求交给当前解析结果处理，按钮不直接依赖惰性列表的已加载段落。
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            StoryPreviewScrollButton(
                icon = Icons.Rounded.Edit,
                description = R.string.story_markdown_edit,
                onClick = controller::openSource,
            )
            StoryPreviewScrollButton(
                icon = Icons.Rounded.ArrowUpward,
                description = R.string.scroll_to_top,
                onClick = {
                    controller.previewTargetInItem = 0
                    controller.previewTarget = 0
                },
            )
        }
        StoryPreviewScrollButton(
            icon = Icons.Rounded.ArrowDownward,
            description = R.string.scroll_to_bottom,
            onClick = {
                controller.previewTargetInItem = 0
                controller.previewTarget = PREVIEW_END_OFFSET
            },
        )
    }
}

/** 末项高于视口时也能显示其结尾。 */
private suspend fun LazyListState.scrollToEnd(lastIndex: Int) {
    if (lastIndex < 0) return
    scrollToItem(lastIndex)
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull()?.takeIf { it.index == lastIndex } ?: return
    val remainder = last.offset + last.size - info.viewportEndOffset
    if (remainder > 0) scrollBy(remainder.toFloat())
}

private const val PREVIEW_END_OFFSET = Int.MAX_VALUE
