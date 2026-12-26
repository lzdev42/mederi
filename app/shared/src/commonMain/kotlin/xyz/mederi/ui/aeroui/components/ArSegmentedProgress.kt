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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 三段式需求进度条：待处理 / 处理中 / 已完成。
 *
 * 三段从左到右按看板列的推进顺序排列（待处理 → 处理中 → 已完成），与看板三列同色同序：
 * 待处理取 [xyz.mederi.ui.aeroui.theme.ArColors.dotTodo]、处理中取 blue、已完成取 dotDone。
 *
 * BLOCKED / FAILED / IN_REVIEW 是进程内的子状态，由调用方归并进这三段，不单独占色。
 */
@Composable
fun ArSegmentedProgress(
    doneWeight: Float,
    doingWeight: Float,
    todoWeight: Float,
    modifier: Modifier = Modifier,
    height: Dp = 4.5.dp
) {
    val colors = LocalArColors.current
    val total = doneWeight + doingWeight + todoWeight
    val safeTotal = if (total <= 0f) 1f else total

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(colors.borderSubtle)
            .testTag("ar-segmented-progress"),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (todoWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(todoWeight / safeTotal)
                    .height(height)
                    .background(colors.dotTodo)
                    .testTag("ar-segmented-progress-todo")
            )
        }
        if (doingWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(doingWeight / safeTotal)
                    .height(height)
                    .background(colors.blue)
                    .testTag("ar-segmented-progress-doing")
            )
        }
        if (doneWeight > 0f) {
            Box(
                modifier = Modifier
                    .weight(doneWeight / safeTotal)
                    .height(height)
                    .background(colors.dotDone)
                    .testTag("ar-segmented-progress-done")
            )
        }
    }
}
