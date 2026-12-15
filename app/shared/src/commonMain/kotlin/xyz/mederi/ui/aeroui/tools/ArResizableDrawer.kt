package xyz.mederi.ui.aeroui.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.theme.advanceDragWidth
import xyz.mederi.ui.aeroui.theme.quantizeDockWidth

/**
 * 抽屉/停靠侧：START = 左缘（自左滑入、内缘在右侧），END = 右缘（自右滑入、内缘在左侧）。
 */
enum class ArDrawerSide { START, END }

/**
 * 通用可拖拽宽度 overlay 抽屉：遮罩 + 方向滑入 + 内缘拖拽改宽。
 *
 * 内容只给内容区，容器负责壳（背景、边框、方向圆角、内边距、手柄）。
 * 宽度两种持有形态：
 * - 内部持有：[widthKey] 为键的 rememberSaveable 宽度状态（null 时为普通内部状态），拖拽直接写入；
 * - 宿主托管：[hostedWidth] 非空时以宿主宽度为准（忽略内部状态），拖拽结果经 [onWidthChange] 回写。
 * 两种形态的实际宽度都经 quantizeDockWidth 量化并钳制到 [minWidth]..min([maxWidth], 屏幕宽)。
 *
 * 拖动态：内部 [resizing] 与宿主 [dragging] 或运算，拖拽中/减动效时宽度动画走 snap。
 */
@Composable
fun ArResizableDrawer(
    visible: Boolean,
    onClose: () -> Unit,
    side: ArDrawerSide = ArDrawerSide.END,
    initialWidth: Dp = ArDimens.TaskDrawerWidth,
    minWidth: Dp = initialWidth.coerceAtMost(320.dp).coerceAtLeast(240.dp),
    maxWidth: Dp = ArDimens.TaskDrawerWidth * 2,
    widthKey: String? = null,
    hostedWidth: Dp? = null,
    onWidthChange: ((Dp) -> Unit)? = null,
    dragging: Boolean = false,
    onDraggingChange: ((Boolean) -> Unit)? = null,
    reducedMotion: Boolean = false,
    scrim: Boolean = true,
    contentPadding: Dp = ArDimens.SpacingXl,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalArColors.current

    var internalWidth by rememberSaveable(widthKey) { mutableStateOf<Float?>(null) }
    var resizing by remember { mutableStateOf(false) }
    // 拖拽期原始宽度（未量化）：拖动中宽度只跟指针走，松手才量化提交，
    // 否则每帧量化会吞掉亚步进 delta，手柄越拖越偏离指针（不跟手/飘逸）。
    var dragWidth by remember { mutableStateOf<Dp?>(null) }
    val effectiveDragging = resizing || dragging

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        // 屏幕宽上限：overlay 根容器的约束宽（无限约束时为 Dp.Infinity，参与 minOf 无副作用）。
        val screenMaxWidth = this.maxWidth
        val effectiveMaxWidth = if (screenMaxWidth.value.isFinite()) {
            minOf(maxWidth, screenMaxWidth)
        } else {
            maxWidth
        }
        val effectiveMinWidth = minWidth.coerceAtMost(effectiveMaxWidth)
        val committedWidth = (hostedWidth ?: internalWidth?.dp ?: initialWidth)
            .coerceIn(effectiveMinWidth, effectiveMaxWidth)
        val currentWidth = dragWidth ?: committedWidth
        val animatedWidth by animateDpAsState(
            targetValue = currentWidth,
            animationSpec = if (effectiveDragging || reducedMotion) snap() else spring(
                stiffness = Spring.StiffnessMediumLow,
                dampingRatio = Spring.DampingRatioNoBouncy,
            ),
            label = "ArResizableDrawer width",
        )
        // 拖动中直接取原始宽度：动画即使在 snap 下也占一帧，跟手路径不经过它。
        val renderedWidth = dragWidth ?: animatedWidth

        val onResize: (Dp) -> Unit = { change ->
            val activeDragWidth = dragWidth
            if (activeDragWidth != null) {
                dragWidth = advanceDragWidth(activeDragWidth, change, effectiveMinWidth, effectiveMaxWidth)
            } else {
                // 非拖动路径（键盘步进等）：直接量化提交。
                val nextWidth = quantizeDockWidth(committedWidth, change, effectiveMinWidth, effectiveMaxWidth)
                if (hostedWidth != null) {
                    onWidthChange?.invoke(nextWidth)
                } else {
                    internalWidth = nextWidth.value
                }
            }
        }
        val onDragState: (Boolean) -> Unit = { isDragging ->
            if (isDragging) {
                if (dragWidth == null) dragWidth = committedWidth
                resizing = true
            } else {
                val raw = dragWidth
                if (raw != null) {
                    val committed = quantizeDockWidth(raw, 0.dp, effectiveMinWidth, effectiveMaxWidth)
                    if (hostedWidth != null) {
                        onWidthChange?.invoke(committed)
                    } else {
                        internalWidth = committed.value
                    }
                }
                dragWidth = null
                resizing = false
            }
            onDraggingChange?.invoke(isDragging)
        }

        if (scrim) {
            AnimatedVisibility(
                visible = visible,
                modifier = Modifier.fillMaxSize(),
                enter = if (reducedMotion) EnterTransition.None else fadeIn(tween(180)),
                exit = if (reducedMotion) ExitTransition.None else fadeOut(tween(150)),
            ) {
                Box(
                    Modifier.fillMaxSize()
                        .background(colors.bgBase.copy(alpha = 0.5f))
                        .clickable(onClick = onClose),
                )
            }
        }

        AnimatedVisibility(
            visible = visible,
            modifier = Modifier.align(if (side == ArDrawerSide.END) Alignment.CenterEnd else Alignment.CenterStart),
            enter = if (reducedMotion) {
                EnterTransition.None
            } else {
                slideInHorizontally(tween(220)) { offset -> if (side == ArDrawerSide.END) offset else -offset } +
                    fadeIn(tween(180))
            },
            exit = if (reducedMotion) {
                ExitTransition.None
            } else {
                slideOutHorizontally(tween(190)) { offset -> if (side == ArDrawerSide.END) offset else -offset } +
                    fadeOut(tween(150))
            },
        ) {
            val shape = if (side == ArDrawerSide.END) {
                RoundedCornerShape(topStart = ArDimens.RadiusLg, bottomStart = ArDimens.RadiusLg)
            } else {
                RoundedCornerShape(topEnd = ArDimens.RadiusLg, bottomEnd = ArDimens.RadiusLg)
            }
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(renderedWidth)
                    .clip(shape)
                    .background(colors.bgSurfaceStrong, shape)
                    .border(
                        width = ArDimens.BorderThin,
                        color = colors.borderStrong,
                        shape = shape,
                    )
                    .clickable(enabled = false) {},
            ) {
                Box(Modifier.fillMaxSize().padding(contentPadding)) {
                    content()
                }
                ArDockResizeHandle(
                    dragging = effectiveDragging,
                    onDragState = onDragState,
                    onResize = onResize,
                    modifier = Modifier
                        .align(if (side == ArDrawerSide.END) Alignment.CenterStart else Alignment.CenterEnd)
                        .testTag("ar-resizable-drawer-handle"),
                    side = side,
                )
            }
        }
    }
}

