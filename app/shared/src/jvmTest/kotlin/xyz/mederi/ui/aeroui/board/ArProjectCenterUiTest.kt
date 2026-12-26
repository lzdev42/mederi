package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.core.contract.models.ProjectDocCenterItem
import xyz.mederi.core.contract.models.ProjectPlanItem
import xyz.mederi.core.contract.models.ProjectPlanSubtaskItem
import xyz.mederi.core.contract.models.UsageStatGroup
import xyz.mederi.core.contract.models.UsageStatistics
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArSessionItem
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 项目中心第四栏 UI 契约：文档中心行（含未读点）+ 三仪表盘区块 + 文档点击发阅读 Intent。
 *
 * 组合真 [ArBoardView]（无假 UI 组件）；runDesktopComposeUiTest 默认 density=1，
 * 窗口宽度（px）即容器宽度（dp）。观测写 build/ar-project-center-ui.json，截图写 build/reports/ar-project-center/。
 */
@OptIn(ExperimentalTestApi::class)
class ArProjectCenterUiTest {

    private val json = Json { ignoreUnknownKeys = true }

    /** 阈值 1480dp（density=1 时 px == dp），宽屏 +400dp 确保第四栏出现。 */
    private val wideWidthPx = ArDimens.BoardSidePaneMinContainerWidth.value.toInt() + 400

    private val workspace = ArWorkspaceItem(
        id = "ws-project-center",
        name = "Project Center WS",
        path = "/tmp/ws-project-center",
    )

    private val now = 1_800_000_000_000L

    private fun doc(id: String, unread: Boolean) = ProjectDocCenterItem(
        docId = id,
        title = "文档-$id",
        category = "spec",
        version = 2,
        updatedAt = now - 3_600_000L,
        author = "Mederi",
        description = "",
        unread = unread,
    )

    private val docs = listOf(doc("a", true), doc("b", false), doc("c", true))

    private val failedRequirement = ArRequirementItem(
        id = "req-failed",
        projectId = workspace.id,
        title = "失败的需求卡",
        status = ArRequirementStatus.FAILED,
        updatedAt = now,
    )

    private val pendingPlan = ProjectPlanItem(
        id = "plan-pending",
        title = "待批准计划",
        version = 1,
        status = "PENDING_APPROVAL",
        summary = "",
        updatedAt = now,
        subtasks = listOf(ProjectPlanSubtaskItem(index = 0, name = "子任务一", status = "PENDING")),
        sessionId = "session-1",
    )

    private fun session(id: String, title: String, updatedAtMillis: Long, running: Boolean = false) =
        ArSessionItem(
            id = id,
            projectId = workspace.id,
            title = title,
            updatedAt = "刚刚",
            updatedAtMillis = updatedAtMillis,
            isRunning = running,
        )

    private fun plan(id: String, status: String, updatedAt: Long) = ProjectPlanItem(
        id = id,
        title = "计划-$id",
        version = 3,
        status = status,
        summary = "",
        updatedAt = updatedAt,
        subtasks = listOf(
            ProjectPlanSubtaskItem(index = 0, name = "子任务一", status = "DONE"),
            ProjectPlanSubtaskItem(index = 1, name = "子任务二", status = "PENDING"),
        ),
        sessionId = "session-1",
    )

    private val usage = UsageStatistics(
        groups = listOf(
            UsageStatGroup(
                providerId = "p", providerName = null, apiKeyId = null, apiKeyName = null,
                modelId = "m-1", modelName = "Model One",
                inputTokens = 1_000, outputTokens = 230, cacheReadTokens = null,
                cacheWriteTokens = null, successfulRequests = 1, totalRequests = 1,
                pricedRequests = 1, estimate = 0.02, providerEstimate = 0.025,
            ),
        ),
        totalEstimatedCost = 0.02,
        totalProviderEstimatedCost = 0.025,
        totalRequests = 1,
        pricedRequests = 1,
    )

    /** 纯函数派生仪表盘：一条待批准计划 + 一条失败卡 → 两条待处理；无执行中计划。 */
    private val dashboard = computeProjectCenterDashboard(
        requirements = listOf(failedRequirement),
        projectPlans = listOf(pendingPlan),
    )

