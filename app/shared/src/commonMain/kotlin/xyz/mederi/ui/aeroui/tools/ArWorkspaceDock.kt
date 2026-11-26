package xyz.mederi.ui.aeroui.tools

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import compose.icons.FeatherIcons
import compose.icons.feathericons.Folder
import compose.icons.feathericons.Globe
import compose.icons.feathericons.Terminal
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_dock_browser
import mederi.app.shared.generated.resources.ar_dock_files
import mederi.app.shared.generated.resources.ar_dock_terminal
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.components.ArChip
import xyz.mederi.ui.aeroui.components.ArSurface
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.arConversationColumnWidth

@Composable
internal fun ArWorkspaceDock(
    dock: ArDockUiState,
    reducedMotion: Boolean,
    onIntent: (ArWorkspaceIntent) -> Unit,
    modifier: Modifier = Modifier,
    conversation: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val terminalHeight = (maxHeight * 0.36f).coerceAtMost(260.dp)
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                conversation(Modifier.fillMaxSize())
            }
            AnimatedVisibility(
                visible = dock.terminalOpen,
                modifier = Modifier.arConversationColumnWidth(),
                enter = if (reducedMotion) EnterTransition.None else {
                    expandVertically(tween(220), expandFrom = Alignment.Bottom) + fadeIn(tween(160))
                },
                exit = if (reducedMotion) ExitTransition.None else {
                    shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom) + fadeOut(tween(140))
                },
            ) {
                ArDockTerminal(
                    lines = dock.snapshot.terminalLines,
                    onSubmit = { onIntent(ArWorkspaceIntent.SubmitDockCommand(it)) },
                    onClose = { onIntent(ArWorkspaceIntent.ToggleDockTerminal) },
                    modifier = Modifier.fillMaxWidth().height(terminalHeight),
                )
            }
            ArDockBar(
                dock = dock,
                onIntent = onIntent,
            )
        }
    }
}

@Composable
private fun ArDockBar(dock: ArDockUiState, onIntent: (ArWorkspaceIntent) -> Unit) {
    val colors = LocalArColors.current
    ArSurface(
        modifier = Modifier.arConversationColumnWidth(),
        color = colors.bgPanel,
        borderColor = colors.borderSubtle,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = ArDimens.SpacingMd, vertical = ArDimens.SpacingSm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(ArDimens.SpacingXs, Alignment.End),
        ) {
            ArChip(
                text = stringResource(Res.string.ar_dock_files),
                leadingIcon = FeatherIcons.Folder,
                isAccent = dock.explorerOpen,
                modifier = Modifier.semantics { selected = dock.explorerOpen },
                onClick = { onIntent(ArWorkspaceIntent.ToggleDockExplorer) },
            )
            ArChip(
                text = stringResource(Res.string.ar_dock_terminal),
                leadingIcon = FeatherIcons.Terminal,
                isAccent = dock.terminalOpen,
                modifier = Modifier.semantics { selected = dock.terminalOpen },
                onClick = { onIntent(ArWorkspaceIntent.ToggleDockTerminal) },
            )
            ArChip(
                text = stringResource(Res.string.ar_dock_browser),
                leadingIcon = FeatherIcons.Globe,
                isAccent = dock.tool == ArDockTool.BROWSER,
                modifier = Modifier.semantics { selected = dock.tool == ArDockTool.BROWSER },
                onClick = { onIntent(ArWorkspaceIntent.ToggleDockBrowser) },
            )
        }
    }
}
