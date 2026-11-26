package xyz.mederi.ui.aeroui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.cancel
import mederi.app.shared.generated.resources.settings_panel_save_config
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArSettingsForm(
    title: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    canConfirm: Boolean = true,
    confirmLabel: String = stringResource(Res.string.settings_panel_save_config),
    cancelLabel: String = stringResource(Res.string.cancel),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalArColors.current
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(ArDimens.SpacingLg), contentAlignment = Alignment.Center) {
            ArSurface(
                Modifier.widthIn(max = ArDimens.ModalMaxWidth).fillMaxWidth().heightIn(max = maxHeight),
                shape = RoundedCornerShape(ArDimens.RadiusModal),
                color = colors.bgSurfaceStrong,
            ) {
                Column(Modifier.padding(ArDimens.SpacingLg), verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingLg)) {
                    Text(title, color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Medium)
                    Column(
                        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingMd),
                        content = content,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm, Alignment.End)) {
                        ArButton(onClick = onDismiss, variant = ArButtonVariant.GHOST, text = cancelLabel)
                        ArButton(onClick = onConfirm, enabled = canConfirm, text = confirmLabel)
                    }
                }
            }
        }
    }
}
