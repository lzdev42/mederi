package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.theme.LocalArDimensions

/**
 * Aero 胶囊微标签
 */
@Composable
fun ArBadge(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = LocalArColors.current.accentTint,
    textColor: Color = LocalArColors.current.accentStrong
) {
    val dimensions = LocalArDimensions.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(dimensions.radiusPill))
            .background(color)
            .padding(horizontal = 7.dp, vertical = 2.5.dp)
    ) {
        Text(
            text = text,
            color = textColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}
