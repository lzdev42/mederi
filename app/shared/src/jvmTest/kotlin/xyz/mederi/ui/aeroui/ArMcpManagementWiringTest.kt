package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 面板按钮 → 回调 → ArWorkspaceIntent → ArWorkspaceViewModel → ArCoreRepository → 真 MederiAiCore 端到端接线。 */
@OptIn(ExperimentalTestApi::class)
class ArMcpManagementWiringTest {

    private val probeJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["a"]}}}"""

    @Test
    fun panelActionsReachRealCore() = runBlocking {
        val root = Files.createTempDirectory("ar-mcp-wiring").toFile()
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
                runComposeUiTest {
                    setContent {
                        val state by vm.uiState.collectAsState()
                        ArTheme(ArThemeMode.DARK) {
                            ArSessionOverviewPane(
                                session = null,
                                agentJobs = emptyList(),
                                expandedRowId = "mcp",
                                usedTokens = -1L,
                                maxTokens = -1L,
                                thresholdPercent = 70,
                                bgTasks = emptyList(),
                                documents = emptyList(),
                                todos = emptyList(),
                                mcps = state.mcps,
                                skills = state.skills,
                                rawMessages = emptyList(),
                                expandedRawSeqs = emptySet(),
                                onToggleRow = { vm.processIntent(ArWorkspaceIntent.ToggleOverviewRow(it)) },
                                onChangeThreshold = {},
                                onOpenCompact = {},
                                onToggleMcp = { vm.processIntent(ArWorkspaceIntent.ToggleMcp(it)) },
                                onRemoveSkill = {},
                                onToggleRaw = {},
                                onStopBgTask = {},
                                onCancelAgentJob = {},
                                onSelectDoc = {},
                                onCollapse = {},
                                onAddMcp = { vm.processIntent(ArWorkspaceIntent.AddMcp(it)) },
                                onRefreshMcps = { vm.processIntent(ArWorkspaceIntent.RefreshMcps) },
                                onOpenMcpEdit = { vm.processIntent(ArWorkspaceIntent.OpenMcpEdit(it)) },
                                onSubmitMcpEdit = { name, json ->
                                    vm.processIntent(ArWorkspaceIntent.UpdateMcp(name, json))
                                },
                                onDeleteMcp = { vm.processIntent(ArWorkspaceIntent.DeleteMcp(it)) },
                                onVerifyMcp = { vm.processIntent(ArWorkspaceIntent.VerifyMcp(it)) },
                                mcpEditDraft = state.mcpEditDraft,
                                onCloseMcpEdit = { vm.processIntent(ArWorkspaceIntent.CloseMcpEdit) },
                                modifier = Modifier.requiredSize(width = 480.dp, height = 760.dp),
                            )
                        }
                    }

                    // ① 点「+」添加 → 内核里真有这个服务
                    waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("ar_mcp_add").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithTag("ar_mcp_add").performScrollTo().performClick()
                    waitForIdle()
                    onNodeWithTag("ar_mcp_add_json").performTextInput(probeJson)
                    onNodeWithTag("ar_mcp_add_confirm").performClick()
                    waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("ar_mcp_edit_probe").fetchSemanticsNodes().isNotEmpty() }
                    val inCore = repository.observeMcpServers("").first().any { it.name == "probe" }
                    assertTrue(inCore)
                    observed["wiring_add_reaches_core"] = "true"

                    // ② 点「编辑配置」→ 弹窗预填的就是内核取回的当前配置
                    val expectedJson = core.getMcpServerJson("probe").getOrThrow()
                    onNodeWithTag("ar_mcp_edit_probe").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("ar_mcp_edit_json").fetchSemanticsNodes().isNotEmpty() }
                    val shown = onNodeWithTag("ar_mcp_edit_json")
                        .fetchSemanticsNode()
                        .config[SemanticsProperties.EditableText]
                        .text
                    assertEquals(expectedJson, shown)
                    observed["wiring_edit_prefill_from_core"] = "true"
                    onNodeWithTag("ar_mcp_edit_cancel").performClick()
                    waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("ar_mcp_edit_json").fetchSemanticsNodes().isEmpty() }

                    // ③ 点「删除」→ 确认 → 内核里真的没了
                    onNodeWithTag("ar_mcp_delete_probe").performScrollTo().performClick()
                    waitUntil(timeoutMillis = 15_000) { onAllNodesWithTag("ar_mcp_delete_confirm").fetchSemanticsNodes().isNotEmpty() }
                    onNodeWithTag("ar_mcp_delete_confirm").performClick()
                    waitUntil(timeoutMillis = 30_000) { onAllNodesWithTag("ar_mcp_delete_probe").fetchSemanticsNodes().isEmpty() }
                    val gone = repository.observeMcpServers("").first().none { it.name == "probe" }
                    assertTrue(gone)
                    observed["wiring_delete_reaches_core"] = "true"
                }

                assertEquals(3, observed.size)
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
