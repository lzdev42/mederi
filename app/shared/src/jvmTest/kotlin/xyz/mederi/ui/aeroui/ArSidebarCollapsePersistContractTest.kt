package xyz.mederi.ui.aeroui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ArUI 两侧手风琴手动收起标记持久化与跨重启恢复契约：
 * 真 MederiAiCore 临时 home（[withArRealHost]），所有 VM 共享同一份内存偏好，
 * 经 ToggleLeftPane / ToggleRightPane 写入后重建 VM / 重渲染屏幕验证恢复与把手还原。
 *
 * stdout 最后一行输出单个 JSON 对象，key 为八个 case id，value 为实际观测标记。
 */
@OptIn(ExperimentalTestApi::class)
class ArSidebarCollapsePersistContractTest {

    private suspend fun until(predicate: () -> Boolean) = withTimeout(15_000) {
        while (!predicate()) delay(10)
    }

    @Composable
    private fun WorkspaceFromVm(vm: ArWorkspaceViewModel) {
        val state by vm.uiState.collectAsState()
        ArTheme(ArThemeMode.DARK) {
            ArWorkspaceScreen(
                appMode = ArAppMode.AGENT,
                assistantSessions = state.assistantSessions,
                currentWorkspace = state.currentWorkspace,
                currentSession = state.currentSession,
                requirements = state.requirements,
                documents = state.documents,
                sessions = state.sessions,
                allWorkSessions = state.allWorkSessions,
                timeline = state.timeline,
                dock = state.dock,
                interactions = ArInteractionUiState(),
                onIntent = { vm.processIntent(it) },
                agentJobs = state.agentJobs,
                isLeftPaneVisible = state.isLeftPaneVisible,
                isRightPaneVisible = state.isRightPaneVisible,
                currentBranch = state.currentBranch,
                currentSandbox = state.currentSandbox,
                currentPlanApproval = state.currentPlanApproval,
                currentModel = state.currentModel,
                currentReasoning = state.currentReasoning,
                overviewExpandedRow = state.overviewExpandedRow,
                usedTokens = state.usedTokens,
                maxTokens = state.maxTokens,
                thresholdPercent = state.thresholdPercent,
                bgTasks = state.bgTasks,
                plans = state.plans,
                projectPlans = state.projectPlans,
                onOpenPlanReport = {},
                todos = state.todos,
                mcps = state.mcps,
                skills = state.skills,
                rawMessages = state.rawMessages,
                expandedRawSeqs = state.expandedRawSeqs,
            )
        }
    }

