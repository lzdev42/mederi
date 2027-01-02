package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import xyz.mederi.core.contract.models.ExecutionApprovalRequest
import xyz.mederi.core.contract.models.PlanApprovalRequest
import xyz.mederi.ui.aeroui.components.ArExecutionApprovalCard
import xyz.mederi.ui.aeroui.components.ArPlanApprovalCard
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test

/** 折叠事件卡契约观测：写 build/arui-event-cards.json，供 checkCommand 取证。 */
@OptIn(ExperimentalTestApi::class)
class ArEventCardContractTest {

    private companion object {
        fun record(key: String, value: String) {
            val file = File("build/arui-event-cards.json").apply { parentFile.mkdirs() }
            val merged = linkedMapOf<String, String>()
            if (file.exists()) {
                Regex("\"([^\"]+)\"\\s*:\\s*\"([^\"]*)\"").findAll(file.readText(Charsets.UTF_8)).forEach { match ->
                    merged[match.groupValues[1]] = match.groupValues[2]
                }
            }
            merged[key] = value
            file.writeText(
                merged.entries.joinToString(prefix = "{", postfix = "}") { (entryKey, entryValue) ->
                    "\"$entryKey\": \"$entryValue\""
                },
                Charsets.UTF_8,
            )
        }
    }

    @Test
    fun planApprovalCardCollapsesBodyAndKeepsHeaderActions() = runComposeUiTest {
        val request = PlanApprovalRequest(
            id = "plan-1",
            conversationId = "conv-1",
            planPath = "/tmp/plan.md",
            title = "测试计划",
            summary = "摘要一句",
            subtaskCount = 3,
            status = "PENDING",
            version = 1,
        )
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(720.dp)) {
                    ArPlanApprovalCard(
                        request = request,
                        submitting = false,
                        failed = false,
                        onView = {},
                        onDecision = {},
                    )
                }
            }
        }

        // 断言改为结构：移除头部高度几何读数，改锁头部节点与折叠体显隐
        onNodeWithTag("ar-plan-approval-header").assertExists()
        onAllNodesWithTag("ar-plan-approval-body", useUnmergedTree = true).assertCountEquals(0)
        record(
            "PLAN_BODY_CLOSED",
            onAllNodesWithTag("ar-plan-approval-body", useUnmergedTree = true).fetchSemanticsNodes().size.toString(),
        )
        record(
            "PLAN_ACTIONS_VISIBLE",
            onAllNodes(
                hasClickAction() and hasAnyAncestor(hasTestTag("ar-event-card-actions")),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size.toString(),
        )

        onNodeWithTag("ar-plan-approval-header").performClick()
        record(
            "PLAN_BODY_OPEN",
            onAllNodesWithTag("ar-plan-approval-body", useUnmergedTree = true).fetchSemanticsNodes().size.toString(),
        )
    }

    @Test
    fun executionApprovalCardCollapsesBodyAndTogglesOnHeaderClick() = runComposeUiTest {
        val request = ExecutionApprovalRequest(
            id = "exec-1",
            conversationId = "conv-1",
            executionSessionId = "conv-1",
            toolName = "bash",
            command = "echo hi",
            cwd = "/tmp",
            access = "network",
            reason = "需要联网",
        )
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(720.dp)) {
                    ArExecutionApprovalCard(
                        request = request,
                        decision = null,
                        submitting = false,
                        failed = false,
                        onDecision = {},
                    )
                }
            }
        }

        // 断言改为结构：移除头部高度几何读数，改锁头部节点与折叠体显隐
        onNodeWithTag("ar-exec-approval-header").assertExists()
        onAllNodesWithTag("ar-exec-approval-body", useUnmergedTree = true).assertCountEquals(0)
        record(
            "EXEC_BODY_CLOSED",
            onAllNodesWithTag("ar-exec-approval-body", useUnmergedTree = true).fetchSemanticsNodes().size.toString(),
        )

        onNodeWithTag("ar-exec-approval-header").performClick()
        record(
            "EXEC_BODY_OPEN",
            onAllNodesWithTag("ar-exec-approval-body", useUnmergedTree = true).fetchSemanticsNodes().size.toString(),
        )
    }
}
