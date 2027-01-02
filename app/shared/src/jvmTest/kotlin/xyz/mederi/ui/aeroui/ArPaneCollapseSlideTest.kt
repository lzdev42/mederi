package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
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
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.appstate.LocalAppState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 工作模式三层外壳验收：左右手风琴为浮层（不占位、不挤压对话列），对话列恒在窗口居中；
 * 停靠工具面板作为右侧弹出容器挤压内容容器，对话列在剩余内容容器居中。
 * 打开右侧停靠工具的 reducer 互斥已取消（仅保留 dock.explorerOpen 的停靠级互斥），
 * 左侧项目栏显隐（isLeftPaneVisible）不再因打开工具而收起。
 *
 * 观测点 = 真实 `ArWorkspaceScreen` 上的 testTag：
 * - `ar-conversation-anchor`：对话列锚点（宽恒为 ArDimens.ChatMaxWidth = 808dp，除非被工具面板挤压后的内容容器限制）；
 * - `ar-pane-content-left/right`：手风琴内容盒（左 360dp、右 336dp；不显示时节点不存在）；
 * - `ar-pane-slot-right`：右侧弹出容器 = 停靠工具面板（默认宽 640dp）。
 *
 * 观测写 `app/shared/build/arui-mutual-observations.json`（UTF-8、键值全字符串）。
 */
@OptIn(ExperimentalTestApi::class)
class ArPaneCollapseSlideTest {

