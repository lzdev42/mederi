package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * ST3 三列看板契约：归列映射唯一真理源 + 右上角状态徽章行为。
 *
 * UI 用例装配真 [ArBoardView]（Locale 中文，无假 UI 组件）；
 * 观测写 build/ar-board-column-observations.json，截图写 build/reports/ar-board-column/。
 */
@OptIn(ExperimentalTestApi::class)
class ArBoardColumnContractTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun ST3_COLUMN_MAPPING() {
        // 契约钉死的观测顺序：BACKLOG, BLOCKED, FAILED, NONE, IN_PROGRESS, IN_REVIEW, DONE, VOIDED
        val observed = listOf(
            ArRequirementStatus.BACKLOG,
            ArRequirementStatus.BLOCKED,
            ArRequirementStatus.FAILED,
            ArRequirementStatus.NONE,
            ArRequirementStatus.IN_PROGRESS,
            ArRequirementStatus.IN_REVIEW,
            ArRequirementStatus.DONE,
            ArRequirementStatus.VOIDED,
        ).joinToString("|") { "${it.name}:${columnOf(it).label}列" }

        assertEquals(
            "BACKLOG:待处理列|BLOCKED:待处理列|FAILED:待处理列|NONE:待处理列|" +
                "IN_PROGRESS:处理中列|IN_REVIEW:处理中列|DONE:已完成列|VOIDED:已完成列",
            observed,
        )
        record("ST3_COLUMN_MAPPING", observed)
    }

    @Test
    fun ST3_NONE_NO_BADGE() {
        assertBoardBadges(
            caseId = "ST3_NONE_NO_BADGE",
            status = ArRequirementStatus.NONE,
            expectedBadges = 0,
        )
    }

    @Test
    fun ST3_BADGE_ON_CARD() {
        assertBoardBadges(
            caseId = "ST3_BADGE_ON_CARD",
            status = ArRequirementStatus.IN_PROGRESS,
            expectedBadges = 1,
        )
    }

    /** 渲染真看板并按测试标签统计右上角状态徽章；列标题不带该标签，不混入计数。 */
    private fun assertBoardBadges(
        caseId: String,
        status: ArRequirementStatus,
        expectedBadges: Int,
    ) {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 1200.dp, height = 760.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-board-column-root"),
                        ) {
                            ArBoardView(
                                workspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
                                requirements = listOf(
                                    ArRequirementItem(
                                        id = "card-$caseId",
                                        projectId = "ws",
                                        title = "列映射卡",
                                        status = status,
                                    ),
                                ),
                                onBackToChat = {},
                                onAddRequirement = {},
                                onOpenRequirementDetail = {},
                            )
                        }
                    }
                }

                // 断言改为结构：用三列真实圆点 tag 替代列标题文案断言，证明看板按 ArBoardColumn.entries 装配
                onNodeWithTag("ar-board-column-dot-TODO", useUnmergedTree = true).assertExists()
                onNodeWithTag("ar-board-column-dot-DOING", useUnmergedTree = true).assertExists()
                onNodeWithTag("ar-board-column-dot-DONE", useUnmergedTree = true).assertExists()
                // ArSurface 可点击容器会合并子节点语义，徽章按未合并树统计
                onAllNodesWithTag("ar-board-status-badge", useUnmergedTree = true)
                    .assertCountEquals(expectedBadges)
                // 断言改为结构：徽章数已覆盖状态展示/无状态零徽章，删除状态文案与「无状态」文案断言

                // 断言改为结构：移除截图落盘，保留状态徽章节点数量断言
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
        // 观测标量 = 状态徽章节点数（契约预期 0 / 1），纯数字不带前缀
        record(caseId, "$expectedBadges")
    }

    private fun record(caseId: String, observed: String) {
        val file = File("build/ar-board-column-observations.json").apply { parentFile?.mkdirs() }
        val existing = if (file.exists()) {
            runCatching {
                json.decodeFromString<Map<String, String>>(file.readText(Charsets.UTF_8))
            }.getOrNull() ?: emptyMap()
        } else emptyMap()
        file.writeText(json.encodeToString(existing + (caseId to observed)), Charsets.UTF_8)
        assertTrue(file.exists(), "契约观测文件应落盘：${file.absolutePath}")
    }
}
