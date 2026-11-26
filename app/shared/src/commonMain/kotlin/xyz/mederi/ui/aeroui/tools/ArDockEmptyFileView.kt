package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.sp
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_no_changes
import mederi.app.shared.generated.resources.ar_dock_no_files
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArDockEmptyFileView(showChanges: Boolean, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Text(
            text = stringResource(if (showChanges) Res.string.ar_dock_no_changes else Res.string.ar_dock_no_files),
            color = LocalArColors.current.textSecondary,
            fontSize = 12.sp,
        )
    }
}