/**
 * 停靠形态定宽盒：宿主已持有（并动画）宽度，本组件只提供
 * 方向圆角裁剪 + 边框 + 内缘拖拽手柄 + 内容槽，不含遮罩/内边距。
 */
@Composable
fun ArResizableDockPane(
    width: Dp,
    side: ArDrawerSide = ArDrawerSide.END,
    showHandle: Boolean = true,
    dragging: Boolean,
    onDraggingChange: (Boolean) -> Unit,
    onResize: (Dp) -> Unit,
    borderColor: Color,
    modifier: Modifier = Modifier,
    clipToBounds: Boolean = true,
    content: @Composable () -> Unit,
) {
    val shape = if (side == ArDrawerSide.END) {
        RoundedCornerShape(topStart = ArDimens.RadiusLg)
    } else {
        RoundedCornerShape(topEnd = ArDimens.RadiusLg)
    }
    Box(
        modifier = modifier
            .width(width)
            .fillMaxHeight()
            .clip(shape)
            .border(ArDimens.BorderThin, borderColor, shape)
            .then(if (clipToBounds) Modifier.clipToBounds() else Modifier),
    ) {
        content()
        if (showHandle) {
            ArDockResizeHandle(
                dragging = dragging,
                onDragState = onDraggingChange,
                onResize = onResize,
                modifier = Modifier
                    .align(if (side == ArDrawerSide.END) Alignment.CenterStart else Alignment.CenterEnd)
                    .testTag("ar-resizable-drawer-handle"),
                side = side,
            )
        }
    }
}
