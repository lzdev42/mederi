package xyz.mederi.ui.aeroui.board

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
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
            statusLabel = "进行中",
        )
    }

    /** 渲染真看板并按测试标签统计右上角状态徽章；列标题不带该标签，不混入计数。 */
    private fun assertBoardBadges(
        caseId: String,
        status: ArRequirementStatus,
        expectedBadges: Int,
        statusLabel: String? = null,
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

                // 三列标题在语义树中存在，证明看板按 ArBoardColumn.entries 装配
                // ArSurface 可点击容器会合并子节点语义，徽章按未合并树统计
                onNodeWithText("待处理", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithText("处理中", useUnmergedTree = true).assertIsDisplayed()
                onNodeWithText("已完成", useUnmergedTree = true).assertIsDisplayed()
                onAllNodesWithTag("ar-board-status-badge", useUnmergedTree = true)
                    .assertCountEquals(expectedBadges)
                if (statusLabel != null) {
                    onNodeWithText(statusLabel, useUnmergedTree = true).assertIsDisplayed()
                } else {
                    onAllNodesWithText("无状态", useUnmergedTree = true).assertCountEquals(0)
                }

                val screenshotDir = File("build/reports/ar-board-column").apply { mkdirs() }
                ImageIO.write(
                    onNodeWithTag("ar-board-column-root").captureToImage().toAwtImage(),
                    "png",
                    File(screenshotDir, "$caseId.png"),
                )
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
