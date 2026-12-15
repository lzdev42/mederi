package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.bridge.MederiAiCore
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectPlanSubtaskItem
import xyz.mederi.domain.model.AgentMode
import xyz.mederi.domain.model.EventType
import xyz.mederi.domain.model.MederiEvent
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.plan.Subtask
import xyz.mederi.plan.SubtaskStatus
import xyz.mederi.plan.VerificationSpec
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArProjectPane
import xyz.mederi.ui.aeroui.workspace.ArSessionOverviewPane
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * ST4 项目概览「执行中的计划」= 项目级 todo：保留可展开子任务行与已完成计数，随 core PLAN_PROGRESS
 * 事件实时刷新；会话概览不再渲染计划手风琴（能力真·挪走）。已读/未读完成、作废过滤与未读徽章口径
 * 由 ArPlanReportReadPaneTest 单独覆盖；本类仍守现有展开、计数、空态与事件刷新回归。
 */
@OptIn(ExperimentalTestApi::class)
class ArProjectPaneExecutingPlansTest {

    private companion object {
        const val LIVE_PLAN = "plan-st4-live"
        const val DONE_PLAN = "plan-st4-done"
        const val VOID_PLAN = "plan-st4-void"
        const val PANE_TAG = "ar-executing-plans-pane"
    }

    private val workspace = ArWorkspaceItem(id = "ws-st4", name = "ST4", path = "/tmp/st4")

    private fun plan(
        id: String,
        title: String,
        status: String,
        subtasks: List<ProjectPlanSubtaskItem>,
        reportRead: Boolean = false,
    ) =
        ProjectPlanItem(
            id = id,
            title = title,
            version = 1,
            status = status,
            summary = "$title summary",
            updatedAt = 10,
            subtasks = subtasks,
            sessionId = "session-st4",
            reportRead = reportRead,
        )

    private val livePlan = plan(
        id = LIVE_PLAN,
        title = "执行中计划卡",
        status = "IN_PROGRESS",
        subtasks = listOf(
            ProjectPlanSubtaskItem(0, "契约同步", "COMPLETED"),
            ProjectPlanSubtaskItem(1, "事件重拉", "PENDING"),
        ),
    )

