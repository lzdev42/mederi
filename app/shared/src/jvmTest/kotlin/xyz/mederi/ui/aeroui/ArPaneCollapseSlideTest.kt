package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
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
import javax.imageio.ImageIO
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 左右侧栏收起动画与让位验收：工作模式左右停靠面板占位、槽宽动画收缩，中间对话层占剩余空间并居中；
 * 右面板展开经真实 reducer 同步收起左侧项目栏（isLeftPaneVisible），面板内容按满宽测量、贴保留边滑出，
 * 绝不被收缩约束压到槽宽（那会在动画中反复重排：文本折行、卡片挤压变形）。
 *
 * 观测点 = 真实 `ArWorkspaceScreen` 上的两个 testTag：
 * - `ar-pane-slot-left/right`：外层槽（宽随 spring 动画收缩）；
 * - `ar-pane-content-left/right`：固定满宽的内容盒（期待的宽度恒为 400dp）。
 *
 * 断言（动画中途取样，mainClock 手动推进）：
 * 1. 左栏：内容宽恒 400，右缘贴槽右缘，左缘较静止态更靠左（向左滑出）；
 * 2. 右栏：内容宽恒 400，左缘贴槽左缘，左缘较静止态更靠右（向右滑出）。
 * 旧实现（内容 fillMaxSize 跟随槽宽）在第一次取样时内容宽已 < 400 → 本用例失败。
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
        reducedMotion: Boolean = false,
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
                        // 默认关闭减动效：走真实 spring 收起动画
                        reducedMotion = reducedMotion,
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

    /** 布局边界（不受父裁切影响）：收起动画中内容溢出的部分也必须计入宽度。 */
    private fun ComposeUiTest.bounds(tag: String): DpRect =
        onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private val DpRect.widthValue: Float get() = (right - left).value

    /** 对话列锚点的中心 x（= 剩余空间内对话列中心）。 */
    private fun ComposeUiTest.anchorCenterX(): Float =
        bounds("ar-conversation-anchor").let { ((it.left + it.right) / 2f).value }

    /** 截图归档（报告证据）：整屏工作台当前帧。 */
    private fun ComposeUiTest.screenshot(name: String) {
        val dir = File("build/reports/ar-pane-collapse").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag("ar-pane-collapse-preview").captureToImage().toAwtImage(),
            "png",
            File(dir, "$name.png"),
        )
    }

    @Test
    fun leftPaneCollapseSlidesLeftWithoutSqueezingContent() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val leftVisible = mutableStateOf(true)
        val rightVisible = mutableStateOf(false)
        mainClock.autoAdvance = false
        showWorkspace(leftVisible, rightVisible)
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()

        val restSlot = bounds("ar-pane-slot-left")
        val restContent = bounds("ar-pane-content-left")
        // runDesktopComposeUiTest 默认 density=1：400dp 项目面板 = 400px
        assertEquals(400f, restSlot.widthValue, 0.5f, "静止态槽宽应为 400px，实际 ${restSlot.widthValue}")
        assertEquals(400f, restContent.widthValue, 0.5f, "静止态内容宽应为 400px，实际 ${restContent.widthValue}")
        runCatching { screenshot("left-open") }

        runOnIdle { leftVisible.value = false }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(64)

        val midSlot = bounds("ar-pane-slot-left")
        val midContent = bounds("ar-pane-content-left")
        println(
            "AR_PANE_COLLAPSE_LEFT: slot ${restSlot.widthValue} → ${midSlot.widthValue}, " +
                "content ${restContent.widthValue} → ${midContent.widthValue}, " +
                "contentLeft ${restContent.left.value} → ${midContent.left.value}"
        )
        assertTrue(midSlot.widthValue in 1f..399f, "取样帧槽宽应在动画途中（0<w<400），实际 ${midSlot.widthValue}")
        assertEquals(400f, midContent.widthValue, 0.5f, "动画中途内容仍应按满宽测量（不压缩），实际 ${midContent.widthValue}")
        assertEquals(midSlot.right.value, midContent.right.value, 0.5f, "左栏内容右缘应贴槽右缘滑出（向左移）")
        assertTrue(
            midContent.left.value < restContent.left.value - 1f,
            "左栏内容应向左移：${restContent.left.value} → ${midContent.left.value}",
        )

        runCatching { screenshot("left-mid-animation") }
        mainClock.advanceTimeBy(64)
        assertEquals(400f, bounds("ar-pane-content-left").widthValue, 0.5f, "后段帧内容宽仍应恒为满宽")
    }

    @Test
    fun rightPaneCollapseSlidesRightWithoutSqueezingContent() = runDesktopComposeUiTest(width = 1280, height = 800) {
        val leftVisible = mutableStateOf(false)
        val rightVisible = mutableStateOf(true)
        mainClock.autoAdvance = false
        showWorkspace(leftVisible, rightVisible)
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()

        val restSlot = bounds("ar-pane-slot-right")
        val restContent = bounds("ar-pane-content-right")
        assertEquals(400f, restSlot.widthValue, 0.5f, "静止态槽宽应为 400px，实际 ${restSlot.widthValue}")
        assertEquals(400f, restContent.widthValue, 0.5f, "静止态内容宽应为 400px，实际 ${restContent.widthValue}")
        runCatching { screenshot("right-open") }

        runOnIdle { rightVisible.value = false }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeBy(64)

        val midSlot = bounds("ar-pane-slot-right")
        val midContent = bounds("ar-pane-content-right")
        println(
            "AR_PANE_COLLAPSE_RIGHT: slot ${restSlot.widthValue} → ${midSlot.widthValue}, " +
                "content ${restContent.widthValue} → ${midContent.widthValue}, " +
                "contentLeft ${restContent.left.value} → ${midContent.left.value}"
        )
        assertTrue(midSlot.widthValue in 1f..399f, "取样帧槽宽应在动画途中（0<w<400），实际 ${midSlot.widthValue}")
        assertEquals(400f, midContent.widthValue, 0.5f, "动画中途内容仍应按满宽测量（不压缩），实际 ${midContent.widthValue}")
        assertEquals(midSlot.left.value, midContent.left.value, 0.5f, "右栏内容左缘应贴槽左缘滑出（向右移）")
        assertTrue(
            midContent.left.value > restContent.left.value + 1f,
            "右栏内容应向右移：${restContent.left.value} → ${midContent.left.value}",
        )

        runCatching { screenshot("right-mid-animation") }
        mainClock.advanceTimeBy(64)
        assertEquals(400f, bounds("ar-pane-content-right").widthValue, 0.5f, "后段帧内容宽仍应恒为满宽")
    }

    @Test
    fun conversationAnchorYieldsToRightPaneWhenMutualExclusionActive() = runDesktopComposeUiTest(width = 1600, height = 900) {
        val leftVisible = mutableStateOf(false)
        val rightVisible = mutableStateOf(false)
        val dockState = mutableStateOf(
            ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
        )
        val appStateScope = CoroutineScope(SupervisorJob())
        val appState = AppState(MockAiCore(), InMemoryPreferencesStore(), appStateScope)
        try {
            showWorkspace(leftVisible, rightVisible, reducedMotion = true, dockState = dockState, appState = appState)
            waitForIdle()

            // 全关：对话列中心 = 窗口中心 800dp
            assertEquals(800f, anchorCenterX(), 0.5f, "全关时对话列中心应为窗口中心 800dp")
            record("conversation_centered_all_closed", anchorCenterX().roundToInt().toString())

            // 先展开左项目栏，再经真实 reducer 展开右面板（ToggleDockBrowser）：
            // 单向互斥收起真实左侧显隐 isLeftPaneVisible（与 explorerOpen 非同一标志），对话列让位
            runOnIdle {
                leftVisible.value = true
                dockState.value = dockState.value.copy(explorerOpen = true)
            }
            waitForIdle()
            val rightOpen = ArWorkspaceReducer.reduce(
                ArWorkspaceUiState(
                    currentWorkspace = sampleWorkspace,
                    isLeftPaneVisible = leftVisible.value,
                    dock = dockState.value,
                ),
                ArWorkspaceIntent.ToggleDockBrowser,
            )
            assertEquals(ArDockTool.BROWSER, rightOpen.dock.tool)
            assertFalse(rightOpen.dock.explorerOpen, "右面板展开时左侧文件抽屉必须已收起")
            assertFalse(rightOpen.isLeftPaneVisible, "右面板展开时左侧项目栏真实显隐必须已收起")
            runOnIdle {
                dockState.value = rightOpen.dock
                leftVisible.value = rightOpen.isLeftPaneVisible
                rightVisible.value = true
            }
            waitForIdle()

            val rightSlot = bounds("ar-pane-slot-right")
            assertEquals(640f, rightSlot.widthValue, 0.5f, "右面板默认宽应为 640dp")
            assertTrue(
                onAllNodesWithTag("ar-pane-slot-left", useUnmergedTree = true).fetchSemanticsNodes().isEmpty(),
                "右面板展开后左侧项目栏槽应已收起",
            )
            assertEquals(960f, bounds("ar-conversation-anchor").widthValue, 0.5f, "对话层应为让位后的剩余宽度 960dp")
            val rightOpenCenter = anchorCenterX()
            val remainingSpaceCenter = rightSlot.left.value / 2f
            println(
                "AR_MUTUAL_ANCHOR: rightOpen anchorCenter=$rightOpenCenter, " +
                    "remainingSpaceCenter=$remainingSpaceCenter, rightSlotLeft=${rightSlot.left.value}"
            )
            // 让位布局：对话层中心 = 剩余空间中心 = (1600-640)/2 = 480dp
            assertEquals(480f, rightOpenCenter, 0.5f, "右开 640dp 左收后对话列中心应为 480dp")
            assertEquals(480f, remainingSpaceCenter, 0.5f, "剩余空间中心应为 480dp")
            record("conversation_recenters_left", rightOpenCenter.roundToInt().toString())

            // 右面板收起：对话列回到窗口中心；左侧不因关右而复活（单向互斥）
            val rightClosed = ArWorkspaceReducer.reduce(
                ArWorkspaceUiState(
                    currentWorkspace = sampleWorkspace,
                    isLeftPaneVisible = rightOpen.isLeftPaneVisible,
                    dock = rightOpen.dock,
                ),
                ArWorkspaceIntent.CloseDockTool,
            )
            assertFalse(rightClosed.isLeftPaneVisible, "关右面板不应自动复活左侧项目栏")
            assertFalse(rightClosed.dock.explorerOpen, "关右面板不应复活左侧文件抽屉")
            runOnIdle {
                dockState.value = rightClosed.dock
                leftVisible.value = rightClosed.isLeftPaneVisible
                rightVisible.value = false
            }
            waitForIdle()
            assertEquals(800f, anchorCenterX(), 0.5f, "右面板收起后对话层中心回到窗口中心 800dp")
            assertEquals(1600f, bounds("ar-conversation-anchor").widthValue, 0.5f, "全关时对话层占满窗宽 1600dp")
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
        val observedLeftPane = after.isLeftPaneVisible.toString()
        record("ar_mutual_exclusion_right_closes_left", observedExplorer)
        record("left_pane_collapses_on_right_open", observedLeftPane)
        assertEquals("false", observedExplorer)
        assertEquals("false", observedLeftPane)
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
