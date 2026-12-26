package xyz.mederi.store

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.Mederi.Companion.DATA_DB_VERSION
import xyz.mederi.api.exception.MederiStateException
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.kanban.RequirementManager
import xyz.mederi.store.db.DatabaseManager
import java.io.File
import java.util.Properties
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 需求看板存储（data.db v8）+ Manager 修订门禁测试。
 *
 * - ac1 迁移建表：[migrateDataDb_buildsV8Tables] / [freshDatabase_hasV8Tables]
 * - ac2 CRUD 往返：[crud_roundTrips]
 * - ac3 修订门禁正负两路：[update_withoutRevisionNote_rejected] /
 *   [update_withRevisionNote_appendsRevisionAndChangedFields]
 */
class SqliteRequirementStoreTest {

    // ─────────────────────────── ac1：迁移建表 ───────────────────────────

    @Test
    fun migrateDataDb_buildsV8Tables() {
        withDriver { driver ->
            // 模拟已跑到 v7 的用户库：v8 之前涉及的表必须先在（v10 起 ALTER sessions/documents
            // 才能生效），requirements 表（v8）尚不存在——由迁移补建。
            driver.execute(
                null,
                """
                CREATE TABLE IF NOT EXISTS sessions (
                    id TEXT NOT NULL PRIMARY KEY,
                    project_id TEXT NOT NULL,
                    title TEXT NOT NULL,
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL,
                    payload TEXT NOT NULL
                );
                CREATE TABLE IF NOT EXISTS diffs (
                    id TEXT NOT NULL PRIMARY KEY,
                    payload TEXT NOT NULL
                )
                """.trimIndent(),
                0,
            )
            driver.execute(null, "PRAGMA user_version = 7", 0)
            Mederi.migrateDataDb(driver)

            assertEquals(DATA_DB_VERSION, driver.readUserVersion())
            assertTrue(driver.objectExists("table", "requirements"), "requirements 表应被 v8 迁移创建")
            assertTrue(driver.objectExists("table", "requirement_revisions"), "requirement_revisions 表应被 v8 迁移创建")
            assertTrue(driver.objectExists("index", "idx_requirements_project"), "requirements 索引应被创建")
            assertTrue(driver.objectExists("index", "idx_requirement_revisions_req"), "revisions 索引应被创建")
        }
    }

    @Test
    fun freshDatabase_hasV8Tables() {
        withDriver { driver ->
            // 全新库：Schema.create 即建全部表（含 requirements），迁移幂等。
            MederiDataDatabase.Schema.create(driver)
            assertTrue(driver.objectExists("table", "requirements"))
            assertTrue(driver.objectExists("table", "requirement_revisions"))
            assertTrue(driver.objectExists("index", "idx_requirements_project"))
            assertTrue(driver.objectExists("index", "idx_requirement_revisions_req"))

            // 迁移幂等路径：user_version 0 → 当前版本，CREATE IF NOT EXISTS 不报错。
            Mederi.migrateDataDb(driver)
            assertEquals(DATA_DB_VERSION, driver.readUserVersion())
        }
    }

    // ─────────────────────────── ac2：CRUD 往返 ───────────────────────────

