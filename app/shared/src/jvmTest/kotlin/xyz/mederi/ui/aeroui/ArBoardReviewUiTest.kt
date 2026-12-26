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
import androidx.compose.ui.test.assertTextContains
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
import xyz.mederi.ui.aeroui.board.ArRequirementDetailPage
import xyz.mederi.ui.aeroui.data.ArAppPreferencesSource
import xyz.mederi.ui.aeroui.data.ArCoreRepository
import xyz.mederi.ui.aeroui.mvi.ArWorkspaceEffect
import xyz.mederi.ui.aeroui.mvi.ArReaderRequest
import xyz.mederi.ui.aeroui.mvi.ArReaderShell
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

    private fun androidx.compose.ui.test.SemanticsNodeInteractionsProvider.screenshot(tag: String) {
        val dir = File("build/reports/arui-board-review").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag(tag).captureToImage().toAwtImage(),
            "png",
            File(dir, "$tag.png"),
        )
    }

    /** 真桥轮询：谓词可能需要读真 core（suspend），保持既有非 suspend 谓词调用兼容。 */
    private suspend fun until(predicate: suspend () -> Boolean) = withTimeout(10_000) {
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
                // 三列固定宽：语义树存在即证明徽标已渲染。
                // 看板卡片与详情页头部各一枚「未人工审批」（同一 review 真值，两处同口径呈现）。
                onAllNodesWithText("未人工审批").assertCountEquals(2)
                runCatching { screenshot("ar-board-review-approve") }
                onNodeWithTag("ar-task-approve-button").performScrollTo().performClick()
                runOnIdle { assertTrue(approvals.isEmpty(), "点通过只写草稿，保存前不得提交") }
                onNodeWithTag("ar-task-save-state", useUnmergedTree = true)
                    .assertTextContains("验收：通过（待保存）", substring = true)
                onNodeWithTag("ar-task-save-button").performClick()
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
                onNodeWithText("确认驳回").assertExists()
                onAllNodesWithText("填写驳回原因（必填）").assertCountEquals(2)
                onNodeWithTag("ar-task-reject-reason").assertIsDisplayed()
                onNodeWithText("确认驳回").assertIsNotEnabled()
                runOnIdle { assertTrue(emitted.isEmpty(), "空原因不得发请求") }
                onNodeWithTag("ar-task-reject-reason").performTextInput(REJECT_REASON)
                runCatching { screenshot("ar-board-reject-modal") }
                onNodeWithText("确认驳回").performClick()
                runOnIdle { assertTrue(emitted.isEmpty(), "确认驳回只写草稿，保存前不得提交") }
                onNodeWithTag("ar-task-save-state", useUnmergedTree = true)
                    .assertTextContains("验收：驳回（待保存）", substring = true)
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
                onAllNodesWithText("查看汇报")[1].performClick()
                onNodeWithText("汇报一").performScrollTo().performClick()
                onNodeWithText("已完成计划").performClick()
                runOnIdle {
                    assertEquals(listOf("p1", "p2"), openedPlanReports.map { it.first })
                    assertEquals(listOf("已完成计划", "执行中计划"), openedPlanReports.map { it.second })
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
            val stateJob = launch { vm.uiState.collect {} }
            try {
                vm.processIntent(
                    ArWorkspaceIntent.OpenRequirementDetail(
                        card(id = created.id, title = created.title, status = ArRequirementStatus.IN_PROGRESS),
                    ),
                )
                until { vm.uiState.value.activeRequirementDrawer?.id == created.id }
                val drawer = checkNotNull(vm.uiState.value.activeRequirementDrawer)
                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = drawer.copy(status = ArRequirementStatus.DONE),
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
                assertTrue(reviewed, "字段修订与人工验收必须串行落库")
                assertTrue(
                    passed,
                    "真 core 详情应为 status=DONE / reviewStatus=APPROVED，实测 ${saved.status}/${saved.reviewStatus}",
                )
            } finally {
                stateJob.cancel()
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
                until { vm.uiState.value.activeRequirementDrawer?.id == created.id }
                val drawer = checkNotNull(vm.uiState.value.activeRequirementDrawer)
                val newTitle = "冲突验收卡（已改标题）"
                vm.processIntent(
                    ArWorkspaceIntent.SaveRequirementChanges(
                        requirementId = created.id,
                        staged = drawer.copy(title = newTitle),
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
                assertTrue(titleUpdated, "标题字段应已落库")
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
                        ArReaderShell.MODAL,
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
