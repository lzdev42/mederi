package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArSettingsRow(title: String, description: String? = null, content: @Composable () -> Unit = {}) {
    val colors = LocalArColors.current
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = ArDimens.SpacingXs)) {
        val labels: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs)) {
                Text(title, color = colors.textPrimary, fontSize = 14.sp)
                description?.let { Text(it, color = colors.textSecondary, fontSize = 12.sp) }
            }
        }
        val controlsWidth = maxWidth * 0.62f
        if (maxWidth < 460.dp) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm)) {
                labels()
                content()
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingLg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { labels() }
                Box(Modifier.widthIn(max = controlsWidth)) { content() }
            }
        }
    }
}
