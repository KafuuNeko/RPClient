package me.kafuuneko.rpclient.ui.message

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.kafuuneko.rpclient.ui.widgets.LocalPageBubbleOpacity
import me.kafuuneko.rpclient.ui.widgets.draggableScrollIndicator

/**
 * 渲染限高独立滚动的思考内容视口，供消息思考块与 Agent 任务卡共用。
 * - 活跃流式阶段锁定固定高度，避免思考文本持续增长撑高外层气泡并引发消息列表跳动。
 * - 非流式阶段改用高度上限，兼顾短思考紧凑度与长思考不霸屏。
 * - 流式期间未手动离开底部时在容器内跟随最新内容，拖动内容或滚动条离开底部后暂停跟随。
 *
 * @param viewportKey 用于隔离不同消息思考块或运行滚动状态的稳定键。
 * @param reasoning 当前可展示的思考文本。
 * @param streaming 当前是否正处于流式思考输出阶段。
 * @param streamingHeight 流式阶段的固定视口高度。
 * @param completedMaxHeight 非流式阶段的最大视口高度。
 * @param modifier 外部修饰符。
 */
@Composable
internal fun ReasoningScrollViewport(
    viewportKey: Any,
    reasoning: String,
    streaming: Boolean,
    streamingHeight: Dp,
    completedMaxHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val bubbleOpacity = LocalPageBubbleOpacity.current
    val scrollState = remember(viewportKey) { ScrollState(initial = 0) }
    val isDragged by scrollState.interactionSource.collectIsDraggedAsState()
    val bottomTolerancePx = with(LocalDensity.current) {
        REASONING_BOTTOM_TOLERANCE.roundToPx()
    }
    var followBottom by remember(viewportKey) { mutableStateOf(streaming) }
    var autoScrolling by remember(viewportKey) { mutableStateOf(false) }
    var thumbDragged by remember(viewportKey) { mutableStateOf(false) }

    // 内容拖动和惯性滚动由视口观察，滑块接管期间只听从手势回调。
    LaunchedEffect(scrollState, streaming, bottomTolerancePx) {
        if (!streaming) {
            followBottom = false
            return@LaunchedEffect
        }
        snapshotFlow {
            ReasoningScrollSnapshot(
                value = scrollState.value,
                maxValue = scrollState.maxValue,
                scrolling = scrollState.isScrollInProgress,
                dragged = isDragged,
            )
        }.collect { snapshot ->
            // 首次测量前 ScrollState.maxValue 为 Int.MAX_VALUE，忽略未测量帧避免误判位置。
            if (snapshot.maxValue == Int.MAX_VALUE || thumbDragged) return@collect
            val atBottom = snapshot.maxValue <= 0 ||
                snapshot.value >= snapshot.maxValue - bottomTolerancePx
            if (snapshot.dragged || (snapshot.scrolling && !autoScrolling)) {
                followBottom = atBottom
            } else if (atBottom) {
                followBottom = true
            }
        }
    }

    // 仅在容器内部跟随新增思考末尾，避免抢占用户手动滚动或触动外层消息列表。
    LaunchedEffect(streaming, scrollState.maxValue) {
        val maxValue = scrollState.maxValue
        if (!streaming || !followBottom || isDragged || scrollState.isScrollInProgress) {
            return@LaunchedEffect
        }
        if (maxValue in 1 until Int.MAX_VALUE && maxValue > scrollState.value) {
            autoScrolling = true
            try {
                scrollState.scrollTo(maxValue)
            } finally {
                autoScrolling = false
            }
        }
    }

    // 活跃流式期锁定高度避免反复重排，非流式期改用上限高度兼顾短内容紧凑度。
    val viewportModifier = if (streaming) {
        modifier
            .fillMaxWidth()
            .height(streamingHeight)
    } else {
        modifier
            .fillMaxWidth()
            .heightIn(max = completedMaxHeight)
    }
    Box(
        modifier = viewportModifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.35f * bubbleOpacity))
            .draggableScrollIndicator(
                state = scrollState,
                onDragStateChanged = { dragging ->
                    // 滑块的离散定位可能在同一帧完成，松手后按最终位置恢复跟随。
                    thumbDragged = dragging
                    followBottom = streaming && !dragging &&
                        scrollState.value >= scrollState.maxValue - bottomTolerancePx
                },
            )
            .verticalScroll(scrollState)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(
            text = reasoning,
            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private data class ReasoningScrollSnapshot(
    val value: Int,
    val maxValue: Int,
    val scrolling: Boolean,
    val dragged: Boolean,
)

private val REASONING_BOTTOM_TOLERANCE = 4.dp
