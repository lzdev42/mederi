package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 归档列表单源派生命题：UiState.worktree.archivedSessions 与 sessions 同源 projects 流、同帧更新。 */
class ArchivedSessionsDerivedTest {

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(8_000) {
        while (!predicate()) delay(10)
    }

    private class FakePreferences : ArAppPreferencesSource {
        override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
        override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) {}
        override suspend fun setLanguage(language: String) {}
        override suspend fun setLastProjectId(projectId: String?) {
            _lastProjectId.value = projectId
        }
    }

    @Test
    fun ui_archived_derived() = runBlocking {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val ids = (1..3).map {
            mock.createConversation(CreateConversationInput(projectId = project.id)).getOrThrow().id
        }
        mock.setConversationArchived(ids[0], true, "req-arch-0").getOrThrow()
        mock.setConversationArchived(ids[1], true, "req-arch-1").getOrThrow()
        val vm = ArWorkspaceViewModel(ArCoreRepository(mock, FakePreferences()))
        try {
            until {
                val s = vm.uiState.value
                s.worktree.archivedSessions.size == 2 && s.sessions.size == 1
            }
            val s = vm.uiState.value
            assertEquals(2, s.worktree.archivedSessions.size)
            assertEquals(1, s.sessions.size)
            assertTrue(s.worktree.archivedSessions.map { it.id }.containsAll(listOf(ids[0], ids[1])))
            assertEquals(ids[2], s.sessions.single().id)
            println("""ACCEPTANCE_JSON:{"ui_archived_derived":"archivedCount=2|activeCount=1"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun ui_archive_updates_derived_list() = runBlocking {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val sid = mock.createConversation(CreateConversationInput(projectId = project.id)).getOrThrow().id
        val vm = ArWorkspaceViewModel(ArCoreRepository(mock, FakePreferences()))
        try {
            until { vm.uiState.value.sessions.any { it.id == sid } }
            assertEquals(0, vm.uiState.value.worktree.archivedSessions.size)

            vm.processIntent(ArWorkspaceIntent.ArchiveConversation(sid))
            until {
                val s = vm.uiState.value
                s.worktree.archivedSessions.any { it.id == sid } && s.sessions.none { it.id == sid }
            }
            val s = vm.uiState.value
            assertEquals(1, s.worktree.archivedSessions.size)
            assertEquals(0, s.sessions.size)
            println("""ACCEPTANCE_JSON:{"ui_archive_updates_derived_list":"archivedCount=1|activeCount=0"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun ui_archive_current_navigates_home() = runBlocking {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val sid = mock.createConversation(CreateConversationInput(projectId = project.id)).getOrThrow().id
        val vm = ArWorkspaceViewModel(ArCoreRepository(mock, FakePreferences()))
        try {
            until { vm.uiState.value.sessions.any { it.id == sid } }
            vm.processIntent(ArWorkspaceIntent.SelectSession(sid))
            until {
                val s = vm.uiState.value
                s.activeRoute == ArScreenRoute.WORKSPACE && s.currentSession?.id == sid
            }

            vm.processIntent(ArWorkspaceIntent.ArchiveConversation(sid))
            until {
                val s = vm.uiState.value
                s.activeRoute == ArScreenRoute.HOME && s.currentSession == null &&
                    s.worktree.archivedSessions.any { it.id == sid }
            }
            assertEquals(ArScreenRoute.HOME, vm.uiState.value.activeRoute)
            assertNull(vm.uiState.value.currentSession)
            println("""ACCEPTANCE_JSON:{"ui_archive_current_navigates_home":"route=HOME|currentSession=null"}""")
        } finally {
            vm.viewModelScope.cancel()
        }
    }
}
