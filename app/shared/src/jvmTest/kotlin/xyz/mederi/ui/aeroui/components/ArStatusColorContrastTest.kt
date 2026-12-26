package xyz.mederi.ui.aeroui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import java.io.File
import java.util.Locale
import javax.imageio.ImageIO
import xyz.mederi.ui.aeroui.ArRequirementItem
import xyz.mederi.ui.aeroui.ArRequirementStatus
import xyz.mederi.ui.aeroui.ArWorkspaceItem
import xyz.mederi.ui.aeroui.board.ArBoardView
import xyz.mederi.ui.aeroui.theme.ArBlackColors
import xyz.mederi.ui.aeroui.theme.ArColors
import xyz.mederi.ui.aeroui.theme.ArDarkColors
import xyz.mederi.ui.aeroui.theme.ArLightColors
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import kotlin.math.abs
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * 三态色（待处理 / 处理中 / 已完成）可读性契约，钉死「灰色看起来像没有」这个回归：
 *
 * - 三段色压在它们真实出现的底上（卡片 bgSurfaceStrong、进度条轨道 borderSubtle 叠卡片、看板列底）
 *   都必须过 WCAG 非文字图形 3:1 的下限；
 * - 三套主题里亮度必须随进度单调递增（待处理最淡 → 已完成最实），不能出现「已完成比待处理还暗」。
 *
 * 另外落三套主题的看板截图，供人眼确认概览条与看板列同色同序。
 */
@OptIn(ExperimentalTestApi::class)
class ArStatusColorContrastTest {

    private val themes = listOf(
        "dark" to ArDarkColors,
        "light" to ArLightColors,
        "black" to ArBlackColors,
    )

    @Test
    fun threeStateColorsClearGraphicContrastFloor() {
        themes.forEach { (name, colors) ->
            val card = colors.bgSurfaceStrong
            val track = colors.borderSubtle.compositeOver(card)
            val boardColumn = colors.bgSubtle.compositeOver(colors.bgBase)
            val surfaces = mapOf("卡片" to card, "进度条轨道" to track, "看板列底" to boardColumn)
            listOf(
                "待处理" to colors.dotTodo,
                "处理中" to colors.blue,
                "已完成" to colors.dotDone,
            ).forEach { (label, color) ->
                surfaces.forEach { (surfaceName, surface) ->
                    val ratio = contrastRatio(color, surface)
                    assertTrue(
                        ratio >= 3.0,
                        "$name 主题「$label」压在${surfaceName}上对比度仅 $ratio:1，低于非文字图形 3:1",
                    )
                }
            }
        }
    }

    @Test
    fun luminanceRisesWithProgressInEveryTheme() {
        themes.forEach { (name, colors) ->
            val todo = relativeLuminance(colors.dotTodo)
            val done = relativeLuminance(colors.dotDone)
            // 深色/纯黑：越亮越"重"；浅色：越暗越"重"。两种情况都要求「未开始最轻、已完成最实」。
            // 待处理与处理中只比色相不比亮度：浅色主题下灰与蓝亮度天然接近（差 1%），
            // 硬拉开会把灰压到 3:1 以下，反而更看不清。
            if (colors.isDark) {
                assertTrue(todo < done, "$name 主题待处理应比已完成更淡（todo=$todo done=$done）")
            } else {
                assertTrue(todo > done, "$name 主题待处理应比已完成更浅（todo=$todo done=$done）")
            }
        }
    }

