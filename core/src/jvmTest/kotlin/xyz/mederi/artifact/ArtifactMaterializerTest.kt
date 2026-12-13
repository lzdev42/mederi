package xyz.mederi.artifact

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.db.TestObservations
import xyz.mederi.store.sqlite.SqliteHistoryStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ArtifactMaterializerTest {

    private class Harness(
        val projectsDir: File,
        private val driver: JdbcSqliteDriver,
        private val db: DatabaseManager,
        val history: SqliteHistoryStore,
        val documents: DocumentStore,
        val files: DocumentFileStore,
        val materializer: ArtifactMaterializer,
    ) {
        fun close() = runBlocking { db.drainAndClose(1_000); driver.close() }
    }

    private fun harness(blockProjectsDir: Boolean = false): Harness {
        val tmp = Files.createTempDirectory("mederi-materializer").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects")
        if (blockProjectsDir) projectsDir.writeText("not a directory") else projectsDir.mkdirs()
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        val history = SqliteHistoryStore(db)
        val documents = DocumentStore(db)
        val files = DocumentFileStore(projectsDir)
        return Harness(
            projectsDir = projectsDir,
            driver = driver,
            db = db,
            history = history,
            documents = documents,
            files = files,
            materializer = ArtifactMaterializer(history, documents, files, InMemorySessionStore()),
        )
    }

    private val body = "# 标题\n\n正文"

    private fun rawArtifact(): String =
        "前言\n<mederi artifact title=\"设计说明\" type=\"text/markdown\">\n$body\n</mederi artifact>\n后记"

    private suspend fun Harness.appendAssistant(text: String, status: MessageStatus = MessageStatus.COMPLETED) {
        history.append(
            "sess-1",
            Message(
                id = "msg-1",
                sessionId = "sess-1",
                role = MessageRole.ASSISTANT,
                parts = listOf(MessagePart.Text(text)),
                status = status,
                createdAt = "2026-12-12T09:00:00Z",
                turnId = "turn-1",
            )
        )
    }

    private suspend fun Harness.messageParts(): List<MessagePart> =
        history.load("sess-1").first { it.id == "msg-1" }.parts

    private suspend fun Harness.messageText(): String =
        messageParts().filterIsInstance<MessagePart.Text>().single().text

    @Test
    fun completedArtifactBecomesCompactTag() = runBlocking {
        val h = harness()
        try {
            h.appendAssistant(rawArtifact())

            val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")

            assertTrue(result.success, result.failures.toString())
            assertEquals(1, result.documentCount)
            val parts = h.messageParts()
            assertTrue(parts.none { it is MessagePart.DocumentRef })
            val text = h.messageText()
            assertTrue(text.contains("<mederi artifact title=\"设计说明\""), text)
            assertTrue(text.contains("docId=\"doc_"), text)
            assertTrue(text.contains("lines=\"${body.lines().size}\""), text)
            assertTrue(text.contains("chars=\"${body.length}\""), text)
            assertFalse(text.contains("</mederi artifact>"), text)
            assertFalse(text.contains(body), text)
            val stored = assertNotNull(h.documents.findByMessageBlock("msg-1", 0))
            assertTrue(text.contains("docId=\"${stored.docId}\""), text)
            assertTrue(h.files.exists("proj-1", stored.path))
            assertTrue(h.files.read("proj-1", stored.path).contains(body))
            TestObservations.record("S2_materialize_complete", "docs=${result.documentCount},compactTag=true,rawArtifact=${text.contains("</mederi artifact>")}")
        } finally {
            h.close()
        }
    }

    @Test
    fun incompleteArtifactKeepsRawText() = runBlocking {
        val h = harness()
        try {
            val raw = "前置\n<mederi artifact title=\"未完\">\n# 草稿\n没有闭合"
            h.appendAssistant(raw)
            val before = h.messageParts()

            val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")

            assertTrue(result.success, result.failures.toString())
            assertEquals(0, result.documentCount)
            assertEquals(before, h.messageParts())
            assertEquals(0, h.documents.listByProject("proj-1").size)
            assertFalse(File(h.projectsDir, "proj-1/documents").exists())
            TestObservations.record("S2_materialize_incomplete", "docs=${result.documentCount},partsUnchanged=${before == h.messageParts()}")
        } finally {
            h.close()
        }
    }

    @Test
    fun secondRunReusesDocument() = runBlocking {
        val h = harness()
        try {
            val raw = rawArtifact()
            h.appendAssistant(raw)

            val first = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            assertTrue(first.success, first.failures.toString())
            val stored = assertNotNull(h.documents.findByMessageBlock("msg-1", 0))
            val firstText = h.messageText()
            val file = h.files.resolve("proj-1", stored.path)
            val firstBytes = file.readBytes()

            // 模拟崩溃窗口：索引/文件已写，消息未替换。第二次应复用同一文档，标签指向同一 docId。
            h.history.updateMessage("sess-1", "msg-1") { it.copy(parts = listOf(MessagePart.Text(raw))) }
            val second = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            assertTrue(second.success, second.failures.toString())
            assertEquals(1, second.documentCount)
            assertEquals(1, h.documents.listByProject("proj-1").size)
            assertEquals(firstText, h.messageText())
            assertTrue(h.messageText().contains("docId=\"${stored.docId}\""), h.messageText())
            assertTrue(firstBytes.contentEquals(file.readBytes()))

            // 文件缺失时按 content_md 恢复，仍复用同一 (messageId, ordinal) 索引。
            assertTrue(h.files.delete("proj-1", stored.path))
            h.history.updateMessage("sess-1", "msg-1") { it.copy(parts = listOf(MessagePart.Text(raw))) }
            val third = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            assertTrue(third.success, third.failures.toString())
            assertEquals(1, third.documentCount)
            assertEquals(1, h.documents.listByProject("proj-1").size)
            assertEquals(stored.docId, h.documents.findByMessageBlock("msg-1", 0)?.docId)
            assertTrue(h.files.exists("proj-1", stored.path))
            assertTrue(h.messageText().contains("docId=\"${stored.docId}\""), h.messageText())
            TestObservations.record("S2_idempotent", "docs=${listOf(second.documentCount, third.documentCount)},rows=${h.documents.listByProject("proj-1").size},compactTag=${h.messageText().contains("docId=\"${stored.docId}\"")}")
        } finally {
            h.close()
        }
    }

    @Test
    fun writeFailureKeepsRawMessage() = runBlocking {
        val h = harness(blockProjectsDir = true)
        try {
            val raw = rawArtifact()
            h.appendAssistant(raw)
            val before = h.messageParts()

            val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")

            assertFalse(result.success)
            assertEquals(before, h.messageParts())
            assertNull(h.documents.findByMessageBlock("msg-1", 0))
            TestObservations.record("S2_failure_keeps_raw", "failures=${result.failures.size},partsUnchanged=${before == h.messageParts()}")
        } finally {
            h.close()
        }
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test fun S2_materialize_complete() = completedArtifactBecomesCompactTag()
    @Test fun S2_materialize_incomplete() = incompleteArtifactKeepsRawText()
    @Test fun S2_idempotent() = secondRunReusesDocument()
    @Test fun S2_failure_keeps_raw() = writeFailureKeepsRawMessage()
}
