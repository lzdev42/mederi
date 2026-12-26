package xyz.mederi.kanban

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.domain.model.Requirement
import xyz.mederi.domain.model.RequirementStatus
import xyz.mederi.domain.model.RequirementType
import xyz.mederi.domain.model.Session
import xyz.mederi.domain.model.SessionRole
import xyz.mederi.domain.model.SessionStatus
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.SqliteRequirementStore
import xyz.mederi.store.db.DatabaseManager
import java.io.File
import java.util.Properties
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST1 核心契约：NONE 状态 + 会话痕迹模型的零迁移与自动记录。
 *
 * 真 RequirementManager + 临时目录 SqliteRequirementStore + 内存 SessionStore（标题快照来源），
 * 四例观测写入 core/build/kanban-session-records-observations.json（键值全字符串）。
 */
private val PRD_DETAIL = "# 问题定义\n夹具\n# 范围边界\n夹具\n# 需求与场景\n夹具\n# 规则模型\n夹具\n# 验收标准\n夹具"

class RequirementSessionRecordTest {

    companion object {
        private const val PROJECT = "proj-session-record"
        private const val LEGACY = "ST1_LEGACY_DONE_DECODES"
        private const val UPDATE = "ST1_UPDATE_RECORDS_SESSION"
        private const val STATUS = "ST1_STATUS_UPGRADES_ROLE"
        private const val TITLE = "ST1_TITLE_SNAPSHOT_REFRESH"

        private val observationFile = File("build/kanban-session-records-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }

        init {
            observationFile.delete()
        }

        private fun record(caseId: String, observed: String) {
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }
                .writeText(
                    json.encodeToString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observations.toMap(),
                    ),
                    Charsets.UTF_8,
                )
        }

        private fun session(id: String, title: String) = Session(
            id = id,
            projectId = PROJECT,
            title = title,
            status = SessionStatus.IDLE,
            agentMode = AgentMode.AUTONOMOUS,
            aiModel = null,
            reasoningLevel = null,
            createdAt = "2026-12-14T00:00:00Z",
            updatedAt = "2026-12-14T00:00:00Z",
        )
    }

    @Test
    fun legacyDonePayloadWithoutSessionRecordsDecodes() {
        // 存量 payload 无 sessionRecords 键：解码成功、痕迹为空、状态按枚举名解码。
        val legacyPayload = """
            {"id":"req-old","projectId":"$PROJECT","type":"REQUIREMENT","title":"旧卡",
             "summary":"","detail":"","status":"DONE","createdAt":1,"updatedAt":2}
        """.trimIndent()
        val decoded = Json.decodeFromString<Requirement>(legacyPayload)
        assertEquals(RequirementStatus.DONE, decoded.status)
        assertTrue(decoded.sessionRecords.isEmpty())

        record(LEGACY, "1")
    }

    @Test
    fun updateRecordsMaintainedInfoRole() = runBlocking {
        withHarness { harness ->
            val card = harness.manager.create(
                projectId = PROJECT, type = RequirementType.REQUIREMENT, title = "原卡",
                summary = "", detail = PRD_DETAIL, status = RequirementStatus.BACKLOG, sessionId = "",
            )
            val updated = harness.manager.update(card.copy(title = "改后"), "改标题", "s1")
            val entry = updated.sessionRecords.single()
            assertEquals("s1", entry.sessionId)
            assertEquals("旧标题", entry.title)
            assertEquals(setOf(SessionRole.MAINTAINED_INFO), entry.roles)

            val observed = entry.roles.single().name
            assertEquals("MAINTAINED_INFO", observed)
            record(UPDATE, observed)
        }
    }

    @Test
    fun statusUpgradeAddsProcessedTaskRole() = runBlocking {
        withHarness { harness ->
            val card = harness.manager.create(
                projectId = PROJECT, type = RequirementType.REQUIREMENT, title = "原卡",
                summary = "", detail = PRD_DETAIL, status = RequirementStatus.BACKLOG, sessionId = "",
            )
            harness.manager.update(card.copy(title = "改后"), "改标题", "s1")
            val updated = harness.manager.updateStatus(card.id, RequirementStatus.IN_PROGRESS, "开始处理", "s1")
            val entry = updated.sessionRecords.single()
            assertEquals(2, entry.roles.size, "同一会话应合并角色而不是新增记录")

            val observed = entry.roles.map { it.name }.sorted().joinToString(",")
            assertEquals("MAINTAINED_INFO,PROCESSED_TASK", observed)
            record(STATUS, observed)
        }
    }

    @Test
    fun titleSnapshotRefreshesOnLaterUpdate() = runBlocking {
        withHarness { harness ->
            val card = harness.manager.create(
                projectId = PROJECT, type = RequirementType.REQUIREMENT, title = "原卡",
                summary = "", detail = PRD_DETAIL, status = RequirementStatus.BACKLOG, sessionId = "",
            )
            harness.manager.update(card.copy(title = "改后"), "改标题", "s1")
            harness.sessions.update("s1", title = "新标题")
            harness.setNow(2_000L)
            val latest = requireNotNull(harness.manager.getDetail(card.id))
            val updated = harness.manager.update(latest.copy(summary = "补摘要"), "补摘要", "s1")
            val entry = updated.sessionRecords.single()
            assertEquals(2_000L, entry.updatedAt)

            val observed = entry.title
            assertEquals("新标题", observed)
            record(TITLE, observed)
        }
    }

    /** 临时文件 SQLite + 真 Manager（可控时钟、内存 SessionStore），照 SqliteRequirementStoreTest 装配。 */
    private suspend inline fun withHarness(block: suspend (Harness) -> Unit) {
        val file = File.createTempFile("mederi-requirement-session", ".db")
        try {
            val properties = Properties().apply { setProperty("foreign_keys", "true") }
            val driver = JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", properties)
            try {
                MederiDataDatabase.Schema.create(driver)
                val db = DatabaseManager(driver)
                try {
                    val store = SqliteRequirementStore(db)
                    val eventBus = MutableSharedFlow<MederiEvent>(
                        extraBufferCapacity = 64,
                        onBufferOverflow = BufferOverflow.DROP_OLDEST,
                    )
                    val sessions = InMemorySessionStore()
                    sessions.insert(session("s1", "旧标题"))
                    val clockMs = AtomicLong(1_000L)
                    val manager = RequirementManager(store, eventBus, sessions, clock = { clockMs.get() })
                    block(Harness(manager, sessions, clockMs))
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
        val manager: RequirementManager,
        val sessions: InMemorySessionStore,
        private val clockMs: AtomicLong,
    ) {
        fun setNow(ms: Long) = clockMs.set(ms)
    }
}
