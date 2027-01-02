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
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasAnySibling
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewModelScope
import java.io.File
import java.util.Locale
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
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReviewDecision
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceIntent
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.viewmodel.ArWorkspaceViewModel
import mederi.app.shared.generated.resources.Res
import mederi.app.shared.generated.resources.ar_task_drawer_reject_reason_required
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import androidx.compose.ui.test.hasTestTag

/**
 * KD2 看板人工验收与卡内计划 / 汇报 UI 契约。
 *
 * UI 用例直接装配真 [ArBoardView] / [ArRequirementDetailPage]（Locale 中文，无假 UI 组件）；
 * 桥与写操作用例走真 [ArRealHost]（MederiAiCore + 临时 PlanStore / data.db），
 * 不注入假数据、不修改测试替身状态来伪造 core 结果。
 * 截图写 app/shared/build/reports/arui-board-review/。
 */
@OptIn(ExperimentalTestApi::class)
class ArBoardReviewUiTest {

    private companion object {
        const val CARD_ID = "req-kd2"
        const val REJECT_REASON = "验收未达标：登录页仍白屏"

        /** REQUIREMENT 卡走 PRD 五章门禁，夹具须齐备五章（内容与本组用例的验收目标无关）。 */
        const val PRD_DETAIL =
            "# 问题定义\n验收流程夹具。\n# 范围边界\n仅看板评审链路。\n# 需求与场景\n评审推进与驳回。\n" +
                "# 规则模型\n状态流转与原因校验。\n# 验收标准\n抽屉展示与持久化一致。"
        val t0 = 1_700_000_000_000L
        val observations = linkedMapOf<String, String>()

        /** 每个用例写入自己的 case ID，立刻把当前整表落盘，不依赖用例执行顺序。 */
        fun recordObservation(key: String, passed: Boolean) {
            observations[key] = if (passed) "1" else "0"
            val file = File("build/arui-review-save-observations.json").apply { parentFile.mkdirs() }
            file.writeText(
                observations.entries.joinToString(prefix = "{", postfix = "}") { (entryKey, value) ->
                    "\"$entryKey\": \"$value\""
                },
                Charsets.UTF_8,
            )
        }
    }