    @Test
    fun crud_roundTrips() = runBlocking {
        withHarness { harness ->
            val store = harness.store
            val p = "proj-1"

            store.insert(requirement("req-1", p, RequirementType.REQUIREMENT, "t1", "s1", "d1", RequirementStatus.DONE, 1000L, 1000L))
            store.insert(requirement("req-2", p, RequirementType.BUG, "t2", "s2", "d2", RequirementStatus.DONE, 1500L, 2000L))
            store.insert(requirement("req-3", p, RequirementType.REQUIREMENT, "t3", "", "d3", RequirementStatus.IN_PROGRESS, 2500L, 3000L))

            // listByProject：updated_at 降序（3000 > 2000 > 1000）
            assertEquals(listOf("req-3", "req-2", "req-1"), store.listByProject(p).map { it.id })

            // listDone：只含 DONE，updated_at 降序
            assertEquals(listOf("req-2", "req-1"), store.listDone(p, 1, 10).map { it.id })
            // 分页：pageSize=1 两页
            assertEquals(listOf("req-2"), store.listDone(p, 1, 1).map { it.id })
            assertEquals(listOf("req-1"), store.listDone(p, 2, 1).map { it.id })

            // get：payload 往返保真（summary/detail/枚举）
            val got = store.get("req-1")!!
            assertEquals("s1", got.summary)
            assertEquals("d1", got.detail)
            assertEquals(RequirementType.REQUIREMENT, got.type)
            assertEquals(RequirementStatus.DONE, got.status)
        }
    }

    // ─────────────────────────── ac3：修订门禁 ───────────────────────────

    /**
     * 旧库 payload 仍含已删除的 `linkedSessionIds` 键：decode 必须忽略它而不崩
     * （[SqliteRequirementStore] 的 Json 配置 `ignoreUnknownKeys = true`）。
     */
    @Test
    fun legacyPayloadWithRemovedLinkedSessionIdsKey_stillDecodes() = runBlocking {
        withHarness { harness ->
            harness.db.write {
                harness.db.database.dataDatabaseQueries.insertRequirement(
                    id = "req-legacy",
                    project_id = "proj-1",
                    type = "REQUIREMENT",
                    title = "旧卡",
                    status = "BACKLOG",
                    created_at = "1",
                    updated_at = "2",
                    payload = """{"id":"req-legacy","projectId":"proj-1","type":"REQUIREMENT","title":"旧卡",""" +
                        """"summary":"s","detail":"d","status":"BACKLOG","createdAt":1,"updatedAt":2,"linkedSessionIds":["s1"]}""",
                )
            }
            val got = harness.store.get("req-legacy")
            assertNotNull(got, "旧 payload 含已删除键必须正常解码")
            assertEquals("旧卡", got.title)
            assertEquals(RequirementStatus.BACKLOG, got.status)
        }
    }

    @Test
    fun update_withoutRevisionNote_rejected() = runBlocking {
        withHarness { harness ->
            val store = harness.store
            val p = "proj-1"
            val req = requirement("req-x", p, RequirementType.REQUIREMENT, "A", "", "", RequirementStatus.BACKLOG, 1000L, 1000L)
            store.insert(req)

            // 修订说明空白 → 拒绝（MediStateException），且未落库
            assertFailsWith<MederiStateException> {
                harness.manager.update(req.copy(title = "B"), "   ", "sess")
            }
            assertEquals(1000L, store.get("req-x")!!.updatedAt, "被拒绝的 update 不应刷新 updatedAt")
            assertEquals("A", store.get("req-x")!!.title, "被拒绝的 update 不应改动数据")
            assertEquals(emptyList(), store.listRevisions("req-x"), "被拒绝的 update 不应产生修订行")
        }
    }

