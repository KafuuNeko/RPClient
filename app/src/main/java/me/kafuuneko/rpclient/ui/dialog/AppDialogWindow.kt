package me.kafuuneko.rpclient.ui.dialog

import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.addCallback
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.AbstractComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsAnimationCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import me.kafuuneko.rpclient.R
import java.util.UUID
import androidx.compose.ui.R as ComposeR

/**
 * 使用独立透明窗口主题承载公共弹窗，避免 Activity 的不透明主题禁用系统背景模糊。
 * - 生命周期和组合上下文仍来自调用页面，业务显示状态始终由调用方管理。
 * - 保留返回、外侧点击、输入法、窗口安全标志及 Dialog 无障碍语义。
 * - 在 `WRAP_CONTENT` 窗口预测量阶段主动按真实可用高度封顶，防止输入法展开时出现高度闪变导致滚动归零与死循环。
 */
@Composable
internal fun AppDialogWindow(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    windowInset: Dp = 0.dp,
    content: @Composable () -> Unit,
) {
    val parent = LocalView.current
    val composition = rememberCompositionContext()
    val latestContent by rememberUpdatedState(content)
    val latestDismiss by rememberUpdatedState(onDismissRequest)
    val latestProperties by rememberUpdatedState(properties)
    val latestInset by rememberUpdatedState(windowInset)
    val direction = LocalLayoutDirection.current
    val inset = with(LocalDensity.current) { windowInset.roundToPx() }
    val saveableId = rememberSaveable { UUID.randomUUID().toString() }
    // 返回与外侧点击只发送关闭请求，由页面状态决定是否真正销毁弹窗。
    val host = remember(parent) {
        AppearanceDialog(parent.context) { latestDismiss() }.apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCanceledOnTouchOutside(true)
            onBackPressedDispatcher.addCallback(this) {
                if (latestProperties.dismissOnBackPress) latestDismiss()
            }
        }
    }
    var observedAvailableHeight by remember(host) { mutableStateOf<Int?>(null) }
    val appliedWindowState = remember(host) { DialogAppliedWindowState() }
    // 使用页面的组合与状态恢复宿主，确保主题和草稿变化能更新已打开的窗口。
    val view = remember(host) {
        DialogContentView(host).apply {
            setTag(ComposeR.id.compose_view_saveable_id_tag, "Dialog:$saveableId")
            setParentCompositionContext(composition)
            setViewTreeLifecycleOwner(parent.findViewTreeLifecycleOwner())
            setViewTreeViewModelStoreOwner(parent.findViewTreeViewModelStoreOwner())
            setViewTreeSavedStateRegistryOwner(parent.findViewTreeSavedStateRegistryOwner())
            dialogContent = {
                DialogWindowContent(
                    window = requireNotNull(host.window),
                    decorFitsSystemWindows = latestProperties.decorFitsSystemWindows,
                    inset = latestInset,
                    observedAvailableHeight = observedAvailableHeight,
                    content = latestContent,
                )
            }
        }
    }
    // 仅在窗口配置真正变化时写入 WindowManager，避免表单输入期间高频重排窗口。
    SideEffect {
        applyDialogWindowProperties(
            host = host,
            view = view,
            parent = parent,
            properties = properties,
            direction = direction,
            inset = inset,
            appliedState = appliedWindowState,
        )
    }
    DisposableEffect(host, view) {
        val window = requireNotNull(host.window)
        val detachHeightObserver = attachDialogAvailableHeightObserver(
            window = window,
            view = view,
            decorFitsSystemWindows = { latestProperties.decorFitsSystemWindows },
            onAvailableHeightChanged = { updated -> observedAvailableHeight = updated },
        )
        host.setContentView(view)
        host.show()
        onDispose {
            detachHeightObserver()
            host.dismiss()
            view.disposeComposition()
        }
    }
}

