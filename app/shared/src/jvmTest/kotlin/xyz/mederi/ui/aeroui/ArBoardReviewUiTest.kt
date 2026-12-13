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
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import xyz.mederi.core.contract.models.AddRequirementInput
import xyz.mederi.core.contract.AiCore
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.RequirementItemDto
import xyz.mederi.core.contract.models.RequirementReportDto
import xyz.mederi.core.contract.models.RequirementRevisionDto
import xyz.mederi.core.mock.MockAiCore
import xyz.mederi.plan.Plan
import xyz.mederi.plan.PlanStatus
import xyz.mederi.plan.PlanStore
import xyz.mederi.ui.aeroui.board.ArBoardView
import xyz.mederi.ui.aeroui.board.ArTaskDrawer
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArRequirementPlanReportUi
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * KD2 看板人工验收与卡内计划 / 汇报 UI 契约。
 *
 * UI 用例直接装配真 [ArBoardView] / [ArTaskDrawer]（Locale 中文，无假 UI 组件）；
 * 桥与写操作用例走真 [ArRealHost]（MederiAiCore + 临时 PlanStore / data.db），
 * 不注入假数据、不修改测试替身状态来伪造 core 结果。
 * 截图写 app/shared/build/reports/arui-board-review/。
 */
@OptIn(ExperimentalTestApi::class)
class ArBoardReviewUiTest {

    private companion object {
        const val CARD_ID = "req-kd2"
        const val REJECT_REASON = "验收未达标：登录页仍白屏"
        val t0 = 1_700_000_000_000L
    }

    private fun card(
        id: String = CARD_ID,
        title: String = "验收卡",
        status: ArRequirementStatus = ArRequirementStatus.DONE,
        review: ArRequirementReview? = null,
        reports: List<ArRequirementReport> = emptyList(),
    ) = ArRequirementItem(
        id = id,
        projectId = "ws",
        title = title,
        status = status,
        review = review,
        reports = reports,
    )

