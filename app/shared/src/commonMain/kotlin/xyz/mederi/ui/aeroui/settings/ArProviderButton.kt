package xyz.mederi.ui.aeroui.settings

import androidx.compose.runtime.Composable
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant

@Composable
internal fun ArProviderButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    ArButton(onClick = onClick, enabled = enabled, variant = ArButtonVariant.GHOST, text = label)
}
