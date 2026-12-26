package xyz.mederi.session

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.Mederi
import xyz.mederi.artifact.ArtifactReferenceGuard
import xyz.mederi.artifact.DocumentFileStore
import xyz.mederi.artifact.DocumentStore
import xyz.mederi.artifact.StoredDocument
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.project.ProjectManagerImpl
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.store.InMemorySettingsStore
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.store.sqlite.SqliteSessionStore
import xyz.mederi.tools.subagent.FakeProviderManager
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 读取路径的引用守卫契约：消息读取内存降级、不改库；观测写入 core/build/doc-guard-session-obs.json。 */
class SessionMessageReadGuardContractTest {

    private val output = File("build/doc-guard-session-obs.json")
    private val json = Json { prettyPrint = true }

    /** 写前先读旧文件合并：JUnit 每方法新实例，整文件覆盖会丢掉先前 case。 */
    private fun record(caseId: String, value: String) {
        val observations = linkedMapOf<String, String>()
        if (output.exists()) {
            runCatching { json.decodeFromString<Map<String, String>>(output.readText(Charsets.UTF_8)) }
                .getOrNull()?.let { observations.putAll(it) }
        }
        observations[caseId] = value
        output.parentFile.mkdirs()
        output.writeText(
            json.encodeToString(buildJsonObject { observations.forEach { (k, v) -> put(k, v) } }),
            Charsets.UTF_8,
        )
    }

    private suspend fun case(caseId: String, block: suspend () -> Unit) {
        record(caseId, "0")
        try {
            block()
            record(caseId, "1")
        } catch (error: Throwable) {
            runCatching { record(caseId, "FAIL: ${error::class.simpleName}: ${error.message}") }
            throw error
        }
    }

    private class Harness {
        val tmp = Files.createTempDirectory("mederi-doc-guard-read").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").also { it.mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        val db: DatabaseManager
        val sessions: SqliteSessionStore
        val history: SqliteHistoryStore
        val documents: DocumentStore
        val files: DocumentFileStore
        val sessionManager: SessionManagerImpl

        init {
            MederiDataDatabase.Schema.create(driver)
            Mederi.migrateDataDb(driver)
            db = DatabaseManager(driver)
            sessions = SqliteSessionStore(db)
            history = SqliteHistoryStore(db)
            documents = DocumentStore(db)
            files = DocumentFileStore(projectsDir)
            val projectManager = ProjectManagerImpl(
                projectStore = InMemoryProjectStore(),
                sessionStore = sessions,
                historyStore = InMemoryHistoryStore(),
                settingsStore = InMemorySettingsStore(),
            )
            sessionManager = SessionManagerImpl(
                sessionStore = sessions,
                historyStore = history,
                projectManager = projectManager,
                providerManager = FakeProviderManager(emptyMap()),
                artifactReferenceGuard = ArtifactReferenceGuard(documents, files),
            )
        }

        suspend fun close() {
            db.drainAndClose(1_000)
            driver.close()
        }
    }

    private suspend fun Harness.seedSession() {
        val now = "2026-12-16T12:00:00Z"
        sessions.insert(
            Session(
                id = "sess-1",
                projectId = "proj-1",
                title = "读取守卫会话",
                status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS,
                aiModel = null,
                reasoningLevel = null,
                createdAt = now,
                updatedAt = now,
            )
        )
    }

    private suspend fun Harness.seedMessage(raw: String) {
        history.append(
            "sess-1",
            Message(
                id = "msg-1",
                sessionId = "sess-1",
                role = MessageRole.ASSISTANT,
                parts = listOf(MessagePart.Text(raw)),
                status = MessageStatus.COMPLETED,
                createdAt = "2026-12-16T12:00:00Z",
            )
        )
    }

    private fun textOf(message: Message): String =
        message.parts.filterIsInstance<MessagePart.Text>().single().text

    @Test
    fun guardReadSessionSanitizes() = runBlocking {
        case("GUARD_READ_SESSION_SANITIZES") {
            val h = Harness()
            try {
                h.seedSession()
                h.seedMessage("说明\n<mederi artifact title=\"缺失文档\" docId=\"doc_missing_read\"/>\n结尾")

                val listed = h.sessionManager.listMessages("sess-1")
                val single = h.sessionManager.getMessage("sess-1", "msg-1")

                assertEquals("说明\n缺失文档（文档未生成）\n结尾", textOf(listed.single()))
                assertEquals("说明\n缺失文档（文档未生成）\n结尾", textOf(single))
                assertFalse(textOf(listed.single()).contains("<mederi artifact"))
                assertFalse(textOf(single).contains("<mederi artifact"))
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun guardReadValidKept() = runBlocking {
        case("GUARD_READ_VALID_KEPT") {
            val h = Harness()
            try {
                h.seedSession()
                val content = "# 真文\n正文"
                h.files.write("proj-1", "doc_ok_read", content)
                h.documents.insert(
                    StoredDocument(
                        docId = "doc_ok_read",
                        projectId = "proj-1",
                        sessionId = "sess-1",
                        messageId = "msg-seed",
                        blockIndex = 0,
                        title = "真文",
                        path = h.files.relativePath("proj-1", "doc_ok_read"),
                        mimeType = "text/markdown",
                        contentHash = "seed-hash",
                        sizeBytes = content.toByteArray().size.toLong(),
                        lineCount = 2,
                        charCount = content.length.toLong(),
                        status = DocumentStore.STATUS_WRITTEN,
                        contentMd = content,
                        createdAt = "2026-12-16T12:00:00Z",
                    )
                )
                val raw = "正文保持\n<mederi artifact title=\"真文\" docId=\"doc_ok_read\"/>"
                h.seedMessage(raw)

                val listed = h.sessionManager.listMessages("sess-1")

                assertEquals(raw, textOf(listed.single()))
                assertTrue(textOf(listed.single()).contains("<mederi artifact"))
                assertFalse(textOf(listed.single()).contains("（文档未生成）"))
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun guardReadDoesNotMutateHistory() = runBlocking {
        case("GUARD_READ_DOES_NOT_MUTATE_HISTORY") {
            val h = Harness()
            try {
                h.seedSession()
                val raw = "<mederi artifact title=\"未落盘\" docId=\"doc_missing_persist\"/>"
                h.seedMessage(raw)

                val returned = h.sessionManager.listMessages("sess-1")
                assertEquals("未落盘（文档未生成）", textOf(returned.single()))

                val stored = (h.history.load("sess-1").single().parts.single() as MessagePart.Text).text
                assertEquals(raw, stored)
                assertTrue(stored.contains("<mederi artifact"))
            } finally {
                h.close()
            }
        }
    }
}
