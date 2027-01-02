package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import xyz.mederi.ui.aeroui.theme.LocalArColors

/** Aero 紧凑滑块：固定 24.dp 高，点击与拖拽均可调整 [value]。 */
@Composable
internal fun ArSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
) {
    val colors = LocalArColors.current
    var widthPx by remember { mutableStateOf(0f) }
    val thumbHalfPx = with(LocalDensity.current) { 6.dp.toPx() }
    val span = valueRange.endInclusive - valueRange.start
    val fraction = if (span <= 0f) 0f else ((value - valueRange.start) / span).coerceIn(0f, 1f)

    fun update(x: Float) {
        if (widthPx <= 0f) return
        val f = (x / widthPx).coerceIn(0f, 1f)
        onValueChange(valueRange.start + f * span)
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(24.dp)
            .testTag("ar-slider")
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange) }
            .onSizeChanged { widthPx = it.width.toFloat() }
            .then(
                if (enabled) {
                    Modifier
                        .pointerInput(Unit) { detectTapGestures { offset -> update(offset.x) } }
                        .pointerInput(Unit) { detectDragGestures { change, _ -> update(change.position.x) } }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.borderSubtle),
        )
        Box(
            Modifier
                .fillMaxWidth(fraction)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (enabled) colors.accent else colors.textMuted),
        )
        Box(
            Modifier
                .offset { IntOffset((fraction * widthPx - thumbHalfPx).roundToInt(), 0) }
                .size(12.dp)
                .clip(CircleShape)
                .background(if (enabled) colors.accentStrong else colors.textMuted),
        )
    }
}
