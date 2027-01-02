package xyz.mederi.mcp

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.db.config.MederiConfigDatabase
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.servers.McpServerManagerImpl
import xyz.mederi.store.sqlite.SqliteMcpServersStore
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * MCP 域事件广播与定时体检契约观测：
 * 写 `core/build/mcp-event-observations.json`（键值全字符串）。
 */
class McpEventAndHealthTest {

    companion object {
        private val observationFile = File("build/mcp-event-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }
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

        private suspend fun awaitEvent(
            events: CopyOnWriteArrayList<Pair<String, String>>,
            timeoutMs: Long = 2000,
            predicate: (Pair<String, String>) -> Boolean,
        ): Boolean {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (System.nanoTime() < deadline) {
                if (events.any(predicate)) return true
                delay(20)
            }
            return events.any(predicate)
        }
    }

    @Test
    fun mcpEventAndHealthContract() = runBlocking {
        val tempDir = kotlin.io.path.createTempDirectory("mcp-event-health").toFile()
        val driver = configDriver(File(tempDir, "config-events.db"))
        val store = SqliteMcpServersStore(driver)
        val events = CopyOnWriteArrayList<Pair<String, String>>()
        val emit: suspend (String, String) -> Unit = { serverName, change -> events.add(serverName to change) }
        val manager = McpServerManagerImpl(store, McpConnector(store), emit)
        val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val monitors = mutableListOf<McpHealthMonitor>()
        try {
            assertTrue(manager.install(PROBE_JSON).success)

            // 1. delete_broadcasts
            events.clear()
            manager.delete("probe")
            val deleted = if (awaitEvent(events) { it.second == "delete" && it.first.contains("probe") }) {
                "event"
            } else "none"
            record("delete_broadcasts", deleted)
            assertEquals("event", deleted)

            // 2. toggle_broadcasts
            assertTrue(manager.install(PROBE_JSON).success)
            events.clear()
            manager.setProjectEnabled("p1", "probe", false)
            val toggled = if (awaitEvent(events) { it.second == "toggle" && it.first == "probe" }) {
                "event"
            } else "none"
            record("toggle_broadcasts", toggled)
            assertEquals("event", toggled)

            // 3. health_cycle_runs
            val checkCount = AtomicInteger(0)
            val fastMonitor = McpHealthMonitor(
                manager = manager,
                onEvent = emit,
                period = 200.milliseconds,
                scope = monitorScope,
                onCheck = { checkCount.incrementAndGet() },
            )
            monitors.add(fastMonitor)
            events.clear()
            fastMonitor.start()
            delay(1100)
            fastMonitor.stop()
            val cycleRuns = checkCount.get()
            record("health_cycle_runs", cycleRuns.toString())
            assertTrue(cycleRuns >= 2, "体检周期应至少执行 2 次，实测 $cycleRuns")

            // 4. reset_restarts_timer
            checkCount.set(0)
            val slowMonitor = McpHealthMonitor(
                manager = manager,
                onEvent = emit,
                period = 5.seconds,
                scope = monitorScope,
                onCheck = { checkCount.incrementAndGet() },
            )
            monitors.add(slowMonitor)
            slowMonitor.start()
            delay(200)
            val baseline = checkCount.get()
            delay(1800) // t≈2s，远未到 5s 周期
            // 并发触发三次，应合并为一次立即体检
            slowMonitor.resetAndRunNow()
            slowMonitor.resetAndRunNow()
            slowMonitor.resetAndRunNow()
            val resetOk = awaitCheck(checkCount, baseline + 1, 1000)
            delay(100)
            val coalesced = checkCount.get() == baseline + 1
            record("reset_restarts_timer", (resetOk && coalesced).toString())
            assertEquals(true, resetOk && coalesced)
            slowMonitor.stop()

            // 5. steady_state_quiet
            val steadyMonitor = McpHealthMonitor(
                manager = manager,
                onEvent = emit,
                period = 200.milliseconds,
                scope = monitorScope,
            )
            monitors.add(steadyMonitor)
            events.clear()
            steadyMonitor.start()
            delay(700)
            steadyMonitor.stop()
            val healthEvents = events.count { it.second == "health" }
            record("steady_state_quiet", healthEvents.toString())
            assertTrue(healthEvents <= 1, "稳态不应反复广播，实测 $healthEvents")
            assertTrue(events.none { it.second == "restored" }, "体检不得解除 unavailable")
        } finally {
            monitors.forEach { it.stop() }
            monitorScope.cancel()
            driver.close()
            tempDir.deleteRecursively()
        }
    }

    private suspend fun awaitCheck(counter: AtomicInteger, target: Int, timeoutMs: Long): Boolean {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadline) {
            if (counter.get() >= target) return true
            delay(20)
        }
        return counter.get() >= target
    }
}
