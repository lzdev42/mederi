package xyz.mederi.artifact

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.store.sqlite.SqliteSessionStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 引用存在性守卫的物化/对账侧契约；观测写入 core/build/doc-guard-materialize-obs.json。 */
class DocumentReferenceGuardContractTest {

    private val output = File("build/doc-guard-materialize-obs.json")
    private val json = Json { prettyPrint = true }

    /**
     * 写前先读旧文件合并：JUnit 每个测试方法各建实例，直接整文件覆盖会丢掉先前方法的 case。
     */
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
        val tmp = Files.createTempDirectory("mederi-doc-guard").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").also { it.mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        val db: DatabaseManager
        val history: SqliteHistoryStore
        val sessions: SqliteSessionStore
        val documents: DocumentStore
        val files: DocumentFileStore
        val materializer: ArtifactMaterializer

        init {
            MederiDataDatabase.Schema.create(driver)
            Mederi.migrateDataDb(driver)
            db = DatabaseManager(driver)
            history = SqliteHistoryStore(db)
            sessions = SqliteSessionStore(db)
            documents = DocumentStore(db)
            files = DocumentFileStore(projectsDir)
            materializer = ArtifactMaterializer(history, documents, files, sessions)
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
                title = "引用守卫会话",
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

    private suspend fun Harness.messageText(): String =
        (history.load("sess-1").first { it.id == "msg-1" }.parts.single() as MessagePart.Text).text

    @Test
    fun guardMaterializeDangling() = runBlocking {
        case("GUARD_MATERIALIZE_DANGLING") {
            val h = Harness()
            try {
                h.seedSession()
                h.seedMessage("前言\n<mederi artifact title=\"缺失\" docId=\"doc_missing\" lines=\"1\" chars=\"2\"/>\n后记")

                val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")

                assertEquals(0, result.documentCount)
                assertEquals(1, result.degradedReferences)
                assertTrue(result.success)
                assertEquals("前言\n缺失（文档未生成）\n后记", h.messageText())
                assertEquals(0, h.documents.listByProject("proj-1").size)
                assertFalse(h.messageText().contains("<mederi artifact"))
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun guardRealShapeFallback() = runBlocking {
        case("GUARD_REAL_SHAPE_FALLBACK") {
            val h = Harness()
            try {
                h.seedSession()
                val raw = "改造完成，六个子任务全部机器验收通过。总验收报告：\n\n" +
                    "<mederi artifact title=\"提示词系统重构 v1 · 验收报告\" docId=\"doc_7b2f6c8f95a1e42f\" " +
                    "projectId=\"proj_9e793a1a\" lines=\"128\" chars=\"4210\"/>\n\n" +
                    "按新口径，从下一个真实任务开始生效。"
                h.seedMessage(raw)

                h.materializer.reconcileCompleted()
                val degraded = h.messageText()
                assertTrue(degraded.contains("提示词系统重构 v1 · 验收报告（文档未生成）"))
                assertFalse(degraded.contains("<mederi artifact"))

                h.materializer.reconcileCompleted()
                assertEquals(degraded, h.messageText())
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun guardValidReferenceKept() = runBlocking {
        case("GUARD_VALID_REFERENCE_KEPT") {
            val h = Harness()
            try {
                h.seedSession()
                val content = "# 真文\n正文"
                h.files.write("proj-1", "doc_ok", content)
                h.documents.insert(
                    StoredDocument(
                        docId = "doc_ok",
                        projectId = "proj-1",
                        sessionId = "sess-1",
                        messageId = "msg-seed",
                        blockIndex = 0,
                        title = "真文",
                        path = h.files.relativePath("proj-1", "doc_ok"),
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
                val raw = "<mederi artifact title=\"真文\" docId=\"doc_ok\" lines=\"2\" chars=\"7\"/>"
                h.seedMessage(raw)

                val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")

                assertEquals(0, result.degradedReferences)
                assertEquals(raw, h.messageText())
                val refs = ArtifactScanner.scan(h.messageText())
                    .filterIsInstance<ArtifactSegment.Reference>()
                assertEquals(1, refs.size)
                assertEquals("doc_ok", refs.single().docId)
                assertFalse(h.messageText().contains("（文档未生成）"))
            } finally {
                h.close()
            }
        }
    }

    @Test
    fun guardRowWithoutContentDegraded() = runBlocking {
        case("GUARD_ROW_WITHOUT_CONTENT_DEGRADED") {
            val h = Harness()
            try {
                h.seedSession()
                val path = h.files.relativePath("proj-1", "doc_no_content")
                assertFalse(h.files.exists("proj-1", path))
                h.documents.insert(
                    StoredDocument(
                        docId = "doc_no_content",
                        projectId = "proj-1",
                        sessionId = "sess-1",
                        messageId = "msg-seed",
                        blockIndex = 0,
                        title = "空正文",
                        path = path,
                        mimeType = "text/markdown",
                        contentHash = "seed-hash",
                        sizeBytes = 0,
                        lineCount = 0,
                        charCount = 0,
                        status = DocumentStore.STATUS_WRITTEN,
                        contentMd = "   ",
                        createdAt = "2026-12-16T12:00:00Z",
                    )
                )
                h.seedMessage("前文\n<mederi artifact title=\"空正文\" docId=\"doc_no_content\"/>\n后文")

                val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")

                assertEquals(1, result.degradedReferences)
                assertEquals("前文\n空正文（文档未生成）\n后文", h.messageText())
            } finally {
                h.close()
            }
        }
    }
}
