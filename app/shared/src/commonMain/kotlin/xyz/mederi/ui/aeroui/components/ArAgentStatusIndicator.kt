package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Agent 状态指示圆点或微旋转图标
 */
@Composable
fun ArAgentStatusIndicator(
    status: ArAgentStatus,
    modifier: Modifier = Modifier,
    size: Dp = 10.dp
) {
    val colors = LocalArColors.current

    if (status == ArAgentStatus.RUNNING) {
        val infiniteTransition = rememberInfiniteTransition()
        val angle by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(1800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            )
        )
        Box(
            modifier = modifier
                .size(size)
                .rotate(angle)
                .border(1.8.dp, colors.dotWorking, CircleShape)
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
