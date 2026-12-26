package xyz.mederi.core.board

import java.io.File
import java.nio.file.Files
import java.sql.DriverManager
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.debug.DebugLog
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 看板第四栏的 core 契约取证：真 MederiAiCore + 临时 user.home/configDir/workingDirectory，
 * 绝不落真实 home。documents / model_requests 由 JDBC 直插临时 data.db（直查 SQL，无缓存），
 * 观测值以 kotlinx.serialization 写成单 JSON 对象到 build/board-side-pane-contract.json。
 */
class BoardSidePaneContractTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun boardSidePaneContract() = runBlocking {
        val observations = linkedMapOf<String, String>()
        val root = Files.createTempDirectory("board-side-pane-contract").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        try {
            System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
            DebugLog.logDirectory = File(root, "logs").apply { mkdirs() }

            val configRoot = File(root, "config")
            val workingRoot = File(root, "working").apply { mkdirs() }
            // 与 UsageStatisticsBridgeTest 同款隔离：先在 config.db 落 workingDirectory，
            // 后续同 configDir 的 MederiAiCore 复用同一 data.db（不落默认 <home>/Mederi）。
            val setup = Mederi.create {
                configDir = configRoot.absolutePath
                workingDirectory = workingRoot.absolutePath
            }
            val core = MederiAiCore(configRoot.absolutePath, officialSkillSources = emptyList())
            try {
                core.initialize().getOrThrow()

                suspend fun project(name: String): String = core.createProject(
                    CreateProjectInput(name = name, directory = File(root, "project-$name").apply { mkdirs() }.path)
                ).getOrThrow().id

                val projectA = project("A")
                val projectB = project("B")
                val projectC = project("C")
                val sessionA = core.createConversation(projectA, null).getOrThrow().id
                val dataDb = File(workingRoot, "data/data.db")
                check(dataDb.isFile) { "data.db 未建库: $dataDb" }

                // 项目 A / B 各一条文档索引；title 用于核对投影（正文/path/hash 不进 DTO）
                insertDocument(dataDb, "doc-a", projectA, sessionA, "msg-a", "知识库契约")
                insertDocument(dataDb, "doc-b", projectB, sessionA, "msg-b", "别的项目文档")

                val documents = core.listProjectDocuments(projectA).getOrThrow()
                observations["st1_docs_list"] = documents.size.toString()
                observations["st1_docs_projection"] = documents.first().title

                // 归属会话 A 的一条完成请求：input=1000、output=230；payload 与 ModelRequestStore.complete 同源
                val payload = json.encodeToString(
                    Message(
                        id = "req-a",
                        sessionId = sessionA,
                        role = MessageRole.ASSISTANT,
                        parts = emptyList(),
                        status = MessageStatus.COMPLETED,
                        createdAt = "2026-12-17T08:00:00Z",
                        finishReason = "stop",
                        inputTokens = 1000,
                        outputTokens = 230,
                        providerId = "provider-a",
                        modelId = "model-a",
                        modelName = "Model A",
                        modelRequestCompleted = true,
                    )
                )
                insertModelRequest(dataDb, sessionA, "req-a", payload)

                val statsA = core.getProjectUsageStatistics(projectA).getOrThrow()
                val group = statsA.groups.first()
                observations["st1_usage_tokens"] =
                    ((group.inputTokens ?: 0) + (group.outputTokens ?: 0)).toString()

                // 项目 C 无会话无请求：诚实空账本，不伪造占位分组
                val statsC = core.getProjectUsageStatistics(projectC).getOrThrow()
                observations["st1_usage_empty"] = statsC.totalRequests.toString()

                File("build/board-side-pane-contract.json").apply { parentFile?.mkdirs() }
                    .writeText(json.encodeToString<Map<String, String>>(observations), Charsets.UTF_8)

                assertEquals("1", observations["st1_docs_list"])
                assertEquals("知识库契约", observations["st1_docs_projection"])
                assertEquals("1230", observations["st1_usage_tokens"])
                assertEquals("0", observations["st1_usage_empty"])
            } finally {
                core.shutdown()
                setup.dataDatabaseManager?.drainAndClose(2000)
            }
        } finally {
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home")
            else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }

    private fun insertDocument(
        dataDb: File,
        docId: String,
        projectId: String,
        sessionId: String,
        messageId: String,
        title: String,
    ) {
        DriverManager.getConnection("jdbc:sqlite:${dataDb.absolutePath}").use { connection ->
            connection.prepareStatement(
                "INSERT INTO documents (doc_id, project_id, session_id, message_id, block_index, title, path, " +
                    "mime_type, content_hash, size_bytes, line_count, char_count, status, content_md, created_at) " +
                    "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"
            ).use { statement ->
                statement.setString(1, docId)
                statement.setString(2, projectId)
                statement.setString(3, sessionId)
                statement.setString(4, messageId)
                statement.setLong(5, 0L)
                statement.setString(6, title)
                statement.setString(7, "projects/$projectId/documents/$docId.md")
                statement.setString(8, "text/markdown")
                statement.setString(9, "hash-$docId")
                statement.setLong(10, 100L)
                statement.setLong(11, 2L)
                statement.setLong(12, 50L)
                statement.setString(13, "WRITTEN")
                statement.setString(14, "# $title\n正文")
                statement.setString(15, "2026-12-17T08:00:00Z")
                statement.executeUpdate()
            }
        }
    }

    private fun insertModelRequest(dataDb: File, sessionId: String, requestId: String, payload: String) {
        DriverManager.getConnection("jdbc:sqlite:${dataDb.absolutePath}").use { connection ->
            connection.prepareStatement(
                "INSERT INTO model_requests (owner_session_id, request_id, execution_session_id, started_at, " +
                    "usage_payload, completed) VALUES (?, ?, ?, ?, ?, 1)"
            ).use { statement ->
                statement.setString(1, sessionId)
                statement.setString(2, requestId)
                statement.setString(3, sessionId)
                statement.setString(4, "2026-12-17T08:00:00Z")
                statement.setString(5, payload)
                statement.executeUpdate()
            }
        }
    }
}
