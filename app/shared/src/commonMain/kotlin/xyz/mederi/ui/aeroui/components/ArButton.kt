package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

enum class ArButtonVariant {
    PRIMARY,
    OUTLINE,
    GHOST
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
    text: String
) {
    val colors = LocalArColors.current
    val shape = RoundedCornerShape(ArDimens.RadiusMd)

    val (bgColor, textColor, borderStroke) = when (variant) {
        ArButtonVariant.PRIMARY -> Triple(
            if (enabled) colors.accentSolid else colors.bgSubtle,
            if (enabled) colors.onAccent else colors.textMuted,
            null
        )
        ArButtonVariant.OUTLINE -> Triple(
            colors.bgSurface,
            colors.textPrimary,
            BorderStroke(ArDimens.BorderThin, colors.borderSubtle)
        )
        ArButtonVariant.GHOST -> Triple(
            Color.Transparent,
            colors.textMuted,
            null
        )
    }

    val boxModifier = modifier
        .clip(shape)
        .background(bgColor)
        .then(if (borderStroke != null) Modifier.border(borderStroke, shape) else Modifier)
        .clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 7.dp)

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
                    tint = textColor,
                    modifier = Modifier.size(13.5.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
            }
            Text(
                text = text,
                color = textColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium
            )
        }
    }
}
