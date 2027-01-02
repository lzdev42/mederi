package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 需求状态语义色唯一映射：看板列圆点、卡片徽章与详情页状态标签都取这份，随主题变色。
 */
@Composable
fun ArRequirementStatus.arStatusColor(): Color {
    val colors = LocalArColors.current
    return when (this) {
        ArRequirementStatus.BACKLOG -> colors.dotTodo
        ArRequirementStatus.IN_PROGRESS -> colors.blue
        ArRequirementStatus.IN_REVIEW -> colors.amber
        ArRequirementStatus.BLOCKED -> colors.purple
        ArRequirementStatus.FAILED -> colors.dotError
        ArRequirementStatus.DONE -> colors.dotDone
        ArRequirementStatus.VOIDED -> colors.dotIdle
        ArRequirementStatus.NONE -> colors.dotTodo
    }
}

/**
 * 需求看板状态圆点
 */
@Composable
fun ArRequirementStatusDot(
    status: ArRequirementStatus,
    modifier: Modifier = Modifier,
    size: Dp = 6.5.dp
) {
    val dotColor = status.arStatusColor()

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(dotColor)
    )
}
