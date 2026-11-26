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
    modifier: Modifier = Modifier,
    height: Dp = 4.5.dp
) {
    val colors = LocalArColors.current
    val total = doneWeight + progressWeight + reviewWeight + backlogWeight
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
