package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.theme.ArDarkColors
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArProjectPane
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 进度条三段化契约：真 [ArProjectPane] 组合六状态混合数据后，UI 上只出现 todo/doing/done
 * 三段，宽度比例等于调用方归并后的 6 / 3 / 4 权重，且三段**从左到右**按
 * 「待处理 → 处理中 → 已完成」推进顺序排列、取色为 dotTodo / blue / dotDone（与看板三列同色同序）。
 */
@OptIn(ExperimentalTestApi::class)
class ArSegmentedProgressUiTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val workspace = ArWorkspaceItem(id = "ws-progress", name = "Progress", path = "/tmp/progress")

    private val requirements = buildList {
        repeat(2) { add(requirement("blocked-$it", ArRequirementStatus.BLOCKED)) }
        add(requirement("failed-1", ArRequirementStatus.FAILED))
        repeat(3) { add(requirement("backlog-$it", ArRequirementStatus.BACKLOG)) }
        repeat(2) { add(requirement("progress-$it", ArRequirementStatus.IN_PROGRESS)) }
        add(requirement("review-1", ArRequirementStatus.IN_REVIEW))
        repeat(4) { add(requirement("done-$it", ArRequirementStatus.DONE)) }
    }

    private fun requirement(id: String, status: ArRequirementStatus) = ArRequirementItem(
        id = id,
        projectId = workspace.id,
        title = id,
        status = status,
    )

    @Test
    fun threeSegmentsCarryMergedStatusWeights() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runDesktopComposeUiTest(width = 280, height = 800) {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        ArProjectPane(
                            workspace = workspace,
                            currentSessionId = null,
                            requirements = requirements,
                            documents = emptyList(),
                            sessions = emptyList(),
                            onOpenBoard = {},
                            onSelectDoc = {},
                            onSelectSession = {},
                            onCollapse = {},
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                waitForIdle()

                val done = onAllNodesWithTag("ar-segmented-progress-done", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                val doing = onAllNodesWithTag("ar-segmented-progress-doing", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                val todo = onAllNodesWithTag("ar-segmented-progress-todo", useUnmergedTree = true)
                    .fetchSemanticsNodes()
                assertEquals(1, done.size, "已完成段应恰好渲染一次")
                assertEquals(1, doing.size, "处理中段应恰好渲染一次")
                assertEquals(1, todo.size, "待处理段应恰好渲染一次")
                assertEquals(3, done.size + doing.size + todo.size, "有色段总数应为 3")

                val widths = listOf(
                    todo.single().boundsInRoot.width,
                    doing.single().boundsInRoot.width,
                    done.single().boundsInRoot.width,
                )
                val expectedWeights = listOf(6f, 3f, 4f)
                val weightUnit = widths.sum() / 13f
                expectedWeights.forEachIndexed { index, expected ->
                    val actual = widths[index] / weightUnit
                    assertTrue(
                        abs(actual - expected) <= 0.5f,
                        "第 $index 段权重应为 $expected，实测宽度反推 $actual（widths=$widths）",
                    )
                }

                // 顺序契约：左缘必须严格递增 todo < doing < done，任何一侧写反都会翻成 done/doing/todo
                val lefts = listOf(
                    todo.single().boundsInRoot.left,
                    doing.single().boundsInRoot.left,
                    done.single().boundsInRoot.left,
                )
                assertTrue(
                    lefts[0] < lefts[1] && lefts[1] < lefts[2],
                    "三段应从左到右为 待处理 → 处理中 → 已完成，实测左缘=$lefts",
                )

                val observation = mapOf(
                    "segmentCount" to "3",
                    "weights" to "6,3,4",
                    "widthsPx" to widths.joinToString(",") { "%.2f".format(it) },
                    "leftsPx" to lefts.joinToString(",") { "%.2f".format(it) },
                )
                File("build/segmented-progress-ui.json").apply { parentFile?.mkdirs() }
                    .writeText(json.encodeToString(observation), Charsets.UTF_8)

                // 取色契约：段内像素 = 主题色（防止待处理段又退回 textMuted 那种看不见的灰）
                val barNode = onNodeWithTag("ar-segmented-progress")
                val barBitmap = barNode.captureToImage()
                val barImage = barBitmap.toPixelMap()
                val barBounds = barNode.fetchSemanticsNode().boundsInRoot
                fun colorAt(bounds: Rect): Color {
                    // boundsInRoot 是屏幕绝对坐标，像素图只含进度条自身，采样前先减掉进度条原点
                    val x = ((bounds.left + bounds.right) / 2f - barBounds.left).toInt()
                    val y = ((bounds.top + bounds.bottom) / 2f - barBounds.top).toInt()
                    return barImage[x, y]
                }
                val expectedColors = listOf(
                    "待处理" to ArDarkColors.dotTodo,
                    "处理中" to ArDarkColors.blue,
                    "已完成" to ArDarkColors.dotDone,
                )
                val actualColors = listOf(todo, doing, done).map { colorAt(it.single().boundsInRoot) }
                expectedColors.forEachIndexed { index, (label, expected) ->
                    val actual = actualColors[index]
                    assertTrue(
                        abs(actual.red - expected.red) <= 0.02f &&
                            abs(actual.green - expected.green) <= 0.02f &&
                            abs(actual.blue - expected.blue) <= 0.02f,
                        "$label 段取色应为 $expected，实测 $actual",
                    )
                }

                val reportDir = File("build/reports/ar-segmented-progress").apply { mkdirs() }
                ImageIO.write(
                    barBitmap.toAwtImage(),
                    "png",
                    File(reportDir, "three-segments.png"),
                )
                println("AR_SEGMENTED_PROGRESS: segments=3 weights=6,3,4 widths=$widths lefts=$lefts")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    /**
     * 三主题截图留证：同一批混合数据下把概览「需求概览卡」整块（标题 + 三段条 + 进看板入口）
     * 在深色 / 浅色 / 纯黑各截一张，供人眼复核待处理/处理中/已完成三段是否都看得见。
     */
    @Test
    fun captureStatusCardInAllThemes() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val reportDir = File("build/reports/ar-segmented-progress").apply { mkdirs() }
            ArThemeMode.entries.forEach { mode ->
                runDesktopComposeUiTest(width = 300, height = 900) {
                    setContent {
                        ArTheme(mode) {
                            ArProjectPane(
                                workspace = workspace,
                                currentSessionId = null,
                                requirements = requirements,
                                documents = emptyList(),
                                sessions = emptyList(),
                                onOpenBoard = {},
                                onSelectDoc = {},
                                onSelectSession = {},
                                onCollapse = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    waitForIdle()
                    ImageIO.write(
                        onNodeWithTag("ar-overview-status").captureToImage().toAwtImage(),
                        "png",
                        File(reportDir, "overview-status-${mode.name.lowercase()}.png"),
                    )
                }
            }
            assertTrue(File(reportDir, "overview-status-dark.png").exists(), "深色主题截图应落盘")
            assertTrue(File(reportDir, "overview-status-light.png").exists(), "浅色主题截图应落盘")
            assertTrue(File(reportDir, "overview-status-black.png").exists(), "纯黑主题截图应落盘")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
