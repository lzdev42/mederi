package xyz.mederi.ui.aeroui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArMcpManagementDataLayerTest {

    private val probeJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["a"]}}}"""
    private val updatedJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["b","c"]}}}"""

    @Test
    fun mcpManagementObservations() = runBlocking {
        val root = Files.createTempDirectory("ar-mcp-data").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        val home = File(root, "home").apply { mkdirs() }
        System.setProperty("user.home", home.absolutePath)
        val core = MederiAiCore(configDir = File(root, "config").path, disableStartupNetwork = true)
        try {
            core.initialize().getOrThrow()
            core.setWorkingDirectory(File(root, "working").apply { mkdirs() }.path).getOrThrow()
            val repository = ArCoreRepository(core, MemoryArPreferences())
            val observed = linkedMapOf<String, String>()

            // 初始空表
            assertEquals(emptyList(), repository.observeMcpServers("").first())

            // 1) 添加 + 列表响应写操作：持续订阅，写完后不重新订阅也要收到新名单
            val appeared = CompletableDeferred<List<ArMcpItem>>()
            val job = launch {
                repository.observeMcpServers("").collect { list ->
                    if (list.any { it.name == "probe" }) appeared.complete(list)
                }
            }
            delay(300)
            repository.installMcpServer(probeJson).getOrThrow()
            val afterInstall = withTimeout(30_000) { appeared.await() }
            job.cancel()

            val installed = afterInstall.single { it.name == "probe" }
            assertEquals(ArMcpStatus.FAILED, installed.status)
            assertTrue(installed.lastError?.isNotBlank() == true)
            observed["mcp_install_listed"] = "true"
            observed["mcp_refresh_emits"] = "true"
            observed["mcp_install_status"] = "${installed.status.name}|${installed.lastError?.isNotBlank() == true}"

            // 2) 编辑预填 JSON
            val document = repository.getMcpServerJson("probe").getOrThrow()
            assertTrue(document.contains("\"probe\""))
            observed["mcp_json_document"] = "true"

            // 3) 更新配置（改 args）→ 摘要变化
            repository.updateMcpServer("probe", updatedJson).getOrThrow()
            val afterUpdate = repository.observeMcpServers("").first().single { it.name == "probe" }
            val summaryChanged = afterUpdate.summary != installed.summary
            assertTrue(summaryChanged, "更新前后摘要相同：${afterUpdate.summary}")
            observed["mcp_update_applied"] = "changed"

            // 4) 重新检测
            repository.verifyMcpServer("probe").getOrThrow()
            val afterVerify = repository.observeMcpServers("").first().single { it.name == "probe" }
            assertEquals(ArMcpStatus.FAILED, afterVerify.status)
            observed["mcp_verify_status"] = afterVerify.status.name

            // 5) 启停
            repository.setMcpServerEnabled("", "probe", false).getOrThrow()
            val afterToggle = repository.observeMcpServers("").first().single { it.name == "probe" }
            assertEquals(false, afterToggle.enabled)
            observed["mcp_toggle_state"] = afterToggle.enabled.toString()

            // 6) 删除
            repository.deleteMcpServer("probe").getOrThrow()
            val stillThere = repository.observeMcpServers("").first().any { it.name == "probe" }
            assertEquals(false, stillThere)
            observed["mcp_delete_removed"] = stillThere.toString() // true = 仍在（期望 false）

            assertEquals(8, observed.size)
            println("ACCEPTANCE_JSON:{" + observed.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" } + "}")
        } finally {
            core.shutdown()
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }
}