    private fun plan(
        id: String,
        title: String,
        status: String = "IN_PROGRESS",
        sessionId: String = "session-kd2",
        version: Int = 1,
    ) = ProjectPlanItem(id, title, version, status, "", t0, emptyList(), sessionId)

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.screenshot(tag: String) {
        val dir = File("build/reports/arui-board-review").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag(tag).captureToImage().toAwtImage(),
            "png",
            File(dir, "$tag.png"),
        )
    }

    private suspend fun until(predicate: () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    // ─────────────────────────── 看板徽标 + 通过 ───────────────────────────

    @Test
    fun doneCardPendingBadgeTurnsApprovedAfterApproveClick() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val current = mutableStateOf(card())
            val drawerCard = mutableStateOf<ArRequirementItem?>(current.value)
            val approvals = mutableListOf<String>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 1200.dp, height = 760.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-review-approve"),
                        ) {
                            ArBoardView(
                                workspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
                                requirements = listOf(current.value),
                                onBackToChat = {},
                                onAddRequirement = {},
                                onOpenRequirementDetail = { drawerCard.value = it },
                            )
                            ArTaskDrawer(
                                requirement = drawerCard.value,
                                onClose = { drawerCard.value = null },
                                onApproveRequirement = { id ->
                                    approvals.add(id)
                                    current.value = card(
                                        review = ArRequirementReview("APPROVED", "user", "2026-12-12T00:00:00Z"),
                                    )
                                    drawerCard.value = null
                                },
                            )
                        }
                    }
                }
                // 六泳道固定宽，DONE 列在窄测试窗之外：语义树存在即证明徽标已渲染。
                onNodeWithText("未人工审批").assertExists()
                runCatching { screenshot("ar-board-review-approve") }
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                runOnIdle {
                    assertEquals(listOf(CARD_ID), approvals)
                }
                onNodeWithText("已人工审批").assertExists()
                onNodeWithText("未人工审批").assertDoesNotExist()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 驳回原因必填 ───────────────────────────

    @Test
    fun rejectDialogRequiresReasonBeforeEmittingIntent() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val emitted = mutableListOf<ArWorkspaceIntent>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 760.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-reject-modal"),
                        ) {
                            ArTaskDrawer(
                                requirement = card(),
                                onClose = {},
                                onRejectRequirement = { id, reason ->
                                    emitted.add(ArWorkspaceIntent.RejectRequirement(id, reason))
                                },
                            )
                        }
                    }
                }
                onNodeWithTag("ar-task-reject-button").performScrollTo().assertHasClickAction().performClick()
                onNodeWithText("确认驳回").assertExists()
                onAllNodesWithText("填写驳回原因（必填）").assertCountEquals(2)
                onNodeWithTag("ar-task-reject-reason").assertIsDisplayed()
                onNodeWithText("确认驳回").assertIsNotEnabled()
                runOnIdle { assertTrue(emitted.isEmpty(), "空原因不得发请求") }
                onNodeWithTag("ar-task-reject-reason").performTextInput(REJECT_REASON)
                runCatching { screenshot("ar-board-reject-modal") }
                onNodeWithText("确认驳回").performClick()
                runOnIdle {
                    assertEquals(
                        listOf<ArWorkspaceIntent>(ArWorkspaceIntent.RejectRequirement(CARD_ID, REJECT_REASON)),
                        emitted,
                    )
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 被驳回标记与原因 ───────────────────────────

    @Test
    fun rejectedBacklogCardShowsMarkerAndDrawerReason() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val rejected = card(
                status = ArRequirementStatus.BACKLOG,
                review = ArRequirementReview("REJECTED", "user", "2026-12-12T00:00:00Z", REJECT_REASON),
            )
            val drawerCard = mutableStateOf<ArRequirementItem?>(null)
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 1200.dp, height = 760.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-review-rejected"),
                        ) {
                            ArBoardView(
                                workspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
                                requirements = listOf(rejected),
                                onBackToChat = {},
                                onAddRequirement = {},
                                onOpenRequirementDetail = { drawerCard.value = it },
                            )
                            ArTaskDrawer(requirement = drawerCard.value, onClose = { drawerCard.value = null })
                        }
                    }
                }
                onNodeWithText("被驳回").assertIsDisplayed()
                runCatching { screenshot("ar-board-review-rejected") }
                onNodeWithText("验收卡").performClick()
                onNodeWithText("驳回原因：$REJECT_REASON").assertIsDisplayed()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 卡内计划 / 汇报 ───────────────────────────

    @Test
    fun drawerListsLinkedPlansAndReportsWithHonestEmptyReport() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val plans = listOf(
                plan("p1", "已完成计划", status = "COMPLETED", sessionId = "s1", version = 2),
                plan("p2", "执行中计划", status = "IN_PROGRESS", sessionId = "s2"),
            )
            val detail = card(
                reports = listOf(
                    ArRequirementReport("汇报一", "汇报正文一", "2026-12-11T10:00:00Z"),
                    ArRequirementReport("汇报二", "汇报正文二", "2026-12-12T10:00:00Z"),
                ),
            )
            val openedPlans = mutableListOf<String>()
            val reportState = mutableStateOf<ArRequirementPlanReportUi?>(null)
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 780.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-review-plans"),
                        ) {
                            ArTaskDrawer(
                                requirement = card(status = ArRequirementStatus.IN_PROGRESS),
                                detail = detail,
                                onClose = {},
                                requirementPlans = plans,
                                planReport = reportState.value,
                                onOpenPlanDetail = { _, planId -> openedPlans.add(planId) },
                                onOpenPlanReport = { opened ->
                                    reportState.value = ArRequirementPlanReportUi(
                                        planId = opened.id,
                                        title = opened.title,
                                        content = if (opened.id == "p1") "计划汇报正文" else null,
                                        loading = false,
                                    )
                                },
                                onClosePlanReport = { reportState.value = null },
                            )
                        }
                    }
                }
                onNodeWithText("已完成计划").performScrollTo().assertIsDisplayed()
                onNodeWithText("执行中计划").performScrollTo().assertIsDisplayed()
                // 一个来自状态徽标、一个来自计划状态徽标（归档计划）。
                onAllNodesWithText("已完成").assertCountEquals(2)
                onNodeWithText("第 2 版").assertIsDisplayed()
                onNodeWithText("汇报一").assertExists()
                onNodeWithText("汇报二").assertExists()
                runCatching { screenshot("ar-board-review-plans") }

                onAllNodesWithText("查看汇报").assertCountEquals(2)
                onAllNodesWithText("查看汇报")[0].performClick()
                onNodeWithText("计划汇报正文").assertIsDisplayed()
                onNodeWithText("取消").performClick()
                onAllNodesWithText("查看汇报")[1].performClick()
                onNodeWithText("暂无汇报").assertIsDisplayed()
                onNodeWithText("取消").performClick()

                onNodeWithText("汇报一").performScrollTo().performClick()
                onNodeWithText("汇报正文一").assertIsDisplayed()
                onNodeWithText("取消").performClick()
                onNodeWithText("已完成计划").performClick()
                runOnIdle { assertEquals(listOf("p1"), openedPlans) }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 真桥：卡 ↔ 计划过滤 ───────────────────────────

    @Test
    fun requirementPlansBridgeFiltersByCardAndKeepsArchived() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2Bridge")
            val sessionId = host.createConversation(projectId)
            val paths = checkNotNull(host.core.runtimePaths)
            val store = PlanStore(projectId, paths.projectPlansRoot(projectId))

            fun savePlan(id: String, title: String, cardId: String?) {
                store.save(
                    Plan(
                        id = id,
                        projectId = projectId,
                        sessionId = sessionId,
                        title = title,
                        summary = "真计划摘要",
                        kanbanCardId = cardId,
                        status = PlanStatus.IN_PROGRESS,
                        createdAt = "2026-12-12T00:00:00Z",
                        subtasks = emptyList(),
                        agentMode = xyz.mederi.domain.model.AgentMode.APPROVAL,
                    ),
                )
            }

            savePlan("p-archived", "本卡归档计划", CARD_ID)
            store.archive("p-archived")
            savePlan("p-active", "本卡活跃计划", CARD_ID)
            savePlan("p-other", "他卡计划", "req-other")
            savePlan("p-unbound", "未绑定计划", null)

            val forCard = host.repository().getRequirementPlans(projectId, CARD_ID).getOrThrow()
            assertEquals(setOf("p-active", "p-archived"), forCard.map { it.id }.toSet())
            assertTrue(forCard.any { it.status == "COMPLETED" || it.status == "IN_PROGRESS" })
            assertTrue(host.repository().getRequirementPlans(projectId, "req-unused").getOrThrow().isEmpty())
            assertEquals(listOf("p-other"), host.repository().getRequirementPlans(projectId, "req-other").getOrThrow().map { it.id })
        }
    }

    // ─────────────────────────── 详情 DTO 汇报投影 ───────────────────────────

    @Test
    fun repositoryDetailExposesReportsAndReview() = runBlocking {
        val core = object : AiCore by MockAiCore() {
            override suspend fun getRequirementDetail(requirementId: String): Result<RequirementItemDto> =
                Result.success(
                    RequirementItemDto(
                        id = requirementId,
                        projectId = "ws",
                        type = "REQUIREMENT",
                        title = "有汇报的卡",
                        summary = "s",
                        detail = "d",
                        status = "DONE",
                        createdAt = t0,
                        updatedAt = t0,
                        revisions = listOf(RequirementRevisionDto(requirementId, "创建条目", t0, listOf("title"))),
                        reports = listOf(RequirementReportDto("汇报一", "汇报正文一", "2026-12-12T00:00:00Z", "s1")),
                        reviewStatus = "APPROVED",
                        reviewReviewer = "user",
                        reviewReviewedAt = "2026-12-12T01:00:00Z",
                    ),
                )
        }
        val detail = ArCoreRepository(core, TestPreferences()).getRequirementDetail(CARD_ID).getOrThrow()
        assertEquals("APPROVED", detail.review?.status)
        assertEquals("user", detail.review?.reviewer)
        assertEquals(listOf("汇报一"), detail.reports.map { it.title })
        assertEquals("汇报正文一", detail.reports.first().content)
        assertEquals("s1", detail.reports.first().sessionId)
    }

    // ─────────────────────────── VM：写操作经真仓储 └───────────────────────────

    @Test
    fun approveRejectAndBlankReasonGuardGoThroughRealRepository() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2Review")
            val created = host.core.addRequirement(
                projectId,
                AddRequirementInput(
                    type = "REQUIREMENT",
                    title = "验收流程卡",
                    summary = "",
                    detail = "",
                    status = "DONE",
                ),
            ).getOrThrow()
            val repo = host.repository()
            val vm = ArWorkspaceViewModel(repo)
            val toasts = mutableListOf<String>()
            val stateJob = launch { vm.uiState.collect {} }
            val effectJob = launch {
                vm.effects.collect { if (it is ArWorkspaceEffect.ShowToast) toasts.add(it.message) }
            }
            try {
                vm.processIntent(
                    ArWorkspaceIntent.OpenRequirementDetail(
                        card(id = created.id, title = created.title, status = ArRequirementStatus.DONE),
                    ),
                )
                until { vm.uiState.value.activeRequirementDrawer?.id == created.id }

                vm.processIntent(ArWorkspaceIntent.ApproveRequirement(created.id))
                until { vm.uiState.value.activeRequirementDrawer?.review?.status == "APPROVED" }
                val approved = host.core.getRequirementDetail(created.id).getOrThrow()
                assertEquals("APPROVED", approved.reviewStatus)
                assertEquals("user", approved.reviewReviewer)

                vm.processIntent(ArWorkspaceIntent.RejectRequirement(created.id, "   "))
                until { toasts.any { it == "驳回原因必填" } }
                assertEquals(
                    "APPROVED",
                    host.core.getRequirementDetail(created.id).getOrThrow().reviewStatus,
                    "空原因必须被 VM 守卫拦住，不发仓储请求",
                )

                vm.processIntent(ArWorkspaceIntent.RejectRequirement(created.id, REJECT_REASON))
                until {
                    val drawer = vm.uiState.value.activeRequirementDrawer
                    drawer?.status == ArRequirementStatus.BACKLOG && drawer.review?.status == "REJECTED"
                }
                val rejected = host.core.getRequirementDetail(created.id).getOrThrow()
                assertEquals("BACKLOG", rejected.status)
                assertEquals("REJECTED", rejected.reviewStatus)
                assertEquals(REJECT_REASON, rejected.reviewRejectionReason)
            } finally {
                stateJob.cancel()
                effectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun planReportWithoutAcceptanceReportShowsHonestEmptyState() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2EmptyReport")
            val sessionId = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                vm.processIntent(ArWorkspaceIntent.OpenRequirementPlanReport(plan("p-empty", "未完成计划", sessionId = sessionId)))
                until {
                    val state = vm.uiState.value.activeRequirementPlanReport
                    state?.planId == "p-empty" && !state.loading
                }
                val state = vm.uiState.value.activeRequirementPlanReport
                assertNotNull(state)
                assertTrue(state.content.isNullOrBlank(), "未完成计划无报告时应据实空态，不伪造正文")
                vm.processIntent(ArWorkspaceIntent.CloseRequirementPlanReport)
                until { vm.uiState.value.activeRequirementPlanReport == null }
            } finally {
                stateJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }
}

/** 设备级偏好最小替身（与 ArCoreRepositoryKanbanTest 同模式，仅承载宿主偏好读写入口）。 */
private class TestPreferences : ArAppPreferencesSource {
    private val _theme = MutableStateFlow(ArThemeMode.DARK)
    private val _language = MutableStateFlow("zh")
    private val _reducedMotion = MutableStateFlow(false)
    private val _lastProjectId = MutableStateFlow<String?>(null)
    override val theme: StateFlow<ArThemeMode> = _theme.asStateFlow()
    override val language: StateFlow<String> = _language.asStateFlow()
    override val reducedMotion: StateFlow<Boolean> = _reducedMotion.asStateFlow()
    override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
    override suspend fun setTheme(theme: ArThemeMode) { _theme.value = theme }
    override suspend fun setLanguage(language: String) { _language.value = language }
    override suspend fun setReducedMotion(enabled: Boolean) { _reducedMotion.value = enabled }
    override suspend fun setLastProjectId(projectId: String?) { _lastProjectId.value = projectId }
}
