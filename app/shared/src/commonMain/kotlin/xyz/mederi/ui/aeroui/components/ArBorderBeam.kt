package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

/** 轮廓转光周期（毫秒）：与任务运行统一动效周期一致。 */
internal const val AR_BORDER_BEAM_DURATION_MILLIS = 2400

/** 光带长度占整圈比例（拖尾长度）。 */
private const val AR_BORDER_BEAM_LENGTH_FRACTION = 0.35f

/**
 * AeroUI 运行中轮廓转光：沿 [shape] 外框 360° 环绕旋转的一束拖尾光带（约 2.4s 一圈）。
 *
 * - [enabled] = false：零开销直通（不创建循环动画、不额外绘制），静态边框留给宿主容器；
 * - [reducedMotion] = true：不创建无限循环，只画一圈静态强调边框；
 * - 默认状态：sweep 渐变被裁到边框环内，随旋转角绕轮廓运动。
 *
 * 实现与旧 UI 退役的 `borderBeam` 同源（sweep 渐变 + 边框环裁剪 + rotate），但独立在
 * ArUI 组件目录内，不改动旧 UI 的 `WorkingAnimations` 统一动效策略。
 */
@Composable
internal fun Modifier.arBorderBeam(
    enabled: Boolean,
    shape: Shape,
    primaryColor: Color,
    secondaryColor: Color,
    reducedMotion: Boolean = false,
    durationMillis: Int = AR_BORDER_BEAM_DURATION_MILLIS,
    strokeWidth: Dp = 1.5.dp,
    beamLengthFraction: Float = AR_BORDER_BEAM_LENGTH_FRACTION,
): Modifier {
    if (!enabled) return this
    if (reducedMotion) return border(strokeWidth, primaryColor.copy(alpha = 0.55f), shape)

    val transition = rememberInfiniteTransition(label = "ar-border-beam")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ar-border-beam-angle",
    )
    val highlightColor = lerp(secondaryColor, Color.White, 0.5f)

    return drawWithCache {
        val strokePx = strokeWidth.toPx()
        val ringPath = when (val outline = shape.createOutline(size, layoutDirection, this)) {
            is Outline.Rounded -> {
                val rr = outline.roundRect
                val outer = Path().apply { addRoundRect(rr) }
                val inner = Path().apply {
                    addRoundRect(
                        RoundRect(
                            left = rr.left + strokePx,
                            top = rr.top + strokePx,
                            right = (rr.right - strokePx).coerceAtLeast(rr.left + strokePx),
                            bottom = (rr.bottom - strokePx).coerceAtLeast(rr.top + strokePx),
                            topLeftCornerRadius = CornerRadius(
                                (rr.topLeftCornerRadius.x - strokePx).coerceAtLeast(0f),
                                (rr.topLeftCornerRadius.y - strokePx).coerceAtLeast(0f),
                            ),
                            topRightCornerRadius = CornerRadius(
                                (rr.topRightCornerRadius.x - strokePx).coerceAtLeast(0f),
                                (rr.topRightCornerRadius.y - strokePx).coerceAtLeast(0f),
                            ),
                            bottomRightCornerRadius = CornerRadius(
                                (rr.bottomRightCornerRadius.x - strokePx).coerceAtLeast(0f),
                                (rr.bottomRightCornerRadius.y - strokePx).coerceAtLeast(0f),
                            ),
                            bottomLeftCornerRadius = CornerRadius(
                                (rr.bottomLeftCornerRadius.x - strokePx).coerceAtLeast(0f),
                                (rr.bottomLeftCornerRadius.y - strokePx).coerceAtLeast(0f),
                            ),
                        ),
                    )
                }
                Path().apply { op(outer, inner, PathOperation.Difference) }
            }
            is Outline.Rectangle -> {
                val outer = Path().apply { addRect(outline.rect) }
                val inner = Path().apply {
                    addRect(
                        Rect(
                            left = outline.rect.left + strokePx,
                            top = outline.rect.top + strokePx,
                            right = (outline.rect.right - strokePx).coerceAtLeast(outline.rect.left + strokePx),
                            bottom = (outline.rect.bottom - strokePx).coerceAtLeast(outline.rect.top + strokePx),
                        ),
                    )
                }
                Path().apply { op(outer, inner, PathOperation.Difference) }
            }
            is Outline.Generic -> outline.path
        }
        val center = Offset(size.width / 2f, size.height / 2f)
        val sweepBrush = Brush.sweepGradient(
            0.0f to Color.Transparent,
            (1f - beamLengthFraction) to Color.Transparent,
            (1f - beamLengthFraction * 0.45f) to primaryColor.copy(alpha = 0.45f),
            (1f - beamLengthFraction * 0.12f) to secondaryColor,
            1.0f to highlightColor,
            center = center,
        )
        val radius = max(size.width, size.height) * 1.5f
        onDrawWithContent {
            drawContent()
            clipPath(ringPath) {
                rotate(degrees = angle, pivot = center) {
                    drawCircle(brush = sweepBrush, radius = radius, center = center)
                }
            }
        }
    }
}
