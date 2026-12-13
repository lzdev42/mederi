package xyz.emuci.markdown.renderer.internal.selection

import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollDispatcher
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.isActive

/** 裁切判定容差（px）：圆角/抗锯齿造成的亚像素裁切不算"内容溢出可见区"。 */
private const val CLIP_TOLERANCE_PX = 1f

/** 某条 markdown 的自动滚动方向许可：只有内容确实溢出了可见边的那一侧才允许滚。 */
internal data class SelectionScrollAllowance(
    val allowUpward: Boolean,
    val allowDownward: Boolean,
)

/**
 * 计算自动滚动允许的方向。
 *
 * 静态模式（`enableScroll = false`，如嵌在宿主消息列表的 item 里）下根节点的 boundsInWindow
 * 会被祖先列表裁切：内容完整可见时，气泡自身的上下边缘不是阅读视口边缘——指针刚进气泡末尾
 * 就带动外层列表滚动是错误行为。因此只有内容真的溢出可见区的那一侧才允许滚。
 *
 * 内部 LazyColumn 模式（`enableScroll = true`）下根节点本身就是视口、内容在容器内部虚拟化，
 * 恒定双向允许（保持原有行为）。
 */
internal fun selectionScrollAllowance(
    contentTop: Float,
    contentBottom: Float,
    visibleTop: Float,
    visibleBottom: Float,
    enableScroll: Boolean,
): SelectionScrollAllowance {
    if (enableScroll) return SelectionScrollAllowance(allowUpward = true, allowDownward = true)
    return SelectionScrollAllowance(
        allowUpward = contentTop < visibleTop - CLIP_TOLERANCE_PX,
        allowDownward = contentBottom > visibleBottom + CLIP_TOLERANCE_PX,
    )
}

/** 纯几何速度函数：选区只在可见阅读区上下边缘滚动，区外速度封顶；方向许可关闭的一侧恒为 0。 */
internal fun selectionAutoScrollVelocity(
    pointerY: Float,
    viewportTop: Float,
    viewportBottom: Float,
    edgeSize: Float,
    maxSpeed: Float,
    allowUpward: Boolean = true,
    allowDownward: Boolean = true,
): Float {
    if (viewportBottom <= viewportTop || edgeSize <= 0f) return 0f
    val edge = minOf(edgeSize, (viewportBottom - viewportTop) / 2f)
    return when {
        allowUpward && pointerY < viewportTop + edge ->
            -maxSpeed * ((viewportTop + edge - pointerY) / edge).coerceIn(0f, 1f)
        allowDownward && pointerY > viewportBottom - edge ->
            maxSpeed * ((pointerY - viewportBottom + edge) / edge).coerceIn(0f, 1f)
        else -> 0f
    }
}

/**
 * 和手势分离的逐帧选区滚动。指针保持窗口坐标，内容滚动时不需要等待新的 move 事件。
 * 自己的 LazyColumn 先消费；剩余量按 nested-scroll 协议传给宿主列表。
 */
@Composable
internal fun SelectionAutoScrollHost(
    controller: MarkdownSelectionController,
    lazyListState: LazyListState,
    enableScroll: Boolean,
    dispatcher: NestedScrollDispatcher,
) {
    val density = LocalDensity.current
    val edgeSize = with(density) { 48.dp.toPx() }
    val maxSpeed = with(density) { 1000.dp.toPx() }
    val dragging = controller.state.dragPointerInWindow != null
    LaunchedEffect(controller, lazyListState, enableScroll, dispatcher, dragging, edgeSize, maxSpeed) {
        if (!dragging) return@LaunchedEffect
        var lastFrame = withFrameNanos { it }
        while (isActive) {
            val frame = withFrameNanos { it }
            val seconds = ((frame - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrame = frame
            val pointer = controller.state.dragPointerInWindow ?: break
            val root = controller.registry.rootCoordinates?.takeIf { it.isAttached } ?: break
            // boundsInWindow 会裁掉祖先列表的不可见区域，不能用整个长文 item 的高度。
            val visible = root.boundsInWindow()
            if (visible.width <= 0f || visible.height <= 0f) continue
            // 内容完整矩形（window 坐标）与裁切后的可见矩形分开算：
            // 只有内容真的溢出可见边的那一侧才允许自动滚，完整可见的气泡边缘不算视口边缘。
            val contentTop = root.positionInWindow().y
            val allowance = selectionScrollAllowance(
                contentTop = contentTop,
                contentBottom = contentTop + root.size.height,
                visibleTop = visible.top,
                visibleBottom = visible.bottom,
                enableScroll = enableScroll,
            )
            val velocity = selectionAutoScrollVelocity(
                pointerY = pointer.y,
                viewportTop = visible.top,
                viewportBottom = visible.bottom,
                edgeSize = edgeSize,
                maxSpeed = maxSpeed,
                allowUpward = allowance.allowUpward,
                allowDownward = allowance.allowDownward,
            )
            if (velocity == 0f) continue
            // nested scroll 的 offset 是手指移动方向，与 scrollBy 的内容前进方向相反。
            val available = Offset(0f, -velocity * seconds)
            val preConsumed = dispatcher.dispatchPreScroll(available, NestedScrollSource.UserInput)
            val afterPre = available - preConsumed
            val ownConsumed = if (enableScroll) lazyListState.scrollBy(-afterPre.y) else 0f
            dispatcher.dispatchPostScroll(
                consumed = Offset(0f, -ownConsumed),
                available = Offset(0f, afterPre.y + ownConsumed),
                source = NestedScrollSource.UserInput,
            )
            // 先等待本帧布局更新坐标表，下一帧即使鼠标不动也会扩大逻辑选区。
            withFrameNanos { }
            val latestPointer = controller.state.dragPointerInWindow ?: break
            val latestRoot = controller.registry.rootCoordinates?.takeIf { it.isAttached } ?: break
            if (controller.state.isHandleDrag) {
                controller.dragSelectionHandleToRootLocal(latestRoot.windowToLocal(latestPointer))
            } else {
                controller.extendSelectionTo(latestPointer)
            }
        }
    }
}
