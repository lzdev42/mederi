package xyz.mederi.core.contract

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.CaseKind
import xyz.mederi.plan.ContractCase
import xyz.mederi.plan.Expected
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.components.ArReaderDrawer
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.withArRealHost
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST6a 契约：真 MederiAiCore + 临时 home/configDir/workingDirectory（[withArRealHost]），
 * 计划用 kotlinx `Plan.serializer()` 真落盘；验证存量 MANUAL 用例只读解码、
 * 计划入口打开全文阅读抽屉（计划详情弹窗已退役）。
 * 观测写 build/plan-detail-observations.json。
 */
@OptIn(ExperimentalTestApi::class)
class ProjectPlanDetailContractTest {

    private companion object {
        const val PLAN_ID = "plan-st6a"
        const val CASE_ID = "manual-1"
        const val CRITERIA = "在计划详情点确认通过后，这条工作记为已完成"
        val observationFile = File("build/plan-detail-observations.json")
        val json = Json { prettyPrint = true }
        private val observations = linkedMapOf<String, String>()

        fun record(caseId: String, observed: String) {
            if (observationFile.exists()) {
                runCatching {
                    json.decodeFromString(
                        MapSerializer(String.serializer(), String.serializer()),
                        observationFile.readText(Charsets.UTF_8),
                    )
                }.getOrNull()?.let { observations.putAll(it) }
            }
            observations[caseId] = observed
            observationFile.apply { parentFile?.mkdirs() }.writeText(
                json.encodeToString(MapSerializer(String.serializer(), String.serializer()), observations.toMap()),
                Charsets.UTF_8,
            )
        }
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(5_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun legacyManualCaseDetailOpensPlanDocumentDrawer() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("PlanDetail")
            val sessionId = host.createConversation(projectId)
            val paths = requireNotNull(host.core.runtimePaths)
            val plan = Plan(
                id = PLAN_ID,
                projectId = projectId,
                sessionId = sessionId,
                title = "ST6a 计划汇报",
                summary = "真计划摘要",
                subtasks = listOf(
                    Subtask(
                        index = 0,
                        name = "存量人工用例",
                        status = SubtaskStatus.IN_PROGRESS,
                        planDetail = "存量计划的人工用例只读展示",
                        cases = listOf(
                            ContractCase(
                                id = CASE_ID,
                                kind = CaseKind.MANUAL,
                                input = "在计划详情点确认通过",
                                observationSource = "plan.json 签认记录",
                                expected = Expected.Criteria(CRITERIA),
                                detects = "人工确认闭环",
                                manual = true,
                            ),
                        ),
                    ),
                ),
                status = PlanStatus.IN_PROGRESS,
                createdAt = "2026-12-10T00:00:00Z",
                agentMode = AgentMode.APPROVAL,
                version = 1,
            )
            File(paths.projectPlansRoot(projectId), "plans/$PLAN_ID").apply { mkdirs() }
                .resolve("plan.json")
                .writeText(Json.encodeToString(Plan.serializer(), plan), Charsets.UTF_8)

            // 1) 真 core 契约：存量 manual case 仍可解码，sessionId 来自计划自身
            val detail = host.core.getPlanDetail(projectId, PLAN_ID).getOrThrow()
            val manualCases = detail.subtasks.flatMap { it.manualCases }
            assertEquals(sessionId, detail.sessionId)
            assertEquals(1, manualCases.size)
            assertEquals(CRITERIA, manualCases.first().expectedCriteria)
            record(
                "ST6A_DETAIL_MANUAL_CASE",
                "${manualCases.size},${if (manualCases.first().expectedCriteria.isNotBlank()) 1 else 0}",
            )

            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId }

                // 2) 计划入口 → 统一全文阅读抽屉（会话与标题由计划列表解析）
                vm.processIntent(ArWorkspaceIntent.OpenPlanDetail(projectId, PLAN_ID))
                until {
                    vm.uiState.value.reader?.let {
                        it.request is ArReaderRequest.PlanDocument &&
                            it.request.planId == PLAN_ID && !it.loading && it.error == null
                    } == true
                }
                val readerState = requireNotNull(vm.uiState.value.reader)
                val request = readerState.request as ArReaderRequest.PlanDocument
                val drawerOk = request.sessionId == sessionId &&
                    request.title == plan.title && !readerState.markdown.isNullOrBlank()
                record("ST6A_DETAIL_OPENS_DRAWER", if (drawerOk) "1" else "0")
                assertTrue(drawerOk, "计划入口应打开带真会话与正文的全文抽屉")

                // 3) 截图落盘与文案断言删除：改为抽屉节点存在性断言（真数据投影，无假数据源）
                runComposeUiTest {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            ArReaderDrawer(
                                reader = readerState,
                                onClose = {},
                                onRetry = {},
                            )
                        }
                    }
                    waitForIdle()
                    onNodeWithTag("ar-reader-drawer").assertExists()
                    onAllNodesWithTag("ar-reader-drawer").assertCountEquals(1)
                }

            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}
