package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
 * Aero 统一胶囊按钮（安静画布：默认透明无边框，hover 才亮淡底；强调/活跃态用淡底 + 文字色区分）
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
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val effectiveColor = tintColor ?: when {
        isAccent -> colors.accent
        isActive || hovered -> colors.textPrimary
        else -> colors.textSecondary
    }
    val bgColor = when {
        isAccent -> colors.accentTint
        isActive || hovered -> colors.bgHover
        else -> Color.Transparent
    }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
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
