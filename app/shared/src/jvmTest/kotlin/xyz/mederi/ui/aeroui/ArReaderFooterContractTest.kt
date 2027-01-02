package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectPlanSubtaskItem
import xyz.mederi.ui.aeroui.components.ArReaderDrawer
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.mvi.readerFooterFor
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import kotlin.test.Test
import kotlin.test.assertTrue

/** 阅读器底栏动作随计划状态契约观测：写 build/arui-reader-footer.json（Gradle Test cwd = app/shared）。 */
@OptIn(ExperimentalTestApi::class)
class ArReaderFooterContractTest {

    private companion object {
        fun record(key: String, value: String) {
            val file = File("build/arui-reader-footer.json").apply { parentFile.mkdirs() }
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

    private fun plan(status: String, id: String = "plan-f") = ProjectPlanItem(
        id = id,
        title = "计划全文标题",
        version = 1,
        status = status,
        summary = "s",
        updatedAt = 1L,
        subtasks = listOf(
            ProjectPlanSubtaskItem(index = 0, name = "一", status = "COMPLETED"),
            ProjectPlanSubtaskItem(index = 1, name = "二", status = "PENDING"),
        ),
        sessionId = "sess-f",
        reportRead = false,
    )

    private fun docRequest() = ArReaderRequest.PlanDocument(
        projectId = "proj-f",
        planId = "plan-f",
        sessionId = "sess-f",
        title = "计划全文标题",
    )

    @Test
    fun pureFooterKindPending() {
        record("FOOTER_KIND_PENDING", readerFooterFor(docRequest(), listOf(plan("PENDING_APPROVAL")))?.kind?.wire ?: "none")
    }

    @Test
    fun pureFooterKindRunning() {
        record("FOOTER_KIND_RUNNING", readerFooterFor(docRequest(), listOf(plan("IN_PROGRESS")))?.kind?.wire ?: "none")
    }

    @Test
    fun pureFooterKindDone() {
        record("FOOTER_KIND_DONE", readerFooterFor(docRequest(), listOf(plan("COMPLETED")))?.kind?.wire ?: "none")
    }

    @Test
    fun pureFooterKindVoided() {
        record("FOOTER_KIND_VOIDED", readerFooterFor(docRequest(), listOf(plan("VOIDED")))?.kind?.wire ?: "none")
    }

    @Test
    fun drawerPendingDecideButtons() {
        val observed = runCatching {
            var result = "0"
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(420.dp, 600.dp)) {
                            ArReaderDrawer(
                                reader = ArReaderUiState(request = docRequest(), loading = false, markdown = "# 计划全文"),
                                onClose = {},
                                onRetry = {},
                                footer = readerFooterFor(docRequest(), listOf(plan("PENDING_APPROVAL"))),
                            )
                        }
                    }
                }
                result = onAllNodes(
                    hasClickAction() and hasAnyAncestor(hasTestTag("ar-reader-footer")),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes().size.toString()
            }
            result
        }.getOrDefault("0")
        record("DRAWER_PENDING_DECIDE_BUTTONS", observed)
    }

    @Test
    fun drawerRunningProgress() {
        val observed = runCatching {
            var result = "0"
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(420.dp, 600.dp)) {
                            ArReaderDrawer(
                                reader = ArReaderUiState(request = docRequest(), loading = false, markdown = "# 计划全文"),
                                onClose = {},
                                onRetry = {},
                                footer = readerFooterFor(docRequest(), listOf(plan("IN_PROGRESS"))),
                            )
                        }
                    }
                }
                result = onAllNodesWithTag("ar-reader-footer-progress", useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
            }
            result
        }.getOrDefault("0")
        record("DRAWER_RUNNING_PROGRESS", observed)
    }

    @Test
    fun drawerDoneReportButtons() {
        val observed = runCatching {
            var result = "0"
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(420.dp, 600.dp)) {
                            ArReaderDrawer(
                                reader = ArReaderUiState(request = docRequest(), loading = false, markdown = "# 计划全文"),
                                onClose = {},
                                onRetry = {},
                                footer = readerFooterFor(docRequest(), listOf(plan("COMPLETED"))),
                            )
                        }
                    }
                }
                result = onAllNodesWithTag("ar-reader-footer-report", useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
            }
            result
        }.getOrDefault("0")
        record("DRAWER_DONE_REPORT_BUTTONS", observed)
    }

    @Test
    fun reportOpenSwitchesToReport() {
        val observed = runCatching {
            var result = "0"
            val current = mutableStateOf<ArReaderRequest>(docRequest())
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(420.dp, 600.dp)) {
                            ArReaderDrawer(
                                reader = ArReaderUiState(request = current.value, loading = false, markdown = "# 正文"),
                                onClose = {},
                                onRetry = {},
                                footer = readerFooterFor(current.value, listOf(plan("COMPLETED"))),
                                onOpenReport = { f ->
                                    current.value = ArReaderRequest.PlanReport(
                                        projectId = f.projectId,
                                        planId = f.planId,
                                        sessionId = f.sessionId,
                                        title = f.title,
                                    )
                                },
                            )
                        }
                    }
                }
                onNodeWithTag("ar-reader-footer-report", useUnmergedTree = true).performClick()
                runOnIdle {
                    val report = current.value as? ArReaderRequest.PlanReport
                    result = if (report != null &&
                        report.planId == "plan-f" && report.sessionId == "sess-f"
                    ) "1" else "0"
                }
                assertTrue(result == "1")
            }
            result
        }.getOrDefault("0")
        record("REPORT_OPEN_SWITCHES_TO_REPORT", observed)
    }
}
