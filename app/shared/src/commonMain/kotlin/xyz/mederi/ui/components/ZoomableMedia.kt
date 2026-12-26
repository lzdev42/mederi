package xyz.mederi.ui.components

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange

/**
 * 图片手势缩放的纯状态：缩放区间 [minScale, maxScale]，平移不限边界。
 *
 * 用 Compose 状态委托持有，jvmTest 可在无组合环境下直接构造并断言。
 */
class ZoomableState(
    val minScale: Float = 0.2f,
    val maxScale: Float = 8f,
) {
    var scale: Float by mutableFloatStateOf(1f)

    var offset: Offset by mutableStateOf(Offset.Zero)

    /** 以 [pointerFromCenter]（相对容器中心）为锚点缩放，保持指针下的内容点不动。 */
    fun zoomAt(pointerFromCenter: Offset, factor: Float) {
        val newScale = (scale * factor).coerceIn(minScale, maxScale)
        val safeScale = if (scale == 0f) 1f else scale
        offset = pointerFromCenter - (pointerFromCenter - offset) * (newScale / safeScale)
        scale = newScale
    }

    fun pan(delta: Offset) {
        offset += delta
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }
}

/**
 * 可滚轮缩放 / 拖拽平移 / 双击复位的内容容器。
 *
 * 单击不消费，外层 clickable（如点遮罩关闭）的语义保持不变。
 */
@Composable
fun ZoomableMedia(
    modifier: Modifier = Modifier,
    state: ZoomableState = remember { ZoomableState() },
    content: @Composable () -> Unit,
) {
    Box(
        modifier
            .graphicsLayer {
                scaleX = state.scale
                scaleY = state.scale
                translationX = state.offset.x
                translationY = state.offset.y
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            // Compose 1.13 把 position/scrollDelta 移到了 PointerInputChange 上
                            val change = event.changes.firstOrNull() ?: continue
                            val delta = change.scrollDelta.y
                            val factor = if (delta < 0f) 1.25f else 0.8f
                            state.zoomAt(
                                change.position - Offset(size.width / 2f, size.height / 2f),
                                factor,
                            )
                        }
                    }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ -> state.pan(change.positionChange()) }
            }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = { state.reset() })
            },
    ) {
        content()
    }
}
