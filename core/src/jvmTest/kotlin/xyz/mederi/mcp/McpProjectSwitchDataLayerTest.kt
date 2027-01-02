package xyz.mederi.mcp

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import xyz.mederi.db.config.MederiConfigDatabase
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.servers.McpServerManagerImpl
import xyz.mederi.mcp.servers.domain.McpConnection
import xyz.mederi.mcp.servers.domain.McpServerConfig
import xyz.mederi.store.sqlite.SqliteMcpServersStore
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 项目级 MCP 开关 / unavailable 持久化 / 旧全局 enabled 迁移的数据层契约观测：
 * 写 `core/build/mcp-project-observations.json`（键值全字符串）。
 */
class McpProjectSwitchDataLayerTest {

    companion object {
        private val observationFile = File("build/mcp-project-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }
        private val payloadJson = Json { encodeDefaults = true }
        private const val PROBE_JSON = """{"probe": {"command": "mederi-nonexistent-binary-xyz", "args": []}}"""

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

        private fun configDriver(dbFile: File): SqlDriver =
            JdbcSqliteDriver("jdbc:sqlite:${dbFile.absolutePath}")
                .also { MederiConfigDatabase.Schema.create(it) }

        private fun insertProject(driver: SqlDriver, id: String) {
            MederiConfigDatabase(driver).configDatabaseQueries.upsertProject(
                id = id,
                name = id,
                payload = """{"id":"$id","name":"$id"}""",
                created_at = "2026-01-01T00:00:00Z",
            )
        }

        private fun managerFor(store: SqliteMcpServersStore): McpServerManagerImpl =
            McpServerManagerImpl(store, McpConnector(store))
    }

    @Test
    fun mcpProjectSwitchDataLayerContract() = runBlocking {
        val tempDir = kotlin.io.path.createTempDirectory("mcp-project-switch").toFile()
        val driver1 = configDriver(File(tempDir, "config-main.db"))
        val driver2 = configDriver(File(tempDir, "config-migration.db"))
        try {
            insertProject(driver1, "p1")
            insertProject(driver1, "p2")
            val store1 = SqliteMcpServersStore(driver1)
            var manager = managerFor(store1)
            assertTrue(manager.install(PROBE_JSON).success)

            // 1. project_switch_scoped
            manager.setProjectEnabled("p1", "probe", false)
            val scoped = if ("probe" !in manager.visibleFor("p1").map { it.name } &&
                "probe" in manager.visibleFor("p2").map { it.name }
            ) "scoped" else "leaked"
            record("project_switch_scoped", scoped)
            assertEquals("scoped", scoped)

            // 2. no_record_means_on
            insertProject(driver1, "p3")
            val noRecord = if ("probe" in manager.visibleFor("p3").map { it.name }) "visible" else "hidden"
            record("no_record_means_on", noRecord)
            assertEquals("visible", noRecord)

            // 3. unavailable_persisted（同一 driver/库重建 store + manager）
            manager.markUnavailable("probe")
            val store2 = SqliteMcpServersStore(driver1)
            manager = managerFor(store2)
            val persisted = manager.list().single { it.name == "probe" }.unavailable.toString()
            record("unavailable_persisted", persisted)
            assertEquals("true", persisted)

            // 4. unavailable_crosses_projects
            val p1Names = manager.visibleFor("p1").map { it.name }
            val p2Names = manager.visibleFor("p2").map { it.name }
            val crosses = when {
                "probe" !in p1Names && "probe" !in p2Names -> "global"
                "probe" !in p1Names || "probe" !in p2Names -> "partial"
                else -> "leaked"
            }
            record("unavailable_crosses_projects", crosses)
            assertEquals("global", crosses)

            // 5. migration_converts_global_off（独立的第二个库，模拟旧库 enabled=0）
            insertProject(driver2, "p1")
            insertProject(driver2, "p2")
            val legacyConfig = McpServerConfig(
                name = "legacy",
                enabled = false,
                raw = JsonObject(mapOf("command" to JsonPrimitive("mederi-nonexistent-binary-xyz"))),
                connection = McpConnection.Stdio(command = "mederi-nonexistent-binary-xyz"),
            )
            val legacyPayload = payloadJson.encodeToString(McpServerConfig.serializer(), legacyConfig)
            MederiConfigDatabase(driver2).configDatabaseQueries.upsertMcpServer("legacy", 0L, legacyPayload)
            val migratedStore = SqliteMcpServersStore(driver2) // 构造即触发迁移
            val p1Disabled = migratedStore.listProjectDisabled("p1")
            val p2Disabled = migratedStore.listProjectDisabled("p2")
            val migrated = if ("legacy" in p1Disabled && "legacy" in p2Disabled) "present" else "absent"
            record("migration_converts_global_off", migrated)
            assertEquals("present", migrated)
            // 迁移幂等：清零旧标志后重跑不改变关闭名单
            assertEquals(
                emptyList<String>(),
                MederiConfigDatabase(driver2).configDatabaseQueries.selectMcpServersWithEnabledZero().executeAsList(),
            )
            migratedStore.migrateGlobalEnabledToProjects()
            assertEquals(setOf("legacy"), migratedStore.listProjectDisabled("p1"))
            assertEquals(setOf("legacy"), migratedStore.listProjectDisabled("p2"))

            // 6. reattach_after_reenable（先解除全局 unavailable，再重新开启 p1）
            manager.clearUnavailable("probe")
            manager.setProjectEnabled("p1", "probe", false)
            assertTrue("probe" !in manager.visibleFor("p1").map { it.name })
            manager.setProjectEnabled("p1", "probe", true)
            val reattached = if ("probe" in manager.visibleFor("p1").map { it.name }) "visible" else "hidden"
            record("reattach_after_reenable", reattached)
            assertEquals("visible", reattached)
        } finally {
            driver1.close()
            driver2.close()
            tempDir.deleteRecursively()
        }
    }
}
