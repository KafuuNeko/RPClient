package me.kafuuneko.rpclient.ui.widgets

import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 验证侧边滑块接管惯性滚动、被抢占后的释放和列表内容重测。 */
class ScrollIndicatorTest {
    @get:Rule
    val mCompose = createComposeRule()
    private val mViewport = Modifier.size(width = 240.dp, height = 300.dp).testTag("viewport")

    /** 列表仍有惯性时抓住滑块，松手后应恢复跟随列表位置并允许再次拖动。 */
    @Test
    fun lazyListCanGrabDuringFlingAndDragAgain() {
        val state = LazyListState()
        val changes = mutableListOf<Boolean>()
        mCompose.setContent {
            LazyColumn(
                modifier = mViewport.draggableLazyListScrollIndicator(state) { changes.add(it) },
                state = state,
            ) {
                items(100) { Box(Modifier.fillMaxWidth().height(48.dp)) }
            }
        }
        flingAndDrag(state) {
            val height = state.layoutInfo.visibleItemsInfo.first().size
            (state.firstVisibleItemIndex * height + state.firstVisibleItemScrollOffset).toFloat() /
                (100 * height - state.layoutInfo.viewportSize.height)
        }
        assertEquals(listOf(true, false, true, false, true, false), changes)
    }

    /** 普通滚动容器的滑块也能在惯性滚动中接管，并继续处理下一次手势。 */
    @Test
    fun pixelScrollCanGrabDuringFlingAndDragAgain() {
        val state = ScrollState(0)
        mCompose.setContent {
            Box(mViewport.draggableScrollIndicator(state).verticalScroll(state)) {
                Box(Modifier.fillMaxWidth().height(4800.dp))
            }
        }
        flingAndDrag(state) { state.value.toFloat() / state.maxValue }
    }

    /** 暂停测试时钟，在真实惯性滚动中按下滑块，避免等待空闲时惯性已结束。 */
    private fun flingAndDrag(state: ScrollableState, fraction: () -> Float) {
        mCompose.waitForIdle()
        mCompose.mainClock.autoAdvance = false
        val node = mCompose.onNodeWithTag("viewport")
        node.performTouchInput { swipeUp(durationMillis = 100) }
        mCompose.mainClock.advanceTimeBy(96)
        mCompose.runOnIdle { assertTrue(state.isScrollInProgress) }

        // 两种长列表都触发最小滑块长度，中心距轨道两端各留半个滑块。
        for (target in listOf(0.7f, 1f, 0.3f)) {
            val start = mCompose.runOnIdle { fraction() }
            node.performTouchInput {
                down(Offset(right - 6.dp.toPx(), 22.dp.toPx() + (height - 44.dp.toPx()) * start))
            }
            mCompose.mainClock.advanceTimeByFrame()
            node.performTouchInput {
                moveTo(Offset(right - 6.dp.toPx(), 22.dp.toPx() + (height - 44.dp.toPx()) * target))
                up()
            }
            mCompose.mainClock.advanceTimeBy(64)
            mCompose.runOnIdle { assertEquals(target, fraction(), 0.01f) }
        }
    }

    /** 强制阻止滚动时，即使最后一个请求被拒绝，也应结束拖动且能在解锁后工作。 */
    @Test
    fun rejectedFinalTargetReleasesThumbAndNextDragWorks() {
        val state = LazyListState()
        val locked = mutableStateOf(true)
        val changes = mutableListOf<Boolean>()
        mCompose.setContent {
            if (locked.value) {
                LaunchedEffect(state) {
                    state.scroll(MutatePriority.PreventUserInput) { awaitCancellation() }
                }
            }
            LazyColumn(
                modifier = mViewport.draggableLazyListScrollIndicator(state) { changes.add(it) },
                state = state,
            ) {
                items(100) { Box(Modifier.fillMaxWidth().height(48.dp)) }
            }
        }
        // 拒绝请求后保持原位，同时必须回传松手状态。
        mCompose.mainClock.advanceTimeBy(160)
        dragFromTop()
        mCompose.runOnIdle {
            assertEquals(0, state.firstVisibleItemIndex)
            assertEquals(listOf(true, false), changes)
            locked.value = false
        }
        dragFromTop()
        mCompose.runOnIdle {
            assertTrue(state.firstVisibleItemIndex > 0)
            assertEquals(listOf(true, false, true, false), changes)
        }
    }

