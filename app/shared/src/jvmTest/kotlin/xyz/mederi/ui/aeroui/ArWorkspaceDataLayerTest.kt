package xyz.mederi.ui.aeroui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.WorkspaceState
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.data.toArSessionItem
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.arWorktreeStateView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 工作区数据层与状态视图的验收用例（每行 ACCEPTANCE_JSON 在断言全绿后才打印）。 */
class ArWorkspaceDataLayerTest {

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
    fun dl_state_view_all9() {
        val projected = WorkspaceState.entries.joinToString(",") { state ->
            val view = arWorktreeStateView(state)
            "${state.name}=${view.kind.name}/${view.tag.name}"
        }
        assertEquals(
            "REQUESTED=BUSY/PREPARING,PREPARING=BUSY/PREPARING,READY=READY/READY," +
                "TRANSFERRING=BUSY/PREPARING,ARCHIVING=BUSY/ARCHIVING,ARCHIVED=ARCHIVED/ARCHIVED," +
                "RESTORING=BUSY/RESTORING,RECOVERY_REQUIRED=RECOVERY/NEEDS_RECOVERY,MISSING=RECOVERY/MISSING",
            projected,
        )
        println("""ACCEPTANCE_JSON:{"dl_state_view_all9":"$projected"}""")
    }

    @Test
    fun dl_session_pin_archive_projection() {
        val conversation = Conversation(
            id = "conv_1",
            projectId = "proj_1",
            title = "Session",
            status = ConversationStatus.Idle,
            createdAt = 0L,
            updatedAt = 0L,
            pinned = true,
            archivedAt = "2026-11-02T00:00:00Z",
        )
        val item = conversation.toArSessionItem()
        assertTrue(item.pinned, "pinned 未投影")
        assertEquals("2026-11-02T00:00:00Z", item.archivedAt)
        println("""ACCEPTANCE_JSON:{"dl_session_pin_archive_projection":"${item.pinned}|${item.archivedAt}"}""")
    }

    @Test
    fun dl_repo_delegation() = runBlocking {
        val mock = MockAiCore()
        val projectId = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow().id
        val sid = mock.createConversation(CreateConversationInput(projectId = projectId)).getOrThrow().id
        val repo = ArCoreRepository(mock, FakePreferences())

        repo.setConversationPinned(sid, true).getOrThrow()
        // 投影链路可见该会话；MockAiCore.setConversationPinned 只更新 conversation 快照（不回写 _projects），
        // 故置顶真值从快照经 toArSessionItem 投影读取。
        assertEquals(1, repo.observeWorkSessions(projectId).first().size)
        val pinned = mock.getSnapshot(sid).getOrThrow().conversation.toArSessionItem().pinned
        assertTrue(pinned, "置顶未生效")

        repo.setConversationArchived(sid, true, "req-1").getOrThrow()
        val archived = mock.projects.first().first { it.id == projectId }
            .conversations.filter { it.archivedAt != null }
        val workspaces = repo.listWorkspaces(projectId).getOrThrow()
        assertEquals(1, archived.size)
        assertEquals(1, workspaces.size)
        assertTrue(archived.single().archivedAt != null, "归档时间未投影")
        println("""ACCEPTANCE_JSON:{"dl_repo_delegation":"pinned=$pinned|archived=${archived.size}|workspaces=${workspaces.size}"}""")
    }

    @Test
    fun dl_repo_error_propagates() = runBlocking {
        val repo = ArCoreRepository(MockAiCore(), FakePreferences())
        val result = repo.getRepositoryInfo("missing-project")
        assertTrue(result.isFailure, "缺失项目的 core 失败未原样透传")
        println("""ACCEPTANCE_JSON:{"dl_repo_error_propagates":"failure"}""")
    }
}
