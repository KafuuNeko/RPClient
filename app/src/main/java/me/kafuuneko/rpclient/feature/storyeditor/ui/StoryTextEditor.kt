package me.kafuuneko.rpclient.feature.storyeditor.ui

import android.graphics.Typeface
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import me.kafuuneko.rpclient.R
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryEditorDocument
import me.kafuuneko.rpclient.feature.storyeditor.model.StoryMarkdownContent
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryEditorUiIntent
import me.kafuuneko.rpclient.feature.storyeditor.presentation.StoryGenerationState
import me.kafuuneko.rpclient.ui.widgets.LocalPageContentOpacity
import me.kafuuneko.rpclient.ui.widgets.PageSurface
import me.kafuuneko.rpclient.libs.appearance.PageSurfaceKind
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillBorder
import me.kafuuneko.rpclient.ui.widgets.pageInteractivePillColor

/** 跨窗口布局保留原文选区及两个模式的原文定位锚点。 */
internal class StoryMarkdownEditorController(val enabled: Boolean, initialPreview: Boolean = true) {
    var preview by mutableStateOf(enabled && initialPreview)
        private set
    val nativeScroll = StoryNativeScroll()
    val previewScroll = LazyListState()
    var nativeViewport: StoryNativeViewport? = null
    var sourceTarget: Int? = null
    var previewTarget by mutableStateOf<Int?>(null)
    var previewTargetInItem: Int = 0
    var markdown by mutableStateOf<StoryMarkdownContent?>(null)
    var positionedGenerationVersion: Long = -1L

    /**
     * 切回 Markdown 预览模式，记录当前原文视口并同步预览定位锚点。
     *
     * 若原生编辑器已挂载，会先保存其滚动与选区快照、以当前可见原文偏移作为预览跳转目标，并收起软键盘。
     */
    fun openPreview() {
        nativeScroll.view?.let {
            nativeViewport = it.viewport()
            previewTarget = nativeViewport?.offset
            previewTargetInItem = 0
            it.hideKeyboard()
        }
        preview = true
    }

    /**
     * 切入原文编辑模式，并以当前预览首条可见展示项的原文起点作为滚动目标。
     */
    fun openSource() {
        sourceTarget = markdown?.items?.getOrNull(previewScroll.firstVisibleItemIndex)?.sourceStart
        preview = false
    }

    /**
     * 为搜索定位切换至原文模式，并清空旧的预览回跳锚点，避免覆盖搜索高亮跳转。
     */
    fun showSearch() {
        preview = false
        sourceTarget = null
    }

    /**
     * 挂载新的原生编辑器实例，并在交接前保留旧视图的滚动与选区快照以便布局切换后恢复。
     *
     * @param editor 即将接管正文显示的原生编辑器。
     */
    fun attach(editor: StoryEditText) {
        nativeScroll.view?.let { nativeViewport = it.viewport() }
        nativeScroll.attach(editor)
    }

    /**
     * 释放即将卸载的原生编辑器；若其仍为当前活跃视图，先保存视口快照再执行底层释放。
     *
     * @param editor 即将从界面树移除的原生编辑器。
     */
    fun release(editor: StoryEditText) {
        if (nativeScroll.view === editor) nativeViewport = editor.viewport()
        editor.release()
    }

    companion object {
        /** 只保存偏移、选区和模式，轮转时由 ViewModel 重新提供章节正文。 */
        val Saver = listSaver<StoryMarkdownEditorController, Any>(
            save = { controller ->
                val viewport = controller.nativeScroll.view?.viewport() ?: controller.nativeViewport
                val item =
                    controller.markdown?.items?.getOrNull(controller.previewScroll.firstVisibleItemIndex)
                listOf(
                    controller.enabled,
                    controller.preview,
                    viewport?.offset ?: -1,
                    viewport?.selectionStart ?: 0,
                    viewport?.selectionEnd ?: 0,
                    viewport?.offsetInLine ?: 0,
                    controller.previewTarget ?: item?.sourceStart ?: -1,
                    if (controller.previewTarget != null) controller.previewTargetInItem else controller.previewScroll.firstVisibleItemScrollOffset,
                    controller.positionedGenerationVersion,
                )
            },
            restore = { values ->
                StoryMarkdownEditorController(
                    enabled = values[0] as Boolean,
                    initialPreview = values[1] as Boolean,
                ).apply {
                    val offset = values[2] as Int
                    if (offset >= 0) {
                        nativeViewport = StoryNativeViewport(
                            offset,
                            values[3] as Int,
                            values[4] as Int,
                            values[5] as Int
                        )
                    }
                    previewTarget = (values[6] as Int).takeIf { it >= 0 }
                    previewTargetInItem = values[7] as Int
                    positionedGenerationVersion = values[8] as Long
                }
            },
        )
    }

}

