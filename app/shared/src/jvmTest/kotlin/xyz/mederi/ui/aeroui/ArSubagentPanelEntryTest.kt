package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import xyz.mederi.ui.aeroui.components.ArSubagentDispatchCard
import xyz.mederi.ui.aeroui.components.ArSubagentReportCard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane

@OptIn(ExperimentalTestApi::class)
class ArSubagentPanelEntryTest {

    @Test
    fun overview_row_click_opens_panel() {
        val job = ArAgentJob(
            id = "job-x",
            name = "任务X",
            role = "",
            status = ArAgentStatus.RUNNING,
        )
        val opened = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArSessionOverviewPane(
                        session = null,
                        agentJobs = listOf(job),
                        expandedRowId = "subagent",
                        usedTokens = 0,
                        maxTokens = 0,
                        thresholdPercent = 80,
                        bgTasks = emptyList(),
                        plans = emptyList(),
                        documents = emptyList(),
                        todos = emptyList(),
                        mcps = emptyList(),
                        skills = emptyList(),
                        skillsRoot = "",
                        rawMessages = emptyList(),
                        expandedRawSeqs = emptySet(),
                        onToggleRow = {},
                        onChangeThreshold = {},
                        onOpenCompact = {},
                        onToggleMcp = {},
                        onRemoveSkill = {},
                        onToggleRaw = {},
                        onStopBgTask = {},
                        onCancelAgentJob = { cancelled += it },
                        onSelectDoc = {},
                        onCollapse = {},
                        onOpenAgentJob = { opened += it },
                        modifier = Modifier.size(width = 360.dp, height = 700.dp),
                    )
                }
            }
            onNodeWithText("任务X").performClick()
        }
        assertEquals(listOf("job-x"), opened)
        assertTrue(cancelled.isEmpty(), "停止按钮不应被概览行点击误触：$cancelled")
    }

    @Test
    fun dispatch_card_item_click_opens_panel() {
        val opened = mutableListOf<String>()
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArSubagentDispatchCard(
                        agents = listOf(
                            ArAgentDispatchItem(id = "a1", name = "任务甲", role = ""),
                            ArAgentDispatchItem(id = "a2", name = "任务乙", role = ""),
                        ),
                        onOpenAgent = { opened += it },
                    )
                }
            }
            onNodeWithText("任务甲").performClick()
            onNodeWithText("任务乙").performClick()
        }
        assertEquals(listOf("a1", "a2"), opened)
    }

    @Test
    fun report_card_click_opens_panel() {
        val opened = mutableListOf<String>()
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArSubagentReportCard(
                        agent = ArAgentJob(
                            id = "r1",
                            name = "报告任务",
                            role = "",
                            status = ArAgentStatus.SUCCESS,
                            resultSummary = "完成摘要",
                        ),
                        onOpenAgent = { opened += "r1" },
                    )
                }
            }
            onNodeWithText("报告任务").performClick()
        }
        assertEquals(listOf("r1"), opened)
    }
}