/**
 * 将最新的弹窗方向、安全标志与宽度同步到原生窗口，并在参数未变化时跳过多余的 WindowManager 调用。
 *
 * @param host 承载弹窗的原生对话框实例。
 * @param view 弹窗内容的 Compose 宿主视图。
 * @param parent 调用方页面的根视图，用于计算宽度与继承 `FLAG_SECURE`。
 * @param properties 当前弹窗属性配置。
 * @param direction 当前布局方向。
 * @param inset 单侧水平外边距像素值。
 * @param appliedState 上一次已同步到窗口的配置缓存。
 */
private fun applyDialogWindowProperties(
    host: ComponentDialog,
    view: View,
    parent: View,
    properties: DialogProperties,
    direction: LayoutDirection,
    inset: Int,
    appliedState: DialogAppliedWindowState,
) {
    // 仅在布局方向变化时更新视图方向，避免触发无意义的树遍历。
    val targetLayoutDirection =
        if (direction == LayoutDirection.Rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
    if (view.layoutDirection != targetLayoutDirection) {
        view.layoutDirection = targetLayoutDirection
    }
    host.setCanceledOnTouchOutside(properties.dismissOnClickOutside)
    val window = requireNotNull(host.window)
    if (appliedState.decorFitsSystemWindows != properties.decorFitsSystemWindows) {
        WindowCompat.setDecorFitsSystemWindows(window, properties.decorFitsSystemWindows)
        appliedState.decorFitsSystemWindows = properties.decorFitsSystemWindows
    }
    // 解析安全策略，仅在结果切换时修改窗口标志位。
    val parentSecure = (parent.rootView.layoutParams as? WindowManager.LayoutParams)
        ?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE)?.let { value -> value != 0 }
        ?: false
    val secure = when (properties.securePolicy) {
        SecureFlagPolicy.SecureOn -> true
        SecureFlagPolicy.SecureOff -> false
        SecureFlagPolicy.Inherit -> parentSecure
    }
    if (appliedState.secure != secure) {
        window.setFlags(
            if (secure) WindowManager.LayoutParams.FLAG_SECURE else 0,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        appliedState.secure = secure
    }
    // 高度维持 WRAP_CONTENT 以贴合圆角窗口模糊轮廓，宽度仅在变化时通知 WindowManager。
    val targetWidth =
        if (properties.usePlatformDefaultWidth) ViewGroup.LayoutParams.WRAP_CONTENT
        else (parent.rootView.width - 2 * inset).coerceAtLeast(1)
    if (appliedState.width != targetWidth) {
        window.setLayout(targetWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
        appliedState.width = targetWidth
    }
}

/**
 * 监听弹窗原生窗口的 insets、键盘动画与旧版布局变化，并在可用高度变化时主动请求重测。
 *
 * @param window 弹窗原生窗口。
 * @param view 弹窗内容的 Compose 宿主视图。
 * @param decorFitsSystemWindows 读取当前 `decorFitsSystemWindows` 开关。
 * @param onAvailableHeightChanged 可用高度变化时的状态回调。
 * @return 用于在弹窗销毁前移除全部监听器的清理函数。
 */
private fun attachDialogAvailableHeightObserver(
    window: Window,
    view: View,
    decorFitsSystemWindows: () -> Boolean,
    onAvailableHeightChanged: (Int?) -> Unit,
): () -> Unit {
    val decor = window.decorView
    var lastHeight: Int? = null
    val syncAvailableHeight = {
        val updated = resolveDialogAvailableHeight(
            window = window,
            decorView = decor,
            decorFitsSystemWindows = decorFitsSystemWindows(),
        )
        if (updated != lastHeight) {
            lastHeight = updated
            onAvailableHeightChanged(updated)
            // 软键盘收起或屏幕可用区扩大后，主动请求原生窗口重测以恢复弹窗高度。
            if (view.isInLayout) {
                view.post { view.requestLayout() }
            } else {
                view.requestLayout()
            }
        }
    }
    // 同时监听 insets 派发与键盘动画结束，确保键盘展开和收起都能刷新可用高度上限。
    ViewCompat.setOnApplyWindowInsetsListener(decor) { target, insets ->
        val applied = ViewCompat.onApplyWindowInsets(target, insets)
        syncAvailableHeight()
        applied
    }
    ViewCompat.setWindowInsetsAnimationCallback(
        decor,
        object : WindowInsetsAnimationCompat.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            /**
             * 动画期间将原始窗口边衬继续分发给子视图。
             *
             * @param insets 当前帧的窗口边衬。
             * @param runningAnimations 正在运行的窗口边衬动画。
             * @return 继续传递给子视图的原始边衬。
             */
            override fun onProgress(
                insets: WindowInsetsCompat,
                runningAnimations: MutableList<WindowInsetsAnimationCompat>,
            ): WindowInsetsCompat = insets

            /**
             * 动画结束后按窗口最终尺寸重新计算可用高度。
             *
             * @param animation 已结束的窗口边衬动画。
             */
            override fun onEnd(animation: WindowInsetsAnimationCompat) {
                syncAvailableHeight()
            }
        },
    )
    // API 30 以下浮动弹窗的软键盘切换未必重新派发 insets，借助全局布局回调补齐可见高度同步。
    val legacyLayoutListener = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        ViewTreeObserver.OnGlobalLayoutListener { syncAvailableHeight() }.also { listener ->
            decor.viewTreeObserver.addOnGlobalLayoutListener(listener)
        }
    } else {
        null
    }
    syncAvailableHeight()
    return {
        if (legacyLayoutListener != null && decor.viewTreeObserver.isAlive) {
            decor.viewTreeObserver.removeOnGlobalLayoutListener(legacyLayoutListener)
        }
        ViewCompat.setWindowInsetsAnimationCallback(decor, null)
        ViewCompat.setOnApplyWindowInsetsListener(decor, null)
    }
}

