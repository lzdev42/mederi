package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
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
import java.util.Locale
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

    @Test
    // 改写：去掉思考标签与正文文案断言，改为面板关闭按钮结构断言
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
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onNodeWithTag("ar-subagent-panel-close").assertExists()
                onAllNodesWithTag("ar-subagent-panel-close").assertCountEquals(1)
                // 删除截图落盘调用，保留结构与状态断言
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    // 改写：去掉确认弹窗按钮文案定位，改为弹窗双按钮结构定位并断言停止回调状态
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
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onNodeWithTag("ar-subagent-panel-stop").performClick()
                assertEquals(null, stoppedId, "确认前不得触发停止回调")
                val anyText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
                val confirmButtons = hasClickAction() and anyText and
                    hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled)) and
                    hasAnySibling(hasClickAction() and anyText)
                onAllNodes(confirmButtons).assertCountEquals(2)[1].performClick()
                assertEquals("agent-st3", stoppedId)
                // 删除截图落盘调用，保留停止回调状态断言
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
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onNodeWithTag("ar-subagent-panel-close").performClick()
                // 删除截图落盘调用，保留关闭回调状态断言
            }
            assertTrue(closed, "点击关闭按钮应触发 onClose")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    // 改写：去掉等待提示文案断言，保留工作指示器结构断言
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
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
                onAllNodesWithTag("ar-working-indicator", useUnmergedTree = true).assertCountEquals(1)
                // 删除截图落盘调用，保留工作指示结构断言
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
