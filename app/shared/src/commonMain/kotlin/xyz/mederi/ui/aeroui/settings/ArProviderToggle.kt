package xyz.mederi.ui.aeroui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import xyz.mederi.ui.aeroui.components.ArSwitch

@Composable
internal fun ArProviderToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ArSettingsRow(label) {
        ArSwitch(checked, onChange, Modifier.semantics { contentDescription = label })
    }
}
