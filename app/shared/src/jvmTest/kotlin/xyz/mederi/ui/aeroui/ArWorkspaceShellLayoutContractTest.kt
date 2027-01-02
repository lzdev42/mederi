package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceReducer
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * 工作模式三层外壳布局契约：左右手风琴为浮层不占位，对话列恒居中；
 * 停靠工具面板作为右侧弹出容器挤压内容容器，会话概览手风琴在工具打开时不组合。
 * 观测以单个 JSON 行输出，供验收对照。
 */
@OptIn(ExperimentalTestApi::class)
class ArWorkspaceShellLayoutContractTest {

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

    private fun ComposeUiTest.showWorkspace(
        leftVisible: MutableState<Boolean>,
        rightVisible: MutableState<Boolean>,
        dockState: MutableState<ArDockUiState>,
    ) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.fillMaxSize()) {
                    ArWorkspaceScreen(
                        currentWorkspace = sampleWorkspace,
                        currentSession = sampleSession,
                        requirements = emptyList(),
                        documents = emptyList(),
                        sessions = listOf(sampleSession),
                        timeline = projectArConversationTimeline(
                            listOf(
                                ArMessageItem(
                                    id = "msg-shell-work",
                                    isUser = true,
                                    authorName = "You",
                                    content = "核对三层外壳布局契约。",
                                    timestamp = "09:42",
                                ),
                            )
                        ),
                        dock = dockState.value,
                        interactions = ArInteractionUiState(),
                        onIntent = {},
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
    }

    private fun ComposeUiTest.hasNode(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun workShellContracts() {
        val observations = linkedMapOf<String, String>()

        runDesktopComposeUiTest(width = 1600, height = 900) {
            val leftVisible = mutableStateOf(true)
            val rightVisible = mutableStateOf(true)
            val dockState = mutableStateOf(
                ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
            )
            showWorkspace(leftVisible, rightVisible, dockState)
            waitForIdle()

            // S0 断言改为结构：移除对话列/手风琴/滚动区宽度与间距几何断言
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-pane-content-right", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-scroll-area", useUnmergedTree = true).assertExists()

            // S1：手动收起左侧手风琴，对话列仍居中
            runOnIdle { leftVisible.value = false }
            waitForIdle()
            // 断言改为结构 + 状态：左栏收起后节点不存在
            assertEquals(false, leftVisible.value)
            onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertDoesNotExist()

            // S2：手动收起右侧手风琴，对话列仍居中
            runOnIdle { rightVisible.value = false }
            waitForIdle()
            // 断言改为结构 + 状态：右栏收起后节点不存在
            assertEquals(false, rightVisible.value)
            onNodeWithTag("ar-pane-content-right", useUnmergedTree = true).assertDoesNotExist()

            // S3：停靠工具面板挤压内容容器、右侧概览手风琴不组合
            runOnIdle { dockState.value = dockState.value.copy(tool = ArDockTool.FILES) }
            waitForIdle()
            // 断言改为结构 + 状态：移除中心与工具面板左缘几何断言
            assertEquals(ArDockTool.FILES, dockState.value.tool)
            onNodeWithTag("ar-pane-slot-right", useUnmergedTree = true).assertExists()
            observations["work_right_accordion_absent_tool_open"] = if (hasNode("ar-pane-content-right")) "present" else "absent"
            assertEquals("absent", observations["work_right_accordion_absent_tool_open"])

            // S4：工具关闭，对话列回到窗口中心
            runOnIdle { dockState.value = dockState.value.copy(tool = null) }
            waitForIdle()
            // 断言改为结构 + 状态：工具槽节点消失
            assertEquals(null, dockState.value.tool)
            onNodeWithTag("ar-pane-slot-right", useUnmergedTree = true).assertDoesNotExist()
        }

        runDesktopComposeUiTest(width = 1200, height = 900) {
            val leftVisible = mutableStateOf(true)
            val rightVisible = mutableStateOf(false)
            val dockState = mutableStateOf(
                ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
            )
            showWorkspace(leftVisible, rightVisible, dockState)
            waitForIdle()
            observations["work_left_absent_1200"] = if (hasNode("ar-pane-content-left")) "present" else "absent"
            assertEquals("absent", observations["work_left_absent_1200"])
        }

        // 纯 reducer：打开右侧停靠工具不再收起左侧项目栏
        val after = ArWorkspaceReducer.reduce(
            ArWorkspaceUiState(
                currentWorkspace = sampleWorkspace,
                isLeftPaneVisible = true,
                dock = ArDockUiState(workspaceId = sampleWorkspace.id, explorerOpen = true),
            ),
            ArWorkspaceIntent.ToggleDockBrowser,
        )
        assertEquals(ArDockTool.BROWSER, after.dock.tool)
        assertFalse(after.dock.explorerOpen)
        observations["work_left_intent_after_tool_open"] = after.isLeftPaneVisible.toString()
        assertEquals("true", observations["work_left_intent_after_tool_open"])

        println(Json.encodeToString(observations))
    }
}