    /** 相同数量的短项展开后，按新尺寸定位，避免旧比例把中间位置映射到列表顶部。 */
    @Test
    fun expandingItemsWithoutChangingCountUpdatesScrollRange() {
        val state = LazyListState()
        val expanded = mutableStateOf(false)
        mCompose.setContent {
            // 先显示仅因上下留白而需要滚动的列表，让组件取得展开前的测量结果。
            LaunchedEffect(state) { state.scroll { delay(200) } }
            RpLazyColumn(
                modifier = mViewport,
                state = state,
                contentPadding = PaddingValues(vertical = 10.dp),
            ) {
                items(5) {
                    Box(Modifier.fillMaxWidth().height(if (expanded.value) 180.dp else 58.dp))
                }
            }
        }
        // 短列表本身也应该能拖至中间位置，展开后继续在同一实例上定位。
        mCompose.mainClock.advanceTimeBy(240)
        dragFromTop(distance = 14.dp)
        mCompose.runOnIdle {
            assertTrue(state.canScrollBackward && state.canScrollForward)
            expanded.value = true
        }
        dragFromTop()
        mCompose.runOnIdle {
            assertEquals(2, state.firstVisibleItemIndex)
            assertTrue(state.firstVisibleItemScrollOffset > 0)
        }
    }

    /** 保持按压时前插一页，再向下拖动应能定位到新范围的后半段。 */
    @Test
    fun prependDuringDragUsesTheNewItemRange() {
        val state = LazyListState()
        val start = mutableStateOf(50)
        mCompose.setContent {
            LaunchedEffect(state) { state.scroll { delay(200) } }
            LazyColumn(
                modifier = mViewport.draggableLazyListScrollIndicator(state),
                state = state,
            ) {
                val first = start.value
                items(count = 102 - first, key = { it + first }) {
                    Box(Modifier.fillMaxWidth().height(50.dp))
                }
            }
        }
        // 分开注入同一手势，确保前插完成布局后才发送后续位移。
        mCompose.mainClock.advanceTimeBy(240)
        val list = mCompose.onNodeWithTag("viewport")
        list.performTouchInput {
            down(Offset(right - 6.dp.toPx(), 22.dp.toPx()))
            moveBy(Offset(0f, 40.dp.toPx()))
        }
        mCompose.runOnIdle { start.value = 0 }
        mCompose.runOnIdle { assertEquals(102, state.layoutInfo.totalItemsCount) }
        list.performTouchInput {
            moveBy(Offset(0f, 155.dp.toPx()))
            up()
        }
        mCompose.runOnIdle { assertTrue(state.firstVisibleItemIndex in 65..82) }
    }

    /** 页面在拖动中消失时，即使收不到抬手事件也要通知宿主解除拖动。 */
    @Test
    fun removingListDuringDragReleasesThumb() {
        val state = LazyListState()
        val shown = mutableStateOf(true)
        val changes = mutableListOf<Boolean>()
        mCompose.setContent {
            if (shown.value) {
                LaunchedEffect(state) { state.scroll { delay(200) } }
                LazyColumn(
                    modifier = mViewport.draggableLazyListScrollIndicator(state) { changes.add(it) },
                    state = state,
                ) {
                    items(100) { Box(Modifier.fillMaxWidth().height(48.dp)) }
                }
            }
        }
        // 按住滑块切换页面，确认收尾由手势作用域取消触发。
        mCompose.mainClock.advanceTimeBy(240)
        mCompose.onNodeWithTag("viewport").performTouchInput {
            down(Offset(right - 6.dp.toPx(), 22.dp.toPx()))
            moveBy(Offset(0f, 100.dp.toPx()))
        }
        mCompose.runOnIdle {
            assertEquals(listOf(true), changes)
            shown.value = false
        }
        mCompose.runOnIdle { assertEquals(listOf(true, false), changes) }
    }

    private fun dragFromTop(distance: Dp = 145.dp) {
        mCompose.onNodeWithTag("viewport").performTouchInput {
            down(Offset(right - 6.dp.toPx(), 22.dp.toPx()))
            moveBy(Offset(0f, distance.toPx()))
            up()
        }
    }
}
