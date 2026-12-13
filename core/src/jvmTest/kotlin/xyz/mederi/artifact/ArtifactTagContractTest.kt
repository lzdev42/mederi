package xyz.mederi.artifact

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.cash.sqldelight.db.QueryResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.Message
import xyz.mederi.domain.model.MessagePart
import xyz.mederi.domain.model.MessageRole
import xyz.mederi.domain.model.MessageStatus
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.domain.model.SubagentRole
import xyz.mederi.prompt.SystemPrompts
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteHistoryStore
import xyz.mederi.store.sqlite.SqliteSessionStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** ST0 标签协议契约：`<mederi artifact>` 开闭标签 / 自描述紧凑标签 / 未闭合原文保留。 */
class ArtifactTagContractTest {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Test
    fun SCAN1_open_close() {
        val text = "<mederi artifact title=\"交付报告\">\n# T\nabc\n</mederi artifact>"
        val segments = ArtifactScanner.scan(text)

        assertEquals(1, segments.size)
        val artifact = segments.single() as ArtifactSegment.Artifact
        assertEquals("交付报告", artifact.title)
        assertEquals("# T\nabc", artifact.body)
        assertEquals(7, artifact.body.length)

        record("SCAN1_open_close", "title=${artifact.title},body_chars=${artifact.body.length},segments=${segments.size}")
    }

    @Test
    fun SCAN2_compact_tag() {
        val text = "<mederi artifact title=\"T\" docId=\"doc_x\" url=\"u\" lines=\"3\" chars=\"9\"/>"
        val segments = ArtifactScanner.scan(text)

        assertEquals(1, segments.size)
        val reference = segments.single() as ArtifactSegment.Reference
        assertEquals("doc_x", reference.docId)
        assertEquals("u", reference.url)
        assertEquals(3, reference.lines)
        assertEquals(9, reference.chars)
        assertEquals(text.length, reference.rawEnd)
        val compact = segments.any { it is ArtifactSegment.Reference }
        val materializable = segments.any { it is ArtifactSegment.Artifact }

        record("SCAN2_compact_tag", "compact=$compact,materializable=$materializable")
    }

    @Test
    fun SCAN3_unclosed() {
        val text = "<mederi artifact title=\"T\">\n# 未完成"
        val segments = ArtifactScanner.scan(text)

        assertEquals(1, segments.size)
        val raw = segments.single() as? ArtifactSegment.Text
        assertEquals(text, raw?.text)
        assertTrue(segments.none { it is ArtifactSegment.Artifact })

        record("SCAN3_unclosed", "unclosed_raw_kept=${raw?.text == text}")
    }

    // ---- 引号内 `>` 的标题：开标签不得被提前截断 ----

    @Test
    fun STRESS1_gt_in_quoted_title() {
        val text = "<mederi artifact title=\"交付报告 · <mederi artifact> 协议落地\">body</mederi artifact>"
        val segments = ArtifactScanner.scan(text)

        val artifact = segments.singleOrNull() as? ArtifactSegment.Artifact
        val titleOk = artifact?.title == "交付报告 · <mederi artifact> 协议落地"
        val bodyOk = artifact?.body == "body"
        record(
            "STRESS1_gt_in_quoted_title",
            if (titleOk && bodyOk) "title_with_gt_ok=true,body_ok=true"
            else "title_ok=$titleOk,body_ok=$bodyOk",
        )
        assertTrue(titleOk, "title=${artifact?.title}")
        assertTrue(bodyOk, "body=${artifact?.body}")
    }

    // ---- ST1：落盘 + 紧凑标签替换契约 ----

    /** 独立夹具：临时 projects 目录 + sqlite data.db，其余与 ArtifactMaterializerTest 同构。 */
    private class Harness(
        private val driver: JdbcSqliteDriver,
        private val db: DatabaseManager,
        val history: SqliteHistoryStore,
        val documents: DocumentStore,
        val files: DocumentFileStore,
        val sessions: InMemorySessionStore,
        val materializer: ArtifactMaterializer,
        val restore: ArtifactEnvelopeRestore,
    ) {
        fun close() = runBlocking { db.drainAndClose(1_000); driver.close() }
    }

