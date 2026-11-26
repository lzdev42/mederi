package xyz.mederi.ui.aeroui.settings

import androidx.compose.runtime.Composable
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.copy
import mederi.app.shared.generated.resources.copy_done
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArButton
import xyz.mederi.ui.aeroui.components.ArButtonVariant
import xyz.mederi.ui.components.atoms.CopyFeedbackScope
import xyz.mederi.ui.components.atoms.rememberCopyFeedback

@Composable
internal fun ArCopyableSettingRow(label: String, value: String) {
    val feedback = rememberCopyFeedback()
    CopyFeedbackScope(feedback) { copied ->
        ArSettingsRow(label, value) {
            ArButton(
                text = stringResource(if (copied) Res.string.copy_done else Res.string.copy),
                onClick = { feedback.copy(value) },
                variant = ArButtonVariant.GHOST,
            )
        }
    }
}
