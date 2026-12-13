package xyz.mederi.ui.aeroui.tools

import androidx.compose.runtime.Immutable
import xyz.mederi.ui.aeroui.ArArtifactItem
import xyz.mederi.ui.aeroui.mvi.ArDocumentReaderState
import xyz.mederi.ui.aeroui.data.ArDockSnapshot

enum class ArDockTool { FILES, BROWSER, READER }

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
    /** READER 面板当前渲染的文档产物（null = 空态） */
    val readerArtifact: ArArtifactItem? = null,
    /** READER 面板当前项目文档读取态（null = 未打开项目文档；非 null 时优先于 readerArtifact） */
    val readerDocument: ArDocumentReaderState? = null,
)