    private fun harness(): Harness {
        val tmp = Files.createTempDirectory("mederi-tag-contract").toFile().also { it.deleteOnExit() }
        val projectsDir = File(tmp, "projects").apply { mkdirs() }
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        Mederi.migrateDataDb(driver)
        val db = DatabaseManager(driver)
        val history = SqliteHistoryStore(db)
        val documents = DocumentStore(db)
        val files = DocumentFileStore(projectsDir)
        val sessions = InMemorySessionStore()
        return Harness(
            driver = driver,
            db = db,
            history = history,
            documents = documents,
            files = files,
            sessions = sessions,
            materializer = ArtifactMaterializer(history, documents, files, sessions),
            restore = ArtifactEnvelopeRestore(history, sessions, documents),
        )
    }

    private suspend fun Harness.append(text: String) {
        history.append(
            "sess-1",
            Message(
                id = "msg-1",
                sessionId = "sess-1",
                role = MessageRole.ASSISTANT,
                parts = listOf(MessagePart.Text(text)),
                status = MessageStatus.COMPLETED,
                createdAt = "2026-12-12T09:00:00Z",
                turnId = "turn-1",
            )
        )
    }

    private suspend fun Harness.text(): String =
        history.load("sess-1").first { it.id == "msg-1" }.parts.filterIsInstance<MessagePart.Text>().single().text

    private suspend fun Harness.insertSession(projectId: String) {
        sessions.insert(
            Session(
                id = "sess-1",
                projectId = projectId,
                title = "存量会话",
                status = SessionStatus.IDLE,
                agentMode = AgentMode.AUTONOMOUS,
                aiModel = null,
                reasoningLevel = null,
                createdAt = "2026-12-12T09:00:00Z",
                updatedAt = "2026-12-12T09:00:00Z",
            )
        )
    }

    private suspend fun Harness.appendParts(parts: List<MessagePart>) {
        history.append(
            "sess-1",
            Message(
                id = "msg-1",
                sessionId = "sess-1",
                role = MessageRole.ASSISTANT,
                parts = parts,
                status = MessageStatus.COMPLETED,
                createdAt = "2026-12-12T09:00:00Z",
                turnId = "turn-1",
            )
        )
    }

    private suspend fun Harness.parts(): List<MessagePart> =
        history.load("sess-1").first { it.id == "msg-1" }.parts

    private fun legacyRef() = MessagePart.DocumentRef(
        docId = "doc_x",
        title = "交付报告",
        path = "projects/p/documents/2026/doc_x.md",
        mimeType = "text/markdown",
        contentHash = "h",
        lineCount = 80,
        charCount = 6762,
    )

    private suspend fun Harness.insertDoc(contentMd: String) {
        val ref = legacyRef()
        documents.insert(
            StoredDocument(
                docId = ref.docId,
                projectId = "p",
                sessionId = "sess-1",
                messageId = "msg-1",
                blockIndex = 0,
                title = ref.title,
                path = ref.path,
                mimeType = ref.mimeType,
                contentHash = ref.contentHash,
                sizeBytes = contentMd.length.toLong(),
                lineCount = ref.lineCount.toLong(),
                charCount = ref.charCount.toLong(),
                status = DocumentStore.STATUS_WRITTEN,
                contentMd = contentMd,
                createdAt = "2026-12-12T09:00:00Z",
            )
        )
    }

    private fun artifact(text: String): String =
        "<mederi artifact title=\"交付报告\" type=\"text/markdown\">\n$text\n</mederi artifact>"

    // ---- ST2：存量 DocumentRef 启动迁移契约 ----

    @Test
    fun RST1_docref_to_tag() = runBlocking {
        val h = harness()
        try {
            h.insertSession("p")
            h.insertDoc("# 交付报告\n正文")
            h.appendParts(
                listOf(
                    MessagePart.Text("报告开始"),
                    MessagePart.Text(" "),
                    legacyRef(),
                    MessagePart.Text(" "),
                    MessagePart.Text("报告结束"),
                )
            )

            val count = h.restore.restoreAll()
            val parts = h.parts()
            val tags = parts.filterIsInstance<MessagePart.Text>().filter { it.text.contains("<mederi artifact") }
            val docrefsAfter = parts.count { it is MessagePart.DocumentRef }
            val compactTag = docrefsAfter == 0 &&
                tags.singleOrNull()?.text?.contains("docId=\"doc_x\"") == true &&
                tags.singleOrNull()?.text?.contains("lines=\"80\"") == true &&
                tags.singleOrNull()?.text?.contains("chars=\"6762\"") == true
            val blankRemoved = parts.none { it is MessagePart.Text && it.text.isBlank() }
            val secondCount = h.restore.restoreAll()
            val idempotent = secondCount == 0 && h.parts() == parts

            record(
                "RST1_docref_to_tag",
                if (count == 1 && compactTag && blankRemoved && idempotent) {
                    "docrefs_after=0,compact_tag=true"
                } else {
                    "docrefs_after=${docrefsAfter},compact_tag=$compactTag,count=$count," +
                        "blank_removed=$blankRemoved,idempotent=$idempotent"
                },
            )
            assertEquals(1, count)
            assertEquals(0, docrefsAfter)
            assertTrue(compactTag, parts.toString())
            assertTrue(blankRemoved, parts.toString())
            assertTrue(idempotent, "second_count=$secondCount,parts=${h.parts()}")
        } finally {
            h.close()
        }
    }

