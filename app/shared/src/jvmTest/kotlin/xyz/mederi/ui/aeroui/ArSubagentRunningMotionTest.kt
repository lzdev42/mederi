package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.components.ArAgentStatusIndicator
import xyz.mederi.ui.aeroui.components.ArSubagentDispatchCard
import xyz.mederi.ui.aeroui.interaction.ArConversationRun
import xyz.mederi.ui.aeroui.interaction.ArInteractionUiState
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArConversationArea
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ArUI 子代理运行态动效验收：
 * - 派发通知卡（[ArSubagentDispatchCard]）在卡内子代理仍 RUNNING 时沿轮廓转光，全部结束即停；
 * - 概览子代理状态点（[ArAgentStatusIndicator]）运行中单色 alpha 呼吸，终态静态；
 * - 减弱动效（reducedMotion）时两者均静态。
 *
 * 观测方式：冻结测试时钟，取相隔 600ms 的两帧截图逐像素比较——有动画则像素变化 > 0，
 * 静态则两帧完全一致（= 0）。
 */
@OptIn(ExperimentalTestApi::class)
class ArSubagentRunningMotionTest {

    private fun differingPixelCount(a: ImageBitmap, b: ImageBitmap): Int {
        val pa = a.toPixelMap()
        val pb = b.toPixelMap()
        val w = minOf(pa.width, pb.width)
        val h = minOf(pa.height, pb.height)
        var count = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (pa[x, y] != pb[x, y]) count++
            }
        }
        return count
    }

    private fun uiVerifyDir(): File {
        val dir = if (File("settings.gradle.kts").exists()) {
            File("build/outputs/ui-verify")
        } else {
            File("../../build/outputs/ui-verify")
        }
        dir.mkdirs()
        return dir
    }

    /** 渲染派发卡两帧，返回像素差异数；并把第二帧落盘为复核截图。 */
    private fun captureDispatchCardDiff(
        runningAgentIds: Set<String>,
        reducedMotion: Boolean,
        shotName: String,
    ): Int {
        var diff = -1
        runDesktopComposeUiTest(width = 420, height = 170) {
            mainClock.autoAdvance = false
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase)
                            .testTag("dispatch-beam-root")
                            .padding(24.dp)
                    ) {
                        ArSubagentDispatchCard(
                            agents = listOf(ArAgentDispatchItem("a1", "任务甲", "EXECUTOR")),
                            runningAgentIds = runningAgentIds,
                            reducedMotion = reducedMotion,
                        )
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            val first = onNodeWithTag("dispatch-beam-root").captureToImage()
            mainClock.advanceTimeBy(600L)
            mainClock.advanceTimeByFrame()
            val second = onNodeWithTag("dispatch-beam-root").captureToImage()
            diff = differingPixelCount(first, second)
            ImageIO.write(second.toAwtImage(), "png", File(uiVerifyDir(), shotName))
        }
        return diff
    }

    /** 渲染一个子代理状态点两帧，返回像素差异数。 */
    private fun captureAgentDotDiff(
        status: ArAgentStatus,
        reducedMotion: Boolean,
        shotName: String?,
    ): Int {
        var diff = -1
        runDesktopComposeUiTest(width = 120, height = 120) {
            mainClock.autoAdvance = false
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase)
                            .testTag("agent-dot-root"),
                        contentAlignment = Alignment.Center,
                    ) {
                        ArAgentStatusIndicator(status = status, size = 24.dp, reducedMotion = reducedMotion)
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            val first = onNodeWithTag("agent-dot-root").captureToImage()
            mainClock.advanceTimeBy(600L)
            mainClock.advanceTimeByFrame()
            val second = onNodeWithTag("agent-dot-root").captureToImage()
            diff = differingPixelCount(first, second)
            if (shotName != null) {
                ImageIO.write(second.toAwtImage(), "png", File(uiVerifyDir(), shotName))
            }
        }
        return diff
    }

    @Test
    fun dispatchCardBeamRotatesOnlyWhileDispatchedAgentRunning() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val running = captureDispatchCardDiff(
                runningAgentIds = setOf("a1"),
                reducedMotion = false,
                shotName = "arui-subagent-dispatch-beam-420x170-dark-running.png",
            )
            val idle = captureDispatchCardDiff(
                runningAgentIds = emptySet(),
                reducedMotion = false,
                shotName = "arui-subagent-dispatch-beam-420x170-dark-idle.png",
            )
            val reduced = captureDispatchCardDiff(
                runningAgentIds = setOf("a1"),
                reducedMotion = true,
                shotName = "arui-subagent-dispatch-beam-420x170-dark-reduced.png",
            )
            println("SUBAGENT_BEAM_PIXELS running=$running idle=$idle reduced=$reduced")
            assertTrue(running > 0, "运行中子代理的派发卡应显示轮廓转光（两帧像素应有差异），实际 $running")
            assertEquals(0, idle, "全部子代理结束时派发卡应静止（两帧像素一致），实际 $idle")
            assertEquals(0, reduced, "减弱动效时派发卡应静止（静态强调边框），实际 $reduced")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 派发卡轮廓转光的数据源取证：runningAgentIds 为空时两帧逐像素一致。 */
    @Test
    fun beam_idle_pixels() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val idle = captureDispatchCardDiff(
                runningAgentIds = emptySet(),
                reducedMotion = false,
                shotName = "arui-subagent-dispatch-beam-idle-pixels-420x170.png",
            )
            println("beam_idle_pixels=$idle")
            assertEquals(0, idle, "runningAgentIds 为空时派发卡应静止，实际 $idle")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 派发卡轮廓转光的数据源取证：runningAgentIds 命中卡内 agentId 时两帧有明显像素差异。 */
    @Test
    fun beam_running_pixels() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val running = captureDispatchCardDiff(
                runningAgentIds = setOf("a1"),
                reducedMotion = false,
                shotName = "arui-subagent-dispatch-beam-running-pixels-420x170.png",
            )
            println("beam_running_pixels=$running")
            assertTrue(running >= 100, "运行中 agent 的派发卡应有明显轮廓转光，实际 $running")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun overviewAgentDotBreathesOnlyWhileRunning() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val running = captureAgentDotDiff(
                status = ArAgentStatus.RUNNING,
                reducedMotion = false,
                shotName = "arui-overview-agent-dot-120x120-dark-running.png",
            )
            val success = captureAgentDotDiff(
                status = ArAgentStatus.SUCCESS,
                reducedMotion = false,
                shotName = "arui-overview-agent-dot-120x120-dark-success.png",
            )
            val cancelled = captureAgentDotDiff(
                status = ArAgentStatus.CANCELLED,
                reducedMotion = false,
                shotName = null,
            )
            val reduced = captureAgentDotDiff(
                status = ArAgentStatus.RUNNING,
                reducedMotion = true,
                shotName = null,
            )
            println("AGENT_DOT_PIXELS running=$running success=$success cancelled=$cancelled reduced=$reduced")
            assertTrue(running > 0, "概览运行中子代理状态点应呼吸（两帧像素应有差异），实际 $running")
            assertEquals(0, success, "成功终态状态点应静态（两帧像素一致），实际 $success")
            assertEquals(0, cancelled, "取消终态状态点应静态（两帧像素一致），实际 $cancelled")
            assertEquals(0, reduced, "减弱动效时运行中状态点应静态，实际 $reduced")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 真实对话区内派发卡的复核截图（移动竖屏 + 桌面展开两档视口，深色主题，运行态）。 */
    private fun captureConversationShot(fileName: String, width: Int, height: Int) {
        runDesktopComposeUiTest(width = width, height = height) {
            mainClock.autoAdvance = false
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(LocalArColors.current.bgBase)
                            .testTag("conv-beam-root"),
                    ) {
                        ArConversationArea(
                            workspace = ArWorkspaceItem(
                                id = "ws-1",
                                name = "Mederi Platform",
                                path = "~/Projects/mederi",
                                branch = "main",
                                sandboxMode = "controlled",
                                planApprovalMode = "auto",
                                apiKey = "default",
                                model = "nex-n2.6",
                                reasoning = "HIGH",
                            ),
                            session = ArSessionItem(
                                id = "s1",
                                projectId = "ws-1",
                                title = "子代理运行态复核",
                                updatedAt = "刚刚",
                                isRunning = true,
                                type = ArSessionType.WORK,
                            ),
                            timeline = listOf(
                                ArTimelineItem.Message(
                                    ArMessageItem(
                                        id = "u1",
                                        isUser = true,
                                        authorName = "你",
                                        content = "并行调研这两个模块",
                                    ),
                                ),
                                ArTimelineItem.Message(
                                    ArMessageItem(
                                        id = "d1",
                                        isUser = false,
                                        authorName = "Mederi",
                                        content = "",
                                        turnId = "turn-1",
                                        subagentEvent = ArSubagentEvent.Dispatched(
                                            listOf(
                                                ArAgentDispatchItem("a1", "事件映射分析", "RESEARCHER"),
                                                ArAgentDispatchItem("a2", "测试环境检查", "EXECUTOR"),
                                            ),
                                        ),
                                    ),
                                ),
                            ),
                            interactions = ArInteractionUiState(),
                            run = ArConversationRun(),
                            onInteraction = {},
                            currentBranch = "main",
                            currentSandbox = "controlled",
                            currentPlanApproval = "manual",
                            currentModel = "nex-n2.6",
                            currentReasoning = "HIGH",
                            onSendMessage = {},
                            onWorkspaceChipClick = {},
                            onSelectBranch = {},
                            onSelectSandbox = {},
                            onSelectApproval = {},
                            onConfirmModelReasoning = { _, _ -> },
                            reducedMotion = false,
                            runningAgentIds = setOf("a1"),
                        )
                    }
                }
            }
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeByFrame()
            mainClock.advanceTimeBy(600L)
            mainClock.advanceTimeByFrame()
            ImageIO.write(
                onNodeWithTag("conv-beam-root").captureToImage().toAwtImage(),
                "png",
                File(uiVerifyDir(), fileName),
            )
        }
    }

}
