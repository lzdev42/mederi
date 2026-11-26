package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_popup_model_recommended
import mederi.app.shared.generated.resources.ar_popup_select_model
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ModelOption
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 模型选择气泡
 */
@Composable
fun ArModelDropdownPopup(
    isOpen: Boolean,
    currentModel: String,
    onSelectModel: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    models: List<ModelOption> = emptyList(),
) {
    val colors = LocalArColors.current

    val items: List<Triple<String, String, String?>> = if (models.isNotEmpty()) {
        models.filter { it.isEnabled }.map { model ->
            Triple(model.providerModelId, model.name, model.provider)
        }
    } else {
        listOf(
            Triple("nex-n2.6", stringResource(Res.string.ar_popup_model_recommended, "nex-n2.6"), null),
            Triple("gemini-3.8-flash", "gemini-3.8-flash", null),
            Triple("claude-3-7-sonnet", "claude-3-7-sonnet", null),
            Triple("gpt-4o", "gpt-4o", null),
        )
    }

    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier
            .widthIn(min = 200.dp, max = 280.dp)
            .background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong)
    ) {
        Text(
            text = stringResource(Res.string.ar_popup_select_model),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = 0.dp, bottom = 2.dp)
        )
        items.forEach { (id, label, provider) ->
            val matched = models.firstOrNull { it.providerModelId == id }
            val isSelected = id == currentModel ||
                (matched != null && (matched.id == currentModel || matched.name == currentModel))
            ArMenuItem(
                isSelected = isSelected,
                onClick = {
                    onClose()
                    onSelectModel(matched?.id ?: id)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = label,
                        fontSize = 11.5.sp,
                        color = colors.textPrimary,
                    )
                    if (!provider.isNullOrBlank()) {
                        Text(
                            text = provider,
                            fontSize = 9.5.sp,
                            color = colors.textMuted,
                        )
                    }
                }
                if (isSelected) {
                    Icon(
                        imageVector = FeatherIcons.Check,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
    }
}
