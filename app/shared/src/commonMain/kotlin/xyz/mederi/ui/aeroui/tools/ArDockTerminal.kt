package xyz.mederi.ui.aeroui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.ChevronDown
import compose.icons.feathericons.Terminal
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_terminal_close
import mederi.app.shared.generated.resources.ar_dock_terminal_command
import mederi.app.shared.generated.resources.ar_dock_terminal_preview
import mederi.app.shared.generated.resources.ar_dock_terminal_title
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArIconButton
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors

@Composable
internal fun ArDockTerminal(
    lines: List<String>,
    onSubmit: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalArColors.current
    var command by rememberSaveable { mutableStateOf("") }
    val logState = rememberLazyListState()
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) logState.scrollToItem(lines.lastIndex)
    }

    ArSurface(modifier, color = colors.bgSurface) {
        Column(
            modifier = Modifier.fillMaxSize().padding(ArDimens.SpacingSm),
            verticalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingSm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    FeatherIcons.Terminal, contentDescription = null,
                    modifier = Modifier.size(15.dp), tint = colors.accentStrong,
                )
                Text(
                    stringResource(Res.string.ar_dock_terminal_title),
                    color = colors.textPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    stringResource(Res.string.ar_dock_terminal_preview),
                    modifier = Modifier.weight(1f),
                    color = colors.textMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
                ArIconButton(
                    icon = FeatherIcons.ChevronDown,
                    contentDescription = stringResource(Res.string.ar_dock_terminal_close),
                    onClick = onClose,
                )
            }
            SelectionContainer(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(state = logState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(lines, key = { index, _ -> index }) { _, line ->
                        Text(
                            text = line,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = ArDimens.SpacingSm),
                            color = colors.textSecondary,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            ArDockTextField(
                value = command,
                onValueChange = { command = it },
                label = stringResource(Res.string.ar_dock_terminal_command),
                onSubmit = {
                    val submitted = command.trim()
                    if (submitted.isNotEmpty()) {
                        onSubmit(submitted)
                        command = ""
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                prompt = "$",
                monospace = true,
            )
        }
    }
}
