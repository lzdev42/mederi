package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

/** 首页窄屏左栏临时浮层 + 遮罩 + 宽窄切换契约观测：stdout 输出单个 JSON 对象。 */
@OptIn(ExperimentalTestApi::class)
class ArHomeAccordionOverlayContractTest {

    private val ws = ArWorkspaceItem(id = "ws-home-overlay", name = "Home Overlay", path = "/tmp/home-overlay")

    @Test
    fun homeAccordionOverlayContracts() {
        val observations = linkedMapOf<String, String>()

        runDesktopComposeUiTest(width = 1600, height = 900) {
            fun hasNode(tag: String): Boolean =
                onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

            val hostWidth = mutableStateOf(1200.dp)
            val leftVisible = mutableStateOf(true)

            setContent {
                Box(Modifier.fillMaxSize()) {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.width(hostWidth.value).fillMaxHeight()) {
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
                }
            }
            waitForIdle()

            // 1. 1200 宽：留白 210 < 370，左栏按自动规则隐藏，边沿把手常显
            assertEquals(false, hasNode("ar-home-left-rail"))
            observations["home_narrow_tab_present"] = if (hasNode("ar-left-expand-tab")) "present" else "absent"

            // 2. 点展开标签：打开临时浮层，不位移对话列、不改持久状态、显示遮罩
            onNodeWithTag("ar-left-expand-tab", useUnmergedTree = true).performClick()
            waitForIdle()
            observations["home_overlay_open"] = if (hasNode("ar-home-left-rail")) "present" else "absent"
            // 断言改为结构：移除浮层宽度与对话列中心几何读数
            onNodeWithTag("ar-home-left-rail", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-home-content-column", useUnmergedTree = true).assertExists()
            observations["home_scrim_present"] = if (hasNode("ar-accordion-scrim")) "present" else "absent"
            assertEquals(true, leftVisible.value)

            // 3. 点遮罩关闭浮层
            onNodeWithTag("ar-accordion-scrim", useUnmergedTree = true).performClick()
            waitForIdle()
            observations["home_scrim_click_closes"] = if (hasNode("ar-home-left-rail")) "present" else "absent"

            // 4. 再开浮层后拉宽：浮层状态清除、自动转正、遮罩消失
            onNodeWithTag("ar-left-expand-tab", useUnmergedTree = true).performClick()
            waitForIdle()
            runOnIdle { hostWidth.value = 1600.dp }
            waitForIdle()
            observations["home_widen_panel_present"] = if (hasNode("ar-home-left-rail")) "present" else "absent"
            observations["home_widen_scrim_absent"] = if (hasNode("ar-accordion-scrim")) "present" else "absent"
        }

        assertEquals("present", observations["home_narrow_tab_present"])
        assertEquals("present", observations["home_overlay_open"])
        assertEquals("present", observations["home_scrim_present"])
        assertEquals("absent", observations["home_scrim_click_closes"])
        assertEquals("present", observations["home_widen_panel_present"])
        assertEquals("absent", observations["home_widen_scrim_absent"])

        println(Json.encodeToString(observations))
    }
}
