package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasTestTag

@OptIn(ExperimentalTestApi::class)
class ArSubagentPanelEntryTest {

    @Test
    // 改写：去掉概览行名称文案定位，改为子代理任务行 testTag 点击与打开回调断言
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
            onNodeWithTag("ar-overview-subagent-job-job-x").performClick()
        }
        assertEquals(listOf("job-x"), opened)
        assertTrue(cancelled.isEmpty(), "停止按钮不应被概览行点击误触：$cancelled")
    }

    @Test
    // 改写：去掉派发条目名称文案定位，改为派发正文内可点击行序号结构定位与打开回调断言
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
            onNodeWithTag("ar-dispatch-header").performClick()
            val rows = onAllNodes(
                hasClickAction() and hasAnyAncestor(hasTestTag("ar-dispatch-body")),
            )
            rows.assertCountEquals(2)[0].performClick()
            rows[1].performClick()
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
            onNodeWithTag("ar-subagent-report-open").performClick()
        }
        assertEquals(listOf("r1"), opened)
    }
}