internal val LocalStoryMarkdownEditorController = compositionLocalOf {
    StoryMarkdownEditorController(enabled = false)
}

/** 搜索进入原文；清掉搜索范围后的输入继续停留在原文。 */
@Composable
internal fun rememberStoryMarkdownController(
    document: StoryEditorDocument?,
    enabled: Boolean,
): StoryMarkdownEditorController {
    val controller = rememberSaveable(
        document?.chapterId,
        enabled,
        saver = StoryMarkdownEditorController.Saver
    ) {
        StoryMarkdownEditorController(enabled, initialPreview = document?.searchRange == null)
    }
    LaunchedEffect(document?.chapterId, document?.searchRange) {
        if (document?.searchRange != null) controller.showSearch()
    }
    return controller
}

@Composable
internal fun MarkdownModeToolbarAction() {
    val controller = LocalStoryMarkdownEditorController.current
    if (!controller.enabled) return
    TextButton(onClick = { if (controller.preview) controller.openSource() else controller.openPreview() }) {
        Text(stringResource(if (controller.preview) R.string.story_markdown_edit else R.string.confirm))
    }
}

/** 原文和预览共用同一个草稿版本、定位控制器和生成状态。 */
@Composable
internal fun StoryTextEditor(
    modifier: Modifier,
    document: StoryEditorDocument,
    editable: Boolean,
    generationState: StoryGenerationState,
    emit: StoryEditorUiIntent.() -> Unit,
) {
    val controller = LocalStoryMarkdownEditorController.current
    val streaming = generationState is StoryGenerationState.Streaming
    val applying = generationState is StoryGenerationState.Applying
    val isGenerating = streaming || applying || generationState is StoryGenerationState.Preparing
    val color = MaterialTheme.colorScheme
    val opacity = LocalPageContentOpacity.current
    val border = if (isGenerating) {
        val glow by rememberInfiniteTransition(label = "StoryStreamingGlow").animateFloat(
            initialValue = 0.25f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(
                tween(1200, easing = LinearEasing),
                RepeatMode.Reverse
            ),
            label = "GlowAlpha",
        )
        BorderStroke(1.5.dp, color.primary.copy(alpha = glow * opacity))
    } else null
    val shownDocument = if ((streaming || applying) && document.generatedRange == null) {
        document.copy(latestEditedRange = null)
    } else {
        document
    }

    BackHandler(
        enabled = controller.enabled && !controller.preview,
        onBack = controller::openPreview
    )
    PageSurface(
        kind = PageSurfaceKind.Content,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        shadowElevation = if (isGenerating) 2.dp * opacity else 0.dp,
        border = border,
        color = color.surface.copy(alpha = opacity),
    ) {
        Box(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 18.dp)) {
            // 两个模式互斥挂载，Markdown 无需初始化原生 Editable。
            if (controller.preview) {
                StoryMarkdownPreview(
                    document = shownDocument,
                    controller = controller,
                    isStreaming = streaming,
                    onCopyChapterDraft = {
                        StoryEditorUiIntent.CopyChapterDraft(document.chapterId).emit()
                    },
                    onCopyCodeBlock = { StoryEditorUiIntent.CopyCodeBlock(it).emit() },
                )
            } else {
                StoryNativeEditor(shownDocument, controller, editable, emit)
            }
        }
    }
}

