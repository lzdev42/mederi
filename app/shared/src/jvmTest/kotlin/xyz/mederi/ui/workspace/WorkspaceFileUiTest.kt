package xyz.mederi.ui.workspace

import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.TerminalManager
import xyz.mederi.core.contract.TerminalSession
import xyz.mederi.core.contract.dto.ReadyInfo
import xyz.mederi.core.contract.models.Conversation
import xyz.mederi.core.contract.models.ConversationStatus
import xyz.mederi.core.contract.models.FileDiff
import xyz.mederi.core.contract.models.WorkspaceFileArea
import xyz.mederi.core.contract.models.WorkspaceFileContent
import xyz.mederi.core.contract.models.WorkspaceFileEntry
import xyz.mederi.core.contract.models.WorkspaceKind
import xyz.mederi.core.contract.models.WorkspaceSelection
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.server.serverModule
import xyz.mederi.ui.DiffPresenter
import xyz.mederi.ui.appstate.AppState

class WorkspaceFileUiTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun showsHostWorkspaceFilesOnDesktopAndRemote() = testApplication {
        val mockAiCore = MockAiCore()
        application {
            serverModule(aiCore = mockAiCore, ready = ReadyInfo(ready = true, configDir = "~/.mederi"))
        }
        val client = createClient {
            install(ContentNegotiation) { json(json) }
        }

        // 1. 初始化对话和工作区
        val conv = runBlocking {
            mockAiCore.createConversation(
                xyz.mederi.core.contract.dto.CreateConversationInput(
                    projectId = "p1",
                    workspaceSelection = WorkspaceSelection(kind = WorkspaceKind.LOCAL)
                )
            ).getOrThrow()
        }
        val wsId = conv.workspaceId ?: "ws_${conv.id}"

        // 2. 桌面直调与遥控 HTTP 调取文件列表对比
        val desktopFiles = runBlocking {
            mockAiCore.listWorkspaceFiles(wsId, "", WorkspaceFileArea.PROJECT).getOrThrow()
        }
        val remoteFilesResp = client.get("/v1/workspaces/$wsId/files?path=&area=PROJECT")
        assertEquals(HttpStatusCode.OK, remoteFilesResp.status)
        val remoteFiles = json.decodeFromString<List<WorkspaceFileEntry>>(remoteFilesResp.bodyAsText())

        assertEquals(desktopFiles.size, remoteFiles.size)
        assertEquals(desktopFiles.first().name, remoteFiles.first().name)
        assertEquals(desktopFiles.first().relativePath, remoteFiles.first().relativePath)
        assertEquals(desktopFiles.first().kind, remoteFiles.first().kind)

        // 3. 桌面直调与遥控 HTTP 读取单文件内容对比
        val desktopFileContent = runBlocking {
            mockAiCore.readWorkspaceFile(wsId, "README.md", 0L, 262144, WorkspaceFileArea.PROJECT).getOrThrow()
        }
        val remoteFileResp = client.get("/v1/workspaces/$wsId/file?path=README.md&area=PROJECT")
        assertEquals(HttpStatusCode.OK, remoteFileResp.status)
        val remoteFileContent = json.decodeFromString<WorkspaceFileContent>(remoteFileResp.bodyAsText())

        assertEquals(desktopFileContent.relativePath, remoteFileContent.relativePath)
        assertEquals(desktopFileContent.text, remoteFileContent.text)
        assertEquals(desktopFileContent.mime, remoteFileContent.mime)

        // 4. 路径穿越与逃根拒绝验证（测试安全防御）
        val traversalDesktop = runBlocking {
            mockAiCore.readWorkspaceFile(wsId, "../../etc/shadow", 0L, 262144, WorkspaceFileArea.PROJECT)
        }
        // 桌面直调必须返回失败，不能只“不包含系统密钥”就算通过：
        // MockAiCore 必须在 mock 层拒绝逃根路径（失败原因与真实 PATH_DENIED 同一语义）。
        assertTrue(traversalDesktop.isFailure, "桌面直调必须拒绝路径穿越, 实际: $traversalDesktop")
        assertEquals(
            true,
            traversalDesktop.exceptionOrNull()?.message?.contains("escapes workspace root"),
            "失败原因必须明确为逃根拒绝, 实际: ${traversalDesktop.exceptionOrNull()}"
        )

        // 遥控实现：HTTP 必须返回错误状态而非 200+内容。真实 core 在 server 侧把
        // MederiWorkspaceException(PATH_DENIED) 映射为 403；MockAiCore 位于 commonMain
        // 只能抛通用异常（server 映射为 5xx），因此这里断言“非成功状态”且绝不返回内容。
        val traversalRemote = client.get("/v1/workspaces/$wsId/file?path=../../etc/shadow&area=PROJECT")
        assertTrue(
            traversalRemote.status.value >= 400 && traversalRemote.status.value < 600,
            "路径穿越请求必须被拒绝（错误状态），实际: ${traversalRemote.status}"
        )
        // 请求被拒绝，响应体即使含错误信息也决不能包含系统真实密钥/文件内容
        assertFalse(traversalRemote.bodyAsText().contains("root:x:0:0"))
    }

    private class TestTerminalSession(
        override val key: String,
        val cwd: String?,
        override val title: String
    ) : TerminalSession {
        override val isRunning: StateFlow<Boolean> = MutableStateFlow(true)
        override val exitCode: StateFlow<Int?> = MutableStateFlow(null)
        override fun output(): Flow<String> = emptyFlow()
        override suspend fun write(text: String) {}
        override fun resize(cols: Int, rows: Int) {}
        override fun kill() {}
    }
}
