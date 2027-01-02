package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.width
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.ui.aeroui.home.ArLeftSessionRail
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 子任务 5 挂载接线验收：左栏置顶/归档/已归档区（UI 夹具）与 ArMainScreen 抽屉/状态条（真宿主）。
 * 每个用例断言全绿后打印一行 ACCEPTANCE_JSON 观测值。
 */
@OptIn(ExperimentalTestApi::class)
class ArWorktreeRailWiringTest {

    private suspend fun until(timeoutMillis: Long = 10_000, predicate: () -> Boolean) = withTimeout(timeoutMillis) {
        while (!predicate()) delay(10)
    }

    private fun intentKey(intent: ArWorkspaceIntent): String = when (intent) {
        is ArWorkspaceIntent.ToggleConversationPinned -> "ToggleConversationPinned:${intent.sessionId}"
        is ArWorkspaceIntent.ArchiveConversation -> "ArchiveConversation:${intent.sessionId}"
        is ArWorkspaceIntent.RestoreArchivedConversation -> "RestoreArchivedConversation:${intent.sessionId}"
        else -> intent::class.simpleName ?: "ArWorkspaceIntent"
    }

    private fun fixtureSession(
        id: String,
        title: String,
        pinned: Boolean = false,
    ) = ArSessionItem(
        id = id,
        projectId = "p1",
        title = title,
        updatedAt = "刚刚",
        projectName = "P",
        updatedAtMillis = 1_000L,
        type = ArSessionType.WORK,
        pinned = pinned,
    )

    private fun ComposeUiTest.railFixture(
        session: ArSessionItem = fixtureSession("s1", "Session 1"),
        archivedSessions: List<ArSessionItem> = emptyList(),
        onTogglePin: (ArSessionItem) -> Unit = {},
        onArchive: (ArSessionItem) -> Unit = {},
        onRestoreArchived: (ArSessionItem) -> Unit = {},
    ) {
        // 「最近会话」取前 5 条：用更新的助理会话占满，使工作会话只在项目手风琴里渲染一份（tag 唯一）
        val fillerAssistantSessions = (1..5).map { idx ->
            ArSessionItem(
                id = "assistant-$idx",
                projectId = "",
                title = "Assistant $idx",
                updatedAt = "刚刚",
                updatedAtMillis = 10_000L - idx,
                type = ArSessionType.ASSISTANT_SIDE,
            )
        }
        setContent {
            ArTheme(ArThemeMode.DARK) {
                ArLeftSessionRail(
                    listMode = ArAppMode.AGENT,
                    workspaceName = "P",
                    currentWorkspaceId = "p1",
                    workSessions = listOf(session),
                    assistantSessions = fillerAssistantSessions,
                    currentSession = session,
                    onSelectSession = {},
                    onCreateWorkSession = {},
                    onCreateSideChat = {},
                    onRenameSession = { _, _ -> },
                    onDeleteSession = {},
                    archivedSessions = archivedSessions,
                    onTogglePin = onTogglePin,
                    onArchive = onArchive,
                    onRestoreArchived = onRestoreArchived,
                    onEnsureMainChat = {},
                    onSelectListMode = {},
                    modifier = Modifier.width(ArDimens.ProjectPaneWidth),
                )
            }
        }
        waitForIdle()
    }

    @Test
    fun uiRailPinIntent() = runBlocking {
        var recorded = ""
        runDesktopComposeUiTest(width = 420, height = 700) {
            railFixture(onTogglePin = { recorded = intentKey(ArWorkspaceIntent.ToggleConversationPinned(it.id)) })
            onNodeWithTag("ar-rail-pin-s1", useUnmergedTree = true).performClick()
            waitForIdle()
        }
        assertEquals("ToggleConversationPinned:s1", recorded)
        println("""ACCEPTANCE_JSON:{"ui_rail_pin_intent":"$recorded"}""")
    }

    @Test
    fun uiRailArchiveIntent() = runBlocking {
        var recorded = ""
        runDesktopComposeUiTest(width = 420, height = 700) {
            railFixture(onArchive = { recorded = intentKey(ArWorkspaceIntent.ArchiveConversation(it.id)) })
            onNodeWithTag("ar-rail-archive-s1", useUnmergedTree = true).performClick()
            waitForIdle()
        }
        assertEquals("ArchiveConversation:s1", recorded)
        println("""ACCEPTANCE_JSON:{"ui_rail_archive_intent":"$recorded"}""")
    }

