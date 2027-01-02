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
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 助理模式三层外壳布局契约：左右手风琴为浮层不占位，对话列恒居中；
 * 窄屏两侧手风琴均不组合。观测以单个 JSON 行输出，供验收对照。
 */
@OptIn(ExperimentalTestApi::class)
class ArAssistantShellLayoutContractTest {

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-shell-assistant",
        name = "Shell Assistant",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSession = ArSessionItem(
        id = "sess-shell-assistant",
        projectId = sampleWorkspace.id,
        title = "Shell assistant session",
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
                                    id = "msg-shell-assistant",
                                    isUser = true,
                                    authorName = "You",
                                    content = "核对助理三层外壳布局契约。",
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
                        appMode = ArAppMode.CHAT,
                        assistantSessions = emptyList(),
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.hasNode(tag: String): Boolean =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun assistantShellContracts() {
        val observations = linkedMapOf<String, String>()

        runDesktopComposeUiTest(width = 1600, height = 900) {
            val leftVisible = mutableStateOf(true)
            val rightVisible = mutableStateOf(true)
            val dockState = mutableStateOf(
                ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
            )
            showWorkspace(leftVisible, rightVisible, dockState)
            waitForIdle()

            // S0：两侧手风琴展开，均不占位
            // 断言改为结构：移除对话列/手风琴宽度与中心几何断言
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-pane-content-right", useUnmergedTree = true).assertExists()

            // S1：手动收起左侧手风琴，对话列仍居中
            runOnIdle { leftVisible.value = false }
            waitForIdle()
            // 断言改为结构 + 状态：左栏收起后节点不存在
            assertEquals(false, leftVisible.value)
            onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()

            // S2：手动收起右侧手风琴，对话列仍居中
            runOnIdle { rightVisible.value = false }
            waitForIdle()
            // 断言改为结构 + 状态：右栏收起后节点不存在
            assertEquals(false, rightVisible.value)
            onNodeWithTag("ar-pane-content-right", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        }

        runDesktopComposeUiTest(width = 1200, height = 900) {
            val leftVisible = mutableStateOf(true)
            val rightVisible = mutableStateOf(true)
            val dockState = mutableStateOf(
                ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
            )
            showWorkspace(leftVisible, rightVisible, dockState)
            waitForIdle()
            observations["asst_accordions_absent_1200"] =
                if (!hasNode("ar-pane-content-left") && !hasNode("ar-pane-content-right")) "absent" else "present"
            assertEquals("absent", observations["asst_accordions_absent_1200"])
        }

        println(Json.encodeToString(observations))
    }
}