    @Test
    fun update_withRevisionNote_appendsRevisionAndChangedFields() = runBlocking {
        withHarness { harness ->
            val store = harness.store
            val p = "proj-1"
            val req = requirement("req-y", p, RequirementType.REQUIREMENT, "A", "s", "", RequirementStatus.BACKLOG, 1000L, 1000L)
            store.insert(req)

            // 改 title + status
            harness.setNow(2000L)
            val updated = harness.manager.update(req.copy(title = "B", status = RequirementStatus.IN_PROGRESS), "改标题并启动", "sess")
            assertEquals(2000L, updated.updatedAt, "updatedAt 应刷新为当前时钟")
            assertEquals(1000L, updated.createdAt, "createdAt 应保持不变")
            assertEquals("B", store.get("req-y")!!.title)
            assertEquals(RequirementStatus.IN_PROGRESS, store.get("req-y")!!.status)

            // 修订行：note 一致，changedFields 含 title + status
            val revs = store.listRevisions("req-y")
            assertEquals(1, revs.size)
            assertEquals("改标题并启动", revs[0].revisionNote)
            assertTrue("title" in revs[0].changedFields, "changedFields 应含 title")
            assertTrue("status" in revs[0].changedFields, "changedFields 应含 status")

            // updateStatus 独立门禁
            harness.setNow(3000L)
            val statusOnly = harness.manager.updateStatus("req-y", RequirementStatus.DONE, "验证通过", "sess")
            assertEquals(3000L, statusOnly.updatedAt)
            assertEquals(RequirementStatus.DONE, statusOnly.status)
            val revs2 = store.listRevisions("req-y")
            assertEquals(2, revs2.size)
            val lastRev = revs2.maxBy { it.createdAt }
            assertTrue("status" in lastRev.changedFields, "changedFields 应含 status")
            assertTrue("sessionRecords" in lastRev.changedFields, "会话痕迹自动记录应派生变更字段")
        }
    }

    // ─────────────────────────── 辅助 ───────────────────────────

    private fun requirement(
        id: String,
        projectId: String,
        type: RequirementType,
        title: String,
        summary: String,
        detail: String,
        status: RequirementStatus,
        createdAt: Long,
        updatedAt: Long,
    ) = Requirement(
        id = id,
        projectId = projectId,
        type = type,
        title = title,
        summary = summary,
        detail = detail,
        status = status,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    /** 临时文件 SQLite driver + DatabaseManager，跑完即关（照 ModelRequestStoreListAllTest 先例）。 */
    private inline fun withDriver(block: (SqlDriver) -> Unit) {
        val file = File.createTempFile("mederi-requirement-migrate", ".db")
        try {
            val properties = Properties().apply { setProperty("foreign_keys", "true") }
            val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", properties)
            try {
                block(driver)
            } finally {
                driver.close()
            }
        } finally {
            file.delete()
        }
    }

    /** 内存态存储 + Manager 装配（可控时钟），供 CRUD / 门禁用例。 */
    private suspend inline fun withHarness(block: suspend (Harness) -> Unit) {
        val file = File.createTempFile("mederi-requirement", ".db")
        try {
            val properties = Properties().apply { setProperty("foreign_keys", "true") }
            val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", properties)
            try {
                MederiDataDatabase.Schema.create(driver)
                val db = DatabaseManager(driver)
                try {
                    val store = SqliteRequirementStore(db)
                    val clockMs = AtomicLong(1_000L)
                    val eventBus = MutableSharedFlow<MederiEvent>(
                        extraBufferCapacity = 64,
                        onBufferOverflow = BufferOverflow.DROP_OLDEST,
                    )
                    val manager = RequirementManager(store, eventBus, clock = { clockMs.get() })
                    block(Harness(store, manager, clockMs, db))
                } finally {
                    db.drainAndClose(2_000)
                }
            } finally {
                driver.close()
            }
        } finally {
            file.delete()
        }
    }

    private class Harness(
        val store: SqliteRequirementStore,
        val manager: RequirementManager,
        private val clockMs: AtomicLong,
        val db: DatabaseManager,
    ) {
        fun setNow(ms: Long) = clockMs.set(ms)
    }

    // ── sqlite_master 直读（照 Mederi.migrateDataDb / verifyV4Schema 先例） ──

    private fun SqlDriver.readUserVersion(): Int = executeQuery(
        null,
        "PRAGMA user_version",
        { cursor -> QueryResult.Value(if (cursor.next().value) cursor.getLong(0)?.toInt() ?: 0 else 0) },
        0,
    ).value

    private fun SqlDriver.objectExists(type: String, name: String): Boolean = executeQuery(
        null,
        "SELECT 1 FROM sqlite_master WHERE type='$type' AND name='$name'",
        { cursor -> QueryResult.Value(cursor.next().value) },
        0,
    ).value
}
