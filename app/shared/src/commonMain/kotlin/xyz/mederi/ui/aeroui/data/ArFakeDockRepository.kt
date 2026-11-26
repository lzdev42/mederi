package xyz.mederi.ui.aeroui.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import xyz.mederi.ui.aeroui.tools.ArDockBrowserPage
import xyz.mederi.ui.aeroui.tools.ArDockFile

internal class ArFakeDockRepository : ArDockRepository {
    private val workspaces = mutableMapOf<String, MutableStateFlow<WorkspaceDock>>()

    override fun observeDock(workspaceId: String) = workspace(workspaceId).map { it.snapshot }.distinctUntilChanged()

    override suspend fun submitDockCommand(workspaceId: String, command: String) {
        val input = command.trim()
        if (input.isEmpty()) return
        workspace(workspaceId).update { state ->
            val snapshot = state.snapshot
            val lines = when (input) {
                "clear" -> emptyList()
                else -> (snapshot.terminalLines + "$ $input" + when (input) {
                    "pwd" -> "/workspace/$workspaceId"
                    "ls" -> "README.md  docs/  ui/"
                    "git status", "git status --short" -> " M ui/ArTopBar.kt\n M docs/resources.md"
                    "help" -> "help  pwd  ls  git status  clear"
                    else -> "demo: type help"
                }).takeLast(200)
            }
            state.copy(snapshot = snapshot.copy(terminalLines = lines))
        }
    }

    override suspend fun navigateDockBrowser(workspaceId: String, address: String) {
        val input = address.trim()
        if (input.isEmpty()) return
        val location = if ("://" in input) input else "https://$input"
        workspace(workspaceId).update { state ->
            if (state.history[state.position] == location) {
                state.withBrowser(state.history, state.position)
            } else {
                val history = state.history.take(state.position + 1) + location
                state.withBrowser(history, history.lastIndex)
            }
        }
    }

    override suspend fun backDockBrowser(workspaceId: String) {
        workspace(workspaceId).update { state ->
            if (state.position > 0) state.withBrowser(state.history, state.position - 1) else state
        }
    }

    override suspend fun forwardDockBrowser(workspaceId: String) {
        workspace(workspaceId).update { state ->
            if (state.position < state.history.lastIndex) state.withBrowser(state.history, state.position + 1) else state
        }
    }

    override suspend fun reloadDockBrowser(workspaceId: String) {
        workspace(workspaceId).update { state -> state.withBrowser(state.history, state.position) }
    }

    private fun workspace(workspaceId: String) = workspaces.getOrPut(workspaceId) {
        MutableStateFlow(
            WorkspaceDock(
                snapshot = ArDockSnapshot(
                    files = demoFiles,
                    terminalLines = listOf("$ pwd", "/workspace/$workspaceId", "$ git status --short", " M ui/ArTopBar.kt\n M docs/resources.md"),
                    browser = demoPage,
                ),
                history = listOf(demoPage.address),
                position = 0,
            ),
        )
    }

    private data class WorkspaceDock(
        val snapshot: ArDockSnapshot,
        val history: List<String>,
        val position: Int,
    ) {
        fun withBrowser(history: List<String>, position: Int): WorkspaceDock {
            val address = history[position]
            val document = when (address) {
                demoPage.address -> demoPage
                notesPage.address -> notesPage
                else -> ArDockBrowserPage(address, "", "")
            }
            return copy(
                snapshot = snapshot.copy(browser = document.copy(
                    canGoBack = position > 0,
                    canGoForward = position < history.lastIndex,
                )),
                history = history,
                position = position,
            )
        }
    }

    private companion object {
        val demoPage = ArDockBrowserPage(
            address = "https://mederi.example/resources",
            title = "Mederi · Resource dashboard",
            text = """
                | Resource | Usage |
                | --- | --- |
                | Process memory (RSS) | 732 MB |
                | JVM heap | 384 / 4096 MB |

                [Resource notes](https://mederi.example/notes)
            """.trimIndent(),
        )
        val notesPage = ArDockBrowserPage(
            address = "https://mederi.example/notes",
            title = "Resource notes",
            text = """
                Resident set size measures the memory used by the entire process.
                JVM heap usage measures memory inside the managed heap.

                [Resource dashboard](https://mederi.example/resources)
            """.trimIndent(),
        )
        val demoFiles = listOf(
            ArDockFile("README.md", "# Mederi\n\nA workspace for chat, code review, and agent tasks."),
            ArDockFile(
                path = "ui/ArTopBar.kt",
                content = "fun resourceSummary(rss: String, heap: String) {\n    showResource(\"Process memory\", rss)\n    showResource(\"JVM heap\", heap)\n}",
                diff = "@@ -1,3 +1,4 @@\n fun resourceSummary(rss: String, heap: String) {\n-    showResource(\"Memory\", heap)\n+    showResource(\"Process memory\", rss)\n+    showResource(\"JVM heap\", heap)\n }",
            ),
            ArDockFile(
                path = "docs/resources.md",
                content = "# Resource usage\n\nProcess memory shows RSS. JVM heap shows used and maximum capacity.",
                diff = "@@ -1,3 +1,3 @@\n # Resource usage\n \n-Memory usage is shown in the top bar.\n+Process memory and JVM heap are shown separately.",
            ),
        )
    }
}
