package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.debug.DebugLog
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import java.io.File
import java.lang.reflect.Method
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 项目级 MCP 开关 + MCP_CHANGED 事件链路契约：真 MederiAiCore + 真 ArCoreRepository + 真 ArWorkspaceViewModel。
 * 观测写 app/shared/build/mcp-project-switch-vm-observations.json（Gradle Test cwd = app/shared/）。
 */
class ArMcpProjectSwitchViewModelTest {

    private companion object {
        const val PROBE_NAME = "probe"
        val probeJson = """{"mcpServers":{"probe":{"command":"mederi-nonexistent-binary-xyz","args":["a"]}}}"""
        val observationFile = File("build/mcp-project-switch-vm-observations.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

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
    }

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(30_000) {
        while (!predicate()) delay(10)
    }

    /**
     * 真内核「连接失败自动停用」入口 Mederi.mcpServers.markUnavailable（见 Mederi.kt mcpOnConnectionFailure）。
     * AiCore 契约未上抛该入口，测试经反射直调内核 manager 的真实方法，不伪造 core 状态或事件。
     */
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

    @Test
    fun mcpProjectSwitchViewModelContract() = runBlocking {
        val root = Files.createTempDirectory("ar-mcp-project-switch-vm").toFile()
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
                // 切到 p1：VM 的 MCP 流按当前项目取投影
                until { vm.uiState.value.workspaces.any { it.id == p1.id } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(p1.id))
                until { vm.uiState.value.currentWorkspace.id == p1.id }
                until { vm.uiState.value.mcps.any { it.name == PROBE_NAME } }

                // case 1: ToggleMcp 携带当前项目 id，p1 关闭而 p2 仍开启
                assertEquals(true, core.listMcpServers(p1.id).getOrThrow().single { it.name == PROBE_NAME }.enabled)
                assertEquals(true, core.listMcpServers(p2.id).getOrThrow().single { it.name == PROBE_NAME }.enabled)
                val probeIndex = vm.uiState.value.mcps.indexOfFirst { it.name == PROBE_NAME }
                vm.processIntent(ArWorkspaceIntent.ToggleMcp(probeIndex))
                until {
                    !core.listMcpServers(p1.id).getOrThrow().single { it.name == PROBE_NAME }.enabled &&
                        core.listMcpServers(p2.id).getOrThrow().single { it.name == PROBE_NAME }.enabled
                }
                record("vm_toggle_carries_project", "true")

                // case 2: 绕过 VM 直接删服务，MCP_CHANGED 事件驱动 VM 重拉
                core.deleteMcpServer(PROBE_NAME).getOrThrow()
                until { vm.uiState.value.mcps.none { it.name == PROBE_NAME } }
                record("vm_event_refreshes", "true")

                // case 3: 真内核 manager.markUnavailable → core 投影 unavailable=true → 事件驱动 VM 映射
                core.installMcpServer(probeJson).getOrThrow()
                until { vm.uiState.value.mcps.any { it.name == PROBE_NAME } }
                markUnavailableInCore(core, PROBE_NAME)
                until { core.listMcpServers(p1.id).getOrThrow().single { it.name == PROBE_NAME }.unavailable }
                until { vm.uiState.value.mcps.singleOrNull { it.name == PROBE_NAME }?.unavailable == true }
                val mapped = vm.uiState.value.mcps.single { it.name == PROBE_NAME }
                assertTrue(mapped.unavailable)
                assertEquals(false, mapped.enabled)
                record("vm_unavailable_mapped", "true")

                assertEquals("true", observations["vm_toggle_carries_project"])
                assertEquals("true", observations["vm_event_refreshes"])
                assertEquals("true", observations["vm_unavailable_mapped"])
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
