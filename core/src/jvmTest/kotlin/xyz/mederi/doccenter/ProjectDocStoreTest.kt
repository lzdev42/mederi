package xyz.mederi.doccenter

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.config.MederiPaths
import xyz.mederi.db.data.MederiDataDatabase
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 文档中心 Store 行为：create→revise→list→read、版本快照结构、修订说明必填门禁、docId 格式。 */
class ProjectDocStoreTest {

    private fun tempDir() = Files.createTempDirectory("mederi-doccenter-store").toFile().also { it.deleteOnExit() }

    @Test
    fun createReviseListReadRoundTrip() = runBlocking {
        val tmp = tempDir()
        val projectsDir = File(tmp, MederiPaths.PROJECTS_DIR_NAME).also { it.mkdirs() }
        val store = ProjectDocStore(projectsDir)
        val projectId = "proj-doccenter"

        val created = store.create(projectId, "log", "评审纪要", "一次评审", "# 初稿\n内容A", slug = "review-notes")
        assertTrue(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}-review-notes").matches(created.docId))
        assertEquals(1, created.currentVersion)
        assertEquals("log", created.category)
        assertEquals("评审纪要", created.title)
        assertEquals(1, created.revisions.size)
        assertEquals("创建文档", created.revisions.first().note)

        // 目录结构：docs/log/<docId>/meta.json + v1.md
        val docDir = File(MederiPaths.projectDocCenterRoot(projectsDir, projectId), "log/${created.docId}")
        assertTrue(docDir.isDirectory)
        val metaFile = File(docDir, "meta.json")
        assertTrue(metaFile.isFile)
        assertEquals("# 初稿\n内容A", File(docDir, "v1.md").readText(Charsets.UTF_8))

        // meta.json 是结构化 DTO，不是手拼 JSON：可往返解码
        val metaOnDisk = Json.decodeFromString(ProjectDocStore.ProjectDocMeta.serializer(), metaFile.readText(Charsets.UTF_8))
        assertEquals(created.docId, metaOnDisk.docId)
        assertEquals(1, metaOnDisk.currentVersion)
        assertEquals("一次评审", metaOnDisk.description)

        // 修订：v2 全量快照 + 修订记录追加
        val revised = store.revise(projectId, created.docId, "# 定稿\n内容B", "补充结论", author = "会话A")
        assertEquals(2, revised.currentVersion)
        assertEquals(2, revised.revisions.size)
        assertEquals("补充结论", revised.revisions.last().note)
        assertEquals("会话A", revised.revisions.last().author)
        assertTrue(File(docDir, "v2.md").isFile)
        assertEquals("# 初稿\n内容A", File(docDir, "v1.md").readText(Charsets.UTF_8))
        assertEquals("# 定稿\n内容B", File(docDir, "v2.md").readText(Charsets.UTF_8))

        val list = store.list(projectId)
        assertEquals(1, list.size)
        val item = list.first()
        assertEquals(created.docId, item.docId)
        assertEquals("评审纪要", item.title)
        assertEquals(2, item.version)
        assertEquals("log", item.category)
        assertEquals("会话A", item.author)
        assertFalse(item.readOnly)

        val opened = store.read(projectId, created.docId)
        assertNotNull(opened)
        assertEquals("# 定稿\n内容B", opened.content)
        assertEquals(2, opened.meta.currentVersion)
        assertEquals(2, opened.meta.revisions.size)
    }

    @Test
    fun blankRevisionNoteRejectedAndNoWrite() = runBlocking {
        val tmp = tempDir()
        val projectsDir = File(tmp, MederiPaths.PROJECTS_DIR_NAME).also { it.mkdirs() }
        val store = ProjectDocStore(projectsDir)
        val created = store.create("proj-blank", "spec", "方案", "", "# v1", slug = "spec")

        val rejected = runCatching { store.revise("proj-blank", created.docId, "# v2", "   ") }
        assertTrue(rejected.isFailure)

        val docDir = File(MederiPaths.projectDocCenterRoot(projectsDir, "proj-blank"), "spec/${created.docId}")
        assertFalse(File(docDir, "v2.md").exists())
        assertEquals(1, Json.decodeFromString(
            ProjectDocStore.ProjectDocMeta.serializer(),
            File(docDir, "meta.json").readText(Charsets.UTF_8),
        ).currentVersion)
    }

