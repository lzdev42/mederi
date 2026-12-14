package xyz.mederi.ui.aeroui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * Aero 微开关组件
 */
@Composable
fun ArSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current
    val trackBg = if (checked) colors.accentSolid else colors.bgSubtle
    val borderColor = if (checked) colors.accentStrong else colors.borderSubtle
    val bias by animateFloatAsState(
        targetValue = if (checked) 1f else -1f,
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 450f)
    )

    Box(
        modifier = modifier
            .width(32.dp)
            .height(18.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(trackBg)
            .border(ArDimens.BorderThin, borderColor, RoundedCornerShape(999.dp))
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(2.dp),
    ) {
        Box(
            modifier = Modifier
                .align(BiasAlignment(bias, 0f))
                .size(13.dp)
                .clip(CircleShape)
                .background(if (checked) colors.onAccent else colors.textMuted)
        )
    }
}