/** 记录已应用到弹窗原生窗口的配置，跳过未变化时的重复 WindowManager 更新。 */
private class DialogAppliedWindowState {
    var decorFitsSystemWindows: Boolean? = null
    var secure: Boolean? = null
    var width: Int? = null
}

/** 为面板提供真实 Window，同时复用 ComposeView 的测量和输入连接。 */
private class DialogContentView(host: ComponentDialog) : AbstractComposeView(host.context),
    DialogWindowProvider {
    override val window: Window = requireNotNull(host.window)
    var dialogContent: @Composable () -> Unit = {}

    /** 内容继承调用页面的主题和已提交外观，不使用 Android 默认弹窗背景。 */
    @Composable
    override fun Content() = dialogContent()
}

/** 外侧点击只请求关闭，避免业务状态尚未更新时系统提前销毁窗口。 */
private class AppearanceDialog(context: Context, private val mOnDismissRequest: () -> Unit) :
    ComponentDialog(context, R.style.Theme_RPClient_Dialog) {
    /** 保留受控弹窗语义，真正销毁由组合的释放阶段负责。 */
    override fun cancel() = mOnDismissRequest()
}

/**
 * 结合真实可用显示高度与窗口外边距约束测量弹窗内容。
 * - `WRAP_CONTENT` 浮动弹窗在子视图触发 `requestLayout` 时，系统会先按无键盘高度预测量一次，
 *   若不按实时可用高度封顶，内部滚动容器会在预测量阶段将 `ScrollState.maxValue` 归零并重置滚动偏移。
 * - 从实时可用高度而非已缩放的 `constraints.maxHeight` 扣除 `inset`，避免二次测量重复收缩。
 */
