package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Workspace VM 行为验证，宿主为真实 MederiAiCore。
 *
 * 只保留真域可达的断言：项目/会话 CRUD、跨项目会话联动、启动恢复、草稿持久化、
 * 助理主聊切换。依赖演示仓储预置 token / MCP / dock / 运行时工具链的用例随 Fake 退役。
 */
class ArWorkspaceViewModelTest {

    private suspend fun until(predicate: () -> Boolean) = withTimeout(8_000) {
        while (!predicate()) delay(10)
    }

    private suspend fun ArWorkspaceViewModel.awaitSessions(count: Int) = until { uiState.value.sessions.size >= count }

    @Test
    fun workspaceSessionCrudFlowThroughViewModel() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val repository = host.repository()
            val vm = ArWorkspaceViewModel(repository)
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }

                val created = repository.createSession(projectId, "临时会话", ArSessionType.WORK).getOrThrow()
                vm.awaitSessions(1)
                vm.processIntent(ArWorkspaceIntent.SelectSession(created.id))
                until { vm.uiState.value.currentSession?.id == created.id }
                // WORK 创建不再写死标题：UI 收到 core 默认标题（展示层再映射为本地化占位）
                assertEquals("New Session", vm.uiState.value.currentSession?.title)

                vm.processIntent(ArWorkspaceIntent.RenameSession(created.id, "新标题"))
                until { vm.uiState.value.currentSession?.title == "新标题" }

                vm.processIntent(ArWorkspaceIntent.DeleteSession(created.id))
                until { vm.uiState.value.currentSession == null && vm.uiState.value.activeRoute == ArScreenRoute.HOME }

                vm.processIntent(ArWorkspaceIntent.RenameWorkspace(projectId, "Demo v2"))
                until { vm.uiState.value.workspaces.first { it.id == projectId }.name == "Demo v2" }

                vm.processIntent(ArWorkspaceIntent.SetWorkingDirectory("${host.root.path}/moved"))
                until { vm.uiState.value.workingDirectory == "${host.root.path}/moved" }

                vm.processIntent(ArWorkspaceIntent.DeleteWorkspace(projectId))
                until { vm.uiState.value.workspaces.none { it.id == projectId } }
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun restoresLastProjectOnStartupWhenPlaceholderDoesNotMatch() = runBlocking {
        withArRealHost { host ->
            host.createProject("first")
            val target = host.createProject("last")
            val preferences: ArAppPreferencesSource = MemoryArPreferences()
            val vm = ArWorkspaceViewModel(host.repository(preferences))
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.size >= 2 }
                val other = vm.uiState.value.workspaces.first { it.id != target }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(other.id))
                until { vm.uiState.value.currentWorkspace.id != target }
                // SelectWorkspace 自身会持久化「上次打开项目」：等它写完后模拟上一次会话留下的 target
                until { preferences.lastProjectId.value == other.id }
                preferences.setLastProjectId(target)
                // 重新创建 VM：占位工作区 id 与真项目均不匹配，只能经 lastProjectId 恢复
                val restored = ArWorkspaceViewModel(host.repository(preferences))
                val restoreJob = launch { restored.uiState.collect {} }
                try {
                    until { restored.uiState.value.currentWorkspace.id == target }
                    assertEquals(target, restored.uiState.value.currentWorkspace.id)
                    assertEquals(other.id, vm.uiState.value.currentWorkspace.id)
                } finally {
                    restoreJob.cancel()
                    restored.viewModelScope.cancel()
                }
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun homeRecentSessionsSpanProjectsSortedByUpdatedAt() = runBlocking {
        withArRealHost { host ->
            val first = host.createProject("alpha")
            val second = host.createProject("beta")
            repeat(2) { host.createConversation(first) }
            repeat(2) { host.createConversation(second) }
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.allWorkSessions.size == 4 }
                val all = vm.uiState.value.allWorkSessions
                assertEquals(setOf(first, second), all.map { it.projectId }.toSet())
                assertTrue(all.all { it.projectName != null })
                assertTrue(all.zip(all.drop(1)).all { (a, b) -> a.updatedAtMillis >= b.updatedAtMillis })
                assertEquals(all.take(3).map { it.id }, vm.uiState.value.recentSessions.map { it.id })
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun selectSessionSwitchesWorkspaceCrossProject() = runBlocking {
        withArRealHost { host ->
            val first = host.createProject("first")
            val second = host.createProject("second")
            host.createConversation(first)
            val target = host.createConversation(second)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.allWorkSessions.size >= 2 }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(first))
                until { vm.uiState.value.currentWorkspace.id == first }
                vm.processIntent(ArWorkspaceIntent.SelectSession(target))
                until { vm.uiState.value.currentWorkspace.id == second }
                assertEquals(second, vm.uiState.value.currentWorkspace.id)
                assertEquals(target, vm.uiState.value.currentSession?.id)
                assertEquals(second, vm.uiState.value.currentSession?.projectId)
                assertEquals(ArAppMode.AGENT, vm.uiState.value.appMode)
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun persistComposerDraftUpdatesDraftsAndPersists() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val sessionId = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                vm.awaitSessions(1)
                vm.processIntent(ArWorkspaceIntent.SelectSession(sessionId))
                until { vm.uiState.value.currentSession?.id == sessionId }

                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionId, "防抖文本"))
                until { vm.uiState.value.sessionDrafts[sessionId] == "防抖文本" }
                until { vm.uiState.value.currentSession?.draftText == "防抖文本" }
                assertEquals("防抖文本", host.core.getSnapshot(sessionId).getOrThrow().conversation.draftText)

                until {
                    val current = vm.uiState.value
                    current.sessionDrafts[sessionId] == "防抖文本" &&
                        current.currentSession?.draftText == "防抖文本"
                }
                val before = vm.uiState.value
                vm.processIntent(ArWorkspaceIntent.PersistComposerDraft(sessionId, "防抖文本"))
                delay(100)
                assertSame(before, vm.uiState.value, "同值重写不得产生状态变更")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun switchToChatModeSelectsRealMainChatSession() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("P")
            val workSession = host.createConversation(projectId)
            val main = host.core.ensureMainAssistantConversation().getOrThrow()
            val vm = ArWorkspaceViewModel(host.repository())
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.assistantSessions.any { it.id == main.id } }
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                vm.awaitSessions(1)
                vm.processIntent(ArWorkspaceIntent.SelectSession(workSession))
                until { vm.uiState.value.currentSession?.id == workSession }
                assertEquals(ArAppMode.AGENT, vm.uiState.value.appMode)

                vm.processIntent(ArWorkspaceIntent.SwitchAppMode(ArAppMode.CHAT))
                until { vm.uiState.value.currentSession?.id == main.id }
                assertEquals(ArAppMode.CHAT, vm.uiState.value.appMode)
                assertNotNull(vm.uiState.value.currentSession)
                assertEquals(workSession, host.core.getSnapshot(workSession).getOrThrow().conversation.id)
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
