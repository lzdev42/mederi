package xyz.mederi.session

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import xyz.mederi.Mederi
import xyz.mederi.db.data.MederiDataDatabase
import xyz.mederi.domain.model.SessionType
import xyz.mederi.project.ProjectManager
import xyz.mederi.project.ProjectManagerImpl
import xyz.mederi.store.InMemoryHistoryStore
import xyz.mederi.store.InMemoryProjectStore
import xyz.mederi.store.InMemorySessionStore
import xyz.mederi.store.InMemorySettingsStore
import xyz.mederi.store.db.DatabaseManager
import xyz.mederi.store.sqlite.SqliteSessionStore
import xyz.mederi.tools.subagent.FakeProviderManager
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 助理会话（子任务 0）核心验收：
 * - sessionType 字段真持久化（data.db v7）
 * - v6 → v7 迁移把存量会话默认成 WORK（幂等）
 * - 隐藏系统项目 assistant 惰性创建 + 幂等
 * - 工作目录真持久化（settings key）+ assistant 项目 rebind
 */
class AssistantSessionTest {

    /** v6 schema（无 session_type 列）：迁移测试手工建库用，与 v7 .sq 全列对齐。 */
    private val v6SessionsDdl = """
        CREATE TABLE sessions (
            id              TEXT NOT NULL,
            project_id      TEXT NOT NULL,
            title           TEXT NOT NULL DEFAULT '',
            status          TEXT NOT NULL DEFAULT 'IDLE',
            agent_mode      TEXT NOT NULL DEFAULT 'AUTONOMOUS',
            ai_model        TEXT,
            reasoning_level TEXT,
            api_key_id      TEXT,
            env             TEXT NOT NULL DEFAULT '{}',
            todos           TEXT NOT NULL DEFAULT '[]',
            active_skills   TEXT NOT NULL DEFAULT '[]',
            draft_text      TEXT,
            created_at      TEXT NOT NULL,
            updated_at      TEXT NOT NULL,
            workspace_id    TEXT,
            associated_worktree_id TEXT,
            archived_at     TEXT,
            pinned          INTEGER NOT NULL DEFAULT 0,
            subagent_configs TEXT NOT NULL DEFAULT '{}',
            subagent_max_concurrent INTEGER,
            PRIMARY KEY (id)
        )
    """.trimIndent()

    private fun userVersion(driver: JdbcSqliteDriver): Int =
        driver.executeQuery(
            null,
            "PRAGMA user_version",
            { cursor ->
                app.cash.sqldelight.db.QueryResult.Value(
                    if (cursor.next().value) cursor.getLong(0) ?: 0L else 0L
                )
            },
            0
        ).value.toInt()

    @Test
    fun sessionType_persists_assistant_main() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            MederiDataDatabase.Schema.create(driver)
            Mederi.migrateDataDb(driver)

            val sessionStore = SqliteSessionStore(DatabaseManager(driver))
            val settings = InMemorySettingsStore()
            val workingDir = Files.createTempDirectory("mederi-wd").toFile().absolutePath
            settings.set(ProjectManager.WORKING_DIRECTORY_KEY, workingDir)

            val projectManager = ProjectManagerImpl(
                projectStore = InMemoryProjectStore(),
                sessionStore = sessionStore,
                historyStore = InMemoryHistoryStore(),
                settingsStore = settings
            )
            val sessionManager = SessionManagerImpl(
                sessionStore = sessionStore,
                historyStore = InMemoryHistoryStore(),
                projectManager = projectManager,
                providerManager = FakeProviderManager(emptyMap())
            )

            val main = sessionManager.ensureMainAssistantConversation()
            assertEquals(SessionType.ASSISTANT_MAIN, main.sessionType)
            assertEquals(ProjectManager.ASSISTANT_PROJECT_ID, main.projectId)

            // 读回 = 真持久化（经 SQL 列 session_type 往返）
            val readBack = assertNotNull(sessionStore.get(main.id))
            assertEquals(SessionType.ASSISTANT_MAIN, readBack.sessionType)

