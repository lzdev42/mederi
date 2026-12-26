package xyz.mederi.ui.aeroui.workspace

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectPlanSubtaskItem
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArSessionType
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 子任务 4 概览面板重构 + 子任务 5 会话窗口 UI 契约（组合真 [ArProjectPane]，无假组件）：
 * - 五块结构 testTag 齐备，最近会话排在最近文档之上；
 * - 最近会话 = 本项目全部会话按 updatedAtMillis 倒序取前 5 条，超出走「更多 →」弹顶栏同款会话菜单；
 * - 菜单展示全部会话，可选择会话 / 新建会话；
 * - 最近文档取文档中心最多 5 条、排除 plans 分类，超出出「更多 →」且点击进项目中心；
 * - 「需要你的行动」窗口最多 3 条计划，超出出「更多 →」。
 */
@OptIn(ExperimentalTestApi::class)
class ArProjectPaneOverviewUiTest {

    private val workspace = ArWorkspaceItem(
        id = "ws-overview",
        name = "Overview WS",
        path = "/tmp/ws-overview",
    )
    private val now = 1_800_000_000_000L

    private fun session(
        id: String,
        running: Boolean,
        unread: Boolean,
        updatedAtMillis: Long = now,
    ) = ArSessionItem(
        id = id,
        projectId = workspace.id,
        title = "session-$id",
        updatedAt = "2m ago",
        updatedAtMillis = updatedAtMillis,
        isRunning = running,
        hasUnread = unread,
        type = ArSessionType.WORK,
    )

    private fun doc(id: String, category: String, unread: Boolean, updatedAt: Long) = ProjectDocCenterItem(
        docId = id,
        title = "doc-$id",
        category = category,
        version = 1,
        updatedAt = updatedAt,
        author = "Mederi",
        description = "",
        unread = unread,
    )

    private fun plan(id: String, status: String, reportRead: Boolean = false) = ProjectPlanItem(
        id = id,
        title = "plan-$id",
        version = 1,
        status = status,
        summary = "summary-$id",
        updatedAt = now,
        subtasks = listOf(ProjectPlanSubtaskItem(0, "subtask", "COMPLETED")),
        sessionId = "session-1",
        reportRead = reportRead,
    )

    private fun requirement(id: String, status: ArRequirementStatus) = ArRequirementItem(
        id = id,
        projectId = workspace.id,
        title = "req-$id",
        status = status,
    )

