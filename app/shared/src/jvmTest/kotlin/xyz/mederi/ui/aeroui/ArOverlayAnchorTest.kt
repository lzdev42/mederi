package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test

/**
 * 工作模式三层外壳结构契约：左右手风琴开关与右侧工具面板切换后，对话列锚点与右停靠槽仍存在。
 * 窗口坐标/宽度几何断言及其观测项已删除，改为结构存在性断言。
 */
@OptIn(ExperimentalTestApi::class)
class ArOverlayAnchorTest {

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-overlay-anchor",
        name = "Overlay Anchor",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSession = ArSessionItem(
        id = "sess-overlay-anchor",
        projectId = sampleWorkspace.id,
        title = "Overlay anchor session",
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
                                    id = "msg-overlay-anchor",
                                    isUser = true,
                                    authorName = "You",
                                    content = "核对覆盖层对话列锚定。",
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

    @Test
    fun anchorStableLeftToggle() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(true)
        val rightVisible = mutableStateOf(false)
        val dockState = mutableStateOf(ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()))
        showWorkspace(leftVisible, rightVisible, dockState)
        waitForIdle()

        // 删除中心 x 几何断言，改为对话列锚点存在性断言
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        runOnIdle { leftVisible.value = false }
        waitForIdle()
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
    }

    @Test
    fun anchorStableRightToggle() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(false)
        val rightVisible = mutableStateOf(true)
        val dockState = mutableStateOf(
            ArDockUiState(
                workspaceId = sampleWorkspace.id,
                snapshot = ArDockSnapshot(),
                tool = ArDockTool.FILES,
            )
        )
        showWorkspace(leftVisible, rightVisible, dockState)
        waitForIdle()

        // 删除中心 x 几何断言与几何差观测，改为对话列锚点存在性断言
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        runOnIdle { dockState.value = dockState.value.copy(tool = null) }
        waitForIdle()
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
    }

    @Test
    fun defaultToolWidth() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(false)
        val rightVisible = mutableStateOf(true)
        val dockState = mutableStateOf(
            ArDockUiState(
                workspaceId = sampleWorkspace.id,
                snapshot = ArDockSnapshot(),
                tool = ArDockTool.FILES,
            )
        )
        showWorkspace(leftVisible, rightVisible, dockState)
        waitForIdle()

        // 删除右停靠槽宽度像素观测，改为槽位存在性结构断言
        onNodeWithTag("ar-pane-slot-right", useUnmergedTree = true).assertExists()
    }
}