            // 幂等：再次 ensure 返回同一会话，不新建
            assertEquals(main.id, sessionManager.ensureMainAssistantConversation().id)
        } finally {
            driver.close()
        }
    }

    @Test
    fun migration_v7_defaults_existing_sessions_to_work() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            // 手工建 v6 库：无 session_type 列 + 一条存量会话
            driver.execute(null, v6SessionsDdl, 0)
            driver.execute(null, "PRAGMA user_version = 6", 0)
            driver.execute(
                null,
                "INSERT INTO sessions (id, project_id, title, created_at, updated_at) " +
                    "VALUES ('sess_legacy', 'proj_old', '存量会话', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')",
                0
            )

            Mederi.migrateDataDb(driver)

            assertEquals(Mederi.DATA_DB_VERSION, userVersion(driver), "迁移后 user_version 应为当前版本")

            val store = SqliteSessionStore(DatabaseManager(driver))
            val legacy = assertNotNull(store.get("sess_legacy"), "存量会话不得丢失")
            assertEquals(SessionType.WORK, legacy.sessionType, "存量会话默认 WORK")
            assertEquals("proj_old", legacy.projectId, "其余列不受迁移影响")

            // 二次迁移幂等：不抛错
            Mederi.migrateDataDb(driver)
            assertEquals(Mederi.DATA_DB_VERSION, userVersion(driver))
        } finally {
            driver.close()
        }
    }

    @Test
    fun getOrCreateAssistantProject_is_idempotent() = runBlocking {
        val settings = InMemorySettingsStore()
        val workingDir = Files.createTempDirectory("mederi-wd").toFile().absolutePath
        settings.set(ProjectManager.WORKING_DIRECTORY_KEY, workingDir)

        val pm = ProjectManagerImpl(
            projectStore = InMemoryProjectStore(),
            sessionStore = InMemorySessionStore(),
            historyStore = InMemoryHistoryStore(),
            settingsStore = settings
        )

        val p1 = assertNotNull(pm.getOrCreateAssistantProject())
        val p2 = assertNotNull(pm.getOrCreateAssistantProject())
        assertEquals("assistant", p1.id)
        assertEquals(p1.id, p2.id)
        assertEquals(File(workingDir, ProjectManager.ASSISTANT_PROJECT_DIR_NAME).absolutePath, p1.directory)
        assertEquals(p1.directory, p2.directory)
        assertTrue(File(p1.directory).isDirectory, "assistant 目录应被创建")
        assertEquals(1, pm.list().count { it.id == ProjectManager.ASSISTANT_PROJECT_ID }, "项目列表仅一条 assistant")

        // 工作目录未设置：不抛不建
        val pmNoWd = ProjectManagerImpl(
            projectStore = InMemoryProjectStore(),
            sessionStore = InMemorySessionStore(),
            historyStore = InMemoryHistoryStore(),
            settingsStore = InMemorySettingsStore()
        )
        assertNull(pmNoWd.getOrCreateAssistantProject())
    }

    @Test
    fun workingDirectory_persists_and_rebinds_assistant() = runBlocking {
        val cfgDir = Files.createTempDirectory("mederi-config").toFile().absolutePath
        val mederi = Mederi.create {
            configDir = cfgDir
            // 本用例随后 setWorkingDirectory；初始工作目录落在临时目录，避免污染默认 <user.home>/Mederi。
            workingDirectory = File(cfgDir, "initial-work").absolutePath
        }
        try {
            val wd1 = File(Files.createTempDirectory("mederi-wd1").toFile().absolutePath)
            val wd2 = File(Files.createTempDirectory("mederi-wd2").toFile().absolutePath)

            mederi.setWorkingDirectory(wd1.absolutePath)
            assertEquals(
                wd1.absolutePath,
                mederi.settingsStore.get(ProjectManager.WORKING_DIRECTORY_KEY),
                "settings 应持久化工作目录"
            )

            val main = mederi.sessions.ensureMainAssistantConversation()
            assertEquals(ProjectManager.ASSISTANT_PROJECT_ID, main.projectId)

            // 工作目录变更：settings 更新 + assistant 项目 rebind + 会话 projectId 不动
            mederi.setWorkingDirectory(wd2.absolutePath)
            assertEquals(
                wd2.absolutePath,
                mederi.settingsStore.get(ProjectManager.WORKING_DIRECTORY_KEY)
            )
            val assistant = mederi.projects.list().first { it.id == ProjectManager.ASSISTANT_PROJECT_ID }
            assertEquals(
                File(wd2.absolutePath, ProjectManager.ASSISTANT_PROJECT_DIR_NAME).absolutePath,
                assistant.directory,
                "assistant 项目 directory 应重绑到新工作目录"
            )
            val readBack = assertNotNull(mederi.sessionStore?.get(main.id))
            assertEquals(ProjectManager.ASSISTANT_PROJECT_ID, readBack.projectId, "既有会话 projectId 不变")
        } finally {
            mederi.dataDatabaseManager?.driver?.close()
        }
    }
}
