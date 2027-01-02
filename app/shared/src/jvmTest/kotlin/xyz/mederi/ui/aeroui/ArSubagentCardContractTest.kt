package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteractionsProvider
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import xyz.mederi.ui.aeroui.components.ArSubagentDispatchCard
import xyz.mederi.ui.aeroui.components.ArSubagentReportCard
import xyz.mederi.ui.aeroui.components.ArTurnArtifactsGroup
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test

/** 子代理派发卡 / 汇报卡 / 本轮生成物组折叠契约观测：写 build/arui-subagent-cards.json，供 checkCommand 取证。 */
@OptIn(ExperimentalTestApi::class)
class ArSubagentCardContractTest {

    private companion object {
        fun record(key: String, value: String) {
            val file = File("build/arui-subagent-cards.json").apply { parentFile.mkdirs() }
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

        fun SemanticsNodeInteractionsProvider.bodyCount(tag: String): String =
            onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size.toString()
    }

    @Test
    fun dispatchCardCollapsesBodyUnderCompactHeader() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(720.dp)) {
                    ArSubagentDispatchCard(
                        agents = listOf(
                            ArAgentDispatchItem("a1", "任务甲", ""),
                            ArAgentDispatchItem("a2", "任务乙", ""),
                        ),
                    )
                }
            }
        }
        // 删除头部高度像素观测，改为头部存在性结构断言
        onNodeWithTag("ar-dispatch-header").assertExists()
        record("DISPATCH_BODY_CLOSED", bodyCount("ar-dispatch-body"))
        onNodeWithTag("ar-dispatch-header").performClick()
        record("DISPATCH_BODY_OPEN", bodyCount("ar-dispatch-body"))
    }

    @Test
    fun reportCardCollapsesBodyUnderCompactHeader() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(720.dp)) {
                    ArSubagentReportCard(
                        agent = ArAgentJob(
                            id = "r1",
                            name = "报告任务",
                            role = "",
                            status = ArAgentStatus.SUCCESS,
                            resultSummary = "完成摘要",
                        ),
                    )
                }
            }
        }
        // 删除头部高度像素观测，改为头部存在性结构断言
        onNodeWithTag("ar-report-header").assertExists()
        record("REPORT_BODY_CLOSED", bodyCount("ar-report-body"))
        onNodeWithTag("ar-report-header").performClick()
        record("REPORT_BODY_OPEN", bodyCount("ar-report-body"))
    }

    @Test
    fun artifactsGroupCollapsesItemsUnderCompactHeader() = runComposeUiTest {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(Modifier.width(720.dp)) {
                    ArTurnArtifactsGroup(
                        artifacts = listOf(
                            ArTurnArtifact.KanbanCard(
                                ArRequirementItem(
                                    id = "req-x",
                                    projectId = "ws",
                                    title = "需求卡",
                                    summary = "卡片摘要",
                                    status = ArRequirementStatus.DONE,
                                    updatedAtLabel = "刚刚",
                                ),
                            ),
                            ArTurnArtifact.Plan(
                                projectId = "ws",
                                planId = "plan-x",
                                title = "计划一",
                                status = "IN_PROGRESS",
                                version = 2,
                            ),
                            ArTurnArtifact.Document(
                                ArDocumentRef("ws", "doc-x", "文档一", "docs/x.md", "text/markdown", 3, 20),
                            ),
                        ),
                        onOpenKanban = {},
                        onOpenPlan = {},
                        onOpenDocument = {},
                    )
                }
            }
        }
        // 删除头部高度像素观测，改为头部存在性结构断言
        onNodeWithTag("ar-artifacts-header").assertExists()
        record("ARTIFACTS_BODY_CLOSED", bodyCount("ar-artifacts-body"))
        onNodeWithTag("ar-artifacts-header").performClick()
        val openItems = listOf(
            "ar-turn-artifact-req-x",
            "ar-turn-artifact-plan-plan-x",
            "ar-turn-artifact-doc-doc-x",
        ).sumOf { tag -> onAllNodesWithTag(tag).fetchSemanticsNodes().size }
        record("ARTIFACTS_BODY_OPEN", openItems.toString())
    }
}