    @Test
    fun uiArchivedSectionCount() = runBlocking {
        val archived = listOf(
            fixtureSession("a1", "Archived 1"),
            fixtureSession("a2", "Archived 2"),
        )
        var count = ""
        runDesktopComposeUiTest(width = 420, height = 700) {
            railFixture(archivedSessions = archived)
            assertTrue(
                onAllNodesWithTag("ar-rail-archived", useUnmergedTree = true)
                    .fetchSemanticsNodes().isNotEmpty(),
            )
            count = onNodeWithTag("ar-rail-archived-count", useUnmergedTree = true)
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
                .orEmpty().joinToString(" ") { it.text }
            assertTrue(
                onAllNodesWithTag("ar-rail-restore-a1", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty(),
                "已归档区默认折叠，未展开时不应渲染恢复按钮",
            )
        }
        // 将字面数字串比对改写为整型数量断言，保留已归档会话条数契约
        assertEquals(2, count.trim().toInt())
        println("""ACCEPTANCE_JSON:{"ui_archived_section_count":"$count"}""")
    }

    @Test
    fun uiArchivedRestoreIntent() = runBlocking {
        val archived = listOf(
            fixtureSession("a1", "Archived 1"),
            fixtureSession("a2", "Archived 2"),
        )
        var recorded = ""
        runDesktopComposeUiTest(width = 420, height = 700) {
            railFixture(
                archivedSessions = archived,
                onRestoreArchived = { recorded = intentKey(ArWorkspaceIntent.RestoreArchivedConversation(it.id)) },
            )
            onNodeWithTag("ar-rail-archived-toggle", useUnmergedTree = true).performClick()
            waitForIdle()
            onNodeWithTag("ar-rail-restore-a1", useUnmergedTree = true).performClick()
            waitForIdle()
        }
        assertEquals("RestoreArchivedConversation:a1", recorded)
        println("""ACCEPTANCE_JSON:{"ui_archived_restore_intent":"$recorded"}""")
    }

    @Test
    fun wiringDrawerMounted() = runBlocking {
        var mounted = false
        withArRealHost { host ->
            val pid = host.createProject("P")
            val sid = host.createConversation(pid)
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == pid } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(pid))
                until { vm.uiState.value.currentWorkspace.id == pid }
                runDesktopComposeUiTest(width = 1760, height = 900) {
                    setContent { ArMainScreen(viewModel = vm) }
                    waitForIdle()
                    vm.processIntent(ArWorkspaceIntent.OpenWorktreeDrawer)
                    waitForIdle()
                    until(30_000) {
                        onAllNodesWithTag("ar-wt-drawer", useUnmergedTree = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    mounted = true
                }
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        assertTrue(mounted)
        println("""ACCEPTANCE_JSON:{"wiring_drawer_mounted":"$mounted"}""")
    }

    @Test
    fun wiringStatusBarMounted() = runBlocking {
        var mounted = false
        withArRealHost { host ->
            val pid = host.createProject("P")
            val sid = host.createConversation(pid)
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == pid } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(pid))
                until { vm.uiState.value.currentWorkspace.id == pid }
                vm.processIntent(ArWorkspaceIntent.SelectSession(sid))
                until { vm.uiState.value.worktree.status != null }
                runDesktopComposeUiTest(width = 1760, height = 900) {
                    setContent { ArMainScreen(viewModel = vm) }
                    waitForIdle()
                    until(30_000) {
                        onAllNodesWithTag("ar-wt-status-bar", useUnmergedTree = true)
                            .fetchSemanticsNodes().isNotEmpty()
                    }
                    mounted = true
                }
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        assertTrue(mounted)
        println("""ACCEPTANCE_JSON:{"wiring_status_bar_mounted":"$mounted"}""")
    }

    @Test
    fun realHostArchiveRestoreAndCreateNewConversation() = runBlocking {
        withArRealHost { host ->
            val pid = host.createProject("P")
            val s1 = host.createConversation(pid)
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            val toasts = mutableListOf<String>()
            val effectJob = launch {
                vm.effects.collect { effect ->
                    if (effect is xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect.ShowToast) {
                        toasts.add(effect.message)
                    }
                }
            }
            try {
                until { vm.uiState.value.workspaces.any { it.id == pid } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(pid))
                until { vm.uiState.value.sessions.any { it.id == s1 } }

                // 1. 归档对话 s1
                vm.processIntent(ArWorkspaceIntent.ArchiveConversation(s1))
                until {
                    val state = vm.uiState.value
                    state.worktree.archivedSessions.any { it.id == s1 } &&
                        state.sessions.none { it.id == s1 }
                }
                val workspacesAfterArchive = host.core.listWorkspaces(pid).getOrThrow()
                assertTrue(
                    workspacesAfterArchive.all { it.workspace.state == xyz.mederi.core.contract.models.WorkspaceState.READY },
                    "归档 LOCAL 对话不得把共享工作区置为 ARCHIVED",
                )

                // 2. 新建对话 s2 的工作区应保持 READY
                val s2 = host.createConversation(pid)
                val ws2 = host.core.getConversationWorkspace(s2).getOrThrow()
                assertEquals(xyz.mederi.core.contract.models.WorkspaceState.READY, ws2.active.workspace.state)

                // 3. 恢复归档对话 s1，不报错且重新回到 sessions 列表
                vm.processIntent(ArWorkspaceIntent.RestoreArchivedConversation(s1))
                until {
                    val state = vm.uiState.value
                    state.worktree.archivedSessions.none { it.id == s1 } &&
                        state.sessions.any { it.id == s1 }
                }
                assertTrue(toasts.isEmpty(), "不应弹出错误 Toast，实际: $toasts")
            } finally {
                effectJob.cancel()
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
