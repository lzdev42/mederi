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
import mederi.app.shared.generated.resources.ar_popup_api_key_default
import mederi.app.shared.generated.resources.ar_popup_select_api_key
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.core.contract.models.ApiKeyOption
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 供应商 API Key 选择气泡
 */
@Composable
fun ArApiKeyDropdownPopup(
    isOpen: Boolean,
    apiKeys: List<ApiKeyOption>,
    currentApiKeyId: String?,
    onSelectApiKey: (String?) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    DropdownMenu(
        expanded = isOpen,
        onDismissRequest = onClose,
        offset = DpOffset(0.dp, 6.dp),
        modifier = modifier
            .widthIn(min = 180.dp, max = 240.dp)
            .background(colors.bgSurfaceStrong),
        shape = RoundedCornerShape(12.dp),
        containerColor = colors.bgSurfaceStrong,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.borderStrong),
    ) {
        Text(
            text = stringResource(Res.string.ar_popup_select_api_key),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = colors.textMuted,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .padding(bottom = 2.dp),
        )
        ArMenuItem(
            isSelected = currentApiKeyId == null,
            onClick = {
                onClose()
                onSelectApiKey(null)
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        ) {
            Text(
                text = stringResource(Res.string.ar_popup_api_key_default),
                fontSize = 11.5.sp,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (currentApiKeyId == null) {
                Icon(
                    imageVector = FeatherIcons.Check,
                    contentDescription = null,
                    tint = colors.accentStrong,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
        apiKeys.forEach { key ->
            val isSelected = key.id == currentApiKeyId
            ArMenuItem(
                isSelected = isSelected,
                onClick = {
                    onClose()
                    onSelectApiKey(key.id)
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = key.name,
                        fontSize = 11.5.sp,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = key.maskedValue,
                        fontSize = 9.5.sp,
                        color = colors.textMuted,
                    )
                }
                if (isSelected) {
                    Icon(
                        imageVector = FeatherIcons.Check,
                        contentDescription = null,
                        tint = colors.accentStrong,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }
    }
}
