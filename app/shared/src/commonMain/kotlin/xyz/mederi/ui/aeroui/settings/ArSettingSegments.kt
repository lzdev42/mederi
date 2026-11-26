package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import xyz.mederi.ui.aeroui.components.ArSelectableRow
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

internal data class SettingChoice<T>(val value: T, val label: String, val detail: String? = null)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun <T> ArSettingSegments(current: T, choices: List<SettingChoice<T>>, onSelect: (T) -> Unit) {
    val colors = LocalArColors.current
    ArSurface(shape = RoundedCornerShape(ArDimens.RadiusSm), color = colors.bgInput) {
        FlowRow(
            modifier = Modifier.selectableGroup().padding(ArDimens.SpacingXs),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            choices.forEach { option ->
                val active = option.value == current
                ArSelectableRow(
                    isSelected = active,
                    onClick = { onSelect(option.value) },
                    modifier = Modifier.semantics { role = Role.RadioButton; selected = active },
                    shape = RoundedCornerShape(ArDimens.RadiusXs),
                    selectedBg = colors.accentTint,
                ) {
                    Text(
                        option.label,
                        color = if (active) colors.accentStrong else colors.textSecondary,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = ArDimens.SpacingSm, vertical = ArDimens.SpacingXs),
                    )
                }
            }
        }
    }
}
