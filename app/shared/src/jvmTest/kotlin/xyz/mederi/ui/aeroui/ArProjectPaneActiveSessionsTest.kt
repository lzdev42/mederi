package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArProjectPane

/**
 * ArProjectPane「最近会话」区行为单测（官方 CMP ui-test）：
 * - 展示本项目全部会话（不再按运行中/未读过滤），按 updatedAtMillis 倒序；
 * - 头部计数 = 本项目会话总数；
 * - 无会话时显示诚实空态文案；
 * - 点击会话以精确会话派发 `onSelectSession`。
 */
@OptIn(ExperimentalTestApi::class)
class ArProjectPaneActiveSessionsTest {

    private val workspace = ArWorkspaceItem(
        id = "ws-active",
        name = "Mederi Platform",
        path = "~/Projects/mederi",
    )

    private fun workSession(id: String, title: String, updatedAtMillis: Long) = ArSessionItem(
        id = id,
        projectId = workspace.id,
        title = title,
        updatedAt = "2m ago",
        updatedAtMillis = updatedAtMillis,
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
    fun recentSessionsListsEverySessionRegardlessOfRunningState() {
        val running = workSession("s-running", "Fix board lane scrolling", 3_000L)
        val idleOne = workSession("s-idle-1", "Refactor theme tokens", 2_000L)
        val idleTwo = workSession("s-idle-2", "Write release notes", 1_000L)

        withProjectPane(sessions = listOf(running, idleOne, idleTwo)) {
            onNodeWithText("Fix board lane scrolling").assertIsDisplayed()
            onNodeWithText("Refactor theme tokens").assertIsDisplayed()
            onNodeWithText("Write release notes").assertIsDisplayed()
            // 头部计数 = 本项目会话总数（3）
            onNodeWithText("3 个").assertIsDisplayed()
        }
    }

    @Test
    fun noSessionsShowsHonestEmptyStateAndZeroCount() {
        withProjectPane(sessions = emptyList()) {
            onNodeWithText("暂无最近会话").assertIsDisplayed()
            onNodeWithText("0 个").assertIsDisplayed()
        }
    }

    @Test
    fun clickingSessionEmitsExactSelection() {
        val target = workSession("s-1", "Fix board lane scrolling", 2_000L)
        var selected: ArSessionItem? = null

        withProjectPane(sessions = listOf(target), onSelectSession = { selected = it }) {
            onNodeWithText("Fix board lane scrolling").performClick()
        }
        assertEquals(target, selected)
    }
}
