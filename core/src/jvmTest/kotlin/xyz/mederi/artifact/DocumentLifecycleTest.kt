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

/** 文档生命周期端到端：真实 SQLite + 临时项目文档根，覆盖删消息/回滚/删会话的索引与文件级联。 */
class DocumentLifecycleTest {

    private companion object {
        const val SESSION = "sess-1"
        const val PROJECT = "proj-1"
        const val NOW = "2026-12-12T09:00:00Z"
    }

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

    private fun harness(): Harness {
        val tmp = Files.createTempDirectory("mederi-document-lifecycle").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").also { it.mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        val documents = DocumentStore(db)
        val files = DocumentFileStore(projectsDir)
        val cascade = SqliteDocumentCascade(db, documents, files)
        val history = SqliteHistoryStore(db, documentCascade = cascade)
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

    private fun artifact(title: String, body: String): String =
        "前言\n<mederi artifact title=\"$title\" type=\"text/markdown\">\n$body\n</mederi artifact>\n后记"

    private suspend fun Harness.appendAssistant(id: String, text: String) {
        history.append(
            SESSION,
            Message(
                id = id,
                sessionId = SESSION,
                role = MessageRole.ASSISTANT,
                parts = listOf(MessagePart.Text(text)),
                status = MessageStatus.COMPLETED,
                createdAt = NOW,
                turnId = "turn-1",
            )
        )
    }

    private suspend fun Harness.storedPath(messageId: String, ordinal: Int = 0): String =
        assertNotNull(documents.findByMessageBlock(messageId, ordinal)).path

    private suspend fun Harness.storedDocId(messageId: String, ordinal: Int = 0): String =
        assertNotNull(documents.findByMessageBlock(messageId, ordinal)).docId

    private suspend fun Harness.rowCount(): Int = documents.listByProject(PROJECT).size

    @Test
    fun deletingMessageDeletesDocumentAndFile() = runBlocking {
        val h = harness()
        try {
            h.appendAssistant("msg-keep", artifact("保留", "# 保留正文"))
            h.appendAssistant("msg-gone", artifact("删除", "# 待删正文"))
            assertEquals(2, h.materializer.materializeTurn(SESSION, null, PROJECT).documentCount)

            val gonePath = h.storedPath("msg-gone")
            assertTrue(h.files.exists(PROJECT, gonePath))
            assertEquals(2, h.rowCount())

            // HistoryStore 没有单消息删除 API；rollbackTo(seq) 是消息级删除的持久化原语。
            h.history.rollbackTo(SESSION, 0)

            assertNull(h.documents.findByMessageBlock("msg-gone", 0))
            assertFalse(h.files.exists(PROJECT, gonePath))
            assertEquals(1, h.rowCount())
            assertEquals(listOf("msg-keep"), h.history.load(SESSION).map { it.id })
            val keptParts = h.history.load(SESSION).single().parts
            assertEquals(0, keptParts.filterIsInstance<MessagePart.DocumentRef>().size)
            val keptRefs = keptParts.filterIsInstance<MessagePart.Text>()
                .flatMap { ArtifactScanner.scan(it.text) }.filterIsInstance<ArtifactSegment.Reference>()
            assertEquals(1, keptRefs.size)
            assertEquals("保留", keptRefs.single().title)
            assertTrue(h.files.exists(PROJECT, h.storedPath("msg-keep")))
            assertEquals(h.storedDocId("msg-keep", 0), keptRefs.single().docId)

            TestObservations.record(
                "S4_delete_message",
                "rows=${h.rowCount()},fileGone=${!h.files.exists(PROJECT, gonePath)},messages=${h.history.load(SESSION).size}",
            )
        } finally {
            h.close()
        }
    }

    @Test
    fun rollbackDeletesLaterDocuments() = runBlocking {
        val h = harness()
        try {
            h.appendAssistant("msg-first", artifact("一", "# 一"))
            h.appendAssistant("msg-mid", artifact("二", "# 二"))
            h.appendAssistant("msg-last", artifact("三", "# 三"))
            assertEquals(3, h.materializer.materializeTurn(SESSION, null, PROJECT).documentCount)

            val lastPath = h.storedPath("msg-last")
            val midPath = h.storedPath("msg-mid")
            assertTrue(h.files.exists(PROJECT, lastPath))

            h.history.rollbackTo(SESSION, 1)

            assertEquals(listOf("msg-first", "msg-mid"), h.history.load(SESSION).map { it.id })
            assertNull(h.documents.findByMessageBlock("msg-last", 0))
            assertFalse(h.files.exists(PROJECT, lastPath))
            assertEquals(2, h.rowCount())
            assertNotNull(h.documents.findByMessageBlock("msg-mid", 0))
            assertTrue(h.files.exists(PROJECT, midPath))

            TestObservations.record(
                "S4_rollback",
                "rows=${h.rowCount()},lastFileGone=${!h.files.exists(PROJECT, lastPath)},kept=${h.history.load(SESSION).size}",
            )
        } finally {
            h.close()
        }
    }

    @Test
    fun deletingSessionDeletesDocuments() = runBlocking {
        val h = harness()
        try {
            h.appendAssistant("msg-a", artifact("甲", "# 甲"))
            h.appendAssistant("msg-b", artifact("乙", "# 乙"))
            assertEquals(2, h.materializer.materializeTurn(SESSION, null, PROJECT).documentCount)
            val paths = listOf(h.storedPath("msg-a"), h.storedPath("msg-b"))
            assertTrue(paths.all { h.files.exists(PROJECT, it) })

            h.history.delete(SESSION)

            assertEquals(0, h.rowCount())
            assertEquals(0, paths.count { h.files.exists(PROJECT, it) })
            assertTrue(h.history.load(SESSION).isEmpty())

            TestObservations.record(
                "S4_delete_session",
                "rows=${h.rowCount()},filesLeft=${paths.count { h.files.exists(PROJECT, it) }},messages=${h.history.load(SESSION).size}",
            )
        } finally {
            h.close()
        }
    }

    @Test
    fun twoArtifactsMaterializeAndCascadeOnDelete() = runBlocking {
        val h = harness()
        try {
            val raw = artifact("文档一", "# 一\n第一段") + "\n" + artifact("文档二", "# 二\n第二段")
            h.appendAssistant("msg-e2e", raw)

            val result = h.materializer.materializeMessage(SESSION, "msg-e2e", PROJECT)
            assertTrue(result.success, result.failures.toString())
            assertEquals(2, result.documentCount)
            val parts = h.history.load(SESSION).single().parts
            assertEquals(0, parts.filterIsInstance<MessagePart.DocumentRef>().size)
            assertFalse(parts.filterIsInstance<MessagePart.Text>().any { "</mederi artifact>" in it.text })
            val refs = parts.filterIsInstance<MessagePart.Text>()
                .flatMap { ArtifactScanner.scan(it.text) }.filterIsInstance<ArtifactSegment.Reference>()
            assertEquals(2, refs.size)
            assertEquals(2, refs.map { it.docId }.toSet().size)
            assertEquals(listOf("文档一", "文档二"), refs.map { it.title })
            val paths = listOf(h.storedPath("msg-e2e", 0), h.storedPath("msg-e2e", 1))
            assertEquals(2, paths.toSet().size)
            assertTrue(paths.all { h.files.exists(PROJECT, it) })
            assertTrue(paths.all { h.files.read(PROJECT, it).startsWith("# ") })
            assertEquals(2, h.rowCount())

            h.history.rollbackTo(SESSION, -1)

            assertEquals(0, h.rowCount())
            assertEquals(0, paths.count { h.files.exists(PROJECT, it) })
            assertTrue(h.history.load(SESSION).isEmpty())

            TestObservations.record(
                "S4_e2e",
                "docs=${result.documentCount},refs=${refs.size},rowsAfter=${h.rowCount()},filesAfter=${paths.count { h.files.exists(PROJECT, it) }}",
            )
        } finally {
            h.close()
        }
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test fun S4_delete_message() = deletingMessageDeletesDocumentAndFile()
    @Test fun S4_rollback() = rollbackDeletesLaterDocuments()
    @Test fun S4_delete_session() = deletingSessionDeletesDocuments()
    @Test fun S4_e2e() = twoArtifactsMaterializeAndCascadeOnDelete()
}
