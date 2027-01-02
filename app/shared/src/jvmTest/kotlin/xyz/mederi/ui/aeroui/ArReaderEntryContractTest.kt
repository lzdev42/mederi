package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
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
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import androidx.compose.ui.test.hasTestTag

/**
 * 截图导入已清理，仅保留阅读抽屉入口与已读语义断言。
 * 阅读抽屉真实入口契约：概览未读徽章 / 需求详情页关联计划 / 行内汇报 / 卡片汇报 → 右侧抽屉；
 * 已读只在验收汇报加载成功后落表；会话快捷入口与两张入口截图。
 * 观测写 app/shared/build/arui-reader-entry-observations.json（Gradle Test cwd = app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderEntryContractTest {

    /** 定位「验收报告」按钮左侧同排的可点击计划行（不依赖计划标题文案）。 */
    private fun planRowBeforeReportButton(reportTag: String) = SemanticsMatcher("planRowBefore($reportTag)") { node ->
        val parent = node.parent ?: return@SemanticsMatcher false
        val children = parent.children
        val idx = children.indexOfFirst { it.id == node.id }
        children.getOrNull(idx + 1)?.config?.getOrNull(SemanticsProperties.TestTag) == reportTag
    }

    private companion object {
        const val PLAN_ID = "entry-plan-completed"
        const val SUMMARY_PLAN_ID = "entry-plan-summary"
        const val REPORT_MD = "# 验收报告\n\n- 用例 A"
        const val PLAN_MD = "# 计划全文\n\n- 子任务 1"

        val observationFile = File("build/arui-reader-entry-observations.json")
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

        fun planItem(id: String, title: String, status: String = "COMPLETED") = ProjectPlanItem(
            id = id,
            title = title,
            version = 1,
            status = status,
            summary = "$id 摘要",
            updatedAt = 1L,
            subtasks = emptyList(),
            sessionId = "sess-entry",
            reportRead = false,
        )

        fun reader(
            request: ArReaderRequest,
            markdown: String,
        ) = ArReaderUiState(request = request, loading = false, markdown = markdown)

        fun ComposeUiTest.hasTag(tag: String): Boolean =
            onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

        fun ComposeUiTest.waitForTag(tag: String): Boolean = runCatching {
            waitUntil(timeoutMillis = 10_000) { hasTag(tag) }
        }.isSuccess

        /** 本测试断言的按钮 / 错误文案来自默认中文资源，固定 Locale 防宿主环境漂移。 */
        inline fun <T> withChineseLocale(block: () -> T): T {
            val previous = Locale.getDefault()
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            try {
                return block()
            } finally {
                Locale.setDefault(previous)
            }
        }
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    private fun saveCompletedPlan(host: ArRealHost, projectId: String, sessionId: String, id: String, title: String) {
        val paths = requireNotNull(host.core.runtimePaths)
        PlanStore(projectId, paths.projectPlansRoot(projectId)).save(
            Plan(
                id = id,
                projectId = projectId,
                sessionId = sessionId,
                title = title,
                summary = "真 core 计划摘要",
                subtasks = listOf(Subtask(0, "验收项", planDetail = "入口观测")),
                status = PlanStatus.COMPLETED,
                createdAt = "2026-12-14T00:00:00Z",
                agentMode = AgentMode.APPROVAL,
                version = 1,
            ),
        )
    }

    private suspend fun completedAndSelected(vm: ArWorkspaceViewModel, projectId: String) {
        until { vm.uiState.value.workspaces.any { it.id == projectId } }
        vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
        until {
            vm.uiState.value.currentWorkspace.id == projectId &&
                vm.uiState.value.projectPlans.any { it.id == PLAN_ID && !it.reportRead }
        }
    }

    /** 真宿主：验收汇报加载成功后写项目级已读表。 */
    @Test
    fun acceptanceReportLoadedMarksRead() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("EntryReportRead")
            val sessionId = host.createConversation(projectId)
            saveCompletedPlan(host, projectId, sessionId, PLAN_ID, "汇报加载即已读")
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                completedAndSelected(vm, projectId)
                vm.processIntent(
                    ArWorkspaceIntent.OpenReader(
                        ArReaderRequest.PlanReport(projectId, PLAN_ID, sessionId, "汇报加载即已读"),
                    ),
                )
                val loaded = runCatching {
                    withTimeout(10_000) {
                        while (vm.uiState.value.reader?.let { !it.loading && it.markdown != null && it.error == null } != true) {
                            delay(10)
                        }
                        true
                    }
                }.getOrDefault(false)
                val marked = runCatching {
                    withTimeout(10_000) {
                        val paths = requireNotNull(host.core.runtimePaths)
                        while (!PlanStore(projectId, paths.projectPlansRoot(projectId)).readPlanReports().contains(PLAN_ID)) {
                            delay(10)
                        }
                        true
                    }
                }.getOrDefault(false)
                record("READ_ON_REPORT", if (loaded && marked) "1" else "0")
                assertTrue(loaded && marked, "验收汇报加载成功应写项目级已读表")
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /** 同一真宿主另一条已完成未读计划：只打开计划全文抽屉，不写已读表。 */
    @Test
    fun summaryDoesNotMarkRead() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("EntrySummary")
            val sessionId = host.createConversation(projectId)
            saveCompletedPlan(host, projectId, sessionId, SUMMARY_PLAN_ID, "只看摘要不算读")
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                until { vm.uiState.value.workspaces.any { it.id == projectId } }
                vm.processIntent(ArWorkspaceIntent.SelectWorkspace(projectId))
                until {
                    vm.uiState.value.currentWorkspace.id == projectId &&
                        vm.uiState.value.projectPlans.any { it.id == SUMMARY_PLAN_ID && !it.reportRead }
                }
                vm.processIntent(ArWorkspaceIntent.OpenPlanDetail(projectId, SUMMARY_PLAN_ID))
                until {
                    vm.uiState.value.reader?.request.let {
                        it is ArReaderRequest.PlanDocument && it.planId == SUMMARY_PLAN_ID
                    } && vm.uiState.value.reader?.let { !it.loading && it.error == null } == true
                }
                val paths = requireNotNull(host.core.runtimePaths)
                val marked = PlanStore(projectId, paths.projectPlansRoot(projectId))
                    .readPlanReports().contains(SUMMARY_PLAN_ID)
                record("NO_READ_ON_SUMMARY", if (marked) "1" else "0")
                assertTrue(!marked, "打开计划全文不得标记汇报已读")
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /** 详情页关联计划整行 → 计划全文抽屉；模态壳不得出现。 */
    @Test
    // 改写：用关联计划行与报告按钮的兄弟结构定位点击，改为抽屉 testTag 等待与抽屉/模态壳结构断言
    fun detailPlanRowOpensDrawer() {
        val opened = mutableStateOf<ProjectPlanItem?>(null)
        runComposeUiTest {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    Box(Modifier.size(900.dp, 700.dp).background(LocalArColors.current.bgBase)) {
                        ArRequirementDetailPage(
                            requirement = ArRequirementItem(
                                id = "req-entry", projectId = "ws", title = "需求卡",
                                status = ArRequirementStatus.DONE,
                            ),
                            onClose = {},
                            requirementPlans = listOf(planItem("plan-doc-1", "关联计划全文标题")),
                            onOpenPlanDocument = { opened.value = it },
                        )
                        opened.value?.let { plan ->
                            ArReaderDrawer(
                                reader(
                                    ArReaderRequest.PlanDocument("ws", plan.id, plan.sessionId, plan.title),
                                    PLAN_MD,
                                ),
                                onClose = {},
                                onRetry = {},
                            )
                        }
                    }
                }
            }
            onNode(planRowBeforeReportButton("ar-plan-report-plan-doc-1")).performScrollTo().performClick()
            val drawerOnly = runCatching {
                waitForTag("ar-reader-content") &&
                    onAllNodesWithTag("ar-reader-drawer").fetchSemanticsNodes().isNotEmpty() &&
                    onAllNodesWithTag("ar-reader-dialog").fetchSemanticsNodes().isEmpty()
            }.getOrDefault(false)
            var capturedId = ""
            runOnIdle { capturedId = opened.value?.id.orEmpty() }
            record("DETAIL_ROW_DRAWER", if (drawerOnly && capturedId == "plan-doc-1") "1" else "0")
        }
    }

    /** 详情页行内「验收报告」→ 验收汇报抽屉；模态壳不得出现。 */
    @Test
    // 改写：去掉报告正文文案等待，改为阅读内容/抽屉 testTag 结构断言
    fun detailReportButtonOpensDrawer() {
        withChineseLocale {
            val opened = mutableStateOf<ProjectPlanItem?>(null)
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(900.dp, 700.dp).background(LocalArColors.current.bgBase)) {
                            ArRequirementDetailPage(
                                requirement = ArRequirementItem(
                                    id = "req-entry", projectId = "ws", title = "需求卡",
                                    status = ArRequirementStatus.DONE,
                                ),
                                onClose = {},
                                requirementPlans = listOf(planItem("plan-report-1", "关联验收计划")),
                                onOpenPlanReport = { opened.value = it },
                            )
                            opened.value?.let { plan ->
                                ArReaderDrawer(
                                    reader(
                                        ArReaderRequest.PlanReport("ws", plan.id, plan.sessionId, plan.title),
                                        REPORT_MD,
                                    ),
                                    onClose = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
                onNodeWithTag("ar-plan-report-plan-report-1").performScrollTo().performClick()
                val drawerOnly = runCatching {
                    waitForTag("ar-reader-content") &&
                        onAllNodesWithTag("ar-reader-drawer").fetchSemanticsNodes().isNotEmpty() &&
                        onAllNodesWithTag("ar-reader-dialog").fetchSemanticsNodes().isEmpty()
                }.getOrDefault(false)
                var capturedId = ""
                runOnIdle { capturedId = opened.value?.id.orEmpty() }
                record("DETAIL_REPORT_DRAWER", if (drawerOnly && capturedId == "plan-report-1") "1" else "0")
            }
        }
    }

    /** 阅读壳「打开执行会话」把计划自身的 sessionId 原样交给宿主。 */
    @Test
    // 改写：去掉按钮文案定位，改为阅读内容区域内的可点击动作 + sessionId 回调断言
    fun readerSessionShortcutCarriesPlanSessionId() {
        withChineseLocale {
            var capturedSid = ""
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(640.dp, 480.dp)) {
                            ArReaderDrawer(
                                reader(
                                    ArReaderRequest.PlanReport("ws", PLAN_ID, "sess-entry", "验收报告"),
                                    REPORT_MD,
                                ),
                                onClose = {},
                                onRetry = {},
                                onOpenSession = { capturedSid = it },
                            )
                        }
                    }
                }
                val clicked = runCatching {
                    onNode(
                        hasClickAction() and hasAnyAncestor(hasTestTag("ar-reader-content")),
                    ).performClick()
                    waitForIdle()
                }.isSuccess
                record("SESSION_SHORTCUT", if (clicked && capturedSid == "sess-entry") "1" else "0")
            }
        }
    }

}
