package xyz.mederi.core.contract

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.db.config.MederiConfigDatabase
import xyz.mederi.debug.DebugLog
import xyz.mederi.mcp.engine.McpConnector
import xyz.mederi.mcp.servers.McpServerManagerImpl
import xyz.mederi.store.sqlite.SqliteMcpServersStore
import xyz.mederi.tools.McpLazyTools
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * AiCore MCP 项目级开关 + unavailable 字段契约观测：
 * 写 `app/shared/build/mcp-project-contract-observations.json`（键值全字符串）。
 */
class McpProjectContractTest {

    companion object {
        private val observationFile = File("build/mcp-project-contract-observations.json")
        private val observations = linkedMapOf<String, String>()
        private val json = Json { prettyPrint = true }
        private const val PROBE_JSON = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":[]}}}"""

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
    }

    @Test
    fun mcpProjectContractObservations() = runBlocking {
        val root = kotlin.io.path.createTempDirectory("mcp-project-contract").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        val home = File(root, "home").apply { mkdirs() }
        System.setProperty("user.home", home.absolutePath)
        val configDir = File(root, "config")
        val core = MederiAiCore(configDir = configDir.path, disableStartupNetwork = true)
        try {
            core.initialize().getOrThrow()
            core.setWorkingDirectory(File(root, "working").apply { mkdirs() }.path).getOrThrow()

            // 1. contract_projects_scoped
            core.installMcpServer(PROBE_JSON).getOrThrow()
            core.setMcpServerEnabledForProject("p1", "probe", false).getOrThrow()
            val p1 = core.listMcpServers("p1").getOrThrow().single { it.name == "probe" }
            val p2 = core.listMcpServers("p2").getOrThrow().single { it.name == "probe" }
            val scoped = (!p1.enabled && p2.enabled).toString()
            record("contract_projects_scoped", scoped)
            assertEquals("true", scoped)

            // 2. contract_unavailable_field：经真连接失败触发自动停用，再读契约列表
            // 用同一 config.db 打开真 store/manager/connector/lazyTools（Mederi.create 装配同构），
            // 触发一次真连接失败并 markUnavailable，持久化生效于 AiCore.listMcpServers(null)。
            // 经 core 自己的 driver 工厂打开同一 config.db（app/shared 不直接依赖 JDBC driver）。
            val driverFactory = xyz.mederi.Mederi.Companion::class.java
                .getDeclaredMethod("createDriver", String::class.java)
                .apply { isAccessible = true }
            val driver = driverFactory.invoke(
                xyz.mederi.Mederi.Companion,
                File(configDir, "config.db").absolutePath,
            ) as app.cash.sqldelight.db.SqlDriver
            MederiConfigDatabase.Schema.create(driver)
            val store = SqliteMcpServersStore(driver)
            val connector = McpConnector(store)
            val manager = McpServerManagerImpl(store, connector)
            val lazyTools = McpLazyTools(connector, onConnectionFailure = {
                manager.markUnavailable(it)
            })
            try {
                val lazyResult = lazyTools.catalog("probe")
                assertTrue(lazyResult.startsWith("Error:"), lazyResult)
                val listed = core.listMcpServers(null).getOrThrow().single { it.name == "probe" }
                val unavailable = listed.unavailable.toString()
                record("contract_unavailable_field", unavailable)
                assertEquals("true", unavailable)
                assertEquals(false, listed.enabled)
            } finally {
                lazyTools.closeAll()
                driver.close()
            }
        } finally {
            core.shutdown()
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }
}
