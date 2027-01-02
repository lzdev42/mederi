package xyz.mederi.ui.aeroui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.theme.ArTheme
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ArSubagentReportCardUiTest {

    @Test
    fun report_feedback_is_collapsed_until_expanded() = runComposeUiTest {
        setContent {
            ArTheme {
                ArSubagentReportCard(
                    agent = ArAgentJob(
                        id = "agent-1",
                        name = "子任务",
                        role = "EXECUTOR",
                        status = ArAgentStatus.SUCCESS,
                        resultSummary = "子代理汇报正文",
                    ),
                    modifier = Modifier.testTag("subagent-report-card"),
                )
            }
        }

        onNodeWithTag("ar-report-body").assertDoesNotExist()
        onAllNodesWithTag("ar-report-body").assertCountEquals(0)
        // 删除截图落盘，保留折叠态结构断言
        onNodeWithTag("ar-report-header").performClick()
        onNodeWithTag("ar-report-body").assertExists()
        onAllNodesWithTag("ar-report-body").assertCountEquals(1)
        // 删除截图落盘，保留展开态结构断言
    }
}
