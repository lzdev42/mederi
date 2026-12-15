package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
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
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.components.ArReaderDialog
import xyz.mederi.ui.aeroui.components.ArReaderDrawer
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderShell
import xyz.mederi.ui.aeroui.mvi.ArReaderUiState
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import xyz.mederi.ui.aeroui.workspace.ArProjectPane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 阅读外壳真实入口契约：概览未读徽章 → 模态；需求详情页关联计划 / 行内汇报 / 卡片汇报 → 抽屉；
 * 已读只在验收汇报加载成功后落表；会话快捷入口与两张入口截图。
 * 观测写 app/shared/build/arui-reader-entry-observations.json（Gradle Test cwd = app/shared/）。
 */
@OptIn(ExperimentalTestApi::class)
class ArReaderEntryContractTest {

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
            shell: ArReaderShell = ArReaderShell.DRAWER,
        ) = ArReaderUiState(request = request, shell = shell, loading = false, markdown = markdown)

        fun ComposeUiTest.hasText(text: String): Boolean =
            onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()

        fun ComposeUiTest.waitForText(text: String): Boolean = runCatching {
            waitUntil(timeoutMillis = 10_000) { hasText(text) }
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

    /** 概览未读徽章可点，回调查出的正是该计划，并由宿主驱动模态阅读壳展示验收汇报。 */
    @Test
    fun paneUnreadBadgeOpensModalReport() {
        withChineseLocale {
            val opened = mutableStateOf<ProjectPlanItem?>(null)
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(420.dp, 700.dp)) {
                            ArProjectPane(
                                workspace = ArWorkspaceItem(id = "ws", name = "项目", path = "/tmp/ws"),
                                currentSessionId = null,
                                requirements = emptyList(),
                                documents = emptyList(),
                                sessions = emptyList(),
                                projectPlans = listOf(planItem(PLAN_ID, "已完成计划")),
                                onOpenPlanReport = { opened.value = it },
                                onOpenBoard = {},
                                onSelectDoc = {},
                                onSelectSession = {},
                                onCollapse = {},
                            )
                            opened.value?.let { plan ->
                                ArReaderDialog(
                                    reader(
                                        ArReaderRequest.PlanReport("ws", plan.id, plan.sessionId, plan.title),
                                        REPORT_MD,
                                        ArReaderShell.MODAL,
                                    ),
                                    onClose = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
                onNodeWithTag("ar-plan-report-unread-$PLAN_ID").performClick()
                val rendered = runCatching {
                    waitForText("验收报告") && hasText("用例 A") &&
                        onAllNodesWithTag("ar-reader-dialog").fetchSemanticsNodes().isNotEmpty() &&
                        onAllNodesWithTag("ar-reader-drawer").fetchSemanticsNodes().isEmpty()
                }.getOrDefault(false)
                var capturedId = ""
                runOnIdle { capturedId = opened.value?.id.orEmpty() }
                record("PANE_BADGE_OPENS", if (rendered && capturedId == PLAN_ID) "1" else "0")
            }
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
                        ArReaderShell.MODAL,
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

    /** 同一真宿主另一条已完成未读计划：只打开人话摘要，不写已读表。 */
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
                    vm.uiState.value.planDetail?.planId == SUMMARY_PLAN_ID &&
                        vm.uiState.value.planDetail?.loading == false
                }
                val paths = requireNotNull(host.core.runtimePaths)
                val marked = PlanStore(projectId, paths.projectPlansRoot(projectId))
                    .readPlanReports().contains(SUMMARY_PLAN_ID)
                record("NO_READ_ON_SUMMARY", if (marked) "1" else "0")
                assertTrue(!marked, "打开摘要不得标记汇报已读")
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    /** 详情页关联计划整行 → 计划全文抽屉；模态壳不得出现。 */
    @Test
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
            onNodeWithText("关联计划全文标题").performScrollTo().performClick()
            val drawerOnly = runCatching {
                waitForText("子任务 1") &&
                    onAllNodesWithTag("ar-reader-drawer").fetchSemanticsNodes().isNotEmpty() &&
                    onAllNodesWithTag("ar-reader-dialog").fetchSemanticsNodes().isEmpty()
            }.getOrDefault(false)
            var capturedId = ""
            runOnIdle { capturedId = opened.value?.id.orEmpty() }
            record("DETAIL_ROW_DRAWER", if (drawerOnly && capturedId == "plan-doc-1") "1" else "0")
        }
    }

    /** 详情页行内「查看汇报」→ 验收汇报抽屉；模态壳不得出现。 */
    @Test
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
                onNodeWithText("查看汇报").performScrollTo().performClick()
                val drawerOnly = runCatching {
                    waitForText("用例 A") &&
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
    fun readerSessionShortcutCarriesPlanSessionId() {
        withChineseLocale {
            var capturedSid = ""
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(640.dp, 480.dp)) {
                            ArReaderDialog(
                                reader(
                                    ArReaderRequest.PlanReport("ws", PLAN_ID, "sess-entry", "验收报告"),
                                    REPORT_MD,
                                    ArReaderShell.MODAL,
                                ),
                                onClose = {},
                                onRetry = {},
                                onOpenSession = { capturedSid = it },
                            )
                        }
                    }
                }
                val clicked = runCatching {
                    onNodeWithText("打开执行会话").performClick()
                    waitForIdle()
                }.isSuccess
                record("SESSION_SHORTCUT", if (clicked && capturedSid == "sess-entry") "1" else "0")
            }
        }
    }

    /** 两张入口截图：详情页 + 抽屉、概览未读徽章点开 + 模态。 */
    @Test
    fun captureEntryScreenshots() {
        val detailShot = runCatching {
            var saved = false
            withChineseLocale {
                val opened = mutableStateOf<ProjectPlanItem?>(null)
                runComposeUiTest {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            Box(
                                Modifier.size(900.dp, 700.dp)
                                    .background(LocalArColors.current.bgBase)
                                    .testTag("entry-detail-shot-root"),
                            ) {
                                ArRequirementDetailPage(
                                    requirement = ArRequirementItem(
                                        id = "req-entry", projectId = "ws", title = "需求卡",
                                        status = ArRequirementStatus.DONE,
                                    ),
                                    onClose = {},
                                    requirementPlans = listOf(planItem(PLAN_ID, "已完成计划")),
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
                    onNodeWithText("查看汇报").performScrollTo().performClick()
                    waitForText("用例 A")
                    val shot = File("build/reports/arui-reader", "entry-detail-drawer.png")
                        .apply { parentFile?.mkdirs() }
                    ImageIO.write(
                        onNodeWithTag("entry-detail-shot-root").captureToImage().toAwtImage(),
                        "png", shot,
                    )
                    saved = shot.exists()
                }
            }
            saved
        }.getOrDefault(false)

        val paneShot = runCatching {
            var saved = false
            val opened = mutableStateOf<ProjectPlanItem?>(null)
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(Modifier.size(420.dp, 700.dp)) {
                            ArProjectPane(
                                workspace = ArWorkspaceItem(id = "ws", name = "项目", path = "/tmp/ws"),
                                currentSessionId = null,
                                requirements = emptyList(),
                                documents = emptyList(),
                                sessions = emptyList(),
                                projectPlans = listOf(planItem(PLAN_ID, "已完成计划")),
                                onOpenPlanReport = { opened.value = it },
                                onOpenBoard = {},
                                onSelectDoc = {},
                                onSelectSession = {},
                                onCollapse = {},
                            )
                            opened.value?.let { plan ->
                                ArReaderDialog(
                                    reader(
                                        ArReaderRequest.PlanReport("ws", plan.id, plan.sessionId, plan.title),
                                        REPORT_MD,
                                        ArReaderShell.MODAL,
                                    ),
                                    onClose = {},
                                    onRetry = {},
                                )
                            }
                        }
                    }
                }
                onNodeWithTag("ar-plan-report-unread-$PLAN_ID").performClick()
                waitForText("用例 A")
                val shot = File("build/reports/arui-reader", "entry-pane-modal.png")
                    .apply { parentFile?.mkdirs() }
                ImageIO.write(
                    onNodeWithTag("ar-reader-dialog").captureToImage().toAwtImage(),
                    "png", shot,
                )
                saved = shot.exists()
            }
            saved
        }.getOrDefault(false)

        record("ENTRY_SHOT", if (detailShot && paneShot) "1" else "0")
        assertTrue(detailShot && paneShot, "两张入口截图均需落盘")
    }
}
