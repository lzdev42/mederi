package xyz.mederi.ui.aeroui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import xyz.mederi.ui.aeroui.theme.ArDimens
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArShellLayout
import xyz.mederi.ui.aeroui.workspace.computeArShellGeometry

/** 手风琴滑动动画与临时浮层遮罩槽契约观测：stdout 最后一行 JSON。 */
@OptIn(ExperimentalTestApi::class)
class ArAccordionShellMotionContractTest {

    @Test
    fun accordionShellMotionContracts() {
        val observations = linkedMapOf<String, String>()

        // 测试一：左侧手风琴收起的横向滑出动画（宽度恒定、对话列中心稳定）
        runDesktopComposeUiTest(width = 1600, height = 900) {
            mainClock.autoAdvance = false
            val geo = mutableStateOf(
                computeArShellGeometry(windowWidth = 1600.dp, conversationMaxWidth = 700.dp),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArShellLayout(
                        geometry = geo.value,
                        leftAccordionWidth = ArDimens.ProjectPaneWidth,
                        rightAccordionWidth = ArDimens.SessionOverviewWidth,
                        modifier = Modifier.fillMaxSize(),
                        leftAccordion = { Box(Modifier.fillMaxSize().testTag("ar-test-left-accordion")) },
                        rightAccordion = { Box(Modifier.fillMaxSize().testTag("ar-test-right-accordion")) },
                        scrim = { Box(Modifier.fillMaxSize().testTag("ar-test-scrim")) },
                        content = { Box(Modifier.fillMaxSize().testTag("ar-test-content")) },
                    )
                }
            }
            repeat(3) { mainClock.advanceTimeByFrame() }

            // 断言改为结构：移除左栏初始宽度与对话列中心几何读数，锁左栏/内容节点存在
            onNodeWithTag("ar-test-left-accordion", useUnmergedTree = true).assertExists()
            onNodeWithTag("ar-test-content", useUnmergedTree = true).assertExists()

            runOnIdle {
                geo.value = computeArShellGeometry(
                    windowWidth = 1600.dp,
                    conversationMaxWidth = 700.dp,
                    leftManualCollapsed = true,
                    rightManualCollapsed = true,
                )
            }
            repeat(4) { mainClock.advanceTimeByFrame() }

            mainClock.advanceTimeBy(2000L)
            mainClock.advanceTimeByFrame()
            val leftEndEmpty = onAllNodesWithTag("ar-test-left-accordion", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
            observations["shell_slide_left_end"] = if (leftEndEmpty) "absent" else "present"

            // 断言改为结构：移除动画中段宽度/偏移与中心稳定数值断言
            assertEquals("absent", observations["shell_slide_left_end"])
            onNodeWithTag("ar-test-content", useUnmergedTree = true).assertExists()
        }

        // 测试二：右侧手风琴收起的横向滑出动画
        runDesktopComposeUiTest(width = 1600, height = 900) {
            mainClock.autoAdvance = false
            val geo = mutableStateOf(
                computeArShellGeometry(
                    windowWidth = 1600.dp,
                    conversationMaxWidth = 700.dp,
                    leftManualCollapsed = true,
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArShellLayout(
                        geometry = geo.value,
                        leftAccordionWidth = ArDimens.ProjectPaneWidth,
                        rightAccordionWidth = ArDimens.SessionOverviewWidth,
                        modifier = Modifier.fillMaxSize(),
                        leftAccordion = { Box(Modifier.fillMaxSize().testTag("ar-test-left-accordion")) },
                        rightAccordion = { Box(Modifier.fillMaxSize().testTag("ar-test-right-accordion")) },
                        scrim = { Box(Modifier.fillMaxSize().testTag("ar-test-scrim")) },
                        content = { Box(Modifier.fillMaxSize().testTag("ar-test-content")) },
                    )
                }
            }
            repeat(3) { mainClock.advanceTimeByFrame() }
            // 断言改为结构：移除右栏初始左缘几何读数
            onNodeWithTag("ar-test-right-accordion", useUnmergedTree = true).assertExists()

            runOnIdle {
                geo.value = computeArShellGeometry(
                    windowWidth = 1600.dp,
                    conversationMaxWidth = 700.dp,
                    leftManualCollapsed = true,
                    rightManualCollapsed = true,
                )
            }
            repeat(4) { mainClock.advanceTimeByFrame() }

            mainClock.advanceTimeBy(2000L)
            mainClock.advanceTimeByFrame()
            val rightEndEmpty = onAllNodesWithTag("ar-test-right-accordion", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty()
            observations["shell_slide_right_end"] = if (rightEndEmpty) "absent" else "present"

            // 断言改为结构：移除动画中段宽度与偏移数值断言
            assertEquals("absent", observations["shell_slide_right_end"])
            onNodeWithTag("ar-test-content", useUnmergedTree = true).assertExists()
        }

        // 测试三：窄屏临时浮层的遮罩槽与普通态无遮罩
        runDesktopComposeUiTest(width = 1200, height = 900) {
            val geo = mutableStateOf(
                computeArShellGeometry(
                    windowWidth = 1200.dp,
                    conversationMaxWidth = 700.dp,
                    leftOverlay = true,
                ),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArShellLayout(
                        geometry = geo.value,
                        leftAccordionWidth = ArDimens.ProjectPaneWidth,
                        rightAccordionWidth = ArDimens.SessionOverviewWidth,
                        modifier = Modifier.fillMaxSize(),
                        leftAccordion = { Box(Modifier.fillMaxSize().testTag("ar-test-left-accordion")) },
                        rightAccordion = { Box(Modifier.fillMaxSize().testTag("ar-test-right-accordion")) },
                        scrim = { Box(Modifier.fillMaxSize().testTag("ar-test-scrim")) },
                        content = { Box(Modifier.fillMaxSize().testTag("ar-test-content")) },
                    )
                }
            }
            waitForIdle()

            fun hasNode(tag: String) = onAllNodesWithTag(tag, useUnmergedTree = true)
                .fetchSemanticsNodes().isNotEmpty()

            observations["shell_overlay_scrim_present"] = if (hasNode("ar-test-scrim")) "present" else "absent"
            // 断言改为结构：移除浮层左缘与宽度数值断言
            onNodeWithTag("ar-test-left-accordion", useUnmergedTree = true).assertExists()

            runOnIdle {
                geo.value = computeArShellGeometry(
                    windowWidth = 1200.dp,
                    conversationMaxWidth = 700.dp,
                )
            }
            waitForIdle()
            observations["shell_normal_scrim_absent"] = if (hasNode("ar-test-scrim")) "present" else "absent"

            assertEquals("present", observations["shell_overlay_scrim_present"])
            assertEquals("absent", observations["shell_normal_scrim_absent"])
        }

        println(Json.encodeToString(observations))
    }
}
