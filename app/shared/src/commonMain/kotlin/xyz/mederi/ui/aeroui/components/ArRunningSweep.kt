package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * AeroUI 运行中底色扫光：一整行缓慢来回的一道淡色渐变带（[tint] 14% 不透明度）。
 *
 * 与左栏会话行「进行中」的扫光共用同一进度与同一画法（[runningSweepProgress] /
 * [drawRunningSweep]），所以两处运行态观感一致：3200ms FastOutSlowIn 往返，
 * 带宽 2×行宽 60%，由右向左再折返。只画在自身尺寸范围内，不改变布局。
 *
 * - [enabled] = false：零开销直通（不建循环动画、不绘制）。
 */
@Composable
internal fun Modifier.arRunningSweep(
    enabled: Boolean,
    tint: Color,
): Modifier {
    // enabled=false 已在上面直通，这里必非空；`:? return this` 只为满足可空类型检查
    val progress = runningSweepProgress(enabled) ?: return this
    return drawBehind {
        drawRunningSweep(progress.value, tint)
    }
}

/** 扫光进度 0↔1 往返（3200ms FastOutSlowIn Reverse）；[enabled] = false 时不建循环动画，返回 null。 */
@Composable
internal fun runningSweepProgress(enabled: Boolean): State<Float>? {
    if (!enabled) return null
    val transition = rememberInfiniteTransition(label = "ar-running-sweep")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "ar-running-sweep-progress",
    )
}

/** 按 [progress] 0↔1 在当前尺寸上画一道淡色渐变带。 */
internal fun DrawScope.drawRunningSweep(progress: Float, tint: Color) {
    val bandHalf = size.width * 0.6f
    val center = size.width * (1.1f - 1.2f * progress)
    drawRect(
        brush = Brush.horizontalGradient(
            colors = listOf(Color.Transparent, tint.copy(alpha = 0.14f), Color.Transparent),
            startX = center - bandHalf,
            endX = center + bandHalf,
        ),
        topLeft = Offset.Zero,
        size = Size(size.width, size.height),
    )
}
