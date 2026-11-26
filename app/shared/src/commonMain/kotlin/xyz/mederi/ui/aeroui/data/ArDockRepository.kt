package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.Flow
import xyz.mederi.ui.aeroui.tools.ArDockBrowserPage
import xyz.mederi.ui.aeroui.tools.ArDockFile

data class ArDockSnapshot(
    val files: List<ArDockFile> = emptyList(),
    val terminalLines: List<String> = emptyList(),
    val browser: ArDockBrowserPage? = null,
)

interface ArDockRepository {
    fun observeDock(workspaceId: String): Flow<ArDockSnapshot>
    suspend fun submitDockCommand(workspaceId: String, command: String)
    suspend fun navigateDockBrowser(workspaceId: String, address: String)
    suspend fun backDockBrowser(workspaceId: String)
    suspend fun forwardDockBrowser(workspaceId: String)
    suspend fun reloadDockBrowser(workspaceId: String)
}