    /** 三套主题各截一张看板三列，留证列标题圆点与卡片状态徽章取的是同一批色。 */
    @Test
    fun captureBoardColumnsInAllThemes() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            val reportDir = File("build/reports/ar-status-colors").apply { mkdirs() }
            val requirements = listOf(
                ArRequirementItem(id = "todo-1", projectId = "ws", title = "待处理样卡", status = ArRequirementStatus.BACKLOG),
                ArRequirementItem(id = "doing-1", projectId = "ws", title = "处理中样卡", status = ArRequirementStatus.IN_PROGRESS),
                ArRequirementItem(id = "done-1", projectId = "ws", title = "已完成样卡", status = ArRequirementStatus.DONE),
            )
            ArThemeMode.entries.forEach { mode ->
                val expected = when (mode) {
                    ArThemeMode.DARK -> Triple(ArDarkColors.dotTodo, ArDarkColors.blue, ArDarkColors.dotDone)
                    ArThemeMode.LIGHT -> Triple(ArLightColors.dotTodo, ArLightColors.blue, ArLightColors.dotDone)
                    ArThemeMode.BLACK -> Triple(ArBlackColors.dotTodo, ArBlackColors.blue, ArBlackColors.dotDone)
                }
                runComposeUiTest {
                    setContent {
                        ArTheme(mode) {
                            // 必须铺不透明白底：容器透明时截图里未绘制区域 RGB 全 0，
                            // 像素比对会把这些空洞误读成黑色。
                            Box(
                                Modifier.size(width = 1100.dp, height = 320.dp)
                                    .background(LocalArColors.current.bgBase)
                                    .testTag("ar-board-capture"),
                            ) {
                                ArBoardView(
                                    workspace = ArWorkspaceItem(id = "ws", name = "WS", path = "/tmp/ws"),
                                    requirements = requirements,
                                    onBackToChat = {},
                                    onAddRequirement = {},
                                    onOpenRequirementDetail = {},
                                    containerColor = Color.Transparent,
                                )
                            }
                        }
                    }
                    waitForIdle()

                    // 列标题圆点取色契约：三列必须依次是 dotTodo / blue / dotDone（与概览进度条同色同序）
                    listOf(
                        "TODO" to expected.first,
                        "DOING" to expected.second,
                        "DONE" to expected.third,
                    ).forEach { (column, expectedColor) ->
                        val node = onNodeWithTag("ar-board-column-dot-$column", useUnmergedTree = true)
                        val dot = node.captureToImage().toPixelMap()[1, 1]
                        assertTrue(
                            abs(dot.red - expectedColor.red) <= 0.02f &&
                                abs(dot.green - expectedColor.green) <= 0.02f &&
                                abs(dot.blue - expectedColor.blue) <= 0.02f,
                            "$mode 看板 $column 列标题圆点应为 $expectedColor，实测 $dot",
                        )
                    }

                    ImageIO.write(
                        onNodeWithTag("ar-board-capture").captureToImage().toAwtImage(),
                        "png",
                        File(reportDir, "board-${mode.name.lowercase()}.png"),
                    )
                }
            }
            assertTrue(File(reportDir, "board-dark.png").exists(), "深色看板截图应落盘")
            assertTrue(File(reportDir, "board-light.png").exists(), "浅色看板截图应落盘")
            assertTrue(File(reportDir, "board-black.png").exists(), "纯黑看板截图应落盘")
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    // ── WCAG 计算（无第三方依赖，避免为一条断言引库） ──

    private fun Color.compositeOver(background: Color): Color {
        val a = alpha + background.alpha * (1 - alpha)
        if (a == 0f) return Color.Transparent
        return Color(
            red = (red * alpha + background.red * background.alpha * (1 - alpha)) / a,
            green = (green * alpha + background.green * background.alpha * (1 - alpha)) / a,
            blue = (blue * alpha + background.blue * background.alpha * (1 - alpha)) / a,
            alpha = a,
        )
    }

    private fun relativeLuminance(color: Color): Double {
        fun channel(v: Float): Double {
            val c = v.toDouble()
            return if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(color.red) + 0.7152 * channel(color.green) + 0.0722 * channel(color.blue)
    }

    private fun contrastRatio(foreground: Color, background: Color): Double {
        val fg = relativeLuminance(foreground)
        val bg = relativeLuminance(background)
        val hi = maxOf(fg, bg)
        val lo = minOf(fg, bg)
        return (hi + 0.05) / (lo + 0.05)
    }
}
