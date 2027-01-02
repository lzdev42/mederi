package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.McpServerStatus
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import java.io.File
import java.lang.reflect.Method
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 项目级 MCP 端到端接线：真 MederiAiCore + 真仓储 + 真 ArWorkspaceViewModel + Pane 渲染。
 * 观测写 app/shared/build/mcp-project-wiring-observations.json（Gradle Test cwd = app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArMcpProjectWiringTest {

    private companion object {
        const val PROBE_NAME = "probe"
        const val UNAVAILABLE_BADGE_TAG = "ar_mcp_unavailable_badge"
        val probeJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["a"]}}}"""
        val observationFile = File("build/mcp-project-wiring-observations.json")
        val json = Json { prettyPrint = true }
        val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            val payload = buildJsonObject { observations.forEach { (name, value) -> put(name, value) } }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }

        /** 与 McpAutoDisableAndFilterTest.writeFakeMcpServer 同口径的最小 stdio MCP server。 */
        fun writeFakeMcpServer(dir: File): File {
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
                    else:
                        result = {}
                    sys.stdout.write(json.dumps({"jsonrpc": "2.0", "id": id, "result": result}) + "\n")
                    sys.stdout.flush()
                """.trimIndent(),
                Charsets.UTF_8,
            )
            return script
        }
    }

    /**
     * 真实时间轮询：runComposeUiTest 的 runTest 作用域走虚拟时钟，
     * 必须切到真实 Dispatcher 才能等待 core IO 与事件回流（同时让出 UI 线程供合成/重组）。
     */
    private suspend fun until(predicate: suspend () -> Boolean) = withContext(Dispatchers.Default) {
        withTimeout(30_000) {
            while (!predicate()) delay(20)
        }
    }

    /** 真内核「连接失败自动停用」入口 Mederi.mcpServers.markUnavailable（见 ArMcpProjectSwitchViewModelTest 先例）。 */
    private suspend fun markUnavailableInCore(core: MederiAiCore, name: String) {
        val mederiField = MederiAiCore::class.java.getDeclaredField("mederi").apply { isAccessible = true }
        val mederi = mederiField.get(core)
        val apiImpl = mederi.javaClass.getMethod("getMcpServers").invoke(mederi)
        val managerField = apiImpl.javaClass.getDeclaredField("manager").apply { isAccessible = true }
        val manager = managerField.get(apiImpl)
        val method: Method = manager.javaClass.getDeclaredMethod(
            "markUnavailable", String::class.java, Continuation::class.java,
        ).apply { isAccessible = true }
        kotlinx.coroutines.suspendCancellableCoroutine<Unit> { cont ->
            method.invoke(manager, name, object : Continuation<Any?> {
                override val context = EmptyCoroutineContext
                override fun resumeWith(result: Result<Any?>) {
                    cont.resumeWith(result.map { Unit })
                }
            })
        }
    }

    private suspend fun probeItem(core: MederiAiCore, projectId: String) =
        core.listMcpServers(projectId).getOrThrow().single { it.name == PROBE_NAME }

    @Test
    // 改写：去掉停用徽章与服务名文案断言，改为徽章与开关 testTag 结构断言及 core 状态断言
    fun arMcpProjectWiringContract() = runBlocking {
        val root = Files.createTempDirectory("ar-mcp-project-wiring").toFile()
        val previousHome = System.getProperty("user.home")
        val previousLogDirectory = DebugLog.logDirectory
        System.setProperty("user.home", File(root, "home").apply { mkdirs() }.absolutePath)
        val core = MederiAiCore(configDir = File(root, "config").path, disableStartupNetwork = true)
        try {
            core.initialize().getOrThrow()
            core.setWorkingDirectory(File(root, "working").apply { mkdirs() }.path).getOrThrow()

            val p1 = core.createProject(
                CreateProjectInput(name = "p1", directory = File(root, "p1").apply { mkdirs() }.path),
            ).getOrThrow()
            val p2 = core.createProject(
                CreateProjectInput(name = "p2", directory = File(root, "p2").apply { mkdirs() }.path),
            ).getOrThrow()
            core.installMcpServer(probeJson).getOrThrow()

            val repository = ArCoreRepository(core, MemoryArPreferences())
            val vm = ArWorkspaceViewModel(repository)
            val collectJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == p1.id } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(p1.id))
                until { vm.uiState.value.currentWorkspace.id == p1.id }
                until { vm.uiState.value.mcps.any { it.name == PROBE_NAME } }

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
                                onSubmitMcpEdit = { name, jsonText ->
                                    vm.processIntent(ArWorkspaceIntent.UpdateMcp(name, jsonText))
                                },
                                onDeleteMcp = { vm.processIntent(ArWorkspaceIntent.DeleteMcp(it)) },
                                onVerifyMcp = { vm.processIntent(ArWorkspaceIntent.VerifyMcp(it)) },
                                mcpEditDraft = state.mcpEditDraft,
                                onCloseMcpEdit = { vm.processIntent(ArWorkspaceIntent.CloseMcpEdit) },
                                modifier = Modifier.requiredSize(width = 480.dp, height = 760.dp),
                            )
                        }
                    }

                    // case 1: Pane 开关点击 → VM 意图 → 仓储 → core 项目开关表；p1 关、p2 仍开
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag("ar_mcp_toggle_$PROBE_NAME").fetchSemanticsNodes().isNotEmpty()
                    }
                    assertEquals(true, probeItem(core, p1.id).enabled)
                    assertEquals(true, probeItem(core, p2.id).enabled)
                    onNodeWithTag("ar_mcp_toggle_$PROBE_NAME").performScrollTo().performClick()
                    until { !probeItem(core, p1.id).enabled && probeItem(core, p2.id).enabled }
                    assertEquals(false, probeItem(core, p1.id).enabled)
                    assertEquals(true, probeItem(core, p2.id).enabled)
                    record("wiring_project_toggle_scoped", "true")

                    // case 2: 真停用入口 → Pane 出停用徽章 → 点「重新检测」经真 verify 恢复
                    val fakeServer = writeFakeMcpServer(root)
                    val workingJson = buildJsonObject {
                        put("mcpServers", buildJsonObject {
                            put(PROBE_NAME, buildJsonObject {
                                put("command", "python3")
                                put("args", buildJsonArray { add(JsonPrimitive(fakeServer.absolutePath)) })
                            })
                        })
                    }.toString()
                    core.updateMcpServer(PROBE_NAME, workingJson).getOrThrow()
                    until { probeItem(core, p1.id).status == McpServerStatus.OK }
                    markUnavailableInCore(core, PROBE_NAME)
                    until { probeItem(core, p1.id).unavailable }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag(UNAVAILABLE_BADGE_TAG).fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithTag("ar_mcp_verify_$PROBE_NAME").performScrollTo().performClick()
                    until {
                        val item = probeItem(core, p1.id)
                        !item.unavailable && item.status == McpServerStatus.OK
                    }
                    waitUntil(timeoutMillis = 15_000) {
                        onAllNodesWithTag(UNAVAILABLE_BADGE_TAG).fetchSemanticsNodes().isEmpty()
                    }
                    assertEquals(false, probeItem(core, p1.id).unavailable)
                    record("wiring_disable_then_restore", "restored")

                    // case 3: Pane 渲染中直接删 core 服务 → MCP_CHANGED 事件驱动 VM 重拉、行消失
                    core.deleteMcpServer(PROBE_NAME).getOrThrow()
                    waitUntil(timeoutMillis = 30_000) {
                        onAllNodesWithTag("ar_mcp_toggle_$PROBE_NAME").fetchSemanticsNodes().isEmpty()
                    }
                    onNodeWithTag("ar_mcp_toggle_$PROBE_NAME").assertDoesNotExist()
                    record("wiring_event_syncs_removal", "true")
                }

                assertEquals("true", observations["wiring_project_toggle_scoped"])
                assertEquals("restored", observations["wiring_disable_then_restore"])
                assertEquals("true", observations["wiring_event_syncs_removal"])
                println("ACCEPTANCE_JSON:{" + observations.entries.joinToString(",") { "\"${it.key}\":\"${it.value}\"" } + "}")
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
