package xyz.mederi.ui.aeroui.topbar

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_settings_topbar_assistant
import mederi.app.shared.generated.resources.ar_settings_topbar_work
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAppMode
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.math.roundToInt

/**
 * 顶栏核心双模式胶囊切换器（Segment Control）
 */
@Composable
fun ArTopBarSegmentControl(
    selectedMode: ArAppMode,
    onModeSelect: (ArAppMode) -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false
) {
    val colors = LocalArColors.current
    val progress by animateFloatAsState(
        targetValue = if (selectedMode == ArAppMode.CHAT) 0f else 1f,
        animationSpec = if (reducedMotion) snap() else spring(dampingRatio = 0.85f, stiffness = 400f)
    )
    val pillPadding = 3.dp
    val minTabWidth = 84.dp
    val minTabHeight = 28.dp

    Layout(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(colors.segmentTrack)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(999.dp))
            .padding(pillPadding),
        content = {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(colors.segmentPill)
                    .border(1.dp, colors.borderStrong, RoundedCornerShape(999.dp))
            )
            ArSegmentTab(
                label = stringResource(Res.string.ar_settings_topbar_assistant),
                selected = selectedMode == ArAppMode.CHAT,
                dotColor = if (selectedMode == ArAppMode.CHAT) colors.accent else colors.dotIdle,
                onClick = { onModeSelect(ArAppMode.CHAT) },
            )
            ArSegmentTab(
                label = stringResource(Res.string.ar_settings_topbar_work),
                selected = selectedMode == ArAppMode.AGENT,
                dotColor = if (selectedMode == ArAppMode.AGENT) colors.purple else colors.dotIdle,
                onClick = { onModeSelect(ArAppMode.AGENT) },
            )
        }
    ) { measurables, constraints ->
        val maxHalfWidth = (constraints.maxWidth / 2).coerceAtLeast(1)
        val naturalWidth = maxOf(
            minTabWidth.roundToPx(),
            measurables[1].maxIntrinsicWidth(constraints.maxHeight),
            measurables[2].maxIntrinsicWidth(constraints.maxHeight),
        ).coerceAtMost(maxHalfWidth)
        val naturalHeight = maxOf(
            minTabHeight.roundToPx(),
            measurables[1].maxIntrinsicHeight(naturalWidth),
            measurables[2].maxIntrinsicHeight(naturalWidth),
        )
        val tabConstraints = Constraints.fixed(naturalWidth, naturalHeight)
        val pill = measurables[0].measure(tabConstraints)
        val tab1 = measurables[1].measure(tabConstraints)
        val tab2 = measurables[2].measure(tabConstraints)
        val pillX = (naturalWidth * progress).roundToInt()

        layout(naturalWidth * 2, naturalHeight) {
            pill.placeRelative(pillX, 0)
            tab1.placeRelative(0, 0)
            tab2.placeRelative(naturalWidth, 0)
        }
    }
}

@Composable
private fun ArSegmentTab(
    label: String,
    selected: Boolean,
    dotColor: Color,
    onClick: () -> Unit,
) {
    val colors = LocalArColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = ArDimens.SpacingMd),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                color = if (selected) colors.textPrimary else colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
    }
}
