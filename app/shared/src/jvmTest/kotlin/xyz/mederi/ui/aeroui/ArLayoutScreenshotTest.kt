package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import xyz.mederi.core.contract.preferences.InMemoryPreferencesStore
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDockTool
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import xyz.mederi.ui.appstate.AppState
import xyz.mederi.ui.appstate.LocalAppState
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

/**
 * 工作模式覆盖层布局与浏览器 dock 的官方 CMP ui-test 视觉产物：
 * `runDesktopComposeUiTest` + `captureToImage()`（density=1，窗口 px 即逻辑 dp），
 * 确定性多轮时间线 + reducedMotion 保证稳定帧，PNG 落 `app/shared/build/outputs/ui-verify/`。
 *
 * jvmTest 无 JCEF 宿主，`UiBrowserHost` 为 null → 浏览器面板如实呈现不可用占位；
 * 桌面实机加载仍须人工验收。
 */
@OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)
class ArLayoutScreenshotTest {

    private companion object {
        const val DESKTOP_WIDTH = 1280
        const val DESKTOP_HEIGHT = 800
        const val MOBILE_WIDTH = 390
        const val MOBILE_HEIGHT = 844
        const val OUTPUT_DIR = "build/outputs/ui-verify"
    }

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-layout-screenshot",
        name = "Layout Screenshot",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSession = ArSessionItem(
        id = "sess-layout-screenshot",
        projectId = sampleWorkspace.id,
        title = "覆盖层布局与浏览器 dock",
        updatedAt = "10:24",
        type = ArSessionType.WORK,
    )

    /** 与 ArScrollAreaTest 同源的确定性多轮时间线，无 "Test" / "Lorem" 占位。 */
    private val sampleTimeline = projectArConversationTimeline(
        listOf(
            ArMessageItem(
                id = "msg-layout-1",
                isUser = true,
                authorName = "You",
                content = "请核对对话流的滚轮热区是否覆盖两侧留白。",
                timestamp = "10:20",
            ),
            ArMessageItem(
                id = "msg-layout-2",
                isUser = false,
                authorName = "Assistant",
                content = "滚动容器应占满中间层全宽，消息内容列仍保持居中与既有最大宽度。",
                timestamp = "10:20",
            ),
            ArMessageItem(
                id = "msg-layout-3",
                isUser = true,
                authorName = "You",
                content = "底部输入区与 dock 栏是否保持原列宽？",
                timestamp = "10:22",
            ),
            ArMessageItem(
                id = "msg-layout-4",
                isUser = false,
                authorName = "Assistant",
                content = "保持原列宽不变；只有消息滚动区与内容列解耦。",
                timestamp = "10:22",
            ),
            ArMessageItem(
                id = "msg-layout-5",
                isUser = true,
                authorName = "You",
                content = "确认最后一条消息仍在居中列内。",
                timestamp = "10:24",
            ),
        )
    )

    private fun ComposeUiTest.showWorkspace(
        leftVisible: Boolean,
        rightVisible: Boolean,
        dock: ArDockUiState,
        appState: AppState,
    ) {
        setContent {
            CompositionLocalProvider(LocalAppState provides appState) {
                ArTheme(ArThemeMode.DARK) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase),
                    ) {
                        ArWorkspaceScreen(
                            currentWorkspace = sampleWorkspace,
                            currentSession = sampleSession,
                            requirements = emptyList(),
                            documents = emptyList(),
                            sessions = listOf(sampleSession),
                            timeline = sampleTimeline,
                            dock = dock,
                            reducedMotion = true,
                            interactions = ArInteractionUiState(),
                            onIntent = {},
                            agentJobs = emptyList(),
                            isLeftPaneVisible = leftVisible,
                            isRightPaneVisible = rightVisible,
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
    }

    private fun ComposeUiTest.capture(name: String) {
        waitForIdle()
        val dir = File(OUTPUT_DIR).apply { mkdirs() }
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "PNG", File(dir, name))
    }

    /** 独立 appState：uiBrowserHost 恒 null（jvmTest 无 JCEF），如实走宿主不可用占位。 */
    private fun withAppState(block: (AppState) -> Unit) {
        val scope = CoroutineScope(SupervisorJob())
        val appState = AppState(MockAiCore(), InMemoryPreferencesStore(), scope)
        try {
            block(appState)
        } finally {
            appState.uiBrowserHost = null
            scope.cancel()
        }
    }

    @Test
    fun panelsClosedDesktop() = runDesktopComposeUiTest(width = DESKTOP_WIDTH, height = DESKTOP_HEIGHT) {
        withAppState { appState ->
            showWorkspace(
                leftVisible = false,
                rightVisible = false,
                dock = ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
                appState = appState,
            )
            capture("arui-panels-closed-1280x800-dark.png")
        }
    }

    @Test
    fun panelsOpenDesktop() = runDesktopComposeUiTest(width = DESKTOP_WIDTH, height = DESKTOP_HEIGHT) {
        withAppState { appState ->
            showWorkspace(
                leftVisible = true,
                rightVisible = true,
                dock = ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
                appState = appState,
            )
            capture("arui-panels-open-1280x800-dark.png")
        }
    }

    @Test
    fun browserPaneDesktop() = runDesktopComposeUiTest(width = DESKTOP_WIDTH, height = DESKTOP_HEIGHT) {
        withAppState { appState ->
            showWorkspace(
                leftVisible = false,
                rightVisible = true,
                dock = ArDockUiState(
                    workspaceId = sampleWorkspace.id,
                    snapshot = ArDockSnapshot(),
                    tool = ArDockTool.BROWSER,
                ),
                appState = appState,
            )
            capture("arui-browser-pane-1280x800-dark.png")
        }
    }

    @Test
    fun overlayDrawerMobile() = runDesktopComposeUiTest(width = MOBILE_WIDTH, height = MOBILE_HEIGHT) {
        withAppState { appState ->
            showWorkspace(
                leftVisible = false,
                rightVisible = true,
                dock = ArDockUiState(
                    workspaceId = sampleWorkspace.id,
                    snapshot = ArDockSnapshot(),
                    tool = ArDockTool.FILES,
                ),
                appState = appState,
            )
            capture("arui-overlay-drawer-390x844-dark.png")
        }
    }
}
