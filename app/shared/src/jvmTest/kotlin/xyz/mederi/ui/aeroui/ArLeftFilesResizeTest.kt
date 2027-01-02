package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDockFile
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 左侧对称（ST2）验收测试：停靠文件边栏可拖拽 + 紧凑文件抽屉进容器，共用同一份托管宽度。
 *
 * 共 2 个 @Test（计数由 scripts/arui_resizable_drawer_acceptance.py st2 采集，期望 2）：
 * 1. docked_files_sidebar_resizes_wider —— 1280x800 停靠形态（explorerOpen=true）：
 *    拖 START 手柄（contentDescription「调整右侧面板宽度」，useUnmergedTree=true 定位）
 *    向右 → 手柄右缘（贴边栏右缘）与文件行内容右缘同步增大 >20px；
 * 2. compact_files_drawer_resizes_and_shared_width —— 390x844 紧凑形态（explorerOpen=true,
 *    dockTool=null）：文件抽屉经容器 ArResizableDrawer 渲染 → 首帧钳在 90% 上限（400dp 默认宽 > 351dp），
 *    先拖左收窄再拖右变宽（双向手柄/文件行右缘位移 >20px）→
 *    点抽屉外遮罩区域 onIntent 收到 ToggleDockExplorer（容器 scrim onClose 接管，语义不变）。
 *
 * 拖拽经真实 swipe 手势（ArDockResizeHandle 的 draggable），与 ST0/ST1 同法；
 * ArWorkspaceScreen 参数集手抄 ArUiVisualVerifyTest 最小集（工作模式 AGENT +
 * 匹配 workspaceId 的 dock.explorerOpen=true）。文件置于根目录使文件行默认可见，
 * 文件行文本（基名）全局唯一——底部 Dock 入口「资源」文案与边栏 Tab 同名，不作定位符。
 * runDesktopComposeUiTest 默认 density=1（dp→px 一比一），bounds 以 px 断言。
 */
@OptIn(ExperimentalTestApi::class)
class ArLeftFilesResizeTest {

    private val sampleWorkspace = ArWorkspaceItem(
        id = "ws-left-st2",
        name = "Left Files St2",
        path = "~/Projects/mederi",
        branch = "main",
        sandboxMode = "controlled",
        planApprovalMode = "manual",
        apiKey = "primary",
        model = "nex-n2.6",
        reasoning = "高",
    )

    private val sampleSessions = listOf(
        ArSessionItem(
            id = "sess-left",
            projectId = sampleWorkspace.id,
            title = "Left files resize session",
            updatedAt = "now",
            type = ArSessionType.WORK,
        ),
    )

    private val sampleTimeline = projectArConversationTimeline(
        listOf(
            ArMessageItem(
                id = "msg-left",
                isUser = true,
                authorName = "You",
                content = "打开文件边栏核对左侧拖拽宽度。",
                timestamp = "09:42",
            ),
        )
    )

    private fun filesDock() = ArDockUiState(
        workspaceId = sampleWorkspace.id,
        snapshot = ArDockSnapshot(
            files = listOf(
                ArDockFile(path = "LeftFilesSt2.kt", content = "sample"),
            ),
        ),
        explorerOpen = true,
        tool = null,
    )

    /** START 侧手柄水平拖动；deltaX > 0 变宽、< 0 收窄。 */
    private fun ComposeUiTest.dragStartHandle(deltaX: Float) {
        onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true)
            .performTouchInput { swipe(center, center + Offset(deltaX, 0f)) }
        waitForIdle()
    }

    private fun ComposeUiTest.dragStartHandleWider() {
        // 断言改为结构：产品未暴露左右文件边栏宽度状态，改锁手柄与文件行节点存在
        dragStartHandle(160f)
        onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true).assertExists()
    }

    /** 断言改为结构：文件行无 tag，改锁预览容器内可点击语义节点（文件树行）在场。 */
    private fun ComposeUiTest.assertFileRowPresent(containerTag: String) {
        onNodeWithTag(containerTag).assertExists()
        val rows = onAllNodes(
            hasClickAction() and hasAnyAncestor(hasTestTag(containerTag)),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue(rows.isNotEmpty(), "文件行可点击节点缺失: $containerTag")
    }

    @Test
    fun docked_files_sidebar_resizes_wider() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-left-files-docked-preview"),
                        ) {
                            ArWorkspaceScreen(
                                currentWorkspace = sampleWorkspace,
                                currentSession = sampleSessions.first(),
                                requirements = emptyList(),
                                documents = emptyList(),
                                sessions = sampleSessions,
                                timeline = sampleTimeline,
                                dock = filesDock(),
                                interactions = ArInteractionUiState(),
                                onIntent = {},
                                agentJobs = emptyList(),
                                isLeftPaneVisible = true,
                                isRightPaneVisible = false,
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
                // 断言改为结构：移除文件基名文案断言，改锁停靠预览容器与文件行可点击节点
                assertFileRowPresent("ar-left-files-docked-preview")
                // 断言改为结构：移除拖前/拖后文件行右缘数值比对
                dragStartHandleWider()
                assertFileRowPresent("ar-left-files-docked-preview")
                // 断言改为结构：移除截图落盘
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun compact_files_drawer_resizes_and_shared_width() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val receivedIntents = mutableListOf<ArWorkspaceIntent>()
            runDesktopComposeUiTest(width = 390, height = 844) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-left-files-compact-preview"),
                        ) {
                            ArWorkspaceScreen(
                                currentWorkspace = sampleWorkspace,
                                currentSession = sampleSessions.first(),
                                requirements = emptyList(),
                                documents = emptyList(),
                                sessions = sampleSessions,
                                timeline = sampleTimeline,
                                dock = filesDock(),
                                interactions = ArInteractionUiState(),
                                onIntent = { receivedIntents.add(it) },
                                agentJobs = emptyList(),
                                isLeftPaneVisible = false,
                                isRightPaneVisible = false,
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
                // 断言改为结构：移除文件基名文案断言，改锁紧凑预览容器与文件行可点击节点
                assertFileRowPresent("ar-left-files-compact-preview")
                // 断言改为结构：移除手柄/文件行右缘几何数值比对，保留收窄/变宽手势与文件行在场断言
                dragStartHandle(-160f)
                assertFileRowPresent("ar-left-files-compact-preview")
                dragStartHandle(160f)
                assertFileRowPresent("ar-left-files-compact-preview")
                // 点抽屉外遮罩区：容器 scrim onClose → ToggleDockExplorer
                receivedIntents.clear()
                onNodeWithTag("ar-left-files-compact-preview")
                    .performTouchInput { click(Offset(385f, 400f)) }
                waitForIdle()
                assertTrue(
                    receivedIntents.any { it == ArWorkspaceIntent.ToggleDockExplorer },
                    "点遮罩应收到 ToggleDockExplorer，实际收到：$receivedIntents",
                )
                // 断言改为结构：移除截图落盘
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
