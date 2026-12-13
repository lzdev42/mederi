package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.util.Locale
import kotlin.test.Test
import xyz.mederi.currentTimeMillis
import xyz.mederi.ui.aeroui.home.ArHomeScreen
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors

/**
 * 首页「最近会话」跨项目展示行为单测（官方 CMP ui-test）：
 * - 工作模式最近会话卡元数据行显示「[projectName] · 相对时间」（不显示当前工作区名）；
 * - 「全部」弹窗按项目分组：组头行（项目名 + 会话数）默认可见且全部收起，点击组头展开该项目会话；
 * - 搜索命中会话标题或项目名，搜索态自动展开所有匹配组、无匹配的组不出现。
 *
 * 测试数据为自造多项目会话（明确 projectName + 时间戳），不依赖演示数据模块。
 */
@OptIn(ExperimentalTestApi::class)
class ArHomeRecentSessionsTest {

    private val workspace = ArWorkspaceItem(
        id = "ws-home-recent",
        name = "Mederi Platform",
        path = "~/Projects/mederi",
    )

    private fun workSession(id: String, title: String, projectName: String, minutesAgo: Long, now: Long) =
        ArSessionItem(
            id = id,
            projectId = "p-$projectName",
            title = title,
            updatedAt = "${minutesAgo}m ago",
            updatedAtMillis = now - minutesAgo * 60_000L,
            projectName = projectName,
            type = ArSessionType.WORK,
        )

    /** 两个项目的 6 条会话，按更新时间倒序（mederi 最近活跃，排组首） */
    private fun crossProjectSessions(now: Long): List<ArSessionItem> = listOf(
        workSession("m1", "Refactor session store", "mederi", 1, now),
        workSession("m2", "Fix modal scrolling", "mederi", 5, now),
        workSession("m3", "Add board filters", "mederi", 8, now),
        workSession("m4", "Token usage heatmap", "mederi", 9, now),
        workSession("c1", "Align typography tokens", "compose-samples", 10, now),
        workSession("c2", "Port wasm smoke tests", "compose-samples", 20, now),
    )

    private fun withHomeScreen(
        recentSessions: List<ArSessionItem>,
        allWorkSessions: List<ArSessionItem>,
        block: ComposeUiTest.() -> Unit,
    ) {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 1280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.fillMaxSize()
                                .background(LocalArColors.current.bgBase),
                        ) {
                            ArHomeScreen(
                                appMode = ArAppMode.AGENT,
                                workspaces = listOf(workspace),
                                currentWorkspace = workspace,
                                assistantSessions = emptyList(),
                                recentSessions = recentSessions,
                                allWorkSessions = allWorkSessions,
                                currentBranch = workspace.branch,
                                currentSandbox = workspace.sandboxMode,
                                currentPlanApproval = workspace.planApprovalMode,
                                currentModel = workspace.model,
                                currentReasoning = workspace.reasoning,
                                onSubmitPrompt = {},
                                onSelectSession = {},
                                onWorkspaceChipClick = {},
                                onSelectBranch = {},
                                onSelectSandbox = {},
                                onSelectApproval = {},
                                onSelectModel = {},
                                onSelectReasoning = {},
                            )
                        }
                    }
                }
                block()
            }
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun recentSessionCard_displays_projectName_with_session_title() {
        val now = currentTimeMillis()
        val session = workSession("m1", "Refactor session store", "mederi", 2, now)

        withHomeScreen(recentSessions = listOf(session), allWorkSessions = listOf(session)) {
            // 卡片显示会话标题与所属项目名「[mederi]」（非当前工作区名）
            onNodeWithText("Refactor session store").assertIsDisplayed()
            onNode(hasText("[mederi]", substring = true)).assertIsDisplayed()
        }
    }

    @Test
    fun allSessionsModal_groups_by_project_and_expands_on_header_click() {
        val now = currentTimeMillis()
        val all = crossProjectSessions(now)

        withHomeScreen(recentSessions = all.take(3), allWorkSessions = all) {
            onNodeWithText("全部 (6)").performClick()
            // 两个项目头行可见；默认全部收起：m4 既不在首页最近 3 条、也未展开，不可见
            onNodeWithText("mederi").assertIsDisplayed()
            onNodeWithText("compose-samples").assertIsDisplayed()
            onNodeWithText("Token usage heatmap").assertDoesNotExist()
            // 点击第一个项目头（mederi）→ 该项目会话出现（含组会话数）
            onNodeWithText("mederi").performClick()
            onNodeWithText("Token usage heatmap").assertIsDisplayed()
            onNodeWithText("4 个会话").assertIsDisplayed()
        }
    }

    @Test
    fun allSessionsModal_search_by_projectName_shows_matching_group() {
        val now = currentTimeMillis()
        val all = crossProjectSessions(now)

        withHomeScreen(recentSessions = all.take(3), allWorkSessions = all) {
            onNodeWithText("全部 (6)").performClick()
            onNodeWithTag("ar-all-sessions-search").performTextInput("compose-samples")
            // 搜索态自动展开匹配项目组：项目组头（含会话数）与组内会话可见
            // （搜索框本身也含关键词，项目名节点用 onAllNodes 断言；组会话数为弹窗内唯一文本）
            assert(onAllNodesWithText("compose-samples").fetchSemanticsNodes().isNotEmpty())
            onNodeWithText("2 个会话").assertIsDisplayed()
            onNodeWithText("Align typography tokens").assertIsDisplayed()
            onNodeWithText("Port wasm smoke tests").assertIsDisplayed()
            // 无匹配的 mederi 组从弹窗消失（首页卡片元数据为「[mederi] · …」，无精确同名节点）
            onNodeWithText("mederi").assertDoesNotExist()
            onNodeWithText("Token usage heatmap").assertDoesNotExist()
        }
    }
}
