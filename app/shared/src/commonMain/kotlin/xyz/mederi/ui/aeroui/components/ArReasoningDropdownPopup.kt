package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import mederi.app.shared.generated.resources.ar_popup_reasoning_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 推理档位选择气泡
 */
@Composable
fun ArReasoningDropdownPopup(
    isOpen: Boolean,
    currentReasoning: String,
    onSelectReasoning: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    options: List<String> = ArReasoningOptionKeys,
) {
    val colors = LocalArColors.current

    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier
            .widthIn(min = 130.dp, max = 180.dp)
            .background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong)
    ) {
        Text(
            text = stringResource(Res.string.ar_popup_reasoning_title),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(top = 0.dp, bottom = 2.dp)
        )
        options.ifEmpty { ArReasoningOptionKeys }.forEach { g ->
            val isSelected = g.equals(currentReasoning, ignoreCase = true)
            ArMenuItem(
                isSelected = isSelected,
                onClick = {
                    onClose()
                    onSelectReasoning(g)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = arReasoningDisplayLabel(g),
                    fontSize = 11.5.sp,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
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