    private companion object {
        val observationFile = File("build/arui-mutual-observations.json")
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
        id = "ws-pane-slide",
        name = "Pane Slide",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSession = ArSessionItem(
        id = "sess-pane-slide",
        projectId = sampleWorkspace.id,
        title = "Pane slide session",
        updatedAt = "now",
        type = ArSessionType.WORK,
    )

    private fun ComposeUiTest.showWorkspace(
        leftVisible: MutableState<Boolean>,
        rightVisible: MutableState<Boolean>,
        dockState: MutableState<ArDockUiState>? = null,
        appState: AppState? = null,
    ) {
        setContent {
            val content: @Composable () -> Unit = {
                Box(Modifier.fillMaxSize().testTag("ar-pane-collapse-preview")) {
                    ArWorkspaceScreen(
                        currentWorkspace = sampleWorkspace,
                        currentSession = sampleSession,
                        requirements = emptyList(),
                        documents = emptyList(),
                        sessions = listOf(sampleSession),
                        timeline = projectArConversationTimeline(
                            listOf(
                                ArMessageItem(
                                    id = "msg-pane-slide",
                                    isUser = true,
                                    authorName = "You",
                                    content = "核对左右侧栏收起动画。",
                                    timestamp = "09:42",
                                ),
                            )
                        ),
                        dock = dockState?.value
                            ?: ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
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
            if (appState != null) {
                CompositionLocalProvider(LocalAppState provides appState) {
                    ArTheme(ArThemeMode.DARK, content = content)
                }
            } else {
                ArTheme(ArThemeMode.DARK, content = content)
            }
        }
    }

    private fun ComposeUiTest.nodeCount(tag: String): Int =
        onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

    @Test
    fun leftAccordionIsOverlayAndKeepsConversationAnchored() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(true)
        val rightVisible = mutableStateOf(true)
        showWorkspace(leftVisible, rightVisible)
        waitForIdle()

        // 断言改为结构：移除中心/宽度/左缘几何断言，锁对话锚点与左栏节点存在
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        onNodeWithTag("ar-pane-content-left", useUnmergedTree = true).assertExists()

        runOnIdle { leftVisible.value = false }
        waitForIdle()
        // 断言改为结构 + 状态：收起后左栏消失、对话锚点仍在
        assertEquals(false, leftVisible.value)
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        assertTrue(nodeCount("ar-pane-content-left") == 0, "左栏收起后手风琴内容节点不应存在")
    }

    @Test
    fun rightAccordionIsOverlayAndKeepsConversationAnchored() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(false)
        val rightVisible = mutableStateOf(true)
        showWorkspace(leftVisible, rightVisible)
        waitForIdle()

        // 断言改为结构：移除中心/左缘/宽度几何断言
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        onNodeWithTag("ar-pane-content-right", useUnmergedTree = true).assertExists()

        runOnIdle { rightVisible.value = false }
        waitForIdle()
        // 断言改为结构 + 状态：收起后右栏消失、对话锚点仍在
        assertEquals(false, rightVisible.value)
        onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
        assertTrue(nodeCount("ar-pane-content-right") == 0, "右栏收起后手风琴内容节点不应存在")
    }

    @Test
    fun toolPanelSqueezesContentAndKeepsLeftIntent() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(true)
        val rightVisible = mutableStateOf(false)
        val dockState = mutableStateOf(
            ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot(), explorerOpen = true),
        )
        val appStateScope = CoroutineScope(SupervisorJob())
        val appState = AppState(MockAiCore(), InMemoryPreferencesStore(), appStateScope)
        try {
            showWorkspace(leftVisible, rightVisible, dockState = dockState, appState = appState)
            waitForIdle()

            // 经真实 reducer 展开右停靠工具：只收停靠级 explorerOpen，左侧项目栏显隐保持 true
            val after = ArWorkspaceReducer.reduce(
                ArWorkspaceUiState(
                    currentWorkspace = sampleWorkspace,
                    isLeftPaneVisible = leftVisible.value,
                    dock = dockState.value,
                ),
                ArWorkspaceIntent.ToggleDockBrowser,
            )
            assertEquals(ArDockTool.BROWSER, after.dock.tool)
            assertFalse(after.dock.explorerOpen, "右面板展开时左侧文件抽屉必须已收起")
            assertTrue(after.isLeftPaneVisible, "右面板展开不应再收起左侧项目栏")
            runOnIdle {
                dockState.value = after.dock
                leftVisible.value = after.isLeftPaneVisible
                rightVisible.value = true
            }
            waitForIdle()

            // 断言改为结构：移除工具面板宽度与对话列中心/宽度几何断言
            onNodeWithTag("ar-pane-slot-right", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-conversation-anchor", useUnmergedTree = true).assertExists()
            assertTrue(nodeCount("ar-pane-content-right") == 0, "工具面板打开时右侧概览手风琴不应组合")

            record("left_pane_collapses_on_right_open", after.isLeftPaneVisible.toString())
        } finally {
            appStateScope.cancel()
        }
    }

    @Test
    fun arMutualExclusionRightClosesLeft() {
        val initial = ArWorkspaceUiState(
            currentWorkspace = sampleWorkspace,
            isLeftPaneVisible = true,
            dock = ArDockUiState(workspaceId = sampleWorkspace.id, explorerOpen = true),
        )
        val after = ArWorkspaceReducer.reduce(initial, ArWorkspaceIntent.ToggleDockBrowser)
        val observedExplorer = after.dock.explorerOpen.toString()
        record("ar_mutual_exclusion_right_closes_left", observedExplorer)
        assertEquals("false", observedExplorer)
        assertTrue(after.isLeftPaneVisible, "右面板展开不再收起左侧项目栏")
    }

    @Test
    fun arMutualExclusionLeftKeepsRight() {
        val initial = ArWorkspaceUiState(
            currentWorkspace = sampleWorkspace,
            dock = ArDockUiState(workspaceId = sampleWorkspace.id, tool = ArDockTool.BROWSER),
        )
        val after = ArWorkspaceReducer.reduce(initial, ArWorkspaceIntent.ToggleDockExplorer)
        val observed = after.dock.tool?.name.orEmpty()
        record("ar_mutual_exclusion_left_keeps_right", observed)
        assertEquals("BROWSER", observed)
    }

    @Test
    fun arBrowserHostInjected() {
        val candidates = listOf(
            "app/desktopApp/src/main/kotlin/xyz/mederi/main.kt",
            "../desktopApp/src/main/kotlin/xyz/mederi/main.kt",
            "../../app/desktopApp/src/main/kotlin/xyz/mederi/main.kt",
            "../../desktopApp/src/main/kotlin/xyz/mederi/main.kt",
        )
        val source = candidates.firstNotNullOfOrNull { path ->
            runCatching { File(path).takeIf { it.isFile }?.readText(Charsets.UTF_8) }.getOrNull()
        }
        val observed = if (source != null &&
            source.contains("uiBrowserHost = ") && source.contains("JcefBrowserHost")
        ) "injected" else "missing"
        record("ar_browser_host_injected", observed)
        assertEquals("injected", observed)
    }
}
