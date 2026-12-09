package me.kafuuneko.rpclient.testing

import android.accessibilityservice.AccessibilityServiceInfo
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.test.platform.app.InstrumentationRegistry

private const val MENU_ANIMATION_MILLIS = 300L

/** 点击原生文本选择菜单中的可见选项，必要时展开并滚动溢出面板。 */
internal fun ComposeTestRule.clickSelectionMenuItem(label: String) {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val resources = instrumentation.targetContext.resources
    val overflowLabelId =
        resources.getIdentifier("floating_toolbar_open_overflow_description", "string", "android")
    val overflowLabel =
        if (overflowLabelId != 0) resources.getString(overflowLabelId) else "More options"
    val automation = instrumentation.uiAutomation
    val serviceInfo = automation.serviceInfo
    val originalFlags = serviceInfo.flags
    var overflowWindowId: Int? = null
    var nextActionAt = 0L
    try {
        // 原生工具栏可能位于独立窗口，操作完成后恢复无障碍服务原有标志。
        serviceInfo.flags =
            originalFlags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = serviceInfo
        waitUntil(
            conditionDescription = "Selection menu item '$label' can be clicked",
            timeoutMillis = 5_000
        ) {
            if (SystemClock.uptimeMillis() < nextActionAt) return@waitUntil false
            // 目标与溢出按钮使用同一次节点遍历，避免菜单动画期间读取到不同布局。
            val nodes = automation.windows.asSequence()
                .filter { window ->
                    // 浮动工具栏属于应用窗口，排除带有同名操作的系统剪贴板浮层。
                    window.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                        (overflowWindowId == null || window.id == overflowWindowId)
                }
                .mapNotNull { window -> window.root }
                .flatMap { root -> root.visibleNodes() }
                .toList()
            val target = nodes.findClickableItem(label)
            if (target != null) return@waitUntil target.performAction(AccessibilityNodeInfo.ACTION_CLICK)

            // 展开后只滚动工具栏窗口，避免正文跟着滚动并丢失选区。
            if (overflowWindowId == null) {
                val more = nodes.findClickableItem(overflowLabel) ?: return@waitUntil false
                if (!more.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@waitUntil false
                overflowWindowId = more.windowId
            } else {
                val scrollForward = AccessibilityAction.ACTION_SCROLL_FORWARD
                val list = nodes.firstOrNull { node -> scrollForward in node.actionList }
                if (list?.performAction(scrollForward.id) != true) return@waitUntil false
            }
            // 等待系统完成展开或平滑滚动，重新读取节点后再操作。
            nextActionAt = SystemClock.uptimeMillis() + MENU_ANIMATION_MILLIS
            false
        }
    } finally {
        serviceInfo.flags = originalFlags
        automation.serviceInfo = serviceInfo
    }
}

private fun AccessibilityNodeInfo.visibleNodes(): Sequence<AccessibilityNodeInfo> = sequence {
    if (isVisibleToUser) yield(this@visibleNodes)
    for (index in 0 until childCount) {
        val child = getChild(index) ?: continue
        yieldAll(child.visibleNodes())
    }
}

private fun List<AccessibilityNodeInfo>.findClickableItem(label: String): AccessibilityNodeInfo? =
    firstNotNullOfOrNull { node ->
        val matchesLabel =
            node.text?.toString() == label || node.contentDescription?.toString() == label
        if (!matchesLabel) return@firstNotNullOfOrNull null
        val clickable = if (node.isClickable) node else node.parent
        clickable?.takeIf { it.isVisibleToUser && it.isEnabled && it.isClickable }
    }