    @Test
    fun RST2_missing_contentmd() = runBlocking {
        val h = harness()
        try {
            h.insertSession("p")
            h.insertDoc("  ")
            h.appendParts(listOf(legacyRef()))

            val count = h.restore.restoreAll()
            val parts = h.parts()
            val docrefsKept = parts.count { it is MessagePart.DocumentRef }
            val noTag = parts.none { it is MessagePart.Text && it.text.contains("<mederi artifact") }

            record(
                "RST2_missing_contentmd",
                if (count == 0 && docrefsKept == 1 && noTag) "docrefs_kept=1" else
                    "docrefs_kept=${docrefsKept},count=$count,no_tag=$noTag",
            )
            assertEquals(0, count)
            assertEquals(1, docrefsKept)
            assertTrue(noTag, parts.toString())
        } finally {
            h.close()
        }
    }

    @Test
    fun MAT1_write_and_replace() = runBlocking {
        val h = harness()
        try {
            val body = "# 交付\n\n正文内容"
            h.append("报告开始\n${artifact(body)}\n报告结束")

            val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            val updated = h.text()
            val stored = h.documents.listByProject("proj-1").singleOrNull()
            val rows = h.documents.listByProject("proj-1").size
            val fileWritten = stored != null &&
                h.files.exists("proj-1", stored.path) &&
                h.files.read("proj-1", stored.path).contains(body)
            val compactTag = result.success && result.documentCount == 1 &&
                updated.contains("<mederi artifact title=\"交付报告\"") &&
                updated.contains("docId=\"doc_") &&
                updated.contains("lines=\"${body.lines().size}\"") &&
                updated.contains("chars=\"${body.length}\"") &&
                !updated.contains("</mederi artifact>") &&
                !updated.contains(body)

            record(
                "MAT1_write_and_replace",
                if (fileWritten && compactTag && rows == 1) {
                    "file_written=true,compact_tag=true,rows=1"
                } else {
                    "file_written=$fileWritten,compact_tag=$compactTag,rows=$rows"
                },
            )
            assertTrue(fileWritten, "file=${stored?.path ?: "none"}")
            assertTrue(compactTag, updated)
            assertEquals(1, rows)
        } finally {
            h.close()
        }
    }

    @Test
    fun MAT2_idempotent() = runBlocking {
        val h = harness()
        try {
            val raw = "开头\n${artifact("# 交付\n\n正文内容")}"
            h.append(raw)

            val first = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            val firstText = h.text()
            val second = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            val secondText = h.text()
            val rows = h.documents.listByProject("proj-1").size
            val rerunChanged = secondText != firstText || second.documentCount != 0

            record(
                "MAT2_idempotent",
                if (first.success && second.success && rows == 1 && !rerunChanged) {
                    "rerun_rows=1,rerun_changed=false"
                } else {
                    "rerun_rows=$rows,rerun_changed=$rerunChanged"
                },
            )
            assertTrue(first.success, first.failures.toString())
            assertTrue(second.success, second.failures.toString())
            assertEquals(1, rows)
            assertFalse(rerunChanged, secondText)
        } finally {
            h.close()
        }
    }

