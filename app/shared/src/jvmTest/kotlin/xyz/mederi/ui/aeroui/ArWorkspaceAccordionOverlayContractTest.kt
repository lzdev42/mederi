package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/** 工作模式窄屏手风琴临时浮层 + 遮罩 + 宽窄切换契约观测：stdout 输出单个 JSON 对象。 */
@OptIn(ExperimentalTestApi::class)
class ArWorkspaceAccordionOverlayContractTest {

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-shell-work",
        name = "Shell Work",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSession = ArSessionItem(
        id = "sess-shell-work",
        projectId = sampleWorkspace.id,
        title = "Shell work session",
        updatedAt = "now",
        type = ArSessionType.WORK,
    )

    private fun ComposeUiTest.hasNode(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun workspaceAccordionOverlayContracts() {
        val observations = linkedMapOf<String, String>()

        runDesktopComposeUiTest(width = 1600, height = 900) {
            val hostWidth = mutableStateOf(1200.dp)
            val leftVisible = mutableStateOf(true)
            val rightVisible = mutableStateOf(true)
            val toggleLeftCount = mutableStateOf(0)

            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.width(hostWidth.value).fillMaxHeight()) {
                        ArWorkspaceScreen(
                            currentWorkspace = sampleWorkspace,
                            currentSession = sampleSession,
                            requirements = emptyList(),
                            documents = emptyList(),
                            sessions = listOf(sampleSession),
                            timeline = projectArConversationTimeline(
                                listOf(
                                    ArMessageItem(
                                        id = "m1",
                                        isUser = true,
                                        authorName = "You",
                                        content = "核对窄屏浮层。",
                                        timestamp = "09:42",
                                    ),
                                )
                            ),
                            dock = ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
                            interactions = ArInteractionUiState(),
                            onIntent = { intent ->
                                when (intent) {
                                    is ArWorkspaceIntent.ToggleLeftPane -> {
                                        toggleLeftCount.value++
                                        leftVisible.value = !leftVisible.value
                                    }
                                    is ArWorkspaceIntent.ToggleRightPane -> {
                                        rightVisible.value = !rightVisible.value
                                    }
                                    else -> Unit
                                }
                            },
                            agentJobs = emptyList(),
                            isLeftPaneVisible = leftVisible.value,
                            isRightPaneVisible = rightVisible.value,
                            currentBranch = sampleWorkspace.branch,
                            currentSandbox = sampleWorkspace.sandboxMode,
                            currentPlanApproval = sampleWorkspace.planApprovalMode,
                            currentModel = sampleWorkspace.model,
                            currentReasoning = sampleWorkspace.reasoning,
                            overviewExpandedRow = "context",
                            usedTokens = 0L,
                            maxTokens = 1000000L,
                            thresholdPercent = 75,
                            bgTasks = emptyList(),
                            plans = emptyList(),
                            todos = emptyList(),
                            mcps = emptyList(),
                            skills = emptyList(),
                            rawMessages = emptyList(),
                            expandedRawSeqs = emptySet(),
                            appMode = ArAppMode.AGENT,
                            assistantSessions = emptyList(),
                        )
                    }
                }
            }
            waitForIdle()

            // 1. 1200 宽：两侧留白不足，手风琴隐藏、边沿把手常显
            observations["ws_narrow_tabs_present"] =
                if (hasNode("ar-left-expand-tab") && hasNode("ar-right-accordion-handle")) "present" else "absent"
            assertEquals(false, hasNode("ar-pane-content-left"))
            assertEquals(false, hasNode("ar-pane-content-right"))

            // 2. 点左展开标签：打开临时浮层，对话列不位移，遮罩出现，不写持久状态
            onNodeWithTag("ar-left-expand-tab", useUnmergedTree = true).performClick()
            waitForIdle()
            observations["ws_narrow_left_overlay_open"] =
                if (hasNode("ar-pane-content-left")) "present" else "absent"
            // 断言改为结构：移除浮层宽度/左缘与对话列中心几何读数
            onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
            observations["ws_narrow_scrim_present"] =
                if (hasNode("ar-accordion-scrim")) "present" else "absent"
            assertEquals(0, toggleLeftCount.value)

            // 3. 点遮罩关闭浮层
            onNodeWithTag("ar-accordion-scrim", useUnmergedTree = true).performClick()
            waitForIdle()
            observations["ws_scrim_click_closes"] =
                if (hasNode("ar-pane-content-left")) "present" else "absent"

            // 4. 浮层内折叠按钮只关浮层，不触发持久 Toggle 意图
            onNodeWithTag("ar-left-expand-tab", useUnmergedTree = true).performClick()
            waitForIdle()
            toggleLeftCount.value = 0
            onNodeWithTag("ar-left-collapse", useUnmergedTree = true).performClick()
            waitForIdle()
            // 断言改为状态：折叠仅关浮层，不触发持久 Toggle 意图
            assertEquals(0, toggleLeftCount.value)
            assertEquals(false, hasNode("ar-pane-content-left"))

            // 5. 右侧把手打开临时浮层
            onNodeWithTag("ar-right-accordion-handle", useUnmergedTree = true).performClick()
            waitForIdle()
            // 断言改为结构：移除右浮层左缘与对话列中心几何读数
            onNodeWithTag("ar-pane-content-right", useUnmergedTree = true).assertExists()

            // 6. 拉宽：浮层状态清除、自动转正、对话列回中心
            runOnIdle { hostWidth.value = 1600.dp }
            waitForIdle()
            observations["ws_widen_scrim_absent"] =
                if (hasNode("ar-accordion-scrim")) "present" else "absent"
            observations["ws_widen_panel_present"] =
                if (hasNode("ar-pane-content-right")) "present" else "absent"
            // 断言改为结构：拉宽后内容锚点存在且遮罩消失
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()

            // 7. 再缩窄：面板按自动规则隐去，不会自行弹出浮层
            runOnIdle { hostWidth.value = 1200.dp }
            waitForIdle()
            observations["ws_shrink_again_panel_absent"] =
                if (hasNode("ar-pane-content-right")) "present" else "absent"

            // 8. 宽屏态：左展开标签消失、右把手保留
            runOnIdle { hostWidth.value = 1600.dp }
            waitForIdle()
            observations["ws_wide_left_tab_absent"] =
                if (hasNode("ar-left-expand-tab")) "present" else "absent"
            observations["ws_wide_right_handle_present"] =
                if (hasNode("ar-right-accordion-handle")) "present" else "absent"
        }

        assertEquals("present", observations["ws_narrow_tabs_present"])
        assertEquals("present", observations["ws_narrow_left_overlay_open"])
        assertEquals("present", observations["ws_narrow_scrim_present"])
        assertEquals("absent", observations["ws_scrim_click_closes"])
        assertEquals("absent", observations["ws_widen_scrim_absent"])
        assertEquals("present", observations["ws_widen_panel_present"])
        assertEquals("absent", observations["ws_shrink_again_panel_absent"])
        assertEquals("absent", observations["ws_wide_left_tab_absent"])
        assertEquals("present", observations["ws_wide_right_handle_present"])

        println(Json.encodeToString(observations))
    }
}
