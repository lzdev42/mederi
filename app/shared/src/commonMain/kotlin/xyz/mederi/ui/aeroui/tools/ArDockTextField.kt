package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArControlSize
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArDockTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    prompt: String? = null,
    monospace: Boolean = false,
    size: ArControlSize = ArControlSize.M,
) {
    val colors = LocalArColors.current
    var focused by remember { mutableStateOf(false) }
    val textStyle = MaterialTheme.typography.bodySmall.copy(
        color = colors.textPrimary,
        fontFamily = if (monospace) FontFamily.Monospace else MaterialTheme.typography.bodySmall.fontFamily,
    )
    ArSurface(
        modifier = modifier,
        shape = RoundedCornerShape(ArDimens.RadiusSm),
        color = colors.bgInput,
        borderColor = if (focused) colors.accent else colors.borderSubtle,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = textStyle,
            cursorBrush = SolidColor(colors.accentStrong),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { onSubmit() }),
            modifier = Modifier
                .fillMaxWidth()
                .onFocusChanged { focused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.key != Key.Enter) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyDown) onSubmit()
                    true
                }
                .semantics { contentDescription = label },
            decorationBox = { inner ->
                Row(
                    Modifier.height(size.height).padding(horizontal = ArDimens.SpacingSm),
                    horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        Icon(icon, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(14.dp))
                    }
                    if (prompt != null) {
                        Text(prompt, color = colors.accentStrong, style = textStyle)
                    }
                    Box(Modifier.weight(1f)) {
                        if (value.isEmpty()) Text(label, color = colors.textMuted, style = textStyle)
                        inner()
                    }
                }
            },
        )
    }
}
