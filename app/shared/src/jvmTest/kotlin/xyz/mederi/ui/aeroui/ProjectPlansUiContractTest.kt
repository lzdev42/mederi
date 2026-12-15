package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.size
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.VerificationSpec
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArProjectPane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST4 ArUI 项目概览执行中计划契约：真 MederiAiCore + 临时 user.home（[withArRealHost]），
 * 计划经真实 PlanStore 落盘（无假数据源），VM 经 ArCoreRepository 拉取并按 projectId 切换刷新。
 * 观测写 build/pp-arui-observations.json。
 */
@OptIn(ExperimentalTestApi::class)
class ProjectPlansUiContractTest {

    private companion object {
        val observationFile = File("build/pp-arui-observations.json")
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

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    @Test
    fun projectPlansFlowShowsTrueCountAndRevisionVersion() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("PlanProject")
            val conversationId = host.createConversation(projectId)
            val otherProjectId = host.createProject("OtherProject")
            val paths = requireNotNull(host.core.runtimePaths)
            val store = PlanStore(projectId, paths.projectPlansRoot(projectId))

            fun savePlan(version: Int, status: PlanStatus) {
                store.save(
                    Plan(
                        id = "plan-st4",
                        projectId = projectId,
                        sessionId = conversationId,
                        title = "执行中计划 ST4",
                        summary = "真 core 计划摘要",
                        subtasks = listOf(
                            Subtask(
                                index = 0,
                                name = "契约同步",
                                planDetail = "四处同步 + ArUI 接线",
                                verification = VerificationSpec(""),
                            ),
                        ),
                        status = status,
                        createdAt = "2026-12-10T00:00:00Z",
                        agentMode = AgentMode.APPROVAL,
                        version = version,
                    ),
                )
            }

            // 1 份活跃计划 → VM 项目计划流（guardedRead）投影到 UiState
            savePlan(1, PlanStatus.IN_PROGRESS)
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.size >= 2 }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.currentWorkspace.id == projectId && vm.uiState.value.projectPlans.size == 1 }
                val count = vm.uiState.value.projectPlans.size
                assertEquals(1, count)
                assertEquals("IN_PROGRESS", vm.uiState.value.projectPlans.first().status)
                record("ST4_ARUI_STATE_PLANS", count.toString())

                // 同 ID 内容修订：状态沿用 core 原值，版本号按 PlanStore 真值推进到 2
                savePlan(2, PlanStatus.IN_PROGRESS)
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(otherProjectId))
                until { vm.uiState.value.currentWorkspace.id == otherProjectId && vm.uiState.value.projectPlans.isEmpty() }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until { vm.uiState.value.projectPlans.firstOrNull()?.version == 2 }
                val version = vm.uiState.value.projectPlans.first().version
                assertTrue(version == 2, "修订后项目计划版本应为 2，实际 $version")
                record("ST4_PLAN_VERSION_DISPLAYED", version.toString())
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /**
     * 项目面板 UI 截图：真 core 读出的计划（修订重批版）直接喂给 ArProjectPane，不注入假数据。
     *
     * 2026-12-14 口径变更：项目概览不再渲染「已批准 / 执行中」等状态标签（状态由所在分区与
     * 「已完成，有汇报未读」徽章表达），故本用例只断言版本号与面板渲染，状态文案断言已移交
     * `ArPlanReportReadPaneTest`。
     */
    @Test
    fun projectPaneRendersPlanVersionWithoutStatusLabel() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("PlanPane")
            val conversationId = host.createConversation(projectId)
            val paths = requireNotNull(host.core.runtimePaths)
            val store = PlanStore(projectId, paths.projectPlansRoot(projectId))
            store.save(
                Plan(
                    id = "plan-pane-st4",
                    projectId = projectId,
                    sessionId = conversationId,
                    title = "项目面板计划",
                    summary = "真 core 计划摘要",
                    subtasks = listOf(Subtask(0, "真实现", planDetail = "接线", verification = VerificationSpec(""))),
                    status = PlanStatus.PENDING_APPROVAL,
                    createdAt = "2026-12-10T00:00:00Z",
                    agentMode = AgentMode.APPROVAL,
                    version = 2,
                ),
            )
            val realPlans = host.core.getProjectPlans(projectId).getOrThrow()
            val previousLocale = Locale.getDefault()
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            try {
                runComposeUiTest {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            ArProjectPane(
                                workspace = ArWorkspaceItem(id = projectId, name = "PlanPane", path = "/tmp/plan-pane"),
                                currentSessionId = null,
                                requirements = emptyList(),
                                documents = emptyList(),
                                sessions = emptyList(),
                                projectPlans = realPlans,
                                onOpenBoard = {},
                                onSelectDoc = {},
                                onSelectSession = {},
                                onCollapse = {},
                                modifier = Modifier.size(280.dp, 720.dp).testTag("ar-project-plans-pane"),
                            )
                        }
                    }
                    waitForIdle()
                    onNodeWithText("v2").assertIsDisplayed()
                    onNodeWithText("第 2 版 · 修订后待重新批准").assertDoesNotExist()
                    val screenshot = File("build/reports/arui-project-plans", "project-plans-preview.png")
                        .apply { parentFile?.mkdirs() }
                    ImageIO.write(
                        onNodeWithTag("ar-project-plans-pane").captureToImage().toAwtImage(),
                        "png",
                        screenshot,
                    )
                    assertTrue(screenshot.exists(), "项目计划区截图应落盘：${screenshot.absolutePath}")
                }
            } finally {
                Locale.setDefault(previousLocale)
            }
        }
    }
}