    @Test
    fun scatteredMarkdownListedReadOnly() = runBlocking {
        val tmp = tempDir()
        val projectsDir = File(tmp, MederiPaths.PROJECTS_DIR_NAME).also { it.mkdirs() }
        val store = ProjectDocStore(projectsDir)
        val root = MederiPaths.projectDocCenterRoot(projectsDir, "proj-scatter")
        val guideDir = File(root, "guideline").also { it.mkdirs() }
        File(guideDir, "notes.md").writeText("# 手放笔记", Charsets.UTF_8)

        val list = store.list("proj-scatter")
        assertEquals(1, list.size)
        assertTrue(list.first().readOnly)
        assertEquals("notes", list.first().title)

        val opened = store.read("proj-scatter", "notes.md")
        assertNotNull(opened)
        assertTrue(opened.readOnly)
        assertEquals("# 手放笔记", opened.content)
        assertNull(store.read("proj-scatter", "missing.md"))
    }

    @Test
    fun duplicateSlugAppendsSequenceSuffix() = runBlocking {
        val tmp = tempDir()
        val projectsDir = File(tmp, MederiPaths.PROJECTS_DIR_NAME).also { it.mkdirs() }
        val store = ProjectDocStore(projectsDir)
        val first = store.create("proj-dup", "deliverable", "交付一", "", "a", slug = "ship")
        val second = store.create("proj-dup", "deliverable", "交付二", "", "b", slug = "ship")
        assertEquals("${first.docId.removeSuffix("ship")}ship-2", second.docId)
        assertEquals(2, store.list("proj-dup").size)
    }

    /**
     * 旧库升级：把 full schema 的 user_version 回退到 v9（模拟存量库），跑 migrateDataDb 后
     * 新列齐备、user_version 到当前版本、存量会话数据不丢（ALTER 幂等吞掉「列已存在」）。
     */
    @Test
    fun migrateFromV9AddsReadStateColumnsAndPreservesData() {
        val tmp = tempDir()
        val driver = JdbcSqliteDriver("jdbc:sqlite:${File(tmp, "data.db").absolutePath}")
        MederiDataDatabase.Schema.create(driver)
        driver.execute(null, "PRAGMA user_version = 9", 0)

        val sessionId = "sess-migrate-read"
        driver.execute(null, "INSERT INTO sessions (id, project_id, created_at, updated_at) VALUES ('$sessionId', 'proj', 't0', 't0')", 0)

        Mederi.migrateDataDb(driver)

        fun columns(table: String): Set<String> = driver.executeQuery(
            null, "PRAGMA table_info($table)",
            { cursor ->
                val names = mutableSetOf<String>()
                while (cursor.next().value) cursor.getString(1)?.let { names += it }
                app.cash.sqldelight.db.QueryResult.Value(names)
            }, 0,
        ).value
        val sessionCols = columns("sessions")
        val docCols = columns("documents")
        assertTrue("last_read_at" in sessionCols)
        assertTrue("read_at" in docCols)
        val readTableExists = driver.executeQuery(
            null, "SELECT 1 FROM sqlite_master WHERE type='table' AND name='doc_center_reads'",
            { cursor -> app.cash.sqldelight.db.QueryResult.Value(cursor.next().value) }, 0,
        ).value
        assertTrue(readTableExists)
        val version = driver.executeQuery(
            null, "PRAGMA user_version",
            { cursor -> app.cash.sqldelight.db.QueryResult.Value(if (cursor.next().value) cursor.getLong(0)?.toInt() ?: 0 else 0) },
            0,
        ).value
        assertEquals(Mederi.DATA_DB_VERSION, version)
        val preserved = driver.executeQuery(
            null, "SELECT id FROM sessions WHERE id = '$sessionId'",
            { cursor -> app.cash.sqldelight.db.QueryResult.Value(cursor.next().value) }, 0,
        ).value
        assertTrue(preserved)
        driver.close()
    }
}
