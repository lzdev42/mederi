package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 背景环境漫反射
 */
@Composable
fun ArAmbientGlow(
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    BoxWithConstraints(
        modifier = modifier.fillMaxSize()
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.glow1, Color.Transparent),
                        center = Offset(widthPx * 0.10f, heightPx * 0.04f),
                        radius = maxOf(widthPx, heightPx) * 0.65f
                    )
                )
                .background(
                    Brush.radialGradient(
                        colors = listOf(colors.glow2, Color.Transparent),
                        center = Offset(widthPx * 0.88f, heightPx * 0.12f),
                        radius = maxOf(widthPx, heightPx) * 0.55f
                    )
                )
        )
    }
}
