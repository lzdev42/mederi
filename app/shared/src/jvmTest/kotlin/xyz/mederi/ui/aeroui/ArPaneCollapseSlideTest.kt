package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.ui.aeroui.data.ArDockSnapshot
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.tools.ArDockUiState
import xyz.mederi.ui.aeroui.workspace.ArWorkspaceScreen
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 左右侧栏收起动画验收：槽宽动画负责给中间对话区让位，面板内容按满宽测量、贴保留边滑出，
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
    ) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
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
                        dock = ArDockUiState(workspaceId = sampleWorkspace.id, snapshot = ArDockSnapshot()),
                        // 关闭减动效：走真实 spring 收起动画
                        reducedMotion = false,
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
                        skillsRoot = "~/.mederi/skills",
                        rawMessages = emptyList(),
                        expandedRawSeqs = emptySet(),
                        appMode = ArAppMode.AGENT,
                        assistantSessions = emptyList(),
                    )
                }
            }
        }
    }

    /** 布局边界（不受父裁切影响）：收起动画中内容溢出的部分也必须计入宽度。 */
    private fun ComposeUiTest.bounds(tag: String): DpRect =
        onNodeWithTag(tag, useUnmergedTree = true).getUnclippedBoundsInRoot()

    private val DpRect.widthValue: Float get() = (right - left).value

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
}
