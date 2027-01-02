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
import kotlinx.serialization.json.Json
import xyz.mederi.db.config.MederiConfigDatabase
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.servers.McpServerManagerImpl
import xyz.mederi.store.sqlite.SqliteMcpServersStore
import xyz.mederi.tools.McpLazyTools
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * 调用侧自动停用 + 项目/不可用过滤 + 新会话体检触发的契约观测：
 * 写 `core/build/mcp-autodisable-observations.json`（键值全字符串）。
 */
class McpAutoDisableAndFilterTest {

    companion object {
        private val observationFile = File("build/mcp-autodisable-observations.json")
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

        /**
         * 最小 stdio MCP server：完成 initialize + tools/list 握手，tools/call 固定返回
         * isError=true（服务端校验错误），用于验证 call 阶段错误绝不触发自动停用。
         */
        private fun writeFakeMcpServer(dir: File): File {
            val script = File(dir, "fake-mcp-server.py")
            script.writeText(
                """
                import json, sys
                for line in sys.stdin:
                    line = line.strip()
                    if not line:
                        continue
                    try:
                        msg = json.loads(line)
                    except ValueError:
                        continue
                    method = msg.get("method")
                    id = msg.get("id")
                    if method == "notifications/initialized" or id is None:
                        continue
                    if method == "initialize":
                        result = {
                            "protocolVersion": msg.get("params", {}).get("protocolVersion", "2024-11-05"),
                            "capabilities": {"tools": {}},
                            "serverInfo": {"name": "fake-mcp", "version": "1.0"},
                        }
                    elif method == "tools/list":
                        result = {"tools": [{"name": "echo", "description": "echo tool", "inputSchema": {"type": "object", "properties": {}}}]}
                    elif method == "tools/call":
                        result = {"isError": True, "content": [{"type": "text", "text": "validation failed: bad argument"}]}
                    else:
                        result = {}
                    sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": id, "result": result}) + "\n")
                    sys.stdout.flush()
                """.trimIndent(),
                Charsets.UTF_8,
            )
            return script
        }

        private suspend fun awaitUntil(timeoutMs: Long = 3000, predicate: suspend () -> Boolean): Boolean {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            while (System.nanoTime() < deadline) {
                if (predicate()) return true
                delay(20)
            }
            return predicate()
        }
    }

    @Test
    fun mcpAutoDisableAndFilterContract() = runBlocking {
        val tempDir = kotlin.io.path.createTempDirectory("mcp-autodisable").toFile()
        val driver = configDriver(File(tempDir, "config.db"))
        val store = SqliteMcpServersStore(driver)
        val connector = McpConnector(store)
        val manager = McpServerManagerImpl(store, connector)
        val fakeServer = writeFakeMcpServer(tempDir)
        val failureCalls = mutableListOf<String>()
        val lazyTools = McpLazyTools(connector, onConnectionFailure = { name ->
            failureCalls.add(name)
            manager.markUnavailable(name)
        })
        val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        var monitor: McpHealthMonitor? = null
        try {
            assertTrue(manager.install(PROBE_JSON).success)

            // 1. connection_failure_disables：连接失败回调停用服务
            val failureText = lazyTools.catalog("probe")
            assertTrue(failureText.startsWith("Error:"), failureText)
            val disabled = awaitUntil { manager.list().single { it.name == "probe" }.unavailable }
            record("connection_failure_disables", disabled.toString())
            assertEquals("true", disabled.toString())
            assertEquals(listOf("probe"), failureCalls)

            // 2. validation_error_keeps_alive：连上后 call 返回服务端校验错误，绝不停用
            manager.clearUnavailable("probe")
            val fakeJson = """{"fake": {"command": "/usr/bin/python3", "args": ["${fakeServer.absolutePath}"]}}"""
            assertTrue(manager.install(fakeJson).success)
            val callResult = lazyTools.call("fake", "echo", "{}")
            assertTrue(callResult.startsWith("Error: validation failed"), callResult)
            val keptAlive = !manager.list().single { it.name == "fake" }.unavailable &&
                "fake" !in failureCalls
            record("validation_error_keeps_alive", keptAlive.toString())
            assertEquals("true", keptAlive.toString())
            lazyTools.closeAll()

            // 3. catalog_filtered_by_project
            manager.setProjectEnabled("p1", "probe", false)
            val p1Names = connector.catalog("p1").map { it.name }
            val p2Names = connector.catalog("p2").map { it.name }
            val filtered = when {
                "probe" !in p1Names && "probe" in p2Names -> "filtered"
                else -> "leaked"
            }
            record("catalog_filtered_by_project", filtered)
            assertEquals("filtered", filtered)

            // 4. catalog_excludes_unavailable（同时验证 connectForLazyUse 的停用挡板）
            manager.markUnavailable("probe")
            val excluded = "probe" !in connector.catalog("p1").map { it.name } &&
                "probe" !in connector.catalog(null).map { it.name }
            val blocked = runCatching { connector.connectForLazyUse("probe") }.exceptionOrNull()
            val blockedText = blocked?.message.orEmpty()
            val excludedResult = if (excluded && "unavailable" in blockedText) "excluded" else "leaked"
            record("catalog_excludes_unavailable", excludedResult)
            assertEquals("excluded", excludedResult)

            // 5. verify_restores：手动重新检测成功后清除 unavailable
            val verifyResult = manager.verify("fake")
            assertTrue(verifyResult.ok, verifyResult.error)
            val restored = !manager.list().single { it.name == "fake" }.unavailable
            val restoredLabel = if (restored) "restored" else "still-disabled"
            record("verify_restores", restoredLabel)
            assertEquals("restored", restoredLabel)

            // 6. new_session_triggers_health：onSessionCreated 注入 -> monitor.resetAndRunNow
            val checks = AtomicInteger(0)
            monitor = McpHealthMonitor(
                manager = manager,
                onEvent = { _, _ -> },
                period = 10.minutes,
                scope = monitorScope,
                onCheck = { checks.incrementAndGet() },
            ).also { it.start() }
            val before = checks.get()
            val onSessionCreated: suspend () -> Unit = { monitor!!.resetAndRunNow() }
            onSessionCreated()
            val triggered = awaitUntil { checks.get() > before }
            // 装配点核对：Mederi.kt 把 onSessionCreated 接到 monitor.resetAndRunNow()
            val wiring = listOf(
                File("src/commonMain/kotlin/xyz/mederi/Mederi.kt"),
                File("core/src/commonMain/kotlin/xyz/mederi/Mederi.kt"),
            ).firstOrNull { it.exists() }
            val wired = wiring?.readText(Charsets.UTF_8)?.contains("onSessionCreated = { mcpHealthMonitor.resetAndRunNow() }") == true
            val healthResult = (triggered && wired).toString()
            record("new_session_triggers_health", healthResult)
            assertEquals("true", healthResult)
        } finally {
            monitor?.stop()
            monitorScope.cancel()
            lazyTools.closeAll()
            driver.close()
            tempDir.deleteRecursively()
        }
    }
}
