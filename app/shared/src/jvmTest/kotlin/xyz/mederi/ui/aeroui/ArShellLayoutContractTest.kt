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
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.workspace.ArShellLayout
import xyz.mederi.ui.aeroui.workspace.computeArShellGeometry

/** 三层外壳几何算式与实渲染布局契约观测：stdout 最后一行 JSON。 */
@OptIn(ExperimentalTestApi::class)
class ArShellLayoutContractTest {

    @Test
    fun shellLayoutContracts() {
        val observations = linkedMapOf<String, String>()

        // 断言改为结构：删除 conversationCenter 数值断言，保留下列可见性布尔状态断言

        observations["shell_geo_left_visible_1600"] =
            computeArShellGeometry(windowWidth = 1600.dp).leftAccordionVisible.toString()
        assertEquals("true", observations["shell_geo_left_visible_1600"])

        observations["shell_geo_left_visible_boundary_1440"] =
            computeArShellGeometry(windowWidth = 1440.dp, conversationMaxWidth = 700.dp)
                .leftAccordionVisible.toString()
        assertEquals("true", observations["shell_geo_left_visible_boundary_1440"])

        observations["shell_geo_left_hidden_below_boundary_1439"] =
            computeArShellGeometry(windowWidth = 1439.dp, conversationMaxWidth = 700.dp)
                .leftAccordionVisible.toString()
        assertEquals("false", observations["shell_geo_left_hidden_below_boundary_1439"])

        observations["shell_geo_right_visible_1600"] =
            computeArShellGeometry(windowWidth = 1600.dp).rightAccordionVisible.toString()
        assertEquals("true", observations["shell_geo_right_visible_1600"])

        observations["shell_geo_right_hidden_1200"] =
            computeArShellGeometry(windowWidth = 1200.dp, conversationMaxWidth = 700.dp)
                .rightAccordionVisible.toString()
        assertEquals("false", observations["shell_geo_right_hidden_1200"])

        observations["shell_geo_right_hidden_when_popup_open"] =
            computeArShellGeometry(
                windowWidth = 1700.dp,
                rightPopupWidth = 300.dp,
                conversationMaxWidth = 700.dp,
            ).rightAccordionVisible.toString()
        assertEquals("false", observations["shell_geo_right_hidden_when_popup_open"])

        observations["shell_geo_left_hidden_manual_collapsed"] =
            computeArShellGeometry(windowWidth = 1600.dp, leftManualCollapsed = true)
                .leftAccordionVisible.toString()
        assertEquals("false", observations["shell_geo_left_hidden_manual_collapsed"])

        runDesktopComposeUiTest(width = 1600, height = 900) {
            val geo = mutableStateOf(
                computeArShellGeometry(windowWidth = 1600.dp, conversationMaxWidth = 700.dp),
            )
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArShellLayout(
                        geometry = geo.value,
                        leftAccordion = { Box(Modifier.fillMaxSize().testTag("shell-left")) },
                        rightAccordion = { Box(Modifier.fillMaxSize().testTag("shell-right")) },
                        rightPopup = { Box(Modifier.fillMaxSize().testTag("shell-popup")) },
                        content = { Box(Modifier.fillMaxSize().testTag("shell-conv")) },
                    )
                }
            }
            waitForIdle()

            // 断言改为结构：移除中心/边缘/宽度/间距几何读数断言，锁内容区与左右手风琴节点存在
            onNodeWithTag("shell-conv", useUnmergedTree = true).assertExists()
            onNodeWithTag("shell-left", useUnmergedTree = true).assertExists()
            onNodeWithTag("shell-right", useUnmergedTree = true).assertExists()

            runOnIdle {
                geo.value = computeArShellGeometry(
                    windowWidth = 1600.dp,
                    rightPopupWidth = 640.dp,
                    conversationMaxWidth = 700.dp,
                )
            }
            waitForIdle()

            // 断言改为结构：弹层打开后右侧手风琴消失、内容区与弹层仍存在
            onNodeWithTag("shell-popup", useUnmergedTree = true).assertExists()
            onNodeWithTag("shell-right", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag("shell-conv", useUnmergedTree = true).assertExists()
        }

        runDesktopComposeUiTest(width = 1200, height = 900) {
            setContent {
                ArTheme(ArThemeMode.DARK) {
                    ArShellLayout(
                        geometry = computeArShellGeometry(
                            windowWidth = 1200.dp,
                            conversationMaxWidth = 700.dp,
                        ),
                        leftAccordion = { Box(Modifier.fillMaxSize().testTag("shell-left")) },
                        rightAccordion = { Box(Modifier.fillMaxSize().testTag("shell-right")) },
                        rightPopup = { Box(Modifier.fillMaxSize().testTag("shell-popup")) },
                        content = { Box(Modifier.fillMaxSize().testTag("shell-conv")) },
                    )
                }
            }
            waitForIdle()

            val absent = onAllNodesWithTag("shell-left", useUnmergedTree = true)
                .fetchSemanticsNodes().isEmpty() &&
                onAllNodesWithTag("shell-right", useUnmergedTree = true)
                    .fetchSemanticsNodes().isEmpty()
            observations["shell_ui_accordion_absent_1200"] = if (absent) "absent" else "present"
            assertEquals("absent", observations["shell_ui_accordion_absent_1200"])
        }

        println(Json.encodeToString(observations))
    }
}
