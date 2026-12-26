package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Agent 状态圆点。
 *
 * RUNNING：单色 alpha 呼吸（1200ms 反向，完整 2400ms 周期，与任务运行统一周期一致）；
 * [reducedMotion] = true 时退化为静态实心圆点；其余状态始终静态实心圆点。
 */
@Composable
fun ArAgentStatusIndicator(
    status: ArAgentStatus,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp,
    reducedMotion: Boolean = false,
) {
    val colors = LocalArColors.current

    if (status == ArAgentStatus.RUNNING) {
        val alpha = if (reducedMotion) {
            1f
        } else {
            val transition = rememberInfiniteTransition(label = "ar-agent-running-breath")
            val breath by transition.animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(
                        durationMillis = AR_BORDER_BEAM_DURATION_MILLIS / 2,
                        easing = FastOutSlowInEasing,
                    ),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "ar-agent-running-breath-alpha",
            )
            breath
        }
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(colors.dotWorking.copy(alpha = alpha))
        )
    } else {
        val dotColor = when (status) {
            ArAgentStatus.RUNNING -> colors.dotWorking
            ArAgentStatus.SUCCESS -> colors.dotDone
            ArAgentStatus.FAILED -> colors.dotError
            ArAgentStatus.CANCELLED -> colors.textMuted
        }
        Box(
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .background(dotColor)
        )
    }
}
