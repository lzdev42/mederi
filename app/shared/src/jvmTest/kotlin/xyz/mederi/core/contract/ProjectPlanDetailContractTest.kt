package xyz.mederi.core.contract

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.graphics.toAwtImage
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_plan_detail_summary
import org.jetbrains.compose.resources.getString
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
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.withArRealHost
import xyz.mederi.ui.aeroui.components.ArPlanDetailDialog
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST6a 契约：真 MederiAiCore + 临时 home/configDir/workingDirectory（[withArRealHost]），
 * 计划用 kotlinx `Plan.serializer()` 真落盘；验证存量 MANUAL 用例只读解码、ArUI 人话汇报不再有签认入口。
 * 观测写 build/plan-detail-observations.json，截图写 build/reports/arui-plan-detail/。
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
    fun legacyManualCaseDetailIsReadOnlyAfterSignoffRetirement() = runBlocking {
        // 全程固定中文 locale：摘要文案由 VM 在读取详情时按当时 locale 生成，若中途才切换，
        // 已生成的 summaryLine 与后续 UI 断言会错位（CI runner 默认 en）。
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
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

                // 2) VM 读取详情 → 人话汇报（2026-12-12 签认退役，确认项恒为 0）
                vm.processIntent(ArWorkspaceIntent.OpenPlanDetail(projectId, PLAN_ID))
                until { vm.uiState.value.planDetail?.loading == false }
                val detailUi = requireNotNull(vm.uiState.value.planDetail)
                val legacySignoffSummary = getString(Res.string.ar_plan_detail_summary, "0/1", "1")
                val expectedSummary = getString(Res.string.ar_plan_detail_summary, "0/1", "0")
                record("ST6A_ARUI_NO_SIGNOFF", if (detailUi.summaryLine != legacySignoffSummary) "1" else "0")
                val summaryOk = detailUi.summaryLine == expectedSummary
                record("ST6A_HUMAN_SUMMARY", if (summaryOk) "1" else "0")
                assertTrue(summaryOk, "人话汇报应含完成数与零确认项：${detailUi.summaryLine}")

            // 3) 截图设施（真数据投影，无假数据源）：只读详情卡
                runComposeUiTest {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            ArPlanDetailDialog(
                                detail = detailUi,
                                onClose = {},
                                onOpenFull = {},
                            )
                        }
                    }
                    waitForIdle()
                    onNodeWithText(expectedSummary).assertIsDisplayed()
                    val dir = File("build/reports/arui-plan-detail").apply { mkdirs() }
                    ImageIO.write(
                        onNodeWithTag("ar-plan-detail-dialog").captureToImage().toAwtImage(),
                        "png",
                        File(dir, "plan-detail.png"),
                    )
                }

            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
