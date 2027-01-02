package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArMcpManagementViewModelTest {

    private val probeJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["a"]}}}"""
    private val updatedJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["b","c"]}}}"""

    private suspend fun until(predicate: () -> Boolean) = withTimeout(30_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun mcpIntentsThroughViewModel() = runBlocking {
        val root = Files.createTempDirectory("ar-mcp-vm").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
        val core = MederiAiCore(configDir = File(root, "config").path, disableStartupNetwork = true)
        try {
            core.initialize().getOrThrow()
            core.setWorkingDirectory(File(root, "working").apply { mkdirs() }.path).getOrThrow()
            val repository = ArCoreRepository(core, MemoryArPreferences())
            val vm = ArWorkspaceViewModel(repository)
            val collectJob = launch { vm.uiState.collect {} }
            val observed = linkedMapOf<String, String>()
            try {
                // 1) 添加
                vm.processIntent(ArWorkspaceIntent.AddMcp(probeJson))
                until { vm.uiState.value.mcps.any { it.name == "probe" } }
                val added = vm.uiState.value.mcps.single { it.name == "probe" }
                observed["vm_add_mcp_listed"] = "true"

                // 2) 重新检测：结果回流到 uiState
                vm.processIntent(ArWorkspaceIntent.VerifyMcp("probe"))
                until { vm.uiState.value.mcps.singleOrNull { it.name == "probe" }?.status == ArMcpStatus.FAILED }
                observed["vm_verify_updates_status"] = vm.uiState.value.mcps.single { it.name == "probe" }.status.name
                assertEquals("FAILED", observed["vm_verify_updates_status"])

                // 3) 编辑预填
                vm.processIntent(ArWorkspaceIntent.OpenMcpEdit("probe"))
                until { vm.uiState.value.mcpEditDraft != null }
                val draft = vm.uiState.value.mcpEditDraft!!
                assertEquals("probe", draft.name)
                assertTrue(draft.json.contains("\"probe\""))
                observed["vm_open_edit_prefills"] = "true"

                // 4) 关闭编辑清草稿
                vm.processIntent(ArWorkspaceIntent.CloseMcpEdit)
                until { vm.uiState.value.mcpEditDraft == null }
                observed["vm_close_edit_clears"] = "true"

                // 5) 提交编辑落库（摘要变化）
                vm.processIntent(ArWorkspaceIntent.OpenMcpEdit("probe"))
                until { vm.uiState.value.mcpEditDraft != null }
                vm.processIntent(ArWorkspaceIntent.UpdateMcp("probe", updatedJson))
                until { vm.uiState.value.mcps.singleOrNull { it.name == "probe" }?.summary != added.summary }
                observed["vm_submit_edit_applied"] = "true"

                // 6) 删除
                vm.processIntent(ArWorkspaceIntent.DeleteMcp("probe"))
                until { vm.uiState.value.mcps.none { it.name == "probe" } }
                observed["vm_delete_removed"] = "true"

                assertEquals(6, observed.size)
                println("ACCEPTANCE_JSON:{" + observed.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" } + "}")
            } finally {
                collectJob.cancel()
                vm.viewModelScope.cancel()
            }
        } finally {
            core.shutdown()
            DebugLog.logDirectory = previousLogDirectory
            if (previousHome == null) System.clearProperty("user.home") else System.setProperty("user.home", previousHome)
            root.deleteRecursively()
        }
    }
}
