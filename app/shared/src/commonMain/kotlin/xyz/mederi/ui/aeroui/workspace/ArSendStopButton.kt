package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ArrowUp
import compose.icons.feathericons.Square
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.input_send
import mederi.app.shared.generated.resources.input_stop
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArSendStopButton(
    hasContent: Boolean,
    isRunning: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    val colors = LocalArColors.current
    val showStop = isRunning && !hasContent
    val enabled = hasContent || showStop
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(if (enabled) colors.accentSolid else colors.bgSubtle)
            .clickable(enabled = enabled, onClick = if (showStop) onStop else onSend),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (showStop) FeatherIcons.Square else FeatherIcons.ArrowUp,
            contentDescription = stringResource(if (showStop) Res.string.input_stop else Res.string.input_send),
            tint = if (enabled) colors.onAccent else colors.textMuted,
            modifier = Modifier.size(size * 0.5f),
        )
    }
}
