package xyz.mederi.ui.aeroui.tools

import androidx.compose.runtime.Immutable
import xyz.mederi.ui.aeroui.data.ArDockSnapshot

enum class ArDockTool { FILES, BROWSER }

@Immutable
data class ArDockUiState(
    val workspaceId: String? = null,
    val snapshot: ArDockSnapshot = ArDockSnapshot(),
    val tool: ArDockTool? = null,
    val explorerOpen: Boolean = false,
    val terminalOpen: Boolean = false,
    val showChanges: Boolean = false,
    val selectedPath: String? = null,
    val reviewPaths: List<String>? = null,
)