@Composable
private fun DialogWindowContent(
    window: Window,
    decorFitsSystemWindows: Boolean,
    inset: Dp,
    observedAvailableHeight: Int?,
    content: @Composable () -> Unit,
) {
    val pixels = with(LocalDensity.current) { inset.roundToPx() * 2 }
    val inspection = LocalInspectionMode.current
    Layout(
        content = content,
        modifier = Modifier.semantics { dialog() },
    ) { measurables, constraints ->
        // 预览环境无真实 WindowMetrics，仅在真机与测试窗口中查询实时可用高度。
        val liveAvailableHeight = if (inspection) {
            null
        } else {
            resolveDialogAvailableHeight(
                window = window,
                decorView = window.decorView,
                decorFitsSystemWindows = decorFitsSystemWindows,
            )
        }
        val maximum = resolveDialogContentMaxHeight(
            constraints = constraints,
            insetPixels = pixels,
            availableHeight = liveAvailableHeight ?: observedAvailableHeight,
        )
        val childConstraints = constraints.copy(minHeight = 0, maxHeight = maximum)
        val children = measurables.map { measurable -> measurable.measure(childConstraints) }
        layout(
            width = children.maxOfOrNull { placeable -> placeable.width } ?: 0,
            height = children.maxOfOrNull { placeable -> placeable.height } ?: 0,
        ) {
            children.forEach { placeable -> placeable.placeRelative(x = 0, y = 0) }
        }
    }
}

/**
 * 查询弹窗所在窗口当前可用于内容排布的高度（已扣除系统栏、刘海与输入法区域）。
 * - API 30+ 直接读取 [WindowManager.getCurrentWindowMetrics]，不受 `WRAP_CONTENT` 预测量帧影响。
 * - 低版本回退至 `getWindowVisibleDisplayFrame`，尚未完成布局时返回 `null`。
 */
private fun resolveDialogAvailableHeight(
    window: Window,
    decorView: View,
    decorFitsSystemWindows: Boolean,
): Int? {
    if (!decorFitsSystemWindows) return null
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        // 使用窗口边界避开内容尚未完成测量时的临时高度。
        val metrics = window.windowManager.currentWindowMetrics
        val insets = metrics.windowInsets.getInsets(
            WindowInsets.Type.systemBars() or
                WindowInsets.Type.displayCutout() or
                WindowInsets.Type.ime(),
        )
        return (metrics.bounds.height() - insets.top - insets.bottom).takeIf { height -> height > 0 }
    }
    val visibleFrame = Rect()
    decorView.getWindowVisibleDisplayFrame(visibleFrame)
    return visibleFrame.height().takeIf { height -> height > 0 }
}

/**
 * 计算弹窗内容本次测量的最大允许高度。
 * - 已知窗口真实可用高度时，先扣除双倍外边距再与父约束取较小值，防止预测量放开高度或二次测量重复扣边距。
 * - 无法获取真实可用高度时，沿用父约束扣除双倍外边距的回退逻辑。
 *
 * @param constraints 当前 `Layout` 收到的父级约束。
 * @param insetPixels 上下总外边距像素值（`2 * windowInset`）。
 * @param availableHeight 当前扣除系统栏与软键盘后的窗口可用高度；不可用时为 `null`。
 * @return 内容子项可使用的最大高度像素值。
 */
internal fun resolveDialogContentMaxHeight(
    constraints: Constraints,
    insetPixels: Int,
    availableHeight: Int?,
): Int {
    val verticalInset = insetPixels.coerceAtLeast(0)
    if (availableHeight != null && availableHeight > 0) {
        // 父约束可能已含外边距，只从原始窗口可用高度扣除一次。
        val insetLimit = (availableHeight - verticalInset).coerceAtLeast(0)
        return if (constraints.hasBoundedHeight) {
            minOf(constraints.maxHeight, insetLimit)
        } else {
            insetLimit
        }
    }
    return if (constraints.hasBoundedHeight) {
        (constraints.maxHeight - verticalInset).coerceAtLeast(0)
    } else {
        constraints.maxHeight
    }
}