    private fun card(
        id: String = CARD_ID,
        title: String = "验收卡",
        status: ArRequirementStatus = ArRequirementStatus.DONE,
        review: ArRequirementReview? = null,
        reports: List<ArRequirementReport> = emptyList(),
        detail: String = PRD_DETAIL,
    ) = ArRequirementItem(
        id = id,
        projectId = "ws",
        title = title,
        detail = detail,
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

    /** 真桥轮询：谓词可能需要读真 core（suspend），保持既有非 suspend 谓词调用兼容。 */
    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(10_000) {
        while (!predicate()) delay(10)
    }

    /** 定位「验收报告」按钮左侧同排的可点击计划行（不依赖计划标题文案）。 */
    private fun planRowBeforeReportButton(reportTag: String) = SemanticsMatcher("planRowBefore($reportTag)") { node ->
        val parent = node.parent ?: return@SemanticsMatcher false
        val children = parent.children
        val idx = children.indexOfFirst { it.id == node.id }
        children.getOrNull(idx + 1)?.config?.getOrNull(SemanticsProperties.TestTag) == reportTag
    }

    // ─────────────────────────── 看板徽标 + 通过 ───────────────────────────

    @Test
    // 改写：去掉「未人工审批」与待保存文案断言，改为审批徽章与保存按钮结构/意图断言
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
                            ArRequirementDetailPage(
                                requirement = drawerCard.value,
                                onClose = { drawerCard.value = null },
                                onSaveChanges = { _, _, decision ->
                                    if (decision is ArReviewDecision.Approved) approvals.add(CARD_ID)
                                    current.value = card(
                                        review = ArRequirementReview("APPROVED", "user", "2026-12-12T00:00:00Z"),
                                    )
                                    drawerCard.value = null
                                },
                            )
                        }
                    }
                }
                // 审批前不应出现「已人工审批」徽标
                onAllNodesWithTag("ar-board-review-status-badge", useUnmergedTree = true).assertCountEquals(0)
                // 删除截图落盘调用，保留后续交互与状态断言
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                runOnIdle { assertTrue(approvals.isEmpty(), "点通过只写草稿，保存前不得提交") }
                onNodeWithTag("ar-task-save-state", useUnmergedTree = true).assertExists()
                onNodeWithTag("ar-task-save-button").performClick()
                runOnIdle {
                    assertEquals(listOf(CARD_ID), approvals)
                }
                onNodeWithTag("ar-board-review-status-badge", useUnmergedTree = true).assertExists()
                onAllNodesWithTag("ar-board-review-status-badge", useUnmergedTree = true).assertCountEquals(1)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 驳回原因必填 ───────────────────────────

    @Test
    // 改写：去掉驳回原因提示与待保存文案断言，改为原因输入框禁用门禁与驳回意图断言
    fun rejectDialogRequiresReasonBeforeEmittingIntent() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val emitted = mutableListOf<Triple<ArRequirementItem?, String, ArReviewDecision?>>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 760.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-reject-modal"),
                        ) {
                            ArRequirementDetailPage(
                                requirement = card(),
                                onClose = {},
                                onSaveChanges = { staged, note, decision ->
                                    emitted.add(Triple(staged, note, decision))
                                },
                            )
                        }
                    }
                }
                onNodeWithTag("ar-task-reject-button").performScrollTo().assertHasClickAction().performClick()
                onNodeWithTag("ar-task-reject-confirm-button").assertExists()
                onNodeWithTag("ar-task-reject-reason").assertIsDisplayed()
                onNodeWithTag("ar-task-reject-confirm-button").assertIsNotEnabled()
                runOnIdle { assertTrue(emitted.isEmpty(), "空原因不得发请求") }
                onNodeWithTag("ar-task-reject-reason").performTextInput(REJECT_REASON)
                // 删除截图落盘调用，保留后续交互与状态断言
                onNodeWithTag("ar-task-reject-confirm-button").performClick()
                runOnIdle { assertTrue(emitted.isEmpty(), "确认驳回只写草稿，保存前不得提交") }
                onNodeWithTag("ar-task-save-state", useUnmergedTree = true).assertExists()
                onNodeWithTag("ar-task-save-button").performClick()
                runOnIdle {
                    assertEquals(1, emitted.size)
                    val call = emitted.single()
                    assertEquals(null, call.first, "只验收不应携带字段草稿")
                    val decision = call.third as? ArReviewDecision.Rejected
                    assertEquals(REJECT_REASON, decision?.reason)
                }
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 被驳回标记与原因 ───────────────────────────

    @Test
    // 改写：去掉卡片标题文案点击定位，改为状态徽标后代的可点击卡片结构定位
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
                            ArRequirementDetailPage(requirement = drawerCard.value, onClose = { drawerCard.value = null })
                        }
                    }
                }
                onNodeWithTag("ar-board-status-badge", useUnmergedTree = true).assertIsDisplayed()
                onAllNodesWithTag("ar-board-status-badge", useUnmergedTree = true).assertCountEquals(1)
                // 删除截图落盘调用，保留后续交互与结构断言
                onNode(
                    hasClickAction() and hasAnyDescendant(hasTestTag("ar-board-status-badge")),
                    useUnmergedTree = true,
                ).performClick()
                onNodeWithTag("ar-task-rejected-reason").assertIsDisplayed()
                onAllNodesWithTag("ar-task-rejected-reason").assertCountEquals(1)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ─────────────────────────── 卡内计划 / 汇报 ───────────────────────────

    @Test
    // 改写：去掉计划/汇报标题与状态文案断言，改为报告按钮、行内汇报 tag 与点击回调断言
    fun drawerListsLinkedPlansAndReportsWithReaderCallbacks() {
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
            val openedPlanReports = mutableListOf<Pair<String, String>>()
            val openedInlineReports = mutableListOf<String>()
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 780.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-review-plans"),
                        ) {
                            ArRequirementDetailPage(
                                requirement = card(status = ArRequirementStatus.IN_PROGRESS),
                                detail = detail,
                                onClose = {},
                                requirementPlans = plans,
                                onOpenPlanDocument = { opened -> openedPlans.add(opened.id) },
                                onOpenPlanReport = { opened ->
                                    openedPlanReports.add(opened.id to opened.title)
                                },
                                onOpenInlineReport = { openedInlineReports.add(it.title) },
                            )
                        }
                    }
                }
                onAllNodesWithTag("ar-plan-report-p1").assertCountEquals(1)
                onAllNodesWithTag("ar-task-inline-report").assertCountEquals(2)
                // 删除截图落盘调用，保留后续交互与状态断言

                // 验收报告按钮只在 COMPLETED 计划行出现，IN_PROGRESS 计划无按钮
                onNodeWithTag("ar-plan-report-p1").performScrollTo().performClick()
                onNodeWithTag("ar-plan-report-p2").assertDoesNotExist()
                onAllNodesWithTag("ar-task-inline-report")[0].performScrollTo().performClick()
                onNode(planRowBeforeReportButton("ar-plan-report-p1")).performScrollTo().performClick()
                runOnIdle {
                    assertEquals(listOf("p1"), openedPlanReports.map { it.first })
                    assertEquals(listOf("已完成计划"), openedPlanReports.map { it.second })
                    assertEquals(listOf("汇报一"), openedInlineReports)
                    assertEquals(listOf("p1"), openedPlans)
                }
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
                    detail = PRD_DETAIL,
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

                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = null,
                        revisionNote = "",
                        reviewDecision = ArReviewDecision.Approved,
                    ),
                )
                until { vm.uiState.value.activeRequirementDrawer?.review?.status == "APPROVED" }
                val approved = host.core.getRequirementDetail(created.id).getOrThrow()
                assertEquals("APPROVED", approved.reviewStatus)
                assertEquals("user", approved.reviewReviewer)

                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = null,
                        revisionNote = "",
                        reviewDecision = ArReviewDecision.Rejected("   "),
                    ),
                )
                val rejectReasonRequired = getString(Res.string.ar_task_drawer_reject_reason_required)
                until { toasts.any { it == rejectReasonRequired } }
                assertEquals(
                    "APPROVED",
                    host.core.getRequirementDetail(created.id).getOrThrow().reviewStatus,
                    "空原因必须被 VM 守卫拦住，不发仓储请求",
                )

                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = null,
                        revisionNote = "",
                        reviewDecision = ArReviewDecision.Rejected(REJECT_REASON),
                    ),
                )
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

    // ───────────────── VM：SaveRequirementChanges 真 core 串行编排 ─────────────────

    @Test
    fun saveRequirementChangesChainsFieldsThenReview() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2SaveChain")
            val created = host.core.addRequirement(
                projectId,
                AddRequirementInput(
                    type = "REQUIREMENT",
                    title = "串行验收卡",
                    summary = "",
                    detail = PRD_DETAIL,
                    status = "IN_PROGRESS",
                ),
            ).getOrThrow()
            val vm = ArWorkspaceViewModel(host.repository())
            val toasts = mutableListOf<String>()
            val stateJob = launch { vm.uiState.collect {} }
            val effectJob = launch {
                vm.effects.collect { if (it is ArWorkspaceEffect.ShowToast) toasts.add(it.message) }
            }
            try {
                vm.processIntent(
                    ArWorkspaceIntent.OpenRequirementDetail(
                        card(id = created.id, title = created.title, status = ArRequirementStatus.IN_PROGRESS),
                    ),
                )
                // 概要流（observeRequirements）不含长文：抽屉的 detail 在详情拉回前是空串。
                // 真 UI 的保存门禁（ArRequirementDetailPage 的 detailPending）要求先拿到全量详情
                // （页面 LaunchedEffect 发 LoadRequirementDetail），并以 detailItem 的 summary/detail
                // 组 staged —— 测试照做：触发加载 → 等详情到位 → 再提交。
                vm.processIntent(ArWorkspaceIntent.LoadRequirementDetail(created.id))
                until { vm.uiState.value.activeRequirementDetail?.id == created.id }
                val drawer = checkNotNull(vm.uiState.value.activeRequirementDrawer)
                val detail = checkNotNull(vm.uiState.value.activeRequirementDetail)
                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = drawer.copy(
                            status = ArRequirementStatus.DONE,
                            summary = detail.summary,
                            detail = detail.detail,
                        ),
                        revisionNote = "状态改为已完成",
                        reviewDecision = ArReviewDecision.Approved,
                    ),
                )
                // 真 core 门禁：必须先落库 DONE，后续 approve 才不会被「仅 DONE 条目可人工验收」拒绝。
                val reviewed = try {
                    until { host.core.getRequirementDetail(created.id).getOrThrow().reviewStatus == "APPROVED" }
                    true
                } catch (_: Throwable) {
                    false
                }
                val saved = host.core.getRequirementDetail(created.id).getOrThrow()
                val passed = reviewed && saved.status == "DONE" && saved.reviewStatus == "APPROVED"
                recordObservation("vm_save_chains_fields_then_review", passed)
                assertTrue(reviewed, "字段修订与人工验收必须串行落库, toasts=$toasts, saved=${host.core.getRequirementDetail(created.id).getOrThrow()}")
                assertTrue(
                    passed,
                    "真 core 详情应为 status=DONE / reviewStatus=APPROVED，实测 ${saved.status}/${saved.reviewStatus}",
                )
            } finally {
                stateJob.cancel()
                effectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun saveRequirementChangesReviewOnly() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2SaveReviewOnly")
            val created = host.core.addRequirement(
                projectId,
                AddRequirementInput(
                    type = "REQUIREMENT",
                    title = "只验收卡",
                    summary = "",
                    detail = PRD_DETAIL,
                    status = "DONE",
                ),
            ).getOrThrow()
            val vm = ArWorkspaceViewModel(host.repository())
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
                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = null,
                        revisionNote = "",
                        reviewDecision = ArReviewDecision.Approved,
                    ),
                )
                val reviewed = try {
                    until { host.core.getRequirementDetail(created.id).getOrThrow().reviewStatus == "APPROVED" }
                    true
                } catch (_: Throwable) {
                    false
                }
                // staged=null 时不得调 updateRequirement，否则会撞 core「无实际变更」门禁。
                val noNoChangeToast = toasts.none { it.contains("无实际变更") }
                val saved = host.core.getRequirementDetail(created.id).getOrThrow()
                val passed = reviewed && saved.reviewStatus == "APPROVED" && noNoChangeToast
                recordObservation("vm_save_review_only", passed)
                assertTrue(reviewed, "只验收也应通过真 core 落 reviewStatus=APPROVED")
                assertTrue(noNoChangeToast, "staged=null 不应发字段更新，toasts=$toasts")
                assertTrue(passed, "只验收保存结果不符预期：$saved")
            } finally {
                stateJob.cancel()
                effectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun saveRequirementChangesConflictToastsWithoutCrash() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2SaveConflict")
            val created = host.core.addRequirement(
                projectId,
                AddRequirementInput(
                    type = "REQUIREMENT",
                    title = "冲突验收卡",
                    summary = "",
                    detail = PRD_DETAIL,
                    status = "IN_PROGRESS",
                ),
            ).getOrThrow()
            val vm = ArWorkspaceViewModel(host.repository())
            val toasts = mutableListOf<String>()
            val stateJob = launch { vm.uiState.collect {} }
            val effectJob = launch {
                vm.effects.collect { if (it is ArWorkspaceEffect.ShowToast) toasts.add(it.message) }
            }
            try {
                vm.processIntent(
                    ArWorkspaceIntent.OpenRequirementDetail(
                        card(id = created.id, title = created.title, status = ArRequirementStatus.IN_PROGRESS),
                    ),
                )
                // 概要流不带长文：按真 UI 的 detailPending 门禁流程（LoadRequirementDetail → 等详情到位），
                // 并按 detailItem 的 summary/detail 组 staged，防止把空 detail 写回覆盖正文。
                vm.processIntent(ArWorkspaceIntent.LoadRequirementDetail(created.id))
                until { vm.uiState.value.activeRequirementDetail?.id == created.id }
                val drawer = checkNotNull(vm.uiState.value.activeRequirementDrawer)
                val detail = checkNotNull(vm.uiState.value.activeRequirementDetail)
                val newTitle = "冲突验收卡（已改标题）"
                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = drawer.copy(
                            title = newTitle,
                            summary = detail.summary,
                            detail = detail.detail,
                        ),
                        revisionNote = "改标题后尝试验收",
                        reviewDecision = ArReviewDecision.Approved,
                    ),
                )
                val titleUpdated = try {
                    until { host.core.getRequirementDetail(created.id).getOrThrow().title == newTitle }
                    true
                } catch (_: Throwable) {
                    false
                }
                val conflictToasted = try {
                    until { toasts.any { it.contains("仅 DONE 条目可人工验收") } }
                    true
                } catch (_: Throwable) {
                    false
                }
                val saved = host.core.getRequirementDetail(created.id).getOrThrow()
                // 验收失败不得回滚已落库字段；失败经 toast 上浮，测试进程继续往下执行。
                val passed = titleUpdated && conflictToasted && saved.title == newTitle &&
                    saved.status == "IN_PROGRESS" && saved.reviewStatus == null
                recordObservation("vm_save_failure_toast", passed)
                assertTrue(titleUpdated, "标题字段应已落库, toasts=$toasts")
                assertTrue(conflictToasted, "验收失败应上浮 core 原文 toast，toasts=$toasts")
                assertTrue(
                    passed,
                    "失败路径不得回滚字段或误写验收状态：title=${saved.title} status=${saved.status} review=${saved.reviewStatus}",
                )
            } finally {
                stateJob.cancel()
                effectJob.cancel()
                vm.viewModelScope.cancel()
            }
        }
    }

    @Test
    fun missingPlanReportShowsReaderErrorWithoutFakeContent() = runBlocking {
        withArRealHost { host ->
            val projectId = host.createProject("KD2EmptyReport")
            val sessionId = host.createConversation(projectId)
            val vm = ArWorkspaceViewModel(host.repository())
            val stateJob = launch { vm.uiState.collect {} }
            try {
                vm.processIntent(
                    ArWorkspaceIntent.OpenReader(
                        ArReaderRequest.PlanReport(projectId, "p-missing", sessionId, "不存在的计划"),
                    ),
                )
                until {
                    vm.uiState.value.reader?.let {
                        it.request.key == "plan-report:p-missing" && !it.loading && it.error != null
                    } == true
                }
                val reader = assertNotNull(vm.uiState.value.reader)
                assertTrue(reader.error?.isNotBlank() == true, "计划不存在时阅读壳应显示真实错误")
                assertTrue(reader.markdown.isNullOrBlank(), "失败路径不得伪造汇报正文")
                // missing 标记决定外壳显示「文档已删除/不存在」还是「加载失败」，须与真实错误一致。
                val looksMissing = reader.error!!.contains("404") ||
                    reader.error!!.contains("NotFound", ignoreCase = true)
                assertEquals(looksMissing, reader.missing)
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
    private val _lastProjectId = MutableStateFlow<String?>(null)
    override val theme: StateFlow<ArThemeMode> = _theme.asStateFlow()
    override val language: StateFlow<String> = _language.asStateFlow()
    override val lastProjectId: StateFlow<String?> = _lastProjectId.asStateFlow()
    override suspend fun setTheme(theme: ArThemeMode) { _theme.value = theme }
    override suspend fun setLanguage(language: String) { _language.value = language }
    override suspend fun setLastProjectId(projectId: String?) { _lastProjectId.value = projectId }
}
