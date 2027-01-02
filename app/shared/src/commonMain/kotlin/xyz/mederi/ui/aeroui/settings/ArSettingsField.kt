package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import xyz.mederi.ui.aeroui.components.ArTextField
import xyz.mederi.ui.aeroui.theme.ArControlSize

@Composable
internal fun ArSettingsField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    secret: Boolean = false,
    inputTestTag: String? = null,
) {
    ArTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = label,
        size = ArControlSize.L,
        secret = secret,
        inputTestTag = inputTestTag,
    )
}
