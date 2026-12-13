package xyz.mederi.artifact

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.db.TestObservations
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DocumentStoreTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    private fun document(blockIndex: Long, docId: String, path: String, body: String) = StoredDocument(
        docId = docId,
        projectId = "proj-1",
        sessionId = "sess-1",
        messageId = "msg-1",
        blockIndex = blockIndex,
        title = "文档 $blockIndex",
        path = path,
        mimeType = "text/markdown",
        contentHash = "hash-$docId",
        sizeBytes = body.toByteArray().size.toLong(),
        lineCount = body.lines().size.toLong(),
        charCount = body.length.toLong(),
        status = DocumentStore.STATUS_WRITTEN,
        contentMd = body,
        createdAt = "2026-12-12T09:00:00Z",
    )

    @Test
    fun documentRefSurvivesSerialization() {
        val ref = MessagePart.DocumentRef(
            docId = "doc-1",
            title = "设计说明",
            path = "projects/proj-1/documents/doc-1.md",
            contentHash = "abc123",
            lineCount = 12,
            charCount = 345,
        )
        val message = Message(
            sessionId = "sess-1",
            role = MessageRole.ASSISTANT,
            parts = listOf(MessagePart.Text("前面"), ref),
            createdAt = "2026-12-12T09:00:00Z",
        )

        val decoded = json.decodeFromString<Message>(json.encodeToString(message))
        val restored = decoded.parts[1] as MessagePart.DocumentRef
        assertEquals(ref, restored)

        // 旧历史（无 DocumentRef 子类型）仍可解码
        val legacy = """{"sessionId":"sess-1","role":"USER","parts":[{"type":"xyz.mederi.domain.model.MessagePart.Text","text":"旧消息"}],"createdAt":"2026-01-01T00:00:00Z"}"""
        assertEquals(MessagePart.Text("旧消息"), json.decodeFromString<Message>(legacy).parts.single())

        TestObservations.record("S1_docref_roundtrip", "docId=${restored.docId},mimeType=${restored.mimeType}")
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test
    fun S1_docref_roundtrip() = documentRefSurvivesSerialization()

    @Test
    fun insertLookupDeleteByMessage() = runBlocking {
        val dbFile = File.createTempFile("mederi-docstore", ".db")
        dbFile.deleteOnExit()
        val driver = JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        val store = DocumentStore(db)

        val first = document(0L, "doc-1", "projects/proj-1/documents/doc-1.md", "# 文档 0\n正文")
        val second = document(1L, "doc-2", "projects/proj-1/documents/doc-2.md", "# 文档 1\n正文")
        store.insert(first)
        store.insert(second)

        val found = store.findByMessageBlock("msg-1", 1)
        assertEquals(second, found)
        assertEquals(first, store.findByProjectDoc("proj-1", "doc-1"))
        assertEquals(2, store.listByProject("proj-1").size)

        val deleted = store.deleteByMessage("msg-1")
        assertEquals(listOf(first.path, second.path), deleted)
        assertNull(store.findByMessageBlock("msg-1", 0))
        assertNull(store.findByMessageBlock("msg-1", 1))
        assertEquals(0, store.listByProject("proj-1").size)

        TestObservations.record(
            "S1_store_crud",
            "found=${found?.docId},deleted=${deleted.size},remaining=${store.listByProject("proj-1").size}",
        )
        db.drainAndClose(1_000)
        driver.close()
    }

    /** 机验用例名：与契约 case id 一一对应。 */
    @Test
    fun S1_store_crud() = insertLookupDeleteByMessage()
}
