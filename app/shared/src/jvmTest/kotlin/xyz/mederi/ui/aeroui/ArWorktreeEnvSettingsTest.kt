package xyz.mederi.ui.aeroui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.dto.CreateConversationInput
import xyz.mederi.core.contract.dto.CreateProjectInput
import xyz.mederi.core.contract.models.EnvironmentAction
import xyz.mederi.core.contract.models.PlatformScript
import xyz.mederi.core.contract.models.ProjectEnvironment
import xyz.mederi.core.contract.models.WorkspaceOperation
import xyz.mederi.core.contract.models.WorkspaceOperationKind
import xyz.mederi.core.contract.models.WorktreeSettings
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorktreeUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArWorktreeEnvironmentPanel
import xyz.mederi.ui.aeroui.workspace.ArWorktreeSettingsPanel
import kotlin.test.Test
import kotlin.test.assertEquals

/** 子任务 4 环境脚本与工作树设置 9 个契约用例（VM + UI 混放）。 */
@OptIn(ExperimentalTestApi::class)
class ArWorktreeEnvSettingsTest {

    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(8_000) {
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

    /** 记录 updateWorktreeSettings 调用次数，同时保留 MockAiCore 全部真实行为。 */
    private class CountingSettingsAiCore(private val inner: MockAiCore) : AiCore by inner {
        val updateCalls = java.util.Collections.synchronizedList(mutableListOf<WorktreeSettings>())

        override suspend fun updateWorktreeSettings(settings: WorktreeSettings): Result<WorktreeSettings> {
            updateCalls.add(settings)
            return inner.updateWorktreeSettings(settings)
        }
    }

    private class Harness(
        val mock: MockAiCore,
        val vm: ArWorkspaceViewModel,
        val projectId: String,
        val sessionId: String,
        val countingCore: CountingSettingsAiCore? = null,
    )

    private suspend fun newHarness(withCounting: Boolean = false): Harness {
        val mock = MockAiCore()
        val project = mock.createProject(CreateProjectInput(name = "A", directory = "/tmp/a")).getOrThrow()
        val session = mock.createConversation(CreateConversationInput(projectId = project.id)).getOrThrow()
        val core = if (withCounting) CountingSettingsAiCore(mock) else null
        val vm = ArWorkspaceViewModel(ArCoreRepository(core ?: mock, FakePreferences()))
        return Harness(mock, vm, project.id, session.id, core)
    }

    /** 进入「选中项目 + 选中会话 + 状态条就绪 + 抽屉已打开」的共同起点。 */
    private suspend fun openDrawer(h: Harness) {
        until { h.vm.uiState.value.workspaces.any { it.id == h.projectId } }
        h.vm.processIntent(ArWorkspaceIntent.SelectWorkspace(h.projectId))
        until { h.vm.uiState.value.currentWorkspace.id == h.projectId }
        until { h.vm.uiState.value.sessions.any { it.id == h.sessionId } }
        h.vm.processIntent(ArWorkspaceIntent.SelectSession(h.sessionId))
        until { h.vm.uiState.value.worktree.status != null }
        h.vm.processIntent(ArWorkspaceIntent.OpenWorktreeDrawer)
    }

    private fun intentKey(intent: ArWorkspaceIntent): String = when (intent) {
        ArWorkspaceIntent.SaveEnvironment -> "SaveEnvironment"
        is ArWorkspaceIntent.RunEnvironmentAction -> "RunEnvironmentAction:${intent.actionId}"
        ArWorkspaceIntent.SaveWorktreeSettings -> "SaveWorktreeSettings"
        else -> intent::class.simpleName ?: "ArWorkspaceIntent"
    }

    private fun ComposeUiTest.hasTag(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    // 1. vm_env_save_conflict_flag
    @Test
    fun vm_env_save_conflict_flag() = runBlocking {
        val h = newHarness()
        try {
            h.mock.saveProjectEnvironment(
                h.projectId,
                ProjectEnvironment(
                    id = "env1",
                    name = "dev",
                    version = 1,
                    setup = PlatformScript(default = "echo 1"),
                ),
                expectedVersion = 1,
                workspaceId = null,
            ).getOrThrow()

            openDrawer(h)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.environments.firstOrNull()?.version == 2L && wt.environmentDraft == "echo 1"
            }
            h.vm.processIntent(ArWorkspaceIntent.EditEnvironmentScript("echo 2"))

            h.mock.saveProjectEnvironment(
                h.projectId,
                ProjectEnvironment(
                    id = "env1",
                    name = "dev",
                    version = 2,
                    setup = PlatformScript(default = "echo 2"),
                ),
                expectedVersion = 2,
                workspaceId = null,
            ).getOrThrow()

            h.vm.processIntent(ArWorkspaceIntent.SaveEnvironment)
            until {
                val wt = h.vm.uiState.value.worktree
                wt.environmentConflict && wt.environments.firstOrNull()?.version == 3L
            }
            val wt = h.vm.uiState.value.worktree
            val result = "conflict=${wt.environmentConflict}|version=${wt.environments.first().version}|draft=${wt.environmentDraft}"
            assertEquals("conflict=true|version=3|draft=echo 2", result)
            println("""ACCEPTANCE_JSON:{"vm_env_save_conflict_flag":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 2. vm_env_run_action
    @Test
    fun vm_env_run_action() = runBlocking {
        val h = newHarness()
        try {
            h.mock.saveProjectEnvironment(
                h.projectId,
                ProjectEnvironment(
                    id = "env1",
                    name = "dev",
                    version = 0,
                    setup = PlatformScript(default = "echo 1"),
                    actions = listOf(
                        EnvironmentAction(id = "a1", name = "Build", script = PlatformScript(default = "echo build")),
                    ),
                ),
                expectedVersion = 0,
                workspaceId = null,
            ).getOrThrow()

            openDrawer(h)
            until { h.vm.uiState.value.worktree.environments.any { it.id == "env1" } }
            h.vm.processIntent(ArWorkspaceIntent.RunEnvironmentAction("a1"))
            var actionOp: WorkspaceOperation? = null
            withTimeout(5_000) {
                while (actionOp == null) {
                    actionOp = h.vm.uiState.value.worktree.operations
                        .firstOrNull { it.kind == WorkspaceOperationKind.ACTION }
                    delay(10)
                }
            }
            val result = actionOp!!.kind.name
            assertEquals("ACTION", result)
            println("""ACCEPTANCE_JSON:{"vm_env_run_action":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 3. vm_settings_save_bumps_version
    @Test
    fun vm_settings_save_bumps_version() = runBlocking {
        val h = newHarness()
        try {
            openDrawer(h)
            until { h.vm.uiState.value.worktree.settings?.version == 1L }
            h.vm.processIntent(ArWorkspaceIntent.EditSettingsMaxManaged("20"))
            h.vm.processIntent(ArWorkspaceIntent.EditSettingsAutoCleanup(false))
            h.vm.processIntent(ArWorkspaceIntent.SaveWorktreeSettings)
            until { h.vm.uiState.value.worktree.settings?.version == 2L }
            val settings = h.vm.uiState.value.worktree.settings!!
            val result = "${settings.version}|${settings.maxManagedWorktrees}|${settings.automaticCleanup}"
            assertEquals("2|20|false", result)
            println("""ACCEPTANCE_JSON:{"vm_settings_save_bumps_version":"$result"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 4. vm_settings_invalid_max_no_call
    @Test
    fun vm_settings_invalid_max_no_call() = runBlocking {
        val h = newHarness(withCounting = true)
        try {
            openDrawer(h)
            until { h.vm.uiState.value.worktree.settings?.version == 1L }
            h.vm.processIntent(ArWorkspaceIntent.EditSettingsMaxManaged("abc"))
            h.vm.processIntent(ArWorkspaceIntent.SaveWorktreeSettings)
            delay(400)
            assertEquals(0, h.countingCore!!.updateCalls.size)
            assertEquals(1L, h.vm.uiState.value.worktree.settings?.version)
            println("""ACCEPTANCE_JSON:{"vm_settings_invalid_max_no_call":"1"}""")
        } finally {
            h.vm.viewModelScope.cancel()
        }
    }

    // 5. ui_env_editor_save_conflict
    @Test
    fun ui_env_editor_save_conflict() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            val base = ArWorktreeUiState(
                environments = listOf(
                    ProjectEnvironment(
                        id = "env1",
                        name = "dev",
                        version = 3,
                        setup = PlatformScript(default = "echo hi"),
                    ),
                ),
                environmentDraft = "echo hi",
                environmentDraftDirty = true,
                environmentConflict = false,
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeEnvironmentPanel(state = base, onIntent = { recorded = intentKey(it) })
                }
            }
            onNodeWithTag("ar-wt-env-save", useUnmergedTree = true).performClick()
            val first = recorded
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeEnvironmentPanel(
                        state = base.copy(environmentConflict = true),
                        onIntent = { recorded = intentKey(it) },
                    )
                }
            }
            onNodeWithTag("ar-wt-env-conflict", useUnmergedTree = true).assertIsDisplayed()
            val result = "$first|true"
            assertEquals("SaveEnvironment|true", result)
            println("""ACCEPTANCE_JSON:{"ui_env_editor_save_conflict":"$result"}""")
        }
    }

    // 6. ui_env_run_action_intent
    @Test
    fun ui_env_run_action_intent() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            val state = ArWorktreeUiState(
                environments = listOf(
                    ProjectEnvironment(
                        id = "env1",
                        name = "dev",
                        version = 1,
                        setup = PlatformScript(default = "echo 1"),
                        actions = listOf(
                            EnvironmentAction(id = "a1", name = "Build", script = PlatformScript(default = "echo build")),
                            EnvironmentAction(id = "a2", name = "Test", script = PlatformScript(default = "echo test")),
                        ),
                    ),
                ),
                environmentDraft = "echo 1",
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeEnvironmentPanel(state = state, onIntent = { recorded = intentKey(it) })
                }
            }
            val count = listOf("ar-wt-env-run-a1", "ar-wt-env-run-a2").count { hasTag(it) }
            onNodeWithTag("ar-wt-env-run-a1", useUnmergedTree = true).performClick()
            val result = "$count|$recorded"
            assertEquals("2|RunEnvironmentAction:a1", result)
            println("""ACCEPTANCE_JSON:{"ui_env_run_action_intent":"$result"}""")
        }
    }

    // 7. ui_env_platform_hint
    @Test
    fun ui_env_platform_hint() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            val state = ArWorktreeUiState(
                environments = listOf(
                    ProjectEnvironment(
                        id = "env1",
                        name = "dev",
                        version = 1,
                        setup = PlatformScript(default = "echo 1", macos = "brew install x"),
                    ),
                ),
                environmentDraft = "echo 1",
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeEnvironmentPanel(state = state, onIntent = {})
                }
            }
            onNodeWithTag("ar-wt-env-platform-hint", useUnmergedTree = true).assertIsDisplayed()
            println("""ACCEPTANCE_JSON:{"ui_env_platform_hint":"true"}""")
        }
    }

    private fun settingsFixture(maxDraft: String) = ArWorktreeUiState(
        settings = WorktreeSettings(
            rootPath = "/mock/worktrees",
            maxManagedWorktrees = 15,
            automaticCleanup = true,
            version = 1L,
        ),
        settingsMaxDraft = maxDraft,
        settingsAutoCleanupDraft = false,
    )

    // 8. ui_settings_invalid_max_disables_save
    @Test
    fun ui_settings_invalid_max_disables_save() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeSettingsPanel(state = settingsFixture("0"), onIntent = {})
                }
            }
            onNodeWithTag("ar-wt-set-save", useUnmergedTree = true).assertIsNotEnabled()
            println("""ACCEPTANCE_JSON:{"ui_settings_invalid_max_disables_save":"true"}""")
        }
    }

    // 9. ui_settings_save_intent
    @Test
    fun ui_settings_save_intent() {
        runDesktopComposeUiTest(width = 900, height = 700) {
            var recorded = ""
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArWorktreeSettingsPanel(
                        state = settingsFixture("20"),
                        onIntent = { recorded = intentKey(it) },
                    )
                }
            }
            onNodeWithTag("ar-wt-set-save", useUnmergedTree = true).performClick()
            assertEquals("SaveWorktreeSettings", recorded)
            println("""ACCEPTANCE_JSON:{"ui_settings_save_intent":"$recorded"}""")
        }
    }
}
