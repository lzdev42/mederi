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
 * 其余状态始终静态实心圆点。
 *
 * [breathing] = false 时 RUNNING 也画静态实心圆点：宿主行已经整行扫光（运行态底色扫光），
 * 同一行不能再叠加第二个循环（规范：文字和单行图标不叠加循环）。
 */
@Composable
fun ArAgentStatusIndicator(
    status: ArAgentStatus,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp,
    breathing: Boolean = true,
) {
    val colors = LocalArColors.current

    if (status == ArAgentStatus.RUNNING && breathing) {
        val transition = rememberInfiniteTransition(label = "ar-agent-running-breath")
        val alpha by transition.animateFloat(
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
