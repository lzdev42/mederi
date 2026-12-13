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
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 启动回填：只对 COMPLETED 且 artifact 闭合的消息物化，PROCESSING/未闭合/已物化消息跳过。 */
class ArtifactBackfillTest {

    private companion object {
        const val SESSION = "sess-backfill"
        const val PROJECT = "proj-backfill"
        const val NOW = "2026-12-12T09:00:00Z"
    }

    @Test
    fun backfillMaterializesCompletedMessagesOnly() = runBlocking {
        val tmp = Files.createTempDirectory("mederi-artifact-backfill").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").also { it.mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        try {
            val history = SqliteHistoryStore(db)
            val sessions = SqliteSessionStore(db)
            val documents = DocumentStore(db)
            val files = DocumentFileStore(projectsDir)
            val materializer = ArtifactMaterializer(history, documents, files, sessions)

            sessions.insert(
                Session(
                    id = SESSION,
                    projectId = PROJECT,
                    title = "存量会话",
                    status = SessionStatus.IDLE,
                    agentMode = AgentMode.AUTONOMOUS,
                    aiModel = null,
                    reasoningLevel = null,
                    createdAt = NOW,
                    updatedAt = NOW,
                )
            )
            val completeRaw = "正文\n<mederi artifact title=\"完成文档\" type=\"text/markdown\">\n# 完成\n\n内容\n</mederi artifact>"
            val processingRaw = "进行中\n<mederi artifact title=\"尚未完成\" type=\"text/markdown\">\n# 草稿\n</mederi artifact>"
            val unclosedRaw = "未闭合\n<mederi artifact title=\"半截\" type=\"text/markdown\">\n# 半截\n没有闭合标签"
            val alreadyRef = MessagePart.DocumentRef(
                docId = "doc-existing",
                title = "已物化",
                path = "projects/$PROJECT/documents/2026/doc-existing.md",
                mimeType = "text/markdown",
                contentHash = "hash-existing",
                lineCount = 1,
                charCount = 1,
            )
            listOf(
                Message(id = "msg-done", sessionId = SESSION, role = MessageRole.ASSISTANT, parts = listOf(MessagePart.Text(completeRaw)), createdAt = NOW),
                Message(id = "msg-running", sessionId = SESSION, role = MessageRole.ASSISTANT, parts = listOf(MessagePart.Text(processingRaw)), status = MessageStatus.PROCESSING, createdAt = NOW),
                Message(id = "msg-unclosed", sessionId = SESSION, role = MessageRole.ASSISTANT, parts = listOf(MessagePart.Text(unclosedRaw)), createdAt = NOW),
                Message(id = "msg-ref", sessionId = SESSION, role = MessageRole.ASSISTANT, parts = listOf(alreadyRef), createdAt = NOW),
            ).forEach { history.append(SESSION, it) }

            val processed = materializer.reconcileCompleted()

            assertEquals(1, processed)
            assertEquals(1, documents.listByProject(PROJECT).size)
            val done = history.load(SESSION).first { it.id == "msg-done" }
            assertEquals(0, done.parts.filterIsInstance<MessagePart.DocumentRef>().size)
            val doneTexts = done.parts.filterIsInstance<MessagePart.Text>()
            assertFalse(doneTexts.any { "</mederi artifact>" in it.text })
            val refs = doneTexts.flatMap { ArtifactScanner.scan(it.text) }.filterIsInstance<ArtifactSegment.Reference>()
            assertEquals(1, refs.size)
            val stored = assertNotNull(documents.findByMessageBlock("msg-done", 0))
            assertTrue(files.exists(PROJECT, stored.path))
            assertTrue(files.read(PROJECT, stored.path).contains("# 完成\n\n内容"))
            assertEquals("完成文档", refs.single().title)
            assertEquals(stored.docId, refs.single().docId)
            assertEquals(stored.lineCount.toInt(), refs.single().lines)
            assertEquals(stored.charCount.toInt(), refs.single().chars)

            val all = history.load(SESSION)
            assertEquals(processingRaw, (all.first { it.id == "msg-running" }.parts.single() as MessagePart.Text).text)
            assertEquals(unclosedRaw, (all.first { it.id == "msg-unclosed" }.parts.single() as MessagePart.Text).text)
            assertEquals(listOf(alreadyRef), all.first { it.id == "msg-ref" }.parts)
            assertNull(documents.findByMessageBlock("msg-running", 0))
            assertNull(documents.findByMessageBlock("msg-unclosed", 0))
            assertNull(documents.findByMessageBlock("msg-ref", 0))

            // 二次对账幂等：已物化消息只有紧凑标签，不能重复建文档。
            assertEquals(0, materializer.reconcileCompleted())
            assertEquals(1, documents.listByProject(PROJECT).size)
            val afterParts = history.load(SESSION).first { it.id == "msg-done" }.parts
            assertEquals(0, afterParts.filterIsInstance<MessagePart.DocumentRef>().size)
            assertEquals(1, afterParts.filterIsInstance<MessagePart.Text>()
                .flatMap { ArtifactScanner.scan(it.text) }.count { it is ArtifactSegment.Reference })

            TestObservations.record(
                "S4_backfill",
                "processed=$processed,rows=${documents.listByProject(PROJECT).size},refs=${refs.size}",
            )
        } finally {
            db.drainAndClose(1_000)
            driver.close()
        }
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test fun S4_backfill() = backfillMaterializesCompletedMessagesOnly()

    /** 读取旧会话时兜底：不依赖 turn 实时事件，materializeSession 也必须处理完整 artifact。 */
    @Test
    fun sessionReadMaterializesOldCompletedArtifact() = runBlocking {
        val tmp = Files.createTempDirectory("mederi-artifact-session-read").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").also { it.mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        try {
            val history = SqliteHistoryStore(db)
            val sessions = SqliteSessionStore(db)
            val documents = DocumentStore(db)
            val files = DocumentFileStore(projectsDir)
            val materializer = ArtifactMaterializer(history, documents, files, sessions)
            val sessionId = "sess-read-time"
            val projectId = "proj-read-time"
            sessions.insert(
                Session(
                    id = sessionId,
                    projectId = projectId,
                    title = "旧会话",
                    status = SessionStatus.IDLE,
                    agentMode = AgentMode.AUTONOMOUS,
                    aiModel = null,
                    reasoningLevel = null,
                    createdAt = NOW,
                    updatedAt = NOW,
                )
            )
            val raw = "报告\n<mederi artifact title=\"旧报告\" type=\"text/markdown\">\n# 旧报告\n\n正文\n</mederi artifact>"
            history.append(
                sessionId,
                Message(
                    id = "msg-old",
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    parts = listOf(MessagePart.Text(raw)),
                    createdAt = NOW,
                ),
            )

            val result = materializer.materializeSession(sessionId, projectId)

            assertTrue(result.success)
            val stored = assertNotNull(documents.findByMessageBlock("msg-old", 0))
            assertTrue(files.exists(projectId, stored.path))
            val message = history.load(sessionId).single { it.id == "msg-old" }
            assertEquals(0, message.parts.filterIsInstance<MessagePart.DocumentRef>().size)
            assertEquals(1, message.parts.filterIsInstance<MessagePart.Text>()
                .flatMap { ArtifactScanner.scan(it.text) }.count { it is ArtifactSegment.Reference })
            assertFalse(message.parts.filterIsInstance<MessagePart.Text>().any { "</mederi artifact>" in it.text })
        } finally {
            db.drainAndClose(1_000)
            driver.close()
        }
    }
}
