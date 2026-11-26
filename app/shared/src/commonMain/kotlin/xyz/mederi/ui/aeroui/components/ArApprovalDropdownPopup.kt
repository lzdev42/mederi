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
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Check
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_composer_approval_auto
import mederi.app.shared.generated.resources.ar_composer_approval_manual
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 计划审批模式选择气泡
 */
@Composable
fun ArApprovalDropdownPopup(
    isOpen: Boolean,
    currentApproval: String,
    onSelectApproval: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalArColors.current

    val options = listOf(
        "auto" to stringResource(Res.string.ar_composer_approval_auto),
        "manual" to stringResource(Res.string.ar_composer_approval_manual),
    )

    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier
            .widthIn(min = 160.dp, max = 200.dp)
            .background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong)
    ) {
        options.forEach { (key, label) ->
            val isSelected = key == currentApproval
            ArMenuItem(
                isSelected = isSelected,
                onClick = {
                    onClose()
                    onSelectApproval(key)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            ) {
                Text(
                    text = label,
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
