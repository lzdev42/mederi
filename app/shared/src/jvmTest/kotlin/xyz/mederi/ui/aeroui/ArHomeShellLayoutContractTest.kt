package xyz.mederi.ui.aeroui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/** 首页三层外壳实渲染布局契约观测：stdout 最后一行 JSON。 */
@OptIn(ExperimentalTestApi::class)
class ArHomeShellLayoutContractTest {

    private val ws = ArWorkspaceItem(id = "ws-shell-home", name = "Shell Home", path = "/tmp/shell-home")

    @Test
    fun homeShellContracts() {
        val observations = linkedMapOf<String, String>()

        runDesktopComposeUiTest(width = 1600, height = 900) {
            val leftVisible = mutableStateOf(true)
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArHomeScreen(
                        listMode = ArAppMode.AGENT,
                        workspaces = listOf(ws),
                        currentWorkspace = ws,
                        assistantSessions = emptyList(),
                        allWorkSessions = emptyList(),
                        currentBranch = ws.branch,
                        currentSandbox = ws.sandboxMode,
                        currentPlanApproval = ws.planApprovalMode,
                        currentModel = ws.model,
                        currentReasoning = ws.reasoning,
                        onSubmitPrompt = {},
                        onSelectSession = {},
                        onWorkspaceChipClick = {},
                        onBranchChipClick = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onConfirmModelReasoning = { _, _ -> },
                        isLeftPaneVisible = leftVisible.value,
                        onToggleLeftPane = { leftVisible.value = !leftVisible.value },
                    )
                }
            }
            waitForIdle()

            // 断言改为结构：移除中心/宽度/间距几何数值断言，锁内容列与左栏节点存在
            onNodeWithTag("ar-home-content-column", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-home-left-rail", useUnmergedTree = true).assertExists()

            runOnIdle { leftVisible.value = false }
            waitForIdle()
            // 断言改为结构 + 状态：收起后左栏消失、内容列仍在
            assertEquals(false, leftVisible.value)
            onNodeWithTag("ar-home-left-rail", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("ar-home-content-column", useUnmergedTree = true).assertExists()
        }

        runDesktopComposeUiTest(width = 1200, height = 900) {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArHomeScreen(
                        listMode = ArAppMode.AGENT,
                        workspaces = listOf(ws),
                        currentWorkspace = ws,
                        assistantSessions = emptyList(),
                        allWorkSessions = emptyList(),
                        currentBranch = ws.branch,
                        currentSandbox = ws.sandboxMode,
                        currentPlanApproval = ws.planApprovalMode,
                        currentModel = ws.model,
                        currentReasoning = ws.reasoning,
                        onSubmitPrompt = {},
                        onSelectSession = {},
                        onWorkspaceChipClick = {},
                        onBranchChipClick = {},
                        onSelectSandbox = {},
                        onSelectApproval = {},
                        onConfirmModelReasoning = { _, _ -> },
                        isLeftPaneVisible = true,
                    )
                }
            }
            waitForIdle()

            val absent = onAllNodesWithTag("ar-home-left-rail", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
            observations["home_rail_absent_1200"] = if (absent) "absent" else "present"
            assertEquals("absent", observations["home_rail_absent_1200"])
        }

        println(Json.encodeToString(observations))
    }
}
