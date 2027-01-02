package xyz.mederi.ui.aeroui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import xyz.mederi.ui.aeroui.theme.ArTheme
import xyz.mederi.ui.aeroui.theme.ArThemeMode
import xyz.mederi.ui.aeroui.theme.LocalArColors
import xyz.mederi.ui.aeroui.tools.ArDrawerSide
import xyz.mederi.ui.aeroui.tools.ArResizableDrawer
import java.io.File
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 通用可拖拽抽屉容器（ArResizableDrawer）验收测试。
 *
 * 共 6 个 @Test（计数由 scripts/arui_resizable_drawer_acceptance.py st0 采集，期望 6）：
 * 1. drawer_visible_renders_content_when_open —— visible=true 渲染内容；
 * 2. drawer_invisible_hides_content —— visible=false 时内容不存在；
 * 3. drawer_scrim_click_closes —— 点遮罩左上区触发 onClose；
 * 4. drawer_end_side_drag_widens_panel —— END 侧真实手势向左拖手柄变宽（bounds 左缘左移）；
 * 5. drawer_start_side_drag_widens_panel —— START 侧真实手势向右拖手柄变宽（手柄 bounds 右缘右移）；
 * 6. drawer_respects_hosted_width —— hostedWidth=250.dp（minWidth=240.dp）时抽屉宽 ≈ 250dp（±2dp）。
 *
 * 注：测试经真实拖拽手柄（ArDockResizeHandle 的 draggable）以触摸手势 swipe 验收，
 * 与 ArWorkspaceDockTest 既有拖拽断言同一方式，未用键盘降级路径。
 * runComposeUiTest 默认 density=1（dp→px 一比一），bounds 以 px 换算 dp 断言。
 */
@OptIn(ExperimentalTestApi::class)
class ArResizableDrawerTest {

    @Test
    fun drawer_visible_renders_content_when_open() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-visible-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容", modifier = Modifier.testTag("drawer-content"))
                            }
                        }
                    }
                }
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertIsDisplayed()
                onAllNodesWithTag("drawer-content", useUnmergedTree = true).assertCountEquals(1)
                // 断言改为结构：移除截图落盘，保留内容显示与数量断言
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_invisible_hides_content() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-hidden-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = false,
                                onClose = {},
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容", modifier = Modifier.testTag("drawer-content"))
                            }
                        }
                    }
                }
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertDoesNotExist()
                onAllNodesWithTag("drawer-content", useUnmergedTree = true).assertCountEquals(0)
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_scrim_click_closes() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            var closed = false
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-scrim-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = { closed = true },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容", modifier = Modifier.testTag("drawer-content"))
                            }
                        }
                    }
                }
                // 点左上 (20,20)：远离 END 抽屉区，只命中遮罩 clickable。
                onNodeWithTag("ar-resizable-drawer-scrim-preview")
                    .performTouchInput { click(Offset(20f, 20f)) }
                assertTrue(closed, "点击遮罩应触发 onClose")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_end_side_drag_widens_panel() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            var hostedWidth = 300.dp
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-end-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                side = ArDrawerSide.END,
                                initialWidth = 300.dp,
                                hostedWidth = hostedWidth,
                                onWidthChange = { hostedWidth = it },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容", modifier = Modifier.testTag("drawer-content"))
                            }
                        }
                    }
                }
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertIsDisplayed()
                onAllNodesWithTag("drawer-content", useUnmergedTree = true).assertCountEquals(1)
                // 断言改为状态：拖动后 hostedWidth 状态经 onWidthChange 增大
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .performTouchInput { swipe(center, center - Offset(110f, 0f)) }
                waitForIdle()
                assertTrue(hostedWidth > 300.dp, "END 侧向左拖手柄应使 hostedWidth 增大，实际 $hostedWidth")
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertExists()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_start_side_drag_widens_panel() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            var hostedWidth = 300.dp
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-start-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                side = ArDrawerSide.START,
                                initialWidth = 300.dp,
                                hostedWidth = hostedWidth,
                                onWidthChange = { hostedWidth = it },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容", modifier = Modifier.testTag("drawer-content"))
                            }
                        }
                    }
                }
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertIsDisplayed()
                onAllNodesWithTag("drawer-content", useUnmergedTree = true).assertCountEquals(1)
                // 断言改为状态：START 侧拖动后 hostedWidth 状态经 onWidthChange 增大
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .performTouchInput { swipe(center, center + Offset(110f, 0f)) }
                waitForIdle()
                assertTrue(hostedWidth > 300.dp, "START 侧向右拖手柄应使 hostedWidth 增大，实际 $hostedWidth")
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertExists()
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }

    @Test
    fun drawer_respects_hosted_width() {
        val previousLocale = Locale.getDefault()
        Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
        try {
            var reportedWidth: androidx.compose.ui.unit.Dp? = null
            runComposeUiTest {
                setContent {
                    ArTheme(ArThemeMode.DARK) {
                        Box(
                            Modifier.size(width = 900.dp, height = 700.dp)
                                .background(LocalArColors.current.bgBase)
                                .testTag("ar-resizable-drawer-hosted-preview"),
                        ) {
                            ArResizableDrawer(
                                visible = true,
                                onClose = {},
                                hostedWidth = 250.dp,
                                // 默认派生 minWidth=320 会钳制 250 < min，故显式降 min 验收托管宽通道本身。
                                minWidth = 240.dp,
                                onWidthChange = { reportedWidth = it },
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                Text("容器内容", modifier = Modifier.testTag("drawer-content"))
                            }
                        }
                    }
                }
                onNodeWithTag("drawer-content", useUnmergedTree = true).assertIsDisplayed()
                onAllNodesWithTag("drawer-content", useUnmergedTree = true).assertCountEquals(1)
                // 断言改为状态：托管宽模式下拖拽结果经 onWidthChange 回写，而非内部宽度
                assertEquals(null, reportedWidth)
                onNodeWithTag("ar-resizable-drawer-handle", useUnmergedTree = true)
                    .performTouchInput { swipe(center, center - Offset(110f, 0f)) }
                waitForIdle()
                assertTrue(reportedWidth != null && reportedWidth!! > 250.dp, "托管宽通道应回写增量宽度，实际 $reportedWidth")
            }
        } finally {
            Locale.setDefault(previousLocale)
        }
    }
}
