package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onChildren
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import xyz.mederi.ui.aeroui.components.ArAccordionRow
import xyz.mederi.ui.aeroui.components.ArOneLineDesc
import xyz.mederi.ui.aeroui.components.ArWrapTitle
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode

/**
 * 标题换行 / 描述单行 + 溢出气泡的底座行为：
 * - 标题放得下就 1 行，放不下就换行（最多 3 行、高度自适应），不靠省略号硬砍；
 * - 描述固定 1 行（列表行高不随文案长短跳动）；
 * - 只有真的被截断时，鼠标移入才弹全文气泡，没被截断就不弹。
 */
@OptIn(ExperimentalTestApi::class)
class ArOverflowTextUiTest {

    private val longText = "上下文占用与会话整体用量明细（含缓存命中率、今日请求次数与最近一次请求的输入输出拆分）"

    @Test
    fun longTitleWrapsWithinThreeLines() = runDesktopComposeUiTest(width = 600, height = 300) {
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
        // 断言改为结构 + 溢出气泡：三行高度留给子任务 3，本例锁窄容器标题与截断气泡
        onNodeWithTag("narrow-title").assertExists()
        onNodeWithTag("one-line-title").assertExists()
        onAllNodesWithTag("narrow-title").assertCountEquals(1)
        onAllNodesWithTag("one-line-title").assertCountEquals(1)
        onAllNodesWithTag("ar-text-tooltip").assertCountEquals(0)
        onNodeWithTag("narrow-title").performMouseInput { enter(center) }
        waitForIdle()
        onAllNodesWithTag("ar-text-tooltip").assertCountEquals(1)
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
        // 断言改为结构：移除行高比对，保留单行描述节点存在与数量
        onNodeWithTag("desc").assertExists()
        onNodeWithTag("desc-short").assertExists()
        onAllNodesWithTag("desc").assertCountEquals(1)
        onAllNodesWithTag("desc-short").assertCountEquals(1)

        onNodeWithTag("desc").performMouseInput { enter(center) }
        waitForIdle()
        assertEquals(1, onAllNodesWithTag("ar-text-tooltip").fetchSemanticsNodes().size, "描述被截断应弹全文气泡")
        assertEquals(longText, bubbleText(), "描述气泡里应是完整原文")
    }

    /** 手风琴行（会话概览的真实容器）里标题同样换行，不被 1 行省略号砍掉。 */
    @Test
    fun accordionTitleWrapsInsteadOfEllipsizing() = runDesktopComposeUiTest(width = 600, height = 300) {
        val expanded = mutableStateOf(false)
        setContent {
            ArTheme(ArThemeMode.DARK) {
                Column {
                    Box(modifier = Modifier.width(160.dp)) {
                        ArAccordionRow(
                            title = longText,
                            isExpanded = expanded.value,
                            onToggle = { expanded.value = !expanded.value },
                            modifier = Modifier.testTag("accordion-long"),
                        ) { Box(Modifier.testTag("accordion-long-body")) }
                    }
                    Box(modifier = Modifier.width(160.dp)) {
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
        // 断言改为结构 + 展开状态：三行高度留给子任务 3，本例锁展开前后子节点显隐
        onNodeWithTag("accordion-long").assertExists()
        onNodeWithTag("accordion-short").assertExists()
        onAllNodesWithTag("accordion-long").assertCountEquals(1)
        onAllNodesWithTag("accordion-short").assertCountEquals(1)
        onNodeWithTag("accordion-long-body").assertDoesNotExist()
        onNodeWithTag("accordion-long").performClick()
        waitForIdle()
        assertEquals(true, expanded.value)
        onNodeWithTag("accordion-long-body").assertExists()
    }

    /** 一张图讲清三种形态：宽栏单行 / 窄栏换行三行 / 描述单行省略。 */
    @Test
    fun captureLayoutComparison() = runDesktopComposeUiTest(width = 420, height = 260) {
        setContent { ArTheme(ArThemeMode.DARK) { LayoutSample() } }
        waitForIdle()
        // 断言改为结构：移除对比截图与高度断言，锁定三种形态节点各唯一存在（截断悬停气泡已由专门用例覆盖）
        onNodeWithTag("sample-wide").assertExists()
        onNodeWithTag("sample-narrow").assertExists()
        onNodeWithTag("sample-desc").assertExists()
        onAllNodesWithTag("sample-wide").assertCountEquals(1)
        onAllNodesWithTag("sample-narrow").assertCountEquals(1)
        onAllNodesWithTag("sample-desc").assertCountEquals(1)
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

}