    @Test
    fun sidebarCollapsePersistenceContracts() = runBlocking {
        withArRealHost { host ->
            val observations = linkedMapOf<String, String>()
            val preferences = MemoryArPreferences()
            fun newVm() = ArWorkspaceViewModel(host.repository(preferences))

            // A. VM1（真实写入）
            host.createProject("shell")
            val vm1 = newVm()
            val job1 = launch { vm1.uiState.collect {} }
            try {
                until { vm1.uiState.value.workspaces.isNotEmpty() }
                vm1.processIntent(ArWorkspaceIntent.ToggleLeftPane)
                until { preferences.leftSidebarCollapsed.value }
                vm1.processIntent(ArWorkspaceIntent.ToggleRightPane)
                until { preferences.rightSidebarCollapsed.value }
                assertEquals(false, vm1.uiState.value.isLeftPaneVisible)
                assertEquals(false, vm1.uiState.value.isRightPaneVisible)
            } finally {
                job1.cancel()
                vm1.viewModelScope.cancel()
            }

            // B. VM2（模拟重启）
            val vm2 = newVm()
            val job2 = launch { vm2.uiState.collect {} }
            try {
                until { !vm2.uiState.value.isLeftPaneVisible && !vm2.uiState.value.isRightPaneVisible }
                observations["persist_left_collapsed_after_restart"] = (!vm2.uiState.value.isLeftPaneVisible).toString()
                observations["persist_right_collapsed_after_restart"] = (!vm2.uiState.value.isRightPaneVisible).toString()
                until { vm2.uiState.value.currentWorkspace.id.isNotEmpty() }

                // C. 重启后首页不显示左栏
                runDesktopComposeUiTest(width = 1600, height = 900) {
                    setContent {
                        val state by vm2.uiState.collectAsState()
                        ArTheme(ArThemeMode.DARK) {
                            ArHomeScreen(
                                listMode = ArAppMode.AGENT,
                                workspaces = state.workspaces,
                                currentWorkspace = state.currentWorkspace,
                                assistantSessions = state.assistantSessions,
                                allWorkSessions = state.allWorkSessions,
                                currentBranch = state.currentBranch,
                                currentSandbox = state.currentSandbox,
                                currentPlanApproval = state.currentPlanApproval,
                                currentModel = state.currentModel,
                                currentReasoning = state.currentReasoning,
                                currentSession = state.currentSession,
                                isLeftPaneVisible = state.isLeftPaneVisible,
                                onToggleLeftPane = { vm2.processIntent(ArWorkspaceIntent.ToggleLeftPane) },
                                onSubmitPrompt = {},
                                onWorkspaceChipClick = {},
                                onBranchChipClick = {},
                                onSelectSandbox = {},
                                onSelectApproval = {},
                                onConfirmModelReasoning = { _, _ -> },
                                onSelectSession = {},
                            )
                        }
                    }
                    waitForIdle()
                    observations["persist_home_reflects_left"] = if (
                        onAllNodesWithTag("ar-home-left-rail", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
                    ) "absent" else "present"
                }

                // D. 重启后工作台左栏隐藏、把手在；点把手恢复
                runDesktopComposeUiTest(width = 1600, height = 900) {
                    setContent { WorkspaceFromVm(vm2) }
                    waitForIdle()
                    observations["persist_left_hidden_after_restart"] = if (
                        onAllNodesWithTag("ar-pane-content-left", useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
                    ) "absent" else "present"
                    observations["persist_left_handle_after_restart"] = if (
                        onAllNodesWithTag("ar-left-expand-tab", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                    ) "present" else "absent"
                    onNodeWithTag("ar-left-expand-tab", useUnmergedTree = true).performClick()
                    waitForIdle()
                }
                until { !preferences.leftSidebarCollapsed.value }

                // E. 重建 VM3：左侧不再处于手动收起
                val vm3 = newVm()
                val job3 = launch { vm3.uiState.collect {} }
                try {
                    until { vm3.uiState.value.isLeftPaneVisible && !vm3.uiState.value.isRightPaneVisible }
                    observations["persist_handle_restores_left"] = (!vm3.uiState.value.isLeftPaneVisible).toString()
                } finally {
                    job3.cancel()
                    vm3.viewModelScope.cancel()
                }

                // F. 右侧把手（右侧仍手动收起；左侧已恢复展开）
                runDesktopComposeUiTest(width = 1600, height = 900) {
                    setContent { WorkspaceFromVm(vm2) }
                    waitForIdle()
                    observations["persist_right_handle_after_restart"] = if (
                        onAllNodesWithTag("ar-right-accordion-handle", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
                    ) "present" else "absent"
                    onNodeWithTag("ar-right-accordion-handle", useUnmergedTree = true).performClick()
                    waitForIdle()
                }
                until { !preferences.rightSidebarCollapsed.value }

                // G. 重建 VM4：右侧不再处于手动收起
                val vm4 = newVm()
                val job4 = launch { vm4.uiState.collect {} }
                try {
                    until { vm4.uiState.value.isLeftPaneVisible && vm4.uiState.value.isRightPaneVisible }
                    observations["persist_handle_restores_right"] = (!vm4.uiState.value.isRightPaneVisible).toString()
                } finally {
                    job4.cancel()
                    vm4.viewModelScope.cancel()
                }
            } finally {
                job2.cancel()
                vm2.viewModelScope.cancel()
            }

            println(Json.encodeToString(observations))
            assertEquals("true", observations["persist_left_collapsed_after_restart"])
            assertEquals("true", observations["persist_right_collapsed_after_restart"])
            assertEquals("absent", observations["persist_home_reflects_left"])
            assertEquals("absent", observations["persist_left_hidden_after_restart"])
            assertEquals("present", observations["persist_left_handle_after_restart"])
            assertEquals("false", observations["persist_handle_restores_left"])
            assertEquals("present", observations["persist_right_handle_after_restart"])
            assertEquals("false", observations["persist_handle_restores_right"])
        }
    }
}