    @Test
    fun center_doc_list() = runDesktopComposeUiTest(width = wideWidthPx, height = 900) {
        val opened = mutableListOf<ProjectDocCenterItem>()
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(
                    Modifier.fillMaxSize()
                        .background(LocalArColors.current.bgBase)
                        .testTag("ar-project-center-root"),
                ) {
                    ArBoardView(
                        workspace = workspace,
                        requirements = listOf(failedRequirement),
                        docCenterItems = docs,
                        projectCenterDashboard = dashboard,
                        projectUsage = usage,
                        projectUsageLoading = false,
                        projectUsageError = null,
                        onBackToChat = {},
                        onAddRequirement = {},
                        onOpenRequirementDetail = {},
                        onOpenDocument = { opened.add(it) },
                    )
                }
            }
        }
        val dir = File("build/reports/ar-project-center").apply { mkdirs() }
        ImageIO.write(
            onNodeWithTag("ar-project-center-root").captureToImage().toAwtImage(),
            "png",
            File(dir, "project-center.png"),
        )

        val docRows = onAllNodesWithTag("ar-project-center-doc", useUnmergedTree = true)
            .fetchSemanticsNodes().size
        val unreadDots = onAllNodesWithTag("ar-project-center-doc-unread", useUnmergedTree = true)
            .fetchSemanticsNodes().size
        val pending = onAllNodesWithTag("ar-project-center-pending", useUnmergedTree = true)
            .fetchSemanticsNodes().size
        val running = onAllNodesWithTag("ar-project-center-running", useUnmergedTree = true)
            .fetchSemanticsNodes().size
        val consumption = onAllNodesWithTag("ar-project-center-usage", useUnmergedTree = true)
            .fetchSemanticsNodes().size
        val pendingItems = onAllNodesWithTag("ar-project-center-pending-item", useUnmergedTree = true)
            .fetchSemanticsNodes().size

        assertEquals(3, docRows, "文档中心应渲染 3 行")
        assertEquals(2, unreadDots, "两条未读文档应各渲染一个未读点")
        assertEquals(1, pending, "待你处理区块应恰好出现一次")
        assertEquals(1, running, "执行中区块应恰好出现一次")
        assertEquals(1, consumption, "项目消耗区块应恰好出现一次")
        assertEquals(2, pendingItems, "待批准计划 + 失败卡应各占一条待处理项")

        onAllNodesWithTag("ar-project-center-doc", useUnmergedTree = true)[0].performClick()
        assertEquals(listOf(docs.first()), opened, "点文档行应触发一次阅读 Intent 回调")

        record(
            mapOf(
                "center_doc_list" to "$docRows",
                "center_doc_unread" to "$unreadDots",
                "center_dashboard_blocks" to "$pending-$running-$consumption",
                "center_pending_items" to "$pendingItems",
                "center_doc_open_reader" to "${opened.size}",
            ),
        )
    }

    /**
     * 项目中心会话区 + 全量计划区契约：6 会话全量渲染、标题搜索过滤、点击回调；
     * 5 条有效计划（VOIDED 排除）按状态标签分明、点击复用 onOpenPlan。
     * 中文 Locale 保证状态标签文案断言稳定，窗口加高避免 LazyColumn 未组合导致漏检。
     */
    @Test
    fun center_sessions_and_plans() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = wideWidthPx, height = 1600) {
                val sessions = listOf(
                    session("s1", "Aurora 设计评审", now - 1_000L, running = true),
                    session("s2", "Bridge 接入方案", now - 2_000L),
                    session("s3", "Compose 迁移记录", now - 3_000L),
                    session("s4", "Docs 归档整理", now - 4_000L),
                    session("s5", "Engine 性能压测", now - 5_000L),
                    session("s6", "Flow 编排验证", now - 6_000L),
                )
                val plans = listOf(
                    plan("p1", "IN_PROGRESS", now - 100L),
                    plan("p2", "IN_PROGRESS", now - 200L),
                    plan("p3", "PENDING_APPROVAL", now - 300L),
                    plan("p4", "COMPLETED", now - 400L),
                    plan("p5", "COMPLETED", now - 500L),
                    plan("p6", "VOIDED", now - 50L),
                )
                val openedSessions = mutableListOf<String>()
                val openedPlans = mutableListOf<String>()

                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-project-center-root"),
                        ) {
                            ArBoardView(
                                workspace = workspace,
                                requirements = emptyList(),
                                docCenterItems = docs,
                                sessions = sessions,
                                plans = plans,
                                projectCenterDashboard = computeProjectCenterDashboard(
                                    requirements = emptyList(),
                                    projectPlans = plans,
                                ),
                                onBackToChat = {},
                                onAddRequirement = {},
                                onOpenRequirementDetail = {},
                                onOpenDocument = {},
                                onOpenSession = { openedSessions.add(it.id) },
                                onOpenPlan = { openedPlans.add(it) },
                            )
                        }
                    }
                }

                fun rowCount(tag: String) =
                    onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().size

                // 两个区块恰好各出现一次；6 个会话全部渲染。
                assertEquals(1, rowCount("ar-project-center-sessions"), "会话区应恰好出现一次")
                assertEquals(1, rowCount("ar-project-center-plans"), "计划区应恰好出现一次")
                sessions.forEach { s ->
                    assertEquals(1, rowCount("ar-project-center-session-${s.id}"), "会话 ${s.id} 应渲染")
                }

                // 搜索按标题不区分大小写过滤，只剩命中的一条。
                onNodeWithTag("ar-project-center-session-search").performTextInput("bridge")
                assertEquals(1, rowCount("ar-project-center-session-s2"), "搜索命中 s2 应保留")
                assertEquals(0, rowCount("ar-project-center-session-s1"), "搜索未命中 s1 应过滤")

                // 点击过滤后的会话行回调携带正确 id。
                onAllNodesWithTag("ar-project-center-session-s2", useUnmergedTree = true)[0].performClick()
                assertEquals(listOf("s2"), openedSessions, "点会话行应回传该会话 id")

                // 5 条有效计划全渲染，VOIDED 被排除。
                listOf("p1", "p2", "p3", "p4", "p5").forEach { id ->
                    assertEquals(1, rowCount("ar-project-center-plan-$id"), "计划 $id 应渲染")
                }
                assertEquals(0, rowCount("ar-project-center-plan-p6"), "VOIDED 计划不应渲染")

                // 状态标签三态分明（按各自徽章 tag 取文案，避免仪表盘同名标题干扰）。
                fun statusLabel(id: String) =
                    // 徽章 tag 落在 Box 上：只有未合并树能找到它，文案在其子节点上，需要显式读取。
                    onNodeWithTag("ar-project-center-plan-status-$id", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .children
                        .flatMap { child ->
                            child.config.getOrElse(SemanticsProperties.Text) { emptyList() }
                        }
                        .joinToString("") { it.text }

                assertEquals("执行中", statusLabel("p1"), "IN_PROGRESS 应显示执行中")
                assertEquals("执行中", statusLabel("p2"), "IN_PROGRESS 应显示执行中")
                assertEquals("待审批", statusLabel("p3"), "PENDING_APPROVAL 应显示待审批")
                assertEquals("已完成", statusLabel("p4"), "COMPLETED 应显示已完成")
                assertEquals("已完成", statusLabel("p5"), "COMPLETED 应显示已完成")

                onAllNodesWithTag("ar-project-center-plan-p3", useUnmergedTree = true)[0].performClick()
                assertEquals(listOf("p3"), openedPlans, "点计划行应回传该计划 id")

                record(
                    mapOf(
                        "center_sessions_count" to "${sessions.size}",
                        "center_session_search_filtered" to "${rowCount("ar-project-center-session-s2")}",
                        "center_session_open" to openedSessions.firstOrNull().orEmpty(),
                        "center_plans_count" to "5",
                        "center_plan_voided_hidden" to "${rowCount("ar-project-center-plan-p6")}",
                        "center_plan_status_labels" to
                            listOf("p1", "p3", "p4").joinToString("|") { statusLabel(it) },
                        "center_plan_open" to openedPlans.firstOrNull().orEmpty(),
                    ),
                )
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /** 与既有契约测试同格式：增量合并进 build/ar-project-center-ui.json。 */
    private fun record(observations: Map<String, String>) {
        val file = File("build/ar-project-center-ui.json").apply { parentFile?.mkdirs() }
        val existing = if (file.exists()) {
            runCatching {
                json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
            }.getOrNull() ?: emptyMap()
        } else emptyMap()
        file.writeText(json.encodeToString(existing + observations), Charsets.UTF_8)
        assertTrue(file.exists(), "契约观测文件应落盘：${file.absolutePath}")
    }
}
