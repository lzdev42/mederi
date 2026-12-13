package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 多段彩色进度条
 */
@Composable
fun ArSegmentedProgress(
    doneWeight: Float,
    progressWeight: Float,
    reviewWeight: Float,
    backlogWeight: Float,
    /** 受阻（BLOCKED）权重；默认 0f 保持旧调用方行为 */
    blockedWeight: Float = 0f,
    /** 失败（FAILED）权重；默认 0f 保持旧调用方行为 */
    failedWeight: Float = 0f,
    modifier: Modifier = Modifier,
    height: Dp = 4.5.dp
) {
    val colors = LocalArColors.current
    val total = doneWeight + progressWeight + reviewWeight + blockedWeight + failedWeight + backlogWeight
    val safeTotal = if (total <= 0f) 1f else total

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(colors.borderSubtle),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (doneWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(doneWeight / safeTotal)
                    .height(height)
                    .background(colors.dotDone)
            )
        }
        if (progressWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(progressWeight / safeTotal)
                    .height(height)
                    .background(colors.blue)
            )
        }
        if (reviewWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(reviewWeight / safeTotal)
                    .height(height)
                    .background(colors.amber)
            )
        }
        if (blockedWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(blockedWeight / safeTotal)
                    .height(height)
                    .background(colors.purple)
            )
        }
        if (failedWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(failedWeight / safeTotal)
                    .height(height)
                    .background(colors.dotError)
            )
        }
        if (backlogWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(backlogWeight / safeTotal)
                    .height(height)
                    .background(colors.textMuted.copy(alpha = 0.4f))
            )
        }
    }
}
