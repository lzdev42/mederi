package xyz.mederi.artifact

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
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
import xyz.mederi.store.db.TestObservations
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.store.sqlite.SqliteSessionStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ArtifactReconcileTest {

    @Test
    fun reconcileReplacesRawMessageWithoutDuplicate() = runBlocking {
        val tmp = Files.createTempDirectory("mederi-reconcile").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").also { it.mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        val history = SqliteHistoryStore(db)
        val sessions = SqliteSessionStore(db)
        val documents = DocumentStore(db)
        val files = DocumentFileStore(projectsDir)
        val materializer = ArtifactMaterializer(history, documents, files, sessions)

        try {
            val now = "2026-12-12T09:00:00Z"
            sessions.insert(
                Session(
                    id = "sess-1",
                    projectId = "proj-1",
                    title = "对账会话",
                    status = SessionStatus.IDLE,
                    agentMode = AgentMode.AUTONOMOUS,
                    aiModel = null,
                    reasoningLevel = null,
                    createdAt = now,
                    updatedAt = now,
                )
            )
            val raw = "正文\n<mederi artifact title=\"对账文档\" type=\"text/markdown\">\n# 标题\n\n内容\n</mederi artifact>"
            history.append(
                "sess-1",
                Message(
                    id = "msg-done",
                    sessionId = "sess-1",
                    role = MessageRole.ASSISTANT,
                    parts = listOf(MessagePart.Text(raw)),
                    status = MessageStatus.COMPLETED,
                    createdAt = now,
                )
            )
            // PROCESSING 消息即使含 `<mederi artifact` 也不参与对账。
            history.append(
                "sess-1",
                Message(
                    id = "msg-running",
                    sessionId = "sess-1",
                    role = MessageRole.ASSISTANT,
                    parts = listOf(MessagePart.Text(raw)),
                    status = MessageStatus.PROCESSING,
                    createdAt = now,
                )
            )

            val processed = materializer.reconcileCompleted()
            assertEquals(1, processed)
            val doneParts = history.load("sess-1").first { it.id == "msg-done" }.parts
            assertEquals(0, doneParts.filterIsInstance<MessagePart.DocumentRef>().size)
            val doneTexts = doneParts.filterIsInstance<MessagePart.Text>()
            assertFalse(doneTexts.any { "</mederi artifact>" in it.text })
            val refs = doneTexts.flatMap { ArtifactScanner.scan(it.text) }.filterIsInstance<ArtifactSegment.Reference>()
            assertEquals(1, refs.size)
            val stored = assertNotNull(documents.findByMessageBlock("msg-done", 0))
            assertTrue(files.exists("proj-1", stored.path))
            assertEquals("对账文档", refs.single().title)
            assertEquals(stored.docId, refs.single().docId)
            assertEquals(stored.lineCount.toInt(), refs.single().lines)
            assertEquals(stored.charCount.toInt(), refs.single().chars)
            assertEquals(
                raw,
                (history.load("sess-1").first { it.id == "msg-running" }.parts.single() as MessagePart.Text).text
            )

            // 二次对账不能重复建文档/引用。
            assertEquals(0, materializer.reconcileCompleted())
            assertEquals(1, documents.listByProject("proj-1").size)
            val afterParts = history.load("sess-1").first { it.id == "msg-done" }.parts
            assertEquals(0, afterParts.filterIsInstance<MessagePart.DocumentRef>().size)
            assertEquals(1, afterParts.filterIsInstance<MessagePart.Text>()
                .flatMap { ArtifactScanner.scan(it.text) }.count { it is ArtifactSegment.Reference })
            TestObservations.record(
                "S2_reconcile",
                "processed=$processed,rows=${documents.listByProject("proj-1").size}," +
                    "rawArtifact=${doneTexts.any { "</mederi artifact>" in it.text }}",
            )
        } finally {
            db.drainAndClose(1_000)
            driver.close()
        }
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test fun S2_reconcile() = reconcileReplacesRawMessageWithoutDuplicate()
}
