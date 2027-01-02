package xyz.mederi.ui.aeroui.components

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 图标微按钮
 */
@Composable
fun ArIconButton(
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    size: ArControlSize = ArControlSize.M,
    tint: Color = LocalArColors.current.textMuted,
    backgroundColor: Color = Color.Transparent,
    shape: Shape = RoundedCornerShape(size.radius),
) {
    Box(
        modifier = modifier
            .size(size.height)
            .clip(shape)
            .background(backgroundColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(size.iconSize)
        )
    }
}
