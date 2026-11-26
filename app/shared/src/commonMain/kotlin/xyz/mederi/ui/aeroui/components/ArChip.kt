package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 统一药丸按钮
 */
@Composable
fun ArChip(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector? = null,
    hasDropdown: Boolean = false,
    isActive: Boolean = false,
    isAccent: Boolean = false,
    tintColor: Color? = null
) {
    val colors = LocalArColors.current
    val effectiveColor = tintColor ?: if (isAccent) colors.accent else if (isActive) colors.textPrimary else colors.textSecondary
    val bgColor = if (isAccent) colors.accentTint else if (isActive) colors.bgHover else colors.bgSubtle
    val borderColor = if (isAccent) colors.accent.copy(alpha = 0.3f) else colors.borderSubtle

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bgColor)
            .border(ArDimens.BorderThin, borderColor, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.5.dp)
        ) {
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    tint = effectiveColor,
                    modifier = Modifier.size(12.5.dp)
                )
            }
            Text(
                text = text,
                color = effectiveColor,
                fontSize = 11.5.sp,
                fontWeight = if (isActive || isAccent) FontWeight.Medium else FontWeight.Normal
            )
            if (hasDropdown) {
                Icon(
                    imageVector = FeatherIcons.ChevronDown,
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(11.dp)
                )
            }
        }
    }
}
