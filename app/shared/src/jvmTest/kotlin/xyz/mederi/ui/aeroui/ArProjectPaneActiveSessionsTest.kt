package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArProjectPane

/**
 * ArProjectPane「活跃会话」区行为单测（官方 CMP ui-test）：
 * - 仅展示当前工作区正在运行的会话（`isRunning == true`），空闲会话不出现；
 * - 头部计数 = 运行中数量；
 * - 无运行中会话时显示诚实空态文案；
 * - 点击运行中会话以精确会话派发 `onSelectSession`。
 */
@OptIn(ExperimentalTestApi::class)
class ArProjectPaneActiveSessionsTest {

    private val workspace = ArWorkspaceItem(
        id = "ws-active",
        name = "Mederi Platform",
        path = "~/Projects/mederi",
    )

    private fun workSession(id: String, title: String, isRunning: Boolean) = ArSessionItem(
        id = id,
        projectId = workspace.id,
        title = title,
        updatedAt = if (isRunning) "2m ago" else "1h ago",
        isRunning = isRunning,
        type = ArSessionType.WORK,
    )

    private fun withProjectPane(
        sessions: List<ArSessionItem>,
        currentSessionId: String? = null,
        onSelectSession: (ArSessionItem) -> Unit = {},
        block: ComposeUiTest.() -> Unit,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArProjectPane(
                            workspace = workspace,
                            currentSessionId = currentSessionId,
                            requirements = emptyList(),
                            documents = emptyList(),
                            sessions = sessions,
                            onOpenBoard = {},
                            onSelectDoc = {},
                            onSelectSession = onSelectSession,
                            onCollapse = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                block()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun activeSessionsListsOnlyRunningSessionsOfCurrentWorkspace() {
        val running = workSession("s-running", "Fix board lane scrolling", isRunning = true)
        val idleOne = workSession("s-idle-1", "Refactor theme tokens", isRunning = false)
        val idleTwo = workSession("s-idle-2", "Write release notes", isRunning = false)

        withProjectPane(sessions = listOf(running, idleOne, idleTwo)) {
            onNodeWithText("Fix board lane scrolling").assertIsDisplayed()
            onNodeWithText("Refactor theme tokens").assertDoesNotExist()
            onNodeWithText("Write release notes").assertDoesNotExist()
            // 头部计数 = 运行中数量（1），而非传入会话总数（3）
            onNodeWithText("1 个").assertIsDisplayed()
        }
    }

    @Test
    fun allIdleSessionsShowsHonestEmptyStateAndZeroCount() {
        val idleOne = workSession("s-idle-1", "Refactor theme tokens", isRunning = false)
        val idleTwo = workSession("s-idle-2", "Write release notes", isRunning = false)

        withProjectPane(sessions = listOf(idleOne, idleTwo)) {
            onNodeWithText("Refactor theme tokens").assertDoesNotExist()
            onNodeWithText("Write release notes").assertDoesNotExist()
            onNodeWithText("当前没有正在执行的会话").assertIsDisplayed()
            onNodeWithText("0 个").assertIsDisplayed()
        }
    }

    @Test
    fun clickingRunningSessionEmitsExactSelection() {
        val running = workSession("s-running", "Fix board lane scrolling", isRunning = true)
        var selected: ArSessionItem? = null

        withProjectPane(sessions = listOf(running), onSelectSession = { selected = it }) {
            onNodeWithText("Fix board lane scrolling").performClick()
        }
        assertEquals(running, selected)
    }
}
