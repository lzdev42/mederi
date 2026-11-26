package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_resize
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArDockResizeHandle(
    dragging: Boolean,
    onDragState: (Boolean) -> Unit,
    onResize: (Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    val label = stringResource(Res.string.ar_dock_resize)
    val density = LocalDensity.current
    val drag = rememberDraggableState { delta -> onResize(with(density) { -delta.toDp() }) }
    Box(
        modifier = modifier.width(10.dp).fillMaxHeight()
            .semantics { contentDescription = label }
            .pointerHoverIcon(PointerIcon.Crosshair)
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> onResize(24.dp)
                    Key.DirectionRight -> onResize(-24.dp)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable()
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                onDragStarted = { onDragState(true) },
                onDragStopped = { onDragState(false) },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.width(3.dp).height(28.dp)
                .background(if (dragging) colors.accentStrong else colors.borderStrong, CircleShape),
        )
    }
}