    private inline fun withChineseLocale(block: () -> Unit) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun overviewHasFiveBlocksRecentSessionsWindowAndMoreMenus() = withChineseLocale {
        runDesktopComposeUiTest(width = 280, height = 2000) {
            fun hasTag(tag: String): Boolean = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
            // 7 个会话，updatedAtMillis 递减（s0 最新），混合运行/已结束/未读
            val sessions = listOf(
                session("s0", running = true, unread = false, updatedAtMillis = now - 100L),
                session("s1", running = false, unread = true, updatedAtMillis = now - 200L),
                session("s2", running = false, unread = false, updatedAtMillis = now - 300L),
                session("s3", running = true, unread = false, updatedAtMillis = now - 400L),
                session("s4", running = false, unread = true, updatedAtMillis = now - 500L),
                session("s5", running = false, unread = false, updatedAtMillis = now - 600L),
                session("s6", running = false, unread = false, updatedAtMillis = now - 700L),
            )
            // 7 条合法文档 + 1 条 plans 分类（必须排除）；未读在前
            val docs = listOf(
                doc("d0", "spec", true, now - 1_000L),
                doc("d1", "guideline", true, now - 2_000L),
                doc("d2", "deliverable", false, now - 3_000L),
                doc("d3", "log", false, now - 4_000L),
                doc("d4", "spec", false, now - 5_000L),
                doc("d5", "log", false, now - 6_000L),
                doc("d6", "guideline", false, now - 7_000L),
                doc("plan-doc", "plan", true, now),
            )
            val plans = listOf(
                plan("p0", "IN_PROGRESS"),
                plan("p1", "PENDING_APPROVAL"),
                plan("p2", "IN_PROGRESS"),
                plan("p3", "IN_PROGRESS"),
                plan("p4", "PENDING_APPROVAL"),
                plan("void", "VOIDED"),
                plan("done-read", "COMPLETED", reportRead = true),
            )

            var boardMoreClicked = 0
            var openedDocId: String? = null
            var selectedSessionId: String? = null
            var createdSessionTitle: String? = null

            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArProjectPane(
                        workspace = workspace,
                        currentSessionId = null,
                        requirements = listOf(
                            requirement("r1", ArRequirementStatus.DONE),
                            requirement("r2", ArRequirementStatus.IN_PROGRESS),
                            requirement("r3", ArRequirementStatus.BACKLOG),
                        ),
                        documents = emptyList(),
                        sessions = sessions,
                        projectPlans = plans,
                        docCenterItems = docs,
                        onOpenPlanDetail = {},
                        onOpenPlanReport = {},
                        onOpenDocCenterDoc = { openedDocId = it.docId },
                        onCreateSession = { title -> createdSessionTitle = title },
                        onOpenBoard = { boardMoreClicked++ },
                        onSelectDoc = {},
                        onSelectSession = { selectedSessionId = it.id },
                        onCollapse = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }

            // 五块结构齐备（会话块改为「最近会话」）
            listOf(
                "ar-overview-project-header",
                "ar-overview-status",
                "ar-overview-recent-sessions",
                "ar-overview-recent-docs",
                "ar-overview-action-plans",
            ).forEach { assertTrue(hasTag(it)) }

            // 最近会话窗口 = 按更新时间倒序取前 5 条；第 6/7 条不在概览（含已读结束会话也可能入列）
            (0..4).forEach { assertTrue(hasTag("ar-overview-session-s$it"), "missing session s$it") }
            assertFalse(hasTag("ar-overview-session-s5"))
            assertFalse(hasTag("ar-overview-session-s6"))
            onNodeWithText("7 个").assertIsDisplayed()

            // 最近文档最多 5 条，排除 plans 分类
            (0..4).forEach { assertTrue(hasTag("ar-overview-doc-d$it")) }
            assertFalse(hasTag("ar-overview-doc-d5"))
            assertFalse(hasTag("ar-overview-doc-d6"))
            assertFalse(hasTag("ar-overview-doc-plan-doc"))

            // 需要你的行动最多 3 条；作废与已读完成不入列
            (0..2).forEach { assertTrue(hasTag("ar-overview-plan-p$it"), "missing plan p$it") }
            assertFalse(hasTag("ar-overview-plan-p3"))
            assertFalse(hasTag("ar-overview-plan-p4"))
            assertFalse(hasTag("ar-overview-plan-void"))
            assertFalse(hasTag("ar-overview-plan-done-read"))

            // 文档与计划的「更多 →」进项目中心（同一 onOpenBoard 链路）
            onNodeWithTag("ar-overview-more-docs").performClick()
            onNodeWithTag("ar-overview-more-plans").performClick()
            assertEquals(2, boardMoreClicked)

            // 会话「更多 →」弹顶栏同款会话菜单：全量 7 条可见
            onNodeWithTag("ar-overview-more-sessions").performClick()
            (0..6).forEach { assertTrue(hasTag("ar-session-dropdown-s$it")) }

            // 点击菜单里概览未展示的第 6 条，精确派发选择
            onNodeWithTag("ar-session-dropdown-s5").performClick()
            assertEquals("s5", selectedSessionId)

            // 菜单「新会话」沿用顶栏 CreateSession 通道
            onNodeWithTag("ar-overview-more-sessions").performClick()
            onNodeWithText("新会话").performClick()
            assertEquals("新会话", createdSessionTitle)

            // 行点击进对应详情
            onNodeWithTag("ar-overview-doc-d0").performClick()
            onNodeWithTag("ar-overview-session-s0").performClick()
            assertEquals("d0", openedDocId)
            assertEquals("s0", selectedSessionId)
        }
    }

    @Test
    fun pureHelpersHonestDerivation() {
        val sessions = listOf(
            session("old", running = true, unread = false, updatedAtMillis = now - 500L),
            session("new", running = false, unread = false, updatedAtMillis = now),
            session("mid", running = false, unread = true, updatedAtMillis = now - 200L),
        )
        assertEquals(
            listOf("new", "mid", "old"),
            overviewRecentSessions(sessions).map { it.id },
        )

        val docs = listOf(
            doc("read-new", "spec", false, now),
            doc("unread-old", "log", true, now - 10_000L),
            doc("plan", "PLAN", true, now),
        )
        assertEquals(
            listOf("unread-old", "read-new"),
            overviewRecentDocCenterItems(docs).map { it.docId },
        )

        val plans = listOf(
            plan("void", "VOIDED"),
            plan("done-read", "COMPLETED", reportRead = true),
            plan("done-unread", "COMPLETED", reportRead = false),
            plan("pending", "PENDING_APPROVAL"),
        )
        assertEquals(
            listOf("done-unread", "pending"),
            overviewActionPlanCandidates(plans).map { it.id },
        )

        assertTrue(AR_OVERVIEW_RECENT_DOCS_LIMIT == 5)
        assertTrue(AR_OVERVIEW_SESSIONS_LIMIT == 5)
        assertTrue(AR_OVERVIEW_ACTION_PLANS_LIMIT == 3)
    }
}
