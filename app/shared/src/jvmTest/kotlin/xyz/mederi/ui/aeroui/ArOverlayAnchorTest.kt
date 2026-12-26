package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.DpRect
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 工作模式让位布局锚定验收：左右停靠面板占位，对话层在剩余空间居中，
 * `ar-conversation-anchor` 的中心 x = (窗口宽 - 左槽宽 - 右槽宽) / 2；右面板默认宽 640dp。
 *
 * 观测写 `app/shared/build/arui-layout-observations.json`（UTF-8、键值全字符串）：
 * anchor_stable_left_toggle / anchor_stable_right_toggle / default_tool_width。
 */
@OptIn(ExperimentalTestApi::class)
class ArOverlayAnchorTest {

    private companion object {
        val observationFile = File("build/arui-layout-observations.json")
        val json = Json { ignoreUnknownKeys = true }

        fun record(key: String, observed: String) {
            val existing = if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull() ?: emptyMap()
            } else emptyMap()
            val payload = buildJsonObject {
                existing.forEach { (name, value) -> put(name, value) }
                put(key, observed)
            }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }
    }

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
                        // 减动效：槽宽走 snap，开合即刻收敛，避免测到动画中途帧
                        reducedMotion = true,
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

    /** 对话列锚点的中心 x（dp，density=1 时即 px）。 */
    private fun ComposeUiTest.anchorCenterX(): Float =
        bounds("ar-conversation-anchor").let { ((it.left + it.right) / 2f).value }

    private fun ComposeUiTest.bounds(tag: String): DpRect =
        onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private val DpRect.widthValue: Float get() = (right - left).value

    @Test
    fun anchorStableLeftToggle() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(true)
        val rightVisible = mutableStateOf(false)
        val dockState = mutableStateOf(ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()))
        showWorkspace(leftVisible, rightVisible, dockState)
        waitForIdle()

        val openCenter = anchorCenterX()
        assertEquals(1000f, openCenter, 0.5f, "左栏 400dp 展开时对话列中心应为 400 + (1600-400)/2 = 1000dp")
        runOnIdle { leftVisible.value = false }
        waitForIdle()
        val closedCenter = anchorCenterX()
        assertEquals(800f, closedCenter, 0.5f, "全关时对话列中心应为窗口中心 800dp")
        val delta = abs(openCenter - closedCenter).roundToInt()
        record("anchor_stable_left_toggle", delta.toString())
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

        val openCenter = anchorCenterX()
        assertEquals(480f, openCenter, 0.5f, "右工具面板 640dp 展开时对话列中心应为 (1600-640)/2 = 480dp")
        runOnIdle { dockState.value = dockState.value.copy(tool = null) }
        waitForIdle()
        val closedCenter = anchorCenterX()
        assertEquals(600f, closedCenter, 0.5f, "右工具收起但概览 400dp 仍在时对话列中心应为 600dp")
        val delta = abs(openCenter - closedCenter).roundToInt()
        record("anchor_stable_right_toggle", delta.toString())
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

        val width = bounds("ar-pane-slot-right").widthValue.roundToInt()
        record("default_tool_width", width.toString())
    }
}
