package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.components.ArMenuItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun <T> ArSettingChoiceMenu(
    selectedValue: T,
    choices: List<SettingChoice<T>>,
    missingLabel: String? = null,
    onSelect: (T) -> Unit,
) {
    val colors = LocalArColors.current
    val label = choices.firstOrNull { it.value == selectedValue }?.label ?: missingLabel ?: return
    var expanded by remember { mutableStateOf(false) }
    Box {
        ArChip(text = label, onClick = { expanded = true }, hasDropdown = true, isActive = expanded)
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 150.dp, max = 300.dp),
            shape = RoundedCornerShape(ArDimens.RadiusLg),
            containerColor = colors.bgSurfaceStrong,
            tonalElevation = 0.dp,
            border = BorderStroke(ArDimens.BorderThin, colors.borderStrong),
        ) {
            choices.forEach { option ->
                ArMenuItem(
                    isSelected = option.value == selectedValue,
                    onClick = { expanded = false; onSelect(option.value) },
                    modifier = Modifier.fillMaxWidth().semantics { selected = option.value == selectedValue },
                ) {
                    Column {
                        Text(option.label, color = colors.textPrimary)
                        option.detail?.let { Text(it, color = colors.textMuted, fontSize = 12.sp) }
                    }
                }
            }
        }
    }
}