    private fun withPane(plans: List<ProjectPlanItem>, block: ComposeUiTest.() -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArProjectPane(
                            workspace = workspace,
                            currentSessionId = null,
                            requirements = emptyList(),
                            documents = emptyList(),
                            sessions = emptyList(),
                            projectPlans = plans,
                            onOpenBoard = {},
                            onSelectDoc = {},
                            onSelectSession = {},
                            onCollapse = {},
                            modifier = Modifier.fillMaxSize().testTag(PANE_TAG),
                        )
                    }
                }
                block()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    private fun ComposeUiTest.capture(label: String) {
        val dir = File("build/reports/arui-executing-plans").apply { mkdirs() }
        val screenshot = File(dir, "$label.png")
        ImageIO.write(
            onNodeWithTag(PANE_TAG).captureToImage().toAwtImage(),
            "png",
            screenshot,
        )
        check(screenshot.exists()) { "项目面板截图应落盘：${screenshot.absolutePath}" }
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    /** 真 core 的会话事件总线：经私有字段注入，模拟 PLAN_PROGRESS(子任务状态变化)。 */
    private suspend fun emitPlanProgress(core: MederiAiCore, sessionId: String, planId: String) {
        val mederiField = MederiAiCore::class.java.getDeclaredField("mederi").apply { isAccessible = true }
        val mederi = mederiField.get(core)
        val managerField = mederi.javaClass.getDeclaredField("sessionManager").apply { isAccessible = true }
        val manager = managerField.get(mederi)
        val busField = manager.javaClass.getDeclaredField("eventBus").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val bus = busField.get(manager) as MutableSharedFlow<MederiEvent>
        bus.emit(
            MederiEvent(
                type = EventType.PLAN_PROGRESS,
                sessionId = sessionId,
                payload = mapOf("planId" to planId, "action" to "subtask-updated"),
                timestamp = "2026-12-12T00:00:00Z",
            ),
        )
    }

    private fun corePlan(
        id: String,
        title: String,
        status: PlanStatus,
        projectId: String,
        sessionId: String,
        subtasks: List<Subtask>,
    ) = Plan(
        id = id,
        projectId = projectId,
        sessionId = sessionId,
        title = title,
        summary = "$title summary",
        subtasks = subtasks,
        status = status,
        createdAt = "2026-12-12T00:00:00Z",
        agentMode = AgentMode.APPROVAL,
        version = 1,
    )

    private fun subtask(index: Int, name: String, status: SubtaskStatus) = Subtask(
        index = index,
        name = name,
        planDetail = "$name detail",
        status = status,
        verification = VerificationSpec(""),
    )

    @Test
    fun ST4_project_pane_todo_filters_terminal_plans_and_expands_subtasks() {
        withPane(
            listOf(
                livePlan,
                plan(DONE_PLAN, "已完成计划", "COMPLETED", emptyList(), reportRead = true),
                plan(VOID_PLAN, "已作废计划", "VOIDED", emptyList()),
            ),
        ) {
            onNodeWithText("执行中的计划").assertIsDisplayed()
            onNodeWithText("1 项").assertIsDisplayed()
            onNodeWithText("执行中计划卡").assertIsDisplayed()
            onNodeWithText("已完成计划").assertDoesNotExist()
            onNodeWithText("已作废计划").assertDoesNotExist()
            onNodeWithText("当前没有执行中的计划").assertDoesNotExist()
            capture("executing-plans-collapsed")

            onNodeWithTag("ar_executing_plan_toggle_$LIVE_PLAN").performClick()
            onNodeWithText("已完成 1/2").assertIsDisplayed()
            onNodeWithText("1. 契约同步").assertIsDisplayed()
            onNodeWithText("2. 事件重拉").assertIsDisplayed()
            capture("executing-plans-expanded")
        }
    }

    @Test
    fun ST4_project_pane_todo_honest_empty_state() {
        withPane(listOf(plan(DONE_PLAN, "已完成计划", "COMPLETED", emptyList(), reportRead = true))) {
            onNodeWithText("执行中的计划").assertIsDisplayed()
            onNodeWithText("0 项").assertIsDisplayed()
            onNodeWithText("当前没有执行中的计划").assertIsDisplayed()
        }
    }

    @Test
    fun ST4_project_pane_todo_follows_plan_progress_event() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("ExecutingPlans")
            val sessionId = host.createConversation(projectId)
            val paths = requireNotNull(host.core.runtimePaths)
            val store = PlanStore(projectId, paths.projectPlansRoot(projectId))
            val live = corePlan(
                id = LIVE_PLAN,
                title = "执行中计划卡",
                status = PlanStatus.IN_PROGRESS,
                projectId = projectId,
                sessionId = sessionId,
                subtasks = listOf(subtask(0, "契约同步", SubtaskStatus.COMPLETED), subtask(1, "事件重拉", SubtaskStatus.PENDING)),
            )
            store.save(live)
            store.save(corePlan(DONE_PLAN, "已完成计划", PlanStatus.COMPLETED, projectId, sessionId, emptyList()))
            store.save(corePlan(VOID_PLAN, "已作废计划", PlanStatus.VOIDED, projectId, sessionId, emptyList()))
            store.markPlanReportRead(DONE_PLAN)

            val observed = MutableStateFlow<List<ProjectPlanItem>>(emptyList())
            val collector = CoroutineScope(Dispatchers.Default + SupervisorJob()).launch {
                host.repository().observeProjectPlans(projectId).collect { plans -> observed.value = plans }
            }
            val previous = Locale.getDefault()
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            try {
                until { observed.value.size == 3 }
                // 仓储直通过该项目的事件驱动流：首帧是全量，UI 侧只挑未完结的一条
                assertEquals(3, observed.value.size)
                runDesktopComposeUiTest(width = 280, height = 800) {
                    setContent {
                        ArTheme(ArThemeMode.DARK) {
                            val plans by observed.collectAsState()
                            ArProjectPane(
                                workspace = workspace,
                                currentSessionId = null,
                                requirements = emptyList(),
                                documents = emptyList(),
                                sessions = emptyList(),
                                projectPlans = plans,
                                onOpenBoard = {},
                                onSelectDoc = {},
                                onSelectSession = {},
                                onCollapse = {},
                                modifier = Modifier.fillMaxSize().testTag(PANE_TAG),
                            )
                        }
                    }
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("执行中计划卡").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithText("1 项").assertIsDisplayed()
                    onNodeWithTag("ar_executing_plan_toggle_$LIVE_PLAN").performClick()
                    onNodeWithText("已完成 1/2").assertIsDisplayed()

                    store.save(live.copy(subtasks = live.subtasks.map { it.copy(status = SubtaskStatus.COMPLETED) }))
                    runOnIdle {
                        runBlocking { emitPlanProgress(host.core, sessionId, LIVE_PLAN) }
                    }
                    waitUntil(timeoutMillis = 10_000) {
                        onAllNodesWithText("已完成 2/2").fetchSemanticsNodes().isNotEmpty()
                    }
                    onNodeWithText("已完成 2/2").assertIsDisplayed()
                    onNodeWithText("已完成计划").assertDoesNotExist()
                    onNodeWithText("已作废计划").assertDoesNotExist()
                }
            } finally {
                Locale.setDefault(previous)
                // 等观察协程真正退出再 close 真宿主，避免临时目录删除后残留读取报 SQLITE_CANTOPEN
                collector.cancelAndJoin()
            }
        }
    }

    @Test
    fun ST4_session_overview_does_not_render_plan_accordion() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 300, height = 700) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArSessionOverviewPane(
                            session = null,
                            agentJobs = emptyList(),
                            expandedRowId = "plans",
                            usedTokens = 0,
                            maxTokens = 0,
                            thresholdPercent = 75,
                            bgTasks = emptyList(),
                            plans = listOf(
                                ArPlanOverviewItem(
                                    id = LIVE_PLAN,
                                    title = "执行中计划卡",
                                    version = 1,
                                    subtasks = listOf(ArSubtaskOverview(0, "契约同步")),
                                ),
                            ),
                            documents = emptyList(),
                            todos = emptyList(),
                            mcps = emptyList(),
                            skills = emptyList(),
                            rawMessages = emptyList(),
                            expandedRawSeqs = emptySet(),
                            onToggleRow = {},
                            onChangeThreshold = {},
                            onOpenCompact = {},
                            onToggleMcp = {},
                            onRemoveSkill = {},
                            onToggleRaw = {},
                            onStopBgTask = {},
                            onCancelAgentJob = {},
                            onSelectDoc = {},
                            onCollapse = {},
                        )
                    }
                }
                onNodeWithText("计划与子步骤").assertDoesNotExist()
                onNodeWithText("执行中计划卡").assertDoesNotExist()
                onNodeWithText("契约同步").assertDoesNotExist()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }
}