    @Test
    fun MAT3_surrounding() = runBlocking {
        val h = harness()
        try {
            val prefix = "报告开始"
            val suffix = "报告结束"
            h.append("$prefix\n${artifact("# 交付\n\n正文内容")}\n$suffix")

            val result = h.materializer.materializeMessage("sess-1", "msg-1", "proj-1")
            val updated = h.text()
            val surroundingKept = updated.startsWith("$prefix\n") && updated.endsWith("\n$suffix")

            record(
                "MAT3_surrounding",
                if (result.success && surroundingKept) "surrounding_kept=true" else "surrounding_kept=$surroundingKept",
            )
            assertTrue(result.success, result.failures.toString())
            assertTrue(surroundingKept, updated)
        } finally {
            h.close()
        }
    }

    // ---- ST4：提示词协议与真实库演练契约 ----

    @Test
    fun PRM1_prompt_protocol() {
        val prompts = listOf(
            SystemPrompts.build(AgentMode.APPROVAL),
            SystemPrompts.forSubagent(SubagentRole.EXECUTOR),
        )
        val newTag = prompts.all { it.contains("<mederi artifact title=") }
        val oldTagAbsent = prompts.all { !it.contains("<artifact title=") }

        record(
            "PRM1_prompt_protocol",
            if (newTag && oldTagAbsent) "prompt_tag=true,old_tag_absent=true" else
                "prompt_tag=$newTag,old_tag_absent=$oldTagAbsent",
        )
        assertTrue(newTag, "主提示词与执行器提示词都应写明 <mederi artifact> 交付标签")
        assertTrue(oldTagAbsent, "旧 <artifact title= 协议不得残留")
    }

    private fun hasDocumentRef(payload: String): Boolean {
        return runCatching {
            json.decodeFromString<Message>(payload).parts.any { it is MessagePart.DocumentRef }
        }.getOrElse {
            // 极旧 payload 字段名漂移导致解码失败时，按序列化子类型名兜底识别。
            payload.contains("\"DocumentRef\"") || payload.contains("MessagePart.DocumentRef")
        }
    }

    /** 环境变量给出真实 data.db（或其所在 configDir）；演练只在临时副本上改写。 */
    @Test
    fun REAL1_restore_real_copy() = runBlocking {
        val sourceEnv = System.getenv("MEDERI_REAL_DB_SRC")
        if (sourceEnv.isNullOrBlank()) {
            record("REAL1_restore_real_copy", "env_missing=true")
            return@runBlocking
        }
        val source = File(sourceEnv)
        assertTrue(source.exists(), "MEDERI_REAL_DB_SRC not found: $sourceEnv")
        val sourceDb = if (source.isDirectory) {
            listOf(File(source, "data/data.db"), File(source, "data.db"))
                .firstOrNull { it.isFile }
                ?: error("No data.db under MEDERI_REAL_DB_SRC: $sourceEnv")
        } else source

        val tmp = Files.createTempDirectory("mederi-real-db-copy").toFile().apply { deleteOnExit() }
        val copy = File(tmp, sourceDb.name).apply {
            sourceDb.copyTo(this, overwrite = true)
            deleteOnExit()
        }
        // 与 Mederi.create 一样带 WAL：副本也带走未 checkpoint 的尾部数据。
        listOf("-wal", "-shm").forEach { suffix ->
            val sidecar = File(sourceDb.absolutePath + suffix)
            if (sidecar.isFile) File(copy.absolutePath + suffix).apply {
                sidecar.copyTo(this, overwrite = true)
                deleteOnExit()
            }
        }

        // 同 Mederi.create 的 driver/store 工厂：单写队列 + 同源 Sqlite store。
        val driver = JdbcSqliteDriver(
            url = "jdbc:sqlite:${copy.absolutePath}",
            properties = java.util.Properties().apply {
                put("foreign_keys", "true")
                put("journal_mode", "WAL")
                put("busy_timeout", "5000")
            },
        )
        val db = DatabaseManager(driver)
        try {
            MederiDataDatabase.Schema.create(driver)
            Mederi.migrateDataDb(driver)
            val restore = ArtifactEnvelopeRestore(
                historyStore = SqliteHistoryStore(db),
                sessionStore = SqliteSessionStore(db),
                documentStore = DocumentStore(db),
            )
            restore.restoreAll()

            // 直读副本 payload，不经过 store 缓存，统计仍未迁移的 DocumentRef 消息数。
            val payloads = driver.executeQuery(
                null,
                "SELECT payload FROM message_history",
                { cursor ->
                    val rows = mutableListOf<String>()
                    while (cursor.next().value) rows.add(cursor.getString(0) ?: "")
                    QueryResult.Value(rows.toList())
                },
                0,
            ).value
            val after = payloads.count(::hasDocumentRef)
            record("REAL1_restore_real_copy", "$after") // 裸整数：用例是数值区间比对
        } finally {
            db.drainAndClose(1_000)
            driver.close()
        }
    }

    private fun record(caseId: String, observed: String) {
        val file = File("build/tag-contract-observations.json").apply { parentFile?.mkdirs() }
        val existing = if (file.exists()) {
            runCatching {
                json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
            }.getOrNull() ?: emptyMap()
        } else emptyMap()
        file.writeText(json.encodeToString(existing + (caseId to observed)), Charsets.UTF_8)
    }
}
