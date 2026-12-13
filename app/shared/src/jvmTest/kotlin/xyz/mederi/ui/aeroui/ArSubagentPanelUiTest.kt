package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.core.contract.models.SubagentState
import xyz.mederi.core.contract.models.SubagentBlock
import xyz.mederi.ui.aeroui.mvi.ArSubagentPanel
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.workspace.ArSubagentPanel
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class ArSubagentPanelUiTest {

    private fun subagent(
        status: String = "RUNNING",
        blocks: List<SubagentBlock> = listOf(
            SubagentBlock.Reasoning("先分析约束再执行"),
            SubagentBlock.Text("正文输出内容"),
        ),
    ) = SubagentState(
        agentId = "agent-st3",
        parentSessionId = "session-st3",
        role = "EXECUTOR",
        modelId = "model-st3",
        modelName = "模型三号",
        reasoningLevel = null,
        task = "执行任务A",
        briefing = null,
        status = status,
        startedAt = "2026-01-01T00:00:00Z",
        blocks = blocks,
    )

    private fun panel(
        subagent: SubagentState,
        timeline: List<ArTimelineItem>,
    ) = ArSubagentPanel(
        sessionId = "session-st3",
        agentId = subagent.agentId,
        subagent = subagent,
        timeline = timeline,
    )

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.screenshot(tag: String) {
        val dir = File("build/reports/arui-subagent-panel").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag(tag).captureToImage().toAwtImage(),
            "png",
            File(dir, "$tag.png"),
        )
    }

    @Test
    fun renders_instruction_and_workflow() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val sub = subagent(status = "COMPLETED")
            val timeline = listOf(
                ArTimelineItem.Message(
                    ArMessageItem(
                        id = "user_st3",
                        isUser = true,
                        authorName = "You",
                        content = "执行任务A",
                    )
                ),
                ArTimelineItem.Message(
                    ArMessageItem(
                        id = "reason_st3",
                        isUser = false,
                        authorName = "模型三号",
                        content = "先分析约束再执行",
                        isReasoning = true,
                    )
                ),
                ArTimelineItem.Message(
                    ArMessageItem(
                        id = "text_st3",
                        isUser = false,
                        authorName = "模型三号",
                        content = "正文输出内容",
                    )
                ),
            )
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-subagent-panel-preview")
                        ) {
                            ArSubagentPanel(
                                panel = panel(sub, timeline),
                                onClose = {},
                                onStop = {},
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onNodeWithText("执行任务A").assertExists()
                onNodeWithText("已深度思考", useUnmergedTree = true).assertExists()
                onNodeWithText("先分析约束再执行", useUnmergedTree = true).assertExists()
                runCatching { screenshot("ar-subagent-panel-preview") }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun stop_requires_confirmation() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val sub = subagent(status = "RUNNING")
            val timeline = listOf(
                ArTimelineItem.Message(
                    ArMessageItem(
                        id = "user_st3",
                        isUser = true,
                        authorName = "You",
                        content = "执行任务A",
                    )
                ),
            )
            var stoppedId: String? = null
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-subagent-panel-stop-preview")
                        ) {
                            ArSubagentPanel(
                                panel = panel(sub, timeline),
                                onClose = {},
                                onStop = { stoppedId = it },
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onNodeWithTag("ar-subagent-panel-stop").performClick()
                assertEquals(null, stoppedId, "确认前不得触发停止回调")
                onNodeWithText("执行会话上下文压缩？").assertExists()
                onNodeWithText("确认压缩").performClick()
                assertEquals("agent-st3", stoppedId)
                runCatching { screenshot("ar-subagent-panel-stop-preview") }
            }
            assertTrue(stoppedId == "agent-st3")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun close_invokes_onClose() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val sub = subagent(status = "COMPLETED", blocks = emptyList())
            var closed = false
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-subagent-panel-close-preview")
                        ) {
                            ArSubagentPanel(
                                panel = panel(sub, emptyList()),
                                onClose = { closed = true },
                                onStop = {},
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onNodeWithTag("ar-subagent-panel-close").performClick()
                runCatching { screenshot("ar-subagent-panel-close-preview") }
            }
            assertTrue(closed, "点击关闭按钮应触发 onClose")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun running_shows_working_indicator() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val sub = subagent(status = "RUNNING", blocks = emptyList())
            val timeline = listOf(
                ArTimelineItem.Message(
                    ArMessageItem(
                        id = "user_st3",
                        isUser = true,
                        authorName = "You",
                        content = "执行任务A",
                    )
                ),
            )
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-subagent-panel-working-preview")
                        ) {
                            ArSubagentPanel(
                                panel = panel(sub, timeline),
                                onClose = {},
                                onStop = {},
                                reducedMotion = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onAllNodesWithTag("ar-working-indicator", useUnmergedTree = true).assertCountEquals(1)
                onNodeWithText("工作中...", useUnmergedTree = true).assertExists()
                runCatching { screenshot("ar-subagent-panel-working-preview") }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
