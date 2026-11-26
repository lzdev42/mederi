package xyz.mederi.ui.aeroui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArSubagentMetadata(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = LocalArColors.current.textSecondary)
}
