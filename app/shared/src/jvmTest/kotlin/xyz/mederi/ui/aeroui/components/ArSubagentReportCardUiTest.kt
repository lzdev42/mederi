package xyz.mederi.ui.aeroui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.worktrace_expand
import org.jetbrains.compose.resources.stringResource
import xyz.mederi.ui.aeroui.ArAgentJob
import xyz.mederi.ui.aeroui.ArAgentStatus
import xyz.mederi.ui.aeroui.theme.ArTheme
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ArSubagentReportCardUiTest {

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.screenshot(fileName: String) {
        val dir = File("build/reports/arui-subagent-report-card").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag("subagent-report-card").captureToImage().toAwtImage(),
            "png",
            File(dir, "$fileName.png"),
        )
    }

    @Test
    fun report_feedback_is_collapsed_until_expanded() = runComposeUiTest {
        var expandLabel = ""
        setContent {
            ArTheme {
                expandLabel = stringResource(Res.string.worktrace_expand)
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

        onNodeWithText("子代理汇报正文").assertDoesNotExist()
        screenshot("subagent-report-card-collapsed")
        onNodeWithText(expandLabel).performClick()
        onNodeWithText("子代理汇报正文").assertExists()
        screenshot("subagent-report-card-expanded")
    }
}