@Composable
private fun StoryNativeEditor(
    document: StoryEditorDocument,
    controller: StoryMarkdownEditorController,
    editable: Boolean,
    emit: StoryEditorUiIntent.() -> Unit,
) {
    val access = LocalStoryDraftAccess.current
    val style = storyNativeTextStyle()
    val placeholder = stringResource(R.string.story_editor_placeholder)
    // 末端滚动滑块覆盖原生滚动视图的留白，正文仍接收触摸及选择手势。
    Box(Modifier.fillMaxSize()) {
        // 原生视图在构造时绑定章节和滚动控制器，任一变化都必须重新挂载。
        key(document.chapterId, controller) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(end = if (controller.enabled) 40.dp else 0.dp)
                    .draggableScrollIndicator(controller.nativeScroll),
                factory = { context ->
                    StoryEditText(
                        context = context,
                        mChapterId = document.chapterId,
                        mDraftAccess = access,
                        mNativeScroll = controller.nativeScroll,
                        mOnUndo = { StoryEditorUiIntent.UndoLastEdit.emit() },
                        mOnRedo = { StoryEditorUiIntent.RedoLastEdit.emit() },
                    ).also(controller::attach)
                },
                onReset = null,
                onRelease = controller::release,
                update = { editor ->
                    editor.applyAppearance(style, placeholder)
                    val navigationPending = document.generatedRange != null &&
                        controller.positionedGenerationVersion != document.draftVersion
                    val nativeDocument =
                        if (navigationPending) document else document.copy(generatedRange = null)
                    if (editor.sync(nativeDocument, editable, controller.nativeViewport)) {
                        if (navigationPending) controller.positionedGenerationVersion =
                            document.draftVersion
                        val target = controller.sourceTarget
                        if (target != null && document.searchRange == null && !navigationPending) {
                            editor.scrollToOffset(target)
                        }
                        controller.sourceTarget = null
                    }
                },
            )
        }
        if (controller.enabled) {
            StoryPreviewScrollButton(
                icon = Icons.Rounded.Visibility,
                description = R.string.confirm,
                modifier = Modifier.align(Alignment.TopEnd),
                onClick = controller::openPreview,
            )
        }
    }
}

/** 将 Compose 正文样式转换成原生编辑器所需的像素尺寸和配色。 */
@Composable
private fun storyNativeTextStyle(): StoryNativeTextStyle {
    // 通过当前字体解析器跟随 Compose 预览所用的字重、字形和字体回退。
    val typography = MaterialTheme.typography.bodyLarge
    val density = LocalDensity.current
    val colors = MaterialTheme.colorScheme
    val typeface = LocalFontFamilyResolver.current.resolve(
        fontFamily = typography.fontFamily,
        fontWeight = typography.fontWeight ?: FontWeight.Normal,
        fontStyle = typography.fontStyle ?: FontStyle.Normal,
        fontSynthesis = typography.fontSynthesis ?: FontSynthesis.All,
    ).value as? Typeface
    // 原生字距以 em 为单位，主题中用绝对尺寸定义的字距需要按实际字号换算。
    return with(density) {
        val fontSize = typography.fontSize.toPx()
        val spacing = typography.letterSpacing
        StoryNativeTextStyle(
            fontSize = fontSize,
            lineHeight = 28.sp.roundToPx(),
            letterSpacing = when {
                !spacing.isSpecified -> 0f
                spacing.isEm -> spacing.value
                else -> spacing.toPx() / fontSize
            },
            typeface = typeface,
            textColor = colors.onSurface.toArgb(),
            accent = colors.primary.toArgb(),
            selectionColor = colors.primary.copy(alpha = 0.35f).toArgb(),
            backgroundHighlight = colors.primary.copy(alpha = 0.12f).toArgb(),
            hintColor = colors.onSurfaceVariant.copy(alpha = 0.58f).toArgb(),
        )
    }
}

/**
 * 原文确认与预览定位共用的悬浮按钮。
 *
 * @param icon 操作或空状态使用的图标。
 * @param description 滚动操作的无障碍说明。
 * @param modifier 外部布局约束与样式。
 * @param onClick 用户触发该操作时的回调。
 */
@Composable
internal fun StoryPreviewScrollButton(
    icon: ImageVector,
    @StringRes description: Int,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    // 悬浮快捷按钮跟随正文区透明度并保留最低底色与微轮廓，透明态去除实色投影避免出现硬边暗圈。
    val opacity = LocalPageContentOpacity.current
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = pageInteractivePillColor(
            color = MaterialTheme.colorScheme.surfaceVariant,
            opacity = opacity,
        ),
        border = if (opacity < 1f) {
            pageInteractivePillBorder(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                opacity = opacity,
            )
        } else {
            null
        },
        shadowElevation = if (opacity < 1f) 0.dp else 3.dp,
    ) {
        IconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
            Icon(
                imageVector = icon,
                contentDescription = stringResource(description),
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}
