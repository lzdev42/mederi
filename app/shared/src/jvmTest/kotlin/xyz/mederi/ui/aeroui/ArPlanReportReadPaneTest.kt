package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderShell
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArProjectPane
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 项目概览汇报已读口径契约：面板隐藏已读完成/作废、完成未读徽章、不显示状态标签（含截图），
 * 以及真宿主下「验收汇报加载成功」是标记已读的唯一触发点（摘要 / 失败均不标记）。
 * 观测写 build/plan-report-read-ui-observations.json。
 */
@OptIn(ExperimentalTestApi::class)
class ArPlanReportReadPaneTest {

    private companion object {
        const val PANEL_TAG = "ar-plan-report-read-pane"
        const val PLAN_ID = "plan-completed-report-ui"
        const val SUMMARY_PLAN_ID = "plan-summary-no-read"
        const val MISSING_PLAN_ID = "plan_missing_read"
        val observationFile = File("build/plan-report-read-ui-observations.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString<Map<String, String>>(observationFile.readText(Charsets.UTF_8))
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            val payload = buildJsonObject { observations.forEach { (name, value) -> put(name, value) } }
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(payload), Charsets.UTF_8,
            )
        }

        fun plan(id: String, title: String, status: String, reportRead: Boolean) = ProjectPlanItem(
            id = id,
            title = title,
            version = 1,
            status = status,
            summary = "$id summary",
            updatedAt = 1,
            subtasks = emptyList(),
            sessionId = "session-report-read-ui",
            reportRead = reportRead,
        )
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    /** 四条计划同屏：已读完成隐藏、未读完成带徽章、批准保留、作废隐藏，且无状态徽章文案。 */
    @Test
    fun paneAppliesReportReadFilterAndBadge() {
        val plans = listOf(
            plan("comp-read", "comp-read 标题", "COMPLETED", reportRead = true),
            plan("comp-unread", "comp-unread 标题", "COMPLETED", reportRead = false),
            plan("approved", "approved 标题", "APPROVED", reportRead = false),
            plan("voided", "voided 标题", "VOIDED", reportRead = false),
        )
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArProjectPane(
                            workspace = ArWorkspaceItem(id = "ws", name = "ReportRead", path = "/tmp/report-read-ui"),
                            currentSessionId = null,
                            requirements = emptyList(),
                            documents = emptyList(),
                            sessions = emptyList(),
                            projectPlans = plans,
                            onOpenBoard = {},
                            onSelectDoc = {},
                            onSelectSession = {},
                            onCollapse = {},
                            modifier = Modifier.size(280.dp, 720.dp).testTag(PANEL_TAG),
                        )
                    }
                }
                waitForIdle()
                fun count(exact: String) = onAllNodesWithText(exact).fetchSemanticsNodes().size.toString()
                record("PANE_HIDES_READ_COMPLETED", count("comp-read 标题"))
                record("PANE_SHOWS_UNREAD_BADGE", count("已完成，有汇报未读"))
                record("PANE_NO_APPROVED_LABEL", count("已批准"))
                record("PANE_NO_IN_PROGRESS_LABEL", count("执行中"))
                record("PANE_KEEPS_UNFINISHED", count("approved 标题"))
                record("PANE_HIDES_VOIDED", count("voided 标题"))
                val shot = runCatching {
                    val screenshot = File("build/reports/arui-plan-report-read", "pane.png")
                        .apply { parentFile?.mkdirs() }
                    ImageIO.write(
                        onNodeWithTag(PANEL_TAG).captureToImage().toAwtImage(),
                        "png",
                        screenshot,
                    )
                    if (screenshot.exists()) "1" else "0"
                }.getOrDefault("0")
                record("PANE_SHOT", shot)
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    /**
     * 真宿主已读语义：打开人话摘要不标记；验收汇报加载成功后才写项目级读表；
     * 汇报读取失败（计划不存在）不标记，失败只进 reader 错误态、不写本地假已读。
     */
    @Test
    fun onlyAcceptanceReportLoadedMarksCompletedReportRead() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("ReportReadUI")
            val sessionId = host.createConversation(projectId)
            val paths = requireNotNull(host.core.runtimePaths)
            val store = PlanStore(projectId, paths.projectPlansRoot(projectId))
            fun saveCompleted(id: String, title: String) {
                store.save(
                    Plan(
                        id = id,
                        projectId = projectId,
                        sessionId = sessionId,
                        title = title,
                        summary = "真 core 计划摘要",
                        subtasks = listOf(Subtask(0, "完成汇报", planDetail = "演示已读闭环")),
                        status = PlanStatus.COMPLETED,
                        createdAt = "2026-12-14T00:00:00Z",
                        agentMode = AgentMode.APPROVAL,
                        version = 1,
                    ),
                )
            }
            saveCompleted(PLAN_ID, "完成汇报加载即已读")
            saveCompleted(SUMMARY_PLAN_ID, "仅看摘要不算读")

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until {
                    vm.uiState.value.currentWorkspace.id == projectId &&
                        vm.uiState.value.projectPlans.any { it.id == PLAN_ID && !it.reportRead } &&
                        vm.uiState.value.projectPlans.any { it.id == SUMMARY_PLAN_ID && !it.reportRead }
                }

                vm.processIntent(ArWorkspaceIntent.OpenPlanDetail(projectId, SUMMARY_PLAN_ID))
                val summaryLoaded = runCatching {
                    withTimeout(10_000) {
                        while (vm.uiState.value.planDetail?.planId != SUMMARY_PLAN_ID ||
                            vm.uiState.value.planDetail?.loading != false
                        ) delay(10)
                        true
                    }
                }.getOrDefault(false)
                assertTrue(summaryLoaded, "计划摘要应正常加载成功")
                val markedOnSummary = store.readPlanReports().contains(SUMMARY_PLAN_ID)
                record("NO_READ_ON_SUMMARY", if (markedOnSummary) "1" else "0")
                assertTrue(!markedOnSummary, "打开人话摘要不得标记汇报已读")

                vm.processIntent(
                    ArWorkspaceIntent.OpenReader(
                        ArReaderRequest.PlanReport(projectId, PLAN_ID, sessionId, "完成汇报加载即已读"),
                        ArReaderShell.MODAL,
                    ),
                )
                val marked = runCatching {
                    withTimeout(10_000) {
                        while (!store.readPlanReports().contains(PLAN_ID)) delay(10)
                        true
                    }
                }.getOrDefault(false)
                record("READ_ON_REPORT", if (marked) "1" else "0")
                assertTrue(marked, "验收汇报加载成功应写项目级汇报已读表")

                vm.processIntent(
                    ArWorkspaceIntent.OpenReader(
                        ArReaderRequest.PlanReport(projectId, MISSING_PLAN_ID, sessionId, "不存在的计划"),
                        ArReaderShell.MODAL,
                    ),
                )
                val failed = runCatching {
                    withTimeout(10_000) {
                        while (vm.uiState.value.reader?.let {
                            it.request.key == "plan-report:$MISSING_PLAN_ID" && !it.loading && it.error != null
                        } != true) delay(10)
                        true
                    }
                }.getOrDefault(false)
                assertTrue(failed, "不存在的计划验收汇报应显示加载失败")
                val markedOnFailure = store.readPlanReports().contains(MISSING_PLAN_ID)
                record("NO_MARK_ON_FAILURE", if (markedOnFailure) "1" else "0")
                assertTrue(!markedOnFailure, "汇报加载失败不得标记已读")
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
