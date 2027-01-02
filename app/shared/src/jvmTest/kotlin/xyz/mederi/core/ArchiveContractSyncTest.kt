package xyz.mederi.core

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.withArRealHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 子任务 2 契约四处同步：setConversationArchived → Unit、listArchivedConversations 移除。 */
class ArchiveContractSyncTest {

    @Test
    fun contract_unit_return() = runBlocking {
        val aiCore = MockAiCore()
        val projectId = aiCore.createProject(
            CreateProjectInput(name = "Archive", directory = "/tmp/archive-contract")
        ).getOrThrow().id
        val sid = aiCore.createConversation(CreateConversationInput(projectId = projectId)).getOrThrow().id
        val conversation = aiCore.projects.first().first { it.id == projectId }.conversations.single { it.id == sid }
        val ws = aiCore.getConversationWorkspace(sid).getOrThrow().active
        assertEquals(WorkspaceKind.LOCAL, ws.workspace.kind)
        assertNull(ws.workspace.associatedSessionId, "LOCAL 工作区应为共享工作区")

        val result = aiCore.setConversationArchived(sid, true, "req")
        assertTrue(result.isSuccess)
        println("""ACCEPTANCE_JSON:{"contract_unit_return":"mockLocalAssociated=null|returned=Unit"}""")
    }

    @Test
    fun bridge_refresh_after_archive() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("Archive")
            val sessA = host.createConversation(projectId)
            val sessB = host.createConversation(projectId)
            val aiCore = host.core

            val result = aiCore.setConversationArchived(sessA, true, "req-archive-a")
            assertTrue(result.isSuccess)
            val conversations = aiCore.projects.first().first { it.id == projectId }.conversations
            val archivedA = conversations.first { it.id == sessA }
            val activeB = conversations.first { it.id == sessB }
            assertNotNull(archivedA.archivedAt, "归档态未刷新到 projects 流")
            assertNull(activeB.archivedAt, "同项目另一 LOCAL 会话不应被级联归档")
            println("""ACCEPTANCE_JSON:{"bridge_refresh_after_archive":"archivedVisible=true|activeVisible=true"}""")
        }
    }
}
