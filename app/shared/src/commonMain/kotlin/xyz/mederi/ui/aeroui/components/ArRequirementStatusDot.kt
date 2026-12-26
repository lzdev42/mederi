package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 需求看板状态圆点
 */
@Composable
fun ArRequirementStatusDot(
    status: ArRequirementStatus,
    modifier: Modifier = Modifier,
    size: Dp = 6.5.dp
) {
    val colors = LocalArColors.current
    val dotColor = when (status) {
        ArRequirementStatus.BACKLOG -> colors.dotTodo
        ArRequirementStatus.IN_PROGRESS -> colors.blue
        ArRequirementStatus.IN_REVIEW -> colors.amber
        ArRequirementStatus.BLOCKED -> colors.purple
        ArRequirementStatus.FAILED -> colors.dotError
        ArRequirementStatus.DONE -> colors.dotDone
        ArRequirementStatus.VOIDED -> colors.dotIdle
        ArRequirementStatus.NONE -> colors.dotTodo
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(dotColor)
    )
}
