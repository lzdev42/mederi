package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import xyz.mederi.ui.aeroui.components.ArAccordionRow
import xyz.mederi.ui.aeroui.components.ArOneLineDesc
import xyz.mederi.ui.aeroui.components.ArWrapTitle
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/**
 * 标题换行 / 描述单行 + 溢出气泡的底座行为：
 * - 标题放得下就 1 行，放不下就换行（最多 2 行、高度自适应），不靠省略号硬砍；
 * - 描述固定 1 行（列表行高不随文案长短跳动）；
 * - 只有真的被截断时，鼠标移入才弹全文气泡，没被截断就不弹。
 */
@OptIn(ExperimentalTestApi::class)
class ArOverflowTextUiTest {

    private val longText = "上下文占用与会话整体用量明细（含缓存命中率、今日请求次数与最近一次请求的输入输出拆分）"

    @Test
    fun longTitleWrapsWithinTwoLines() = runDesktopComposeUiTest(width = 600, height = 300) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Column {
                    Box(modifier = Modifier.width(160.dp)) {
                        ArWrapTitle(text = longText, modifier = Modifier.testTag("narrow-title"))
                    }
                    Box(modifier = Modifier.width(160.dp)) {
                        ArWrapTitle(text = "待办", modifier = Modifier.testTag("one-line-title"))
                    }
                }
            }
        }
        waitForIdle()
        val narrowHeight = onNodeWithTag("narrow-title").fetchSemanticsNode().boundsInRoot.height
        val oneLineHeight = onNodeWithTag("one-line-title").fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            narrowHeight >= oneLineHeight * 1.5f,
            "窄栏长标题应换行：narrow=$narrowHeight oneLine=$oneLineHeight",
        )
        assertTrue(
            narrowHeight <= oneLineHeight * 2.5f,
            "标题最多 2 行：narrow=$narrowHeight oneLine=$oneLineHeight",
        )
    }

    @Test
    fun truncatedTitleShowsFullTextBubbleOnHover() = runDesktopComposeUiTest(width = 600, height = 300) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(modifier = Modifier.width(160.dp)) {
                    ArWrapTitle(text = longText, modifier = Modifier.testTag("narrow-title"))
                }
            }
        }
        waitForIdle()
        assertEquals(0, onAllNodesWithTag("ar-text-tooltip").fetchSemanticsNodes().size, "悬停前不该有气泡")
        onNodeWithTag("narrow-title").performMouseInput { enter(center) }
        waitForIdle()
        assertEquals(1, onAllNodesWithTag("ar-text-tooltip").fetchSemanticsNodes().size, "悬停应弹全文气泡")
        assertEquals(longText, bubbleText(), "气泡里应是完整原文，不是被截断的那半句")
        captureBubble("bubble-title-hover.png")
    }

    @Test
    fun untruncatedTitleNeverShowsBubble() = runDesktopComposeUiTest(width = 600, height = 200) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Box(modifier = Modifier.width(400.dp)) {
                    ArWrapTitle(text = "待办", modifier = Modifier.testTag("short-title"))
                }
            }
        }
        waitForIdle()
        onNodeWithTag("short-title").performMouseInput { enter(center) }
        waitForIdle()
        assertEquals(0, onAllNodesWithTag("ar-text-tooltip").fetchSemanticsNodes().size, "没被截断就不该弹气泡")
    }

    @Test
    fun longDescStaysOneLineAndShowsBubbleOnHover() = runDesktopComposeUiTest(width = 600, height = 300) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Column {
                    Box(modifier = Modifier.width(160.dp)) {
                        ArOneLineDesc(text = longText, modifier = Modifier.testTag("desc"))
                    }
                    Box(modifier = Modifier.width(160.dp)) {
                        ArOneLineDesc(text = "短描述", modifier = Modifier.testTag("desc-short"))
                    }
                }
            }
        }
        waitForIdle()
        val descHeight = onNodeWithTag("desc").fetchSemanticsNode().boundsInRoot.height
        val shortHeight = onNodeWithTag("desc-short").fetchSemanticsNode().boundsInRoot.height
        assertEquals(shortHeight, descHeight, "描述固定 1 行：长描述不把行撑高")

        onNodeWithTag("desc").performMouseInput { enter(center) }
        waitForIdle()
        assertEquals(1, onAllNodesWithTag("ar-text-tooltip").fetchSemanticsNodes().size, "描述被截断应弹全文气泡")
        assertEquals(longText, bubbleText(), "描述气泡里应是完整原文")
        captureBubble("bubble-desc-hover.png")
    }

    /** 手风琴行（会话概览的真实容器）里标题同样换行，不被 1 行省略号砍掉。 */
    @Test
    fun accordionTitleWrapsInsteadOfEllipsizing() = runDesktopComposeUiTest(width = 600, height = 300) {
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Column {
                    Box(modifier = Modifier.width(240.dp)) {
                        ArAccordionRow(
                            title = longText,
                            isExpanded = false,
                            onToggle = {},
                            modifier = Modifier.testTag("accordion-long"),
                        ) {}
                    }
                    Box(modifier = Modifier.width(240.dp)) {
                        ArAccordionRow(
                            title = "待办",
                            isExpanded = false,
                            onToggle = {},
                            modifier = Modifier.testTag("accordion-short"),
                        ) {}
                    }
                }
            }
        }
        waitForIdle()
        // 同样的行宽里，长标题换行把行撑高（2 行），短标题 1 行
        val longRowHeight = onNodeWithTag("accordion-long").fetchSemanticsNode().boundsInRoot.height
        val shortRowHeight = onNodeWithTag("accordion-short").fetchSemanticsNode().boundsInRoot.height
        assertTrue(
            longRowHeight >= shortRowHeight * 1.5f,
            "手风琴长标题应换行：long=$longRowHeight short=$shortRowHeight",
        )

        onNodeWithTag("accordion-long").performMouseInput { enter(center) }
        waitForIdle()
        assertEquals(1, onAllNodesWithTag("ar-text-tooltip").fetchSemanticsNodes().size, "2 行仍放不下时悬停看全文")
    }

    /** 一张图讲清三种形态：宽栏单行 / 窄栏换行两行 / 描述单行省略。 */
    @Test
    fun captureLayoutComparison() = runDesktopComposeUiTest(width = 420, height = 260) {
        setContent { ArTheme(ArThemeMode.DARK) { LayoutSample() } }
        waitForIdle()
        val wide = onNodeWithTag("sample-wide").fetchSemanticsNode().boundsInRoot.height
        val narrow = onNodeWithTag("sample-narrow").fetchSemanticsNode().boundsInRoot.height
        val desc = onNodeWithTag("sample-desc").fetchSemanticsNode().boundsInRoot.height
        assertTrue(wide < narrow, "宽栏放得下就 1 行、窄栏换成 2 行：wide=$wide narrow=$narrow")
        assertEquals(wide, desc, "描述恒为 1 行")
        capture("layout-comparison.png")
    }

    @Composable
    private fun LayoutSample() {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val sample = "上下文占用与会话用量明细（含缓存命中率）"
            Box(modifier = Modifier.width(380.dp)) {
                ArWrapTitle(text = sample, modifier = Modifier.testTag("sample-wide"))
            }
            Box(modifier = Modifier.width(180.dp)) {
                ArWrapTitle(text = sample, modifier = Modifier.testTag("sample-narrow"))
            }
            Box(modifier = Modifier.width(180.dp)) {
                ArOneLineDesc(text = sample, modifier = Modifier.testTag("sample-desc"))
            }
            Box(modifier = Modifier.width(240.dp)) {
                ArAccordionRow(
                    title = longText,
                    isExpanded = false,
                    onToggle = {},
                    summaryContent = {
                        ArOneLineDesc(text = "宽栏时的简述文本", fontSize = 10.5.sp)
                    },
                ) {}
            }
        }
    }

    /** 气泡文字在容器的子节点上（容器本身只带 testTag）。 */
    private fun ComposeUiTest.bubbleText(): String =
        onNodeWithTag("ar-text-tooltip", useUnmergedTree = true)
            .onChildren().fetchSemanticsNodes()
            .flatMap { it.config.getOrNull(SemanticsProperties.Text) ?: emptyList() }
            .joinToString("") { it.text }

    private fun ComposeUiTest.captureBubble(name: String) {
        val dir = File("build/reports/arui-overflow-text").apply { mkdirs() }
        ImageIO.write(onNodeWithTag("ar-text-tooltip").captureToImage().toAwtImage(), "PNG", File(dir, name))
    }

    private fun ComposeUiTest.capture(name: String) {
        val dir = File("build/reports/arui-overflow-text").apply { mkdirs() }
        val roots = onAllNodes(isRoot())
        val nodes = roots.fetchSemanticsNodes()
        val mainIndex = nodes.indices.maxByOrNull { i ->
            val b = nodes[i].boundsInRoot
            b.width * b.height
        } ?: 0
        ImageIO.write(roots[mainIndex].captureToImage().toAwtImage(), "PNG", File(dir, name))
    }
}
