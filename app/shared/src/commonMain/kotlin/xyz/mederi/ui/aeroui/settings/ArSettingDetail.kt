package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArSettingDetail(text: String, error: Boolean = false) {
    val colors = LocalArColors.current
    Text(
        text = text,
        color = if (error) colors.red else colors.textSecondary,
        fontSize = 12.sp,
        modifier = Modifier.padding(horizontal = ArDimens.SpacingXs),
    )
}
