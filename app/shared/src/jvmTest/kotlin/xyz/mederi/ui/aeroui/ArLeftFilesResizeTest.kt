package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import javax.imageio.ImageIO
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

    private fun ComposeUiTest.screenshotPng(tag: String) {
        val dir = File("build/reports/ar-left-files-resize").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag(tag).captureToImage().toAwtImage(),
            "png",
            File(dir, "$tag.png"),
        )
    }

    /**
     * START 侧手柄水平拖动并返回拖后手柄右缘（供内容右缘/遮罩点击点定位）。
     * deltaX > 0 变宽、< 0 收窄；手柄定位用 contentDescription + useUnmergedTree。
     * 真实 swipe 有效增量小于像素位移（ST2 实测 110px → ~31px），阈值 >20px。
     */
    private fun ComposeUiTest.dragStartHandle(deltaX: Float): Float {
        val handleBefore = onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true)
            .performTouchInput { swipe(center, center + Offset(deltaX, 0f)) }
        waitForIdle()
        val handleAfter = onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        println("AR_LEFT_FILES_RESIZE: deltaX=$deltaX handleRight ${handleBefore.right} → ${handleAfter.right}")
        return handleAfter.right
    }

    private fun ComposeUiTest.dragStartHandleWider(): Float {
        val handleBefore = onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.right
        val handleAfter = dragStartHandle(160f)
        assertTrue(
            handleAfter > handleBefore + 20f,
            "START 手柄向右拖应变宽：手柄右缘 $handleBefore → $handleAfter",
        )
        return handleAfter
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
                                reducedMotion = true,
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
                                skillsRoot = "~/.mederi/skills",
                                rawMessages = emptyList(),
                                expandedRawSeqs = emptySet(),
                                appMode = ArAppMode.AGENT,
                                assistantSessions = emptyList(),
                            )
                        }
                    }
                }
                // 文件边栏在场：根目录文件行（基名文本全局唯一）可见
                onNodeWithText("LeftFilesSt2.kt").assertIsDisplayed()
                val contentBefore = onNodeWithText("LeftFilesSt2.kt")
                    .fetchSemanticsNode().boundsInRoot
                dragStartHandleWider()
                val contentAfter = onNodeWithText("LeftFilesSt2.kt")
                    .fetchSemanticsNode().boundsInRoot
                assertTrue(
                    contentAfter.right > contentBefore.right + 20f,
                    "停靠文件边栏变宽后文件行右缘应增大 >20px：${contentBefore.right} → ${contentAfter.right}",
                )
                runCatching { screenshotPng("ar-left-files-docked-preview") }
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
                                reducedMotion = true,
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
                                skillsRoot = "~/.mederi/skills",
                                rawMessages = emptyList(),
                                expandedRawSeqs = emptySet(),
                                appMode = ArAppMode.AGENT,
                                assistantSessions = emptyList(),
                            )
                        }
                    }
                }
                // 紧凑文件抽屉在场：根目录文件行可见（容器渲染）
                onNodeWithText("LeftFilesSt2.kt").assertIsDisplayed()
                val handleAtMax = onNodeWithContentDescription("调整右侧面板宽度", useUnmergedTree = true)
                    .fetchSemanticsNode().boundsInRoot.right
                val contentAtMax = onNodeWithText("LeftFilesSt2.kt")
                    .fetchSemanticsNode().boundsInRoot
                // 当前 ArDimens.ProjectPaneWidth=400dp 大于紧凑上限 351dp（390×90%），首帧即钳在上限、
                // 向右拖无余量（ST2 时默认宽 280dp 才有 71dp 余量）。先拖左收窄再拖右变宽：
                // 收窄断言证明容器宽仍由手势托管，变宽断言沿用原验证意图，文件行右缘同步验证共享宽。
                val handleNarrowed = dragStartHandle(-160f)
                assertTrue(
                    handleNarrowed < handleAtMax - 20f,
                    "紧凑抽屉在 90% 上限时向左拖应收窄：手柄右缘 $handleAtMax → $handleNarrowed",
                )
                val contentNarrowed = onNodeWithText("LeftFilesSt2.kt")
                    .fetchSemanticsNode().boundsInRoot
                assertTrue(
                    contentNarrowed.right < contentAtMax.right - 20f,
                    "紧凑抽屉收窄后文件行右缘应减小 >20px：${contentAtMax.right} → ${contentNarrowed.right}",
                )
                val handleRightAfter = dragStartHandle(160f)
                assertTrue(
                    handleRightAfter > handleNarrowed + 20f,
                    "START 手柄向右拖应变宽：手柄右缘 $handleNarrowed → $handleRightAfter",
                )
                val contentAfter = onNodeWithText("LeftFilesSt2.kt")
                    .fetchSemanticsNode().boundsInRoot
                assertTrue(
                    contentAfter.right > contentNarrowed.right + 20f,
                    "紧凑文件抽屉变宽后文件行右缘应增大 >20px：${contentNarrowed.right} → ${contentAfter.right}",
                )
                // 点抽屉外遮罩区（手柄右缘 = 抽屉右界，+30px 落在遮罩上）：容器 scrim onClose → ToggleDockExplorer
                receivedIntents.clear()
                onNodeWithTag("ar-left-files-compact-preview")
                    .performTouchInput { click(Offset(handleRightAfter + 30f, 400f)) }
                waitForIdle()
                assertTrue(
                    receivedIntents.any { it == ArWorkspaceIntent.ToggleDockExplorer },
                    "点遮罩应收到 ToggleDockExplorer，实际收到：$receivedIntents",
                )
                runCatching { screenshotPng("ar-left-files-compact-preview") }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
