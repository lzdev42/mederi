package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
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
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.components.ArReaderDrawer
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test

/**
 * 阅读统一契约：计划入口开全文抽屉、抽屉唯一阅读壳、报告按钮仅 COMPLETED、两个弹窗类退役。
 * 观测写 app/shared/build/arui-reader-unify.json（Gradle Test cwd = app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderUnifyContractTest {

    private companion object {
        val observationFile = File("build/arui-reader-unify.json")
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
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun planRowOpensReader() = runBlocking {
        val observed = runCatching {
            withArRealHost { host ->
                val projectId = host.createProject("UnifyReader")
                val sessionId = host.createConversation(projectId)
                PlanStore(projectId, host.core.runtimePaths!!.projectPlansRoot(projectId)).save(
                    Plan(
                        id = "unify-plan",
                        projectId = projectId,
                        sessionId = sessionId,
                        title = "统一阅读计划",
                        summary = "s",
                        subtasks = listOf(Subtask(0, "验收项", planDetail = "d")),
                        status = PlanStatus.IN_PROGRESS,
                        createdAt = "2026-12-14T00:00:00Z",
                        agentMode = AgentMode.APPROVAL,
                        version = 1,
                    ),
                )
                val vm = ArWorkspaceViewModel(host.repository())
                val stateJob = launch { vm.uiState.collect {} }
                try {
                    until { vm.uiState.value.workspaces.any { it.id == projectId } }
                    vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                    until { vm.uiState.value.projectPlans.any { it.id == "unify-plan" } }
                    vm.processIntent(ArWorkspaceIntent.OpenPlanDetail(projectId, "unify-plan"))
                    until {
                        vm.uiState.value.reader?.request.let {
                            it is ArReaderRequest.PlanDocument &&
                                it.planId == "unify-plan" && it.sessionId == sessionId
                        }
                    }
                    "1"
                } finally {
                    stateJob.cancel()
                    vm.viewModelScope.cancel()
                }
            }
        }.getOrDefault("0")
        record("PLAN_ROW_OPENS_READER", observed)
    }

    @Test
    fun runningPlanNoReport() {
        val observed = runCatching {
            var result = "0"
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = ArRequirementItem(
                                id = "req-u",
                                projectId = "ws",
                                title = "需求卡",
                                status = ArRequirementStatus.DONE,
                            ),
                            onClose = {},
                            requirementPlans = listOf(
                                ProjectPlanItem(
                                    id = "p-run",
                                    title = "进行中计划",
                                    version = 1,
                                    status = "IN_PROGRESS",
                                    summary = "s",
                                    updatedAt = 1L,
                                    subtasks = emptyList(),
                                    sessionId = "sess-u",
                                    reportRead = false,
                                ),
                            ),
                        )
                    }
                }
                result = onAllNodesWithTag("ar-plan-report-p-run", useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
            }
            result
        }.getOrDefault("0")
        record("RUNNING_PLAN_NO_REPORT", observed)
    }

    @Test
    fun donePlanReportVisible() {
        val observed = runCatching {
            var result = "0"
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArRequirementDetailPage(
                            requirement = ArRequirementItem(
                                id = "req-u",
                                projectId = "ws",
                                title = "需求卡",
                                status = ArRequirementStatus.DONE,
                            ),
                            onClose = {},
                            requirementPlans = listOf(
                                ProjectPlanItem(
                                    id = "p-done",
                                    title = "已完成计划",
                                    version = 1,
                                    status = "COMPLETED",
                                    summary = "s",
                                    updatedAt = 1L,
                                    subtasks = emptyList(),
                                    sessionId = "sess-u",
                                    reportRead = false,
                                ),
                            ),
                        )
                    }
                }
                result = onAllNodesWithTag("ar-plan-report-p-done", useUnmergedTree = true)
                    .fetchSemanticsNodes().size.toString()
            }
            result
        }.getOrDefault("0")
        record("DONE_PLAN_REPORT_VISIBLE", observed)
    }

    @Test
    fun readerDialogAbsent() {
        val observed = if (
            runCatching { Class.forName("xyz.mederi.ui.aeroui.components.ArReaderDialogKt") }.isFailure
        ) "1" else "0"
        record("READER_DIALOG_ABSENT", observed)
    }

    @Test
    fun planDetailDialogAbsent() {
        val observed = if (
            runCatching { Class.forName("xyz.mederi.ui.aeroui.components.ArPlanDetailDialogKt") }.isFailure
        ) "1" else "0"
        record("PLAN_DETAIL_DIALOG_ABSENT", observed)
    }
}
