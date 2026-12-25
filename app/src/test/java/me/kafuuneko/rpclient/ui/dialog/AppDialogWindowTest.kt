package me.kafuuneko.rpclient.ui.dialog

import androidx.compose.ui.unit.Constraints
import org.junit.Assert.assertEquals
import org.junit.Test

/** 验证弹窗内容高度上限计算，防止软键盘预测量放开高度或二次测量重复扣除外边距。 */
class AppDialogWindowTest {

    @Test
    fun speculativeMeasureUnderImeIsClampedToAvailableHeightMinusInset() {
        // 软键盘展开期间，ViewRootImpl 首轮预测量会传入无键盘时的全屏高度 2196px，
        // 必须以实时可用高度 1359px 扣除双倍外边距 72px 封顶，避免内部滚动容器 maxValue 瞬时归零。
        val speculativeConstraints =
            Constraints(minWidth = 1008, maxWidth = 1008, minHeight = 0, maxHeight = 2196)

        val firstPassMaxHeight = resolveDialogContentMaxHeight(
            constraints = speculativeConstraints,
            insetPixels = 72,
            availableHeight = 1359,
        )
        val secondPassMaxHeight = resolveDialogContentMaxHeight(
            constraints = Constraints(
                minWidth = 1008,
                maxWidth = 1008,
                minHeight = 0,
                maxHeight = 1359
            ),
            insetPixels = 72,
            availableHeight = 1359,
        )

        assertEquals(1287, firstPassMaxHeight)
        assertEquals(1287, secondPassMaxHeight)
    }

    @Test
    fun resizedDialogFrameDoesNotSubtractInsetTwice() {
        // 首轮按 2196 - 72 = 2124 测得 2100 后，次轮父约束直接为 2100；
        // 外边距应仅从可用显示高度扣除一次，不能把 2100 再次缩减到 2028。
        val resizedConstraints =
            Constraints(minWidth = 1008, maxWidth = 1008, minHeight = 0, maxHeight = 2100)

        val maxHeight = resolveDialogContentMaxHeight(
            constraints = resizedConstraints,
            insetPixels = 72,
            availableHeight = 2196,
        )

        assertEquals(2100, maxHeight)
    }

    @Test
    fun fallbackWithoutAvailableHeightSubtractsInsetFromBoundedParentConstraints() {
        // 预览或未附着窗口尚无实时可用高度时，保留按父约束扣除外边距的回退行为。
        val bounded = resolveDialogContentMaxHeight(
            constraints = Constraints(
                minWidth = 0,
                maxWidth = 1008,
                minHeight = 0,
                maxHeight = 2196
            ),
            insetPixels = 72,
            availableHeight = null,
        )
        val unbounded = resolveDialogContentMaxHeight(
            constraints = Constraints(
                minWidth = 0,
                maxWidth = 1008,
                minHeight = 0,
                maxHeight = Constraints.Infinity
            ),
            insetPixels = 72,
            availableHeight = null,
        )

        assertEquals(2124, bounded)
        assertEquals(Constraints.Infinity, unbounded)
    }

    @Test
    fun insetLargerThanAvailableHeightClampsSafelyToZero() {
        val maxHeight = resolveDialogContentMaxHeight(
            constraints = Constraints(
                minWidth = 0,
                maxWidth = 1008,
                minHeight = 0,
                maxHeight = 800
            ),
            insetPixels = 120,
            availableHeight = 80,
        )

        assertEquals(0, maxHeight)
    }
}
