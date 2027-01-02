package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArColors
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

enum class ArButtonVariant {
    PRIMARY,
    OUTLINE,
    GHOST
}

internal data class ArButtonColors(
    val background: Color,
    val text: Color,
    val border: Color?,
)

internal fun arButtonColors(
    variant: ArButtonVariant,
    enabled: Boolean,
    colors: ArColors,
): ArButtonColors = when (variant) {
    ArButtonVariant.PRIMARY -> if (enabled) {
        ArButtonColors(colors.accentSolid, colors.onAccent, null)
    } else {
        ArButtonColors(colors.bgSubtle, colors.textMuted, null)
    }
    ArButtonVariant.OUTLINE -> if (enabled) {
        ArButtonColors(colors.bgSurface, colors.textPrimary, colors.borderStrong)
    } else {
        ArButtonColors(colors.bgSubtle, colors.textMuted, colors.borderSubtle)
    }
    ArButtonVariant.GHOST -> if (enabled) {
        ArButtonColors(Color.Transparent, colors.textSecondary, null)
    } else {
        ArButtonColors(Color.Transparent, colors.textMuted, null)
    }
}

/**
 * Aero 通用按钮
 */
@Composable
fun ArButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: ArButtonVariant = ArButtonVariant.PRIMARY,
    enabled: Boolean = true,
    leadingIcon: ImageVector? = null,
    text: String,
    size: ArControlSize = ArControlSize.M,
) {
    val colors = LocalArColors.current
    val c = arButtonColors(variant, enabled, colors)
    val shape = RoundedCornerShape(size.radius)

    val boxModifier = modifier
        .clip(shape)
        .background(c.background)
        .then(if (c.border != null) Modifier.border(BorderStroke(ArDimens.BorderThin, c.border), shape) else Modifier)
        .clickable(enabled = enabled, onClick = onClick)
        .height(size.height)
        .padding(horizontal = size.horizontalPadding)

    Box(
        modifier = boxModifier,
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = c.text,
                    modifier = Modifier.size(size.iconSize)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = c.text,
                fontSize = size.fontSize,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
