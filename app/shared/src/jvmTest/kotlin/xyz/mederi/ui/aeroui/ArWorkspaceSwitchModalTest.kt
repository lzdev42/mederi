package xyz.mederi.ui.aeroui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 工作区切换回归：弹窗点一行项目时，同一次点击会连发 `SelectWorkspace(目标)` + `CloseWorkspaceModal`。
 * `uiState` 是异步合成流，第二个 Intent 拿到的 snapshot 仍停在切换前的项目——历史实现把这份旧
 * `currentWorkspace` 无条件回写进 `_localState`，把刚做的切换抹掉（可见现象：弹窗关了但项目没换）。
 */
class ArWorkspaceSwitchModalTest {

    private fun edtDump(): String = Thread.getAllStackTraces().entries
        .filter { it.key.name.contains("AWT-EventQueue") || it.key.name == "main" }
        .joinToString("\n") { (t, st) ->
            t.name + " [" + t.state + "]\n" + st.take(40).joinToString("\n") { "  at $it" }
        }

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    private class FakePreferences : ArAppPreferencesSource {
        override val theme: StateFlow<ArThemeMode> = MutableStateFlow(ArThemeMode.DARK).asStateFlow()
        override val language: StateFlow<String> = MutableStateFlow("").asStateFlow()
        private val _lastProjectId = MutableStateFlow<String?>(null)
        override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
        override suspend fun setTheme(theme: ArThemeMode) {}
        override suspend fun setLanguage(language: String) {}
        override suspend fun setLastProjectId(projectId: String?) {
            _lastProjectId.value = projectId
        }
    }

    private class Harness(
        val vm: ArWorkspaceViewModel,
        val projectA: String,
        val projectB: String,
    )

    private suspend fun newHarness(): Harness {
        val mock = MockAiCore()
        val pA = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val pB = mock.createProject(CreateProjectInput(name = "B", directory = "/tmp/b")).getOrThrow()
        val vm = ArWorkspaceViewModel(ArCoreRepository(mock, FakePreferences()))
        return Harness(vm, pA.id, pB.id)
    }

    // ─────────────────────── sw_modal_pair_switch：点选行（切项目 + 关弹窗）必须切过去 ───────────────────────

    @Test
    fun sw_modal_pair_switch() = runBlocking {
        val h = newHarness()
        try {
            until { h.vm.uiState.value.workspaces.size >= 2 }
            h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectA))
            until { h.vm.uiState.value.currentWorkspace.id == h.projectA }

            // 弹窗点选一行 = 同一次点击里先 SelectWorkspace(目标) 再 CloseWorkspaceModal
            h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectB))
            h.vm.processIntent(ArWorkspaceIntent.CloseWorkspaceModal)
            // uiState 是异步合成流：先等切换落进派生状态（固定等待在负载下会读到合成前的旧值），
            // 再多等一拍确认后续没有把它冲回旧项目。
            try {
                until { h.vm.uiState.value.currentWorkspace.id == h.projectB }
            } catch (e: Throwable) {
                throw AssertionError(
                    "切换未落进 uiState: current=${h.vm.uiState.value.currentWorkspace.id} " +
                        "modalOpen=${h.vm.uiState.value.isWorkspaceModalOpen}\n" + edtDump(),
                    e,
                )
            }
            delay(300)

            assertEquals(h.projectB, h.vm.uiState.value.currentWorkspace.id, "点选项目后工作区未切换")
            assertTrue(!h.vm.uiState.value.isWorkspaceModalOpen, "点选项目后弹窗未关闭")
            println("""ACCEPTANCE_JSON:{"sw_modal_pair_switch":"${h.vm.uiState.value.currentWorkspace.id}"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── sw_single_switch：单个 SelectWorkspace 仍然切得动（对照） ───────────────────────

    @Test
    fun sw_single_switch() = runBlocking {
        val h = newHarness()
        try {
            until { h.vm.uiState.value.workspaces.size >= 2 }
            h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectA))
            until { h.vm.uiState.value.currentWorkspace.id == h.projectA }
            h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectB))
            until { h.vm.uiState.value.currentWorkspace.id == h.projectB }
            delay(300)
            assertEquals(h.projectB, h.vm.uiState.value.currentWorkspace.id, "单个 SelectWorkspace 未切换")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // ─────────────────────── sw_cold_start_resolves：冷启动占位 ID 仍被已解析工作区替换 ───────────────────────

    @Test
    fun sw_cold_start_resolves() = runBlocking {
        val h = newHarness()
        try {
            until { h.vm.uiState.value.workspaces.size >= 2 }
            val resolved = h.vm.uiState.value.currentWorkspace.id
            assertTrue(resolved.isNotBlank(), "冷启动未解析出工作区（占位 ID 未被替换）")
            // 再发一个无关 Intent：占位修正后不得被回退成空占位
            h.vm.processIntent(ArWorkspaceIntent.CloseWorkspaceModal)
            delay(200)
            assertEquals(resolved, h.vm.uiState.value.currentWorkspace.id, "占位修正结果被回退")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }
}
